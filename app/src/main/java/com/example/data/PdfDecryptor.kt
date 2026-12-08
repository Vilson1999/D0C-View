package com.example.data

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.TreeMap
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

sealed interface PdfDecryptResult {
    data object NotEncrypted : PdfDecryptResult
    data object PasswordRequired : PdfDecryptResult
    data object IncorrectPassword : PdfDecryptResult
    data class Decrypted(val bytes: ByteArray) : PdfDecryptResult
    data class Unsupported(val message: String) : PdfDecryptResult
}

/**
 * Pure-Kotlin offline PDF Standard Security Handler decryptor supporting:
 * - RC4 40-bit & 128-bit (R=2, R=3, R=4 /CFM /V2)
 * - AES-128-CBC (R=4 /CFM /AESV2)
 * - AES-256-CBC (R=5 & R=6 ISO 32000-2 Algorithm 2.B /CFM /AESV3)
 * - Automatic silent unlock for owner-only permission-locked PDFs (empty user password "")
 * - Clean xref + uncompressed ObjStm PDF reconstruction so Android PdfRenderer (API 28-36)
 *   and PdfTextStreamExtractor render & select text identically on all Android versions.
 */
object PdfDecryptor {

    private val latin1 = Charsets.ISO_8859_1

    private val PDF_PADDING = byteArrayOf(
        0x28, 0xBF.toByte(), 0x4E, 0x5E, 0x4E, 0x75, 0x8A.toByte(), 0x41,
        0x64, 0x00, 0x4E, 0x56, 0xFF.toByte(), 0xFA.toByte(), 0x01, 0x08,
        0x2E, 0x2E, 0x00, 0xB6.toByte(), 0xD0.toByte(), 0x68, 0x3E, 0x80.toByte(),
        0x2F, 0x0C, 0xA9.toByte(), 0xFE.toByte(), 0x64, 0x53, 0x69, 0x7A
    )

    private val AES_SALT_SUFFIX = byteArrayOf(0x73, 0x41, 0x6C, 0x54) // "sAlT"

    private enum class CryptMethod { NONE, RC4, AES_CBC }

    private data class EncryptParams(
        val encryptObjNum: Int?,
        val v: Int,
        val r: Int,
        val keyLenBytes: Int,
        val p: Int,
        val encryptMetadata: Boolean,
        val o: ByteArray,
        val u: ByteArray,
        val oe: ByteArray?,
        val ue: ByteArray?,
        val fileId0: ByteArray,
        val streamMethod: CryptMethod,
        val stringMethod: CryptMethod
    )

    private data class ScannedObject(
        val objNum: Int,
        val genNum: Int,
        val dictText: String,
        val dictStartOffset: Int,
        val dictEndOffset: Int,
        val streamBytes: ByteArray?,
        val fromObjStm: Boolean = false
    )

    private data class TrailerMeta(
        val rootRef: String?,
        val infoRef: String?,
        val encryptRefObjNum: Int?,
        val encryptInlineDict: String?,
        val fileId0: ByteArray?,
        val idArrayText: String?
    )

    fun isPdfEncrypted(pdfBytes: ByteArray): Boolean {
        if (pdfBytes.size < 32) return false
        val scanResult = scanPdfStructure(pdfBytes)
        return scanResult.trailer.encryptRefObjNum != null ||
            scanResult.trailer.encryptInlineDict != null
    }

    fun decrypt(pdfBytes: ByteArray, password: String?): PdfDecryptResult {
        if (pdfBytes.isEmpty()) return PdfDecryptResult.NotEncrypted
        val structure = scanPdfStructure(pdfBytes)
        val trailer = structure.trailer
        val encryptDict = when {
            trailer.encryptRefObjNum != null -> structure.objects[trailer.encryptRefObjNum]?.dictText
            trailer.encryptInlineDict != null -> trailer.encryptInlineDict
            else -> null
        } ?: return PdfDecryptResult.NotEncrypted

        val filterName = extractNameEntry(encryptDict, "/Filter")
        if (filterName != null && filterName != "Standard") {
            return PdfDecryptResult.Unsupported(
                "Unsupported PDF security handler (/$filterName). Only password-protected PDFs are supported offline."
            )
        }

        val params = parseEncryptParams(
            encryptDict = encryptDict,
            encryptObjNum = trailer.encryptRefObjNum,
            fileId0 = trailer.fileId0 ?: ByteArray(0)
        ) ?: return PdfDecryptResult.Unsupported("Unsupported PDF encryption version or cipher.")

        val fileKey = if (password == null) {
            // Silently check empty user password first for permission-only locked PDFs
            resolveFileKey(params, "") ?: return PdfDecryptResult.PasswordRequired
        } else {
            resolveFileKey(params, password) ?: return PdfDecryptResult.IncorrectPassword
        }

        val rebuilt = runCatching {
            rebuildDecryptedPdf(structure, params, fileKey)
        }.getOrElse { err ->
            return PdfDecryptResult.Unsupported(
                "Failed to decrypt PDF structure: ${err.localizedMessage ?: "Unsupported format"}"
            )
        }
        return PdfDecryptResult.Decrypted(rebuilt)
    }

    private data class PdfStructure(
        val objects: LinkedHashMap<Int, ScannedObject>,
        val trailer: TrailerMeta
    )

    private fun scanPdfStructure(bytes: ByteArray): PdfStructure {
        val text = String(bytes, latin1)
        val objects = LinkedHashMap<Int, ScannedObject>()
        val objRegex = Regex("""(?:^|[\r\n\s])(\d+)\s+(\d+)\s+obj\b""")

        var searchPos = 0
        while (searchPos < text.length) {
            val match = objRegex.find(text, searchPos) ?: break
            val objNum = match.groupValues[1].toIntOrNull()
            val genNum = match.groupValues[2].toIntOrNull() ?: 0
            val bodyStart = match.range.last + 1
            if (objNum == null || bodyStart >= bytes.size) {
                searchPos = match.range.last + 1
                continue
            }

            val nextObjOrStream = findObjectContentOrStream(bytes, text, bodyStart)
            if (nextObjOrStream.hasStream) {
                val dictText = text.substring(bodyStart, nextObjOrStream.streamKeywordIdx)
                val streamStart = nextObjOrStream.streamDataStart
                val streamEnd = findStreamEndOffset(bytes, text, dictText, streamStart)
                val streamBytes = if (streamEnd > streamStart) {
                    bytes.copyOfRange(streamStart, streamEnd)
                } else {
                    ByteArray(0)
                }
                objects[objNum] = ScannedObject(
                    objNum = objNum,
                    genNum = genNum,
                    dictText = dictText,
                    dictStartOffset = bodyStart,
                    dictEndOffset = nextObjOrStream.streamKeywordIdx,
                    streamBytes = streamBytes
                )
                val afterEndObj = text.indexOf("endobj", streamEnd)
                searchPos = if (afterEndObj >= 0) afterEndObj + 6 else streamEnd + 9
            } else {
                val endObjIdx = nextObjOrStream.endObjIdx
                val dictText = if (endObjIdx > bodyStart) text.substring(bodyStart, endObjIdx) else ""
                objects[objNum] = ScannedObject(
                    objNum = objNum,
                    genNum = genNum,
                    dictText = dictText,
                    dictStartOffset = bodyStart,
                    dictEndOffset = endObjIdx.coerceAtLeast(bodyStart),
                    streamBytes = null
                )
                searchPos = (endObjIdx + 6).coerceAtLeast(bodyStart + 1)
            }
        }

        val trailer = extractLatestTrailerMeta(text, objects)
        return PdfStructure(objects = objects, trailer = trailer)
    }

    private data class ObjContentLocation(
        val hasStream: Boolean,
        val streamKeywordIdx: Int = -1,
        val streamDataStart: Int = -1,
        val endObjIdx: Int = -1
    )

    private fun findObjectContentOrStream(
        bytes: ByteArray,
        text: String,
        bodyStart: Int
    ): ObjContentLocation {
        var i = bodyStart
        var parenDepth = 0
        var hexOpen = false
        val len = text.length
        while (i < len) {
            val c = text[i]
            when {
                parenDepth > 0 -> {
                    if (c == '\\' && i + 1 < len) {
                        i += 2
                        continue
                    } else if (c == '(') {
                        parenDepth++
                    } else if (c == ')') {
                        parenDepth--
                    }
                    i++
                }
                hexOpen -> {
                    if (c == '>') hexOpen = false
                    i++
                }
                c == '(' -> {
                    parenDepth = 1
                    i++
                }
                c == '<' -> {
                    if (i + 1 < len && text[i + 1] == '<') {
                        i += 2
                    } else {
                        hexOpen = true
                        i++
                    }
                }
                c == '%' -> {
                    while (i < len && text[i] != '\r' && text[i] != '\n') i++
                }
                c == 's' && text.startsWith("stream", i) -> {
                    val beforeOk = i == bodyStart || text[i - 1].isWhitespace() || text[i - 1] == '>'
                    val afterIdx = i + 6
                    val afterOk = afterIdx < len && (text[afterIdx] == '\r' || text[afterIdx] == '\n')
                    if (beforeOk && afterOk) {
                        var dataStart = afterIdx
                        if (dataStart < bytes.size && bytes[dataStart] == '\r'.code.toByte()) dataStart++
                        if (dataStart < bytes.size && bytes[dataStart] == '\n'.code.toByte()) dataStart++
                        return ObjContentLocation(
                            hasStream = true,
                            streamKeywordIdx = i,
                            streamDataStart = dataStart
                        )
                    }
                    i += 6
                }
                c == 'e' && text.startsWith("endobj", i) -> {
                    val beforeOk = i == bodyStart || text[i - 1].isWhitespace() ||
                        text[i - 1] in ">])"
                    val afterIdx = i + 6
                    val afterOk = afterIdx >= len || text[afterIdx].isWhitespace() || text[afterIdx] == '%'
                    if (beforeOk && afterOk) {
                        return ObjContentLocation(hasStream = false, endObjIdx = i)
                    }
                    i += 6
                }
                else -> i++
            }
        }
        return ObjContentLocation(hasStream = false, endObjIdx = len)
    }

    private fun findStreamEndOffset(
        bytes: ByteArray,
        text: String,
        dictText: String,
        streamStart: Int
    ): Int {
        // Prefer direct integer /Length when valid so "endstream" inside binary data can't fool scanning
        val directLen = Regex("""/Length\s+(\d+)(?!\s+\d+\s+R)\b""")
            .find(dictText)?.groupValues?.get(1)?.toIntOrNull()
        if (directLen != null && directLen >= 0 && streamStart + directLen < bytes.size) {
            var check = streamStart + directLen
            while (check < bytes.size && check < streamStart + directLen + 4 &&
                (bytes[check] == '\r'.code.toByte() || bytes[check] == '\n'.code.toByte() || bytes[check] == ' '.code.toByte())
            ) {
                check++
            }
            if (text.startsWith("endstream", check)) {
                return streamStart + directLen
            }
        }

        // Fallback search for endstream keyword
        var search = streamStart
        while (search < text.length) {
            val idx = text.indexOf("endstream", search)
            if (idx < 0) return streamStart
            val afterIdx = idx + 9
            val nextOk = afterIdx >= text.length || text[afterIdx].isWhitespace() ||
                text.startsWith("endobj", afterIdx)
            if (nextOk) {
                var trimmed = idx
                if (trimmed > streamStart && bytes[trimmed - 1] == '\n'.code.toByte()) trimmed--
                if (trimmed > streamStart && bytes[trimmed - 1] == '\r'.code.toByte()) trimmed--
                return trimmed
            }
            search = idx + 9
        }
        return streamStart
    }

    private fun extractLatestTrailerMeta(
        text: String,
        objects: Map<Int, ScannedObject>
    ): TrailerMeta {
        // Collect candidate trailer dicts in file order: classic "trailer << ... >>" and "/Type /XRef" streams
        val candidates = mutableListOf<String>()

        var pos = 0
        while (pos < text.length) {
            val trIdx = text.indexOf("trailer", pos)
            if (trIdx < 0) break
            val beforeOk = trIdx == 0 || text[trIdx - 1].isWhitespace()
            if (beforeOk) {
                val dictStart = text.indexOf("<<", trIdx + 7)
                if (dictStart in (trIdx + 7)..(trIdx + 64)) {
                    val dictEnd = findBalancedDictEnd(text, dictStart)
                    if (dictEnd > dictStart) {
                        candidates.add(text.substring(dictStart, dictEnd))
                    }
                }
            }
            pos = trIdx + 7
        }

        for (obj in objects.values) {
            if (Regex("""/Type\s*/XRef\b""").containsMatchIn(obj.dictText)) {
                candidates.add(obj.dictText)
            }
        }

        var rootRef: String? = null
        var infoRef: String? = null
        var encryptRef: Int? = null
        var encryptInline: String? = null
        var fileId0: ByteArray? = null
        var idArrayText: String? = null

        val refRootRegex = Regex("""/Root\s+(\d+\s+\d+\s+R)""")
        val refInfoRegex = Regex("""/Info\s+(\d+\s+\d+\s+R)""")
        val refEncryptRegex = Regex("""/Encrypt\s+(\d+)\s+\d+\s+R""")

        for (dict in candidates) {
            refRootRegex.find(dict)?.let { rootRef = it.groupValues[1] }
            refInfoRegex.find(dict)?.let { infoRef = it.groupValues[1] }
            val encRefMatch = refEncryptRegex.find(dict)
            if (encRefMatch != null) {
                encryptRef = encRefMatch.groupValues[1].toIntOrNull()
                encryptInline = null
            } else if (dict.contains("/Encrypt")) {
                val inline = extractSubDict(dict, "/Encrypt")
                if (inline != null) {
                    encryptInline = inline
                    encryptRef = null
                }
            }
            extractFirstIdElement(dict)?.let { (idBytes, fullArrayText) ->
                fileId0 = idBytes
                idArrayText = fullArrayText
            }
        }

        return TrailerMeta(
            rootRef = rootRef,
            infoRef = infoRef,
            encryptRefObjNum = encryptRef,
            encryptInlineDict = encryptInline,
            fileId0 = fileId0,
            idArrayText = idArrayText
        )
    }

    private fun findBalancedDictEnd(text: String, openDoubleAngleIdx: Int): Int {
        var depth = 0
        var i = openDoubleAngleIdx
        var parenDepth = 0
        val len = text.length
        while (i < len) {
            val c = text[i]
            if (parenDepth > 0) {
                if (c == '\\' && i + 1 < len) {
                    i += 2; continue
                }
                if (c == '(') parenDepth++
                else if (c == ')') parenDepth--
                i++
                continue
            }
            when {
                c == '(' -> { parenDepth = 1; i++ }
                c == '<' && i + 1 < len && text[i + 1] == '<' -> { depth++; i += 2 }
                c == '>' && i + 1 < len && text[i + 1] == '>' -> {
                    depth--
                    i += 2
                    if (depth <= 0) return i
                }
                else -> i++
            }
        }
        return -1
    }

    private fun extractSubDict(dictText: String, key: String): String? {
        val idx = dictText.indexOf(key)
        if (idx < 0) return null
        var p = idx + key.length
        while (p < dictText.length && dictText[p].isWhitespace()) p++
        if (p + 1 >= dictText.length || dictText[p] != '<' || dictText[p + 1] != '<') return null
        val end = findBalancedDictEnd(dictText, p)
        return if (end > p) dictText.substring(p, end) else null
    }

    private fun extractFirstIdElement(dictText: String): Pair<ByteArray, String>? {
        val idx = dictText.indexOf("/ID")
        if (idx < 0) return null
        var p = idx + 3
        while (p < dictText.length && dictText[p].isWhitespace()) p++
        if (p >= dictText.length || dictText[p] != '[') return null
        val arrStart = p
        p++
        while (p < dictText.length && dictText[p].isWhitespace()) p++
        if (p >= dictText.length) return null
        val firstBytes = when (dictText[p]) {
            '<' -> {
                val endHex = dictText.indexOf('>', p + 1)
                if (endHex < 0) return null
                decodeHexBytes(dictText.substring(p + 1, endHex))
            }
            '(' -> decodeLiteralPdfBytes(dictText, p).first
            else -> return null
        }
        val arrClose = findArrayClose(dictText, arrStart) ?: return null
        return firstBytes to dictText.substring(arrStart, arrClose)
    }

    private fun findArrayClose(text: String, openBracketIdx: Int): Int? {
        var i = openBracketIdx + 1
        var paren = 0
        while (i < text.length) {
            val c = text[i]
            if (paren > 0) {
                if (c == '\\' && i + 1 < text.length) { i += 2; continue }
                if (c == '(') paren++ else if (c == ')') paren--
                i++; continue
            }
            when (c) {
                '(' -> { paren = 1; i++ }
                ']' -> return i + 1
                else -> i++
            }
        }
        return null
    }

    private fun parseEncryptParams(
        encryptDict: String,
        encryptObjNum: Int?,
        fileId0: ByteArray
    ): EncryptParams? {
        val v = extractIntEntry(encryptDict, "/V") ?: return null
        val r = extractIntEntry(encryptDict, "/R") ?: when (v) {
            1 -> 2
            2 -> 3
            4 -> 4
            5 -> 5
            else -> return null
        }
        if (v !in setOf(1, 2, 4, 5) || r !in 2..6) return null

        val p = extractSignedIntEntry(encryptDict, "/P") ?: 0
        val encryptMetadata = !Regex("""/EncryptMetadata\s+false\b""").containsMatchIn(encryptDict)

        val o = extractPdfStringValueBytes(encryptDict, "/O") ?: return null
        val u = extractPdfStringValueBytes(encryptDict, "/U") ?: return null
        val oe = extractPdfStringValueBytes(encryptDict, "/OE")
        val ue = extractPdfStringValueBytes(encryptDict, "/UE")

        val cfSection = extractSubDict(encryptDict, "/CF")
        val stmFilterName = extractNameEntry(encryptDict, "/StmF") ?: "Identity"
        val strFilterName = extractNameEntry(encryptDict, "/StrF") ?: "Identity"

        val streamMethod: CryptMethod
        val stringMethod: CryptMethod
        val lengthBits: Int

        if (r <= 3) {
            streamMethod = CryptMethod.RC4
            stringMethod = CryptMethod.RC4
            lengthBits = if (v == 1) 40 else (extractIntEntry(encryptDict, "/Length") ?: 128)
        } else {
            fun resolveCfMethod(filterName: String): Pair<CryptMethod, Int?> {
                if (filterName == "Identity") return CryptMethod.NONE to null
                val filterDict = cfSection?.let { extractSubDict(it, "/$filterName") } ?: cfSection
                val cfm = filterDict?.let { extractNameEntry(it, "/CFM") }
                val cfLen = filterDict?.let { extractIntEntry(it, "/Length") }
                val method = when (cfm) {
                    "V2" -> CryptMethod.RC4
                    "AESV2" -> CryptMethod.AES_CBC
                    "AESV3" -> CryptMethod.AES_CBC
                    "None" -> CryptMethod.NONE
                    else -> if (r >= 5) CryptMethod.AES_CBC else CryptMethod.RC4
                }
                return method to cfLen
            }
            val (stmM, stmLen) = resolveCfMethod(stmFilterName)
            val (strM, strLen) = resolveCfMethod(strFilterName)
            streamMethod = stmM
            stringMethod = strM
            val rawLen = extractIntEntry(encryptDict, "/Length") ?: stmLen ?: strLen ?: if (r >= 5) 256 else 128
            // Standard Security Handler: Length in /CF for V=4 AESV2 can be expressed in bytes (16) instead of bits (128)
            lengthBits = if (rawLen in 5..32) rawLen * 8 else rawLen
        }

        val keyLenBytes = when {
            r >= 5 -> 32
            v == 1 -> 5
            else -> (lengthBits / 8).coerceIn(5, 32)
        }

        if (r <= 4 && (o.size < 32 || u.size < 32)) return null
        if (r >= 5 && (o.size < 48 || u.size < 48 || oe == null || ue == null)) return null

        return EncryptParams(
            encryptObjNum = encryptObjNum,
            v = v,
            r = r,
            keyLenBytes = keyLenBytes,
            p = p,
            encryptMetadata = encryptMetadata,
            o = o,
            u = u,
            oe = oe,
            ue = ue,
            fileId0 = fileId0,
            streamMethod = streamMethod,
            stringMethod = stringMethod
        )
    }

    private fun extractPdfStringValueBytes(dictText: String, key: String): ByteArray? {
        val regex = Regex("""${Regex.escape(key)}(?=[\s(<])""")
        val m = regex.find(dictText) ?: return null
        var p = m.range.last + 1
        while (p < dictText.length && dictText[p].isWhitespace()) p++
        if (p >= dictText.length) return null
        return when (dictText[p]) {
            '<' -> {
                if (p + 1 < dictText.length && dictText[p + 1] == '<') return null
                val endHex = dictText.indexOf('>', p + 1)
                if (endHex < 0) null else decodeHexBytes(dictText.substring(p + 1, endHex))
            }
            '(' -> decodeLiteralPdfBytes(dictText, p).first
            else -> null
        }
    }

    private fun extractNameEntry(dictText: String, key: String): String? =
        Regex("""${Regex.escape(key)}\s*/([A-Za-z0-9_+.-]+)""")
            .find(dictText)?.groupValues?.get(1)

    private fun extractIntEntry(dictText: String, key: String): Int? =
        Regex("""${Regex.escape(key)}\s+(-?\d+)(?!\s+\d+\s+R)\b""")
            .find(dictText)?.groupValues?.get(1)?.toIntOrNull()

    private fun extractSignedIntEntry(dictText: String, key: String): Int? =
        Regex("""${Regex.escape(key)}\s+(-?\d+)\b""")
            .find(dictText)?.groupValues?.get(1)?.toIntOrNull()

    // -------------------------------------------------------------------------
    // KEY DERIVATION & PASSWORD VERIFICATION (Algorithms 2, 3, 6, 7 & 2.A/2.B)
    // -------------------------------------------------------------------------

    private fun resolveFileKey(params: EncryptParams, password: String): ByteArray? {
        return when {
            params.r in 2..4 -> resolveKeyR234(params, password)
            params.r == 5 -> resolveKeyR5(params, password)
            params.r == 6 -> resolveKeyR6(params, password)
            else -> null
        }
    }

    private fun padPdfPassword(password: String): ByteArray {
        val raw = password.toByteArray(latin1)
        val out = ByteArray(32)
        val copyLen = minOf(raw.size, 32)
        System.arraycopy(raw, 0, out, 0, copyLen)
        if (copyLen < 32) {
            System.arraycopy(PDF_PADDING, 0, out, copyLen, 32 - copyLen)
        }
        return out
    }

    private fun deriveFileKeyFromUserPadded(params: EncryptParams, paddedUserPw: ByteArray): ByteArray {
        val md5 = MessageDigest.getInstance("MD5")
        md5.update(paddedUserPw)
        md5.update(params.o, 0, minOf(params.o.size, 32))
        val pBytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(params.p).array()
        md5.update(pBytes)
        md5.update(params.fileId0)
        if (params.r >= 4 && !params.encryptMetadata) {
            md5.update(byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()))
        }
        var digest = md5.digest()
        val keyLen = params.keyLenBytes.coerceIn(5, 16)
        if (params.r >= 3) {
            repeat(50) {
                md5.reset()
                md5.update(digest, 0, keyLen)
                digest = md5.digest()
            }
        }
        return digest.copyOf(keyLen)
    }

    private fun verifyUserKeyR234(params: EncryptParams, fileKey: ByteArray): Boolean {
        return if (params.r == 2) {
            val expected = rc4(fileKey, PDF_PADDING)
            expected.copyOf(32).contentEquals(params.u.copyOf(32))
        } else {
            val md5 = MessageDigest.getInstance("MD5")
            md5.update(PDF_PADDING)
            md5.update(params.fileId0)
            var d = rc4(fileKey, md5.digest())
            for (i in 1..19) {
                val modKey = ByteArray(fileKey.size) { idx -> (fileKey[idx].toInt() xor i).toByte() }
                d = rc4(modKey, d)
            }
            for (b in 0 until 16) {
                if (d[b] != params.u[b]) return false
            }
            true
        }
    }

    private fun resolveKeyR234(params: EncryptParams, password: String): ByteArray? {
        // 1. Check User password
        val padded = padPdfPassword(password)
        val userCandidate = deriveFileKeyFromUserPadded(params, padded)
        if (verifyUserKeyR234(params, userCandidate)) return userCandidate

        // 2. Check Owner password (Algorithm 3 & 7)
        val md5 = MessageDigest.getInstance("MD5")
        md5.update(padded)
        var ownerDigest = md5.digest()
        val keyLen = params.keyLenBytes.coerceIn(5, 16)
        if (params.r >= 3) {
            repeat(50) {
                md5.reset()
                md5.update(ownerDigest, 0, keyLen)
                ownerDigest = md5.digest()
            }
        }
        val ownerKey = ownerDigest.copyOf(keyLen)
        var recoveredUser = params.o.copyOf(32)
        if (params.r == 2) {
            recoveredUser = rc4(ownerKey, recoveredUser)
        } else {
            for (i in 19 downTo 0) {
                val modKey = ByteArray(keyLen) { idx -> (ownerKey[idx].toInt() xor i).toByte() }
                recoveredUser = rc4(modKey, recoveredUser)
            }
        }
        val ownerCandidate = deriveFileKeyFromUserPadded(params, recoveredUser)
        return if (verifyUserKeyR234(params, ownerCandidate)) ownerCandidate else null
    }

    private fun resolveKeyR5(params: EncryptParams, password: String): ByteArray? {
        val pwBytes = password.toByteArray(Charsets.UTF_8).let {
            if (it.size > 127) it.copyOf(127) else it
        }
        val sha256 = MessageDigest.getInstance("SHA-256")

        // Check User password
        val uValSalt = params.u.copyOfRange(32, 40)
        sha256.update(pwBytes)
        sha256.update(uValSalt)
        val uHash = sha256.digest()
        if (uHash.contentEquals(params.u.copyOfRange(0, 32))) {
            val uKeySalt = params.u.copyOfRange(40, 48)
            sha256.reset()
            sha256.update(pwBytes)
            sha256.update(uKeySalt)
            val wrapKey = sha256.digest()
            return decryptAesCbcNoPaddingZeroIv(wrapKey, params.ue!!.copyOf(32))
        }

        // Check Owner password
        val uFull48 = params.u.copyOfRange(0, 48)
        val oValSalt = params.o.copyOfRange(32, 40)
        sha256.reset()
        sha256.update(pwBytes)
        sha256.update(oValSalt)
        sha256.update(uFull48)
        val oHash = sha256.digest()
        if (oHash.contentEquals(params.o.copyOfRange(0, 32))) {
            val oKeySalt = params.o.copyOfRange(40, 48)
            sha256.reset()
            sha256.update(pwBytes)
            sha256.update(oKeySalt)
            sha256.update(uFull48)
            val wrapKey = sha256.digest()
            return decryptAesCbcNoPaddingZeroIv(wrapKey, params.oe!!.copyOf(32))
        }
        return null
    }

    private fun resolveKeyR6(params: EncryptParams, password: String): ByteArray? {
        val pwBytes = password.toByteArray(Charsets.UTF_8).let {
            if (it.size > 127) it.copyOf(127) else it
        }

        // Check User password
        val uValHash = computeR6Hash(pwBytes, params.u.copyOfRange(32, 40), ByteArray(0))
        if (uValHash.contentEquals(params.u.copyOfRange(0, 32))) {
            val wrapKey = computeR6Hash(pwBytes, params.u.copyOfRange(40, 48), ByteArray(0))
            return decryptAesCbcNoPaddingZeroIv(wrapKey, params.ue!!.copyOf(32))
        }

        // Check Owner password
        val uFull48 = params.u.copyOfRange(0, 48)
        val oValHash = computeR6Hash(pwBytes, params.o.copyOfRange(32, 40), uFull48)
        if (oValHash.contentEquals(params.o.copyOfRange(0, 32))) {
            val wrapKey = computeR6Hash(pwBytes, params.o.copyOfRange(40, 48), uFull48)
            return decryptAesCbcNoPaddingZeroIv(wrapKey, params.oe!!.copyOf(32))
        }
        return null
    }

    /** ISO 32000-2 Algorithm 2.B hash for PDF R=6 */
    private fun computeR6Hash(
        passwordBytes: ByteArray,
        salt8: ByteArray,
        userKey48: ByteArray
    ): ByteArray {
        val sha256 = MessageDigest.getInstance("SHA-256")
        sha256.update(passwordBytes)
        sha256.update(salt8)
        if (userKey48.isNotEmpty()) sha256.update(userKey48)
        var k = sha256.digest()

        var round = 0
        while (true) {
            val blockLen = passwordBytes.size + k.size + userKey48.size
            val k1 = ByteArray(blockLen * 64)
            var off = 0
            repeat(64) {
                System.arraycopy(passwordBytes, 0, k1, off, passwordBytes.size)
                off += passwordBytes.size
                System.arraycopy(k, 0, k1, off, k.size)
                off += k.size
                if (userKey48.isNotEmpty()) {
                    System.arraycopy(userKey48, 0, k1, off, userKey48.size)
                    off += userKey48.size
                }
            }

            val cipher = Cipher.getInstance("AES/CBC/NoPadding")
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(k.copyOfRange(0, 16), "AES"),
                IvParameterSpec(k.copyOfRange(16, 32))
            )
            val e = cipher.doFinal(k1)

            val mod3 = BigInteger(1, e.copyOfRange(0, 16)).mod(BigInteger.valueOf(3)).toInt()
            val alg = when (mod3) {
                0 -> "SHA-256"
                1 -> "SHA-384"
                else -> "SHA-512"
            }
            k = MessageDigest.getInstance(alg).digest(e)
            round++
            val lastByte = e[e.lastIndex].toInt() and 0xFF
            if (round >= 64 && lastByte <= round - 32) {
                break
            }
        }
        return k.copyOf(32)
    }

    private fun decryptAesCbcNoPaddingZeroIv(key: ByteArray, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ByteArray(16)))
        return cipher.doFinal(data)
    }

    // -------------------------------------------------------------------------
    // OBJECT / STREAM DECRYPTION & PDF RECONSTRUCTION
    // -------------------------------------------------------------------------

    private fun deriveObjectKey(
        params: EncryptParams,
        fileKey: ByteArray,
        objNum: Int,
        genNum: Int,
        isAes: Boolean
    ): ByteArray {
        if (params.r >= 5) return fileKey
        val md5 = MessageDigest.getInstance("MD5")
        md5.update(fileKey)
        md5.update(byteArrayOf(
            (objNum and 0xFF).toByte(),
            ((objNum shr 8) and 0xFF).toByte(),
            ((objNum shr 16) and 0xFF).toByte(),
            (genNum and 0xFF).toByte(),
            ((genNum shr 8) and 0xFF).toByte()
        ))
        if (isAes) {
            md5.update(AES_SALT_SUFFIX)
        }
        val keyLen = minOf(fileKey.size + 5, 16)
        return md5.digest().copyOf(keyLen)
    }

    private fun decryptPayload(
        params: EncryptParams,
        fileKey: ByteArray,
        objNum: Int,
        genNum: Int,
        method: CryptMethod,
        encrypted: ByteArray
    ): ByteArray {
        if (encrypted.isEmpty() || method == CryptMethod.NONE) return encrypted
        val isAes = method == CryptMethod.AES_CBC
        val objKey = deriveObjectKey(params, fileKey, objNum, genNum, isAes)
        return when (method) {
            CryptMethod.NONE -> encrypted
            CryptMethod.RC4 -> rc4(objKey, encrypted)
            CryptMethod.AES_CBC -> decryptAesCbcIvPrefixed(objKey, encrypted)
        }
    }

    private fun decryptAesCbcIvPrefixed(key: ByteArray, data: ByteArray): ByteArray {
        if (data.size < 16) return ByteArray(0)
        val iv = data.copyOfRange(0, 16)
        val ctLen = ((data.size - 16) / 16) * 16
        if (ctLen <= 0) return ByteArray(0)
        val cipherText = data.copyOfRange(16, 16 + ctLen)
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        val plain = cipher.doFinal(cipherText)
        if (plain.isEmpty()) return plain
        val pad = plain[plain.lastIndex].toInt() and 0xFF
        if (pad in 1..16 && pad <= plain.size) {
            var validPad = true
            for (i in (plain.size - pad) until plain.size) {
                if ((plain[i].toInt() and 0xFF) != pad) {
                    validPad = false
                    break
                }
            }
            if (validPad) {
                return plain.copyOf(plain.size - pad)
            }
        }
        return plain
    }

    private fun rebuildDecryptedPdf(
        structure: PdfStructure,
        params: EncryptParams,
        fileKey: ByteArray
    ): ByteArray {
        val finalObjects = TreeMap<Int, Pair<String, ByteArray?>>()
        val gens = HashMap<Int, Int>()

        for ((objNum, obj) in structure.objects) {
            if (objNum == params.encryptObjNum) continue
            if (Regex("""/Type\s*/XRef\b""").containsMatchIn(obj.dictText)) continue

            // Decrypt strings inside non-ObjStm dictionaries
            val decryptedDict = decryptPdfStringsInDict(
                dictText = obj.dictText,
                params = params,
                fileKey = fileKey,
                objNum = objNum,
                genNum = obj.genNum
            )

            val rawStream = obj.streamBytes
            if (rawStream != null) {
                val skipMeta = !params.encryptMetadata &&
                    Regex("""/Type\s*/Metadata\b""").containsMatchIn(decryptedDict)
                val isIdentityCrypt = Regex("""/Filter\b.*?/Crypt\b""").containsMatchIn(decryptedDict) &&
                    Regex("""/Name\s*/Identity\b""").containsMatchIn(decryptedDict)
                val decryptedStream = if (skipMeta || isIdentityCrypt) {
                    rawStream
                } else {
                    decryptPayload(params, fileKey, objNum, obj.genNum, params.streamMethod, rawStream)
                }

                // Unpack decrypted /ObjStm into top-level indirect objects so classic xref indexes everything cleanly
                if (Regex("""/Type\s*/ObjStm\b""").containsMatchIn(decryptedDict)) {
                    val unpacked = unpackObjectStream(decryptedDict, decryptedStream)
                    if (unpacked != null) {
                        for ((innerId, innerBody) in unpacked) {
                            if (innerId != params.encryptObjNum) {
                                finalObjects[innerId] = innerBody to null
                                gens[innerId] = 0
                            }
                        }
                        continue
                    }
                }

                val updatedDict = updateStreamLengthInDict(decryptedDict, decryptedStream.size)
                finalObjects[objNum] = updatedDict to decryptedStream
                gens[objNum] = obj.genNum
            } else {
                finalObjects[objNum] = decryptedDict to null
                gens[objNum] = obj.genNum
            }
        }

        val out = ByteArrayOutputStream(256 * 1024)
        out.write("%PDF-1.7\n".toByteArray(latin1))
        out.write(byteArrayOf('%'.code.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))

        val offsets = HashMap<Int, Int>(finalObjects.size)
        for ((objNum, pair) in finalObjects) {
            val (bodyText, streamBytes) = pair
            val gen = gens[objNum] ?: 0
            offsets[objNum] = out.size()
            out.write("$objNum $gen obj\n".toByteArray(latin1))
            out.write(bodyText.trim().toByteArray(latin1))
            if (streamBytes != null) {
                out.write("\nstream\n".toByteArray(latin1))
                out.write(streamBytes)
                out.write("\nendstream".toByteArray(latin1))
            }
            out.write("\nendobj\n".toByteArray(latin1))
        }

        val maxObjId = finalObjects.keys.maxOrNull() ?: 0
        val xrefSize = maxObjId + 1
        val xrefOffset = out.size()
        out.write("xref\n0 $xrefSize\n".toByteArray(latin1))
        out.write("0000000000 65535 f \n".toByteArray(latin1))
        for (id in 1..maxObjId) {
            val off = offsets[id]
            if (off != null) {
                val gen = (gens[id] ?: 0).coerceIn(0, 65535)
                out.write(String.format(Locale.US, "%010d %05d n \n", off, gen).toByteArray(latin1))
            } else {
                out.write("0000000000 65535 f \n".toByteArray(latin1))
            }
        }

        val trailer = structure.trailer
        val trailerDict = buildString {
            append("trailer\n<< /Size ").append(xrefSize)
            trailer.rootRef?.let { append(" /Root ").append(it) }
            trailer.infoRef?.let { append(" /Info ").append(it) }
            trailer.idArrayText?.let { append(" /ID ").append(it) }
            append(" >>\nstartxref\n")
            append(xrefOffset)
            append("\n%%EOF\n")
        }
        out.write(trailerDict.toByteArray(latin1))
        return out.toByteArray()
    }

    private fun unpackObjectStream(dictText: String, decryptedStream: ByteArray): List<Pair<Int, String>>? {
        val n = extractIntEntry(dictText, "/N") ?: return null
        val first = extractIntEntry(dictText, "/First") ?: return null
        val decoded = PdfTextStreamExtractor.decodeStream(dictText, decryptedStream)
        if (first <= 0 || first > decoded.size) return null
        val headerTokens = String(decoded, 0, first, latin1).trim().split(Regex("\\s+"))
        val pairs = ArrayList<Pair<Int, Int>>(n.coerceAtMost(headerTokens.size / 2))
        var k = 0
        while (k + 1 < headerTokens.size && pairs.size < n) {
            val id = headerTokens[k].toIntOrNull()
            val relOff = headerTokens[k + 1].toIntOrNull()
            if (id != null && relOff != null) {
                pairs.add(id to (first + relOff))
            }
            k += 2
        }
        val sortedPairs = pairs.sortedBy { it.second }
        val out = ArrayList<Pair<Int, String>>(sortedPairs.size)
        for (idx in sortedPairs.indices) {
            val (id, start) = sortedPairs[idx]
            val end = if (idx + 1 < sortedPairs.size) sortedPairs[idx + 1].second else decoded.size
            if (start in first..decoded.size && end in start..decoded.size) {
                out.add(id to String(decoded, start, end - start, latin1))
            }
        }
        return out
    }

    private fun decryptPdfStringsInDict(
        dictText: String,
        params: EncryptParams,
        fileKey: ByteArray,
        objNum: Int,
        genNum: Int
    ): String {
        if (params.stringMethod == CryptMethod.NONE) return dictText
        val out = StringBuilder(dictText.length)
        var i = 0
        val len = dictText.length
        while (i < len) {
            val c = dictText[i]
            when {
                c == '(' -> {
                    val (rawBytes, nextIdx) = decodeLiteralPdfBytes(dictText, i)
                    val dec = decryptPayload(params, fileKey, objNum, genNum, params.stringMethod, rawBytes)
                    out.append(encodeHexPdfString(dec))
                    i = nextIdx
                }
                c == '<' -> {
                    if (i + 1 < len && dictText[i + 1] == '<') {
                        out.append("<<")
                        i += 2
                    } else {
                        val endHex = dictText.indexOf('>', i + 1)
                        if (endHex < 0) {
                            out.append(dictText.substring(i))
                            break
                        }
                        val rawBytes = decodeHexBytes(dictText.substring(i + 1, endHex))
                        val dec = decryptPayload(params, fileKey, objNum, genNum, params.stringMethod, rawBytes)
                        out.append(encodeHexPdfString(dec))
                        i = endHex + 1
                    }
                }
                c == '%' -> {
                    val lineEnd = dictText.indexOf('\n', i)
                    if (lineEnd < 0) {
                        out.append(dictText.substring(i))
                        break
                    } else {
                        out.append(dictText, i, lineEnd + 1)
                        i = lineEnd + 1
                    }
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun encodeHexPdfString(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2 + 2)
        sb.append('<')
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX_CHARS[v ushr 4])
            sb.append(HEX_CHARS[v and 0x0F])
        }
        sb.append('>')
        return sb.toString()
    }

    private fun updateStreamLengthInDict(dictText: String, newLength: Int): String {
        val replaced = Regex("""/Length\s+(?:\d+\s+\d+\s+R|\d+)\b""")
            .replaceFirst(dictText, "/Length $newLength")
        if (replaced != dictText) return replaced
        val lastClose = dictText.lastIndexOf(">>")
        return if (lastClose >= 0) {
            dictText.substring(0, lastClose) + " /Length $newLength >>"
        } else {
            dictText
        }
    }

    private fun decodeLiteralPdfBytes(text: String, openParenIdx: Int): Pair<ByteArray, Int> {
        val out = ByteArrayOutputStream()
        var i = openParenIdx + 1
        var depth = 1
        while (i < text.length && depth > 0) {
            val c = text[i]
            when {
                c == '\\' && i + 1 < text.length -> {
                    val next = text[i + 1]
                    when (next) {
                        'n' -> { out.write('\n'.code); i += 2 }
                        'r' -> { out.write('\r'.code); i += 2 }
                        't' -> { out.write('\t'.code); i += 2 }
                        'b' -> { out.write('\b'.code); i += 2 }
                        'f' -> { out.write('\u000C'.code); i += 2 }
                        '(', ')', '\\' -> { out.write(next.code); i += 2 }
                        '\r' -> {
                            i += if (i + 2 < text.length && text[i + 2] == '\n') 3 else 2
                        }
                        '\n' -> { i += 2 }
                        in '0'..'7' -> {
                            var octEnd = i + 2
                            while (octEnd < text.length && octEnd < i + 4 && text[octEnd] in '0'..'7') octEnd++
                            val code = text.substring(i + 1, octEnd).toIntOrNull(8) ?: 0
                            out.write(code and 0xFF)
                            i = octEnd
                        }
                        else -> { out.write(next.code and 0xFF); i += 2 }
                    }
                }
                c == '(' -> {
                    depth++
                    out.write('('.code)
                    i++
                }
                c == ')' -> {
                    depth--
                    if (depth > 0) out.write(')'.code)
                    i++
                }
                else -> {
                    out.write(c.code and 0xFF)
                    i++
                }
            }
        }
        return out.toByteArray() to i
    }

    private fun decodeHexBytes(rawHex: String): ByteArray {
        val hex = rawHex.filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        val out = ByteArray((hex.length + 1) / 2)
        var i = 0
        var outIdx = 0
        while (i < hex.length) {
            val hi = hex[i].digitToInt(16)
            val lo = if (i + 1 < hex.length) hex[i + 1].digitToInt(16) else 0
            out[outIdx++] = ((hi shl 4) or lo).toByte()
            i += 2
        }
        return out
    }

    internal fun rc4(key: ByteArray, data: ByteArray): ByteArray {
        if (key.isEmpty() || data.isEmpty()) return ByteArray(0)
        val s = IntArray(256) { it }
        var j = 0
        for (i in 0 until 256) {
            j = (j + s[i] + (key[i % key.size].toInt() and 0xFF)) and 0xFF
            val tmp = s[i]
            s[i] = s[j]
            s[j] = tmp
        }
        val out = ByteArray(data.size)
        var i = 0
        j = 0
        for (k in data.indices) {
            i = (i + 1) and 0xFF
            j = (j + s[i]) and 0xFF
            val tmp = s[i]
            s[i] = s[j]
            s[j] = tmp
            val keyByte = s[(s[i] + s[j]) and 0xFF]
            out[k] = (data[k].toInt() xor keyByte).toByte()
        }
        return out
    }

    private val HEX_CHARS = charArrayOf(
        '0', '1', '2', '3', '4', '5', '6', '7',
        '8', '9', 'A', 'B', 'C', 'D', 'E', 'F'
    )
}
