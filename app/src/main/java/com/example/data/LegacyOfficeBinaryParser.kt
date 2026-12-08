package com.example.data

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import java.util.TreeMap
import kotlin.math.abs

/**
 * Pure-Kotlin offline parser for legacy Microsoft Office formats:
 * - .doc (Word 97-2003 OLE2 Piece Table + Word XML + HTML-saved .doc)
 * - .xls (Excel 97-2003 BIFF8 Workbook/SST/RK/NUMBER/FORMULA + SpreadsheetML + HTML table exports)
 * - .ppt (PowerPoint 97-2003 OLE2 SlideListWithText / Slide / Notes containers)
 */
internal object LegacyOfficeBinaryParser {

    private val WINDOWS_1252: Charset = runCatching { Charset.forName("windows-1252") }.getOrDefault(Charsets.ISO_8859_1)

    // -------------------------------------------------------------------------
    // WORD (.doc, Word XML, HTML-saved .doc)
    // -------------------------------------------------------------------------

    fun parseLegacyDocWithLayout(bytes: ByteArray, fileName: String): WordDocumentData {
        if (bytes.isEmpty()) return WordDocumentData(listOf(WordBlock("(Empty document)")))

        val headSample = decodeHeaderSample(bytes)
        if (OfficeXmlFormatParser.isOfficeDocumentXml(headSample)) {
            val xmlBlocks = OfficeXmlFormatParser.tryParseOfficeOrMediaXml(decodeBestText(bytes))
            if (!xmlBlocks.isNullOrEmpty()) {
                return WordDocumentData(blocks = xmlBlocks, layout = OfficeLayoutResolver.DEFAULT_WORD_A4)
            }
        }

        if (looksLikeHtml(headSample)) {
            val htmlBlocks = parseHtmlToWordBlocks(decodeBestText(bytes))
            if (htmlBlocks.isNotEmpty()) {
                return WordDocumentData(blocks = htmlBlocks, layout = OfficeLayoutResolver.DEFAULT_WORD_A4)
            }
        }

        val ole = Ole2CompoundFile.parse(bytes)
        if (ole != null) {
            val wordDoc = ole.readStream("WordDocument")
            if (wordDoc != null && wordDoc.size >= 0x200) {
                val parsedText = extractWordTextFromFib(ole, wordDoc)
                if (!parsedText.isNullOrBlank()) {
                    val blocks = wordTextToBlocks(parsedText)
                    if (blocks.isNotEmpty()) {
                        return WordDocumentData(blocks = blocks, layout = OfficeLayoutResolver.DEFAULT_WORD_A4)
                    }
                }
                val streamFallback = extractReadableRuns(wordDoc)
                val fallbackBlocks = cleanLinesToWordBlocks(streamFallback)
                if (fallbackBlocks.isNotEmpty()) {
                    return WordDocumentData(blocks = fallbackBlocks, layout = OfficeLayoutResolver.DEFAULT_WORD_A4)
                }
            }
        }

        val plainFallback = extractReadableRuns(bytes)
        val blocks = cleanLinesToWordBlocks(plainFallback)
        return if (blocks.isNotEmpty()) {
            WordDocumentData(blocks = blocks, layout = OfficeLayoutResolver.DEFAULT_WORD_A4)
        } else {
            WordDocumentData(listOf(WordBlock("No readable content found in $fileName.")))
        }
    }

    fun parseDecryptedLegacyWord(
        wordDoc: ByteArray,
        tableStream: ByteArray,
        fileName: String
    ): WordDocumentData {
        val parsedText = extractWordTextFromFibStreams(wordDoc, tableStream)
        if (!parsedText.isNullOrBlank()) {
            val blocks = wordTextToBlocks(parsedText)
            if (blocks.isNotEmpty()) {
                return WordDocumentData(blocks = blocks, layout = OfficeLayoutResolver.DEFAULT_WORD_A4)
            }
        }
        val streamFallback = extractReadableRuns(wordDoc)
        val fallbackBlocks = cleanLinesToWordBlocks(streamFallback)
        return if (fallbackBlocks.isNotEmpty()) {
            WordDocumentData(blocks = fallbackBlocks, layout = OfficeLayoutResolver.DEFAULT_WORD_A4)
        } else {
            WordDocumentData(listOf(WordBlock("No readable content found in $fileName.")))
        }
    }

    private fun extractWordTextFromFib(ole: Ole2CompoundFile, wordDoc: ByteArray): String? {
        if (wordDoc.size < 0x200) return null
        val fib = ByteBuffer.wrap(wordDoc).order(ByteOrder.LITTLE_ENDIAN)
        val wIdent = fib.getShort(0).toInt() and 0xFFFF
        if (wIdent != 0xA5EC && wIdent != 0xA5DC) return null

        val flags = fib.getShort(0x000A).toInt() and 0xFFFF
        val useTable1 = (flags and 0x0200) != 0
        val tableStream = ole.readStream(if (useTable1) "1Table" else "0Table")
            ?: ole.readStream(if (useTable1) "0Table" else "1Table")
            ?: return null
        return extractWordTextFromFibStreams(wordDoc, tableStream)
    }

    private fun extractWordTextFromFibStreams(wordDoc: ByteArray, tableStream: ByteArray): String? {
        if (wordDoc.size < 0x200) return null
        val fib = ByteBuffer.wrap(wordDoc).order(ByteOrder.LITTLE_ENDIAN)
        val wIdent = fib.getShort(0).toInt() and 0xFFFF
        if (wIdent != 0xA5EC && wIdent != 0xA5DC) return null

        val ccpText = fib.getInt(0x004C)
        if (ccpText <= 0 || wordDoc.size < 0x01AA) return null

        val fcClx = fib.getInt(0x01A2)
        val lcbClx = fib.getInt(0x01A6)
        if (fcClx < 0 || lcbClx <= 0 || fcClx + lcbClx > tableStream.size) return null

        val clxBuf = ByteBuffer.wrap(tableStream, fcClx, lcbClx).order(ByteOrder.LITTLE_ENDIAN)
        var pos = fcClx
        val clxEnd = fcClx + lcbClx
        while (pos < clxEnd) {
            val clxt = tableStream[pos].toInt() and 0xFF
            if (clxt == 0x01) {
                if (pos + 3 > clxEnd) return null
                val cbGrpprl = clxBuf.getShort(pos + 1).toInt() and 0xFFFF
                pos += 3 + cbGrpprl
            } else if (clxt == 0x02) {
                if (pos + 5 > clxEnd) return null
                val lcb = clxBuf.getInt(pos + 1)
                pos += 5
                if (lcb < 12 || pos + lcb > clxEnd) return null
                val pieceCount = (lcb - 4) / 12
                if (pieceCount <= 0) return null
                val cps = IntArray(pieceCount + 1) { idx -> clxBuf.getInt(pos + idx * 4) }
                val pcdBase = pos + (pieceCount + 1) * 4

                val out = StringBuilder(ccpText.coerceAtMost(2_000_000))
                for (i in 0 until pieceCount) {
                    val cpStart = cps[i]
                    val cpEnd = cps[i + 1]
                    if (cpStart >= ccpText) break
                    val clippedEnd = minOf(cpEnd, ccpText)
                    val charCount = clippedEnd - cpStart
                    if (charCount <= 0) continue

                    val fcRaw = clxBuf.getInt(pcdBase + i * 8 + 2)
                    val isCompressed = (fcRaw and 0x40000000) != 0
                    val fc = if (isCompressed) (fcRaw and 0x3FFFFFFF) / 2 else (fcRaw and 0x3FFFFFFF)
                    if (fc < 0 || fc >= wordDoc.size) continue

                    if (isCompressed) {
                        val available = minOf(charCount, wordDoc.size - fc)
                        if (available > 0) {
                            out.append(String(wordDoc, fc, available, WINDOWS_1252))
                        }
                    } else {
                        val byteLen = minOf(charCount * 2, (wordDoc.size - fc) and 0xFFFFFFFE.toInt())
                        if (byteLen > 0) {
                            out.append(String(wordDoc, fc, byteLen, Charsets.UTF_16LE))
                        }
                    }
                }
                return out.toString()
            } else {
                break
            }
        }
        return null
    }

    private fun wordTextToBlocks(rawText: String): List<WordBlock> {
        val cleaned = stripWordFieldCodes(rawText)
        val blocks = mutableListOf<WordBlock>()
        val pendingTableRows = mutableListOf<WordTableRow>()
        val currentRowCells = mutableListOf<String>()
        val paraBuf = StringBuilder()

        fun flushTable() {
            if (pendingTableRows.isNotEmpty()) {
                val maxCols = pendingTableRows.maxOfOrNull { it.cells.size }?.coerceAtLeast(1) ?: 1
                val normalizedRows = pendingTableRows.mapIndexed { rIdx, row ->
                    val padded = row.cells.toMutableList()
                    while (padded.size < maxCols) padded.add(WordTableCell(paragraphs = emptyList()))
                    if (rIdx == 0) {
                        WordTableRow(
                            cells = padded.map { c ->
                                c.copy(
                                    backgroundRgb = 0xEFF6FF,
                                    paragraphs = c.paragraphs.map { it.copy(isBold = true) }
                                )
                            },
                            isHeader = true
                        )
                    } else {
                        WordTableRow(cells = padded, isHeader = false)
                    }
                }
                blocks.add(WordBlock(tableRows = normalizedRows, tableHasBorders = true, spaceAfterPt = 8f))
                pendingTableRows.clear()
            }
        }

        fun flushParagraph(isShortLineCandidate: Boolean) {
            val text = paraBuf.toString().replace('\u000B', '\n').trim()
            paraBuf.clear()
            if (text.isEmpty()) return
            flushTable()
            val isHeading = isShortLineCandidate && blocks.isEmpty() && text.length in 2..80 && !text.endsWith(".")
            blocks.add(
                WordBlock(
                    text = text,
                    isHeading = isHeading,
                    headingLevel = if (isHeading) 2 else 0,
                    spaceAfterPt = 6f
                )
            )
        }

        for (ch in cleaned) {
            when (ch) {
                '\u0007' -> {
                    val cellOrEmpty = paraBuf.toString().replace('\u000B', '\n').trim()
                    paraBuf.clear()
                    if (currentRowCells.isNotEmpty() && cellOrEmpty.isEmpty()) {
                        // Row end marker in Word binary tables (0x07 at end of row)
                        pendingTableRows.add(
                            WordTableRow(
                                cells = currentRowCells.map { text ->
                                    WordTableCell(paragraphs = listOf(WordBlock(text = text)))
                                }
                            )
                        )
                        currentRowCells.clear()
                    } else {
                        currentRowCells.add(cellOrEmpty)
                    }
                }
                '\r', '\n' -> {
                    if (currentRowCells.isNotEmpty()) {
                        val cellText = paraBuf.toString().trim()
                        paraBuf.clear()
                        if (cellText.isNotEmpty()) currentRowCells.add(cellText)
                        pendingTableRows.add(
                            WordTableRow(
                                cells = currentRowCells.map { text ->
                                    WordTableCell(paragraphs = listOf(WordBlock(text = text)))
                                }
                            )
                        )
                        currentRowCells.clear()
                    } else {
                        flushParagraph(isShortLineCandidate = true)
                    }
                }
                '\u000C' -> {
                    flushParagraph(isShortLineCandidate = false)
                    flushTable()
                    if (blocks.isNotEmpty() && !blocks.last().isPageBreak) {
                        blocks.add(WordBlock(isPageBreak = true))
                    }
                }
                '\t' -> paraBuf.append("    ")
                else -> {
                    if (ch >= ' ' || ch == '\u000B') {
                        paraBuf.append(ch)
                    }
                }
            }
        }
        if (currentRowCells.isNotEmpty()) {
            val tail = paraBuf.toString().trim()
            paraBuf.clear()
            if (tail.isNotEmpty()) currentRowCells.add(tail)
            pendingTableRows.add(
                WordTableRow(
                    cells = currentRowCells.map { text ->
                        WordTableCell(paragraphs = listOf(WordBlock(text = text)))
                    }
                )
            )
            currentRowCells.clear()
        }
        flushParagraph(isShortLineCandidate = true)
        flushTable()
        return blocks
    }

    private fun stripWordFieldCodes(raw: String): String {
        val sb = StringBuilder(raw.length)
        var fieldInstrDepth = 0
        var inInstruction = false
        for (ch in raw) {
            when (ch) {
                '\u0013' -> {
                    fieldInstrDepth++
                    inInstruction = true
                }
                '\u0014' -> {
                    inInstruction = false
                }
                '\u0015' -> {
                    if (fieldInstrDepth > 0) fieldInstrDepth--
                    inInstruction = false
                }
                else -> {
                    if (!inInstruction && ch != '\u0001' && ch != '\u0002' && ch != '\u0005' && ch != '\u0008') {
                        sb.append(ch)
                    }
                }
            }
        }
        return sb.toString()
    }

    private fun cleanLinesToWordBlocks(raw: String): List<WordBlock> {
        return raw.lines()
            .map { it.trim() }
            .filter { it.length >= 2 && it.any { ch -> ch.isLetterOrDigit() } }
            .distinct()
            .mapIndexed { idx, line ->
                WordBlock(text = line, isHeading = idx == 0 && line.length < 80, spaceAfterPt = 6f)
            }
    }

    // -------------------------------------------------------------------------
    // EXCEL (.xls BIFF8, SpreadsheetML, HTML table exports)
    // -------------------------------------------------------------------------

    fun parseDecryptedLegacyXls(workbookStream: ByteArray, fileName: String): ExcelWorkbook {
        val parsed = parseBiff8Workbook(workbookStream)
        if (parsed.sheets.isNotEmpty()) return parsed
        return ExcelWorkbook(
            listOf(
                ExcelSheet(
                    name = "Sheet1",
                    maxColumns = 1,
                    rows = listOf(
                        ExcelRow(
                            rowNumber = 1,
                            cells = listOf(ExcelCell(colIndex = 0, text = "No readable worksheet content found in $fileName."))
                        )
                    )
                )
            )
        )
    }

    fun parseLegacyXls(bytes: ByteArray, fileName: String): ExcelWorkbook {
        if (bytes.isEmpty()) return ExcelWorkbook(listOf(ExcelSheet(name = "Sheet1")))

        val headSample = decodeHeaderSample(bytes)
        if (OfficeXmlFormatParser.isOfficeDocumentXml(headSample)) {
            val xmlBlocks = OfficeXmlFormatParser.tryParseOfficeOrMediaXml(decodeBestText(bytes))
            if (!xmlBlocks.isNullOrEmpty()) {
                val sheets = xmlBlocksToExcelSheets(xmlBlocks)
                if (sheets.isNotEmpty()) {
                    return ExcelWorkbook(sheets = sheets, layout = sheets.first().layout)
                }
            }
        }

        if (looksLikeHtml(headSample)) {
            val sheets = parseHtmlTablesToExcel(decodeBestText(bytes))
            if (sheets.isNotEmpty()) {
                return ExcelWorkbook(sheets = sheets, layout = sheets.first().layout)
            }
        }

        val ole = Ole2CompoundFile.parse(bytes)
        if (ole != null) {
            val wbStream = ole.readStream("Workbook", "Book")
            if (wbStream != null && wbStream.size >= 8) {
                val parsed = parseBiff8Workbook(wbStream)
                if (parsed.sheets.isNotEmpty()) {
                    return parsed
                }
            }
        }

        // Plain delimited text accidentally saved with .xls extension
        if (isMostlyPrintableText(bytes)) {
            val text = decodeBestText(bytes)
            val rows = text.lines()
                .filter { it.isNotBlank() }
                .take(1500)
                .mapIndexed { rIdx, line ->
                    val sep = if (line.contains('\t')) '\t' else ','
                    val cells = line.split(sep).take(42).mapIndexed { cIdx, rawVal ->
                        ExcelCell(colIndex = cIdx, text = rawVal.trim().trim('"'), isBold = rIdx == 0)
                    }
                    ExcelRow(rowNumber = rIdx + 1, cells = cells, isHeaderLikely = rIdx == 0)
                }
            if (rows.isNotEmpty()) {
                val maxCols = rows.maxOfOrNull { it.cells.size } ?: 1
                return ExcelWorkbook(listOf(ExcelSheet(name = "Sheet1", maxColumns = maxCols, rows = rows)))
            }
        }

        val extracted = extractReadableRuns(bytes)
        val lines = extracted.lines()
            .map { it.trim() }
            .filter { it.length >= 2 && it.any { ch -> ch.isLetterOrDigit() } }
            .distinct()
            .take(500)

        val rows = if (lines.isEmpty()) {
            listOf(
                ExcelRow(
                    rowNumber = 1,
                    cells = listOf(ExcelCell(colIndex = 0, text = "No readable legacy .xls content found in $fileName."))
                )
            )
        } else {
            lines.mapIndexed { idx, line ->
                val cols = line.split('\t').filter { it.isNotBlank() }.ifEmpty { listOf(line) }
                ExcelRow(
                    rowNumber = idx + 1,
                    cells = cols.take(12).mapIndexed { cIdx, cellText ->
                        ExcelCell(colIndex = cIdx, text = cellText.trim(), isBold = idx == 0)
                    },
                    isHeaderLikely = idx == 0
                )
            }
        }
        val maxCols = rows.maxOfOrNull { it.cells.maxOfOrNull { c -> c.colIndex + 1 } ?: 1 } ?: 1
        return ExcelWorkbook(listOf(ExcelSheet(name = "Sheet1", maxColumns = maxCols, rows = rows)))
    }

    private data class BiffBoundSheet(val offset: Int, val name: String, val isHidden: Boolean)

    private data class BiffRecord(val id: Int, val payload: ByteArray)

    private fun readBiffRecordsWithContinue(stream: ByteArray, startPos: Int, endPos: Int = stream.size): List<BiffRecord> {
        val buf = ByteBuffer.wrap(stream).order(ByteOrder.LITTLE_ENDIAN)
        val records = mutableListOf<BiffRecord>()
        var pos = startPos
        val limit = endPos.coerceAtMost(stream.size)
        while (pos + 4 <= limit) {
            val id = buf.getShort(pos).toInt() and 0xFFFF
            val len = buf.getShort(pos + 2).toInt() and 0xFFFF
            pos += 4
            if (pos + len > limit) break
            val payload = stream.copyOfRange(pos, pos + len)
            pos += len
            if (id == 0x003C && records.isNotEmpty()) {
                // Keep CONTINUE separate only if needed by SST; for general records append bytes cleanly
                records.add(BiffRecord(id, payload))
            } else {
                records.add(BiffRecord(id, payload))
            }
        }
        return records
    }

    private fun parseBiff8Workbook(stream: ByteArray): ExcelWorkbook {
        val globalRecords = readBiffRecordsWithContinue(stream, 0)
        val boundSheets = mutableListOf<BiffBoundSheet>()
        val sstChunks = mutableListOf<ByteArray>()
        var collectingSst = false
        var seenFirstEof = false

        for (rec in globalRecords) {
            when (rec.id) {
                0x000A -> {
                    // EOF of workbook globals
                    if (boundSheets.isNotEmpty() || sstChunks.isNotEmpty() || seenFirstEof) break
                    seenFirstEof = true
                    collectingSst = false
                }
                0x0085 -> {
                    collectingSst = false
                    if (rec.payload.size >= 8) {
                        val b = ByteBuffer.wrap(rec.payload).order(ByteOrder.LITTLE_ENDIAN)
                        val offset = b.getInt(0)
                        val state = rec.payload[4].toInt() and 0x03
                        val charCount = rec.payload[6].toInt() and 0xFF
                        val flags = rec.payload[7].toInt() and 0xFF
                        val isUnicode = (flags and 0x01) != 0
                        val nameStart = 8
                        val name = if (isUnicode) {
                            val byteLen = minOf(charCount * 2, (rec.payload.size - nameStart).coerceAtLeast(0))
                            String(rec.payload, nameStart, byteLen, Charsets.UTF_16LE)
                        } else {
                            val byteLen = minOf(charCount, (rec.payload.size - nameStart).coerceAtLeast(0))
                            String(rec.payload, nameStart, byteLen, WINDOWS_1252)
                        }.trim()
                        boundSheets.add(
                            BiffBoundSheet(
                                offset = offset,
                                name = name.ifBlank { "Sheet ${boundSheets.size + 1}" },
                                isHidden = state != 0
                            )
                        )
                    }
                }
                0x00FC -> {
                    collectingSst = true
                    sstChunks.add(rec.payload)
                }
                0x003C -> {
                    if (collectingSst) sstChunks.add(rec.payload)
                }
                else -> {
                    collectingSst = false
                }
            }
        }

        val sharedStrings = if (sstChunks.isNotEmpty()) parseBiff8Sst(sstChunks) else emptyList()

        val sheetsToParse = boundSheets.filter { !it.isHidden }.ifEmpty { boundSheets }.take(24)
        if (sheetsToParse.isEmpty()) return ExcelWorkbook(emptyList())

        val sortedAllOffsets = boundSheets.map { it.offset }.sorted()
        val sheets = sheetsToParse.map { sheetMeta ->
            val nextOffset = sortedAllOffsets.firstOrNull { it > sheetMeta.offset } ?: stream.size
            parseBiff8Worksheet(sheetMeta.name, stream, sheetMeta.offset, nextOffset, sharedStrings)
        }
        val primaryLayout = sheets.firstOrNull()?.layout ?: OfficeLayoutResolver.DEFAULT_EXCEL_A4_LANDSCAPE
        return ExcelWorkbook(sheets = sheets, layout = primaryLayout)
    }

    private fun parseBiff8Sst(chunks: List<ByteArray>): List<String> {
        val first = chunks.firstOrNull() ?: return emptyList()
        if (first.size < 8) return emptyList()
        val uniqueCount = ByteBuffer.wrap(first, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.coerceIn(0, 200_000)
        val strings = ArrayList<String>(uniqueCount.coerceAtMost(10_000))

        var chunkIdx = 0
        var pos = 8

        fun ensureAvailable(needed: Int): Boolean {
            while (pos >= chunks[chunkIdx].size) {
                chunkIdx++
                if (chunkIdx >= chunks.size) return false
                pos = 0
            }
            return chunks[chunkIdx].size - pos >= needed
        }

        fun readByte(): Int? {
            if (!ensureAvailable(1)) return null
            return chunks[chunkIdx][pos++].toInt() and 0xFF
        }

        fun readUShort(): Int? {
            val b0 = readByte() ?: return null
            val b1 = readByte() ?: return null
            return b0 or (b1 shl 8)
        }

        fun readInt(): Int? {
            val b0 = readByte() ?: return null
            val b1 = readByte() ?: return null
            val b2 = readByte() ?: return null
            val b3 = readByte() ?: return null
            return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        }

        fun skipBytes(count: Int): Boolean {
            var rem = count
            while (rem > 0) {
                if (chunkIdx >= chunks.size) return false
                val avail = chunks[chunkIdx].size - pos
                if (avail <= 0) {
                    chunkIdx++
                    pos = 0
                    continue
                }
                val step = minOf(rem, avail)
                pos += step
                rem -= step
            }
            return true
        }

        repeat(uniqueCount) {
            val charLen = readUShort() ?: return strings
            val flags = readByte() ?: return strings
            var isUnicode = (flags and 0x01) != 0
            val hasPhonetic = (flags and 0x04) != 0
            val hasRichText = (flags and 0x08) != 0

            val richRunCount = if (hasRichText) (readUShort() ?: return strings) else 0
            val phoneticBytes = if (hasPhonetic) (readInt() ?: return strings) else 0

            val sb = StringBuilder(charLen.coerceAtMost(4096))
            var remainingChars = charLen
            while (remainingChars > 0) {
                if (pos >= chunks[chunkIdx].size) {
                    chunkIdx++
                    if (chunkIdx >= chunks.size) break
                    // First byte of a CONTINUE chunk that splits string character data is the option flag
                    val contFlag = chunks[chunkIdx][0].toInt() and 0xFF
                    isUnicode = (contFlag and 0x01) != 0
                    pos = 1
                }
                val chunk = chunks[chunkIdx]
                val availBytes = chunk.size - pos
                if (availBytes <= 0) continue

                if (isUnicode) {
                    val charsHere = minOf(remainingChars, availBytes / 2)
                    if (charsHere > 0) {
                        sb.append(String(chunk, pos, charsHere * 2, Charsets.UTF_16LE))
                        pos += charsHere * 2
                        remainingChars -= charsHere
                    } else {
                        break
                    }
                } else {
                    val charsHere = minOf(remainingChars, availBytes)
                    sb.append(String(chunk, pos, charsHere, WINDOWS_1252))
                    pos += charsHere
                    remainingChars -= charsHere
                }
            }

            if (richRunCount > 0 && !skipBytes(richRunCount * 4)) return strings
            if (phoneticBytes > 0 && !skipBytes(phoneticBytes)) return strings
            strings.add(sb.toString())
        }
        return strings
    }

    private fun parseBiff8Worksheet(
        name: String,
        stream: ByteArray,
        startOffset: Int,
        endOffset: Int,
        sharedStrings: List<String>
    ): ExcelSheet {
        val records = readBiffRecordsWithContinue(stream, startOffset.coerceAtLeast(0), endOffset)
        val cellMap = TreeMap<Int, TreeMap<Int, ExcelCell>>()
        var lastFormulaCoords: Pair<Int, Int>? = null
        var maxCol = 0

        fun putCell(row: Int, col: Int, text: String, isNumeric: Boolean = false) {
            if (row !in 0 until 1500 || col !in 0 until 42) return
            val rowCells = cellMap.getOrPut(row) { TreeMap() }
            rowCells[col] = ExcelCell(
                colIndex = col,
                text = text,
                isBold = row == 0,
                alignment = if (isNumeric) DocAlignment.RIGHT else DocAlignment.LEFT
            )
            if (col + 1 > maxCol) maxCol = col + 1
        }

        for (rec in records) {
            if (rec.id == 0x000A) break
            val p = rec.payload
            val buf = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN)
            when (rec.id) {
                0x00FD -> {
                    // LABELSST: row(2), col(2), xf(2), sstIdx(4)
                    if (p.size >= 10) {
                        val r = buf.getShort(0).toInt() and 0xFFFF
                        val c = buf.getShort(2).toInt() and 0xFFFF
                        val sstIdx = buf.getInt(6)
                        if (sstIdx in sharedStrings.indices) {
                            putCell(r, c, sharedStrings[sstIdx])
                        }
                    }
                    lastFormulaCoords = null
                }
                0x0204 -> {
                    // LABEL (BIFF5/8): row(2), col(2), xf(2), cch(2), [flags(1)], chars
                    if (p.size >= 8) {
                        val r = buf.getShort(0).toInt() and 0xFFFF
                        val c = buf.getShort(2).toInt() and 0xFFFF
                        val cch = buf.getShort(6).toInt() and 0xFFFF
                        val text = decodeBiffShortOrLongString(p, 8, cch)
                        putCell(r, c, text)
                    }
                    lastFormulaCoords = null
                }
                0x00D6 -> {
                    // RSTRING
                    if (p.size >= 9) {
                        val r = buf.getShort(0).toInt() and 0xFFFF
                        val c = buf.getShort(2).toInt() and 0xFFFF
                        val cch = buf.getShort(6).toInt() and 0xFFFF
                        val text = decodeBiffShortOrLongString(p, 8, cch)
                        putCell(r, c, text)
                    }
                    lastFormulaCoords = null
                }
                0x027E -> {
                    // RK: row(2), col(2), xf(2), rk(4)
                    if (p.size >= 10) {
                        val r = buf.getShort(0).toInt() and 0xFFFF
                        val c = buf.getShort(2).toInt() and 0xFFFF
                        val value = decodeRkNumber(buf.getInt(6))
                        putCell(r, c, formatNumber(value), isNumeric = true)
                    }
                    lastFormulaCoords = null
                }
                0x00BD -> {
                    // MULRK: row(2), colFirst(2), [xf(2), rk(4)]..., colLast(2)
                    if (p.size >= 12) {
                        val r = buf.getShort(0).toInt() and 0xFFFF
                        val colFirst = buf.getShort(2).toInt() and 0xFFFF
                        val numEntries = (p.size - 6) / 6
                        for (i in 0 until numEntries) {
                            val rk = buf.getInt(4 + i * 6 + 2)
                            putCell(r, colFirst + i, formatNumber(decodeRkNumber(rk)), isNumeric = true)
                        }
                    }
                    lastFormulaCoords = null
                }
                0x0203 -> {
                    // NUMBER: row(2), col(2), xf(2), ieeeDouble(8)
                    if (p.size >= 14) {
                        val r = buf.getShort(0).toInt() and 0xFFFF
                        val c = buf.getShort(2).toInt() and 0xFFFF
                        val d = buf.getDouble(6)
                        if (d.isFinite()) {
                            putCell(r, c, formatNumber(d), isNumeric = true)
                        }
                    }
                    lastFormulaCoords = null
                }
                0x0205 -> {
                    // BOOLERR: row(2), col(2), xf(2), value(1), isErr(1)
                    if (p.size >= 8) {
                        val r = buf.getShort(0).toInt() and 0xFFFF
                        val c = buf.getShort(2).toInt() and 0xFFFF
                        val valByte = p[6].toInt() and 0xFF
                        val isErr = (p[7].toInt() and 0xFF) != 0
                        val txt = if (isErr) "#ERR" else if (valByte != 0) "TRUE" else "FALSE"
                        putCell(r, c, txt)
                    }
                    lastFormulaCoords = null
                }
                0x0006 -> {
                    // FORMULA: row(2), col(2), xf(2), cachedResult(8)
                    if (p.size >= 14) {
                        val r = buf.getShort(0).toInt() and 0xFFFF
                        val c = buf.getShort(2).toInt() and 0xFFFF
                        val flag0 = p[6].toInt() and 0xFF
                        val marker = buf.getShort(12).toInt() and 0xFFFF
                        if (marker == 0xFFFF) {
                            when (flag0) {
                                0 -> lastFormulaCoords = r to c // string result follows in 0x0207 STRING
                                1 -> {
                                    putCell(r, c, if (p[8].toInt() != 0) "TRUE" else "FALSE")
                                    lastFormulaCoords = null
                                }
                                2 -> {
                                    putCell(r, c, "#ERR")
                                    lastFormulaCoords = null
                                }
                                else -> lastFormulaCoords = null
                            }
                        } else {
                            val d = buf.getDouble(6)
                            if (d.isFinite()) {
                                putCell(r, c, formatNumber(d), isNumeric = true)
                            }
                            lastFormulaCoords = null
                        }
                    }
                }
                0x0207 -> {
                    // STRING record following FORMULA
                    val coords = lastFormulaCoords
                    if (coords != null && p.size >= 3) {
                        val cch = buf.getShort(0).toInt() and 0xFFFF
                        val text = decodeBiffShortOrLongString(p, 2, cch)
                        putCell(coords.first, coords.second, text)
                    }
                    lastFormulaCoords = null
                }
                else -> {
                    if (rec.id != 0x003C) lastFormulaCoords = null
                }
            }
        }

        val rows = cellMap.entries.map { (rowIdx, colsMap) ->
            val firstRowHeader = rowIdx == (cellMap.firstKey() ?: 0)
            ExcelRow(
                rowNumber = rowIdx + 1,
                cells = colsMap.values.toList(),
                isHeaderLikely = firstRowHeader
            )
        }
        return ExcelSheet(
            name = name,
            maxColumns = maxCol.coerceAtLeast(1),
            rows = rows,
            layout = OfficeLayoutResolver.DEFAULT_EXCEL_A4_LANDSCAPE
        )
    }

    private fun decodeBiffShortOrLongString(payload: ByteArray, offset: Int, cch: Int): String {
        if (offset >= payload.size || cch <= 0) return ""
        val flags = payload[offset].toInt() and 0xFF
        val isUnicode = (flags and 0x01) != 0
        val start = offset + 1
        if (start >= payload.size) return ""
        return if (isUnicode) {
            val byteLen = minOf(cch * 2, (payload.size - start) and 0xFFFFFFFE.toInt())
            if (byteLen > 0) String(payload, start, byteLen, Charsets.UTF_16LE) else ""
        } else {
            val byteLen = minOf(cch, payload.size - start)
            if (byteLen > 0) String(payload, start, byteLen, WINDOWS_1252) else ""
        }
    }

    private fun decodeRkNumber(rk: Int): Double {
        val isInt = (rk and 0x02) != 0
        val div100 = (rk and 0x01) != 0
        var value = if (isInt) {
            (rk shr 2).toDouble()
        } else {
            val bits = (rk and 0xFFFFFFFC.toInt()).toLong() shl 32
            java.lang.Double.longBitsToDouble(bits)
        }
        if (div100) value /= 100.0
        return value
    }

    private fun formatNumber(value: Double): String {
        if (!value.isFinite()) return ""
        val roundedLong = value.toLong()
        if (abs(value - roundedLong.toDouble()) < 1e-10 && abs(value) < 1e14) {
            return roundedLong.toString()
        }
        val fmt = DecimalFormat("#,##0.######", DecimalFormatSymbols(Locale.US))
        return fmt.format(value)
    }

    private fun xmlBlocksToExcelSheets(blocks: List<WordBlock>): List<ExcelSheet> {
        val sheets = mutableListOf<ExcelSheet>()
        var pendingTitle = "Sheet 1"
        for (block in blocks) {
            if (block.isHeading && block.text.isNotBlank()) {
                pendingTitle = block.text.trim()
            } else if (block.tableRows.isNotEmpty()) {
                val excelRows = block.tableRows.mapIndexed { rIdx, tr ->
                    ExcelRow(
                        rowNumber = rIdx + 1,
                        cells = tr.cells.mapIndexed { cIdx, tc ->
                            ExcelCell(
                                colIndex = cIdx,
                                text = tc.paragraphs.joinToString(" ") { it.text }.trim(),
                                isBold = tr.isHeader || tc.paragraphs.any { it.isBold }
                            )
                        },
                        isHeaderLikely = tr.isHeader
                    )
                }
                val maxCols = excelRows.maxOfOrNull { it.cells.size } ?: 1
                sheets.add(
                    ExcelSheet(
                        name = pendingTitle.ifBlank { "Sheet ${sheets.size + 1}" },
                        maxColumns = maxCols,
                        rows = excelRows
                    )
                )
            }
        }
        return sheets
    }

    // -------------------------------------------------------------------------
    // POWERPOINT (.ppt OLE2 PowerPoint Document stream)
    // -------------------------------------------------------------------------

    fun parseLegacyPpt(bytes: ByteArray): PresentationDeck {
        if (bytes.isEmpty()) {
            return PresentationDeck(emptyList(), OfficeLayoutResolver.DEFAULT_SLIDE_16_9)
        }

        val ole = Ole2CompoundFile.parse(bytes)
        val pptStream = ole?.readStream("PowerPoint Document")
        if (pptStream != null && pptStream.size >= 8) {
            val structuredSlides = parsePptStreamSlides(pptStream)
            if (structuredSlides.isNotEmpty()) {
                return PresentationDeck(
                    slides = structuredSlides,
                    layout = OfficeLayoutResolver.DEFAULT_SLIDE_16_9
                )
            }
        }

        // Fallback scanning raw records if OLE container was missing or non-standard
        val fallbackSlides = parseRawPptAtoms(pptStream ?: bytes)
        return PresentationDeck(
            slides = fallbackSlides,
            layout = OfficeLayoutResolver.DEFAULT_SLIDE_16_9
        )
    }

    private data class MutableLegacySlide(
        var title: String = "",
        val bodyLines: MutableList<String> = mutableListOf(),
        val notesLines: MutableList<String> = mutableListOf()
    )

    private fun parsePptStreamSlides(stream: ByteArray): List<SlidePage> {
        val slides = mutableListOf<MutableLegacySlide>()
        val notesByOrder = mutableListOf<String>()
        val buf = ByteBuffer.wrap(stream).order(ByteOrder.LITTLE_ENDIAN)

        fun walkRecords(start: Int, end: Int, inMainMaster: Boolean, listInstance: Int) {
            var pos = start
            while (pos + 8 <= end) {
                val verAndInst = buf.getShort(pos).toInt() and 0xFFFF
                val recVer = verAndInst and 0x000F
                val recInst = (verAndInst shr 4) and 0x0FFF
                val recType = buf.getShort(pos + 2).toInt() and 0xFFFF
                val recLen = buf.getInt(pos + 4)
                if (recLen < 0 || pos + 8 + recLen > end) break
                val bodyStart = pos + 8
                val bodyEnd = bodyStart + recLen

                if (recVer == 0x0F) {
                    // Container record
                    when (recType) {
                        0x03F8 -> {
                            // MainMaster container: skip template boilerplate text
                            walkRecords(bodyStart, bodyEnd, inMainMaster = true, listInstance = listInstance)
                        }
                        0x0FF0 -> {
                            // SlideListWithText: recInst 0 = slides, 1 = master, 2 = notes
                            walkRecords(bodyStart, bodyEnd, inMainMaster = (recInst == 1), listInstance = recInst)
                        }
                        else -> {
                            walkRecords(bodyStart, bodyEnd, inMainMaster = inMainMaster, listInstance = listInstance)
                        }
                    }
                } else if (!inMainMaster) {
                    when (recType) {
                        0x03F3 -> {
                            // SlidePersistAtom: starts a new slide or notes bucket inside SlideListWithText
                            if (listInstance == 0) {
                                slides.add(MutableLegacySlide())
                            } else if (listInstance == 2) {
                                notesByOrder.add("")
                            }
                        }
                        0x0FA0, 0x0FA8 -> {
                            val text = if (recType == 0x0FA0) {
                                String(stream, bodyStart, recLen and 0xFFFFFFFE.toInt(), Charsets.UTF_16LE)
                            } else {
                                String(stream, bodyStart, recLen, WINDOWS_1252)
                            }.replace('\r', '\n').trim()

                            if (text.isNotBlank() && text.any { it.isLetterOrDigit() }) {
                                // Peek backward? Use listInstance to classify
                                if (listInstance == 2) {
                                    if (notesByOrder.isEmpty()) notesByOrder.add(text)
                                    else {
                                        val lastIdx = notesByOrder.lastIndex
                                        notesByOrder[lastIdx] = if (notesByOrder[lastIdx].isEmpty()) {
                                            text
                                        } else {
                                            "${notesByOrder[lastIdx]}\n$text"
                                        }
                                    }
                                } else if (listInstance == 0) {
                                    val target = slides.lastOrNull() ?: MutableLegacySlide().also { slides.add(it) }
                                    val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
                                    if (target.title.isEmpty() && lines.size == 1 && lines.first().length <= 100) {
                                        target.title = lines.first()
                                    } else if (target.title.isEmpty() && lines.isNotEmpty()) {
                                        target.title = lines.first()
                                        target.bodyLines.addAll(lines.drop(1))
                                    } else {
                                        target.bodyLines.addAll(lines)
                                    }
                                }
                            }
                        }
                    }
                }
                pos = bodyEnd
            }
        }

        walkRecords(0, stream.size, inMainMaster = false, listInstance = -1)

        val nonEmptySlides = slides.filter { it.title.isNotBlank() || it.bodyLines.isNotEmpty() }
        if (nonEmptySlides.isEmpty()) return emptyList()

        return nonEmptySlides.mapIndexed { idx, s ->
            val title = s.title.ifBlank { "Slide ${idx + 1}" }
            val notes = notesByOrder.getOrNull(idx).orEmpty().trim()
            val blocks = mutableListOf<WordBlock>()
            if (title.isNotBlank()) {
                blocks.add(
                    WordBlock(
                        text = title,
                        isHeading = true,
                        headingLevel = 1,
                        isBold = true,
                        fontSizePt = 20f,
                        spaceAfterPt = 8f
                    )
                )
            }
            s.bodyLines.forEach { line ->
                blocks.add(WordBlock(text = line, isBullet = true, fontSizePt = 14f, spaceAfterPt = 4f))
            }
            SlidePage(
                slideNumber = idx + 1,
                title = title,
                bodyLines = s.bodyLines,
                blocks = blocks,
                notes = notes
            )
        }
    }

    private fun parseRawPptAtoms(bytes: ByteArray): List<SlidePage> {
        val chunks = mutableListOf<String>()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 0
        while (pos + 8 <= bytes.size) {
            val recType = buffer.getShort(pos + 2).toInt() and 0xFFFF
            val recLen = buffer.getInt(pos + 4)
            if ((recType == 0x0FA0 || recType == 0x0FA8) && recLen in 2..131072 && pos + 8 + recLen <= bytes.size) {
                val decoded = if (recType == 0x0FA0) {
                    String(bytes, pos + 8, recLen and 0xFFFFFFFE.toInt(), Charsets.UTF_16LE)
                } else {
                    String(bytes, pos + 8, recLen, WINDOWS_1252)
                }.replace('\r', '\n').trim()
                if (decoded.any { it.isLetterOrDigit() }) {
                    chunks.add(decoded)
                }
                pos += 8 + recLen
            } else {
                pos += 1
            }
        }
        if (chunks.isEmpty()) {
            val fallback = extractReadableRuns(bytes)
                .lines()
                .map { it.trim() }
                .filter { it.length >= 3 }
            if (fallback.isEmpty()) return emptyList()
            return fallback.chunked(8).mapIndexed { index, lines ->
                SlidePage(
                    slideNumber = index + 1,
                    title = lines.firstOrNull() ?: "Slide ${index + 1}",
                    bodyLines = lines.drop(1)
                )
            }
        }
        return chunks.chunked(4).mapIndexed { index, group ->
            val lines = group.flatMap { it.lines() }.map { it.trim() }.filter { it.isNotEmpty() }
            SlidePage(
                slideNumber = index + 1,
                title = lines.firstOrNull() ?: "Slide ${index + 1}",
                bodyLines = lines.drop(1)
            )
        }
    }

    // -------------------------------------------------------------------------
    // HTML helpers (for .doc / .xls files exported as HTML) & binary fallback
    // -------------------------------------------------------------------------

    private fun looksLikeHtml(sample: String): Boolean {
        val lower = sample.lowercase()
        return lower.contains("<!doctype html") ||
            lower.contains("<html") ||
            (lower.contains("<table") && lower.contains("<tr"))
    }

    private fun parseHtmlToWordBlocks(html: String): List<WordBlock> {
        val cleaned = html
            .replace(Regex("""(?is)<(script|style|head)[^>]*>.*?</\1>"""), "")
        val blocks = mutableListOf<WordBlock>()

        // Extract tables first if present, replacing them with placeholders or parsing sequentially
        val tableRegex = Regex("""(?is)<table\b[^>]*>(.*?)</table>""")
        val headingOrParaRegex = Regex("""(?is)<(h[1-6]|p|li|div)\b[^>]*>(.*?)</\1>""")

        var cursor = 0
        for (tableMatch in tableRegex.findAll(cleaned)) {
            val before = cleaned.substring(cursor, tableMatch.range.first)
            for (m in headingOrParaRegex.findAll(before)) {
                addHtmlTextBlock(m.groupValues[1], m.groupValues[2], blocks)
            }
            parseSingleHtmlTable(tableMatch.groupValues[1])?.let { rows ->
                blocks.add(WordBlock(tableRows = rows, tableHasBorders = true, spaceAfterPt = 8f))
            }
            cursor = tableMatch.range.last + 1
        }
        val tail = cleaned.substring(cursor)
        for (m in headingOrParaRegex.findAll(tail)) {
            addHtmlTextBlock(m.groupValues[1], m.groupValues[2], blocks)
        }

        if (blocks.isEmpty()) {
            val stripped = decodeHtmlEntities(cleaned.replace(Regex("""(?is)<[^>]+>"""), "\n"))
            return cleanLinesToWordBlocks(stripped)
        }
        return blocks
    }

    private fun addHtmlTextBlock(tagName: String, innerHtml: String, out: MutableList<WordBlock>) {
        val plain = decodeHtmlEntities(
            innerHtml
                .replace(Regex("""(?i)<br\s*/?>"""), "\n")
                .replace(Regex("""(?is)<[^>]+>"""), " ")
        ).replace(Regex("""[ \t]+"""), " ").trim()
        if (plain.isEmpty()) return
        val lowerTag = tagName.lowercase()
        val headingLvl = if (lowerTag.startsWith("h")) lowerTag.drop(1).toIntOrNull() ?: 2 else 0
        out.add(
            WordBlock(
                text = plain,
                isHeading = headingLvl > 0,
                headingLevel = headingLvl,
                isBold = headingLvl > 0,
                isBullet = lowerTag == "li",
                spaceAfterPt = 6f
            )
        )
    }

    private fun parseSingleHtmlTable(tableInnerHtml: String): List<WordTableRow>? {
        val rowRegex = Regex("""(?is)<tr\b[^>]*>(.*?)</tr>""")
        val cellRegex = Regex("""(?is)<(t[hd])\b[^>]*>(.*?)</\1>""")
        val rows = mutableListOf<WordTableRow>()
        for (rowMatch in rowRegex.findAll(tableInnerHtml)) {
            val rowCells = mutableListOf<WordTableCell>()
            var hasTh = false
            for (cellMatch in cellRegex.findAll(rowMatch.groupValues[1])) {
                val isTh = cellMatch.groupValues[1].equals("th", ignoreCase = true)
                if (isTh) hasTh = true
                val cellText = decodeHtmlEntities(
                    cellMatch.groupValues[2]
                        .replace(Regex("""(?i)<br\s*/?>"""), "\n")
                        .replace(Regex("""(?is)<[^>]+>"""), " ")
                ).replace(Regex("""\s+"""), " ").trim()
                rowCells.add(
                    WordTableCell(
                        backgroundRgb = if (isTh || rows.isEmpty()) 0xEFF6FF else null,
                        paragraphs = listOf(WordBlock(text = cellText, isBold = isTh || rows.isEmpty()))
                    )
                )
            }
            if (rowCells.isNotEmpty()) {
                rows.add(WordTableRow(cells = rowCells, isHeader = hasTh || rows.isEmpty()))
            }
        }
        return rows.ifEmpty { null }
    }

    private fun parseHtmlTablesToExcel(html: String): List<ExcelSheet> {
        val cleaned = html.replace(Regex("""(?is)<(script|style|head)[^>]*>.*?</\1>"""), "")
        val tableRegex = Regex("""(?is)<table\b[^>]*>(.*?)</table>""")
        val sheets = mutableListOf<ExcelSheet>()
        for ((idx, tableMatch) in tableRegex.findAll(cleaned).withIndex()) {
            val tableRows = parseSingleHtmlTable(tableMatch.groupValues[1]) ?: continue
            val excelRows = tableRows.take(1500).mapIndexed { rIdx, tr ->
                ExcelRow(
                    rowNumber = rIdx + 1,
                    cells = tr.cells.take(42).mapIndexed { cIdx, tc ->
                        ExcelCell(
                            colIndex = cIdx,
                            text = tc.paragraphs.joinToString(" ") { it.text }.trim(),
                            isBold = tr.isHeader
                        )
                    },
                    isHeaderLikely = tr.isHeader
                )
            }
            val maxCols = excelRows.maxOfOrNull { it.cells.size } ?: 1
            sheets.add(
                ExcelSheet(
                    name = "Sheet ${idx + 1}",
                    maxColumns = maxCols,
                    rows = excelRows
                )
            )
        }
        return sheets
    }

    private fun decodeHtmlEntities(text: String): String {
        return text
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
    }

    private fun decodeHeaderSample(bytes: ByteArray): String {
        val sliceLen = minOf(bytes.size, 4096)
        return when {
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                String(bytes, 2, (sliceLen - 2).coerceAtLeast(0), Charsets.UTF_16LE)
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                String(bytes, 2, (sliceLen - 2).coerceAtLeast(0), Charsets.UTF_16BE)
            else -> String(bytes, 0, sliceLen, Charsets.UTF_8)
        }
    }

    private fun decodeBestText(bytes: ByteArray): String {
        return when {
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() ->
                String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
            else -> String(bytes, Charsets.UTF_8)
        }
    }

    private fun isMostlyPrintableText(bytes: ByteArray): Boolean {
        val sampleLen = minOf(bytes.size, 512)
        if (sampleLen == 0) return false
        var printable = 0
        for (i in 0 until sampleLen) {
            val c = bytes[i].toInt() and 0xFF
            if (c in 32..126 || c == 9 || c == 10 || c == 13 || c >= 0x80) {
                printable++
            }
        }
        return printable >= sampleLen * 0.92
    }

    fun extractReadableRuns(bytes: ByteArray): String {
        val sb = StringBuilder()
        var i = 0
        val current = StringBuilder()
        while (i + 1 < bytes.size) {
            val lo = bytes[i].toInt() and 0xFF
            val hi = bytes[i + 1].toInt() and 0xFF
            val ch = ((hi shl 8) or lo).toChar()
            if (hi == 0 && (lo in 32..126 || lo == 10 || lo == 13 || lo == 9)) {
                current.append(if (lo == 13) '\n' else ch)
                i += 2
            } else {
                if (current.length >= 6) {
                    sb.append(current.toString().trim()).append('\n')
                }
                current.clear()
                i += 2
            }
        }
        if (current.length >= 6) sb.append(current.toString().trim()).append('\n')

        if (sb.length < 32) {
            val ascii = StringBuilder()
            for (b in bytes) {
                val c = b.toInt() and 0xFF
                if (c in 32..126 || c == 10 || c == 9) {
                    ascii.append(c.toChar())
                } else {
                    if (ascii.length >= 8) {
                        sb.append(ascii.toString().trim()).append('\n')
                    }
                    ascii.clear()
                }
            }
            if (ascii.length >= 8) sb.append(ascii.toString().trim()).append('\n')
        }
        return sb.toString()
    }
}
