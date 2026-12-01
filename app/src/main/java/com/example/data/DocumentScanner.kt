package com.example.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.example.model.AppSettings
import com.example.model.DocType
import com.example.model.DocumentItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.LinkedHashMap
import java.util.zip.ZipInputStream

data class ScanUpdate(
    val documents: List<DocumentItem>,
    val isComplete: Boolean
)

data class DocumentStoragePermissions(
    val hasReadPermission: Boolean,
    val hasWritePermission: Boolean
) {
    val hasFullAccess: Boolean get() = hasReadPermission && hasWritePermission
}

class DocumentScanner(private val context: Context) {

    fun getStoragePermissions(): DocumentStoragePermissions {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val isAllFilesGranted = runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
            DocumentStoragePermissions(
                hasReadPermission = isAllFilesGranted,
                hasWritePermission = isAllFilesGranted
            )
        } else {
            val hasRead = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            val hasWritePerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            val hasWrite = if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                hasWritePerm && runCatching { Environment.isExternalStorageLegacy() }.getOrDefault(true)
            } else {
                hasWritePerm
            }
            DocumentStoragePermissions(
                hasReadPermission = hasRead,
                hasWritePermission = hasWrite
            )
        }
    }

    fun hasWritePermission(): Boolean = getStoragePermissions().hasWritePermission

    suspend fun scanAllDocuments(settings: AppSettings): List<DocumentItem> =
        streamScanAllDocuments(settings).last().documents

    fun streamScanAllDocuments(settings: AppSettings): Flow<ScanUpdate> = flow {
        val found = LinkedHashMap<String, DocumentItem>()
        val visitedCanonicalDirs = HashSet<String>()
        var lastEmitMs = System.currentTimeMillis()
        var pendingCount = 0

        suspend fun maybeEmitBatch(force: Boolean = false) {
            val now = System.currentTimeMillis()
            if ((force && pendingCount > 0) ||
                pendingCount >= 12 ||
                (pendingCount > 0 && now - lastEmitMs >= 90L)
            ) {
                emit(ScanUpdate(found.values.toList(), isComplete = false))
                pendingCount = 0
                lastEmitMs = now
            }
        }

        // 1. Fast indexed MediaStore query first so documents show almost immediately
        val beforeMediaStore = found.size
        scanMediaStoreFiles(settings.scanDotFolders, found)
        pendingCount += (found.size - beforeMediaStore).coerceAtLeast(0)
        maybeEmitBatch(force = true)

        // 2. Include explicitly imported files immediately
        val beforeImported = found.size
        settings.importedFileUris.forEach { fileUriStr ->
            runCatching {
                resolveContentUriToDocument(fileUriStr.toUri())?.let { item ->
                    found.putIfAbsent(item.id, item)
                }
            }
        }
        pendingCount += (found.size - beforeImported).coerceAtLeast(0)
        maybeEmitBatch(force = true)

        // 3. Collect all internal + primary external + removable SD/USB storage roots
        val storageRoots = LinkedHashSet<File>()
        runCatching { Environment.getExternalStorageDirectory() }.getOrNull()?.let { storageRoots.add(it) }
        runCatching { context.filesDir }.getOrNull()?.let { storageRoots.add(it) }
        runCatching { context.noBackupFilesDir }.getOrNull()?.let { storageRoots.add(it) }

        val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as? android.os.storage.StorageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && storageManager != null) {
            storageManager.storageVolumes.forEach { volume ->
                volume.directory?.let { storageRoots.add(it) }
            }
        }
        // Derive any external volume roots (SD card / USB) on Android 9-10 as well
        context.getExternalFilesDirs(null).filterNotNull().forEach { appExtDir ->
            storageRoots.add(appExtDir)
            var cursor: File? = appExtDir
            while (cursor != null) {
                val parent = cursor.parentFile ?: break
                if (cursor.name == "Android" && parent.canRead()) {
                    storageRoots.add(parent)
                    break
                }
                cursor = parent
            }
        }

        val onItemDiscovered: suspend () -> Unit = {
            pendingCount++
            maybeEmitBatch(force = false)
        }

        // 4. Prioritize common document directories before traversing full storage + dot folders
        val priorityFolderNames = listOf("Documents", "Download", "Downloads", "Document")
        storageRoots.forEach { root ->
            if (root.exists() && root.canRead()) {
                for (folderName in priorityFolderNames) {
                    val priorityDir = File(root, folderName)
                    if (priorityDir.exists() && priorityDir.isDirectory && priorityDir.canRead()) {
                        scanFileDirectoryRecursive(
                            dir = priorityDir,
                            scanDotFolders = settings.scanDotFolders,
                            visitedDirs = visitedCanonicalDirs,
                            output = found,
                            inDotHierarchy = false,
                            onItemAdded = onItemDiscovered
                        )
                    }
                }
            }
        }
        maybeEmitBatch(force = true)

        // 5. Recursively scan remaining internal/external roots including (.) dot folders
        storageRoots.forEach { root ->
            if (root.exists() && root.canRead()) {
                scanFileDirectoryRecursive(
                    dir = root,
                    scanDotFolders = settings.scanDotFolders,
                    visitedDirs = visitedCanonicalDirs,
                    output = found,
                    inDotHierarchy = false,
                    onItemAdded = onItemDiscovered
                )
            }
        }
        maybeEmitBatch(force = true)

        // 6. Scan user-picked SAF folder trees (including dot folders inside them)
        settings.customFolderUris.forEach { treeUriStr ->
            runCatching {
                val treeUri = treeUriStr.toUri()
                val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
                scanSafTreeRecursive(
                    treeUri = treeUri,
                    parentDocId = rootDocId,
                    parentName = "Folder",
                    inDotHierarchy = rootDocId.contains("/."),
                    scanDotFolders = settings.scanDotFolders,
                    output = found,
                    onItemAdded = onItemDiscovered
                )
            }
        }

        emit(ScanUpdate(found.values.toList(), isComplete = true))
    }.flowOn(Dispatchers.IO)

    private suspend fun scanFileDirectoryRecursive(
        dir: File,
        scanDotFolders: Boolean,
        visitedDirs: HashSet<String>,
        output: LinkedHashMap<String, DocumentItem>,
        inDotHierarchy: Boolean,
        onItemAdded: suspend () -> Unit
    ) {
        val canonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
        if (!visitedDirs.add(canonical)) return

        // Skip Android app private sandbox directories that cannot be read or contain app caches
        if (canonical.endsWith("/Android/data") || canonical.endsWith("/Android/obb")) {
            return
        }

        val dirName = dir.name
        val isCurrentDotDir = dirName.startsWith(".") && dirName != "." && dirName != ".."
        if (isCurrentDotDir && !scanDotFolders) return

        val effectiveDotHierarchy = inDotHierarchy || isCurrentDotDir
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return

        for (child in children) {
            if (child.isDirectory) {
                scanFileDirectoryRecursive(
                    dir = child,
                    scanDotFolders = scanDotFolders,
                    visitedDirs = visitedDirs,
                    output = output,
                    inDotHierarchy = effectiveDotHierarchy,
                    onItemAdded = onItemAdded
                )
            } else if (child.isFile && child.length() >= 0L) {
                val name = child.name
                val isHiddenFile = name.startsWith(".")
                if (isHiddenFile && !scanDotFolders) continue

                val docType = DocType.fromFileName(name) ?: continue
                val ext = name.substringAfterLast('.', "").lowercase()
                val key = child.absolutePath
                val parentName = child.parentFile?.name?.ifBlank { "Storage" } ?: "Storage"

                val existed = output.containsKey(key)
                output[key] = DocumentItem(
                    id = key,
                    name = name,
                    path = child.absolutePath,
                    uriString = Uri.fromFile(child).toString(),
                    type = docType,
                    extension = ext,
                    sizeBytes = child.length(),
                    lastModified = child.lastModified(),
                    parentFolderName = parentName,
                    isFromDotFolder = effectiveDotHierarchy || isHiddenFile,
                    isFilePath = true
                )
                if (!existed) {
                    onItemAdded()
                }
            }
        }
    }

    private fun scanMediaStoreFiles(
        scanDotFolders: Boolean,
        output: LinkedHashMap<String, DocumentItem>
    ) {
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Files.getContentUri("external")
        }

        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.MIME_TYPE
        )

        runCatching {
            context.contentResolver.query(collection, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val modCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val dataCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)
                val mimeCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.MIME_TYPE)

                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameCol) ?: continue
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
                    val docType = DocType.fromFileName(name) ?: DocType.fromMimeType(mime) ?: continue
                    val dataPath = if (dataCol >= 0) cursor.getString(dataCol) else null
                    if (dataPath != null &&
                        (dataPath.contains("/Android/data/") || dataPath.contains("/Android/obb/"))
                    ) {
                        continue
                    }

                    val hasDotSegment = (dataPath?.split('/')?.any { it.startsWith(".") } == true) ||
                        name.startsWith(".")
                    if (hasDotSegment && !scanDotFolders) continue

                    // If we already found this exact file path via File traversal, skip duplicate
                    if (!dataPath.isNullOrBlank() && output.containsKey(dataPath)) continue

                    val fileExistsDirectly = !dataPath.isNullOrBlank() && File(dataPath).let { it.exists() && it.canRead() }
                    val id = cursor.getLong(idCol)
                    val contentUri = ContentUris.withAppendedId(collection, id)
                    val size = cursor.getLong(sizeCol)
                    val modSeconds = cursor.getLong(modCol)
                    val lastMod = if (modSeconds > 0L) modSeconds * 1000L else 0L
                    val ext = name.substringAfterLast('.', docType.extensions.first()).lowercase()
                    val parentFolder = dataPath?.let { File(it).parentFile?.name } ?: "Device Storage"
                    val key = dataPath ?: contentUri.toString()

                    output[key] = DocumentItem(
                        id = key,
                        name = name,
                        path = dataPath ?: contentUri.toString(),
                        uriString = (if (fileExistsDirectly) Uri.fromFile(File(dataPath)) else contentUri).toString(),
                        type = docType,
                        extension = ext,
                        sizeBytes = size,
                        lastModified = lastMod,
                        parentFolderName = parentFolder,
                        isFromDotFolder = hasDotSegment,
                        isFilePath = fileExistsDirectly
                    )
                }
            }
        }
    }

    private suspend fun scanSafTreeRecursive(
        treeUri: Uri,
        parentDocId: String,
        parentName: String,
        inDotHierarchy: Boolean,
        scanDotFolders: Boolean,
        output: LinkedHashMap<String, DocumentItem>,
        depth: Int = 0,
        onItemAdded: suspend () -> Unit
    ) {
        if (depth > 16) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (cursor.moveToNext()) {
                    val docId = cursor.getString(idCol) ?: continue
                    val name = cursor.getString(nameCol) ?: continue
                    val mime = cursor.getString(mimeCol) ?: ""
                    val isDot = name.startsWith(".")
                    if (isDot && !scanDotFolders) continue

                    val effectiveDot = inDotHierarchy || isDot
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        scanSafTreeRecursive(
                            treeUri = treeUri,
                            parentDocId = docId,
                            parentName = name,
                            inDotHierarchy = effectiveDot,
                            scanDotFolders = scanDotFolders,
                            output = output,
                            depth = depth + 1,
                            onItemAdded = onItemAdded
                        )
                    } else {
                        val docType = DocType.fromFileName(name) ?: DocType.fromMimeType(mime) ?: continue
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                        val mod = if (modCol >= 0) cursor.getLong(modCol) else 0L
                        val ext = name.substringAfterLast('.', docType.extensions.first()).lowercase()
                        val key = docUri.toString()

                        val prev = output.putIfAbsent(
                            key,
                            DocumentItem(
                                id = key,
                                name = name,
                                path = "$parentName/$name",
                                uriString = docUri.toString(),
                                type = docType,
                                extension = ext,
                                sizeBytes = size,
                                lastModified = mod,
                                parentFolderName = parentName,
                                isFromDotFolder = effectiveDot,
                                isFilePath = false
                            )
                        )
                        if (prev == null) {
                            onItemAdded()
                        }
                    }
                }
            }
        }
    }

    fun resolveContentUriToDocument(uri: Uri, mimeTypeHint: String? = null): DocumentItem? {
        if (uri.scheme == "file") {
            val file = uri.path?.let { File(it) } ?: return null
            if (!file.exists()) return null
            val detected = detectDocTypeFromFile(file, file.name, mimeTypeHint) ?: return null
            val docType = detected.first
            val ext = file.extension.lowercase().ifBlank { detected.second }
            return DocumentItem(
                id = file.absolutePath,
                name = file.name,
                path = file.absolutePath,
                uriString = uri.toString(),
                type = docType,
                extension = ext,
                sizeBytes = file.length(),
                lastModified = file.lastModified(),
                parentFolderName = file.parentFile?.name ?: "Storage",
                isFromDotFolder = file.absolutePath.split('/').any { it.startsWith(".") },
                isFilePath = true
            )
        }

        val resolverMime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val decodedLastSegment = runCatching { Uri.decode(uri.lastPathSegment) }.getOrNull()
            ?.substringAfterLast('/')
            ?.substringAfterLast(':')
            ?.takeIf { it.isNotBlank() }
        var name = decodedLastSegment ?: "Document"
        var declaredSize = 0L
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) {
                        cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                    }
                    if (sizeIdx >= 0) declaredSize = cursor.getLong(sizeIdx)
                }
            }
        }

        val externalDir = File(context.cacheDir, DocumentCacheManager.EXTERNAL_DOCS_DIR).apply { mkdirs() }
        pruneOldExternalDocs(externalDir)

        val uriHash = sha256Short(uri.toString())
        val rawSafeBase = name.substringBeforeLast('.').ifBlank { "Document" }
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .take(64)
        val tempFile = File(externalDir, "${uriHash}_${rawSafeBase}.tmp")

        val copied = runCatching {
            val input = context.contentResolver.openInputStream(uri)
                ?: context.contentResolver.openAssetFileDescriptor(uri, "r")?.createInputStream()
                ?: return null
            input.use { src ->
                tempFile.outputStream().use { dst ->
                    src.copyTo(dst)
                }
            }
            tempFile.exists()
        }.getOrDefault(false)

        if (!copied) {
            runCatching { tempFile.delete() }
            return null
        }

        val effectiveMime = resolverMime?.takeIf { it.isNotBlank() } ?: mimeTypeHint
        val detected = detectDocTypeFromFile(tempFile, name, effectiveMime)
        if (detected == null) {
            runCatching { tempFile.delete() }
            return null
        }

        val (docType, resolvedExt) = detected
        val hasKnownExt = DocType.fromFileName(name) == docType
        val displayName = if (hasKnownExt) {
            name
        } else {
            val stripped = name.substringBeforeLast('.', name).ifBlank { "Document" }
            "$stripped.$resolvedExt"
        }

        val finalFile = File(externalDir, "${uriHash}_${rawSafeBase}.$resolvedExt")
        if (finalFile.exists()) finalFile.delete()
        val stagedFile = if (tempFile.renameTo(finalFile)) finalFile else tempFile
        val actualSize = stagedFile.length().takeIf { it > 0L } ?: declaredSize

        return DocumentItem(
            id = stagedFile.absolutePath,
            name = displayName,
            path = stagedFile.absolutePath,
            uriString = Uri.fromFile(stagedFile).toString(),
            type = docType,
            extension = resolvedExt,
            sizeBytes = actualSize,
            lastModified = System.currentTimeMillis(),
            parentFolderName = "Opened Files",
            isFromDotFolder = name.startsWith("."),
            isFilePath = true
        )
    }

    private fun pruneOldExternalDocs(dir: File) {
        val cutoff = System.currentTimeMillis() - EXTERNAL_STAGE_MAX_AGE_MS
        dir.listFiles()?.forEach { child ->
            if (child.name.endsWith(".tmp") || child.lastModified() in 1 until cutoff) {
                runCatching { child.deleteRecursively() }
            }
        }
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val EXTERNAL_STAGE_MAX_AGE_MS = 2L * 60L * 60L * 1000L
        private const val SNIFF_MAX_BYTES = 8 * 1024 * 1024

        internal fun detectDocTypeFromFile(
            file: File,
            fileNameHint: String?,
            mimeTypeHint: String?
        ): Pair<DocType, String>? {
            val cleanName = fileNameHint?.trim().orEmpty()
            DocType.fromFileName(cleanName)?.let { matchedType ->
                val ext = cleanName.substringAfterLast('.', matchedType.extensions.first()).lowercase()
                return matchedType to ext
            }
            val bytesToInspect = runCatching {
                val len = file.length()
                if (len <= 0L) {
                    ByteArray(0)
                } else if (len <= SNIFF_MAX_BYTES) {
                    file.readBytes()
                } else {
                    ByteArray(65_536).also { buf ->
                        file.inputStream().use { it.read(buf) }
                    }
                }
            }.getOrDefault(ByteArray(0))
            return detectDocTypeFromBytes(bytesToInspect, fileNameHint, mimeTypeHint)
        }

        internal fun detectDocTypeFromBytes(
            bytes: ByteArray,
            fileNameHint: String?,
            mimeTypeHint: String?
        ): Pair<DocType, String>? {
            val cleanName = fileNameHint?.trim().orEmpty()
            DocType.fromFileName(cleanName)?.let { matchedType ->
                val ext = cleanName.substringAfterLast('.', matchedType.extensions.first()).lowercase()
                return matchedType to ext
            }

            if (bytes.size >= 5 &&
                bytes[0] == 0x25.toByte() &&
                bytes[1] == 0x50.toByte() &&
                bytes[2] == 0x44.toByte() &&
                bytes[3] == 0x46.toByte() &&
                bytes[4] == 0x2D.toByte()
            ) {
                return DocType.PDF to "pdf"
            }

            val prefix = bytes.take(minOf(bytes.size, 4096)).toByteArray().toString(Charsets.UTF_8).trimStart()
            if (prefix.startsWith("{\\rtf", ignoreCase = true)) {
                return DocType.DOC to "rtf"
            }

            // OOXML ZIP container: word/, xl/, ppt/
            if (bytes.size >= 4 &&
                bytes[0] == 0x50.toByte() &&
                bytes[1] == 0x4B.toByte() &&
                bytes[2] == 0x03.toByte() &&
                bytes[3] == 0x04.toByte()
            ) {
                detectOoxmlTypeFromZip(bytes)?.let { return it }
            }

            // Legacy OLE2 Compound File (.doc, .xls, .ppt)
            if (bytes.size >= 8 &&
                bytes[0] == 0xD0.toByte() &&
                bytes[1] == 0xCF.toByte() &&
                bytes[2] == 0x11.toByte() &&
                bytes[3] == 0xE0.toByte() &&
                bytes[4] == 0xA1.toByte() &&
                bytes[5] == 0xB1.toByte() &&
                bytes[6] == 0x1A.toByte() &&
                bytes[7] == 0xE1.toByte()
            ) {
                Ole2CompoundFile.parse(bytes)?.let { ole ->
                    when {
                        ole.hasStream("WordDocument") -> return DocType.DOC to "doc"
                        ole.hasStream("Workbook") || ole.hasStream("Book") -> return DocType.EXCEL to "xls"
                        ole.hasStream("PowerPoint Document") || ole.hasStream("Current User") -> return DocType.PPT to "ppt"
                    }
                }
                if (containsUtf16LeMarker(bytes, "WordDocument")) return DocType.DOC to "doc"
                if (containsUtf16LeMarker(bytes, "Workbook")) return DocType.EXCEL to "xls"
                if (containsUtf16LeMarker(bytes, "PowerPoint Document")) return DocType.PPT to "ppt"
            }

            // HTML/XML-exported Office files (e.g. saved from Excel/Word without extension)
            if (prefix.contains("progid=\"Excel.Sheet\"", ignoreCase = true) ||
                prefix.contains("schemas-microsoft-com:office:excel", ignoreCase = true)
            ) {
                return DocType.EXCEL to "xls"
            }
            if (prefix.contains("progid=\"Word.Document\"", ignoreCase = true) ||
                prefix.contains("schemas-microsoft-com:office:word", ignoreCase = true)
            ) {
                return DocType.DOC to "doc"
            }
            if (prefix.contains("schemas-microsoft-com:office:powerpoint", ignoreCase = true)) {
                return DocType.PPT to "ppt"
            }

            DocType.fromMimeType(mimeTypeHint)?.let { matchedMime ->
                return matchedMime to matchedMime.extensions.first()
            }

            if (looksLikePlainText(bytes)) {
                return DocType.TEXT to "txt"
            }

            return null
        }

        private fun detectOoxmlTypeFromZip(bytes: ByteArray): Pair<DocType, String>? {
            return runCatching {
                var hasDocx = false
                var hasXlsx = false
                var hasPptx = false
                ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val name = entry.name.lowercase()
                        when {
                            name.startsWith("word/") -> {
                                hasDocx = true
                                break
                            }
                            name.startsWith("xl/") -> {
                                hasXlsx = true
                                break
                            }
                            name.startsWith("ppt/") -> {
                                hasPptx = true
                                break
                            }
                        }
                        entry = zis.nextEntry
                    }
                }
                when {
                    hasDocx -> DocType.DOC to "docx"
                    hasXlsx -> DocType.EXCEL to "xlsx"
                    hasPptx -> DocType.PPT to "pptx"
                    else -> null
                }
            }.getOrNull()
        }

        private fun containsUtf16LeMarker(haystack: ByteArray, marker: String): Boolean {
            val needle = marker.toByteArray(Charsets.UTF_16LE)
            if (needle.isEmpty() || haystack.size < needle.size) return false
            val limit = haystack.size - needle.size
            for (i in 0..limit) {
                var matched = true
                for (j in needle.indices) {
                    if (haystack[i + j] != needle[j]) {
                        matched = false
                        break
                    }
                }
                if (matched) return true
            }
            return false
        }

        private fun looksLikePlainText(bytes: ByteArray): Boolean {
            if (bytes.isEmpty()) return true
            val sampleLen = minOf(bytes.size, 8192)
            var controlCount = 0
            for (i in 0 until sampleLen) {
                val b = bytes[i].toInt() and 0xFF
                if (b == 0) return false
                if (b < 0x20 && b != 0x09 && b != 0x0A && b != 0x0D) {
                    controlCount++
                }
            }
            return controlCount <= sampleLen / 50
        }
    }

    suspend fun renameDocument(doc: DocumentItem, requestedName: String): Result<DocumentItem> =
        withContext(Dispatchers.IO) {
            runCatching {
                val trimmed = requestedName.trim()
                require(trimmed.isNotEmpty()) { "File name cannot be empty" }
                val finalName = if (trimmed.contains('.') || doc.extension.isBlank()) {
                    trimmed
                } else {
                    "$trimmed.${doc.extension}"
                }

                if (doc.isFilePath) {
                    val oldFile = File(doc.path)
                    require(oldFile.exists()) { "File no longer exists" }
                    val isAppPrivate = oldFile.absolutePath.startsWith(context.filesDir.absolutePath) ||
                        oldFile.absolutePath.startsWith(context.cacheDir.absolutePath)
                    if (!isAppPrivate && (!hasWritePermission() || !oldFile.canWrite())) {
                        error("Storage write permission required to rename this file")
                    }
                    val parentDir = oldFile.parentFile ?: error("Invalid parent folder")
                    val newFile = File(parentDir, finalName)
                    require(!newFile.exists()) { "A file named \"$finalName\" already exists" }
                    val renamed = oldFile.renameTo(newFile)
                    require(renamed) { "Could not rename file; check storage write permission" }

                    renamedItem(
                        doc = doc,
                        newId = newFile.absolutePath,
                        newName = finalName,
                        newPath = newFile.absolutePath,
                        newUri = Uri.fromFile(newFile),
                        newLastModified = newFile.lastModified()
                    )
                } else {
                    val newUri = DocumentsContract.renameDocument(
                        context.contentResolver,
                        doc.uri,
                        finalName
                    ) ?: error("Could not rename document")
                    val folderPrefix = doc.path.substringBeforeLast('/', doc.parentFolderName)
                    val updatedDisplayPath = if (doc.path.contains('/') && !doc.path.startsWith("content://")) {
                        "$folderPrefix/$finalName"
                    } else {
                        finalName
                    }
                    renamedItem(
                        doc = doc,
                        newId = newUri.toString(),
                        newName = finalName,
                        newPath = updatedDisplayPath,
                        newUri = newUri,
                        newLastModified = System.currentTimeMillis()
                    )
                }
            }
        }

    private fun renamedItem(
        doc: DocumentItem,
        newId: String,
        newName: String,
        newPath: String,
        newUri: Uri,
        newLastModified: Long
    ): DocumentItem = doc.copy(
        id = newId,
        name = newName,
        path = newPath,
        uriString = newUri.toString(),
        type = DocType.fromFileName(newName) ?: doc.type,
        extension = newName.substringAfterLast('.', doc.extension).lowercase(),
        lastModified = newLastModified
    )

    suspend fun deleteDocument(doc: DocumentItem): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            if (doc.isFilePath) {
                val file = File(doc.path)
                val isAppPrivate = file.absolutePath.startsWith(context.filesDir.absolutePath) ||
                    file.absolutePath.startsWith(context.cacheDir.absolutePath)
                if (!isAppPrivate && (!hasWritePermission() || !file.canWrite())) {
                    return@runCatching false
                }
                file.delete()
            } else {
                val deletedViaDocs = runCatching {
                    DocumentsContract.deleteDocument(context.contentResolver, doc.uri)
                }.getOrDefault(false)
                if (deletedViaDocs) {
                    true
                } else {
                    context.contentResolver.delete(doc.uri, null, null) > 0
                }
            }
        }.getOrDefault(false)
    }
}
