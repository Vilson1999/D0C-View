package com.example

import com.example.data.ChartSeries
import com.example.data.DocAlignment
import com.example.data.DocumentCacheManager
import com.example.data.DocumentScanner
import com.example.data.DocumentSearchEngine
import com.example.data.DocumentTextExtractor
import com.example.data.ExcelCell
import com.example.data.ExcelRow
import com.example.data.ExcelSheet
import com.example.data.ExcelWorkbook
import com.example.data.LegacyOfficeBinaryParser
import com.example.data.LosslessBitmapFormat
import com.example.data.NormalizedRect
import com.example.data.OfficeChart
import com.example.data.OfficeChartType
import com.example.data.OfficeContentSummary
import com.example.data.OfficeDecryptResult
import com.example.data.OfficeDecryptor
import com.example.data.OfficeLayoutResolver
import com.example.data.OfficeXmlFormatParser
import com.example.data.OoxmlDocumentParser
import com.example.data.OoxmlPresentationParser
import com.example.data.OoxmlWorkbookParser
import com.example.data.PageTextSource
import com.example.data.ParsedDocument
import com.example.data.PdfBitmapCachePolicy
import com.example.data.PdfDecryptResult
import com.example.data.PdfDecryptor
import com.example.data.PdfPageTextReader
import com.example.data.PdfRenderQualityPolicy
import com.example.data.PdfTextStreamExtractor
import com.example.data.ReaderSelectionPolicy
import com.example.data.SlidePage
import com.example.data.SpatialTextSelectionMath
import com.example.data.WordBlock
import com.example.data.WordImage
import com.example.data.WordPage
import com.example.data.WordRun
import com.example.data.WordTableCell
import com.example.data.WordTableRow
import com.example.model.AppSettings
import com.example.model.DocType
import com.example.model.DocumentItem
import com.example.model.DocumentViewOrientation
import com.example.model.OfficeRenderFormat
import com.example.model.PageViewMode
import com.example.model.PdfRenderQuality
import com.example.model.ScreenOrientationPolicy
import com.example.model.SortOption
import com.example.service.BackgroundLifecyclePolicy
import com.example.ui.theme.AppMotionPolicy
import com.example.ui.theme.SystemBarContrastPolicy
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.ui.graphics.luminance
import com.example.viewmodel.DocumentQueryProcessor
import com.example.viewmodel.HomeUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class ExampleUnitTest {

    private fun fakeDoc(
        name: String,
        type: DocType,
        size: Long,
        modified: Long,
        folder: String = "Documents",
        dotFolder: Boolean = false
    ) = DocumentItem(
        id = "/storage/$folder/$name",
        name = name,
        path = "/storage/$folder/$name",
        uriString = "file:///storage/$folder/$name",
        type = type,
        extension = name.substringAfterLast('.', ""),
        sizeBytes = size,
        lastModified = modified,
        parentFolderName = folder,
        isFromDotFolder = dotFolder,
        isFilePath = true
    )

    @Test
    fun docType_mapsAllSupportedExtensions() {
        assertEquals(DocType.PDF, DocType.fromFileName("report.pdf"))
        assertEquals(DocType.DOC, DocType.fromFileName("letter.doc"))
        assertEquals(DocType.DOC, DocType.fromFileName("letter.docx"))
        assertEquals(DocType.EXCEL, DocType.fromFileName("budget.xlsx"))
        assertEquals(DocType.EXCEL, DocType.fromFileName("macro.xlsm"))
        assertEquals(DocType.EXCEL, DocType.fromFileName("legacy.xls"))
        assertNull(DocType.fromFileName("config.xml"))
        assertEquals(DocType.PPT, DocType.fromFileName("deck.ppt"))
        assertEquals(DocType.PPT, DocType.fromFileName("deck.pptx"))
        assertEquals(DocType.TEXT, DocType.fromFileName("notes.txt"))
        assertEquals(DocType.TEXT, DocType.fromFileName(".hidden_readme.md"))
        assertNull(DocType.fromFileName("photo.png"))
    }

    @Test
    fun appSettings_defaultsToSinglePageViewMode() {
        val defaults = AppSettings()
        assertEquals(PageViewMode.SINGLE_PAGE, defaults.defaultPageViewMode)
        assertEquals(PageViewMode.SINGLE_PAGE, defaults.pdfPageViewMode)
        assertEquals(PageViewMode.SINGLE_PAGE, defaults.textPageViewMode)
        assertEquals(OfficeRenderFormat.PDF, defaults.docxRenderFormat)
        assertEquals(OfficeRenderFormat.PDF, defaults.xlsxRenderFormat)
        assertEquals(OfficeRenderFormat.PDF, defaults.pptRenderFormat)
        assertEquals(OfficeRenderFormat.PDF, defaults.textRenderFormat)
        assertTrue(defaults.useMaterialUi)
        assertTrue(defaults.useMaterialIcons)
        assertTrue(defaults.usePillTopBar)
        assertTrue(defaults.useColorfulTopBar)
        assertTrue(defaults.animationsEnabled)
        assertFalse(defaults.scanDotFolders)
        assertTrue(defaults.showPptSpeakerNotes)
        assertTrue(defaults.textWordWrap)
        assertTrue(defaults.textMonospace)
        assertTrue(defaults.autoHideReaderUi)

        // Format-specific settings defaults
        assertEquals(PdfRenderQuality.STANDARD, defaults.pdfRenderQuality)
        assertTrue(defaults.pdfRememberLastPage)
        assertFalse(defaults.pdfKeepScreenOn)
        assertEquals(1.4f, defaults.docxLineSpacing, 0.001f)
        assertFalse(defaults.docxJustifyText)
        assertFalse(defaults.docxDarkPaperInDarkMode)
        assertTrue(defaults.xlsxWrapCellText)
        assertTrue(defaults.xlsxHighlightHeaderRow)
        assertTrue(defaults.xlsxAlternateRowShading)
        assertEquals(15f, defaults.pptFontSizeSp, 0.001f)
        assertTrue(defaults.pptShowSlideNumbers)
        assertFalse(defaults.pptKeepScreenOn)
        assertEquals(4, defaults.textTabSize)
        assertEquals(1.45f, defaults.textLineSpacing, 0.001f)
        assertEquals(42, defaults.textLinesPerPage)
        assertFalse(defaults.keepScreenOnFor(DocType.PDF))
        assertTrue(defaults.copy(pdfKeepScreenOn = true).keepScreenOnFor(DocType.PDF))
        assertTrue(defaults.copy(pptKeepScreenOn = true).keepScreenOnFor(DocType.PPT))
        assertFalse(defaults.copy(pdfKeepScreenOn = true, pptKeepScreenOn = true).keepScreenOnFor(DocType.TEXT))

        // TEXT pill is hidden from Home by default, while PDF, DOC, EXCEL, PPT stay visible
        assertFalse(DocType.TEXT in defaults.visibleDocTypes)
        assertEquals(
            setOf(DocType.PDF, DocType.DOC, DocType.EXCEL, DocType.PPT),
            defaults.visibleDocTypes
        )
        // Hiding a pill from Home never disables file type recognition / external opening
        assertEquals(DocType.PDF, DocType.fromMimeType("application/pdf; charset=utf-8"))
        assertEquals(DocType.PDF, DocType.fromMimeType("application/x-pdf"))
        assertEquals(DocType.TEXT, DocType.fromMimeType("text/plain; charset=utf-8"))
    }

    @Test
    fun documentCacheManager_savesAndLoadsIndexRoundTrip() {
        val tempDir = Files.createTempDirectory("docview_idx_test").toFile()
        try {
            val indexFile = File(tempDir, DocumentCacheManager.INDEX_FILE_NAME)
            val original = listOf(
                fakeDoc("Alpha\tReport.pdf", DocType.PDF, 2048L, 1700000000000L, folder = ".secret", dotFolder = true),
                fakeDoc("notes.txt", DocType.TEXT, 512L, 1700000005000L, folder = "Work")
            )
            DocumentCacheManager.saveIndexToFile(indexFile, original)
            val restored = DocumentCacheManager.loadIndexFromFile(indexFile)
            assertEquals(original, restored)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun documentCacheManager_prunesOrphanedExpiredTempAndLruCacheAutomatically() {
        val cacheRoot = Files.createTempDirectory("docview_prune_test").toFile()
        try {
            val pdfDir = File(cacheRoot, DocumentCacheManager.PDF_PAGES_DIR).apply { mkdirs() }
            val parsedDir = File(cacheRoot, DocumentCacheManager.PARSED_DOCS_DIR).apply { mkdirs() }
            val convertedDir = File(cacheRoot, DocumentCacheManager.CONVERTED_PDFS_DIR).apply { mkdirs() }
            val summariesDir = File(cacheRoot, DocumentCacheManager.SUMMARIES_DIR).apply { mkdirs() }
            val indexFile = File(cacheRoot, DocumentCacheManager.INDEX_FILE_NAME).apply {
                writeText("idx")
            }
            val recentsFile = File(cacheRoot, DocumentCacheManager.RECENTS_FILE_NAME).apply {
                writeText("/storage/Documents/active.pdf\n")
            }
            val lastPagesFile = File(cacheRoot, DocumentCacheManager.LAST_PAGES_FILE_NAME).apply {
                writeText("abc123\t4\n")
            }

            val activeDoc = fakeDoc("active.pdf", DocType.PDF, 1024L, 10_000L)
            val secondActiveDoc = fakeDoc("keep.docx", DocType.DOC, 2048L, 20_000L)
            val deletedDoc = fakeDoc("deleted.pdf", DocType.PDF, 512L, 5_000L)

            val activeKey = DocumentCacheManager.docKey(activeDoc)
            val secondKey = DocumentCacheManager.docKey(secondActiveDoc)
            val orphanKey = DocumentCacheManager.docKey(deletedDoc)

            val now = 1_000_000_000L
            val maxAgeMs = 7L * 24L * 60L * 60L * 1000L

            // Valid newer file (should survive)
            val activeRecentFile = File(pdfDir, "${activeKey}_p1_w900.webp").apply {
                writeBytes(ByteArray(40))
                setLastModified(now - 1000L)
            }
            // Valid summary file (recent, should survive)
            val activeSummaryFile = File(summariesDir, "${secondKey}_doc_AUTO_AUTO.sum").apply {
                writeBytes(ByteArray(10))
                setLastModified(now - 2000L)
            }
            // Orphaned summary file (must be deleted)
            val orphanSummaryFile = File(summariesDir, "${orphanKey}_doc_AUTO_AUTO.sum").apply {
                writeBytes(ByteArray(10))
                setLastModified(now - 1000L)
            }
            // Valid converted PDF (older than activeRecentFile, evicted when over LRU budget)
            val activeConvertedPdf = File(convertedDir, "${secondKey}_doc_fs15.pdf").apply {
                writeBytes(ByteArray(20))
                setLastModified(now - 200_000L)
            }
            // Valid older file (still within maxAgeMs, oldest for LRU eviction when over budget)
            val activeOlderLruFile = File(parsedDir, "${secondKey}.dat").apply {
                writeBytes(ByteArray(60))
                setLastModified(now - 500_000L)
            }
            // Orphaned files for deleted document (must be deleted)
            val orphanFile = File(pdfDir, "${orphanKey}_p0_w900.webp").apply {
                writeBytes(ByteArray(20))
                setLastModified(now - 1000L)
            }
            val orphanConvertedPdf = File(convertedDir, "${orphanKey}_xml_fs15.pdf").apply {
                writeBytes(ByteArray(20))
                setLastModified(now - 1000L)
            }
            // Expired valid-key file (> maxAgeMs old, must be deleted)
            val expiredFile = File(pdfDir, "${activeKey}_p0_w900.webp").apply {
                writeBytes(ByteArray(20))
                setLastModified(now - maxAgeMs - 5000L)
            }
            // Leftover temp files (must be deleted)
            val strayRootTmp = File(cacheRoot, "legacy_image_cache.tmp").apply { writeBytes(ByteArray(15)) }
            val dirTmp = File(parsedDir, "${activeKey}.dat.tmp").apply { writeBytes(ByteArray(15)) }

            DocumentCacheManager.pruneCacheDirectory(
                cacheRoot = cacheRoot,
                validDocKeys = setOf(activeKey, secondKey),
                maxCacheBytes = 140L,
                maxAgeMs = maxAgeMs,
                nowMs = now
            )

            assertTrue("Index file must be preserved", indexFile.exists())
            assertTrue("Recents file must be preserved", recentsFile.exists())
            assertTrue("Last pages file must be preserved", lastPagesFile.exists())
            assertTrue("Valid summary cache must be preserved", activeSummaryFile.exists())
            assertFalse("Orphaned summary cache must be deleted", orphanSummaryFile.exists())
            assertFalse("Orphaned cache must be deleted", orphanFile.exists())
            assertFalse("Orphaned converted PDF must be deleted", orphanConvertedPdf.exists())
            assertFalse("Expired cache must be deleted", expiredFile.exists())
            assertFalse("Stray root cache must be deleted", strayRootTmp.exists())
            assertFalse("Leftover .tmp cache must be deleted", dirTmp.exists())
            assertFalse("Oldest LRU file exceeding budget must be evicted", activeOlderLruFile.exists())
            assertTrue("Valid recent converted PDF within budget must remain", activeConvertedPdf.exists())
            assertTrue("Most recently used active file within budget must remain", activeRecentFile.exists())
        } finally {
            cacheRoot.deleteRecursively()
        }
    }

    @Test
    fun documentCacheManager_savesLoadsAndBoundsLastPages() {
        val tempDir = Files.createTempDirectory("docview_last_page_test").toFile()
        try {
            val lastPagesFile = File(tempDir, DocumentCacheManager.LAST_PAGES_FILE_NAME)
            DocumentCacheManager.saveLastPageToFile(lastPagesFile, "doc_a", 7, maxEntries = 2)
            DocumentCacheManager.saveLastPageToFile(lastPagesFile, "doc_b", 12, maxEntries = 2)
            DocumentCacheManager.saveLastPageToFile(lastPagesFile, "doc_a", 9, maxEntries = 2)
            assertEquals(9, DocumentCacheManager.loadLastPageFromFile(lastPagesFile, "doc_a"))
            assertEquals(12, DocumentCacheManager.loadLastPageFromFile(lastPagesFile, "doc_b"))

            // Adding a 3rd entry with maxEntries = 2 evicts the least-recently-updated ("doc_b")
            DocumentCacheManager.saveLastPageToFile(lastPagesFile, "doc_c", 3, maxEntries = 2)
            assertEquals(3, DocumentCacheManager.loadLastPageFromFile(lastPagesFile, "doc_c"))
            assertEquals(9, DocumentCacheManager.loadLastPageFromFile(lastPagesFile, "doc_a"))
            assertEquals(0, DocumentCacheManager.loadLastPageFromFile(lastPagesFile, "doc_b"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun queryProcessor_filtersSortsAndSearchesDocuments() {
        val docs = listOf(
            fakeDoc("zeta.pdf", DocType.PDF, 300, 1000L),
            fakeDoc("Alpha.pdf", DocType.PDF, 100, 3000L, folder = ".vault", dotFolder = true),
            fakeDoc("beta.docx", DocType.DOC, 500, 2000L, folder = "WorkDocs"),
            fakeDoc("budget.xlsx", DocType.EXCEL, 50, 4000L)
        )

        // Filter by DocType + Sort by Name ASC (case-insensitive)
        val pdfsByName = DocumentQueryProcessor.filterAndSort(
            documents = docs,
            query = "",
            sortOption = SortOption.NAME_ASC,
            typeFilter = DocType.PDF
        )
        assertEquals(listOf("Alpha.pdf", "zeta.pdf"), pdfsByName.map { it.name })

        // Sort by Name DESC
        val byNameDesc = DocumentQueryProcessor.filterAndSort(
            documents = docs,
            query = "",
            sortOption = SortOption.NAME_DESC
        )
        assertEquals(listOf("zeta.pdf", "budget.xlsx", "beta.docx", "Alpha.pdf"), byNameDesc.map { it.name })

        // Sort by Size DESC & ASC
        val bySizeDesc = DocumentQueryProcessor.filterAndSort(
            documents = docs,
            query = "",
            sortOption = SortOption.SIZE_DESC
        )
        assertEquals(listOf("beta.docx", "zeta.pdf", "Alpha.pdf", "budget.xlsx"), bySizeDesc.map { it.name })

        val bySizeAsc = DocumentQueryProcessor.filterAndSort(
            documents = docs,
            query = "",
            sortOption = SortOption.SIZE_ASC
        )
        assertEquals(listOf("budget.xlsx", "Alpha.pdf", "zeta.pdf", "beta.docx"), bySizeAsc.map { it.name })

        // Sort by Date DESC & ASC
        val byDateDesc = DocumentQueryProcessor.filterAndSort(
            documents = docs,
            query = "",
            sortOption = SortOption.DATE_DESC
        )
        assertEquals(listOf("budget.xlsx", "Alpha.pdf", "beta.docx", "zeta.pdf"), byDateDesc.map { it.name })

        val byDateAsc = DocumentQueryProcessor.filterAndSort(
            documents = docs,
            query = "",
            sortOption = SortOption.DATE_ASC
        )
        assertEquals(listOf("zeta.pdf", "beta.docx", "Alpha.pdf", "budget.xlsx"), byDateAsc.map { it.name })

        // Search by dot-folder path & parent folder case-insensitively
        val dotSearch = DocumentQueryProcessor.groupByType(
            documents = docs,
            query = "  VAULT ",
            sortOption = SortOption.DATE_DESC
        )
        assertEquals(listOf("Alpha.pdf"), dotSearch[DocType.PDF]?.map { it.name })
        assertEquals(emptyList<DocumentItem>(), dotSearch[DocType.DOC])

        val folderSearch = DocumentQueryProcessor.filterAndSort(
            documents = docs,
            query = "workdocs",
            sortOption = SortOption.NAME_ASC
        )
        assertEquals(listOf("beta.docx"), folderSearch.map { it.name })

        // Clearing search restores full grouped list
        val restored = DocumentQueryProcessor.groupByType(
            documents = docs,
            query = "",
            sortOption = SortOption.DATE_DESC
        )
        assertEquals(2, restored[DocType.PDF]?.size)
        assertEquals(1, restored[DocType.DOC]?.size)
        assertEquals(1, restored[DocType.EXCEL]?.size)

        // Filtering by visibleTypes hides toggled-off document formats
        val hiddenPdfAndExcel = DocumentQueryProcessor.groupByType(
            documents = docs,
            query = "",
            sortOption = SortOption.DATE_DESC,
            visibleTypes = setOf(DocType.DOC, DocType.PPT, DocType.TEXT)
        )
        assertEquals(emptyList<DocumentItem>(), hiddenPdfAndExcel[DocType.PDF])
        assertEquals(emptyList<DocumentItem>(), hiddenPdfAndExcel[DocType.EXCEL])
        assertEquals(listOf("beta.docx"), hiddenPdfAndExcel[DocType.DOC]?.map { it.name })
    }

    @Test
    fun queryProcessor_resolvesHomePillsForPopulatedCategories() {
        val allEnabled = DocType.entries.toSet()

        // 1 populated category -> shows 1 pill
        val oneCategory = listOf(fakeDoc("a.pdf", DocType.PDF, 100, 1000L))
        assertEquals(listOf(DocType.PDF), DocumentQueryProcessor.resolveHomePillTypes(oneCategory, allEnabled))

        // 2 populated categories -> shows 2 pills
        val twoCategories = listOf(
            fakeDoc("a.pdf", DocType.PDF, 100, 1000L),
            fakeDoc("b.docx", DocType.DOC, 100, 1000L)
        )
        assertEquals(listOf(DocType.PDF, DocType.DOC), DocumentQueryProcessor.resolveHomePillTypes(twoCategories, allEnabled))

        // 3 populated categories -> shows 3 pills
        val threeCategories = twoCategories + fakeDoc("c.xlsx", DocType.EXCEL, 100, 1000L)
        assertEquals(
            listOf(DocType.PDF, DocType.DOC, DocType.EXCEL),
            DocumentQueryProcessor.resolveHomePillTypes(threeCategories, allEnabled)
        )

        // Settings hides DOC -> excludes DOC pill
        assertEquals(
            listOf(DocType.PDF, DocType.EXCEL),
            DocumentQueryProcessor.resolveHomePillTypes(threeCategories, setOf(DocType.PDF, DocType.EXCEL, DocType.PPT, DocType.TEXT))
        )

        // Empty document list -> falls back to all enabled pills
        assertEquals(DocType.entries, DocumentQueryProcessor.resolveHomePillTypes(emptyList(), allEnabled))

        // All disabled in Settings -> empty list
        assertEquals(emptyList<DocType>(), DocumentQueryProcessor.resolveHomePillTypes(threeCategories, emptySet()))
    }

    @Test
    fun queryProcessor_cyclesThemeModesInAutoDarkLightOrder() {
        assertEquals(
            com.example.model.ThemeMode.DARK,
            DocumentQueryProcessor.nextThemeMode(com.example.model.ThemeMode.SYSTEM)
        )
        assertEquals(
            com.example.model.ThemeMode.LIGHT,
            DocumentQueryProcessor.nextThemeMode(com.example.model.ThemeMode.DARK)
        )
        assertEquals(
            com.example.model.ThemeMode.SYSTEM,
            DocumentQueryProcessor.nextThemeMode(com.example.model.ThemeMode.LIGHT)
        )
    }

    @Test
    fun backgroundLifecyclePolicy_enforcesOneMinuteTimeoutAndOnDemandService() {
        assertEquals(60_000L, BackgroundLifecyclePolicy.BACKGROUND_TIMEOUT_MS)

        // Lite service only starts when active work > 0, not already running, and allowed
        assertFalse(BackgroundLifecyclePolicy.shouldStartLiteService(activeWorkCount = 0, isServiceRunning = false, canStartService = true))
        assertTrue(BackgroundLifecyclePolicy.shouldStartLiteService(activeWorkCount = 1, isServiceRunning = false, canStartService = true))
        assertFalse(BackgroundLifecyclePolicy.shouldStartLiteService(activeWorkCount = 1, isServiceRunning = true, canStartService = true))
        assertFalse(BackgroundLifecyclePolicy.shouldStartLiteService(activeWorkCount = 1, isServiceRunning = false, canStartService = false))

        // Stops immediately once active work drops to 0
        assertTrue(BackgroundLifecyclePolicy.shouldStopLiteService(activeWorkCount = 0, isServiceRunning = true))
        assertFalse(BackgroundLifecyclePolicy.shouldStopLiteService(activeWorkCount = 1, isServiceRunning = true))

        // Auto-closes only when in background for at least 1 minute
        assertFalse(BackgroundLifecyclePolicy.shouldAutoCloseBackgroundApp(startedActivityCount = 1, elapsedInBackgroundMs = 60_000L))
        assertFalse(BackgroundLifecyclePolicy.shouldAutoCloseBackgroundApp(startedActivityCount = 0, elapsedInBackgroundMs = 59_999L))
        assertTrue(BackgroundLifecyclePolicy.shouldAutoCloseBackgroundApp(startedActivityCount = 0, elapsedInBackgroundMs = 60_000L))

        // Stops background service immediately when foreground closes (and not rotating)
        assertTrue(BackgroundLifecyclePolicy.shouldStopOnForegroundClose(remainingActivityCount = 0, isChangingConfigurations = false, isServiceRunning = true))
        assertFalse(BackgroundLifecyclePolicy.shouldStopOnForegroundClose(remainingActivityCount = 0, isChangingConfigurations = true, isServiceRunning = true))
        assertFalse(BackgroundLifecyclePolicy.shouldStopOnForegroundClose(remainingActivityCount = 1, isChangingConfigurations = false, isServiceRunning = true))
        assertFalse(BackgroundLifecyclePolicy.shouldStopOnForegroundClose(remainingActivityCount = 0, isChangingConfigurations = false, isServiceRunning = false))

        // Enters ultra-low background mode when switching away to another app (not rotating)
        assertEquals(android.os.Process.THREAD_PRIORITY_LOWEST, BackgroundLifecyclePolicy.LOW_BACKGROUND_THREAD_PRIORITY)
        assertTrue(BackgroundLifecyclePolicy.shouldEnterLowBackgroundMode(startedActivityCount = 0, isChangingConfigurations = false))
        assertFalse(BackgroundLifecyclePolicy.shouldEnterLowBackgroundMode(startedActivityCount = 1, isChangingConfigurations = false))
        assertFalse(BackgroundLifecyclePolicy.shouldEnterLowBackgroundMode(startedActivityCount = 0, isChangingConfigurations = true))

        // Fully closes app and stops all services when dismissed from mobile Recent menu
        assertTrue(BackgroundLifecyclePolicy.shouldFullyStopOnTaskRemoved(isTaskRemoved = true))
        assertFalse(BackgroundLifecyclePolicy.shouldFullyStopOnTaskRemoved(isTaskRemoved = false))
    }

    @Test
    fun ooxmlParser_extractsAlignmentImagesChartsPageBreaksAndTables() {
        val fakePng = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x10, 0x00, 0x00, 0x00, 0x10,
            0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0xF3.toByte(), 0xFF.toByte(), 0x61
        )
        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:style w:type="paragraph" w:styleId="CoverTitle">
                <w:name w:val="Title"/>
                <w:pPr><w:jc w:val="center"/></w:pPr>
                <w:rPr><w:b/><w:sz w:val="36"/></w:rPr>
              </w:style>
            </w:styles>
        """.trimIndent()
        val relsXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rIdImg1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/logo.png"/>
              <Relationship Id="rIdChart1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/chart" Target="charts/chart1.xml"/>
            </Relationships>
        """.trimIndent()
        val chartXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <c:chartSpace xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart">
              <c:chart>
                <c:title><c:tx><c:rich><a:p><a:r><a:t>Urban Growth</a:t></a:r></a:p></c:rich></c:tx></c:title>
                <c:plotArea>
                  <c:barChart>
                    <c:barDir c:val="col"/>
                    <c:ser>
                      <c:tx><c:strRef><c:strCache><c:pt idx="0"><c:v>Population</c:v></c:pt></c:strCache></c:strRef></c:tx>
                      <c:cat><c:strRef><c:strCache><c:pt idx="0"><c:v>2025</c:v></c:pt><c:pt idx="1"><c:v>2026</c:v></c:pt></c:strCache></c:strRef></c:cat>
                      <c:val><c:numRef><c:numCache><c:pt idx="0"><c:v>42</c:v></c:pt><c:pt idx="1"><c:v>68</c:v></c:pt></c:numCache></c:numRef></c:val>
                    </c:ser>
                  </c:barChart>
                </c:plotArea>
              </c:chart>
            </c:chartSpace>
        """.trimIndent()
        val docXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                        xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                        xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
                        xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                        xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart">
              <w:body>
                <w:p>
                  <w:pPr><w:pStyle w:val="CoverTitle"/></w:pPr>
                  <w:r><w:t>SMART TOWN PLANNING</w:t></w:r>
                </w:p>
                <w:p>
                  <w:pPr><w:jc w:val="center"/></w:pPr>
                  <w:r><w:drawing><wp:inline><wp:extent cx="1270000" cy="1270000"/><a:graphic><a:graphicData><a:blip r:embed="rIdImg1"/></a:graphicData></a:graphic></wp:inline></w:drawing></w:r>
                </w:p>
                <w:p><w:r><w:br w:type="page"/></w:r></w:p>
                <w:p>
                  <w:r><w:drawing><wp:inline><a:graphic><a:graphicData><c:chart r:id="rIdChart1"/></a:graphicData></a:graphic></wp:inline></w:drawing></w:r>
                </w:p>
                <w:tbl>
                  <w:tblPr>
                    <w:tblBorders>
                      <w:top w:val="none"/><w:bottom w:val="none"/><w:left w:val="none"/><w:right w:val="none"/>
                    </w:tblBorders>
                  </w:tblPr>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>Supervisor</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>Head of Dept</w:t></w:r></w:p></w:tc>
                  </w:tr>
                </w:tbl>
              </w:body>
            </w:document>
        """.trimIndent()

        val zipBytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                fun put(name: String, content: ByteArray) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(content)
                    zos.closeEntry()
                }
                put("word/styles.xml", stylesXml.toByteArray())
                put("word/_rels/document.xml.rels", relsXml.toByteArray())
                put("word/media/logo.png", fakePng)
                put("word/charts/chart1.xml", chartXml.toByteArray())
                put("word/document.xml", docXml.toByteArray())
            }
            baos.toByteArray()
        }

        val blocks = OoxmlDocumentParser.parseDocxBytes(zipBytes)
        val titleBlock = blocks.firstOrNull { it.text == "SMART TOWN PLANNING" }
        assertNotNull(titleBlock)
        assertEquals(DocAlignment.CENTER, titleBlock!!.alignment)
        assertEquals(18f, titleBlock.fontSizePt)
        assertTrue(titleBlock.isBold)

        val imageBlock = blocks.firstOrNull { it.image != null }
        assertNotNull(imageBlock)
        val img = imageBlock!!.image!!
        assertTrue(img.bytes.contentEquals(fakePng))
        assertEquals(100f, img.widthPt!!, 0.5f)

        assertTrue(blocks.any { it.isPageBreak })

        val chartBlock = blocks.firstOrNull { it.chart != null }
        assertNotNull(chartBlock)
        val parsedChart = chartBlock!!.chart!!
        assertEquals("Urban Growth", parsedChart.title)
        assertEquals(OfficeChartType.COLUMN, parsedChart.type)
        assertEquals(listOf("2025", "2026"), parsedChart.categories)
        assertEquals(listOf(42.0, 68.0), parsedChart.series.first().values)

        val tableBlock = blocks.firstOrNull { it.tableRows.isNotEmpty() }
        assertNotNull(tableBlock)
        assertFalse(tableBlock!!.tableHasBorders)
        assertEquals(2, tableBlock.tableRows.first().cells.size)
    }

    @Test
    fun officeXmlParser_parsesFlatOpcWordAndEmbeddedXmlImages() {
        val fakePng = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x08, 0x00, 0x00, 0x00, 0x08,
            0x08, 0x02, 0x00, 0x00, 0x00, 0x4B, 0x6D, 0x29
        )
        val b64 = Base64.getEncoder().encodeToString(fakePng)

        val flatOpcXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <?mso-application progid="Word.Document"?>
            <pkg:package xmlns:pkg="http://schemas.microsoft.com/office/2006/xmlPackage">
              <pkg:part pkg:name="/word/_rels/document.xml.rels" pkg:contentType="application/vnd.openxmlformats-package.relationships+xml">
                <pkg:xmlData>
                  <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                    <Relationship Id="rId1" Target="media/fig1.png"/>
                  </Relationships>
                </pkg:xmlData>
              </pkg:part>
              <pkg:part pkg:name="/word/media/fig1.png" pkg:contentType="image/png">
                <pkg:binaryData>$b64</pkg:binaryData>
              </pkg:part>
              <pkg:part pkg:name="/word/document.xml" pkg:contentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml">
                <pkg:xmlData>
                  <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                              xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                              xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
                    <w:body>
                      <w:p><w:r><w:t>XML Report Heading</w:t></w:r></w:p>
                      <w:p><w:r><w:drawing><a:blip r:embed="rId1"/></w:drawing></w:r></w:p>
                    </w:body>
                  </w:document>
                </pkg:xmlData>
              </pkg:part>
            </pkg:package>
        """.trimIndent()

        val blocks = OfficeXmlFormatParser.tryParseOfficeOrMediaXml(flatOpcXml)
        assertNotNull(blocks)
        assertTrue(blocks!!.any { it.text == "XML Report Heading" })
        assertTrue(blocks.any { it.image?.bytes?.contentEquals(fakePng) == true })

        val genericXmlWithImage = "<report><preview src=\"data:image/png;base64,$b64\"/></report>"
        val media = OfficeXmlFormatParser.extractEmbeddedMediaBlocks(genericXmlWithImage)
        assertEquals(1, media.size)
        assertTrue(media.first().image!!.bytes.contentEquals(fakePng))
    }

    @Test
    fun ooxmlWorkbookParser_extractsSheetsSharedStringsDatesFormulasStylesAndCharts() {
        val fakePng = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x10, 0x00, 0x00, 0x00, 0x10,
            0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0xF3.toByte(), 0xFF.toByte(), 0x61
        )
        val workbookXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                      xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheets>
                <sheet name="Q1 Budget" sheetId="1" r:id="rId1"/>
                <sheet name="Summary" sheetId="2" r:id="rId2"/>
              </sheets>
            </workbook>
        """.trimIndent()
        val workbookRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
              <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/>
            </Relationships>
        """.trimIndent()
        val sharedStringsXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="4" uniqueCount="4">
              <si><t>Department</t></si>
              <si><t>Target Date</t></si>
              <si><t>Growth</t></si>
              <si><t>Engineering</t></si>
            </sst>
        """.trimIndent()
        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <fonts count="2">
                <font><sz val="11"/><color rgb="FF111827"/></font>
                <font><b/><sz val="11"/><color rgb="FFFFFFFF"/></font>
              </fonts>
              <fills count="3">
                <fill><patternFill patternType="none"/></fill>
                <fill><patternFill patternType="gray125"/></fill>
                <fill><patternFill patternType="solid"><fgColor rgb="FF16A34A"/></patternFill></fill>
              </fills>
              <cellXfs count="4">
                <xf numFmtId="0" fontId="0" fillId="0"/>
                <xf numFmtId="0" fontId="1" fillId="2"><alignment horizontal="center"/></xf>
                <xf numFmtId="14" fontId="0" fillId="0"/>
                <xf numFmtId="9" fontId="0" fillId="0"><alignment horizontal="right"/></xf>
              </cellXfs>
            </styleSheet>
        """.trimIndent()
        val sheet1Xml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                       xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <cols>
                <col min="1" max="1" width="18"/>
                <col min="2" max="3" width="14"/>
              </cols>
              <sheetData>
                <row r="1">
                  <c r="A1" t="s" s="1"><v>0</v></c>
                  <c r="B1" t="s" s="1"><v>1</v></c>
                  <c r="C1" t="s" s="1"><v>2</v></c>
                </row>
                <row r="2">
                  <c r="A2" t="s" s="0"><v>3</v></c>
                  <c r="B2" s="2"><v>45658</v></c>
                  <c r="C2" s="3"><f>0.125*2</f><v>0.25</v></c>
                </row>
                <row r="3">
                  <c r="A3" t="inlineStr"><is><t>Combined Banner</t></is></c>
                </row>
              </sheetData>
              <mergeCells count="1">
                <mergeCell ref="A3:C3"/>
              </mergeCells>
              <drawing r:id="rIdDraw1"/>
            </worksheet>
        """.trimIndent()
        val sheet2Xml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>
                <row r="1">
                  <c r="A1" t="inlineStr"><is><t>Total Headcount</t></is></c>
                  <c r="B1"><v>120</v></c>
                </row>
              </sheetData>
            </worksheet>
        """.trimIndent()
        val sheet1Rels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rIdDraw1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/drawing" Target="../drawings/drawing1.xml"/>
            </Relationships>
        """.trimIndent()
        val drawing1Xml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <xdr:wsDr xmlns:xdr="http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing"
                      xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                      xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                      xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart">
              <xdr:twoCellAnchor>
                <xdr:pic><xdr:blipFill><a:blip r:embed="rIdImg"/></xdr:blipFill></xdr:pic>
              </xdr:twoCellAnchor>
              <xdr:twoCellAnchor>
                <xdr:graphicFrame><a:graphic><a:graphicData><c:chart r:id="rIdChart"/></a:graphicData></a:graphic></xdr:graphicFrame>
              </xdr:twoCellAnchor>
            </xdr:wsDr>
        """.trimIndent()
        val drawing1Rels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rIdImg" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/logo.png"/>
              <Relationship Id="rIdChart" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/chart" Target="../charts/chart1.xml"/>
            </Relationships>
        """.trimIndent()
        val chart1Xml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <c:chartSpace xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart">
              <c:chart>
                <c:title><c:tx><c:rich><a:p><a:r><a:t>Quarter Revenue</a:t></a:r></a:p></c:rich></c:tx></c:title>
                <c:plotArea>
                  <c:barChart>
                    <c:ser>
                      <c:tx><c:strRef><c:strCache><c:pt idx="0"><c:v>Sales</c:v></c:pt></c:strCache></c:strRef></c:tx>
                      <c:cat><c:strRef><c:strCache><c:pt idx="0"><c:v>Q1</c:v></c:pt></c:strCache></c:strRef></c:cat>
                      <c:val><c:numRef><c:numCache><c:pt idx="0"><c:v>95</c:v></c:pt></c:numCache></c:numRef></c:val>
                    </c:ser>
                  </c:barChart>
                </c:plotArea>
              </c:chart>
            </c:chartSpace>
        """.trimIndent()

        val zipBytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                fun put(name: String, content: ByteArray) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(content)
                    zos.closeEntry()
                }
                put("xl/workbook.xml", workbookXml.toByteArray())
                put("xl/_rels/workbook.xml.rels", workbookRels.toByteArray())
                put("xl/sharedStrings.xml", sharedStringsXml.toByteArray())
                put("xl/styles.xml", stylesXml.toByteArray())
                put("xl/worksheets/sheet1.xml", sheet1Xml.toByteArray())
                put("xl/worksheets/sheet2.xml", sheet2Xml.toByteArray())
                put("xl/worksheets/_rels/sheet1.xml.rels", sheet1Rels.toByteArray())
                put("xl/drawings/drawing1.xml", drawing1Xml.toByteArray())
                put("xl/drawings/_rels/drawing1.xml.rels", drawing1Rels.toByteArray())
                put("xl/charts/chart1.xml", chart1Xml.toByteArray())
                put("xl/media/logo.png", fakePng)
            }
            baos.toByteArray()
        }

        val workbook = OoxmlWorkbookParser.parseXlsxBytes(zipBytes)
        assertEquals(2, workbook.sheets.size)

        val sheet1 = workbook.sheets[0]
        assertEquals("Q1 Budget", sheet1.name)
        assertEquals(3, sheet1.maxColumns)
        assertEquals(3, sheet1.rows.size)

        val headerRow = sheet1.rows[0]
        assertEquals("Department", headerRow.cells[0].text)
        assertTrue(headerRow.cells[0].isBold)
        assertEquals(0x16A34A, headerRow.cells[0].backgroundRgb)
        assertEquals(DocAlignment.CENTER, headerRow.cells[0].alignment)

        val dataRow = sheet1.rows[1]
        assertEquals("Engineering", dataRow.cells[0].text)
        assertEquals("2025-01-01", dataRow.cells[1].text)
        assertEquals("25%", dataRow.cells[2].text)

        val mergedRow = sheet1.rows[2]
        assertEquals("Combined Banner", mergedRow.cells[0].text)
        assertEquals(3, mergedRow.cells[0].colSpan)

        val embeddedImages = sheet1.embeddedBlocks.mapNotNull { it.image }
        val embeddedCharts = sheet1.embeddedBlocks.mapNotNull { it.chart }
        assertEquals(1, embeddedImages.size)
        assertTrue(embeddedImages.first().bytes.contentEquals(fakePng))
        assertEquals(1, embeddedCharts.size)
        assertEquals("Quarter Revenue", embeddedCharts.first().title)

        val sheet2 = workbook.sheets[1]
        assertEquals("Summary", sheet2.name)
        assertEquals("Total Headcount", sheet2.rows[0].cells[0].text)
        assertEquals("120", sheet2.rows[0].cells[1].text)
    }

    @Test
    fun ooxmlDocumentParser_detectsA4A3LegalLetterAndTextAutoLayouts() {
        fun zipWithDocXml(docXml: String): ByteArray = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("word/document.xml"))
                zos.write(docXml.toByteArray())
                zos.closeEntry()
            }
            baos.toByteArray()
        }

        // Letter (12240 x 15840 twips = 612 x 792 pt) + Narrow margin (720 twips = 36 pt)
        val letterNarrowXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:r><w:t>Letter Narrow Body</w:t></w:r></w:p>
                <w:sectPr>
                  <w:pgSz w:w="12240" w:h="15840"/>
                  <w:pgMar w:top="720" w:right="720" w:bottom="720" w:left="720"/>
                </w:sectPr>
              </w:body>
            </w:document>
        """.trimIndent()
        val parsedLetter = OoxmlDocumentParser.parseDocxWithLayout(zipWithDocXml(letterNarrowXml))
        assertEquals("Letter", parsedLetter.layout.detectedPaperName)
        assertEquals("Narrow", parsedLetter.layout.detectedMarginName)
        assertEquals(612f, parsedLetter.layout.widthPt, 1f)
        assertEquals(792f, parsedLetter.layout.heightPt, 1f)
        assertEquals(36f, parsedLetter.layout.marginLeftPt, 1f)

        // Legal (12240 x 20160 twips = 612 x 1008 pt) + Normal margin (1440 twips = 72 pt)
        val legalNormalXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:r><w:t>Legal Contract</w:t></w:r></w:p>
                <w:sectPr>
                  <w:pgSz w:w="12240" w:h="20160"/>
                  <w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440"/>
                </w:sectPr>
              </w:body>
            </w:document>
        """.trimIndent()
        val parsedLegal = OoxmlDocumentParser.parseDocxWithLayout(zipWithDocXml(legalNormalXml))
        assertEquals("Legal", parsedLegal.layout.detectedPaperName)
        assertEquals("Normal", parsedLegal.layout.detectedMarginName)
        assertEquals(612f, parsedLegal.layout.widthPt, 1f)
        assertEquals(1008f, parsedLegal.layout.heightPt, 1f)

        // A3 Landscape (16838 x 23811 twips) + Normal margin (1440 twips = 72 pt)
        val a3NormalXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:r><w:t>A3 Landscape Diagram</w:t></w:r></w:p>
                <w:sectPr>
                  <w:pgSz w:w="16838" w:h="23811" w:orient="landscape"/>
                  <w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440"/>
                </w:sectPr>
              </w:body>
            </w:document>
        """.trimIndent()
        val parsedA3 = OoxmlDocumentParser.parseDocxWithLayout(zipWithDocXml(a3NormalXml))
        assertEquals("A3", parsedA3.layout.detectedPaperName)
        assertEquals("Normal", parsedA3.layout.detectedMarginName)
        assertTrue(parsedA3.layout.isLandscape)

        // TEXT auto-layout detection: short prose -> A4 Portrait Normal; wide table/code -> Landscape Narrow
        val proseLayout = OfficeLayoutResolver.detectTextLayout("Short line\nAnother clean line")
        assertEquals("A4", proseLayout.detectedPaperName)
        assertFalse(proseLayout.isLandscape)
        assertEquals("Normal", proseLayout.detectedMarginName)

        val wideLine = "col1 | col2 | col3 | " + "x".repeat(120)
        val wideLayout = OfficeLayoutResolver.detectTextLayout("$wideLine\n$wideLine")
        assertTrue(wideLayout.isLandscape)
        assertEquals("Narrow", wideLayout.detectedMarginName)
    }

    @Test
    fun ooxmlWorkbookParser_detectsPageSetupPaperSizeAndMargins() {
        val workbookXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                      xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheets><sheet name="LegalSheet" sheetId="1" r:id="rId1"/></sheets>
            </workbook>
        """.trimIndent()
        val workbookRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
            </Relationships>
        """.trimIndent()
        val sheetXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>
                <row r="1"><c r="A1" t="inlineStr"><is><t>Legal Report</t></is></c></row>
              </sheetData>
              <pageMargins left="0.25" right="0.25" top="0.5" bottom="0.5"/>
              <pageSetup paperSize="5" orientation="portrait"/>
            </worksheet>
        """.trimIndent()

        val zipBytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                fun put(name: String, content: String) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(content.toByteArray())
                    zos.closeEntry()
                }
                put("xl/workbook.xml", workbookXml)
                put("xl/_rels/workbook.xml.rels", workbookRels)
                put("xl/worksheets/sheet1.xml", sheetXml)
            }
            baos.toByteArray()
        }

        val workbook = OoxmlWorkbookParser.parseXlsxBytes(zipBytes)
        val layout = workbook.layout
        assertEquals("Legal", layout.detectedPaperName)
        assertEquals("Narrow", layout.detectedMarginName)
        assertFalse(layout.isLandscape)
        assertEquals(612f, layout.widthPt, 2f)
        assertEquals(1008f, layout.heightPt, 2f)
    }

    @Test
    fun ooxmlPresentationParser_extractsSlideSizeImagesChartsTablesAndNotes() {
        val fakePng = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x10, 0x00, 0x00, 0x00, 0x10,
            0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0xF3.toByte(), 0xFF.toByte(), 0x61
        )
        // 12192000 x 6858000 EMU = 960 x 540 pt (16:9 widescreen)
        val presXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst>
              <p:sldSz cx="12192000" cy="6858000" type="screen16x9"/>
            </p:presentation>
        """.trimIndent()
        val presRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
            </Relationships>
        """.trimIndent()
        val slideRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rIdImg" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/photo.png"/>
              <Relationship Id="rIdChart" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/chart" Target="../charts/chart1.xml"/>
              <Relationship Id="rIdNotes" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesSlide" Target="../notesSlides/notesSlide1.xml"/>
            </Relationships>
        """.trimIndent()
        val slide1Xml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                   xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                   xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart">
              <p:cSld>
                <p:bg><p:bgPr><a:solidFill><a:srgbClr val="0F172A"/></a:solidFill></p:bgPr></p:bg>
                <p:spTree>
                  <p:sp>
                    <p:nvSpPr><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr>
                    <p:spPr><a:xfrm><a:off x="457200" y="274638"/></a:xfrm></p:spPr>
                    <p:txBody>
                      <a:p><a:r><a:rPr b="1" sz="2800"/><a:t>Annual Strategy</a:t></a:r></a:p>
                    </p:txBody>
                  </p:sp>
                  <p:pic>
                    <p:spPr><a:xfrm><a:off x="457200" y="1500000"/><a:ext cx="1905000" cy="1270000"/></a:xfrm></p:spPr>
                    <p:blipFill><a:blip r:embed="rIdImg"/></p:blipFill>
                  </p:pic>
                  <p:graphicFrame>
                    <p:xfrm><a:off x="457200" y="3000000"/></p:xfrm>
                    <a:graphic><a:graphicData><c:chart r:id="rIdChart"/></a:graphicData></a:graphic>
                  </p:graphicFrame>
                  <p:graphicFrame>
                    <p:xfrm><a:off x="457200" y="4500000"/></p:xfrm>
                    <a:graphic><a:graphicData>
                      <a:tbl>
                        <a:tr><a:tc><a:txBody><a:p><a:r><a:t>Metric</a:t></a:r></a:p></a:txBody></a:tc><a:tc><a:txBody><a:p><a:r><a:t>Q4</a:t></a:r></a:p></a:txBody></a:tc></a:tr>
                      </a:tbl>
                    </a:graphicData></a:graphic>
                  </p:graphicFrame>
                </p:spTree>
              </p:cSld>
            </p:sld>
        """.trimIndent()
        val chart1Xml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <c:chartSpace xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart">
              <c:chart>
                <c:title><c:tx><c:rich><a:p><a:r><a:t>Slide KPIs</a:t></a:r></a:p></c:rich></c:tx></c:title>
                <c:plotArea><c:pieChart><c:ser>
                  <c:tx><c:strRef><c:strCache><c:pt idx="0"><c:v>Share</c:v></c:pt></c:strCache></c:strRef></c:tx>
                  <c:cat><c:strRef><c:strCache><c:pt idx="0"><c:v>Direct</c:v></c:pt><c:pt idx="1"><c:v>Partner</c:v></c:pt></c:strCache></c:strRef></c:cat>
                  <c:val><c:numRef><c:numCache><c:pt idx="0"><c:v>65</c:v></c:pt><c:pt idx="1"><c:v>35</c:v></c:pt></c:numCache></c:numRef></c:val>
                </c:ser></c:pieChart></c:plotArea>
              </c:chart>
            </c:chartSpace>
        """.trimIndent()
        val notesXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:notes xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                     xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree><p:sp><p:txBody>
                <a:p><a:r><a:t>Emphasize Q4 partner growth.</a:t></a:r></a:p>
              </p:txBody></p:sp></p:spTree></p:cSld>
            </p:notes>
        """.trimIndent()

        val zipBytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                fun put(name: String, content: ByteArray) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(content)
                    zos.closeEntry()
                }
                put("ppt/presentation.xml", presXml.toByteArray())
                put("ppt/_rels/presentation.xml.rels", presRels.toByteArray())
                put("ppt/slides/slide1.xml", slide1Xml.toByteArray())
                put("ppt/slides/_rels/slide1.xml.rels", slideRels.toByteArray())
                put("ppt/media/photo.png", fakePng)
                put("ppt/charts/chart1.xml", chart1Xml.toByteArray())
                put("ppt/notesSlides/notesSlide1.xml", notesXml.toByteArray())
            }
            baos.toByteArray()
        }

        val deck = OoxmlPresentationParser.parsePptxBytes(zipBytes)
        assertEquals("16:9", deck.layout.detectedPaperName)
        assertTrue(deck.layout.isLandscape)
        assertEquals(960f, deck.layout.widthPt, 1f)
        assertEquals(540f, deck.layout.heightPt, 1f)
        assertEquals(1, deck.slides.size)

        val slide = deck.slides.first()
        assertEquals("Annual Strategy", slide.title)
        assertEquals(0x0F172A, slide.backgroundRgb)
        assertEquals("Emphasize Q4 partner growth.", slide.notes)
        assertTrue(slide.blocks.any { it.image?.bytes?.contentEquals(fakePng) == true })
        assertTrue(slide.blocks.any { it.chart?.title == "Slide KPIs" && it.chart.type == OfficeChartType.PIE })
        assertTrue(slide.blocks.any { it.tableRows.isNotEmpty() && it.tableRows.first().cells.size == 2 })
    }

    @Test
    fun documentCacheManager_savesAndLoadsFullFidelitySmartCacheAndRecents() {
        val tempDir = Files.createTempDirectory("docview_smart_cache_test").toFile()
        try {
            val summary = OfficeContentSummary(
                detectedPageSize = "Letter",
                detectedMargin = "Narrow",
                effectivePageSize = "A4",
                effectiveMargin = "Normal",
                isLandscape = false,
                widthPt = 595f,
                heightPt = 842f,
                textCount = 4,
                imageCount = 1,
                chartCount = 1,
                tableCount = 1,
                unitCount = 2,
                unitLabel = "Pages"
            )
            val sumFile = File(tempDir, "sample.sum")
            DocumentCacheManager.saveSummaryToFile(sumFile, summary)
            assertEquals(summary, DocumentCacheManager.loadSummaryFromFile(sumFile))

            val imgBytes = byteArrayOf(1, 2, 3, 4)
            val wordDoc = ParsedDocument.Word(
                pages = listOf(
                    WordPage(
                        pageNumber = 1,
                        blocks = listOf(
                            WordBlock(
                                text = "Heading",
                                isHeading = true,
                                headingLevel = 1,
                                isBold = true,
                                runs = listOf(WordRun("Heading", isBold = true, colorRgb = 0x112233)),
                                alignment = DocAlignment.CENTER,
                                fontSizePt = 18f
                            ),
                            WordBlock(image = WordImage(imgBytes, widthPt = 120f, heightPt = 80f)),
                            WordBlock(
                                chart = OfficeChart(
                                    title = "Rev",
                                    type = OfficeChartType.BAR,
                                    categories = listOf("Q1"),
                                    series = listOf(ChartSeries("Sales", listOf(12.5), colorRgb = 0x22AA44))
                                )
                            ),
                            WordBlock(
                                tableRows = listOf(
                                    WordTableRow(
                                        cells = listOf(WordTableCell(listOf(WordBlock(text = "Cell")), backgroundRgb = 0xEEEEEE, colSpan = 2)),
                                        isHeader = true
                                    )
                                )
                            )
                        )
                    )
                ),
                layout = OfficeLayoutResolver.DEFAULT_WORD_A4,
                summary = summary
            )
            val wordFile = File(tempDir, "word.dat")
            assertTrue(DocumentCacheManager.saveParsedToFile(wordFile, wordDoc))
            assertEquals(wordDoc, DocumentCacheManager.loadParsedFromFile(wordFile))

            val slidesDoc = ParsedDocument.Slides(
                slides = listOf(
                    SlidePage(
                        slideNumber = 1,
                        title = "Deck",
                        bodyLines = listOf("Point A"),
                        notes = "Speaker cue",
                        blocks = listOf(WordBlock(text = "Deck", isBold = true)),
                        backgroundRgb = 0x0F172A
                    )
                ),
                layout = OfficeLayoutResolver.DEFAULT_SLIDE_16_9,
                summary = summary
            )
            val slidesFile = File(tempDir, "slides.dat")
            assertTrue(DocumentCacheManager.saveParsedToFile(slidesFile, slidesDoc))
            assertEquals(slidesDoc, DocumentCacheManager.loadParsedFromFile(slidesFile))

            val sheetDoc = ParsedDocument.Spreadsheet(
                workbook = ExcelWorkbook(
                    sheets = listOf(
                        ExcelSheet(
                            name = "Budget",
                            columnWidthsChars = mapOf(0 to 18f),
                            maxColumns = 2,
                            rows = listOf(
                                ExcelRow(
                                    rowNumber = 1,
                                    cells = listOf(ExcelCell(0, "Item", isBold = true, backgroundRgb = 0x16A34A)),
                                    isHeaderLikely = true
                                )
                            ),
                            embeddedBlocks = listOf(WordBlock(image = WordImage(imgBytes))),
                            layout = OfficeLayoutResolver.DEFAULT_EXCEL_A4_LANDSCAPE
                        )
                    ),
                    layout = OfficeLayoutResolver.DEFAULT_EXCEL_A4_LANDSCAPE
                ),
                layout = OfficeLayoutResolver.DEFAULT_EXCEL_A4_LANDSCAPE,
                summary = summary
            )
            val sheetFile = File(tempDir, "sheet.dat")
            assertTrue(DocumentCacheManager.saveParsedToFile(sheetFile, sheetDoc))
            assertEquals(sheetDoc, DocumentCacheManager.loadParsedFromFile(sheetFile))

            val textDoc = ParsedDocument.PlainText(
                fullText = "Line 1\nLine 2",
                pages = listOf(listOf("Line 1", "Line 2")),
                layout = OfficeLayoutResolver.DEFAULT_WORD_A4,
                summary = summary
            )
            val textFile = File(tempDir, "text.dat")
            assertTrue(DocumentCacheManager.saveParsedToFile(textFile, textDoc))
            assertEquals(textDoc, DocumentCacheManager.loadParsedFromFile(textFile))

            val recentsFile = File(tempDir, DocumentCacheManager.RECENTS_FILE_NAME)
            DocumentCacheManager.recordRecentIdToFile(recentsFile, "/docs/a.pdf", maxEntries = 3)
            DocumentCacheManager.recordRecentIdToFile(recentsFile, "/docs/b.docx", maxEntries = 3)
            DocumentCacheManager.recordRecentIdToFile(recentsFile, "/docs/c.xlsx", maxEntries = 3)
            DocumentCacheManager.recordRecentIdToFile(recentsFile, "/docs/a.pdf", maxEntries = 3)
            assertEquals(
                listOf("/docs/a.pdf", "/docs/c.xlsx", "/docs/b.docx"),
                DocumentCacheManager.loadRecentIdsFromFile(recentsFile, limit = 5)
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun homeUiState_keepsPullRefreshIndicatorFalseDuringBackgroundScan() {
        val backgroundScanState = HomeUiState(isScanning = true)
        assertTrue(backgroundScanState.isScanning)
        assertFalse(backgroundScanState.isPullRefreshing)
        assertFalse(backgroundScanState.isAccessGrantScanning)

        val accessGrantState = HomeUiState(isScanning = true, isAccessGrantScanning = true)
        assertTrue(accessGrantState.isAccessGrantScanning)
        assertFalse(accessGrantState.isPullRefreshing)

        val pullRefreshState = HomeUiState(isScanning = true, isPullRefreshing = true)
        assertTrue(pullRefreshState.isPullRefreshing)
    }

    @Test
    fun homeLoadingPolicy_waits5SecondsBeforeEmptyLogoAndShowsLoadedDocsImmediately() {
        assertEquals(5_000L, com.example.ui.screens.HomeLoadingPolicy.EMPTY_WAIT_TIMEOUT_MS)

        // If documents loaded, show documents immediately regardless of timer/scan state
        assertEquals(
            com.example.ui.screens.HomePageDisplayState.DOCUMENTS,
            com.example.ui.screens.HomeLoadingPolicy.resolvePageDisplayState(
                hasCategoryDocs = true,
                isSearching = false,
                isScanning = true,
                isAccessGrantScanning = false,
                isPullRefreshing = false,
                emptyWaitElapsed = false
            )
        )

        // If no documents loaded yet and 5s timer has not elapsed, show loading circle even if quick scan finished
        assertEquals(
            com.example.ui.screens.HomePageDisplayState.LOADING,
            com.example.ui.screens.HomeLoadingPolicy.resolvePageDisplayState(
                hasCategoryDocs = false,
                isSearching = false,
                isScanning = false,
                isAccessGrantScanning = false,
                isPullRefreshing = false,
                emptyWaitElapsed = false
            )
        )

        // After 5s wait completes with still no documents loaded, show empty "No documents found" logo
        assertEquals(
            com.example.ui.screens.HomePageDisplayState.EMPTY,
            com.example.ui.screens.HomeLoadingPolicy.resolvePageDisplayState(
                hasCategoryDocs = false,
                isSearching = false,
                isScanning = false,
                isAccessGrantScanning = false,
                isPullRefreshing = false,
                emptyWaitElapsed = true
            )
        )

        // Search query with no matches shows empty state immediately without blocking 5s
        assertEquals(
            com.example.ui.screens.HomePageDisplayState.EMPTY,
            com.example.ui.screens.HomeLoadingPolicy.resolvePageDisplayState(
                hasCategoryDocs = false,
                isSearching = true,
                isScanning = false,
                isAccessGrantScanning = false,
                isPullRefreshing = false,
                emptyWaitElapsed = false
            )
        )
    }

    @Test
    fun screenOrientationPolicy_togglesPortraitAndLandscapeAndFollowsSensor() {
        assertEquals(
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            ScreenOrientationPolicy.nextManualOrientation(isCurrentlyLandscape = false)
        )
        assertEquals(
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            ScreenOrientationPolicy.nextManualOrientation(isCurrentlyLandscape = true)
        )
        assertEquals(
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
            ScreenOrientationPolicy.resolveSensorFollowOrientation()
        )
    }

    @Test
    fun officeLayoutResolver_appliesPortraitAndLandscapeDocumentOrientation() {
        val portraitWord = OfficeLayoutResolver.DEFAULT_WORD_A4
        assertFalse(portraitWord.isLandscape)

        val autoWord = OfficeLayoutResolver.applyOrientation(portraitWord, DocumentViewOrientation.AUTO)
        assertEquals(portraitWord, autoWord)

        val landscapeWord = OfficeLayoutResolver.applyOrientation(portraitWord, DocumentViewOrientation.LANDSCAPE)
        assertTrue(landscapeWord.isLandscape)
        assertEquals(842f, landscapeWord.widthPt, 0.1f)
        assertEquals(595f, landscapeWord.heightPt, 0.1f)
        assertEquals("A4", landscapeWord.detectedPaperName)

        val backToPortrait = OfficeLayoutResolver.applyOrientation(landscapeWord, DocumentViewOrientation.PORTRAIT)
        assertFalse(backToPortrait.isLandscape)
        assertEquals(595f, backToPortrait.widthPt, 0.1f)
        assertEquals(842f, backToPortrait.heightPt, 0.1f)

        val slideLandscape = OfficeLayoutResolver.DEFAULT_SLIDE_16_9
        val slidePortrait = OfficeLayoutResolver.applyOrientation(slideLandscape, DocumentViewOrientation.PORTRAIT)
        assertFalse(slidePortrait.isLandscape)
        assertEquals(540f, slidePortrait.widthPt, 0.1f)
        assertEquals(960f, slidePortrait.heightPt, 0.1f)
    }

    @Test
    fun officeLayoutResolver_withA4DefaultForcesA4ForOriginalViewOfDocxXlsxPpt() {
        val letterWord = OfficeLayoutResolver.buildLayoutFromSizeAndMargins(
            rawWidthPt = 612f,
            rawHeightPt = 792f,
            leftPt = 36f,
            rightPt = 36f,
            topPt = 36f,
            bottomPt = 36f
        )
        val orgWordAuto = OfficeLayoutResolver.withA4Default(letterWord, DocumentViewOrientation.AUTO)
        assertEquals("A4", orgWordAuto.detectedPaperName)
        assertFalse(orgWordAuto.isLandscape)
        assertEquals(595f, orgWordAuto.widthPt, 0.1f)
        assertEquals(842f, orgWordAuto.heightPt, 0.1f)
        assertEquals(36f, orgWordAuto.marginLeftPt, 0.1f)

        val orgWordLandscape = OfficeLayoutResolver.withA4Default(letterWord, DocumentViewOrientation.LANDSCAPE)
        assertEquals("A4", orgWordLandscape.detectedPaperName)
        assertTrue(orgWordLandscape.isLandscape)
        assertEquals(842f, orgWordLandscape.widthPt, 0.1f)
        assertEquals(595f, orgWordLandscape.heightPt, 0.1f)

        val slide16x9 = OfficeLayoutResolver.DEFAULT_SLIDE_16_9
        val orgSlideAuto = OfficeLayoutResolver.withA4Default(slide16x9, DocumentViewOrientation.AUTO)
        assertEquals("A4", orgSlideAuto.detectedPaperName)
        assertTrue(orgSlideAuto.isLandscape)
        assertEquals(842f, orgSlideAuto.widthPt, 0.1f)
        assertEquals(595f, orgSlideAuto.heightPt, 0.1f)

        val orgSlidePortrait = OfficeLayoutResolver.withA4Default(slide16x9, DocumentViewOrientation.PORTRAIT)
        assertEquals("A4", orgSlidePortrait.detectedPaperName)
        assertFalse(orgSlidePortrait.isLandscape)
        assertEquals(595f, orgSlidePortrait.widthPt, 0.1f)
        assertEquals(842f, orgSlidePortrait.heightPt, 0.1f)

        val legalExcel = OfficeLayoutResolver.buildLayoutFromSizeAndMargins(
            rawWidthPt = 612f,
            rawHeightPt = 1008f,
            leftPt = 36f,
            rightPt = 36f,
            topPt = 36f,
            bottomPt = 36f
        )
        val orgExcelAuto = OfficeLayoutResolver.withA4Default(legalExcel, DocumentViewOrientation.AUTO)
        assertEquals("A4", orgExcelAuto.detectedPaperName)
        assertEquals(595f, orgExcelAuto.widthPt, 0.1f)
        assertEquals(842f, orgExcelAuto.heightPt, 0.1f)
    }

    @Test
    fun readerZoomMath_stepsAndClampsZoomAndPanBounds() {
        assertEquals(1.25f, com.example.ui.components.ReaderZoomMath.stepZoomIn(1.0f), 0.01f)
        assertEquals(1.50f, com.example.ui.components.ReaderZoomMath.stepZoomIn(1.25f), 0.01f)
        assertEquals(4.0f, com.example.ui.components.ReaderZoomMath.stepZoomIn(3.9f), 0.01f)
        assertEquals(1.0f, com.example.ui.components.ReaderZoomMath.stepZoomOut(1.25f), 0.01f)
        assertEquals(1.0f, com.example.ui.components.ReaderZoomMath.stepZoomOut(1.0f), 0.01f)

        // At 1x zoom offset is locked to zero
        val (zeroX, zeroY) = com.example.ui.components.ReaderZoomMath.clampOffset(120f, -80f, 1.0f, 1000f, 2000f)
        assertEquals(0f, zeroX, 0.01f)
        assertEquals(0f, zeroY, 0.01f)

        // At 2x zoom on 1000x2000 viewport, max pan is +/-500, +/-1000
        val (clampedX, clampedY) = com.example.ui.components.ReaderZoomMath.clampOffset(800f, -1500f, 2.0f, 1000f, 2000f)
        assertEquals(500f, clampedX, 0.01f)
        assertEquals(-1000f, clampedY, 0.01f)

        // Portrait A4 page in Landscape viewport fits full height without vertical cropping
        val (landW, landH) = com.example.ui.components.ReaderZoomMath.fitPageSize(
            maxWidth = 800f,
            maxHeight = 300f,
            aspectRatio = 0.707f
        )
        assertEquals(300f, landH, 0.01f)
        assertEquals(212.1f, landW, 0.5f)
        assertEquals(0.707f, landW / landH, 0.01f)

        // Portrait A4 page in Portrait viewport fits width without exceeding height
        val (portW, portH) = com.example.ui.components.ReaderZoomMath.fitPageSize(
            maxWidth = 390f,
            maxHeight = 760f,
            aspectRatio = 0.707f
        )
        assertEquals(390f, portW, 0.01f)
        assertEquals(551.6f, portH, 0.5f)

        // Pinch transform around off-center centroid moves offset toward opposite side and stays clamped
        val (pinchX, pinchY) = com.example.ui.components.ReaderZoomMath.pinchTransformOffset(
            currentOffsetX = 0f,
            currentOffsetY = 0f,
            currentScale = 1f,
            targetScale = 2f,
            centroidX = 650f,
            centroidY = 200f,
            panX = 0f,
            panY = 0f,
            viewportWidthPx = 800f,
            viewportHeightPx = 400f
        )
        assertEquals(-250f, pinchX, 0.5f)
        assertEquals(0f, pinchY, 0.5f)

        // Double-tap zoom stays centered even when rotated to landscape and tapped off-center
        val (dtX, dtY) = com.example.ui.components.ReaderZoomMath.doubleTapTargetOffset(
            tapX = 1850f,
            tapY = 720f,
            targetScale = 2.0f,
            viewportWidthPx = 2400f,
            viewportHeightPx = 1080f
        )
        assertEquals(0f, dtX, 0.01f)
        assertEquals(0f, dtY, 0.01f)

        // Double-tap-and-hold vertical drag: move down zooms in, move up zooms out
        val zoomedIn = com.example.ui.components.ReaderZoomMath.doubleTapDragScale(
            startScale = 1.0f,
            totalDeltaYPx = 180f,
            sensitivityPx = 180f
        )
        assertEquals(kotlin.math.E.toFloat(), zoomedIn, 0.01f)

        val zoomedOut = com.example.ui.components.ReaderZoomMath.doubleTapDragScale(
            startScale = 2.5f,
            totalDeltaYPx = -180f,
            sensitivityPx = 180f
        )
        assertEquals(1.0f, zoomedOut, 0.01f)

        val maxClamped = com.example.ui.components.ReaderZoomMath.doubleTapDragScale(
            startScale = 1.0f,
            totalDeltaYPx = 1000f,
            sensitivityPx = 180f
        )
        assertEquals(com.example.ui.components.ReaderZoomMath.MAX_SCALE, maxClamped, 0.01f)
    }

    @Test
    fun appSettings_resolvesPerTypeReaderMenusAndSavedOrientations() {
        val custom = AppSettings(
            selectedCategory = DocType.DOC,
            readerScreenOrientation = DocumentViewOrientation.LANDSCAPE,
            pdfPageViewMode = PageViewMode.CONTINUOUS,
            pdfViewOrientation = DocumentViewOrientation.LANDSCAPE,
            docxRenderFormat = OfficeRenderFormat.ORIGINAL,
            docxPageViewMode = PageViewMode.CONTINUOUS,
            docxViewOrientation = DocumentViewOrientation.PORTRAIT,
            docxOrgZoomScale = 1.75f,
            xlsxRenderFormat = OfficeRenderFormat.ORIGINAL,
            xlsxPageViewMode = PageViewMode.SINGLE_PAGE,
            xlsxViewOrientation = DocumentViewOrientation.LANDSCAPE,
            xlsxOrgZoomScale = 2.25f,
            pptRenderFormat = OfficeRenderFormat.PDF,
            pptPageViewMode = PageViewMode.CONTINUOUS,
            pptViewOrientation = DocumentViewOrientation.PORTRAIT,
            pptOrgZoomScale = 1.5f,
            textRenderFormat = OfficeRenderFormat.ORIGINAL,
            textPageViewMode = PageViewMode.CONTINUOUS,
            textViewOrientation = DocumentViewOrientation.LANDSCAPE,
            textOrgZoomScale = 2.0f
        )

        assertEquals(DocType.DOC, custom.selectedCategory)
        assertEquals(PageViewMode.CONTINUOUS, custom.pageViewModeFor(DocType.PDF))
        assertEquals(PageViewMode.CONTINUOUS, custom.pageViewModeFor(DocType.DOC))
        assertEquals(PageViewMode.SINGLE_PAGE, custom.pageViewModeFor(DocType.EXCEL))
        assertEquals(PageViewMode.CONTINUOUS, custom.pageViewModeFor(DocType.PPT))
        assertEquals(PageViewMode.CONTINUOUS, custom.pageViewModeFor(DocType.TEXT))

        assertEquals(DocumentViewOrientation.LANDSCAPE, custom.viewOrientationFor(DocType.PDF))
        assertEquals(DocumentViewOrientation.PORTRAIT, custom.viewOrientationFor(DocType.DOC))
        assertEquals(DocumentViewOrientation.LANDSCAPE, custom.viewOrientationFor(DocType.EXCEL))
        assertEquals(DocumentViewOrientation.PORTRAIT, custom.viewOrientationFor(DocType.PPT))
        assertEquals(DocumentViewOrientation.LANDSCAPE, custom.viewOrientationFor(DocType.TEXT))

        assertEquals(OfficeRenderFormat.PDF, custom.renderFormatFor(DocType.PDF))
        assertEquals(OfficeRenderFormat.ORIGINAL, custom.renderFormatFor(DocType.DOC))
        assertEquals(OfficeRenderFormat.ORIGINAL, custom.renderFormatFor(DocType.EXCEL))
        assertEquals(OfficeRenderFormat.PDF, custom.renderFormatFor(DocType.PPT))
        assertEquals(OfficeRenderFormat.ORIGINAL, custom.renderFormatFor(DocType.TEXT))

        assertEquals(1f, custom.orgZoomScaleFor(DocType.PDF), 0.01f)
        assertEquals(1.75f, custom.orgZoomScaleFor(DocType.DOC), 0.01f)
        assertEquals(2.25f, custom.orgZoomScaleFor(DocType.EXCEL), 0.01f)
        assertEquals(1.5f, custom.orgZoomScaleFor(DocType.PPT), 0.01f)
        assertEquals(2.0f, custom.orgZoomScaleFor(DocType.TEXT), 0.01f)

        assertEquals(
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            ScreenOrientationPolicy.resolveSavedReaderOrientation(
                savedOrientation = DocumentViewOrientation.LANDSCAPE,
                isSystemAutoRotateEnabled = false
            )
        )
        assertEquals(
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            ScreenOrientationPolicy.resolveSavedReaderOrientation(
                savedOrientation = DocumentViewOrientation.PORTRAIT,
                isSystemAutoRotateEnabled = false
            )
        )
        assertEquals(
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
            ScreenOrientationPolicy.resolveSavedReaderOrientation(
                savedOrientation = DocumentViewOrientation.LANDSCAPE,
                isSystemAutoRotateEnabled = true
            )
        )
    }

    @Test
    fun officeLayoutResolver_andParsers_autoDetectPortraitVsLandscapeFromDimensions() {
        // Direct dimension rule: small length & big height -> Portrait; small height & big length -> Landscape
        assertFalse(OfficeLayoutResolver.isLandscapeFromDimensions(lengthPt = 595f, heightPt = 842f))
        assertTrue(OfficeLayoutResolver.isLandscapeFromDimensions(lengthPt = 842f, heightPt = 595f))
        assertFalse(OfficeLayoutResolver.isLandscapeFromDimensions(lengthPt = 600f, heightPt = 600f))

        fun zipEntries(vararg files: Pair<String, String>): ByteArray = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                files.forEach { (name, content) ->
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(content.toByteArray())
                    zos.closeEntry()
                }
            }
            baos.toByteArray()
        }

        // 1. DOCX without w:orient attribute: length < height -> Portrait, length > height -> Landscape
        val docxPortraitXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:r><w:t>Portrait DOCX</w:t></w:r></w:p>
                <w:sectPr><w:pgSz w:w="11906" w:h="16838"/></w:sectPr>
              </w:body>
            </w:document>
        """.trimIndent()
        val docxPortrait = OoxmlDocumentParser.parseDocxWithLayout(zipEntries("word/document.xml" to docxPortraitXml))
        assertFalse(docxPortrait.layout.isLandscape)

        val docxLandscapeXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:r><w:t>Landscape DOCX</w:t></w:r></w:p>
                <w:sectPr><w:pgSz w:w="16838" w:h="11906"/></w:sectPr>
              </w:body>
            </w:document>
        """.trimIndent()
        val docxLandscape = OoxmlDocumentParser.parseDocxWithLayout(zipEntries("word/document.xml" to docxLandscapeXml))
        assertTrue(docxLandscape.layout.isLandscape)

        // 2. PPTX: cx < cy -> Portrait, cx > cy -> Landscape
        val slideXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>Deck Slide</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld>
            </p:sld>
        """.trimIndent()
        val presRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
            </Relationships>
        """.trimIndent()
        val pptPortraitXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst>
              <p:sldSz cx="6858000" cy="12192000"/>
            </p:presentation>
        """.trimIndent()
        val pptPortrait = OoxmlPresentationParser.parsePptxBytes(
            zipEntries(
                "ppt/presentation.xml" to pptPortraitXml,
                "ppt/_rels/presentation.xml.rels" to presRels,
                "ppt/slides/slide1.xml" to slideXml
            )
        )
        assertFalse(pptPortrait.layout.isLandscape)

        val pptLandscapeXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst>
              <p:sldSz cx="12192000" cy="6858000"/>
            </p:presentation>
        """.trimIndent()
        val pptLandscape = OoxmlPresentationParser.parsePptxBytes(
            zipEntries(
                "ppt/presentation.xml" to pptLandscapeXml,
                "ppt/_rels/presentation.xml.rels" to presRels,
                "ppt/slides/slide1.xml" to slideXml
            )
        )
        assertTrue(pptLandscape.layout.isLandscape)

        // 3. XLSX without explicit <pageSetup>: tall 5-col x 40-row sheet -> Portrait; wide 10-col x 5-row sheet -> Landscape
        val wbXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                      xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets>
            </workbook>
        """.trimIndent()
        val wbRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
            </Relationships>
        """.trimIndent()

        val tallRows = (1..40).joinToString("") { r ->
            """<row r="$r"><c r="A$r" t="inlineStr"><is><t>Row $r</t></is></c><c r="E$r"><v>$r</v></c></row>"""
        }
        val tallSheetXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>$tallRows</sheetData>
            </worksheet>
        """.trimIndent()
        val tallWorkbook = OoxmlWorkbookParser.parseXlsxBytes(
            zipEntries(
                "xl/workbook.xml" to wbXml,
                "xl/_rels/workbook.xml.rels" to wbRels,
                "xl/worksheets/sheet1.xml" to tallSheetXml
            )
        )
        assertFalse(tallWorkbook.layout.isLandscape)

        val wideCells = ('A'..'J').joinToString("") { c ->
            """<c r="${c}1" t="inlineStr"><is><t>Column $c Header</t></is></c>"""
        }
        val wideRows = (1..5).joinToString("") { r ->
            val rowCells = ('A'..'J').joinToString("") { c ->
                """<c r="$c$r" t="inlineStr"><is><t>Value $c$r</t></is></c>"""
            }
            """<row r="$r">$rowCells</row>"""
        }
        val wideSheetXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <cols><col min="1" max="10" width="16"/></cols>
              <sheetData>$wideRows</sheetData>
            </worksheet>
        """.trimIndent()
        val wideWorkbook = OoxmlWorkbookParser.parseXlsxBytes(
            zipEntries(
                "xl/workbook.xml" to wbXml,
                "xl/_rels/workbook.xml.rels" to wbRels,
                "xl/worksheets/sheet1.xml" to wideSheetXml
            )
        )
        assertTrue(wideWorkbook.layout.isLandscape)

        // 4. XLSX with explicit paperWidth / paperHeight dimensions (no orientation attribute)
        val explicitLandscapeSheet = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>Wide Paper</t></is></c></row></sheetData>
              <pageSetup paperWidth="297mm" paperHeight="210mm"/>
            </worksheet>
        """.trimIndent()
        val explicitLandscapeWb = OoxmlWorkbookParser.parseXlsxBytes(
            zipEntries(
                "xl/workbook.xml" to wbXml,
                "xl/_rels/workbook.xml.rels" to wbRels,
                "xl/worksheets/sheet1.xml" to explicitLandscapeSheet
            )
        )
        assertTrue(explicitLandscapeWb.layout.isLandscape)

        val explicitPortraitSheet = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>Tall Paper</t></is></c></row></sheetData>
              <pageSetup paperWidth="210mm" paperHeight="297mm"/>
            </worksheet>
        """.trimIndent()
        val explicitPortraitWb = OoxmlWorkbookParser.parseXlsxBytes(
            zipEntries(
                "xl/workbook.xml" to wbXml,
                "xl/_rels/workbook.xml.rels" to wbRels,
                "xl/worksheets/sheet1.xml" to explicitPortraitSheet
            )
        )
        assertFalse(explicitPortraitWb.layout.isLandscape)
    }

    @Test
    fun pdfRenderQualityPolicy_preservesNativeDimensionsAndDisplaySharpness() {
        // High-res scanned/exported PDF page keeps full native resolution without downscaling to display width
        val highResSize = PdfRenderQualityPolicy.resolveRenderSize(
            pageWidth = 2480,
            pageHeight = 3508,
            requestedDisplayWidthPx = 1080,
            needsRotate = false
        )
        assertEquals(2480 to 3508, highResSize)

        // Standard 72-dpi A4 vector PDF matches exact requested display pixels without artificial inflation
        val vectorA4Size = PdfRenderQualityPolicy.resolveRenderSize(
            pageWidth = 595,
            pageHeight = 842,
            requestedDisplayWidthPx = 1080,
            needsRotate = false
        )
        assertEquals(1080, vectorA4Size.first)
        assertEquals(1528, vectorA4Size.second)

        // Extreme dimensions are bounded proportionally to MAX_SAFE_TEXTURE_PX (4096) preserving aspect ratio
        val extremeSize = PdfRenderQualityPolicy.resolveRenderSize(
            pageWidth = 6000,
            pageHeight = 8000,
            requestedDisplayWidthPx = 1080,
            needsRotate = false
        )
        assertEquals(3072 to 4096, extremeSize)

        // Rotated page evaluates post-rotation width against display pixels and maps back to raw coordinates
        val rotatedSize = PdfRenderQualityPolicy.resolveRenderSize(
            pageWidth = 2480,
            pageHeight = 1754,
            requestedDisplayWidthPx = 1080,
            needsRotate = true
        )
        assertEquals(2480 to 1754, rotatedSize)
    }

    @Test
    fun systemBarContrastPolicy_picksDarkIconsForLightBarsAndLightIconsForDarkBars() {
        // Light backgrounds (white, surfaceContainerLow, light primaryContainer) -> dark system bar icons
        assertTrue(SystemBarContrastPolicy.shouldUseDarkIcons(backgroundLuminance = 0.96f))
        assertTrue(SystemBarContrastPolicy.shouldUseDarkIcons(backgroundLuminance = 0.80f))
        assertTrue(SystemBarContrastPolicy.shouldUseDarkIcons(backgroundLuminance = 0.50f))

        // Dark backgrounds (dark surface, dark primaryContainer, dark background) -> light system bar icons
        assertFalse(SystemBarContrastPolicy.shouldUseDarkIcons(backgroundLuminance = 0.49f))
        assertFalse(SystemBarContrastPolicy.shouldUseDarkIcons(backgroundLuminance = 0.12f))
        assertFalse(SystemBarContrastPolicy.shouldUseDarkIcons(backgroundLuminance = 0.02f))
    }

    @Test
    fun pdfBitmapCachePolicy_preservesLosslessOriginalQualityWithLowStorageAndRamSizing() {
        // Android 11+ (API 30+) uses compact WEBP_LOSSLESS; API 28-29 falls back to lossless PNG
        assertEquals(LosslessBitmapFormat.WEBP_LOSSLESS, PdfBitmapCachePolicy.selectLosslessFormat(30))
        assertEquals(LosslessBitmapFormat.WEBP_LOSSLESS, PdfBitmapCachePolicy.selectLosslessFormat(36))
        assertEquals(LosslessBitmapFormat.PNG, PdfBitmapCachePolicy.selectLosslessFormat(29))
        assertEquals(LosslessBitmapFormat.PNG, PdfBitmapCachePolicy.selectLosslessFormat(28))

        // Only landing page (Page 1 / index 0) is persisted to disk; interior pages stay fast in RAM LRU
        assertTrue(PdfBitmapCachePolicy.shouldPersistPageToDisk(0))
        assertFalse(PdfBitmapCachePolicy.shouldPersistPageToDisk(1))
        assertFalse(PdfBitmapCachePolicy.shouldPersistPageToDisk(12))
        assertFalse(PdfBitmapCachePolicy.shouldPersistPageToDisk(-1))

        // RAM cache scales dynamically between 32 MB and 96 MB so full-resolution pages fit in memory
        assertEquals(32 * 1024 * 1024, PdfBitmapCachePolicy.computeMemoryCacheBytes(128L * 1024L * 1024L))
        assertEquals(51 * 1024 * 1024, PdfBitmapCachePolicy.computeMemoryCacheBytes(255L * 1024L * 1024L))
        assertEquals(96 * 1024 * 1024, PdfBitmapCachePolicy.computeMemoryCacheBytes(512L * 1024L * 1024L))
    }

    @Test
    fun documentCacheManager_compressesParsedCacheLosslesslyForLowStorage() {
        val tempDir = Files.createTempDirectory("docview_gzip_cache").toFile()
        try {
            val largeText = buildString {
                repeat(400) { idx ->
                    append("Section $idx: Quarterly financial review and offline document cache verification line.\n")
                }
            }
            val lines = largeText.lines()
            val plainDoc = ParsedDocument.PlainText(
                fullText = largeText,
                pages = lines.chunked(42),
                layout = OfficeLayoutResolver.DEFAULT_WORD_A4,
                summary = OfficeContentSummary(
                    detectedPageSize = "A4",
                    detectedMargin = "Normal",
                    effectivePageSize = "A4",
                    effectiveMargin = "Normal",
                    isLandscape = false,
                    widthPt = 595f,
                    heightPt = 842f,
                    textCount = lines.size,
                    imageCount = 0,
                    chartCount = 0,
                    tableCount = 0,
                    unitCount = 10,
                    unitLabel = "Pages"
                )
            )
            val cacheFile = File(tempDir, "large_text.dat")
            assertTrue(DocumentCacheManager.saveParsedToFile(cacheFile, plainDoc))

            // GZIP-compressed binary cache must be dramatically smaller than the raw text payload
            val rawPayloadBytes = largeText.toByteArray(Charsets.UTF_8).size.toLong()
            assertTrue(
                "Expected compressed cache (${cacheFile.length()} B) < 15% of raw payload ($rawPayloadBytes B)",
                cacheFile.length() < (rawPayloadBytes * 15L) / 100L
            )

            // Lossless decompression must restore exact document content & layout
            assertEquals(plainDoc, DocumentCacheManager.loadParsedFromFile(cacheFile))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun appIcons_styledColorsAlwaysProvidesLightBackgroundAndDarkIcon() {
        val sampleAccents = listOf(
            androidx.compose.ui.graphics.Color(0xFFDC2626), // PDF Red
            androidx.compose.ui.graphics.Color(0xFF2563EB), // DOC Blue
            androidx.compose.ui.graphics.Color(0xFF16A34A), // Excel Green
            androidx.compose.ui.graphics.Color(0xFFEA580C), // PPT Orange
            androidx.compose.ui.graphics.Color(0xFF64748B), // Text Slate
            androidx.compose.ui.graphics.Color(0xFF00796B), // Classic Teal
            androidx.compose.ui.graphics.Color(0xFF93C5FD)  // Dark M3 light primary
        )
        sampleAccents.forEach { accent ->
            val styled = com.example.ui.components.AppIcons.styledColors(accent)
            assertTrue(
                "Expected light background for $accent, got luminance=${styled.background.luminance()}",
                styled.background.luminance() >= 0.70f
            )
            assertTrue(
                "Expected dark icon for $accent, got luminance=${styled.icon.luminance()}",
                styled.icon.luminance() <= 0.15f
            )
        }
    }

    @Test
    fun appMotionPolicy_returnsSmoothAndBouncySpecsWhenEnabledAndSnapWhenDisabled() {
        val enabledSmooth = AppMotionPolicy.smoothTween<Float>(animationsEnabled = true)
        assertTrue(enabledSmooth is TweenSpec<Float>)
        val enabledBouncy = AppMotionPolicy.bouncySpring<Float>(animationsEnabled = true)
        assertTrue(enabledBouncy is SpringSpec<Float>)
        assertTrue((enabledBouncy as SpringSpec<Float>).dampingRatio < 0.7f)

        assertTrue(AppMotionPolicy.smoothTween<Float>(animationsEnabled = false) is SnapSpec<Float>)
        assertTrue(AppMotionPolicy.smoothSpring<Float>(animationsEnabled = false) is SnapSpec<Float>)
        assertTrue(AppMotionPolicy.bouncySpring<Float>(animationsEnabled = false) is SnapSpec<Float>)
    }

    @Test
    fun queryProcessor_showsOnlyTxtFilesForTextCategoryOnHomeScreen() {
        val textDocs = listOf(
            fakeDoc("notes.txt", DocType.TEXT, 120L, 5000L),
            fakeDoc("README.TXT", DocType.TEXT, 220L, 4000L),
            fakeDoc("app.log", DocType.TEXT, 320L, 3000L),
            fakeDoc("readme.md", DocType.TEXT, 420L, 2000L),
            fakeDoc("data.csv", DocType.TEXT, 520L, 1000L),
            fakeDoc("config.json", DocType.TEXT, 620L, 900L),
            fakeDoc("settings.ini", DocType.TEXT, 720L, 800L),
            fakeDoc("rules.cfg", DocType.TEXT, 820L, 700L),
            fakeDoc("manual.pdf", DocType.PDF, 920L, 600L)
        )

        val grouped = DocumentQueryProcessor.groupByType(
            documents = textDocs,
            query = "",
            sortOption = SortOption.DATE_DESC,
            visibleTypes = DocType.entries.toSet()
        )
        assertEquals(listOf("notes.txt", "README.TXT"), grouped[DocType.TEXT]?.map { it.name })
        assertEquals(listOf("manual.pdf"), grouped[DocType.PDF]?.map { it.name })

        // Searching specifically for hidden text extensions still hides them from Home
        val searchHidden = DocumentQueryProcessor.filterAndSort(
            documents = textDocs,
            query = "config",
            sortOption = SortOption.NAME_ASC,
            visibleTypes = DocType.entries.toSet()
        )
        assertTrue(searchHidden.isEmpty())

        // If only non-.txt text files exist alongside PDF, TEXT pill is not marked populated
        val onlyNonTxtAndPdf = listOf(
            fakeDoc("app.log", DocType.TEXT, 320L, 3000L),
            fakeDoc("config.json", DocType.TEXT, 620L, 900L),
            fakeDoc("manual.pdf", DocType.PDF, 920L, 600L)
        )
        assertEquals(
            listOf(DocType.PDF),
            DocumentQueryProcessor.resolveHomePillTypes(onlyNonTxtAndPdf, DocType.entries.toSet())
        )
    }

    private fun buildMinimalOle2(streams: List<Pair<String, ByteArray>>): ByteArray {
        val sectorSize = 512
        val dataSectors = mutableListOf<ByteArray>()
        val fatEntries = mutableListOf<Int>()

        fun allocateChain(payload: ByteArray): Pair<Int, Int> {
            if (payload.isEmpty()) return -2 to 0
            val paddedSectors = ((payload.size + sectorSize - 1) / sectorSize).coerceAtLeast(1)
            val start = dataSectors.size
            for (i in 0 until paddedSectors) {
                val sec = ByteArray(sectorSize)
                val off = i * sectorSize
                val len = minOf(sectorSize, payload.size - off)
                if (len > 0) System.arraycopy(payload, off, sec, 0, len)
                dataSectors.add(sec)
                fatEntries.add(if (i == paddedSectors - 1) -2 else start + i + 1)
            }
            return start to payload.size
        }

        val dirEntryList = mutableListOf<Triple<String, Pair<Int, Int>, Int>>()
        dirEntryList.add(Triple("Root Entry", -2 to 0, 5))
        for ((name, data) in streams) {
            dirEntryList.add(Triple(name, allocateChain(data), 2))
        }

        val dirSectorCount = ((dirEntryList.size * 128) + sectorSize - 1) / sectorSize
        val dirBytes = ByteArray(dirSectorCount * sectorSize)
        val dirBuf = ByteBuffer.wrap(dirBytes).order(ByteOrder.LITTLE_ENDIAN)
        dirEntryList.forEachIndexed { idx, (name, loc, objType) ->
            val base = idx * 128
            val nameUtf16 = name.toByteArray(Charsets.UTF_16LE)
            System.arraycopy(nameUtf16, 0, dirBytes, base, minOf(nameUtf16.size, 62))
            dirBuf.putShort(base + 64, (minOf(nameUtf16.size, 62) + 2).toShort())
            dirBuf.put(base + 66, objType.toByte())
            dirBuf.putInt(base + 116, loc.first)
            dirBuf.putInt(base + 120, loc.second)
        }
        val (firstDirSector, _) = allocateChain(dirBytes)

        // Reserve 1 FAT sector (enough for up to 128 sectors)
        val fatSectorId = dataSectors.size
        val fatBytes = ByteArray(sectorSize)
        dataSectors.add(fatBytes)
        fatEntries.add(-3) // FATSECT
        val fatBuf = ByteBuffer.wrap(fatBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 128) {
            fatBuf.putInt(i * 4, if (i < fatEntries.size) fatEntries[i] else -1)
        }

        val out = ByteArray((1 + dataSectors.size) * sectorSize)
        val hdr = ByteBuffer.wrap(out, 0, sectorSize).order(ByteOrder.LITTLE_ENDIAN)
        byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
        ).copyInto(out, 0)
        hdr.putShort(24, 0x003E)
        hdr.putShort(26, 0x0003)
        hdr.putShort(28, 0xFFFE.toShort())
        hdr.putShort(30, 9)
        hdr.putShort(32, 6)
        hdr.putInt(44, 1) // fatSectorCount
        hdr.putInt(48, firstDirSector)
        hdr.putInt(56, 0) // disable miniStream cutoff so all streams use regular FAT
        hdr.putInt(60, -2) // no miniFAT
        hdr.putInt(68, -2) // no DIFAT
        for (i in 0 until 109) {
            hdr.putInt(76 + i * 4, if (i == 0) fatSectorId else -1)
        }
        dataSectors.forEachIndexed { idx, sec ->
            System.arraycopy(sec, 0, out, (idx + 1) * sectorSize, sectorSize)
        }
        return out
    }

    @Test
    fun legacyOfficeBinaryParser_parsesOle2DocXlsAndPptStreams() {
        // 1. Extended DocType mappings
        assertEquals(DocType.DOC, DocType.fromFileName("macro.docm"))
        assertEquals(DocType.DOC, DocType.fromFileName("template.dotx"))
        assertEquals(DocType.EXCEL, DocType.fromFileName("template.xlt"))
        assertEquals(DocType.PPT, DocType.fromFileName("deck.ppsx"))
        assertEquals(DocType.PPT, DocType.fromFileName("deck.pptm"))
        assertEquals(DocType.TEXT, DocType.fromFileName("table.tsv"))
        assertEquals(DocType.TEXT, DocType.fromFileName("config.yaml"))

        // 2. Real OLE2 .doc with FIB + 1Table Piece Table (compressed CP1252) + table cells
        val docText = "Quarterly Summary\rColA\u0007ColB\u0007\u0007Val1\u0007Val2\u0007\u0007End note.\r"
        val docTextBytes = docText.toByteArray(Charsets.ISO_8859_1)
        val wordStream = ByteArray(0x0800 + docTextBytes.size)
        val wordBuf = ByteBuffer.wrap(wordStream).order(ByteOrder.LITTLE_ENDIAN)
        wordBuf.putShort(0, 0xA5EC.toShort())
        wordBuf.putShort(0x000A, 0x0200) // fWhichTblStm = 1Table
        wordBuf.putInt(0x004C, docText.length) // ccpText
        wordBuf.putInt(0x01A2, 0) // fcClx
        val clxLen = 1 + 4 + 8 + 8 // clxt(1) + lcb(4) + 2*CP(8) + 1*Pcd(8)
        wordBuf.putInt(0x01A6, clxLen) // lcbClx
        System.arraycopy(docTextBytes, 0, wordStream, 0x0800, docTextBytes.size)

        val tableStream = ByteArray(clxLen)
        val tblBuf = ByteBuffer.wrap(tableStream).order(ByteOrder.LITTLE_ENDIAN)
        tableStream[0] = 0x02 // Pcdt
        tblBuf.putInt(1, 16) // lcb = 8 + 8
        tblBuf.putInt(5, 0) // CP[0]
        tblBuf.putInt(9, docText.length) // CP[1]
        tblBuf.putInt(13 + 2, (0x0800 * 2) or 0x40000000) // compressed fc

        val oleDoc = buildMinimalOle2(listOf("WordDocument" to wordStream, "1Table" to tableStream))
        val parsedDoc = LegacyOfficeBinaryParser.parseLegacyDocWithLayout(oleDoc, "report.doc")
        assertTrue(parsedDoc.blocks.any { it.text.contains("Quarterly Summary") })
        assertTrue(parsedDoc.blocks.any { it.tableRows.size == 2 && it.tableRows[0].cells[0].paragraphs[0].text == "ColA" })
        assertTrue(parsedDoc.blocks.any { it.text.contains("End note.") })

        // 3. Real OLE2 .xls BIFF8 with BOUNDSHEET + SST + LABELSST + RK integer
        val sheetName = "Sales"
        val sheetNameBytes = sheetName.toByteArray(Charsets.ISO_8859_1)
        val headerRec = ByteArray(8 + sheetNameBytes.size).apply {
            ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).putInt(0, 0) // patched below
            this[6] = sheetNameBytes.size.toByte()
            this[7] = 0
            System.arraycopy(sheetNameBytes, 0, this, 8, sheetNameBytes.size)
        }
        val sstStr = "Revenue".toByteArray(Charsets.ISO_8859_1)
        val sstPayload = ByteArray(8 + 3 + sstStr.size).apply {
            val b = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
            b.putInt(0, 1)
            b.putInt(4, 1)
            b.putShort(8, sstStr.size.toShort())
            this[10] = 0
            System.arraycopy(sstStr, 0, this, 11, sstStr.size)
        }
        fun biffRec(id: Int, payload: ByteArray): ByteArray {
            val out = ByteArray(4 + payload.size)
            val b = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            b.putShort(0, id.toShort())
            b.putShort(2, payload.size.toShort())
            System.arraycopy(payload, 0, out, 4, payload.size)
            return out
        }
        val wbGlobalsLen = (4 + headerRec.size) + (4 + sstPayload.size) + 4
        ByteBuffer.wrap(headerRec).order(ByteOrder.LITTLE_ENDIAN).putInt(0, wbGlobalsLen)
        val labelSstPayload = ByteArray(10).apply {
            val b = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
            b.putShort(0, 0)
            b.putShort(2, 0)
            b.putInt(6, 0)
        }
        val rkPayload = ByteArray(10).apply {
            val b = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
            b.putShort(0, 0)
            b.putShort(2, 1)
            b.putInt(6, (250 shl 2) or 0x02) // int 250
        }
        val wbStream = ByteArrayOutputStream().apply {
            write(biffRec(0x0085, headerRec))
            write(biffRec(0x00FC, sstPayload))
            write(biffRec(0x000A, ByteArray(0))) // globals EOF
            write(biffRec(0x00FD, labelSstPayload))
            write(biffRec(0x027E, rkPayload))
            write(biffRec(0x000A, ByteArray(0))) // sheet EOF
        }.toByteArray()
        val oleXls = buildMinimalOle2(listOf("Workbook" to wbStream))
        val parsedXls = LegacyOfficeBinaryParser.parseLegacyXls(oleXls, "budget.xls")
        assertEquals(1, parsedXls.sheets.size)
        assertEquals("Sales", parsedXls.sheets[0].name)
        assertEquals("Revenue", parsedXls.sheets[0].rows[0].cells[0].text)
        assertEquals("250", parsedXls.sheets[0].rows[0].cells[1].text)

        // 4. Real OLE2 .ppt with SlideListWithText + SlidePersistAtom + TextCharsAtom + Notes
        fun pptRec(verInst: Int, type: Int, body: ByteArray): ByteArray {
            val out = ByteArray(8 + body.size)
            val b = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            b.putShort(0, verInst.toShort())
            b.putShort(2, type.toShort())
            b.putInt(4, body.size)
            System.arraycopy(body, 0, out, 8, body.size)
            return out
        }
        val slidePersist = ByteArray(20)
        val slideTitleBytes = "Annual Roadmap".toByteArray(Charsets.UTF_16LE)
        val slideBodyBytes = "Launch mobile offline viewer".toByteArray(Charsets.UTF_16LE)
        val notesBytes = "Mention offline caching".toByteArray(Charsets.UTF_16LE)
        val slidesListBody = ByteArrayOutputStream().apply {
            write(pptRec(0x0000, 0x03F3, slidePersist))
            write(pptRec(0x0000, 0x0FA0, slideTitleBytes))
            write(pptRec(0x0000, 0x0FA0, slideBodyBytes))
        }.toByteArray()
        val notesListBody = ByteArrayOutputStream().apply {
            write(pptRec(0x0000, 0x03F3, slidePersist))
            write(pptRec(0x0000, 0x0FA0, notesBytes))
        }.toByteArray()
        val pptStream = ByteArrayOutputStream().apply {
            write(pptRec((0 shl 4) or 0x0F, 0x0FF0, slidesListBody))
            write(pptRec((2 shl 4) or 0x0F, 0x0FF0, notesListBody))
        }.toByteArray()
        val olePpt = buildMinimalOle2(listOf("PowerPoint Document" to pptStream))
        val parsedPpt = LegacyOfficeBinaryParser.parseLegacyPpt(olePpt)
        assertEquals(1, parsedPpt.slides.size)
        assertEquals("Annual Roadmap", parsedPpt.slides[0].title)
        assertEquals(listOf("Launch mobile offline viewer"), parsedPpt.slides[0].bodyLines)
        assertEquals("Mention offline caching", parsedPpt.slides[0].notes)

        // 5. HTML-backed .doc and .xls exports
        val htmlXls = "<html><body><table><tr><th>Item</th><th>Qty</th></tr><tr><td>Pen</td><td>12</td></tr></table></body></html>"
        val parsedHtmlXls = LegacyOfficeBinaryParser.parseLegacyXls(htmlXls.toByteArray(), "export.xls")
        assertEquals("Item", parsedHtmlXls.sheets[0].rows[0].cells[0].text)
        assertEquals("12", parsedHtmlXls.sheets[0].rows[1].cells[1].text)
    }

    @Test
    fun externalDocumentOpening_roundTripsNavIdsAndDetectsFormatsFromBytes() {
        // 1. Base64 URL-safe nav encoding never double-decodes %3A / %2F content URIs
        val safUriId = "content://com.android.externalstorage.documents/document/primary%3ADownload%2Fmy%20file%20%231.docx"
        val encoded = encodeNavDocId(safUriId)
        assertFalse(encoded.contains('/'))
        assertFalse(encoded.contains('+'))
        assertFalse(encoded.contains('%'))
        assertEquals(safUriId, decodeNavDocId(encoded))

        // 2. Office & text/* MIME aliases
        assertEquals(DocType.DOC, DocType.fromMimeType("application/x-msword"))
        assertEquals(DocType.DOC, DocType.fromMimeType("application/wps-office.docx"))
        assertEquals(DocType.EXCEL, DocType.fromMimeType("application/msexcel"))
        assertEquals(DocType.EXCEL, DocType.fromMimeType("application/vnd.ms-excel.sheet.macroEnabled.12"))
        assertEquals(DocType.PPT, DocType.fromMimeType("application/x-mspowerpoint"))
        assertEquals(DocType.PPT, DocType.fromMimeType("application/wps-office.pptx"))
        assertEquals(DocType.TEXT, DocType.fromMimeType("text/x-log"))
        assertEquals(DocType.TEXT, DocType.fromMimeType("text/x-markdown"))

        // 3. Magic-byte detection for extensionless / octet-stream external URIs
        assertEquals(
            DocType.PDF to "pdf",
            DocumentScanner.detectDocTypeFromBytes("%PDF-1.7\n...".toByteArray(), "12345", "application/octet-stream")
        )
        assertEquals(
            DocType.DOC to "rtf",
            DocumentScanner.detectDocTypeFromBytes("{\\rtf1\\ansi Hello}".toByteArray(), "attachment", "text/plain")
        )

        fun zipWithEntry(entryName: String): ByteArray = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry(entryName))
                zos.write("<root/>".toByteArray())
                zos.closeEntry()
            }
            baos.toByteArray()
        }

        assertEquals(
            DocType.DOC to "docx",
            DocumentScanner.detectDocTypeFromBytes(zipWithEntry("word/document.xml"), "file", "application/octet-stream")
        )
        assertEquals(
            DocType.EXCEL to "xlsx",
            DocumentScanner.detectDocTypeFromBytes(zipWithEntry("xl/workbook.xml"), "file", "application/octet-stream")
        )
        assertEquals(
            DocType.PPT to "pptx",
            DocumentScanner.detectDocTypeFromBytes(zipWithEntry("ppt/presentation.xml"), "file", "application/octet-stream")
        )

        val oleDoc = buildMinimalOle2(listOf("WordDocument" to ByteArray(64)))
        val oleXls = buildMinimalOle2(listOf("Workbook" to ByteArray(64)))
        val olePpt = buildMinimalOle2(listOf("PowerPoint Document" to ByteArray(64)))
        assertEquals(
            DocType.DOC to "doc",
            DocumentScanner.detectDocTypeFromBytes(oleDoc, "document", "application/octet-stream")
        )
        assertEquals(
            DocType.EXCEL to "xls",
            DocumentScanner.detectDocTypeFromBytes(oleXls, "document", "application/octet-stream")
        )
        assertEquals(
            DocType.PPT to "ppt",
            DocumentScanner.detectDocTypeFromBytes(olePpt, "document", "application/octet-stream")
        )

        assertEquals(
            DocType.TEXT to "txt",
            DocumentScanner.detectDocTypeFromBytes("Meeting notes line 1\nLine 2".toByteArray(), "notes", "application/octet-stream")
        )
        assertNull(
            DocumentScanner.detectDocTypeFromBytes(byteArrayOf(0x00, 0x01, 0x02, 0x03, 0x00), "blob.bin", "application/octet-stream")
        )
    }

    @Test
    fun pdfTextStreamExtractor_readsUncompressedFlateAndToUnicodeCmapPdfs() {
        fun deflate(raw: ByteArray): ByteArray {
            val deflater = Deflater()
            deflater.setInput(raw)
            deflater.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n > 0) out.write(buf, 0, n)
            }
            deflater.end()
            return out.toByteArray()
        }

        val page0Content = """
            BT
            /F1 12 Tf
            72 720 Td
            (Hello World) Tj
            0 -18 Td
            [(Second) -200 (Line)] TJ
            ET
        """.trimIndent().toByteArray(Charsets.ISO_8859_1)

        val page1StreamRaw = "BT\n/F2 12 Tf\n72 700 Td\n<000100020003> Tj\n0 -16 Td\n<001000110012> Tj\nET".toByteArray(Charsets.ISO_8859_1)
        val page1Compressed = deflate(page1StreamRaw)
        val cmapText = """
            beginbfchar
            <0001> <0041>
            <0002> <0042>
            <0003> <0043>
            endbfchar
            beginbfrange
            <0010> <0012> <0031>
            endbfrange
        """.trimIndent().toByteArray(Charsets.ISO_8859_1)

        val pdfOut = ByteArrayOutputStream()
        fun writeAscii(s: String) = pdfOut.write(s.toByteArray(Charsets.ISO_8859_1))

        writeAscii("%PDF-1.5\n")
        writeAscii("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        writeAscii("2 0 obj\n<< /Type /Pages /Kids [3 0 R 5 0 R] /Count 2 >>\nendobj\n")
        writeAscii("3 0 obj\n<< /Type /Page /Parent 2 0 R /Contents 4 0 R >>\nendobj\n")
        writeAscii("4 0 obj\n<< /Length ${page0Content.size} >>\nstream\n")
        pdfOut.write(page0Content)
        writeAscii("\nendstream\nendobj\n")
        writeAscii("5 0 obj\n<< /Type /Page /Parent 2 0 R /Resources << /Font << /F2 7 0 R >> >> /Contents 6 0 R >>\nendobj\n")
        writeAscii("6 0 obj\n<< /Filter /FlateDecode /Length ${page1Compressed.size} >>\nstream\n")
        pdfOut.write(page1Compressed)
        writeAscii("\nendstream\nendobj\n")
        writeAscii("7 0 obj\n<< /Type /Font /Subtype /Type0 /ToUnicode 8 0 R >>\nendobj\n")
        writeAscii("8 0 obj\n<< /Length ${cmapText.size} >>\nstream\n")
        pdfOut.write(cmapText)
        writeAscii("\nendstream\nendobj\n")
        writeAscii("trailer\n<< /Root 1 0 R >>\n%%EOF\n")

        val pdfBytes = pdfOut.toByteArray()
        val p0 = PdfTextStreamExtractor.extractPageText(pdfBytes, 0)
        assertTrue(p0.contains("Hello World"))
        assertTrue(p0.contains("Second Line"))

        val p1 = PdfTextStreamExtractor.extractPageText(pdfBytes, 1)
        assertTrue(p1.contains("ABC"))
        assertTrue(p1.contains("123"))

        assertEquals(2, PdfTextStreamExtractor.extractAllPagesText(pdfBytes).size)
    }

    @Test
    fun spatialTextSelectionMath_sortsSplitsAndMergesHighlights() {
        val raw = listOf(
            // Deliberately out of order & slight baseline jitter within line 0
            "World" to NormalizedRect(0.32f, 0.103f, 0.45f, 0.133f),
            "Hello" to NormalizedRect(0.10f, 0.100f, 0.28f, 0.130f),
            // Multi-word phrase on line 1 that should split cleanly into individual words
            "Monthly Budget Report" to NormalizedRect(0.10f, 0.22f, 0.65f, 0.25f)
        )
        val tokens = SpatialTextSelectionMath.normalizeAndSortTokens(raw)
        assertEquals(listOf("Hello", "World", "Monthly", "Budget", "Report"), tokens.map { it.text })
        assertEquals(0, tokens[0].lineIndex)
        assertEquals(0, tokens[1].lineIndex)
        assertEquals(1, tokens[2].lineIndex)
        assertEquals(1, tokens[4].lineIndex)

        // Direct hit and line-weighted nearest selection
        assertEquals(0, SpatialTextSelectionMath.findNearestTokenIndex(tokens, 0.18f, 0.115f))
        assertEquals(1, SpatialTextSelectionMath.findNearestTokenIndex(tokens, 0.85f, 0.118f))

        // Selection handles reversed or ordered produce identical text and merged per-line bands
        assertEquals(
            "World\nMonthly Budget",
            SpatialTextSelectionMath.extractSelectedText(tokens, 3, 1)
        )
        val highlights = SpatialTextSelectionMath.computeSelectionHighlightRects(tokens, 0, 4)
        assertEquals(2, highlights.size)
        assertTrue(highlights[0].left <= 0.101f && highlights[0].right >= 0.449f)
        assertTrue(highlights[1].left <= 0.101f && highlights[1].right >= 0.649f)

        // 90° clockwise rotation preserves valid normalized coordinates
        val rotated = NormalizedRect(0.1f, 0.2f, 0.3f, 0.5f).rotateClockwise90()
        assertEquals(0.5f, rotated.left, 0.001f)
        assertEquals(0.1f, rotated.top, 0.001f)
        assertEquals(0.8f, rotated.right, 0.001f)
        assertEquals(0.3f, rotated.bottom, 0.001f)

        // Plain-text fallback tokenization
        val synth = SpatialTextSelectionMath.synthesizeTokensFromPlainText("Alpha Beta\nGamma")
        assertEquals(listOf("Alpha", "Beta", "Gamma"), synth.map { it.text })
        assertEquals("Alpha Beta\nGamma", SpatialTextSelectionMath.extractSelectedText(synth, 0, synth.lastIndex))
    }

    @Test
    fun pdfPageTextReader_resolvesHybridPhotoImageAndVectorPdfModes() {
        val ocrWords = listOf(
            "Scanned" to NormalizedRect(0.10f, 0.15f, 0.28f, 0.19f),
            "Invoice" to NormalizedRect(0.30f, 0.15f, 0.45f, 0.19f)
        )

        // 1. Photo / Image PDF (OCR only, no vector text)
        val photoPdf = PdfPageTextReader.resolvePageTextResult(
            pageIndex = 0,
            ocrBoxes = ocrWords,
            vectorEntries = emptyList(),
            vectorStreamText = ""
        )
        assertEquals(PageTextSource.OCR_IMAGE_PDF, photoPdf.source)
        assertEquals("Scanned Invoice", photoPdf.fullText)
        assertEquals(2, photoPdf.tokens.size)

        // 2. Hybrid Text + OCR PDF
        val hybridPdf = PdfPageTextReader.resolvePageTextResult(
            pageIndex = 0,
            ocrBoxes = ocrWords,
            vectorEntries = emptyList(),
            vectorStreamText = "Scanned Invoice"
        )
        assertEquals(PageTextSource.HYBRID_VECTOR_AND_OCR, hybridPdf.source)
        assertEquals("Scanned Invoice", hybridPdf.fullText)

        // 3. Vector-only fallback when OCR yields nothing
        val vectorOnly = PdfPageTextReader.resolvePageTextResult(
            pageIndex = 1,
            ocrBoxes = emptyList(),
            vectorEntries = emptyList(),
            vectorStreamText = "Vector Clause One\nVector Clause Two"
        )
        assertEquals(PageTextSource.NATIVE_VECTOR_PDF, vectorOnly.source)
        assertEquals(6, vectorOnly.tokens.size)
        assertEquals("Vector Clause One\nVector Clause Two", vectorOnly.fullText)

        // 4. Empty blank page
        val emptyPage = PdfPageTextReader.resolvePageTextResult(2, emptyList(), emptyList(), "")
        assertTrue(emptyPage.isEmpty)
    }

    @Test
    fun documentTextExtractor_extractsWordSlideExcelAndPlainText() {
        val wordPage = WordPage(
            pageNumber = 1,
            blocks = listOf(
                WordBlock(text = "Project Brief", isHeading = true),
                WordBlock(
                    text = "Offline point",
                    isBullet = true,
                    bulletPrefix = "• ",
                    runs = listOf(WordRun("Offline "), WordRun("reader"))
                ),
                WordBlock(
                    tableRows = listOf(
                        WordTableRow(
                            cells = listOf(
                                WordTableCell(paragraphs = listOf(WordBlock(text = "Metric"))),
                                WordTableCell(paragraphs = listOf(WordBlock(text = "Value")))
                            )
                        ),
                        WordTableRow(
                            cells = listOf(
                                WordTableCell(paragraphs = listOf(WordBlock(text = "Pages"))),
                                WordTableCell(paragraphs = listOf(WordBlock(text = "24")))
                            )
                        )
                    )
                )
            )
        )
        val wordText = DocumentTextExtractor.extractWordPageText(wordPage)
        assertEquals("Project Brief\n• Offline reader\nMetric\tValue\nPages\t24", wordText)

        val slide = SlidePage(
            slideNumber = 1,
            title = "Q4 Goals",
            bodyLines = listOf("Zero network calls", "Fast PDF selection"),
            notes = "Demo offline OCR"
        )
        val slideText = DocumentTextExtractor.extractSlideText(slide, includeNotes = true)
        assertTrue(slideText.contains("Q4 Goals"))
        assertTrue(slideText.contains("Fast PDF selection"))
        assertTrue(slideText.contains("Speaker Notes: Demo offline OCR"))
        assertFalse(DocumentTextExtractor.extractSlideText(slide, includeNotes = false).contains("Speaker Notes"))

        val sheet = ExcelSheet(
            name = "Summary",
            rows = listOf(
                ExcelRow(
                    rowNumber = 1,
                    cells = listOf(
                        ExcelCell(colIndex = 2, text = "Total"),
                        ExcelCell(colIndex = 0, text = "Item")
                    )
                ),
                ExcelRow(
                    rowNumber = 2,
                    cells = listOf(
                        ExcelCell(colIndex = 0, text = "Paper"),
                        ExcelCell(colIndex = 2, text = "100")
                    )
                )
            )
        )
        assertEquals("Item\tTotal\nPaper\t100", DocumentTextExtractor.extractExcelSheetText(sheet))
        assertEquals("Line 1\nLine 2", DocumentTextExtractor.extractPlainTextPage(listOf("Line 1", "Line 2")))
    }

    @Test
    fun pdfDecryptor_unlocksRc4Aes128Aes256UserOwnerAndSilentPermissionPdfs() {
        val pdfPadding = byteArrayOf(
            0x28, 0xBF.toByte(), 0x4E, 0x5E, 0x4E, 0x75, 0x8A.toByte(), 0x41,
            0x64, 0x00, 0x4E, 0x56, 0xFF.toByte(), 0xFA.toByte(), 0x01, 0x08,
            0x2E, 0x2E, 0x00, 0xB6.toByte(), 0xD0.toByte(), 0x68, 0x3E, 0x80.toByte(),
            0x2F, 0x0C, 0xA9.toByte(), 0xFE.toByte(), 0x64, 0x53, 0x69, 0x7A
        )
        fun padPw(pw: String): ByteArray {
            val raw = pw.toByteArray(Charsets.ISO_8859_1)
            val out = ByteArray(32)
            val n = minOf(raw.size, 32)
            System.arraycopy(raw, 0, out, 0, n)
            if (n < 32) System.arraycopy(pdfPadding, 0, out, n, 32 - n)
            return out
        }
        fun toHex(bytes: ByteArray): String =
            "<" + bytes.joinToString("") { "%02X".format(it.toInt() and 0xFF) } + ">"
        fun deriveObjKey(fileKey: ByteArray, objNum: Int, isAes: Boolean): ByteArray {
            val md5 = MessageDigest.getInstance("MD5")
            md5.update(fileKey)
            md5.update(byteArrayOf(
                (objNum and 0xFF).toByte(),
                ((objNum shr 8) and 0xFF).toByte(),
                0, 0, 0
            ))
            if (isAes) md5.update(byteArrayOf(0x73, 0x41, 0x6C, 0x54))
            return md5.digest().copyOf(minOf(fileKey.size + 5, 16))
        }
        fun encryptAesCbcIv(key: ByteArray, iv: ByteArray, plain: ByteArray): ByteArray {
            val padLen = 16 - (plain.size % 16)
            val padded = plain.copyOf(plain.size + padLen)
            for (i in plain.size until padded.size) padded[i] = padLen.toByte()
            val cipher = Cipher.getInstance("AES/CBC/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            return iv + cipher.doFinal(padded)
        }
        fun buildPdfWithR3OrR4(
            lineText: String,
            userPw: String,
            ownerPw: String,
            r: Int,
            useAes: Boolean
        ): ByteArray {
            val fileId0 = ByteArray(16) { (it + 1).toByte() }
            val pFlags = -4
            val keyLen = 16
            val md5 = MessageDigest.getInstance("MD5")
            md5.update(padPw(ownerPw))
            var oKey = md5.digest()
            repeat(50) {
                md5.reset(); md5.update(oKey, 0, keyLen); oKey = md5.digest()
            }
            var oVal = PdfDecryptor.rc4(oKey.copyOf(keyLen), padPw(userPw))
            for (i in 1..19) {
                val mod = ByteArray(keyLen) { idx -> (oKey[idx].toInt() xor i).toByte() }
                oVal = PdfDecryptor.rc4(mod, oVal)
            }
            md5.reset()
            md5.update(padPw(userPw))
            md5.update(oVal)
            md5.update(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(pFlags).array())
            md5.update(fileId0)
            var fileKey = md5.digest()
            repeat(50) {
                md5.reset(); md5.update(fileKey, 0, keyLen); fileKey = md5.digest()
            }
            fileKey = fileKey.copyOf(keyLen)
            md5.reset(); md5.update(pdfPadding); md5.update(fileId0)
            var uVal = PdfDecryptor.rc4(fileKey, md5.digest())
            for (i in 1..19) {
                val mod = ByteArray(keyLen) { idx -> (fileKey[idx].toInt() xor i).toByte() }
                uVal = PdfDecryptor.rc4(mod, uVal)
            }
            uVal = uVal + ByteArray(16)

            val contentPlain = "BT\n/F1 12 Tf\n72 720 Td\n($lineText) Tj\nET"
                .toByteArray(Charsets.ISO_8859_1)
            val encStream = if (useAes) {
                encryptAesCbcIv(
                    deriveObjKey(fileKey, 4, true),
                    ByteArray(16) { 0x11 },
                    contentPlain
                )
            } else {
                PdfDecryptor.rc4(deriveObjKey(fileKey, 4, false), contentPlain)
            }
            val encryptDict = if (r == 4 && useAes) {
                "<< /Filter /Standard /V 4 /R 4 /Length 128 /P $pFlags " +
                    "/CF << /StdCF << /CFM /AESV2 /Length 16 >> >> " +
                    "/StmF /StdCF /StrF /StdCF /O ${toHex(oVal)} /U ${toHex(uVal)} >>"
            } else {
                "<< /Filter /Standard /V 2 /R 3 /Length 128 /P $pFlags " +
                    "/O ${toHex(oVal)} /U ${toHex(uVal)} >>"
            }
            val out = ByteArrayOutputStream()
            fun w(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))
            w("%PDF-1.6\n")
            w("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
            w("2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n")
            w("3 0 obj\n<< /Type /Page /Parent 2 0 R /Contents 4 0 R >>\nendobj\n")
            w("4 0 obj\n<< /Length ${encStream.size} >>\nstream\n")
            out.write(encStream)
            w("\nendstream\nendobj\n")
            w("5 0 obj\n$encryptDict\nendobj\n")
            w("trailer\n<< /Root 1 0 R /Encrypt 5 0 R /ID [${toHex(fileId0)} ${toHex(fileId0)}] >>\n%%EOF\n")
            return out.toByteArray()
        }

        // 1. R=3 RC4-128: prompt when null, reject wrong password, accept both User & Owner passwords
        val rc4Pdf = buildPdfWithR3OrR4("Secret RC4 PDF Line", "user123", "owner456", r = 3, useAes = false)
        assertTrue(PdfDecryptor.isPdfEncrypted(rc4Pdf))
        assertTrue(PdfDecryptor.decrypt(rc4Pdf, null) is PdfDecryptResult.PasswordRequired)
        assertTrue(PdfDecryptor.decrypt(rc4Pdf, "wrong") is PdfDecryptResult.IncorrectPassword)
        val rc4User = PdfDecryptor.decrypt(rc4Pdf, "user123") as PdfDecryptResult.Decrypted
        assertTrue(PdfTextStreamExtractor.extractPageText(rc4User.bytes, 0).contains("Secret RC4 PDF Line"))
        assertFalse(PdfDecryptor.isPdfEncrypted(rc4User.bytes))
        val rc4Owner = PdfDecryptor.decrypt(rc4Pdf, "owner456") as PdfDecryptResult.Decrypted
        assertTrue(PdfTextStreamExtractor.extractPageText(rc4Owner.bytes, 0).contains("Secret RC4 PDF Line"))

        // 2. Owner-only permission-locked PDF (empty user password "") unlocks silently with password = null
        val ownerOnlyPdf = buildPdfWithR3OrR4("Permission Locked Text", "", "admin999", r = 3, useAes = false)
        val silentUnlock = PdfDecryptor.decrypt(ownerOnlyPdf, null) as PdfDecryptResult.Decrypted
        assertTrue(PdfTextStreamExtractor.extractPageText(silentUnlock.bytes, 0).contains("Permission Locked Text"))

        // 3. R=4 AES-128-CBC (/AESV2)
        val aes128Pdf = buildPdfWithR3OrR4("AES128 Protected Body", "aesPass", "aesOwner", r = 4, useAes = true)
        assertTrue(PdfDecryptor.decrypt(aes128Pdf, null) is PdfDecryptResult.PasswordRequired)
        assertTrue(PdfDecryptor.decrypt(aes128Pdf, "bad") is PdfDecryptResult.IncorrectPassword)
        val aes128Dec = PdfDecryptor.decrypt(aes128Pdf, "aesPass") as PdfDecryptResult.Decrypted
        assertTrue(PdfTextStreamExtractor.extractPageText(aes128Dec.bytes, 0).contains("AES128 Protected Body"))

        // 4. R=6 AES-256-CBC (ISO 32000-2 Algorithm 2.B /AESV3)
        fun r6Hash(pwBytes: ByteArray, salt8: ByteArray, userKey48: ByteArray): ByteArray {
            val sha256 = MessageDigest.getInstance("SHA-256")
            sha256.update(pwBytes); sha256.update(salt8)
            if (userKey48.isNotEmpty()) sha256.update(userKey48)
            var k = sha256.digest()
            var round = 0
            while (true) {
                val blockLen = pwBytes.size + k.size + userKey48.size
                val k1 = ByteArray(blockLen * 64)
                var off = 0
                repeat(64) {
                    System.arraycopy(pwBytes, 0, k1, off, pwBytes.size); off += pwBytes.size
                    System.arraycopy(k, 0, k1, off, k.size); off += k.size
                    if (userKey48.isNotEmpty()) {
                        System.arraycopy(userKey48, 0, k1, off, userKey48.size); off += userKey48.size
                    }
                }
                val c = Cipher.getInstance("AES/CBC/NoPadding")
                c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(k.copyOfRange(0, 16), "AES"), IvParameterSpec(k.copyOfRange(16, 32)))
                val e = c.doFinal(k1)
                val mod3 = BigInteger(1, e.copyOfRange(0, 16)).mod(BigInteger.valueOf(3)).toInt()
                val alg = when (mod3) { 0 -> "SHA-256"; 1 -> "SHA-384"; else -> "SHA-512" }
                k = MessageDigest.getInstance(alg).digest(e)
                round++
                val lastByte = e[e.lastIndex].toInt() and 0xFF
                if (round >= 64 && lastByte <= round - 32) break
            }
            return k.copyOf(32)
        }
        val fileKey256 = ByteArray(32) { (it * 7 + 3).toByte() }
        val uPwBytes = "R6Secret!".toByteArray(Charsets.UTF_8)
        val oPwBytes = "R6Owner!".toByteArray(Charsets.UTF_8)
        val uValSalt = ByteArray(8) { 0x21 }
        val uKeySalt = ByteArray(8) { 0x22 }
        val uHash = r6Hash(uPwBytes, uValSalt, ByteArray(0))
        val uFull48 = uHash + uValSalt + uKeySalt
        val ueWrapKey = r6Hash(uPwBytes, uKeySalt, ByteArray(0))
        val cWrap = Cipher.getInstance("AES/CBC/NoPadding")
        cWrap.init(Cipher.ENCRYPT_MODE, SecretKeySpec(ueWrapKey, "AES"), IvParameterSpec(ByteArray(16)))
        val ue = cWrap.doFinal(fileKey256)

        val oValSalt = ByteArray(8) { 0x31 }
        val oKeySalt = ByteArray(8) { 0x32 }
        val oHash = r6Hash(oPwBytes, oValSalt, uFull48)
        val oFull48 = oHash + oValSalt + oKeySalt
        val oeWrapKey = r6Hash(oPwBytes, oKeySalt, uFull48)
        cWrap.init(Cipher.ENCRYPT_MODE, SecretKeySpec(oeWrapKey, "AES"), IvParameterSpec(ByteArray(16)))
        val oe = cWrap.doFinal(fileKey256)

        val r6StreamPlain = "BT\n/F1 12 Tf\n72 720 Td\n(AES256 R6 Hello) Tj\nET".toByteArray(Charsets.ISO_8859_1)
        val r6StreamEnc = encryptAesCbcIv(fileKey256, ByteArray(16) { 0x44 }, r6StreamPlain)
        val r6Pdf = ByteArrayOutputStream().apply {
            fun w(s: String) = write(s.toByteArray(Charsets.ISO_8859_1))
            w("%PDF-1.7\n")
            w("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
            w("2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n")
            w("3 0 obj\n<< /Type /Page /Parent 2 0 R /Contents 4 0 R >>\nendobj\n")
            w("4 0 obj\n<< /Length ${r6StreamEnc.size} >>\nstream\n")
            write(r6StreamEnc)
            w("\nendstream\nendobj\n")
            w("5 0 obj\n<< /Filter /Standard /V 5 /R 6 /Length 256 /P -4 /CF << /StdCF << /CFM /AESV3 /Length 32 >> >> /StmF /StdCF /StrF /StdCF /O ${toHex(oFull48)} /U ${toHex(uFull48)} /OE ${toHex(oe)} /UE ${toHex(ue)} >>\nendobj\n")
            w("trailer\n<< /Root 1 0 R /Encrypt 5 0 R >>\n%%EOF\n")
        }.toByteArray()

        assertTrue(PdfDecryptor.decrypt(r6Pdf, null) is PdfDecryptResult.PasswordRequired)
        assertTrue(PdfDecryptor.decrypt(r6Pdf, "wrongR6") is PdfDecryptResult.IncorrectPassword)
        val r6DecUser = PdfDecryptor.decrypt(r6Pdf, "R6Secret!") as PdfDecryptResult.Decrypted
        assertTrue(PdfTextStreamExtractor.extractPageText(r6DecUser.bytes, 0).contains("AES256 R6 Hello"))
        val r6DecOwner = PdfDecryptor.decrypt(r6Pdf, "R6Owner!") as PdfDecryptResult.Decrypted
        assertTrue(PdfTextStreamExtractor.extractPageText(r6DecOwner.bytes, 0).contains("AES256 R6 Hello"))
    }

    @Test
    fun officeDecryptor_unlocksAgileStandardOoxmlAndLegacyEncryptedFiles() {
        fun resizeBlock(bytes: ByteArray, targetLen: Int): ByteArray {
            if (bytes.size == targetLen) return bytes
            if (bytes.size > targetLen) return bytes.copyOf(targetLen)
            return bytes.copyOf(targetLen).also {
                for (i in bytes.size until targetLen) it[i] = 0x36.toByte()
            }
        }

        // 1. MS-OFFCRYPTO Agile Encryption (.docx with AES-256-CBC + SHA-512)
        val docxBytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("word/document.xml"))
                zos.write(
                    """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                      <w:body><w:p><w:r><w:t>Agile Encrypted DOCX Content</w:t></w:r></w:p></w:body>
                    </w:document>
                    """.trimIndent().toByteArray(Charsets.UTF_8)
                )
                zos.closeEntry()
            }
            baos.toByteArray()
        }

        val agilePassword = "SecretPass!"
        val keySalt = ByteArray(16) { (it + 10).toByte() }
        val pwSalt = ByteArray(16) { (it + 30).toByte() }
        val secretDocKey = ByteArray(32) { (it + 50).toByte() }
        val spinCount = 128

        val md512 = MessageDigest.getInstance("SHA-512")
        md512.update(pwSalt); md512.update(agilePassword.toByteArray(Charsets.UTF_16LE))
        var hBase = md512.digest()
        val iterBytes = ByteArray(4)
        for (i in 0 until spinCount) {
            iterBytes[0] = (i and 0xFF).toByte()
            iterBytes[1] = ((i shr 8) and 0xFF).toByte()
            iterBytes[2] = ((i shr 16) and 0xFF).toByte()
            iterBytes[3] = ((i shr 24) and 0xFF).toByte()
            md512.reset(); md512.update(iterBytes); md512.update(hBase); hBase = md512.digest()
        }
        fun agileBlockKey(block: ByteArray): ByteArray {
            md512.reset(); md512.update(hBase); md512.update(block)
            return md512.digest().copyOf(32)
        }
        fun aesCbcEnc(key: ByteArray, iv: ByteArray, input: ByteArray): ByteArray {
            val c = Cipher.getInstance("AES/CBC/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            return c.doFinal(input)
        }

        val verifierPlain = ByteArray(16) { 0x5A }
        val verifierHashPlain = MessageDigest.getInstance("SHA-512").digest(verifierPlain)
        val encVerifierIn = aesCbcEnc(
            agileBlockKey(byteArrayOf(0xFE.toByte(), 0xA7.toByte(), 0xD2.toByte(), 0x76.toByte(), 0x3B, 0x4B, 0x9E.toByte(), 0x79)),
            pwSalt,
            verifierPlain
        )
        val encVerifierVal = aesCbcEnc(
            agileBlockKey(byteArrayOf(0xD7.toByte(), 0xAA.toByte(), 0x0F, 0x6D, 0x30, 0x61, 0x34, 0x4E)),
            pwSalt,
            verifierHashPlain
        )
        val encKeyVal = aesCbcEnc(
            agileBlockKey(byteArrayOf(0x14, 0x6E, 0x0B, 0xE7.toByte(), 0xAB.toByte(), 0xAC.toByte(), 0xD0.toByte(), 0xD6.toByte())),
            pwSalt,
            secretDocKey
        )

        val b64 = Base64.getEncoder()
        val xmlDesc = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <encryption xmlns="http://schemas.microsoft.com/office/2006/encryption"
                        xmlns:p="http://schemas.microsoft.com/office/2006/keyEncryptor/password">
              <keyData saltSize="16" blockSize="16" keyBits="256" hashSize="64"
                       cipherAlgorithm="AES" cipherChaining="ChainingModeCBC" hashAlgorithm="SHA512"
                       saltValue="${b64.encodeToString(keySalt)}"/>
              <keyEncryptors>
                <keyEncryptor uri="http://schemas.microsoft.com/office/2006/keyEncryptor/password">
                  <p:encryptedKey spinCount="$spinCount" saltSize="16" blockSize="16" keyBits="256" hashSize="64"
                                  cipherAlgorithm="AES" cipherChaining="ChainingModeCBC" hashAlgorithm="SHA512"
                                  saltValue="${b64.encodeToString(pwSalt)}"
                                  encryptedVerifierHashInput="${b64.encodeToString(encVerifierIn)}"
                                  encryptedVerifierHashValue="${b64.encodeToString(encVerifierVal)}"
                                  encryptedKeyValue="${b64.encodeToString(encKeyVal)}"/>
                </keyEncryptor>
              </keyEncryptors>
            </encryption>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val agileEncInfo = ByteArray(8 + xmlDesc.size).apply {
            ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).apply {
                putShort(0, 4); putShort(2, 4); putInt(4, 0x40)
            }
            System.arraycopy(xmlDesc, 0, this, 8, xmlDesc.size)
        }
        val agileEncPkg = ByteArrayOutputStream().apply {
            write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(docxBytes.size.toLong()).array())
            var off = 0
            var seg = 0
            while (off < docxBytes.size) {
                val end = minOf(off + 4096, docxBytes.size)
                val chunk = docxBytes.copyOfRange(off, end)
                val aligned = if (chunk.size % 16 == 0) chunk else chunk.copyOf(((chunk.size + 15) / 16) * 16)
                md512.reset()
                md512.update(keySalt)
                md512.update(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(seg).array())
                val iv = resizeBlock(md512.digest(), 16)
                write(aesCbcEnc(secretDocKey, iv, aligned))
                off = end; seg++
            }
        }.toByteArray()

        val encryptedDocxOle = buildMinimalOle2(
            listOf("EncryptionInfo" to agileEncInfo, "EncryptedPackage" to agileEncPkg)
        )
        assertTrue(OfficeDecryptor.isEncryptedContainer(encryptedDocxOle))
        assertTrue(OfficeDecryptor.decryptOoxmlOrLegacy(encryptedDocxOle, DocType.DOC, null) is OfficeDecryptResult.PasswordRequired)
        assertTrue(OfficeDecryptor.decryptOoxmlOrLegacy(encryptedDocxOle, DocType.DOC, "WrongPw") is OfficeDecryptResult.IncorrectPassword)
        val unlockedDocx = OfficeDecryptor.decryptOoxmlOrLegacy(encryptedDocxOle, DocType.DOC, agilePassword) as OfficeDecryptResult.DecryptedOoxml
        val parsedBlocks = OoxmlDocumentParser.parseDocxBytes(unlockedDocx.zipBytes)
        assertTrue(parsedBlocks.any { it.text.contains("Agile Encrypted DOCX Content") })

        // 2. MS-OFFCRYPTO Standard Encryption (.xlsx AES-128-ECB + SHA-1)
        val xlsxBytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                fun put(name: String, txt: String) {
                    zos.putNextEntry(ZipEntry(name)); zos.write(txt.toByteArray()); zos.closeEntry()
                }
                put("xl/workbook.xml", """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets></workbook>""")
                put("xl/_rels/workbook.xml.rels", """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
                put("xl/worksheets/sheet1.xml", """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>Protected Cell</t></is></c></row></sheetData></worksheet>""")
            }
            baos.toByteArray()
        }

        val stdSalt = ByteArray(16) { (it + 7).toByte() }
        val sha1 = MessageDigest.getInstance("SHA-1")
        sha1.update(stdSalt); sha1.update("Excel2026".toByteArray(Charsets.UTF_16LE))
        var hStd = sha1.digest()
        val iterStd = ByteArray(4)
        for (i in 0 until 50000) {
            iterStd[0] = (i and 0xFF).toByte()
            iterStd[1] = ((i shr 8) and 0xFF).toByte()
            iterStd[2] = ((i shr 16) and 0xFF).toByte()
            iterStd[3] = ((i shr 24) and 0xFF).toByte()
            sha1.reset(); sha1.update(iterStd); sha1.update(hStd); hStd = sha1.digest()
        }
        sha1.reset(); sha1.update(hStd); sha1.update(ByteArray(4))
        val hStdFinal = sha1.digest()
        val buf1 = ByteArray(64) { 0x36.toByte() }
        for (i in 0 until 20) buf1[i] = (buf1[i].toInt() xor (hStdFinal[i].toInt() and 0xFF)).toByte()
        val stdKey = MessageDigest.getInstance("SHA-1").digest(buf1).copyOf(16)
        val ecbEnc = Cipher.getInstance("AES/ECB/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(stdKey, "AES"))
        }
        val stdVerifierPlain = ByteArray(16) { 0x33 }
        val stdVerifierHashAligned = MessageDigest.getInstance("SHA-1").digest(stdVerifierPlain).copyOf(32)
        val stdEncInfo = ByteArray(12 + 32 + 4 + 16 + 16 + 4 + 32).apply {
            val b = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
            b.putShort(0, 3); b.putShort(2, 2); b.putInt(4, 0x24); b.putInt(8, 32)
            b.putInt(20, 0x660E); b.putInt(28, 128)
            val vOff = 12 + 32
            b.putInt(vOff, 16)
            System.arraycopy(stdSalt, 0, this, vOff + 4, 16)
            System.arraycopy(ecbEnc.doFinal(stdVerifierPlain), 0, this, vOff + 20, 16)
            b.putInt(vOff + 36, 20)
            System.arraycopy(ecbEnc.doFinal(stdVerifierHashAligned), 0, this, vOff + 40, 32)
        }
        val alignedXlsx = if (xlsxBytes.size % 16 == 0) xlsxBytes else xlsxBytes.copyOf(((xlsxBytes.size + 15) / 16) * 16)
        val stdEncPkg = ByteArrayOutputStream().apply {
            write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(xlsxBytes.size.toLong()).array())
            write(ecbEnc.doFinal(alignedXlsx))
        }.toByteArray()
        val encryptedXlsxOle = buildMinimalOle2(
            listOf("EncryptionInfo" to stdEncInfo, "EncryptedPackage" to stdEncPkg)
        )
        assertTrue(OfficeDecryptor.decryptOoxmlOrLegacy(encryptedXlsxOle, DocType.EXCEL, null) is OfficeDecryptResult.PasswordRequired)
        assertTrue(OfficeDecryptor.decryptOoxmlOrLegacy(encryptedXlsxOle, DocType.EXCEL, "Nope") is OfficeDecryptResult.IncorrectPassword)
        val unlockedXlsx = OfficeDecryptor.decryptOoxmlOrLegacy(encryptedXlsxOle, DocType.EXCEL, "Excel2026") as OfficeDecryptResult.DecryptedOoxml
        val workbook = OoxmlWorkbookParser.parseXlsxBytes(unlockedXlsx.zipBytes)
        assertEquals("Protected Cell", workbook.sheets[0].rows[0].cells[0].text)

        // 3. Legacy Word .doc RC4-40 (v1.1 MD5)
        fun legacyMd5Digest(pw: String, salt16: ByteArray): ByteArray {
            val raw = pw.toByteArray(Charsets.UTF_16LE)
            val trunc = if (raw.size > 32) raw.copyOf(32) else raw
            val h0 = MessageDigest.getInstance("MD5").digest(trunc)
            val md5 = MessageDigest.getInstance("MD5")
            repeat(16) { md5.update(h0, 0, 5); md5.update(salt16, 0, 16) }
            return md5.digest()
        }
        fun legacyMd5BlockKey(digest: ByteArray, block: Int): ByteArray {
            val md5 = MessageDigest.getInstance("MD5")
            md5.update(digest, 0, 5)
            md5.update(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(block).array())
            return md5.digest()
        }

        val docText = "Encrypted Legacy DOC\r"
        val docTextBytes = docText.toByteArray(Charsets.ISO_8859_1)
        val wordPlain = ByteArray(0x0800 + docTextBytes.size)
        ByteBuffer.wrap(wordPlain).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0, 0xA5EC.toShort())
            putShort(0x000A, (0x0100 or 0x0200).toShort()) // fEncrypted + 1Table
            putInt(0x004C, docText.length)
            putInt(0x01A2, 52) // fcClx right after 52-byte RC4 header in 1Table
            putInt(0x01A6, 1 + 4 + 8 + 8)
        }
        System.arraycopy(docTextBytes, 0, wordPlain, 0x0800, docTextBytes.size)

        val docSalt = ByteArray(16) { (it + 1).toByte() }
        val docDigest = legacyMd5Digest("Doc97", docSalt)
        val docVerPlain = ByteArray(16) { 0x41 }
        val docVerEnc = PdfDecryptor.rc4(
            legacyMd5BlockKey(docDigest, 0),
            docVerPlain + MessageDigest.getInstance("MD5").digest(docVerPlain)
        )
        val clxLen = 1 + 4 + 8 + 8
        val clxPlain = ByteArray(clxLen).apply {
            this[0] = 0x02
            ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(1, 16)
                putInt(5, 0)
                putInt(9, docText.length)
                putInt(15, (0x0800 * 2) or 0x40000000)
            }
        }
        val tablePlain = ByteArray(52 + clxLen)
        ByteBuffer.wrap(tablePlain).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0, 1); putShort(2, 1)
        }
        System.arraycopy(docSalt, 0, tablePlain, 4, 16)
        System.arraycopy(docVerEnc, 0, tablePlain, 20, 32)
        System.arraycopy(clxPlain, 0, tablePlain, 52, clxLen)

        fun enc512(src: ByteArray, keepPrefix: Int): ByteArray {
            val out = src.copyOf()
            var off = 0; var blk = 0
            while (off < out.size) {
                val end = minOf(off + 512, out.size)
                val enc = PdfDecryptor.rc4(legacyMd5BlockKey(docDigest, blk), out.copyOfRange(off, end))
                val ws = if (off < keepPrefix) minOf(keepPrefix, end) else off
                if (ws < end) System.arraycopy(enc, ws - off, out, ws, end - ws)
                off = end; blk++
            }
            return out
        }
        val encDocOle = buildMinimalOle2(
            listOf("WordDocument" to enc512(wordPlain, 0x44), "1Table" to enc512(tablePlain, 52))
        )
        assertTrue(OfficeDecryptor.decryptOoxmlOrLegacy(encDocOle, DocType.DOC, null) is OfficeDecryptResult.PasswordRequired)
        assertTrue(OfficeDecryptor.decryptOoxmlOrLegacy(encDocOle, DocType.DOC, "bad") is OfficeDecryptResult.IncorrectPassword)
        val decLegacyWord = OfficeDecryptor.decryptOoxmlOrLegacy(encDocOle, DocType.DOC, "Doc97") as OfficeDecryptResult.DecryptedLegacyWord
        val parsedLegacyDoc = LegacyOfficeBinaryParser.parseDecryptedLegacyWord(
            decLegacyWord.wordDocStream,
            decLegacyWord.tableStream,
            "locked.doc"
        )
        assertTrue(parsedLegacyDoc.blocks.any { it.text.contains("Encrypted Legacy DOC") })

        // 4. Legacy Excel .xls BIFF8 FILEPASS RC4-40
        fun biffRec(id: Int, payload: ByteArray): ByteArray {
            val out = ByteArray(4 + payload.size)
            ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).apply {
                putShort(0, id.toShort()); putShort(2, payload.size.toShort())
            }
            System.arraycopy(payload, 0, out, 4, payload.size)
            return out
        }
        val xlsSalt = ByteArray(16) { (it + 2).toByte() }
        val xlsDigest = legacyMd5Digest("Xls97", xlsSalt)
        val xlsVerPlain = ByteArray(16) { 0x62 }
        val xlsVerEnc = PdfDecryptor.rc4(
            legacyMd5BlockKey(xlsDigest, 0),
            xlsVerPlain + MessageDigest.getInstance("MD5").digest(xlsVerPlain)
        )
        val filePassPayload = ByteArray(54).apply {
            ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).apply {
                putShort(0, 1); putShort(2, 1); putShort(4, 1)
            }
            System.arraycopy(xlsSalt, 0, this, 6, 16)
            System.arraycopy(xlsVerEnc, 0, this, 22, 32)
        }
        val filePassRec = biffRec(0x002F, filePassPayload)
        val xlsSheetName = "Locked".toByteArray(Charsets.ISO_8859_1)
        val boundsheetPayload = ByteArray(8 + xlsSheetName.size).apply {
            this[6] = xlsSheetName.size.toByte()
            this[7] = 0
            System.arraycopy(xlsSheetName, 0, this, 8, xlsSheetName.size)
        }
        val sstStr = "SecretValue".toByteArray(Charsets.ISO_8859_1)
        val sstPayload = ByteArray(8 + 3 + sstStr.size).apply {
            ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(0, 1); putInt(4, 1); putShort(8, sstStr.size.toShort())
            }
            this[10] = 0
            System.arraycopy(sstStr, 0, this, 11, sstStr.size)
        }
        val labelSstPayload = ByteArray(10).apply {
            ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).apply {
                putShort(0, 0); putShort(2, 0); putInt(6, 0)
            }
        }
        val rkPayload = ByteArray(10).apply {
            ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).apply {
                putShort(0, 0); putShort(2, 1); putInt(6, (42 shl 2) or 0x02)
            }
        }
        val bsOffset = filePassRec.size + (4 + boundsheetPayload.size) + (4 + sstPayload.size) + 4
        ByteBuffer.wrap(boundsheetPayload).order(ByteOrder.LITTLE_ENDIAN).putInt(0, bsOffset)

        val wbStream = ByteArrayOutputStream().apply {
            write(filePassRec)
            write(biffRec(0x0085, boundsheetPayload))
            write(biffRec(0x00FC, sstPayload))
            write(biffRec(0x000A, ByteArray(0)))
            write(biffRec(0x00FD, labelSstPayload))
            write(biffRec(0x027E, rkPayload))
            write(biffRec(0x000A, ByteArray(0)))
        }.toByteArray()

        // Encrypt Workbook records after FILEPASS identically to BIFF8 1024-byte blocks
        run {
            val b = ByteBuffer.wrap(wbStream).order(ByteOrder.LITTLE_ENDIAN)
            var pos = filePassRec.size
            val sBox = IntArray(256)
            var activeBlk = -1; var sI = 0; var sJ = 0
            fun seek(off: Int) {
                val blk = off / 1024
                if (blk != activeBlk) {
                    activeBlk = blk
                    val k = legacyMd5BlockKey(xlsDigest, blk)
                    for (i in 0 until 256) sBox[i] = i
                    var j = 0
                    for (i in 0 until 256) {
                        j = (j + sBox[i] + (k[i % k.size].toInt() and 0xFF)) and 0xFF
                        val tmp = sBox[i]; sBox[i] = sBox[j]; sBox[j] = tmp
                    }
                    sI = 0; sJ = 0
                    repeat(off % 1024) {
                        sI = (sI + 1) and 0xFF; sJ = (sJ + sBox[sI]) and 0xFF
                        val tmp = sBox[sI]; sBox[sI] = sBox[sJ]; sBox[sJ] = tmp
                    }
                }
            }
            fun xorRange(start: Int, len: Int, apply: Boolean) {
                var p = start
                val end = start + len
                while (p < end) {
                    seek(p)
                    val blkEnd = minOf(end, ((p / 1024) + 1) * 1024)
                    while (p < blkEnd) {
                        sI = (sI + 1) and 0xFF; sJ = (sJ + sBox[sI]) and 0xFF
                        val tmp = sBox[sI]; sBox[sI] = sBox[sJ]; sBox[sJ] = tmp
                        val ks = sBox[(sBox[sI] + sBox[sJ]) and 0xFF]
                        if (apply) wbStream[p] = (wbStream[p].toInt() xor ks).toByte()
                        p++
                    }
                }
            }
            while (pos + 4 <= wbStream.size) {
                val id = b.getShort(pos).toInt() and 0xFFFF
                val len = b.getShort(pos + 2).toInt() and 0xFFFF
                xorRange(pos, 4, false)
                if (len > 0) {
                    if (id == 0x0085) {
                        xorRange(pos + 4, minOf(4, len), false)
                        if (len > 4) xorRange(pos + 8, len - 4, true)
                    } else {
                        xorRange(pos + 4, len, true)
                    }
                }
                pos += 4 + len
            }
        }
        val encXlsOle = buildMinimalOle2(listOf("Workbook" to wbStream))
        assertTrue(OfficeDecryptor.decryptOoxmlOrLegacy(encXlsOle, DocType.EXCEL, null) is OfficeDecryptResult.PasswordRequired)
        assertTrue(OfficeDecryptor.decryptOoxmlOrLegacy(encXlsOle, DocType.EXCEL, "wrongXls") is OfficeDecryptResult.IncorrectPassword)
        val decLegacyXls = OfficeDecryptor.decryptOoxmlOrLegacy(encXlsOle, DocType.EXCEL, "Xls97") as OfficeDecryptResult.DecryptedLegacyExcel
        val parsedLegacyXls = LegacyOfficeBinaryParser.parseDecryptedLegacyXls(decLegacyXls.workbookStream, "locked.xls")
        assertEquals("Locked", parsedLegacyXls.sheets[0].name)
        assertEquals("SecretValue", parsedLegacyXls.sheets[0].rows[0].cells[0].text)
        assertEquals("42", parsedLegacyXls.sheets[0].rows[0].cells[1].text)
    }

    @Test
    fun readerSelectionPolicy_enablesLongPressSelectionOnlyForPdfDocuments() {
        assertTrue(ReaderSelectionPolicy.isTextSelectionEnabled(DocType.PDF))
        assertFalse(ReaderSelectionPolicy.isTextSelectionEnabled(DocType.DOC))
        assertFalse(ReaderSelectionPolicy.isTextSelectionEnabled(DocType.EXCEL))
        assertFalse(ReaderSelectionPolicy.isTextSelectionEnabled(DocType.PPT))
        assertFalse(ReaderSelectionPolicy.isTextSelectionEnabled(DocType.TEXT))
    }

    @Test
    fun documentSearchEngine_handlesEmptyMultiMatchAndSnippets() {
        assertEquals(0, DocumentSearchEngine.countOccurrences("Hello world", ""))
        assertEquals(0, DocumentSearchEngine.countOccurrences("Hello world", "   "))
        assertEquals(3, DocumentSearchEngine.countOccurrences("Alpha alpha ALPHA beta", "alpha"))
        assertEquals(listOf(0, 6, 12), DocumentSearchEngine.findMatchIndices("Alpha alpha ALPHA beta", "alpha"))

        val longText = "0123456789".repeat(6) + "TARGET" + "abcdefghij".repeat(6)
        val idx = longText.indexOf("TARGET")
        val snippet = DocumentSearchEngine.buildSnippet(longText, idx, "TARGET".length)
        assertTrue(snippet.startsWith("…"))
        assertTrue(snippet.endsWith("…"))
        assertTrue(snippet.contains("TARGET"))

        val highlighted = DocumentSearchEngine.highlightText("Find this WORD here and word again", "word")
        assertEquals(2, highlighted.spanStyles.size)
    }

    @Test
    fun documentSearchEngine_searchesWordSlidesExcelAndPlainText() {
        val wordPages = listOf(
            WordPage(1, listOf(WordBlock("Intro section about budgets"))),
            WordPage(2, listOf(WordBlock("Final budget summary and Budget notes")))
        )
        val wordMatches = DocumentSearchEngine.findMatchesInWord(wordPages, "budget")
        assertEquals(3, wordMatches.size)
        assertEquals(0, wordMatches[0].pageIndex)
        assertEquals(1, wordMatches[1].pageIndex)
        assertEquals("Page", wordMatches[0].unitLabel)

        val slides = listOf(
            SlidePage(1, title = "Roadmap", bodyLines = listOf("Q1 launch"), notes = "Mention revenue goal"),
            SlidePage(2, title = "Revenue", bodyLines = listOf("Projected growth"), notes = "")
        )
        assertEquals(2, DocumentSearchEngine.findMatchesInSlides(slides, "revenue", includeNotes = true).size)
        assertEquals(1, DocumentSearchEngine.findMatchesInSlides(slides, "revenue", includeNotes = false).size)

        val workbook = ExcelWorkbook(
            sheets = listOf(
                ExcelSheet(name = "Summary", rows = listOf(ExcelRow(1, listOf(ExcelCell(0, "Item"), ExcelCell(1, "Total"))))),
                ExcelSheet(name = "Details", rows = listOf(ExcelRow(1, listOf(ExcelCell(0, "Laptop"), ExcelCell(1, "1200")))))
            )
        )
        val excelMatches = DocumentSearchEngine.findMatchesInWorkbook(workbook, "laptop")
        assertEquals(1, excelMatches.size)
        assertEquals(1, excelMatches[0].sheetIndex)
        assertEquals(0, excelMatches[0].rowIndex)
        assertEquals("Details", excelMatches[0].unitLabel)

        val plainMatches = DocumentSearchEngine.findMatchesInPlainText(
            listOf(listOf("line one", "alpha token"), listOf("nothing here", "ALPHA again")),
            "alpha"
        )
        assertEquals(2, plainMatches.size)
        assertEquals(0, plainMatches[0].pageIndex)
        assertEquals(1, plainMatches[0].rowIndex)
        assertEquals(1, plainMatches[1].pageIndex)
    }
}
