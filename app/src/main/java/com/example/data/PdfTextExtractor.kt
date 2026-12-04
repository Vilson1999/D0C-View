package com.example.data

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/**
 * Lightweight, zero-dependency offline text extractor for PDF files and Office/Text models.
 * Handles uncompressed and FlateDecode PDF streams, ToUnicode CMaps (bfchar/bfrange),
 * literal & hex text operators (Tj, TJ, ', "), and text positioning (Td, TD, Tm, T*).
 */
object PdfTextExtractor {

    private data class ObjKey(val num: Int, val gen: Int)

    private data class PdfStreamData(
        val dictText: String,
        val rawBytes: ByteArray
    )

    fun extractPageText(pdfBytes: ByteArray, pageIndex: Int): String {
        if (pdfBytes.isEmpty() || pageIndex < 0) return ""
        return runCatching {
            val doc = ParsedPdfIndex.parse(pdfBytes)
            doc.extractPageText(pageIndex)
        }.getOrDefault("")
    }

    fun extractAllPagesText(pdfBytes: ByteArray): List<String> {
        if (pdfBytes.isEmpty()) return emptyList()
        return runCatching {
            val doc = ParsedPdfIndex.parse(pdfBytes)
            (0 until doc.pageCount).map { idx -> doc.extractPageText(idx) }
        }.getOrDefault(emptyList())
    }

    /** Exposed for direct unit testing of content stream + CMap parsing. */
    internal fun extractTextFromContentStream(
        streamText: String,
        cmapsByFont: Map<String, Map<Int, String>> = emptyMap()
    ): String {
        val out = StringBuilder()
        var inTextObject = false
        var activeCmap: Map<Int, String>? = null
        var lastLineY: Float? = null
        val tokens = tokenizeContentStream(streamText)
        var i = 0
        val operandStack = ArrayList<ContentToken>(16)

        while (i < tokens.size) {
            val tok = tokens[i]
            i++
            if (tok.kind != TokenKind.OPERATOR) {
                operandStack.add(tok)
                if (operandStack.size > 64) {
                    operandStack.removeAt(0)
                }
                continue
            }

            val op = tok.text
            when (op) {
                "BT" -> {
                    inTextObject = true
                    if (out.isNotEmpty() && !out.endsWith("\n")) {
                        out.append('\n')
                    }
                    lastLineY = null
                }
                "ET" -> {
                    inTextObject = false
                    if (out.isNotEmpty() && !out.endsWith("\n")) {
                        out.append('\n')
                    }
                }
                "Tf" -> {
                    if (operandStack.size >= 2) {
                        val fontTok = operandStack[operandStack.size - 2]
                        if (fontTok.kind == TokenKind.NAME) {
                            activeCmap = cmapsByFont[fontTok.text]
                        }
                    }
                }
                "T*" -> {
                    if (inTextObject && out.isNotEmpty() && !out.endsWith("\n")) {
                        out.append('\n')
                    }
                }
                "Td", "TD" -> {
                    if (inTextObject && operandStack.size >= 2) {
                        val tx = operandStack[operandStack.size - 2].text.toFloatOrNull() ?: 0f
                        val ty = operandStack[operandStack.size - 1].text.toFloatOrNull() ?: 0f
                        if (kotlin.math.abs(ty) > 0.5f) {
                            if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                        } else if (kotlin.math.abs(tx) > 2f && out.isNotEmpty() && !out.last().isWhitespace()) {
                            out.append(' ')
                        }
                    }
                }
                "Tm" -> {
                    if (inTextObject && operandStack.size >= 6) {
                        val y = operandStack[operandStack.size - 1].text.toFloatOrNull()
                        if (y != null && lastLineY != null && kotlin.math.abs(y - lastLineY) > 1.5f) {
                            if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                        } else if (out.isNotEmpty() && !out.last().isWhitespace()) {
                            out.append(' ')
                        }
                        if (y != null) lastLineY = y
                    }
                }
                "Tj" -> {
                    if (inTextObject && operandStack.isNotEmpty()) {
                        val strTok = operandStack.last()
                        val decoded = decodeStringToken(strTok, activeCmap)
                        out.append(decoded)
                    }
                }
                "'", "\"" -> {
                    if (inTextObject && operandStack.isNotEmpty()) {
                        if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                        val strTok = operandStack.last()
                        out.append(decodeStringToken(strTok, activeCmap))
                    }
                }
                "TJ" -> {
                    if (inTextObject && operandStack.isNotEmpty()) {
                        val arrTok = operandStack.last()
                        if (arrTok.kind == TokenKind.ARRAY) {
                            arrTok.arrayItems.forEach { item ->
                                when (item.kind) {
                                    TokenKind.LITERAL_STRING, TokenKind.HEX_STRING -> {
                                        out.append(decodeStringToken(item, activeCmap))
                                    }
                                    TokenKind.NUMBER -> {
                                        val kern = item.text.toFloatOrNull() ?: 0f
                                        // Negative kerning <= -140 thousandths of em denotes word spacing in PDFs.
                                        if (kern <= -140f && out.isNotEmpty() && !out.last().isWhitespace()) {
                                            out.append(' ')
                                        }
                                    }
                                    else -> Unit
                                }
                            }
                        }
                    }
                }
            }
            operandStack.clear()
        }

        return normalizeExtractedText(out.toString())
    }

    internal fun parseToUnicodeCMap(cmapText: String): Map<Int, String> {
        val map = HashMap<Int, String>()
        val bfCharBlock = Regex("""beginbfchar\s*(.*?)\s*endbfchar""", RegexOption.DOT_MATCHES_ALL)
        bfCharBlock.findAll(cmapText).forEach { match ->
            val pairs = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>""").findAll(match.groupValues[1])
            for (p in pairs) {
                val src = p.groupValues[1].toIntOrNull(16) ?: continue
                val dst = decodeUtf16BeHex(p.groupValues[2])
                if (dst.isNotEmpty()) map[src] = dst
            }
        }

        val bfRangeBlock = Regex("""beginbfrange\s*(.*?)\s*endbfrange""", RegexOption.DOT_MATCHES_ALL)
        bfRangeBlock.findAll(cmapText).forEach { match ->
            val block = match.groupValues[1]
            // Form 1: <start> <end> <dstStart>
            val simpleRanges = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>""")
            simpleRanges.findAll(block).forEach { r ->
                val start = r.groupValues[1].toIntOrNull(16) ?: return@forEach
                val end = r.groupValues[2].toIntOrNull(16) ?: return@forEach
                var dstCode = r.groupValues[3].toIntOrNull(16) ?: return@forEach
                if (end >= start && end - start <= 2048) {
                    for (code in start..end) {
                        map[code] = String(Character.toChars(dstCode))
                        dstCode++
                    }
                }
            }
            // Form 2: <start> <end> [<u1> <u2> ...]
            val arrayRanges = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>\s*\[(.*?)]""", RegexOption.DOT_MATCHES_ALL)
            arrayRanges.findAll(block).forEach { r ->
                val start = r.groupValues[1].toIntOrNull(16) ?: return@forEach
                val end = r.groupValues[2].toIntOrNull(16) ?: return@forEach
                val hexes = Regex("""<([0-9A-Fa-f]+)>""").findAll(r.groupValues[3]).toList()
                val limit = minOf(end - start + 1, hexes.size)
                for (idx in 0 until limit) {
                    val dst = decodeUtf16BeHex(hexes[idx].groupValues[1])
                    if (dst.isNotEmpty()) map[start + idx] = dst
                }
            }
        }
        return map
    }

    private fun decodeUtf16BeHex(hex: String): String {
        val clean = if (hex.length % 2 != 0) "0$hex" else hex
        if (clean.isEmpty()) return ""
        val bytes = ByteArray(clean.length / 2)
        for (idx in bytes.indices) {
            bytes[idx] = clean.substring(idx * 2, idx * 2 + 2).toIntOrNull(16)?.toByte() ?: 0
        }
        return if (bytes.size >= 2) {
            String(bytes, Charsets.UTF_16BE)
        } else {
            String(bytes, Charsets.ISO_8859_1)
        }
    }

    private fun decodeStringToken(token: ContentToken, cmap: Map<Int, String>?): String {
        val rawBytes = when (token.kind) {
            TokenKind.LITERAL_STRING -> token.rawBytes
            TokenKind.HEX_STRING -> parseHexBytes(token.text)
            else -> return ""
        }
        if (rawBytes.isEmpty()) return ""

        if (cmap != null && cmap.isNotEmpty()) {
            val sb = StringBuilder()
            // Try 2-byte CID mapping first if keys exceed 0xFF or byte length is even and hits exist.
            val hasTwoByteCodes = cmap.keys.any { it > 0xFF }
            if (hasTwoByteCodes && rawBytes.size >= 2 && rawBytes.size % 2 == 0) {
                var i = 0
                var hits = 0
                while (i + 1 < rawBytes.size) {
                    val code = ((rawBytes[i].toInt() and 0xFF) shl 8) or (rawBytes[i + 1].toInt() and 0xFF)
                    val mapped = cmap[code]
                    if (mapped != null) {
                        sb.append(mapped)
                        hits++
                    } else if (code in 32..126) {
                        sb.append(code.toChar())
                    }
                    i += 2
                }
                if (hits > 0 || sb.isNotEmpty()) return sb.toString()
            }
            sb.clear()
            var singleHits = 0
            for (b in rawBytes) {
                val code = b.toInt() and 0xFF
                val mapped = cmap[code]
                if (mapped != null) {
                    sb.append(mapped)
                    singleHits++
                } else if (code in 32..126) {
                    sb.append(code.toChar())
                }
            }
            if (singleHits > 0) return sb.toString()
        }

        // UTF-16BE BOM check
        if (rawBytes.size >= 2 && rawBytes[0] == 0xFE.toByte() && rawBytes[1] == 0xFF.toByte()) {
            return String(rawBytes, 2, rawBytes.size - 2, Charsets.UTF_16BE)
        }

        // Check if string looks like raw ASCII / WinAnsi printable text
        val out = StringBuilder(rawBytes.size)
        for (b in rawBytes) {
            val c = b.toInt() and 0xFF
            when {
                c in 32..126 -> out.append(c.toChar())
                c == 9 || c == 10 || c == 13 -> out.append(' ')
                c >= 160 -> out.append(c.toChar())
            }
        }
        return out.toString()
    }

    private fun parseHexBytes(hexRaw: String): ByteArray {
        val hex = hexRaw.filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        if (hex.isEmpty()) return ByteArray(0)
        val padded = if (hex.length % 2 != 0) "${hex}0" else hex
        return ByteArray(padded.length / 2) { idx ->
            padded.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
    }

    private fun normalizeExtractedText(raw: String): String {
        val lines = raw.lines()
            .map { line -> line.replace(Regex("""[ \t]+"""), " ").trim() }
            .filter { it.isNotEmpty() }
        return lines.joinToString("\n")
    }

    private enum class TokenKind {
        LITERAL_STRING, HEX_STRING, NAME, NUMBER, ARRAY, OPERATOR, OTHER
    }

    private data class ContentToken(
        val kind: TokenKind,
        val text: String = "",
        val rawBytes: ByteArray = ByteArray(0),
        val arrayItems: List<ContentToken> = emptyList()
    )

    private fun tokenizeContentStream(text: String): List<ContentToken> {
        val tokens = ArrayList<ContentToken>(256)
        val n = text.length
        var i = 0

        fun isDelimiter(ch: Char): Boolean =
            ch.isWhitespace() || ch in "()<>[]{}/%"

        while (i < n) {
            val ch = text[i]
            when {
                ch.isWhitespace() -> i++
                ch == '%' -> {
                    while (i < n && text[i] != '\n' && text[i] != '\r') i++
                }
                ch == '(' -> {
                    val bytesOut = ByteArrayOutputStream()
                    i++
                    var depth = 1
                    while (i < n && depth > 0) {
                        val c = text[i]
                        if (c == '\\' && i + 1 < n) {
                            val next = text[i + 1]
                            when (next) {
                                'n' -> { bytesOut.write('\n'.code); i += 2 }
                                'r' -> { bytesOut.write('\r'.code); i += 2 }
                                't' -> { bytesOut.write('\t'.code); i += 2 }
                                'b' -> { bytesOut.write('\b'.code); i += 2 }
                                'f' -> { bytesOut.write(12); i += 2 }
                                '(', ')', '\\' -> { bytesOut.write(next.code and 0xFF); i += 2 }
                                '\r' -> {
                                    i += 2
                                    if (i < n && text[i] == '\n') i++
                                }
                                '\n' -> i += 2
                                in '0'..'7' -> {
                                    var oct = 0
                                    var digits = 0
                                    var j = i + 1
                                    while (j < n && digits < 3 && text[j] in '0'..'7') {
                                        oct = oct * 8 + (text[j] - '0')
                                        j++
                                        digits++
                                    }
                                    bytesOut.write(oct and 0xFF)
                                    i = j
                                }
                                else -> {
                                    bytesOut.write(next.code and 0xFF)
                                    i += 2
                                }
                            }
                        } else if (c == '(') {
                            depth++
                            bytesOut.write(c.code and 0xFF)
                            i++
                        } else if (c == ')') {
                            depth--
                            if (depth > 0) bytesOut.write(c.code and 0xFF)
                            i++
                        } else {
                            bytesOut.write(c.code and 0xFF)
                            i++
                        }
                    }
                    tokens.add(ContentToken(TokenKind.LITERAL_STRING, rawBytes = bytesOut.toByteArray()))
                }
                ch == '<' && i + 1 < n && text[i + 1] == '<' -> {
                    i += 2
                    tokens.add(ContentToken(TokenKind.OTHER, "<<"))
                }
                ch == '>' && i + 1 < n && text[i + 1] == '>' -> {
                    i += 2
                    tokens.add(ContentToken(TokenKind.OTHER, ">>"))
                }
                ch == '<' -> {
                    i++
                    val start = i
                    while (i < n && text[i] != '>') i++
                    val hex = text.substring(start, i)
                    if (i < n && text[i] == '>') i++
                    tokens.add(ContentToken(TokenKind.HEX_STRING, text = hex))
                }
                ch == '[' -> {
                    i++
                    val items = ArrayList<ContentToken>()
                    val innerStart = i
                    var bracketDepth = 1
                    while (i < n && bracketDepth > 0) {
                        val c = text[i]
                        if (c == '(') {
                            // skip balanced literal string inside array scan
                            i++
                            var pDepth = 1
                            while (i < n && pDepth > 0) {
                                if (text[i] == '\\') i += 2
                                else if (text[i] == '(') { pDepth++; i++ }
                                else if (text[i] == ')') { pDepth--; i++ }
                                else i++
                            }
                        } else {
                            if (c == '[') bracketDepth++
                            else if (c == ']') bracketDepth--
                            i++
                        }
                    }
                    val endIdx = if (bracketDepth == 0) i - 1 else i
                    val sub = text.substring(innerStart, endIdx)
                    items.addAll(tokenizeContentStream(sub))
                    tokens.add(ContentToken(TokenKind.ARRAY, arrayItems = items))
                }
                ch == '/' -> {
                    i++
                    val start = i
                    while (i < n && !isDelimiter(text[i])) i++
                    tokens.add(ContentToken(TokenKind.NAME, text = text.substring(start, i)))
                }
                ch in '0'..'9' || ch == '-' || ch == '+' || ch == '.' -> {
                    val start = i
                    i++
                    while (i < n && !isDelimiter(text[i])) i++
                    val word = text.substring(start, i)
                    val kind = if (word.toFloatOrNull() != null) TokenKind.NUMBER else TokenKind.OPERATOR
                    tokens.add(ContentToken(kind, text = word))
                }
                else -> {
                    val start = i
                    while (i < n && !isDelimiter(text[i])) i++
                    if (i == start) i++
                    val word = text.substring(start, i)
                    if (word.isNotEmpty()) {
                        tokens.add(ContentToken(TokenKind.OPERATOR, text = word))
                    }
                }
            }
        }
        return tokens
    }

    private class ParsedPdfIndex(
        private val raw: ByteArray,
        private val latin1: String,
        private val objectOffsets: Map<ObjKey, Int>,
        private val pageRefs: List<ObjKey>
    ) {
        val pageCount: Int get() = pageRefs.size

        fun extractPageText(pageIndex: Int): String {
            val pageKey = pageRefs.getOrNull(pageIndex) ?: return ""
            val pageBody = resolveObjectBody(pageKey) ?: return ""
            val contentRefs = extractContentStreamRefs(pageBody)
            if (contentRefs.isEmpty()) return ""

            val fontCmaps = extractPageFontCmaps(pageBody)
            val combinedStream = StringBuilder()
            for (ref in contentRefs) {
                val stream = resolveStream(ref) ?: continue
                val bytes = decompressStream(stream)
                if (bytes.isNotEmpty()) {
                    combinedStream.append(String(bytes, Charsets.ISO_8859_1)).append('\n')
                }
            }
            if (combinedStream.isEmpty()) return ""
            return extractTextFromContentStream(combinedStream.toString(), fontCmaps)
        }

        private fun extractContentStreamRefs(pageBody: String): List<ObjKey> {
            val arrayMatch = Regex("""/Contents\s*\[(.*?)]""", RegexOption.DOT_MATCHES_ALL).find(pageBody)
            if (arrayMatch != null) {
                return Regex("""(\d+)\s+(\d+)\s+R""").findAll(arrayMatch.groupValues[1])
                    .map { ObjKey(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
                    .toList()
            }
            val singleMatch = Regex("""/Contents\s+(\d+)\s+(\d+)\s+R""").find(pageBody)
            return if (singleMatch != null) {
                listOf(ObjKey(singleMatch.groupValues[1].toInt(), singleMatch.groupValues[2].toInt()))
            } else {
                emptyList()
            }
        }

        private fun extractPageFontCmaps(pageBody: String): Map<String, Map<Int, String>> {
            val resourcesBody = resolveResourcesBody(pageBody) ?: return emptyMap()
            val fontDictBody = extractFontDictBody(resourcesBody) ?: return emptyMap()
            val result = HashMap<String, Map<Int, String>>()
            val fontRefRegex = Regex("""/([^\s/\[\]()<>]+)\s+(\d+)\s+(\d+)\s+R""")
            fontRefRegex.findAll(fontDictBody).forEach { match ->
                val fontName = match.groupValues[1]
                val fontKey = ObjKey(match.groupValues[2].toInt(), match.groupValues[3].toInt())
                val fontBody = resolveObjectBody(fontKey) ?: return@forEach
                val toUniMatch = Regex("""/ToUnicode\s+(\d+)\s+(\d+)\s+R""").find(fontBody) ?: return@forEach
                val cmapKey = ObjKey(toUniMatch.groupValues[1].toInt(), toUniMatch.groupValues[2].toInt())
                val cmapStream = resolveStream(cmapKey) ?: return@forEach
                val cmapBytes = decompressStream(cmapStream)
                if (cmapBytes.isNotEmpty()) {
                    val parsed = parseToUnicodeCMap(String(cmapBytes, Charsets.ISO_8859_1))
                    if (parsed.isNotEmpty()) {
                        result[fontName] = parsed
                    }
                }
            }
            return result
        }

        private fun resolveResourcesBody(pageBody: String): String? {
            val refMatch = Regex("""/Resources\s+(\d+)\s+(\d+)\s+R""").find(pageBody)
            if (refMatch != null) {
                return resolveObjectBody(ObjKey(refMatch.groupValues[1].toInt(), refMatch.groupValues[2].toInt()))
            }
            return extractBalancedDictAfterKey(pageBody, "/Resources") ?: pageBody
        }

        private fun extractFontDictBody(resourcesBody: String): String? {
            val refMatch = Regex("""/Font\s+(\d+)\s+(\d+)\s+R""").find(resourcesBody)
            if (refMatch != null) {
                return resolveObjectBody(ObjKey(refMatch.groupValues[1].toInt(), refMatch.groupValues[2].toInt()))
            }
            return extractBalancedDictAfterKey(resourcesBody, "/Font")
        }

        private fun extractBalancedDictAfterKey(source: String, key: String): String? {
            val idx = source.indexOf(key)
            if (idx < 0) return null
            val openIdx = source.indexOf("<<", idx)
            if (openIdx < 0) return null
            var depth = 0
            var pos = openIdx
            while (pos + 1 < source.length) {
                if (source[pos] == '<' && source[pos + 1] == '<') {
                    depth++
                    pos += 2
                } else if (source[pos] == '>' && source[pos + 1] == '>') {
                    depth--
                    pos += 2
                    if (depth == 0) {
                        return source.substring(openIdx + 2, pos - 2)
                    }
                } else {
                    pos++
                }
            }
            return null
        }

        private fun resolveObjectBody(key: ObjKey): String? {
            val offset = objectOffsets[key] ?: return null
            val end = latin1.indexOf("endobj", offset).takeIf { it > offset } ?: minOf(latin1.length, offset + 16_384)
            return latin1.substring(offset, end)
        }

        private fun resolveStream(key: ObjKey): PdfStreamData? {
            val offset = objectOffsets[key] ?: return null
            val headerEnd = latin1.indexOf("stream", offset)
            if (headerEnd < 0) return null
            val dictText = latin1.substring(offset, headerEnd)
            var dataStart = headerEnd + 6
            if (dataStart < raw.size && raw[dataStart] == '\r'.code.toByte()) dataStart++
            if (dataStart < raw.size && raw[dataStart] == '\n'.code.toByte()) dataStart++

            val declaredLen = extractStreamLength(dictText)
            val dataEnd = if (declaredLen != null && dataStart + declaredLen <= raw.size) {
                dataStart + declaredLen
            } else {
                val endIdx = latin1.indexOf("endstream", dataStart)
                if (endIdx < dataStart) return null
                var trimmed = endIdx
                if (trimmed > dataStart && raw[trimmed - 1] == '\n'.code.toByte()) trimmed--
                if (trimmed > dataStart && raw[trimmed - 1] == '\r'.code.toByte()) trimmed--
                trimmed
            }
            return PdfStreamData(dictText, raw.copyOfRange(dataStart, dataEnd))
        }

        private fun extractStreamLength(dictText: String): Int? {
            val refMatch = Regex("""/Length\s+(\d+)\s+(\d+)\s+R""").find(dictText)
            if (refMatch != null) {
                val lenKey = ObjKey(refMatch.groupValues[1].toInt(), refMatch.groupValues[2].toInt())
                val body = resolveObjectBody(lenKey) ?: return null
                return Regex("""obj\s+(\d+)""").find(body)?.groupValues?.get(1)?.toIntOrNull()
            }
            return Regex("""/Length\s+(\d+)""").find(dictText)?.groupValues?.get(1)?.toIntOrNull()
        }

        private fun decompressStream(stream: PdfStreamData): ByteArray {
            if (!stream.dictText.contains("/FlateDecode") && !stream.dictText.contains("/Fl")) {
                return stream.rawBytes
            }
            return inflateBytes(stream.rawBytes) ?: stream.rawBytes
        }

        companion object {
            fun parse(raw: ByteArray): ParsedPdfIndex {
                val latin1 = String(raw, Charsets.ISO_8859_1)
                val objOffsets = LinkedHashMap<ObjKey, Int>()
                val objRegex = Regex("""(?:^|[\r\n])\s*(\d+)\s+(\d+)\s+obj\b""")
                objRegex.findAll(latin1).forEach { m ->
                    val num = m.groupValues[1].toIntOrNull() ?: return@forEach
                    val gen = m.groupValues[2].toIntOrNull() ?: return@forEach
                    objOffsets[ObjKey(num, gen)] = m.range.first
                }

                // Walk page tree from Catalog -> Pages -> Kids in order when available.
                val orderedPages = ArrayList<ObjKey>()
                val rootKey = Regex("""/Root\s+(\d+)\s+(\d+)\s+R""").findAll(latin1).lastOrNull()?.let { match ->
                    ObjKey(match.groupValues[1].toInt(), match.groupValues[2].toInt())
                } ?: objOffsets.entries.firstNotNullOfOrNull { (key, offset) ->
                    val end = latin1.indexOf("endobj", offset).takeIf { it > offset } ?: minOf(latin1.length, offset + 4096)
                    val body = latin1.substring(offset, end)
                    if (Regex("""/Type\s*/Catalog(?![A-Za-z])""").containsMatchIn(body)) key else null
                }

                if (rootKey != null) {
                    val rootOff = objOffsets[rootKey]
                    if (rootOff != null) {
                        val rootEnd = latin1.indexOf("endobj", rootOff).takeIf { it > rootOff } ?: minOf(latin1.length, rootOff + 4096)
                        val rootBody = latin1.substring(rootOff, rootEnd)
                        val pagesMatch = Regex("""/Pages\s+(\d+)\s+(\d+)\s+R""").find(rootBody)
                        if (pagesMatch != null) {
                            val pagesKey = ObjKey(pagesMatch.groupValues[1].toInt(), pagesMatch.groupValues[2].toInt())
                            collectPageRefs(latin1, objOffsets, pagesKey, orderedPages, HashSet())
                        }
                    }
                }

                if (orderedPages.isEmpty()) {
                    // Fallback: collect all /Type /Page objects in file order (excluding /Pages)
                    objOffsets.forEach { (key, offset) ->
                        val end = latin1.indexOf("endobj", offset).takeIf { it > offset } ?: minOf(latin1.length, offset + 4096)
                        val body = latin1.substring(offset, end)
                        if (Regex("""/Type\s*/Page(?![sA-Za-z])""").containsMatchIn(body)) {
                            orderedPages.add(key)
                        }
                    }
                }

                return ParsedPdfIndex(raw, latin1, objOffsets, orderedPages)
            }

            private fun collectPageRefs(
                latin1: String,
                objOffsets: Map<ObjKey, Int>,
                nodeKey: ObjKey,
                out: MutableList<ObjKey>,
                visited: MutableSet<ObjKey>
            ) {
                if (!visited.add(nodeKey)) return
                val offset = objOffsets[nodeKey] ?: return
                val end = latin1.indexOf("endobj", offset).takeIf { it > offset } ?: minOf(latin1.length, offset + 8192)
                val body = latin1.substring(offset, end)
                val kidsMatch = Regex("""/Kids\s*\[(.*?)]""", RegexOption.DOT_MATCHES_ALL).find(body)
                if (kidsMatch != null) {
                    Regex("""(\d+)\s+(\d+)\s+R""").findAll(kidsMatch.groupValues[1]).forEach { km ->
                        val child = ObjKey(km.groupValues[1].toInt(), km.groupValues[2].toInt())
                        collectPageRefs(latin1, objOffsets, child, out, visited)
                    }
                } else if (Regex("""/Type\s*/Page(?![sA-Za-z])""").containsMatchIn(body) || body.contains("/Contents")) {
                    out.add(nodeKey)
                }
            }
        }
    }

    private fun inflateBytes(data: ByteArray): ByteArray? {
        if (data.isEmpty()) return ByteArray(0)
        return runCatching {
            val inflater = Inflater()
            try {
                inflater.setInput(data)
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                var total = 0
                while (!inflater.finished()) {
                    val count = inflater.inflate(buf)
                    if (count == 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break
                    } else {
                        total += count
                        if (total > 12 * 1024 * 1024) break
                        out.write(buf, 0, count)
                    }
                }
                out.toByteArray()
            } finally {
                inflater.end()
            }
        }.getOrNull()
    }
}

/** Extracts plain selectable/copyable text from parsed Office & Text models. */
object DocumentTextExtractor {

    fun extractWordBlockText(block: WordBlock): String {
        if (block.tableRows.isNotEmpty()) {
            return block.tableRows.joinToString("\n") { row ->
                row.cells.joinToString(" | ") { cell ->
                    cell.paragraphs.joinToString(" ") { it.text.trim() }.trim()
                }.trim()
            }.trim()
        }
        if (block.chart != null) {
            val chart = block.chart
            val lines = ArrayList<String>()
            if (chart.title.isNotBlank()) lines.add(chart.title)
            if (chart.categories.isNotEmpty()) lines.add(chart.categories.joinToString(", "))
            chart.series.forEach { ser ->
                if (ser.name.isNotBlank() || ser.values.isNotEmpty()) {
                    lines.add("${ser.name}: ${ser.values.joinToString(", ")}".trim(':', ' '))
                }
            }
            return lines.joinToString("\n")
        }
        val body = if (block.runs.isNotEmpty()) {
            block.runs.joinToString("") { it.text }
        } else {
            block.text
        }
        return if (block.isBullet && body.isNotBlank()) {
            "${block.bulletPrefix.ifEmpty { "• " }}$body"
        } else {
            body
        }.trim()
    }

    fun extractWordPageText(page: WordPage): String =
        page.blocks.mapNotNull { extractWordBlockText(it).takeIf { txt -> txt.isNotBlank() } }
            .joinToString("\n\n")

    fun extractWordDocumentText(pages: List<WordPage>): String =
        pages.mapNotNull { extractWordPageText(it).takeIf { txt -> txt.isNotBlank() } }
            .joinToString("\n\n")

    fun extractSlideText(slide: SlidePage, includeNotes: Boolean = true): String {
        val parts = ArrayList<String>()
        if (slide.blocks.isNotEmpty()) {
            slide.blocks.forEach { block ->
                val txt = extractWordBlockText(block)
                if (txt.isNotBlank()) parts.add(txt)
            }
        } else {
            if (slide.title.isNotBlank()) parts.add(slide.title)
            slide.bodyLines.forEach { line ->
                if (line.isNotBlank()) parts.add("• $line")
            }
        }
        if (includeNotes && slide.notes.isNotBlank()) {
            parts.add("Speaker Notes: ${slide.notes.trim()}")
        }
        return parts.joinToString("\n")
    }

    fun extractSlidesDocumentText(slides: List<SlidePage>, includeNotes: Boolean = true): String =
        slides.mapNotNull { slide ->
            val txt = extractSlideText(slide, includeNotes)
            if (txt.isBlank()) null else "Slide ${slide.slideNumber}\n$txt"
        }.joinToString("\n\n")

    fun extractSheetText(sheet: ExcelSheet): String {
        val lines = ArrayList<String>()
        sheet.rows.forEach { row ->
            val nonEmpty = row.cells.filter { it.text.isNotBlank() }
            if (nonEmpty.isNotEmpty()) {
                lines.add(nonEmpty.joinToString(" | ") { it.text.trim() })
            }
        }
        sheet.embeddedBlocks.forEach { block ->
            val txt = extractWordBlockText(block)
            if (txt.isNotBlank()) lines.add(txt)
        }
        return lines.joinToString("\n")
    }

    fun extractWorkbookText(workbook: ExcelWorkbook): String =
        workbook.sheets.mapNotNull { sheet ->
            val txt = extractSheetText(sheet)
            if (txt.isBlank()) null else "[${sheet.name}]\n$txt"
        }.joinToString("\n\n")
}
