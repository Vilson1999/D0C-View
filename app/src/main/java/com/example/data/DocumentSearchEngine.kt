package com.example.data

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Represents a single matching location inside an open document.
 *
 * - For PDF / Word / Slides / PlainText: [pageIndex] is 0-based page/slide index.
 * - For Excel: [sheetIndex] is 0-based sheet index and [rowIndex] is 0-based row inside that sheet.
 */
data class DocumentSearchMatch(
    val pageIndex: Int = 0,
    val sheetIndex: Int = 0,
    val rowIndex: Int = -1,
    val snippet: String = "",
    val unitLabel: String = "Page"
)

data class DocumentSearchSnapshot(
    val matches: List<DocumentSearchMatch> = emptyList(),
    val isScanning: Boolean = false,
    val scannedPages: Int = 0,
    val totalPages: Int = 0
)

/**
 * Pure-Kotlin offline search engine shared across PDF, Word, Slides, Excel, and PlainText readers.
 * Handles fast vector-first PDF searching with cancellable progressive OCR fallback for scanned PDFs.
 */
object DocumentSearchEngine {

    const val MAX_MATCHES = 500
    private const val SNIPPET_RADIUS = 32

    fun countOccurrences(text: String, query: String): Int {
        val needle = query.trim()
        if (needle.isEmpty() || text.isEmpty()) return 0
        var count = 0
        var startIndex = 0
        while (startIndex < text.length) {
            val found = text.indexOf(needle, startIndex = startIndex, ignoreCase = true)
            if (found < 0) break
            count++
            startIndex = found + needle.length.coerceAtLeast(1)
        }
        return count
    }

    fun findMatchIndices(text: String, query: String): List<Int> {
        val needle = query.trim()
        if (needle.isEmpty() || text.isEmpty()) return emptyList()
        val indices = mutableListOf<Int>()
        var startIndex = 0
        while (startIndex < text.length && indices.size < MAX_MATCHES) {
            val found = text.indexOf(needle, startIndex = startIndex, ignoreCase = true)
            if (found < 0) break
            indices.add(found)
            startIndex = found + needle.length.coerceAtLeast(1)
        }
        return indices
    }

    fun buildSnippet(text: String, matchStart: Int, matchLength: Int): String {
        if (text.isEmpty()) return ""
        val safeStart = matchStart.coerceIn(0, text.lastIndex)
        val safeEnd = (safeStart + matchLength.coerceAtLeast(1)).coerceIn(safeStart, text.length)
        val windowStart = (safeStart - SNIPPET_RADIUS).coerceAtLeast(0)
        val windowEnd = (safeEnd + SNIPPET_RADIUS).coerceAtMost(text.length)
        val raw = text.substring(windowStart, windowEnd)
            .replace('\n', ' ')
            .replace('\r', ' ')
            .replace('\t', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
        val prefix = if (windowStart > 0) "…" else ""
        val suffix = if (windowEnd < text.length) "…" else ""
        return "$prefix$raw$suffix"
    }

    fun highlightText(
        text: String,
        query: String,
        highlightBg: Color = Color(0xFFFDE047),
        highlightFg: Color = Color(0xFF0F172A)
    ): AnnotatedString {
        val needle = query.trim()
        if (needle.isEmpty() || text.isEmpty()) return AnnotatedString(text)
        val hits = findMatchIndices(text, needle)
        if (hits.isEmpty()) return AnnotatedString(text)
        return buildAnnotatedString {
            append(text)
            for (pos in hits) {
                val end = (pos + needle.length).coerceAtMost(text.length)
                addStyle(
                    style = SpanStyle(
                        background = highlightBg,
                        color = highlightFg,
                        fontWeight = FontWeight.SemiBold
                    ),
                    start = pos,
                    end = end
                )
            }
        }
    }

    fun findMatchesInWord(pages: List<WordPage>, query: String): List<DocumentSearchMatch> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        val results = mutableListOf<DocumentSearchMatch>()
        for (idx in pages.indices) {
            val text = DocumentTextExtractor.extractWordPageText(pages[idx])
            for (pos in findMatchIndices(text, needle)) {
                results.add(
                    DocumentSearchMatch(
                        pageIndex = idx,
                        snippet = buildSnippet(text, pos, needle.length),
                        unitLabel = "Page"
                    )
                )
                if (results.size >= MAX_MATCHES) return results
            }
        }
        return results
    }

    fun findMatchesInSlides(
        slides: List<SlidePage>,
        query: String,
        includeNotes: Boolean
    ): List<DocumentSearchMatch> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        val results = mutableListOf<DocumentSearchMatch>()
        for (idx in slides.indices) {
            val text = DocumentTextExtractor.extractSlideText(slides[idx], includeNotes = includeNotes)
            for (pos in findMatchIndices(text, needle)) {
                results.add(
                    DocumentSearchMatch(
                        pageIndex = idx,
                        snippet = buildSnippet(text, pos, needle.length),
                        unitLabel = "Slide"
                    )
                )
                if (results.size >= MAX_MATCHES) return results
            }
        }
        return results
    }

    fun findMatchesInWorkbook(workbook: ExcelWorkbook, query: String): List<DocumentSearchMatch> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        val results = mutableListOf<DocumentSearchMatch>()
        for (sIdx in workbook.sheets.indices) {
            val sheet = workbook.sheets[sIdx]
            for (rIdx in sheet.rows.indices) {
                val rowText = sheet.rows[rIdx].cells
                    .sortedBy { it.colIndex }
                    .mapNotNull { it.text.trim().takeIf { t -> t.isNotEmpty() } }
                    .joinToString("  •  ")
                if (rowText.isEmpty()) continue
                for (pos in findMatchIndices(rowText, needle)) {
                    results.add(
                        DocumentSearchMatch(
                            pageIndex = sIdx,
                            sheetIndex = sIdx,
                            rowIndex = rIdx,
                            snippet = buildSnippet(rowText, pos, needle.length),
                            unitLabel = sheet.name.ifBlank { "Sheet ${sIdx + 1}" }
                        )
                    )
                    if (results.size >= MAX_MATCHES) return results
                }
            }
        }
        return results
    }

    fun findMatchesInPlainText(
        pages: List<List<String>>,
        query: String
    ): List<DocumentSearchMatch> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        val results = mutableListOf<DocumentSearchMatch>()
        for (pIdx in pages.indices) {
            val pageLines = pages[pIdx]
            for (lIdx in pageLines.indices) {
                val line = pageLines[lIdx]
                if (line.isEmpty()) continue
                for (pos in findMatchIndices(line, needle)) {
                    results.add(
                        DocumentSearchMatch(
                            pageIndex = pIdx,
                            rowIndex = lIdx,
                            snippet = buildSnippet(line, pos, needle.length),
                            unitLabel = "Page"
                        )
                    )
                    if (results.size >= MAX_MATCHES) return results
                }
            }
        }
        return results
    }

    fun findMatchesInParsedDoc(
        doc: ParsedDocument,
        query: String,
        includeSpeakerNotes: Boolean
    ): List<DocumentSearchMatch> = when (doc) {
        is ParsedDocument.Word -> findMatchesInWord(doc.pages, query)
        is ParsedDocument.Slides -> findMatchesInSlides(doc.slides, query, includeSpeakerNotes)
        is ParsedDocument.Spreadsheet -> findMatchesInWorkbook(doc.workbook, query)
        is ParsedDocument.PlainText -> findMatchesInPlainText(doc.pages, query)
        else -> emptyList()
    }

    /**
     * Searches a PDF session progressively:
     * 1. Reads cached OCR/vector text or fast native PDF stream text first.
     * 2. Falls back to on-device ML Kit OCR only for pages that have no extractable vector text.
     */
    suspend fun searchPdfSessionProgressive(
        session: PdfDocumentSession,
        query: String,
        onProgress: (DocumentSearchSnapshot) -> Unit
    ) {
        val needle = query.trim()
        val total = session.pageCount
        if (needle.isEmpty() || total <= 0) {
            onProgress(DocumentSearchSnapshot(emptyList(), isScanning = false, scannedPages = 0, totalPages = total))
            return
        }

        val results = mutableListOf<DocumentSearchMatch>()
        for (pageIdx in 0 until total) {
            currentCoroutineContext().ensureActive()
            val cached = session.peekCachedPageText(pageIdx)
            val pageText = if (cached != null) {
                cached.fullText
            } else {
                val fastVector = try {
                    val native = session.extractNativeVectorTextEntries(pageIdx)
                    if (native.isNotEmpty()) {
                        native.joinToString("\n") { it.first.trim() }
                    } else {
                        session.extractVectorStreamPageText(pageIdx)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ""
                }

                if (fastVector.isNotBlank()) {
                    fastVector
                } else {
                    // Photo/scanned PDF page: run on-device OCR at a lighter width for snappy search
                    try {
                        PdfPageTextReader.readPageText(
                            session = session,
                            pageIndex = pageIdx,
                            minOcrBitmapWidthPx = 1080
                        ).fullText
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        ""
                    }
                }
            }

            if (pageText.isNotBlank()) {
                for (pos in findMatchIndices(pageText, needle)) {
                    results.add(
                        DocumentSearchMatch(
                            pageIndex = pageIdx,
                            snippet = buildSnippet(pageText, pos, needle.length),
                            unitLabel = "Page"
                        )
                    )
                    if (results.size >= MAX_MATCHES) break
                }
            }

            onProgress(
                DocumentSearchSnapshot(
                    matches = results.toList(),
                    isScanning = pageIdx < total - 1 && results.size < MAX_MATCHES,
                    scannedPages = pageIdx + 1,
                    totalPages = total
                )
            )
            if (results.size >= MAX_MATCHES) break
        }
    }
}
