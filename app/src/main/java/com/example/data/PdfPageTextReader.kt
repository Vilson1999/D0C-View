package com.example.data

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Offline multi-engine PDF & document page text reader.
 * Combines:
 * 1. Native vector PDF text + bounds (API 35+ PdfPageTextContent)
 * 2. Pure-Kotlin PDF stream + ToUnicode CMap text extraction (API 28-36)
 * 3. Bundled on-device ML Kit Text Recognition (photo PDFs, image PDFs, scanned PDFs, & crisp word boxes)
 */
object PdfPageTextReader {

    private val recognizerMutex = Mutex()
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun readPageText(
        session: PdfDocumentSession,
        pageIndex: Int,
        minOcrBitmapWidthPx: Int = 1440
    ): PageTextResult = withContext(Dispatchers.Default) {
        session.peekCachedPageText(pageIndex)?.let { return@withContext it }

        val vectorEntries = session.extractNativeVectorTextEntries(pageIndex)
        val vectorStreamText = if (vectorEntries.isEmpty()) {
            session.extractVectorStreamPageText(pageIndex)
        } else {
            ""
        }

        val bitmapPair = withContext(Dispatchers.IO) {
            session.renderBitmapForTextRecognition(pageIndex, minWidthPx = minOcrBitmapWidthPx)
        }

        val ocrRawBoxes = if (bitmapPair != null) {
            val (bmp, shouldRecycle) = bitmapPair
            try {
                recognizeBitmapWordBoxes(bmp)
            } finally {
                if (shouldRecycle && !bmp.isRecycled) {
                    bmp.recycle()
                }
            }
        } else {
            emptyList()
        }

        val resolved = resolvePageTextResult(
            pageIndex = pageIndex,
            ocrBoxes = ocrRawBoxes,
            vectorEntries = vectorEntries,
            vectorStreamText = vectorStreamText
        )
        session.putCachedPageText(pageIndex, resolved)
        resolved
    }

    /**
     * Pure selection resolution logic shared across runtime OCR and unit tests.
     */
    internal fun resolvePageTextResult(
        pageIndex: Int,
        ocrBoxes: List<Pair<String, NormalizedRect>>,
        vectorEntries: List<Pair<String, NormalizedRect>>,
        vectorStreamText: String
    ): PageTextResult {
        val vectorText = when {
            vectorEntries.isNotEmpty() -> vectorEntries.joinToString("\n") { it.first.trim() }.trim()
            vectorStreamText.isNotBlank() -> vectorStreamText.trim()
            else -> ""
        }

        return when {
            ocrBoxes.isNotEmpty() -> {
                val tokens = SpatialTextSelectionMath.normalizeAndSortTokens(ocrBoxes)
                val ocrText = SpatialTextSelectionMath.extractSelectedText(tokens, 0, tokens.lastIndex)
                val source = if (vectorText.isNotBlank()) {
                    PageTextSource.HYBRID_VECTOR_AND_OCR
                } else {
                    PageTextSource.OCR_IMAGE_PDF
                }
                PageTextResult(
                    pageIndex = pageIndex,
                    tokens = tokens,
                    fullText = ocrText,
                    source = source
                )
            }
            vectorEntries.isNotEmpty() -> {
                val tokens = SpatialTextSelectionMath.normalizeAndSortTokens(vectorEntries)
                val joined = vectorText.ifBlank {
                    SpatialTextSelectionMath.extractSelectedText(tokens, 0, tokens.lastIndex)
                }
                PageTextResult(
                    pageIndex = pageIndex,
                    tokens = tokens,
                    fullText = joined,
                    source = PageTextSource.NATIVE_VECTOR_PDF
                )
            }
            vectorText.isNotBlank() -> {
                val tokens = SpatialTextSelectionMath.synthesizeTokensFromPlainText(vectorText)
                PageTextResult(
                    pageIndex = pageIndex,
                    tokens = tokens,
                    fullText = vectorText,
                    source = PageTextSource.NATIVE_VECTOR_PDF
                )
            }
            else -> {
                PageTextResult(
                    pageIndex = pageIndex,
                    tokens = emptyList(),
                    fullText = "",
                    source = PageTextSource.OCR_IMAGE_PDF
                )
            }
        }
    }

    private suspend fun recognizeBitmapWordBoxes(bitmap: Bitmap): List<Pair<String, NormalizedRect>> {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return emptyList()
        val width = bitmap.width.toFloat()
        val height = bitmap.height.toFloat()
        val visionText = recognizerMutex.withLock {
            runTextRecognitionTask(InputImage.fromBitmap(bitmap, 0))
        } ?: return emptyList()

        val boxes = mutableListOf<Pair<String, NormalizedRect>>()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val elements = line.elements
                if (elements.isNotEmpty()) {
                    for (element in elements) {
                        val rect = element.boundingBox ?: continue
                        val word = element.text.trim()
                        if (word.isEmpty()) continue
                        boxes.add(
                            word to NormalizedRect(
                                left = rect.left / width,
                                top = rect.top / height,
                                right = rect.right / width,
                                bottom = rect.bottom / height
                            ).clamped()
                        )
                    }
                } else {
                    val rect = line.boundingBox ?: continue
                    val lineText = line.text.trim()
                    if (lineText.isEmpty()) continue
                    boxes.add(
                        lineText to NormalizedRect(
                            left = rect.left / width,
                            top = rect.top / height,
                            right = rect.right / width,
                            bottom = rect.bottom / height
                        ).clamped()
                    )
                }
            }
        }
        return boxes
    }

    private suspend fun runTextRecognitionTask(inputImage: InputImage): Text? =
        suspendCancellableCoroutine { cont ->
            recognizer.process(inputImage)
                .addOnSuccessListener { result ->
                    if (cont.isActive) cont.resume(result)
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(null)
                }
                .addOnCanceledListener {
                    if (cont.isActive) cont.resume(null)
                }
        }
}
