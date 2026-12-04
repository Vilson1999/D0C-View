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
    text = raw_b64.strip()
    if not text:
        raise ValueError("KEYSTORE_BASE64 is empty.")

    # Strip optional data URI prefix if copied from a web encoder tool.
    if text.lower().startswith("data:") and ";base64," in text[:128].lower():
        text = text.split(",", 1)[1]

    if "-----BEGIN" in text:
        raise ValueError(
            "KEYSTORE_BASE64 contains PEM text instead of a Base64-encoded .jks/.keystore/.p12 binary file."
        )

    cleaned = "".join(text.split())
    if not cleaned:
        raise ValueError("KEYSTORE_BASE64 is empty after trimming whitespace.")

    # Restore missing '=' padding if truncated during copy/paste.
    pad_len = (-len(cleaned)) % 4
    if pad_len:
        cleaned += "=" * pad_len

    decoders = [lambda s: base64.b64decode(s, validate=True)]
    if re.fullmatch(r"[A-Za-z0-9_-]+={0,2}", cleaned):
        decoders.append(lambda s: base64.urlsafe_b64decode(s))

    for decoder in decoders:
        try:
            raw = decoder(cleaned)
            if raw:
                return raw
        except (binascii.Error, ValueError):
            continue

    raise ValueError(
        "KEYSTORE_BASE64 is not valid Base64 text. Re-encode your .jks/.keystore file with "
        "`base64 -w 0 your-key.jks` and paste the Base64 output."
    )


def describe_keystore_format(data: bytes) -> str:
    if len(data) >= 4 and data[:4] == b"\xfe\xed\xfe\xed":
        return "JKS"
    if len(data) >= 2 and data[0] == 0x30 and data[1] in (0x80, 0x81, 0x82, 0x83, 0x84):
        return "PKCS12/DER"
    if data.lstrip().startswith(b"-----BEGIN"):
        return "PEM text (not JKS/PKCS12)"
    if len(data) < 64 or all(32 <= b < 127 or b in (9, 10, 13) for b in data[:64]):
        return "plain text (not a binary keystore)"
    return f"unknown binary (magic {data[:4].hex()})"


def run_keytool_list(keystore_path: Path, store_password: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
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


def sanitize_keytool_error(res: subprocess.CompletedProcess[str], store_password: str) -> str:
    combined = "\n".join(part for part in (res.stderr, res.stdout) if part).strip()
    if store_password:
        combined = combined.replace(store_password, "***")
    lines = [line.strip() for line in combined.splitlines() if line.strip()]
    return " | ".join(lines[:3]) if lines else "unknown keytool error"


def list_private_key_aliases(keystore_path: Path, store_password: str) -> tuple[list[str], str]:
    res = run_keytool_list(keystore_path, store_password)
    effective_store_password = store_password
    if res.returncode != 0 and store_password.strip("\r\n") != store_password:
        trimmed = store_password.strip("\r\n")
        retry = run_keytool_list(keystore_path, trimmed)
        if retry.returncode == 0:
            res = retry
            effective_store_password = trimmed

    if res.returncode != 0:
        detail = sanitize_keytool_error(res, store_password)
        raise RuntimeError(
            f"Unable to open the release keystore ({detail}). "
            "Check that KEYSTORE_BASE64 is the Base64-encoded .jks/.p12 file and STORE_PASSWORD is exact."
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
    return aliases, effective_store_password


def ensure_upload_alias(
    keystore_path: Path,
    store_password: str,
    key_password: str,
    requested_alias: str,
) -> tuple[str, str]:
    aliases, effective_store_password = list_private_key_aliases(keystore_path, store_password)
    effective_key_password = key_password or effective_store_password

    if not aliases:
        raise RuntimeError(
            "Release keystore contains no PrivateKeyEntry. Upload a valid signing keystore."
        )

    # Check if Gradle's configured alias ("upload") is already present.
    exact_upload = next((a for a in aliases if a == "upload"), None)
    if exact_upload is not None:
        return effective_store_password, effective_key_password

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

    def change_alias(kp: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [
                "keytool",
                "-changealias",
                "-keystore",
                str(keystore_path),
                "-storepass",
                effective_store_password,
                "-alias",
                source_alias,
                "-destalias",
                "upload",
                "-keypass",
                kp,
            ],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
        )

    res = change_alias(effective_key_password)
    if res.returncode != 0 and effective_key_password.strip("\r\n") != effective_key_password:
        trimmed_kp = effective_key_password.strip("\r\n")
        retry = change_alias(trimmed_kp)
        if retry.returncode == 0:
            res = retry
            effective_key_password = trimmed_kp

    if res.returncode != 0:
        detail = sanitize_keytool_error(res, effective_key_password)
        raise RuntimeError(
            f"Failed to unlock private key alias '{source_alias}' ({detail}). "
            "Verify KEY_PASSWORD (or STORE_PASSWORD) matches the private key."
        )

    return effective_store_password, effective_key_password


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
        fmt = describe_keystore_format(keystore_bytes)
        print(f"Decoded release keystore: {len(keystore_bytes)} bytes, format: {fmt}")
        if fmt.startswith(("PEM", "plain text")):
            raise ValueError(
                f"Decoded KEYSTORE_BASE64 looks like {fmt}, not a .jks or .p12/.keystore binary file."
            )

        keystore_path.write_bytes(keystore_bytes)
        keystore_path.chmod(0o600)

        effective_store_password, effective_key_password = ensure_upload_alias(
            keystore_path=keystore_path,
            store_password=store_password,
            key_password=key_password,
            requested_alias=key_alias,
        )
        print_cert_summary(keystore_path=keystore_path, store_password=effective_store_password)
    except Exception as exc:
        if keystore_path.exists():
            keystore_path.unlink()
        print(f"::error::{exc}", file=sys.stderr)
        return 1

    if github_env_raw:
        github_env = Path(github_env_raw)
        append_github_env(github_env, "KEYSTORE_PATH", str(keystore_path))
        append_github_env(github_env, "STORE_PASSWORD", effective_store_password)
        append_github_env(github_env, "KEY_PASSWORD", effective_key_password)

    return 0


if __name__ == "__main__":
    sys.exit(main())
