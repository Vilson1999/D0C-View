package com.example.data

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.Inflater

/**
 * Pure-Kotlin PDF vector text extractor supporting uncompressed, FlateDecode, ASCIIHexDecode,
 * ObjStm (PDF 1.5+), and /ToUnicode CMap decoding across API 28-36.
 */
object PdfTextStreamExtractor {

    private val latin1: Charset = Charsets.ISO_8859_1

    fun extractPageText(pdfBytes: ByteArray, pageIndex: Int): String {
        if (pdfBytes.isEmpty() || pageIndex < 0) return ""
        return runCatching {
            val doc = ParsedRawPdf(pdfBytes)
            val pages = doc.collectPageObjectIds()
            val targetId = pages.getOrNull(pageIndex) ?: return ""
            doc.extractTextFromPageObject(targetId)
        }.getOrDefault("")
    }

    fun extractAllPagesText(pdfBytes: ByteArray): List<String> {
        if (pdfBytes.isEmpty()) return emptyList()
        return runCatching {
            val doc = ParsedRawPdf(pdfBytes)
            val pages = doc.collectPageObjectIds()
            pages.map { doc.extractTextFromPageObject(it) }
        }.getOrDefault(emptyList())
    }

    private class ParsedRawPdf(private val bytes: ByteArray) {
        private val latin = String(bytes, latin1)
        private val objects = HashMap<Int, RawPdfObject>()

        init {
            indexTopLevelObjects()
            expandObjectStreams()
        }

        private fun indexTopLevelObjects() {
            val objRegex = Regex("""(?:^|[\r\n\s])(\d+)\s+(\d+)\s+obj\b""")
            val matches = objRegex.findAll(latin).toList()
            for (i in matches.indices) {
                val match = matches[i]
                val objNum = match.groupValues[1].toIntOrNull() ?: continue
                val bodyStart = match.range.last + 1
                val searchEnd = if (i + 1 < matches.size) matches[i + 1].range.first else latin.length
                val endObjIdx = latin.indexOf("endobj", startIndex = bodyStart)
                val bodyEnd = if (endObjIdx in bodyStart until searchEnd) endObjIdx else searchEnd
                if (bodyEnd <= bodyStart) continue

                val streamKeywordIdx = findStreamKeyword(bodyStart, bodyEnd)
                if (streamKeywordIdx >= 0) {
                    val dictText = latin.substring(bodyStart, streamKeywordIdx)
                    val isImageStream = dictText.contains("/Subtype") && dictText.contains("/Image")
                    if (isImageStream) {
                        objects[objNum] = RawPdfObject(dictText, null)
                    } else {
                        val dataStart = skipStreamLineBreak(streamKeywordIdx + 6)
                        val endStreamIdx = latin.indexOf("endstream", startIndex = dataStart)
                        val rawEnd = if (endStreamIdx in dataStart..bodyEnd) endStreamIdx else bodyEnd
                        val trimmedEnd = trimTrailingLineBreak(dataStart, rawEnd)
                        val streamBytes = if (trimmedEnd > dataStart) {
                            bytes.copyOfRange(dataStart, trimmedEnd)
                        } else {
                            ByteArray(0)
                        }
                        objects[objNum] = RawPdfObject(dictText, streamBytes)
                    }
                } else {
                    objects[objNum] = RawPdfObject(latin.substring(bodyStart, bodyEnd), null)
                }
            }
        }

        private fun findStreamKeyword(start: Int, end: Int): Int {
            var pos = start
            while (pos < end) {
                val idx = latin.indexOf("stream", pos)
                if (idx < 0 || idx >= end) return -1
                val beforeOk = idx == start || latin[idx - 1].isWhitespace() || latin[idx - 1] == '>'
                val afterIdx = idx + 6
                val afterOk = afterIdx < end && (latin[afterIdx] == '\r' || latin[afterIdx] == '\n')
                if (beforeOk && afterOk) return idx
                pos = idx + 6
            }
            return -1
        }

        private fun skipStreamLineBreak(pos: Int): Int {
            var p = pos
            if (p < bytes.size && bytes[p] == '\r'.code.toByte()) p++
            if (p < bytes.size && bytes[p] == '\n'.code.toByte()) p++
            return p
        }

        private fun trimTrailingLineBreak(start: Int, end: Int): Int {
            var p = end
            if (p > start && bytes[p - 1] == '\n'.code.toByte()) p--
            if (p > start && bytes[p - 1] == '\r'.code.toByte()) p--
            return p
        }

        private fun expandObjectStreams() {
            val stmIds = objects.entries
                .filter { it.value.streamBytes != null && it.value.dict.contains("/ObjStm") }
                .map { it.key }
            for (stmId in stmIds) {
                val obj = objects[stmId] ?: continue
                val n = extractIntEntry(obj.dict, "/N") ?: continue
                val first = extractIntEntry(obj.dict, "/First") ?: continue
                val decoded = decodeStream(obj.dict, obj.streamBytes ?: continue)
                if (first <= 0 || first > decoded.size) continue
                val header = String(decoded, 0, first, latin1).trim().split(Regex("\\s+"))
                val pairs = mutableListOf<Pair<Int, Int>>()
                var k = 0
                while (k + 1 < header.size && pairs.size < n) {
                    val id = header[k].toIntOrNull()
                    val off = header[k + 1].toIntOrNull()
                    if (id != null && off != null) pairs.add(id to (first + off))
                    k += 2
                }
                for (pIdx in pairs.indices) {
                    val (innerId, start) = pairs[pIdx]
                    val end = if (pIdx + 1 < pairs.size) pairs[pIdx + 1].second else decoded.size
                    if (start in first..decoded.size && end in start..decoded.size && !objects.containsKey(innerId)) {
                        val body = String(decoded, start, end - start, latin1)
                        objects[innerId] = RawPdfObject(body, null)
                    }
                }
            }
        }

        fun collectPageObjectIds(): List<Int> {
            // Try traversing /Root -> /Pages tree if available for accurate page ordering
            val rootMatch = Regex("""/Root\s+(\d+)\s+\d+\s+R""").find(latin)
            val rootId = rootMatch?.groupValues?.get(1)?.toIntOrNull()
            val rootObj = rootId?.let { objects[it] }
            val pagesId = rootObj?.let { Regex("""/Pages\s+(\d+)\s+\d+\s+R""").find(it.dict)?.groupValues?.get(1)?.toIntOrNull() }
            if (pagesId != null && objects.containsKey(pagesId)) {
                val ordered = mutableListOf<Int>()
                val visited = HashSet<Int>()
                fun walk(nodeId: Int) {
                    if (!visited.add(nodeId)) return
                    val node = objects[nodeId] ?: return
                    val kidsBlock = extractArrayOrRef(node.dict, "/Kids")
                    if (kidsBlock != null) {
                        val refMatches = Regex("""(\d+)\s+\d+\s+R""").findAll(kidsBlock)
                        for (m in refMatches) {
                            val childId = m.groupValues[1].toIntOrNull() ?: continue
                            walk(childId)
                        }
                    } else if (Regex("""/Type\s*/Page\b""").containsMatchIn(node.dict)) {
                        ordered.add(nodeId)
                    }
                }
                walk(pagesId)
                if (ordered.isNotEmpty()) return ordered
            }

            // Fallback: collect all /Type /Page objects sorted by object ID
            return objects.entries
                .filter { (_, obj) ->
                    Regex("""/Type\s*/Page\b(?![sS])""").containsMatchIn(obj.dict)
                }
                .sortedBy { it.key }
                .map { it.key }
        }

        fun extractTextFromPageObject(pageObjId: Int): String {
            val pageObj = objects[pageObjId] ?: return ""
            val contentIds = extractRefsFromEntry(pageObj.dict, "/Contents")
            if (contentIds.isEmpty()) return ""

            val fontMaps = resolvePageFontCmaps(pageObj)
            val sb = StringBuilder()
            for (cid in contentIds) {
                val contentObj = objects[cid] ?: continue
                val raw = contentObj.streamBytes ?: continue
                val decoded = decodeStream(contentObj.dict, raw)
                if (decoded.isEmpty()) continue
                val parsed = parseContentStreamText(String(decoded, latin1), fontMaps)
                if (parsed.isNotBlank()) {
                    if (sb.isNotEmpty()) sb.append('\n')
                    sb.append(parsed)
                }
            }
            return sb.toString().trim()
        }

        private fun resolvePageFontCmaps(pageObj: RawPdfObject): Map<String, Map<Int, String>> {
            val result = HashMap<String, Map<Int, String>>()
            val resDict = resolveResourcesDict(pageObj.dict) ?: return result
            val fontDictText = extractFontSection(resDict) ?: return result
            val fontRefRegex = Regex("""/([A-Za-z0-9_+.-]+)\s+(\d+)\s+\d+\s+R""")
            for (m in fontRefRegex.findAll(fontDictText)) {
                val fontName = m.groupValues[1]
                val fontObjId = m.groupValues[2].toIntOrNull() ?: continue
                val fontObj = objects[fontObjId] ?: continue
                val toUnicodeId = Regex("""/ToUnicode\s+(\d+)\s+\d+\s+R""").find(fontObj.dict)
                    ?.groupValues?.get(1)?.toIntOrNull() ?: continue
                val cmapObj = objects[toUnicodeId] ?: continue
                val cmapBytes = cmapObj.streamBytes ?: continue
                val decoded = decodeStream(cmapObj.dict, cmapBytes)
                if (decoded.isNotEmpty()) {
                    result[fontName] = parseToUnicodeCmap(String(decoded, latin1))
                }
            }
            return result
        }

        private fun resolveResourcesDict(dict: String): String? {
            val refMatch = Regex("""/Resources\s+(\d+)\s+\d+\s+R""").find(dict)
            if (refMatch != null) {
                val id = refMatch.groupValues[1].toIntOrNull()
                if (id != null) return objects[id]?.dict
            }
            val idx = dict.indexOf("/Resources")
            if (idx >= 0) return dict.substring(idx)
            val parentId = Regex("""/Parent\s+(\d+)\s+\d+\s+R""").find(dict)?.groupValues?.get(1)?.toIntOrNull()
            if (parentId != null) {
                val parent = objects[parentId] ?: return null
                return resolveResourcesDict(parent.dict)
            }
            return null
        }

        private fun extractFontSection(resDict: String): String? {
            val refMatch = Regex("""/Font\s+(\d+)\s+\d+\s+R""").find(resDict)
            if (refMatch != null) {
                val id = refMatch.groupValues[1].toIntOrNull()
                if (id != null) return objects[id]?.dict
            }
            val fontIdx = resDict.indexOf("/Font")
            if (fontIdx < 0) return null
            val openIdx = resDict.indexOf("<<", fontIdx)
            if (openIdx < 0) return null
            var depth = 0
            var i = openIdx
            while (i + 1 < resDict.length) {
                if (resDict[i] == '<' && resDict[i + 1] == '<') {
                    depth++
                    i += 2
                } else if (resDict[i] == '>' && resDict[i + 1] == '>') {
                    depth--
                    i += 2
                    if (depth <= 0) return resDict.substring(openIdx, i)
                } else {
                    i++
                }
            }
            return resDict.substring(openIdx)
        }

        private fun extractRefsFromEntry(dict: String, key: String): List<Int> {
            val singleRef = Regex("""${Regex.escape(key)}\s+(\d+)\s+\d+\s+R""").find(dict)
            if (singleRef != null) {
                val id = singleRef.groupValues[1].toIntOrNull()
                return if (id != null) listOf(id) else emptyList()
            }
            val arrayText = extractArrayOrRef(dict, key) ?: return emptyList()
            return Regex("""(\d+)\s+\d+\s+R""").findAll(arrayText)
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .toList()
        }

        private fun extractArrayOrRef(dict: String, key: String): String? {
            val idx = dict.indexOf(key)
            if (idx < 0) return null
            var p = idx + key.length
            while (p < dict.length && dict[p].isWhitespace()) p++
            if (p >= dict.length || dict[p] != '[') return null
            val close = dict.indexOf(']', p)
            return if (close > p) dict.substring(p, close + 1) else null
        }

        private fun extractIntEntry(dict: String, key: String): Int? =
            Regex("""${Regex.escape(key)}\s+(\d+)""").find(dict)?.groupValues?.get(1)?.toIntOrNull()
    }

    private data class RawPdfObject(
        val dict: String,
        val streamBytes: ByteArray?
    )

    internal fun decodeStream(dict: String, raw: ByteArray): ByteArray {
        var data = raw
        if (dict.contains("/ASCIIHexDecode")) {
            data = decodeAsciiHex(String(data, latin1))
        }
        if (dict.contains("/ASCII85Decode")) {
            data = decodeAscii85(String(data, latin1))
        }
        if (dict.contains("/FlateDecode")) {
            data = inflateBytes(data)
        }
        return data
    }

    private fun inflateBytes(input: ByteArray): ByteArray {
        if (input.isEmpty()) return input
        return tryInflate(input, nowrap = false) ?: tryInflate(input, nowrap = true) ?: ByteArray(0)
    }

    private fun tryInflate(input: ByteArray, nowrap: Boolean): ByteArray? {
        val inflater = Inflater(nowrap)
        return runCatching {
            inflater.setInput(input)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count > 0) {
                    out.write(buf, 0, count)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                } else {
                    break
                }
            }
            out.toByteArray()
        }.getOrNull().also {
            inflater.end()
        }
    }

    private fun decodeAsciiHex(text: String): ByteArray {
        val hex = text.filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < hex.length) {
            val h1 = hex[i]
            val h2 = if (i + 1 < hex.length) hex[i + 1] else '0'
            out.write("$h1$h2".toInt(16))
            i += 2
        }
        return out.toByteArray()
    }

    private fun decodeAscii85(text: String): ByteArray {
        val cleaned = text.substringBefore("~>").filter { !it.isWhitespace() }
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < cleaned.length) {
            if (cleaned[i] == 'z') {
                out.write(0); out.write(0); out.write(0); out.write(0)
                i++
                continue
            }
            val chunk = cleaned.substring(i, minOf(i + 5, cleaned.length))
            if (chunk.length < 2) break
            val padded = chunk.padEnd(5, 'u')
            var value = 0L
            for (ch in padded) {
                value = value * 85L + (ch.code - 33)
            }
            val bytesToWrite = chunk.length - 1
            for (b in 0 until bytesToWrite) {
                out.write(((value shr ((3 - b) * 8)) and 0xFF).toInt())
            }
            i += chunk.length
        }
        return out.toByteArray()
    }

    internal fun parseToUnicodeCmap(cmapText: String): Map<Int, String> {
        val map = HashMap<Int, String>()

        val bfCharBlock = Regex("""beginbfchar\s*(.*?)\s*endbfchar""", RegexOption.DOT_MATCHES_ALL)
        for (block in bfCharBlock.findAll(cmapText)) {
            val pairRegex = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>""")
            for (m in pairRegex.findAll(block.groupValues[1])) {
                val code = m.groupValues[1].toIntOrNull(16) ?: continue
                val unicode = decodeUtf16BeHex(m.groupValues[2])
                if (unicode.isNotEmpty()) map[code] = unicode
            }
        }

        val bfRangeBlock = Regex("""beginbfrange\s*(.*?)\s*endbfrange""", RegexOption.DOT_MATCHES_ALL)
        for (block in bfRangeBlock.findAll(cmapText)) {
            val rangeRegex = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>""")
            for (m in rangeRegex.findAll(block.groupValues[1])) {
                val start = m.groupValues[1].toIntOrNull(16) ?: continue
                val end = m.groupValues[2].toIntOrNull(16) ?: continue
                var dst = m.groupValues[3].toIntOrNull(16) ?: continue
                if (end >= start && (end - start) <= 4096) {
                    for (code in start..end) {
                        map[code] = String(Character.toChars(dst))
                        dst++
                    }
                }
            }
        }
        return map
    }

    private fun decodeUtf16BeHex(hex: String): String {
        if (hex.length % 2 != 0) return ""
        return if (hex.length <= 4) {
            val code = hex.toIntOrNull(16) ?: return ""
            if (code == 0) "" else String(Character.toChars(code))
        } else {
            val bytes = ByteArray(hex.length / 2)
            for (i in bytes.indices) {
                bytes[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
            String(bytes, Charsets.UTF_16BE)
        }
    }

    internal fun parseContentStreamText(
        streamText: String,
        fontCmaps: Map<String, Map<Int, String>>
    ): String {
        val sb = StringBuilder()
        var currentFont: String? = null
        var inTextObject = false
        var lineHasContent = false
        var lastLineY: Float? = null

        val len = streamText.length
        var i = 0
        val numStack = ArrayList<Float>(8)
        var lastLiteralOrArrayToken: Any? = null

        fun appendDecodedString(raw: String, isHex: Boolean) {
            val cmap = currentFont?.let { fontCmaps[it] }
            val text = if (isHex) {
                decodeHexToken(raw, cmap)
            } else {
                decodeLiteralToken(raw, cmap)
            }
            if (text.isNotEmpty()) {
                sb.append(text)
                lineHasContent = true
            }
        }

        fun ensureNewline() {
            if (lineHasContent && sb.isNotEmpty() && sb.last() != '\n') {
                sb.append('\n')
            }
            lineHasContent = false
        }

        while (i < len) {
            val c = streamText[i]
            when {
                c.isWhitespace() -> i++
                c == '%' -> {
                    while (i < len && streamText[i] != '\n' && streamText[i] != '\r') i++
                }
                c == '(' -> {
                    val (lit, nextIdx) = readLiteralString(streamText, i)
                    lastLiteralOrArrayToken = PdfLiteral(lit)
                    i = nextIdx
                }
                c == '<' -> {
                    if (i + 1 < len && streamText[i + 1] == '<') {
                        // Dictionary << ... >> inside inline/BDC
                        i += 2
                        var depth = 1
                        while (i + 1 < len && depth > 0) {
                            if (streamText[i] == '<' && streamText[i + 1] == '<') {
                                depth++; i += 2
                            } else if (streamText[i] == '>' && streamText[i + 1] == '>') {
                                depth--; i += 2
                            } else i++
                        }
                    } else {
                        val endHex = streamText.indexOf('>', i + 1)
                        if (endHex < 0) break
                        lastLiteralOrArrayToken = PdfHex(streamText.substring(i + 1, endHex))
                        i = endHex + 1
                    }
                }
                c == '[' -> {
                    val (items, nextIdx) = readTjArray(streamText, i)
                    lastLiteralOrArrayToken = items
                    i = nextIdx
                }
                c == '/' -> {
                    val start = i + 1
                    var j = start
                    while (j < len && !streamText[j].isWhitespace() && streamText[j] !in "()<>[]{}/%") j++
                    lastLiteralOrArrayToken = PdfName(streamText.substring(start, j))
                    i = j
                }
                c == '\'' || c == '"' -> {
                    ensureNewline()
                    (lastLiteralOrArrayToken as? PdfLiteral)?.let { appendDecodedString(it.value, false) }
                    (lastLiteralOrArrayToken as? PdfHex)?.let { appendDecodedString(it.value, true) }
                    lastLiteralOrArrayToken = null
                    numStack.clear()
                    i++
                }
                else -> {
                    val start = i
                    var j = start
                    while (j < len && !streamText[j].isWhitespace() && streamText[j] !in "()<>[]{}/%\"") j++
                    val word = streamText.substring(start, j)
                    i = j
                    val num = word.toFloatOrNull()
                    if (num != null) {
                        if (numStack.size > 16) numStack.removeAt(0)
                        numStack.add(num)
                    } else {
                        when (word) {
                            "BT" -> {
                                inTextObject = true
                                lastLineY = null
                                numStack.clear()
                            }
                            "ET" -> {
                                inTextObject = false
                                ensureNewline()
                                numStack.clear()
                            }
                            "Tf" -> {
                                (lastLiteralOrArrayToken as? PdfName)?.let { currentFont = it.name }
                                numStack.clear()
                            }
                            "Td", "TD" -> {
                                if (inTextObject && numStack.size >= 2) {
                                    val dy = numStack[numStack.lastIndex]
                                    val dx = numStack[numStack.lastIndex - 1]
                                    if (kotlin.math.abs(dy) > 1.5f) {
                                        ensureNewline()
                                    } else if (dx > 2f && lineHasContent && sb.isNotEmpty() && !sb.last().isWhitespace()) {
                                        sb.append(' ')
                                    }
                                }
                                numStack.clear()
                            }
                            "Tm" -> {
                                if (inTextObject && numStack.size >= 6) {
                                    val y = numStack[numStack.lastIndex]
                                    val prevY = lastLineY
                                    if (prevY != null && kotlin.math.abs(y - prevY) > 2f) {
                                        ensureNewline()
                                    }
                                    lastLineY = y
                                }
                                numStack.clear()
                            }
                            "T*" -> {
                                ensureNewline()
                                numStack.clear()
                            }
                            "Tj" -> {
                                if (inTextObject) {
                                    (lastLiteralOrArrayToken as? PdfLiteral)?.let { appendDecodedString(it.value, false) }
                                    (lastLiteralOrArrayToken as? PdfHex)?.let { appendDecodedString(it.value, true) }
                                }
                                lastLiteralOrArrayToken = null
                                numStack.clear()
                            }
                            "TJ" -> {
                                if (inTextObject && lastLiteralOrArrayToken is List<*>) {
                                    val items = lastLiteralOrArrayToken as List<*>
                                    for (item in items) {
                                        when (item) {
                                            is PdfLiteral -> appendDecodedString(item.value, false)
                                            is PdfHex -> appendDecodedString(item.value, true)
                                            is Float -> {
                                                if (item <= -140f && lineHasContent && sb.isNotEmpty() && !sb.last().isWhitespace()) {
                                                    sb.append(' ')
                                                }
                                            }
                                        }
                                    }
                                }
                                lastLiteralOrArrayToken = null
                                numStack.clear()
                            }
                            else -> {
                                numStack.clear()
                            }
                        }
                    }
                }
            }
        }
        return sb.toString()
            .lines()
            .map { it.trimEnd() }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    private data class PdfLiteral(val value: String)
    private data class PdfHex(val value: String)
    private data class PdfName(val name: String)

    private fun readLiteralString(text: String, openParenIdx: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var i = openParenIdx + 1
        var depth = 1
        while (i < text.length && depth > 0) {
            val c = text[i]
            when {
                c == '\\' && i + 1 < text.length -> {
                    val next = text[i + 1]
                    when (next) {
                        'n' -> { sb.append('\n'); i += 2 }
                        'r' -> { sb.append('\r'); i += 2 }
                        't' -> { sb.append('\t'); i += 2 }
                        'b' -> { sb.append('\b'); i += 2 }
                        'f' -> { i += 2 }
                        '(', ')', '\\' -> { sb.append(next); i += 2 }
                        in '0'..'7' -> {
                            var octEnd = i + 2
                            while (octEnd < text.length && octEnd < i + 4 && text[octEnd] in '0'..'7') octEnd++
                            val code = text.substring(i + 1, octEnd).toIntOrNull(8) ?: 32
                            sb.append(code.toChar())
                            i = octEnd
                        }
                        else -> { sb.append(next); i += 2 }
                    }
                }
                c == '(' -> {
                    depth++
                    sb.append(c)
                    i++
                }
                c == ')' -> {
                    depth--
                    if (depth > 0) sb.append(c)
                    i++
                }
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        return sb.toString() to i
    }

    private fun readTjArray(text: String, openBracketIdx: Int): Pair<List<Any>, Int> {
        val items = ArrayList<Any>()
        var i = openBracketIdx + 1
        while (i < text.length) {
            val c = text[i]
            when {
                c.isWhitespace() -> i++
                c == ']' -> return items to (i + 1)
                c == '(' -> {
                    val (lit, nextIdx) = readLiteralString(text, i)
                    items.add(PdfLiteral(lit))
                    i = nextIdx
                }
                c == '<' -> {
                    val endHex = text.indexOf('>', i + 1)
                    if (endHex < 0) return items to text.length
                    items.add(PdfHex(text.substring(i + 1, endHex)))
                    i = endHex + 1
                }
                else -> {
                    val start = i
                    while (i < text.length && !text[i].isWhitespace() && text[i] !in "()<[]") i++
                    text.substring(start, i).toFloatOrNull()?.let { items.add(it) }
                }
            }
        }
        return items to text.length
    }

    private fun decodeLiteralToken(raw: String, cmap: Map<Int, String>?): String {
        if (cmap == null || cmap.isEmpty()) {
            return raw.filter { it == '\n' || it == '\t' || it.code >= 32 }
        }
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            val mapped = cmap[ch.code]
            if (mapped != null) sb.append(mapped) else if (ch.code >= 32) sb.append(ch)
        }
        return sb.toString()
    }

    private fun decodeHexToken(rawHex: String, cmap: Map<Int, String>?): String {
        val hex = rawHex.filter { !it.isWhitespace() }
        if (hex.isEmpty()) return ""
        val step = if (cmap != null && cmap.keys.any { it > 0xFF } && hex.length >= 4) 4 else 2
        val sb = StringBuilder()
        var i = 0
        while (i + step <= hex.length) {
            val code = hex.substring(i, i + step).toIntOrNull(16) ?: 0
            val mapped = cmap?.get(code)
            if (mapped != null) {
                sb.append(mapped)
            } else if (code in 32..126 || code >= 160) {
                sb.append(code.toChar())
            }
            i += step
        }
        return sb.toString()
    }
}
