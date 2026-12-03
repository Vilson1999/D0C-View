#!/usr/bin/env python3
"""Decode and validate the original release keystore from GitHub secrets/variables.

Never generates a temporary or fallback signing key. Expects:
- KEYSTORE_BASE64: Base64-encoded PKCS12 or JKS keystore
- STORE_PASSWORD: Keystore password
- KEY_PASSWORD (optional): Key password (defaults to STORE_PASSWORD if omitted)
- KEY_ALIAS (optional): Source alias inside the keystore; if different from
  Gradle's expected "upload" alias, the runner-local copy is aliased to "upload"
  without modifying the keypair, certificate, or app/build.gradle.kts.
"""

from __future__ import annotations

import base64
import binascii
import os
import re
import subprocess
import sys
from pathlib import Path


def mask_value(value: str) -> None:
    """Ask GitHub Actions to mask non-empty sensitive values in logs."""
    if not value:
        return
    for line in value.splitlines():
        if line:
            print(f"::add-mask::{line}", flush=True)


def append_github_env(github_env: Path, key: str, value: str) -> None:
    with github_env.open("a", encoding="utf-8") as fh:
        if "\n" in value:
            delimiter = "EOF_KEYSTORE_ENV"
            fh.write(f"{key}<<{delimiter}\n{value}\n{delimiter}\n")
        else:
            fh.write(f"{key}={value}\n")


def decode_keystore(raw_b64: str) -> bytes:
    cleaned = "".join(raw_b64.split())
    if not cleaned:
        raise ValueError("KEYSTORE_BASE64 is empty after trimming whitespace.")
    try:
        return base64.b64decode(cleaned, validate=True)
    except binascii.Error:
        return base64.b64decode(cleaned)


def list_private_key_aliases(keystore_path: Path, store_password: str) -> list[str]:
    res = subprocess.run(
        [
            "keytool",
            "-list",
            "-v",
            "-keystore",
            str(keystore_path),
            "-storepass",
            store_password,
        ],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
    )
    if res.returncode != 0:
        raise RuntimeError(
            "Unable to open the release keystore with the configured STORE_PASSWORD. "
            "Check KEYSTORE_BASE64 and STORE_PASSWORD in GitHub Secrets/Variables."
        )

    aliases: list[str] = []
    current_alias: str | None = None
    for line in res.stdout.splitlines():
        alias_match = re.match(r"^Alias name:\s*(.+?)\s*$", line)
        if alias_match:
            current_alias = alias_match.group(1)
            continue
        type_match = re.match(r"^Entry type:\s*(.+?)\s*$", line)
        if type_match and current_alias is not None:
            if "privatekeyentry" in type_match.group(1).lower():
                aliases.append(current_alias)
            current_alias = None
    return aliases


def ensure_upload_alias(
    keystore_path: Path,
    store_password: str,
    key_password: str,
    requested_alias: str,
) -> None:
    aliases = list_private_key_aliases(keystore_path, store_password)
    if not aliases:
        raise RuntimeError(
            "Release keystore contains no PrivateKeyEntry. Upload a valid signing keystore."
        )

    # Check if Gradle's configured alias ("upload") is already present.
    exact_upload = next((a for a in aliases if a == "upload"), None)
    if exact_upload is not None:
        return

    source_alias: str | None = None
    if requested_alias:
        source_alias = next(
            (a for a in aliases if a == requested_alias or a.lower() == requested_alias.lower()),
            None,
        )
        if source_alias is None:
            raise RuntimeError(
                f"Configured KEY_ALIAS '{requested_alias}' was not found as a PrivateKeyEntry in the release keystore."
            )
    elif len(aliases) == 1:
        source_alias = aliases[0]
    else:
        raise RuntimeError(
            "Release keystore contains multiple private keys and KEY_ALIAS is not set. "
            "Set KEY_ALIAS in GitHub Variables or Secrets."
        )

    res = subprocess.run(
        [
            "keytool",
            "-changealias",
            "-keystore",
            str(keystore_path),
            "-storepass",
            store_password,
            "-alias",
            source_alias,
            "-destalias",
            "upload",
            "-keypass",
            key_password,
        ],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
    )
    if res.returncode != 0:
        raise RuntimeError(
            "Failed to prepare keystore alias for Gradle release signing. "
            "Verify KEY_PASSWORD (or STORE_PASSWORD) matches the private key."
        )


def print_cert_summary(keystore_path: Path, store_password: str) -> None:
    res = subprocess.run(
        [
            "keytool",
            "-list",
            "-keystore",
            str(keystore_path),
            "-storepass",
            store_password,
            "-alias",
            "upload",
        ],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
    )
    if res.returncode == 0 and res.stdout.strip():
        print("Using original repository release signing certificate:")
        print(res.stdout.strip())


def main() -> int:
    keystore_b64 = os.environ.get("KEYSTORE_BASE64", "")
    store_password = os.environ.get("SECRET_STORE_PASSWORD", "")
    key_password = os.environ.get("SECRET_KEY_PASSWORD", "") or store_password
    key_alias = os.environ.get("SECRET_KEY_ALIAS", "").strip()

    mask_value(store_password)
    mask_value(key_password)

    if not keystore_b64.strip() or not store_password:
        print(
            "::error::Missing original GitHub release signing key. Configure KEYSTORE_BASE64 and "
            "STORE_PASSWORD (plus KEY_PASSWORD and KEY_ALIAS if different) in GitHub Secrets/Variables.",
            file=sys.stderr,
        )
        return 1

    workspace = Path(os.environ.get("GITHUB_WORKSPACE", ".")).resolve()
    keystore_path = workspace / "my-upload-key.jks"
    github_env_raw = os.environ.get("GITHUB_ENV", "").strip()

    try:
        keystore_bytes = decode_keystore(keystore_b64)
        keystore_path.write_bytes(keystore_bytes)
        keystore_path.chmod(0o600)

        ensure_upload_alias(
            keystore_path=keystore_path,
            store_password=store_password,
            key_password=key_password,
            requested_alias=key_alias,
        )
        print_cert_summary(keystore_path=keystore_path, store_password=store_password)
    except Exception as exc:
        if keystore_path.exists():
            keystore_path.unlink()
        print(f"::error::{exc}", file=sys.stderr)
        return 1

    if github_env_raw:
        github_env = Path(github_env_raw)
        append_github_env(github_env, "KEYSTORE_PATH", str(keystore_path))
        append_github_env(github_env, "STORE_PASSWORD", store_password)
        append_github_env(github_env, "KEY_PASSWORD", key_password)

    return 0


if __name__ == "__main__":
    sys.exit(main())
