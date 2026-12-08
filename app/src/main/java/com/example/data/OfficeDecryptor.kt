package com.example.data

import com.example.model.DocType
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

sealed interface OfficeDecryptResult {
    data object NotEncrypted : OfficeDecryptResult
    data class PasswordRequired(val docType: DocType) : OfficeDecryptResult
    data class IncorrectPassword(val docType: DocType) : OfficeDecryptResult
    data class DecryptedOoxml(val zipBytes: ByteArray) : OfficeDecryptResult
    data class DecryptedLegacyWord(
        val wordDocStream: ByteArray,
        val tableStream: ByteArray
    ) : OfficeDecryptResult
    data class DecryptedLegacyExcel(val workbookStream: ByteArray) : OfficeDecryptResult
    data class Unsupported(val message: String) : OfficeDecryptResult
}

/**
 * Pure-Kotlin offline Microsoft Office decryptor supporting:
 * - MS-OFFCRYPTO OOXML Agile Encryption (.docx, .xlsx, .pptx - AES-128/192/256 CBC/CFB + SHA-1/256/384/512)
 * - MS-OFFCRYPTO OOXML Standard Encryption (.docx, .xlsx, .pptx - AES-128/192/256 ECB + CryptoAPI RC4)
 * - Legacy Word 97-2003 (.doc) RC4-40 & CryptoAPI RC4
 * - Legacy Excel 97-2003 (.xls) BIFF8 FILEPASS RC4-40 & CryptoAPI RC4
 * - Legacy PowerPoint 97-2003 (.ppt) encryption detection
 */
object OfficeDecryptor {

    private val AGILE_VERIFIER_HASH_INPUT_BLOCK = byteArrayOf(
        0xFE.toByte(), 0xA7.toByte(), 0xD2.toByte(), 0x76.toByte(),
        0x3B.toByte(), 0x4B.toByte(), 0x9E.toByte(), 0x79.toByte()
    )
    private val AGILE_VERIFIER_HASH_VALUE_BLOCK = byteArrayOf(
        0xD7.toByte(), 0xAA.toByte(), 0x0F.toByte(), 0x6D.toByte(),
        0x30.toByte(), 0x61.toByte(), 0x34.toByte(), 0x4E.toByte()
    )
    private val AGILE_ENCRYPTED_KEY_BLOCK = byteArrayOf(
        0x14.toByte(), 0x6E.toByte(), 0x0B.toByte(), 0xE7.toByte(),
        0xAB.toByte(), 0xAC.toByte(), 0xD0.toByte(), 0xD6.toByte()
    )

    fun isEncryptedContainer(bytes: ByteArray): Boolean {
        if (!Ole2CompoundFile.isOle2(bytes)) return false
        val ole = Ole2CompoundFile.parse(bytes) ?: return false
        if (ole.hasStream("EncryptionInfo") && ole.hasStream("EncryptedPackage")) return true
        val wordDoc = ole.readStream("WordDocument")
        if (wordDoc != null && wordDoc.size >= 0x200) {
            val wIdent = ByteBuffer.wrap(wordDoc).order(ByteOrder.LITTLE_ENDIAN).getShort(0).toInt() and 0xFFFF
            if (wIdent == 0xA5EC || wIdent == 0xA5DC) {
                val flags = ByteBuffer.wrap(wordDoc).order(ByteOrder.LITTLE_ENDIAN).getShort(0x000A).toInt() and 0xFFFF
                if ((flags and 0x0100) != 0) return true
            }
        }
        val workbook = ole.readStream("Workbook", "Book")
        if (workbook != null && hasBiff8FilePass(workbook)) return true
        if (ole.hasStream("EncryptedSummary")) return true
        return false
    }

    fun decryptOoxmlOrLegacy(
        bytes: ByteArray,
        expectedDocType: DocType,
        password: String?
    ): OfficeDecryptResult {
        if (!Ole2CompoundFile.isOle2(bytes)) return OfficeDecryptResult.NotEncrypted
        val ole = Ole2CompoundFile.parse(bytes) ?: return OfficeDecryptResult.NotEncrypted

        // 1. OOXML wrapped inside OLE2 EncryptionInfo + EncryptedPackage
        val encInfo = ole.readStream("EncryptionInfo")
        val encPackage = ole.readStream("EncryptedPackage")
        if (encInfo != null && encPackage != null) {
            return decryptMsOffCryptoPackage(encInfo, encPackage, expectedDocType, password)
        }

        // 2. Legacy Word (.doc)
        val wordDoc = ole.readStream("WordDocument")
        if (wordDoc != null && wordDoc.size >= 0x200) {
            val buf = ByteBuffer.wrap(wordDoc).order(ByteOrder.LITTLE_ENDIAN)
            val wIdent = buf.getShort(0).toInt() and 0xFFFF
            if (wIdent == 0xA5EC || wIdent == 0xA5DC) {
                val flags = buf.getShort(0x000A).toInt() and 0xFFFF
                if ((flags and 0x0100) != 0) {
                    val useTable1 = (flags and 0x0200) != 0
                    val tableStream = ole.readStream(if (useTable1) "1Table" else "0Table")
                        ?: ole.readStream(if (useTable1) "0Table" else "1Table")
                        ?: return OfficeDecryptResult.Unsupported("Encrypted Word document is missing its Table stream.")
                    return decryptLegacyWord(wordDoc, tableStream, flags, password)
                }
            }
        }

        // 3. Legacy Excel (.xls BIFF8 FILEPASS)
        val workbook = ole.readStream("Workbook", "Book")
        if (workbook != null && hasBiff8FilePass(workbook)) {
            return decryptLegacyExcel(workbook, password)
        }

        // 4. Legacy PowerPoint (.ppt)
        if (ole.hasStream("EncryptedSummary") || hasLegacyPptEncryptionAtom(ole.readStream("PowerPoint Document"))) {
            return if (password == null) {
                OfficeDecryptResult.PasswordRequired(DocType.PPT)
            } else {
                OfficeDecryptResult.Unsupported(
                    "Password-protected legacy .ppt encryption cannot be unlocked offline. Save as .pptx to open with password."
                )
            }
        }

        return OfficeDecryptResult.NotEncrypted
    }

    // -------------------------------------------------------------------------
    // MS-OFFCRYPTO OOXML DECRYPTION (ECMA-376 Agile & Standard)
    // -------------------------------------------------------------------------

    private fun decryptMsOffCryptoPackage(
        encInfo: ByteArray,
        encPackage: ByteArray,
        docType: DocType,
        password: String?
    ): OfficeDecryptResult {
        if (encInfo.size < 8 || encPackage.size < 8) {
            return OfficeDecryptResult.Unsupported("Encrypted Office header is incomplete.")
        }
        val infoBuf = ByteBuffer.wrap(encInfo).order(ByteOrder.LITTLE_ENDIAN)
        val vMajor = infoBuf.getShort(0).toInt() and 0xFFFF
        val vMinor = infoBuf.getShort(2).toInt() and 0xFFFF

        return when {
            vMajor == 4 && vMinor == 4 -> {
                decryptAgilePackage(encInfo, encPackage, docType, password)
            }
            vMajor in 2..4 && vMinor == 2 -> {
                decryptStandardPackage(encInfo, encPackage, docType, password)
            }
            else -> OfficeDecryptResult.Unsupported(
                "Unsupported Office encryption version ($vMajor.$vMinor)."
            )
        }
    }

    private data class AgileKeyData(
        val saltSize: Int,
        val blockSize: Int,
        val keyBits: Int,
        val hashSize: Int,
        val cipherAlgorithm: String,
        val cipherChaining: String,
        val hashAlgorithm: String,
        val saltValue: ByteArray
    )

    private data class AgilePasswordKeyEncryptor(
        val spinCount: Int,
        val saltSize: Int,
        val blockSize: Int,
        val keyBits: Int,
        val hashSize: Int,
        val cipherAlgorithm: String,
        val cipherChaining: String,
        val hashAlgorithm: String,
        val saltValue: ByteArray,
        val encryptedVerifierHashInput: ByteArray,
        val encryptedVerifierHashValue: ByteArray,
        val encryptedKeyValue: ByteArray
    )

    private fun decryptAgilePackage(
        encInfo: ByteArray,
        encPackage: ByteArray,
        docType: DocType,
        password: String?
    ): OfficeDecryptResult {
        val xmlBytes = encInfo.copyOfRange(8, encInfo.size)
        val (keyData, passwordEncryptor) = parseAgileEncryptionInfoXml(xmlBytes)
            ?: return OfficeDecryptResult.Unsupported("Unsupported Agile Encryption descriptor in this document.")

        val candidate = password ?: ""
        val secretKey = verifyAndUnwrapAgileSecretKey(passwordEncryptor, keyData, candidate)
        if (secretKey == null) {
            return if (password == null) {
                OfficeDecryptResult.PasswordRequired(docType)
            } else {
                OfficeDecryptResult.IncorrectPassword(docType)
            }
        }

        val decryptedZip = runCatching {
            decryptAgileEncryptedPackageBytes(encPackage, keyData, secretKey)
        }.getOrElse { err ->
            return OfficeDecryptResult.Unsupported(
                "Could not decrypt Office package: ${err.localizedMessage ?: "Cipher error"}"
            )
        }
        return OfficeDecryptResult.DecryptedOoxml(decryptedZip)
    }

    private fun parseAgileEncryptionInfoXml(xmlBytes: ByteArray): Pair<AgileKeyData, AgilePasswordKeyEncryptor>? {
        return runCatching {
            val trimmed = String(xmlBytes, Charsets.UTF_8).trimStart('\uFEFF', '\u0000', ' ')
                .trimEnd('\u0000', ' ')
            val dbf = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            val doc = dbf.newDocumentBuilder().parse(ByteArrayInputStream(trimmed.toByteArray(Charsets.UTF_8)))
            val root = doc.documentElement ?: return@runCatching null

            val keyDataEl = findFirstElementByLocalName(root, "keyData") ?: return@runCatching null
            val encKeyEl = findFirstElementByLocalName(root, "encryptedKey") ?: return@runCatching null

            val keyData = AgileKeyData(
                saltSize = keyDataEl.getAttribute("saltSize").toIntOrNull() ?: 16,
                blockSize = keyDataEl.getAttribute("blockSize").toIntOrNull() ?: 16,
                keyBits = keyDataEl.getAttribute("keyBits").toIntOrNull() ?: 256,
                hashSize = keyDataEl.getAttribute("hashSize").toIntOrNull() ?: 64,
                cipherAlgorithm = keyDataEl.getAttribute("cipherAlgorithm").ifBlank { "AES" },
                cipherChaining = keyDataEl.getAttribute("cipherChaining").ifBlank { "ChainingModeCBC" },
                hashAlgorithm = keyDataEl.getAttribute("hashAlgorithm").ifBlank { "SHA512" },
                saltValue = Base64.getDecoder().decode(keyDataEl.getAttribute("saltValue"))
            )

            val encKey = AgilePasswordKeyEncryptor(
                spinCount = encKeyEl.getAttribute("spinCount").toIntOrNull() ?: 100000,
                saltSize = encKeyEl.getAttribute("saltSize").toIntOrNull() ?: 16,
                blockSize = encKeyEl.getAttribute("blockSize").toIntOrNull() ?: 16,
                keyBits = encKeyEl.getAttribute("keyBits").toIntOrNull() ?: 256,
                hashSize = encKeyEl.getAttribute("hashSize").toIntOrNull() ?: 64,
                cipherAlgorithm = encKeyEl.getAttribute("cipherAlgorithm").ifBlank { "AES" },
                cipherChaining = encKeyEl.getAttribute("cipherChaining").ifBlank { "ChainingModeCBC" },
                hashAlgorithm = encKeyEl.getAttribute("hashAlgorithm").ifBlank { "SHA512" },
                saltValue = Base64.getDecoder().decode(encKeyEl.getAttribute("saltValue")),
                encryptedVerifierHashInput = Base64.getDecoder().decode(encKeyEl.getAttribute("encryptedVerifierHashInput")),
                encryptedVerifierHashValue = Base64.getDecoder().decode(encKeyEl.getAttribute("encryptedVerifierHashValue")),
                encryptedKeyValue = Base64.getDecoder().decode(encKeyEl.getAttribute("encryptedKeyValue"))
            )
            keyData to encKey
        }.getOrNull()
    }

    private fun findFirstElementByLocalName(root: Element, localName: String): Element? {
        if (root.localName == localName || root.tagName.substringAfter(':') == localName) {
            return root
        }
        val children = root.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) {
                val found = findFirstElementByLocalName(child, localName)
                if (found != null) return found
            }
        }
        return null
    }

    private fun verifyAndUnwrapAgileSecretKey(
        ke: AgilePasswordKeyEncryptor,
        keyData: AgileKeyData,
        password: String
    ): ByteArray? {
        val jcaHash = mapHashAlgorithm(ke.hashAlgorithm) ?: return null
        val jcaTransform = mapCipherTransform(ke.cipherAlgorithm, ke.cipherChaining) ?: return null
        val keyLenBytes = (ke.keyBits / 8).coerceAtLeast(1)
        val ivSalt = resizeBlockKey(ke.saltValue, ke.blockSize)

        val hBase = iterateAgilePasswordHash(jcaHash, ke.saltValue, password, ke.spinCount)

        // 1. Decrypt encryptedVerifierHashInput
        val verifierInputKey = deriveAgileBlockKey(jcaHash, hBase, AGILE_VERIFIER_HASH_INPUT_BLOCK, keyLenBytes)
        val decryptedVerifierInput = cipherDecrypt(jcaTransform, ke.cipherAlgorithm, verifierInputKey, ivSalt, ke.encryptedVerifierHashInput)
        val trimmedInput = decryptedVerifierInput.copyOf(minOf(ke.saltSize, decryptedVerifierInput.size))
        val expectedHash = MessageDigest.getInstance(jcaHash).digest(trimmedInput)

        // 2. Decrypt encryptedVerifierHashValue & compare
        val verifierValueKey = deriveAgileBlockKey(jcaHash, hBase, AGILE_VERIFIER_HASH_VALUE_BLOCK, keyLenBytes)
        val decryptedVerifierHash = cipherDecrypt(jcaTransform, ke.cipherAlgorithm, verifierValueKey, ivSalt, ke.encryptedVerifierHashValue)
        if (decryptedVerifierHash.size < expectedHash.size) return null
        for (i in expectedHash.indices) {
            if (decryptedVerifierHash[i] != expectedHash[i]) return null
        }

        // 3. Decrypt encryptedKeyValue -> document encryption secret key
        val secretKeyWrapper = deriveAgileBlockKey(jcaHash, hBase, AGILE_ENCRYPTED_KEY_BLOCK, keyLenBytes)
        val unwrapped = cipherDecrypt(jcaTransform, ke.cipherAlgorithm, secretKeyWrapper, ivSalt, ke.encryptedKeyValue)
        val targetKeyBytes = (keyData.keyBits / 8).coerceAtLeast(16)
        return unwrapped.copyOf(targetKeyBytes)
    }

    private fun decryptAgileEncryptedPackageBytes(
        encPackage: ByteArray,
        keyData: AgileKeyData,
        secretKey: ByteArray
    ): ByteArray {
        val jcaHash = mapHashAlgorithm(keyData.hashAlgorithm)
            ?: error("Unsupported hash ${keyData.hashAlgorithm}")
        val jcaTransform = mapCipherTransform(keyData.cipherAlgorithm, keyData.cipherChaining)
            ?: error("Unsupported cipher ${keyData.cipherAlgorithm}/${keyData.cipherChaining}")

        val unencryptedSize = ByteBuffer.wrap(encPackage, 0, 8).order(ByteOrder.LITTLE_ENDIAN).long
        val safeTotalSize = unencryptedSize.coerceIn(0L, 64L * 1024L * 1024L)
        val out = ByteArrayOutputStream(safeTotalSize.toInt().coerceAtMost(2 * 1024 * 1024))
        val md = MessageDigest.getInstance(jcaHash)

        var offset = 8
        var segmentIdx = 0
        var remaining = safeTotalSize
        val segBuf = ByteArray(4)

        while (offset < encPackage.size && remaining > 0L) {
            val chunkLen = minOf(4096, encPackage.size - offset)
            val rawChunk = encPackage.copyOfRange(offset, offset + chunkLen)
            val paddedChunk = if (rawChunk.size % keyData.blockSize != 0 && keyData.cipherChaining.contains("CBC")) {
                val aligned = ((rawChunk.size + keyData.blockSize - 1) / keyData.blockSize) * keyData.blockSize
                rawChunk.copyOf(aligned)
            } else {
                rawChunk
            }

            segBuf[0] = (segmentIdx and 0xFF).toByte()
            segBuf[1] = ((segmentIdx shr 8) and 0xFF).toByte()
            segBuf[2] = ((segmentIdx shr 16) and 0xFF).toByte()
            segBuf[3] = ((segmentIdx shr 24) and 0xFF).toByte()

            md.reset()
            md.update(keyData.saltValue)
            md.update(segBuf)
            val iv = resizeBlockKey(md.digest(), keyData.blockSize)

            val plain = cipherDecrypt(jcaTransform, keyData.cipherAlgorithm, secretKey, iv, paddedChunk)
            val toWrite = minOf(plain.size.toLong(), remaining).toInt()
            if (toWrite > 0) {
                out.write(plain, 0, toWrite)
                remaining -= toWrite
            }
            offset += chunkLen
            segmentIdx++
        }
        return out.toByteArray()
    }

    private fun iterateAgilePasswordHash(
        jcaHash: String,
        salt: ByteArray,
        password: String,
        spinCount: Int
    ): ByteArray {
        val md = MessageDigest.getInstance(jcaHash)
        md.update(salt)
        md.update(password.toByteArray(Charsets.UTF_16LE))
        var h = md.digest()
        val iterBytes = ByteArray(4)
        for (i in 0 until spinCount) {
            iterBytes[0] = (i and 0xFF).toByte()
            iterBytes[1] = ((i shr 8) and 0xFF).toByte()
            iterBytes[2] = ((i shr 16) and 0xFF).toByte()
            iterBytes[3] = ((i shr 24) and 0xFF).toByte()
            md.reset()
            md.update(iterBytes)
            md.update(h)
            h = md.digest()
        }
        return h
    }

    private fun deriveAgileBlockKey(
        jcaHash: String,
        hBase: ByteArray,
        blockKey: ByteArray,
        targetLen: Int
    ): ByteArray {
        val md = MessageDigest.getInstance(jcaHash)
        md.update(hBase)
        md.update(blockKey)
        return resizeBlockKey(md.digest(), targetLen)
    }

    private fun resizeBlockKey(bytes: ByteArray, targetLen: Int): ByteArray {
        if (bytes.size == targetLen) return bytes
        if (bytes.size > targetLen) return bytes.copyOf(targetLen)
        val out = ByteArray(targetLen)
        System.arraycopy(bytes, 0, out, 0, bytes.size)
        for (i in bytes.size until targetLen) {
            out[i] = 0x36.toByte()
        }
        return out
    }

    private fun mapHashAlgorithm(name: String): String? = when (name.uppercase()) {
        "SHA1", "SHA-1" -> "SHA-1"
        "SHA256", "SHA-256" -> "SHA-256"
        "SHA384", "SHA-384" -> "SHA-384"
        "SHA512", "SHA-512" -> "SHA-512"
        "MD5" -> "MD5"
        else -> null
    }

    private fun mapCipherTransform(alg: String, chaining: String): String? {
        if (!alg.equals("AES", ignoreCase = true)) return null
        return when {
            chaining.contains("CBC", ignoreCase = true) -> "AES/CBC/NoPadding"
            chaining.contains("CFB", ignoreCase = true) -> "AES/CFB/NoPadding"
            else -> null
        }
    }

    private fun cipherDecrypt(
        transformation: String,
        alg: String,
        key: ByteArray,
        iv: ByteArray,
        input: ByteArray
    ): ByteArray {
        val cipher = Cipher.getInstance(transformation)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, alg), IvParameterSpec(iv))
        return cipher.doFinal(input)
    }

    // -------------------------------------------------------------------------
    // MS-OFFCRYPTO STANDARD ENCRYPTION (Office 2007+ AES-ECB / CryptoAPI RC4)
    // -------------------------------------------------------------------------

    private fun decryptStandardPackage(
        encInfo: ByteArray,
        encPackage: ByteArray,
        docType: DocType,
        password: String?
    ): OfficeDecryptResult {
        if (encInfo.size < 48) {
            return OfficeDecryptResult.Unsupported("Standard EncryptionInfo stream is truncated.")
        }
        val buf = ByteBuffer.wrap(encInfo).order(ByteOrder.LITTLE_ENDIAN)
        val flags = buf.getInt(4)
        val headerSize = buf.getInt(8)
        if (headerSize < 32 || 12 + headerSize + 40 > encInfo.size) {
            return OfficeDecryptResult.Unsupported("Invalid Standard EncryptionHeader size.")
        }

        val algId = buf.getInt(20)
        val keySizeBitsRaw = buf.getInt(28)
        val verifierOff = 12 + headerSize
        val saltSize = buf.getInt(verifierOff)
        if (saltSize != 16 || verifierOff + 4 + saltSize + 16 + 4 + 20 > encInfo.size) {
            return OfficeDecryptResult.Unsupported("Unsupported Standard Encryption salt size ($saltSize).")
        }
        val salt = encInfo.copyOfRange(verifierOff + 4, verifierOff + 4 + saltSize)
        val encryptedVerifier = encInfo.copyOfRange(verifierOff + 20, verifierOff + 36)
        val verifierHashSize = buf.getInt(verifierOff + 36)
        val hashCipherSize = minOf(32, encInfo.size - (verifierOff + 40))
        val encryptedVerifierHash = encInfo.copyOfRange(verifierOff + 40, verifierOff + 40 + hashCipherSize)

        val isAes = algId in setOf(0x660E, 0x660F, 0x6610) || (algId == 0 && (flags and 0x20) != 0)
        val isRc4 = algId == 0x6801

        if (!isAes && !isRc4) {
            return OfficeDecryptResult.Unsupported("Unsupported Standard Encryption algorithm (0x${algId.toString(16)}).")
        }

        val keyBytesLen = when {
            isAes -> when (algId) {
                0x660E -> 16
                0x660F -> 24
                0x6610 -> 32
                else -> (keySizeBitsRaw / 8).takeIf { it in setOf(16, 24, 32) } ?: 16
            }
            else -> ((if (keySizeBitsRaw == 0) 40 else keySizeBitsRaw) / 8).coerceIn(5, 16)
        }

        val candidate = password ?: ""
        val sha1 = MessageDigest.getInstance("SHA-1")
        sha1.update(salt)
        sha1.update(candidate.toByteArray(Charsets.UTF_16LE))
        var h = sha1.digest()
        val iterBuf = ByteArray(4)
        for (i in 0 until 50000) {
            iterBuf[0] = (i and 0xFF).toByte()
            iterBuf[1] = ((i shr 8) and 0xFF).toByte()
            iterBuf[2] = ((i shr 16) and 0xFF).toByte()
            iterBuf[3] = ((i shr 24) and 0xFF).toByte()
            sha1.reset()
            sha1.update(iterBuf)
            sha1.update(h)
            h = sha1.digest()
        }
        sha1.reset()
        sha1.update(h)
        sha1.update(ByteArray(4)) // block 0
        val hFinal = sha1.digest()

        var usePad40To16 = true
        var verified = false
        val key: ByteArray

        if (isAes) {
            key = deriveStandardAesKey(hFinal, keyBytesLen)
            val ecb = Cipher.getInstance("AES/ECB/NoPadding")
            ecb.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
            val plainVerifier = ecb.doFinal(encryptedVerifier)
            val plainVerifierHash = ecb.doFinal(encryptedVerifierHash)
            val expectedVerifierHash = MessageDigest.getInstance("SHA-1").digest(plainVerifier)
            val compareLen = minOf(verifierHashSize.coerceIn(16, 20), expectedVerifierHash.size, plainVerifierHash.size)
            verified = compareLen >= 16 &&
                plainVerifierHash.copyOf(compareLen).contentEquals(expectedVerifierHash.copyOf(compareLen))
        } else {
            key = ByteArray(0)
            val combined = encryptedVerifier + encryptedVerifierHash.copyOf(20)
            val modes = if (keyBytesLen == 5) listOf(true, false) else listOf(false)
            for (pad40 in modes) {
                val candKey = deriveCryptoApiRc4Key(h, 0, keyBytesLen, pad40)
                val dec = PdfDecryptor.rc4(candKey, combined)
                val plainVerifier = dec.copyOfRange(0, 16)
                val plainVerifierHash = dec.copyOfRange(16, 36)
                val expectedVerifierHash = MessageDigest.getInstance("SHA-1").digest(plainVerifier)
                val compareLen = minOf(verifierHashSize.coerceIn(16, 20), expectedVerifierHash.size, plainVerifierHash.size)
                if (compareLen >= 16 && plainVerifierHash.copyOf(compareLen).contentEquals(expectedVerifierHash.copyOf(compareLen))) {
                    verified = true
                    usePad40To16 = pad40
                    break
                }
            }
        }

        if (!verified) {
            return if (password == null) {
                OfficeDecryptResult.PasswordRequired(docType)
            } else {
                OfficeDecryptResult.IncorrectPassword(docType)
            }
        }

        // Decrypt EncryptedPackage
        val pkgBuf = ByteBuffer.wrap(encPackage, 0, 8).order(ByteOrder.LITTLE_ENDIAN)
        val origSize = pkgBuf.long.coerceIn(0L, 64L * 1024L * 1024L).toInt()
        val cipherBytes = encPackage.copyOfRange(8, encPackage.size)

        val plainPackage = if (isAes) {
            val alignedLen = (cipherBytes.size / 16) * 16
            val ecb = Cipher.getInstance("AES/ECB/NoPadding")
            ecb.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
            val dec = ecb.doFinal(cipherBytes, 0, alignedLen)
            dec.copyOf(minOf(origSize, dec.size))
        } else {
            val out = ByteArrayOutputStream(origSize)
            var off = 0
            var block = 0
            while (off < cipherBytes.size && out.size() < origSize) {
                val len = minOf(512, cipherBytes.size - off)
                val blkKey = deriveCryptoApiRc4Key(h, block, keyBytesLen, usePad40To16)
                val dec = PdfDecryptor.rc4(blkKey, cipherBytes.copyOfRange(off, off + len))
                val take = minOf(dec.size, origSize - out.size())
                out.write(dec, 0, take)
                off += len
                block++
            }
            out.toByteArray()
        }
        return OfficeDecryptResult.DecryptedOoxml(plainPackage)
    }

    private fun deriveStandardAesKey(hFinal: ByteArray, keyLenBytes: Int): ByteArray {
        val sha1 = MessageDigest.getInstance("SHA-1")
        val buf1 = ByteArray(64) { 0x36.toByte() }
        for (i in 0 until minOf(20, hFinal.size)) {
            buf1[i] = (buf1[i].toInt() xor (hFinal[i].toInt() and 0xFF)).toByte()
        }
        val x1 = sha1.digest(buf1)
        if (keyLenBytes <= x1.size) return x1.copyOf(keyLenBytes)

        val buf2 = ByteArray(64) { 0x5C.toByte() }
        for (i in 0 until minOf(20, hFinal.size)) {
            buf2[i] = (buf2[i].toInt() xor (hFinal[i].toInt() and 0xFF)).toByte()
        }
        sha1.reset()
        val x2 = sha1.digest(buf2)
        return (x1 + x2).copyOf(keyLenBytes)
    }

    private fun deriveCryptoApiRc4Key(
        h: ByteArray,
        blockIndex: Int,
        keyLenBytes: Int,
        pad40BitTo16: Boolean = true
    ): ByteArray {
        val sha1 = MessageDigest.getInstance("SHA-1")
        sha1.update(h)
        sha1.update(byteArrayOf(
            (blockIndex and 0xFF).toByte(),
            ((blockIndex shr 8) and 0xFF).toByte(),
            ((blockIndex shr 16) and 0xFF).toByte(),
            ((blockIndex shr 24) and 0xFF).toByte()
        ))
        val digest = sha1.digest()
        val out = digest.copyOf(keyLenBytes)
        return if (keyLenBytes == 5 && pad40BitTo16) out.copyOf(16) else out
    }

    // -------------------------------------------------------------------------
    // LEGACY WORD (.doc) RC4-40 & CRYPTOAPI RC4 DECRYPTION
    // -------------------------------------------------------------------------

    private fun decryptLegacyWord(
        wordDoc: ByteArray,
        tableStream: ByteArray,
        flags: Int,
        password: String?
    ): OfficeDecryptResult {
        if ((flags and 0x1000) != 0) {
            return if (password == null) {
                OfficeDecryptResult.PasswordRequired(DocType.DOC)
            } else {
                OfficeDecryptResult.Unsupported("Legacy Word 95 XOR obfuscation is not supported.")
            }
        }
        if (tableStream.size < 52) {
            return OfficeDecryptResult.Unsupported("Encrypted .doc header is too small.")
        }

        val tBuf = ByteBuffer.wrap(tableStream).order(ByteOrder.LITTLE_ENDIAN)
        val vMajor = tBuf.getShort(0).toInt() and 0xFFFF
        val vMinor = tBuf.getShort(2).toInt() and 0xFFFF
        val candidate = password ?: ""

        val keyForBlock: ((Int) -> ByteArray)? = when {
            vMajor == 1 && vMinor == 1 -> {
                val salt = tableStream.copyOfRange(4, 20)
                val encVerifier = tableStream.copyOfRange(20, 36)
                val encVerifierHash = tableStream.copyOfRange(36, 52)
                val keyDigest = deriveLegacyRc4Md5Digest(candidate, salt)
                val verifierKey = deriveLegacyRc4Md5BlockKey(keyDigest, 0)
                val dec = PdfDecryptor.rc4(verifierKey, encVerifier + encVerifierHash)
                val expectedHash = MessageDigest.getInstance("MD5").digest(dec.copyOfRange(0, 16))
                if (expectedHash.contentEquals(dec.copyOfRange(16, 32))) {
                    { block -> deriveLegacyRc4Md5BlockKey(keyDigest, block) }
                } else null
            }
            vMajor in 2..4 && vMinor == 2 -> {
                val headerSize = tBuf.getInt(8)
                val verifierOff = 12 + headerSize
                if (verifierOff + 56 > tableStream.size || tBuf.getInt(20) != 0x6801) {
                    return OfficeDecryptResult.Unsupported("Unsupported legacy Word encryption cipher.")
                }
                val keySizeBits = tBuf.getInt(28).let { if (it == 0) 40 else it }
                val keyLenBytes = (keySizeBits / 8).coerceIn(5, 16)
                val saltSize = tBuf.getInt(verifierOff)
                if (saltSize != 16) {
                    return OfficeDecryptResult.Unsupported("Unsupported legacy Word salt length.")
                }
                val salt = tableStream.copyOfRange(verifierOff + 4, verifierOff + 20)
                val encVerifier = tableStream.copyOfRange(verifierOff + 20, verifierOff + 36)
                val encVerifierHash = tableStream.copyOfRange(verifierOff + 40, verifierOff + 60)

                val sha1 = MessageDigest.getInstance("SHA-1")
                sha1.update(salt)
                sha1.update(candidate.toByteArray(Charsets.UTF_16LE))
                val h = sha1.digest()
                val modes = if (keyLenBytes == 5) listOf(true, false) else listOf(false)
                var matchedProvider: ((Int) -> ByteArray)? = null
                for (pad40 in modes) {
                    val vKey = deriveCryptoApiRc4Key(h, 0, keyLenBytes, pad40)
                    val dec = PdfDecryptor.rc4(vKey, encVerifier + encVerifierHash)
                    val expectedHash = MessageDigest.getInstance("SHA-1").digest(dec.copyOfRange(0, 16))
                    if (expectedHash.contentEquals(dec.copyOfRange(16, 36))) {
                        matchedProvider = { block -> deriveCryptoApiRc4Key(h, block, keyLenBytes, pad40) }
                        break
                    }
                }
                matchedProvider
            }
            else -> return OfficeDecryptResult.Unsupported("Unsupported legacy Word encryption version ($vMajor.$vMinor).")
        }

        if (keyForBlock == null) {
            return if (password == null) {
                OfficeDecryptResult.PasswordRequired(DocType.DOC)
            } else {
                OfficeDecryptResult.IncorrectPassword(DocType.DOC)
            }
        }

        val decryptedWord = decryptStream512Chunks(wordDoc, keepPlainPrefix = 0x44, keyForBlock = keyForBlock)
        // Clear fEncrypted (0x0100) in WordDocument FIB flags
        val clearedFlags = flags and 0x0100.inv()
        decryptedWord[0x000A] = (clearedFlags and 0xFF).toByte()
        decryptedWord[0x000B] = ((clearedFlags shr 8) and 0xFF).toByte()

        val decryptedTable = decryptStream512Chunks(tableStream, keepPlainPrefix = 0, keyForBlock = keyForBlock)
        return OfficeDecryptResult.DecryptedLegacyWord(decryptedWord, decryptedTable)
    }

    private fun decryptStream512Chunks(
        data: ByteArray,
        keepPlainPrefix: Int,
        keyForBlock: (Int) -> ByteArray
    ): ByteArray {
        val out = data.copyOf()
        var offset = 0
        var blockIdx = 0
        while (offset < out.size) {
            val end = minOf(offset + 512, out.size)
            val blockKey = keyForBlock(blockIdx)
            val decChunk = PdfDecryptor.rc4(blockKey, out.copyOfRange(offset, end))
            val writeStart = if (offset < keepPlainPrefix) minOf(keepPlainPrefix, end) else offset
            val relStart = writeStart - offset
            if (writeStart < end) {
                System.arraycopy(decChunk, relStart, out, writeStart, end - writeStart)
            }
            offset = end
            blockIdx++
        }
        return out
    }

    // -------------------------------------------------------------------------
    // LEGACY EXCEL (.xls BIFF8 FILEPASS) RC4 DECRYPTION
    // -------------------------------------------------------------------------

    private fun hasBiff8FilePass(workbook: ByteArray): Boolean {
        val buf = ByteBuffer.wrap(workbook).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 0
        var scanned = 0
        while (pos + 4 <= workbook.size && scanned < 64) {
            val id = buf.getShort(pos).toInt() and 0xFFFF
            val len = buf.getShort(pos + 2).toInt() and 0xFFFF
            if (id == 0x002F) return true
            if (id == 0x000A) break
            pos += 4 + len
            scanned++
        }
        return false
    }

    private fun decryptLegacyExcel(workbook: ByteArray, password: String?): OfficeDecryptResult {
        val buf = ByteBuffer.wrap(workbook).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 0
        var filePassOffset = -1
        var filePassLen = 0
        while (pos + 4 <= workbook.size) {
            val id = buf.getShort(pos).toInt() and 0xFFFF
            val len = buf.getShort(pos + 2).toInt() and 0xFFFF
            if (pos + 4 + len > workbook.size) break
            if (id == 0x002F) {
                filePassOffset = pos + 4
                filePassLen = len
                break
            }
            if (id == 0x000A) break
            pos += 4 + len
        }
        if (filePassOffset < 0 || filePassLen < 6) return OfficeDecryptResult.NotEncrypted

        val encType = buf.getShort(filePassOffset).toInt() and 0xFFFF
        if (encType != 0x0001) {
            return if (password == null) {
                OfficeDecryptResult.PasswordRequired(DocType.EXCEL)
            } else {
                OfficeDecryptResult.Unsupported("Legacy Excel XOR obfuscation is not supported offline.")
            }
        }
        val vMajor = buf.getShort(filePassOffset + 2).toInt() and 0xFFFF
        val vMinor = buf.getShort(filePassOffset + 4).toInt() and 0xFFFF
        val candidate = password ?: ""

        val keyForBlock: ((Int) -> ByteArray)? = when {
            vMajor == 1 && vMinor == 1 -> {
                if (filePassLen < 54) return OfficeDecryptResult.Unsupported("Invalid .xls FILEPASS record.")
                val p = filePassOffset + 6
                val salt = workbook.copyOfRange(p, p + 16)
                val encVerifier = workbook.copyOfRange(p + 16, p + 32)
                val encVerifierHash = workbook.copyOfRange(p + 32, p + 48)
                val keyDigest = deriveLegacyRc4Md5Digest(candidate, salt)
                val verifierKey = deriveLegacyRc4Md5BlockKey(keyDigest, 0)
                val dec = PdfDecryptor.rc4(verifierKey, encVerifier + encVerifierHash)
                val expectedHash = MessageDigest.getInstance("MD5").digest(dec.copyOfRange(0, 16))
                if (expectedHash.contentEquals(dec.copyOfRange(16, 32))) {
                    { block -> deriveLegacyRc4Md5BlockKey(keyDigest, block) }
                } else null
            }
            vMajor in 2..4 && vMinor == 2 -> {
                if (filePassLen < 56) return OfficeDecryptResult.Unsupported("Invalid .xls CryptoAPI FILEPASS.")
                val base = filePassOffset + 2
                val headerSize = buf.getInt(base + 8)
                val verifierOff = base + 12 + headerSize
                if (verifierOff + 60 > filePassOffset + filePassLen || buf.getInt(base + 20) != 0x6801) {
                    return OfficeDecryptResult.Unsupported("Unsupported legacy Excel encryption cipher.")
                }
                val keySizeBits = buf.getInt(base + 28).let { if (it == 0) 40 else it }
                val keyLenBytes = (keySizeBits / 8).coerceIn(5, 16)
                val saltSize = buf.getInt(verifierOff)
                if (saltSize != 16) return OfficeDecryptResult.Unsupported("Unsupported .xls salt length.")
                val salt = workbook.copyOfRange(verifierOff + 4, verifierOff + 20)
                val encVerifier = workbook.copyOfRange(verifierOff + 20, verifierOff + 36)
                val encVerifierHash = workbook.copyOfRange(verifierOff + 40, verifierOff + 60)
                val sha1 = MessageDigest.getInstance("SHA-1")
                sha1.update(salt)
                sha1.update(candidate.toByteArray(Charsets.UTF_16LE))
                val h = sha1.digest()
                val modes = if (keyLenBytes == 5) listOf(true, false) else listOf(false)
                var matchedProvider: ((Int) -> ByteArray)? = null
                for (pad40 in modes) {
                    val verifierKey = deriveCryptoApiRc4Key(h, 0, keyLenBytes, pad40)
                    val dec = PdfDecryptor.rc4(verifierKey, encVerifier + encVerifierHash)
                    val expectedHash = MessageDigest.getInstance("SHA-1").digest(dec.copyOfRange(0, 16))
                    if (expectedHash.contentEquals(dec.copyOfRange(16, 36))) {
                        matchedProvider = { block -> deriveCryptoApiRc4Key(h, block, keyLenBytes, pad40) }
                        break
                    }
                }
                matchedProvider
            }
            else -> return OfficeDecryptResult.Unsupported("Unsupported legacy Excel encryption version ($vMajor.$vMinor).")
        }

        if (keyForBlock == null) {
            return if (password == null) {
                OfficeDecryptResult.PasswordRequired(DocType.EXCEL)
            } else {
                OfficeDecryptResult.IncorrectPassword(DocType.EXCEL)
            }
        }

        // Decrypt BIFF8 stream records after FILEPASS in 1024-byte blocks
        val out = workbook.copyOf()
        val afterFilePass = filePassOffset + filePassLen
        var rPos = 0
        var activeBlock = -1
        var rc4StateKey: ByteArray? = null
        val sBox = IntArray(256)
        var sI = 0
        var sJ = 0

        fun seekRc4At(streamOffset: Int) {
            val neededBlock = streamOffset / 1024
            val offsetInBlock = streamOffset % 1024
            if (neededBlock != activeBlock) {
                activeBlock = neededBlock
                rc4StateKey = keyForBlock(neededBlock)
                for (i in 0 until 256) sBox[i] = i
                var j = 0
                val k = rc4StateKey!!
                for (i in 0 until 256) {
                    j = (j + sBox[i] + (k[i % k.size].toInt() and 0xFF)) and 0xFF
                    val tmp = sBox[i]; sBox[i] = sBox[j]; sBox[j] = tmp
                }
                sI = 0
                sJ = 0
                repeat(offsetInBlock) {
                    sI = (sI + 1) and 0xFF
                    sJ = (sJ + sBox[sI]) and 0xFF
                    val tmp = sBox[sI]; sBox[sI] = sBox[sJ]; sBox[sJ] = tmp
                }
            }
        }

        fun xorRangeWithStreamCipher(startOffset: Int, length: Int, encryptData: Boolean) {
            var p = startOffset
            val end = startOffset + length
            while (p < end) {
                seekRc4At(p)
                val blockEnd = minOf(end, ((p / 1024) + 1) * 1024)
                while (p < blockEnd) {
                    sI = (sI + 1) and 0xFF
                    sJ = (sJ + sBox[sI]) and 0xFF
                    val tmp = sBox[sI]; sBox[sI] = sBox[sJ]; sBox[sJ] = tmp
                    val ks = sBox[(sBox[sI] + sBox[sJ]) and 0xFF]
                    if (encryptData) {
                        out[p] = (out[p].toInt() xor ks).toByte()
                    }
                    p++
                }
            }
        }

        while (rPos + 4 <= out.size) {
            val id = buf.getShort(rPos).toInt() and 0xFFFF
            val len = buf.getShort(rPos + 2).toInt() and 0xFFFF
            if (rPos + 4 + len > out.size) break
            // Advance RC4 keystream over the 4-byte record header unconditionally after FILEPASS
            if (rPos >= afterFilePass) {
                xorRangeWithStreamCipher(rPos, 4, encryptData = false)
            }
            val payloadStart = rPos + 4
            if (rPos >= afterFilePass && len > 0) {
                when (id) {
                    // BOF, INTERFACEHDR, EXTSST are NOT encrypted, only advance keystream
                    0x0809, 0x00E1, 0x00FF -> xorRangeWithStreamCipher(payloadStart, len, encryptData = false)
                    // BOUNDSHEET keeps first 4 bytes (lbPlyPos offset) unencrypted!
                    0x0085 -> {
                        val prefix = minOf(4, len)
                        xorRangeWithStreamCipher(payloadStart, prefix, encryptData = false)
                        if (len > 4) {
                            xorRangeWithStreamCipher(payloadStart + 4, len - 4, encryptData = true)
                        }
                    }
                    else -> xorRangeWithStreamCipher(payloadStart, len, encryptData = true)
                }
            }
            rPos = payloadStart + len
        }
        return OfficeDecryptResult.DecryptedLegacyExcel(out)
    }

    private fun hasLegacyPptEncryptionAtom(pptStream: ByteArray?): Boolean {
        if (pptStream == null || pptStream.size < 8) return false
        val buf = ByteBuffer.wrap(pptStream).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 0
        while (pos + 8 <= pptStream.size) {
            val verAndInst = buf.getShort(pos).toInt() and 0xFFFF
            val recVer = verAndInst and 0x000F
            val recType = buf.getShort(pos + 2).toInt() and 0xFFFF
            val recLen = buf.getInt(pos + 4)
            if (recType == 0x2F14) return true
            if (recLen < 0 || pos + 8 + recLen > pptStream.size) break
            if (recVer == 0x0F) {
                pos += 8
            } else {
                pos += 8 + recLen
            }
        }
        return false
    }

    private fun deriveLegacyRc4Md5Digest(password: String, salt16: ByteArray): ByteArray {
        val rawPw = password.toByteArray(Charsets.UTF_16LE)
        val truncPw = if (rawPw.size > 32) rawPw.copyOf(32) else rawPw
        val h0 = MessageDigest.getInstance("MD5").digest(truncPw)
        val md5 = MessageDigest.getInstance("MD5")
        repeat(16) {
            md5.update(h0, 0, 5)
            md5.update(salt16, 0, 16)
        }
        return md5.digest()
    }

    private fun deriveLegacyRc4Md5BlockKey(keyDigest: ByteArray, blockIndex: Int): ByteArray {
        val md5 = MessageDigest.getInstance("MD5")
        md5.update(keyDigest, 0, 5)
        md5.update(byteArrayOf(
            (blockIndex and 0xFF).toByte(),
            ((blockIndex shr 8) and 0xFF).toByte(),
            ((blockIndex shr 16) and 0xFF).toByte(),
            ((blockIndex shr 24) and 0xFF).toByte()
        ))
        return md5.digest()
    }
}
