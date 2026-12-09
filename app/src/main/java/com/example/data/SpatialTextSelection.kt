package com.example.data

import com.example.model.DocType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f

    fun clamped(): NormalizedRect {
        val l = left.coerceIn(0f, 1f)
        val t = top.coerceIn(0f, 1f)
        val r = right.coerceIn(l, 1f)
        val b = bottom.coerceIn(t, 1f)
        return NormalizedRect(l, t, r, b)
    }

    fun rotateClockwise90(): NormalizedRect {
        return NormalizedRect(
            left = 1f - bottom,
            top = left,
            right = 1f - top,
            bottom = right
        ).clamped()
    }

    fun contains(nx: Float, ny: Float, tolerance: Float = 0.008f): Boolean {
        return nx in (left - tolerance)..(right + tolerance) &&
            ny in (top - tolerance)..(bottom + tolerance)
    }
}

enum class PageTextSource {
    NATIVE_VECTOR_PDF,
    OCR_IMAGE_PDF,
    HYBRID_VECTOR_AND_OCR,
    OFFICE_STRUCTURED
}

data class SelectableTextToken(
    val index: Int,
    val lineIndex: Int,
    val text: String,
    val bounds: NormalizedRect
)

data class PageTextResult(
    val pageIndex: Int,
    val tokens: List<SelectableTextToken>,
    val fullText: String,
    val source: PageTextSource
) {
    val isEmpty: Boolean get() = tokens.isEmpty() && fullText.isBlank()
}

object ReaderSelectionPolicy {
    fun isTextSelectionEnabled(docType: DocType): Boolean = docType == DocType.PDF
}

object SpatialTextSelectionMath {

    /**
     * Normalizes raw word/phrase boxes into reading-order [SelectableTextToken]s grouped into lines.
     * Any multi-word entry is split proportionally across its horizontal width so handle dragging
     * always snaps cleanly word-by-word.
     */
    fun normalizeAndSortTokens(rawEntries: List<Pair<String, NormalizedRect>>): List<SelectableTextToken> {
        val wordBoxes = mutableListOf<Pair<String, NormalizedRect>>()
        for ((rawText, rawRect) in rawEntries) {
            val cleaned = rawText.trim()
            if (cleaned.isEmpty()) continue
            val clamped = rawRect.clamped()
            if (clamped.width <= 0.0005f && clamped.height <= 0.0005f) continue

            val parts = cleaned.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (parts.size <= 1) {
                wordBoxes.add(cleaned to clamped)
            } else {
                val totalChars = parts.sumOf { it.length }.coerceAtLeast(1) + (parts.size - 1)
                var charCursor = 0
                for (part in parts) {
                    val startFrac = charCursor.toFloat() / totalChars.toFloat()
                    charCursor += part.length
                    val endFrac = charCursor.toFloat() / totalChars.toFloat()
                    charCursor += 1 // space gap
                    val partLeft = clamped.left + clamped.width * startFrac
                    val partRight = clamped.left + clamped.width * endFrac
                    wordBoxes.add(
                        part to NormalizedRect(partLeft, clamped.top, partRight, clamped.bottom).clamped()
                    )
                }
            }
        }

        if (wordBoxes.isEmpty()) return emptyList()

        // Sort initially by vertical center, then left edge
        val sortedByY = wordBoxes.sortedWith(
            compareBy<Pair<String, NormalizedRect>> { it.second.centerY }
                .thenBy { it.second.left }
        )

        val avgHeight = sortedByY.map { it.second.height }.average().toFloat().coerceIn(0.008f, 0.06f)
        val lineClusterThreshold = (avgHeight * 0.58f).coerceIn(0.007f, 0.032f)

        val lines = mutableListOf<MutableList<Pair<String, NormalizedRect>>>()
        val lineCenters = mutableListOf<Float>()

        for (entry in sortedByY) {
            val cy = entry.second.centerY
            var matchedLine = -1
            var bestDy = Float.MAX_VALUE
            for (i in lineCenters.indices) {
                val dy = abs(cy - lineCenters[i])
                val sampleRect = lines[i].first().second
                val verticalOverlap = min(entry.second.bottom, sampleRect.bottom) - max(entry.second.top, sampleRect.top)
                val sharesBand = dy <= lineClusterThreshold ||
                    verticalOverlap >= min(entry.second.height, sampleRect.height) * 0.45f
                if (sharesBand && dy < bestDy) {
                    bestDy = dy
                    matchedLine = i
                }
            }
            if (matchedLine >= 0) {
                val list = lines[matchedLine]
                list.add(entry)
                lineCenters[matchedLine] = list.map { it.second.centerY }.average().toFloat()
            } else {
                lines.add(mutableListOf(entry))
                lineCenters.add(cy)
            }
        }

        // Sort lines top-to-bottom and tokens within each line left-to-right
        val orderedLinePairs = lines.zip(lineCenters)
            .sortedBy { it.second }
            .map { (lineTokens, _) ->
                lineTokens.sortedBy { it.second.left }
            }

        val result = mutableListOf<SelectableTextToken>()
        var idx = 0
        orderedLinePairs.forEachIndexed { lineIdx, lineTokens ->
            for ((word, rect) in lineTokens) {
                result.add(
                    SelectableTextToken(
                        index = idx++,
                        lineIndex = lineIdx,
                        text = word,
                        bounds = rect
                    )
                )
            }
        }
        return result
    }

    /**
     * Synthesizes evenly spaced selectable line/word tokens from plain vector text when exact
     * glyph bounding boxes are unavailable (e.g., API 28-34 fallback when OCR finds nothing).
     */
    fun synthesizeTokensFromPlainText(text: String): List<SelectableTextToken> {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return emptyList()

        val raw = mutableListOf<Pair<String, NormalizedRect>>()
        val topMargin = 0.06f
        val bottomMargin = 0.94f
        val leftMargin = 0.06f
        val rightMargin = 0.94f
        val lineHeight = ((bottomMargin - topMargin) / lines.size.coerceAtLeast(12)).coerceIn(0.018f, 0.045f)

        lines.take(55).forEachIndexed { lineIdx, line ->
            val top = (topMargin + lineIdx * lineHeight).coerceAtMost(0.92f)
            val bottom = (top + lineHeight * 0.78f).coerceAtMost(0.96f)
            val rect = NormalizedRect(leftMargin, top, rightMargin, bottom)
            raw.add(line to rect)
        }
        return normalizeAndSortTokens(raw)
    }

    fun findNearestTokenIndex(tokens: List<SelectableTextToken>, nx: Float, ny: Float): Int {
        if (tokens.isEmpty()) return -1
        val clampedX = nx.coerceIn(0f, 1f)
        val clampedY = ny.coerceIn(0f, 1f)

        // 1. Direct hit check
        for (token in tokens) {
            if (token.bounds.contains(clampedX, clampedY, tolerance = 0.008f)) {
                return token.index
            }
        }

        // 2. Same horizontal line band check: if cursor Y is vertically aligned with one or more
        // tokens on a line, snap horizontally to the nearest token on that line instead of jumping lines.
        var bestSameBandIndex = -1
        var bestSameBandDx = Float.MAX_VALUE
        for (token in tokens) {
            val rect = token.bounds
            val bandTol = (rect.height * 0.25f).coerceIn(0.004f, 0.012f)
            if (clampedY in (rect.top - bandTol)..(rect.bottom + bandTol)) {
                val dx = when {
                    clampedX < rect.left -> rect.left - clampedX
                    clampedX > rect.right -> clampedX - rect.right
                    else -> 0f
                }
                if (dx < bestSameBandDx) {
                    bestSameBandDx = dx
                    bestSameBandIndex = token.index
                }
            }
        }
        if (bestSameBandIndex >= 0) return bestSameBandIndex

        // 3. Fallback when cursor Y is in whitespace between lines: prioritize closest line (4x Y weight)
        var bestIndex = 0
        var bestScore = Float.MAX_VALUE
        for (token in tokens) {
            val rect = token.bounds
            val dx = when {
                clampedX < rect.left -> rect.left - clampedX
                clampedX > rect.right -> clampedX - rect.right
                else -> 0f
            }
            val dy = when {
                clampedY < rect.top -> rect.top - clampedY
                clampedY > rect.bottom -> clampedY - rect.bottom
                else -> 0f
            }
            val score = (dx * dx) + (dy * 4.0f) * (dy * 4.0f)
            if (score < bestScore) {
                bestScore = score
                bestIndex = token.index
            }
        }
        return bestIndex
    }

    fun extractSelectedText(
        tokens: List<SelectableTextToken>,
        startIndex: Int,
        endIndex: Int
    ): String {
        if (tokens.isEmpty()) return ""
        val lo = minOf(startIndex, endIndex).coerceIn(0, tokens.lastIndex)
        val hi = maxOf(startIndex, endIndex).coerceIn(0, tokens.lastIndex)
        val sb = StringBuilder()
        var prevLine = -1
        for (i in lo..hi) {
            val token = tokens[i]
            if (prevLine != -1) {
                if (token.lineIndex != prevLine) {
                    sb.append('\n')
                } else {
                    sb.append(' ')
                }
            }
            sb.append(token.text)
            prevLine = token.lineIndex
        }
        return sb.toString()
    }

    fun computeSelectionHighlightRects(
        tokens: List<SelectableTextToken>,
        startIndex: Int,
        endIndex: Int
    ): List<NormalizedRect> {
        if (tokens.isEmpty()) return emptyList()
        val lo = minOf(startIndex, endIndex).coerceIn(0, tokens.lastIndex)
        val hi = maxOf(startIndex, endIndex).coerceIn(0, tokens.lastIndex)

        val merged = mutableListOf<NormalizedRect>()
        var currentLine = -1
        var currentRect: NormalizedRect? = null

        for (i in lo..hi) {
            val token = tokens[i]
            val r = token.bounds
            val prev = currentRect
            if (prev != null && token.lineIndex == currentLine && (r.left - prev.right) <= 0.055f) {
                currentRect = NormalizedRect(
                    left = min(prev.left, r.left),
                    top = min(prev.top, r.top),
                    right = max(prev.right, r.right),
                    bottom = max(prev.bottom, r.bottom)
                )
            } else {
                if (prev != null) merged.add(prev)
                currentLine = token.lineIndex
                currentRect = r
            }
        }
        if (currentRect != null) merged.add(currentRect)
        return merged
    }

    fun selectionBoundingBox(
        tokens: List<SelectableTextToken>,
        startIndex: Int,
        endIndex: Int
    ): NormalizedRect? {
        if (tokens.isEmpty()) return null
        val lo = minOf(startIndex, endIndex).coerceIn(0, tokens.lastIndex)
        val hi = maxOf(startIndex, endIndex).coerceIn(0, tokens.lastIndex)
        var minL = 1f
        var minT = 1f
        var maxR = 0f
        var maxB = 0f
        for (i in lo..hi) {
            val b = tokens[i].bounds
            if (b.left < minL) minL = b.left
            if (b.top < minT) minT = b.top
            if (b.right > maxR) maxR = b.right
            if (b.bottom > maxB) maxB = b.bottom
        }
        return NormalizedRect(minL, minT, maxR, maxB).clamped()
    }
}

object DocumentTextExtractor {

    fun extractWordPageText(page: WordPage): String {
        val parts = mutableListOf<String>()
        for (block in page.blocks) {
            appendWordBlockText(block, parts)
        }
        return parts.joinToString("\n").trim()
    }

    fun extractWordAllText(pages: List<WordPage>): String {
        return pages.map { extractWordPageText(it) }
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
    }

    private fun appendWordBlockText(block: WordBlock, out: MutableList<String>) {
        if (block.tableRows.isNotEmpty()) {
            for (row in block.tableRows) {
                val rowText = row.cells.joinToString("\t") { cell ->
                    cell.paragraphs.joinToString(" ") { p -> resolveBlockString(p) }.trim()
                }.trim()
                if (rowText.isNotEmpty()) out.add(rowText)
            }
            return
        }
        val text = resolveBlockString(block)
        if (text.isNotEmpty()) {
            val prefix = if (block.isBullet) block.bulletPrefix else ""
            out.add("$prefix$text".trim())
        }
    }

    private fun resolveBlockString(block: WordBlock): String {
        return if (block.runs.isNotEmpty()) {
            block.runs.joinToString("") { it.text }.trim()
        } else {
            block.text.trim()
        }
    }

    fun extractSlideText(slide: SlidePage, includeNotes: Boolean = true): String {
        val parts = mutableListOf<String>()
        if (slide.blocks.isNotEmpty()) {
            slide.blocks.forEach { appendWordBlockText(it, parts) }
        } else {
            if (slide.title.isNotBlank()) parts.add(slide.title.trim())
            slide.bodyLines.forEach { line ->
                if (line.isNotBlank()) parts.add(line.trim())
            }
        }
        if (includeNotes && slide.notes.isNotBlank()) {
            parts.add("Speaker Notes: ${slide.notes.trim()}")
        }
        return parts.joinToString("\n").trim()
    }

    fun extractSlidesAllText(slides: List<SlidePage>, includeNotes: Boolean = true): String {
        return slides.map { extractSlideText(it, includeNotes) }
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
    }

    fun extractExcelSheetText(sheet: ExcelSheet): String {
        val lines = mutableListOf<String>()
        for (row in sheet.rows) {
            val cellsText = row.cells
                .sortedBy { it.colIndex }
                .mapNotNull { c -> c.text.trim().takeIf { it.isNotEmpty() } }
            if (cellsText.isNotEmpty()) {
                lines.add(cellsText.joinToString("\t"))
            }
        }
        return lines.joinToString("\n").trim()
    }

    fun extractPlainTextPage(lines: List<String>): String =
        lines.joinToString("\n").trimEnd()
}
