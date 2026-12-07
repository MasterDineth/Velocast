package com.mastersoft.velocast.ui.viewmodel

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.mastersoft.velocast.launcher.adb.AdbSyncOutputSink
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Destination sink returned by [RecoveryDestinationFactory] supporting atomic `.velocast.part`
 * resume and final promotion on completion (`S18A`).
 */
interface RecoveryTargetSink : AdbSyncOutputSink {
    fun commitFinal(finalFileName: String, mimeType: String)
}

/** Creates [RecoveryTargetSink] instances for a SAF destination tree URI. */
fun interface RecoveryDestinationFactory {
    fun openSink(treeUriString: String, item: RecoverableFileItem): RecoveryTargetSink
}

/**
 * Storage Access Framework (`OpenDocumentTree`) destination implementation using
 * [DocumentsContract] with zero broad storage permissions (`S18A`).
 */
class AndroidSafRecoveryDestinationFactory(private val context: Context) :
    RecoveryDestinationFactory {
    override fun openSink(treeUriString: String, item: RecoverableFileItem): RecoveryTargetSink {
        val treeUri = Uri.parse(treeUriString)
        val resolver = context.contentResolver
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        val folderSegments = item.relativeFolderSegments()
        val targetFolderUri = ensureFolderHierarchy(resolver, treeUri, rootDocUri, folderSegments)
        return SafRecoveryTargetSink(
            resolver = resolver,
            treeUri = treeUri,
            parentFolderUri = targetFolderUri,
            targetName = item.name,
            mimeType = mimeTypeForItem(item)
        )
    }

    private fun ensureFolderHierarchy(
        resolver: ContentResolver,
        treeUri: Uri,
        rootDocUri: Uri,
        segments: List<String>
    ): Uri {
        var currentUri = rootDocUri
        for (segment in segments) {
            val existing = findChildByName(resolver, treeUri, currentUri, segment)
            currentUri = if (existing != null && existing.isDirectory) {
                existing.uri
            } else {
                DocumentsContract.createDocument(
                    resolver,
                    currentUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    segment
                ) ?: throw IOException("Unable to create destination folder")
            }
        }
        return currentUri
    }

    companion object {
        private const val PART_SUFFIX = ".velocast.part"
        private const val OCTET_STREAM = "application/octet-stream"

        fun resolveTreeDisplayName(context: Context, treeUri: Uri): String {
            val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            val tail = docId?.substringAfter(':', docId)?.substringAfterLast('/')
            val queried = runCatching {
                val docUri = DocumentsContract.buildDocumentUriUsingTree(
                    treeUri,
                    docId ?: return@runCatching null
                )
                context.contentResolver.query(
                    docUri,
                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            }.getOrNull()
            return queried?.takeIf(String::isNotBlank)
                ?: tail?.takeIf(String::isNotBlank)
                ?: "Selected folder"
        }

        internal fun findChildByName(
            resolver: ContentResolver,
            treeUri: Uri,
            parentDocUri: Uri,
            displayName: String
        ): ChildDoc? {
            val parentId = DocumentsContract.getDocumentId(parentDocUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )
            var found: ChildDoc? = null
            resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID
                )
                val nameCol = cursor.getColumnIndexOrThrow(
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME
                )
                val mimeCol = cursor.getColumnIndexOrThrow(
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                )
                val sizeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
                while (cursor.moveToNext() && found == null) {
                    if (cursor.getString(nameCol) == displayName) {
                        val docId = cursor.getString(idCol)
                        found = ChildDoc(
                            uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId),
                            mimeType = cursor.getString(mimeCol).orEmpty(),
                            sizeBytes = cursor.getLong(sizeCol).coerceAtLeast(0L)
                        )
                    }
                }
            }
            return found
        }

        internal fun mimeTypeForItem(item: RecoverableFileItem): String {
            val ext = item.name.substringAfterLast('.', "").lowercase()
            return when (ext) {
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "heic" -> "image/heic"
                "heif" -> "image/heif"
                "gif" -> "image/gif"
                "mp4" -> "video/mp4"
                "mkv" -> "video/x-matroska"
                "mov" -> "video/quicktime"
                "webm" -> "video/webm"
                "pdf" -> "application/pdf"
                "txt" -> "text/plain"
                else -> OCTET_STREAM
            }
        }

        internal fun partFileName(targetName: String): String = "$targetName$PART_SUFFIX"
    }
}

internal data class ChildDoc(val uri: Uri, val mimeType: String, val sizeBytes: Long) {
    val isDirectory: Boolean get() = mimeType == DocumentsContract.Document.MIME_TYPE_DIR
}

private class SafRecoveryTargetSink(
    private val resolver: ContentResolver,
    private val treeUri: Uri,
    private val parentFolderUri: Uri,
    private val targetName: String,
    private val mimeType: String
) : RecoveryTargetSink {
    private val partName = AndroidSafRecoveryDestinationFactory.partFileName(targetName)
    private var partDocUri: Uri? = null
    private var cachedExistingBytes: Long = resolveInitialPartSize()

    override val existingBytes: Long
        get() = cachedExistingBytes

    override fun openOutputStream(offset: Long): OutputStream {
        val uri = ensurePartDoc(truncate = offset == 0L)
        val mode = if (offset > 0L) "wa" else "w"
        return resolver.openOutputStream(uri, mode)
            ?: throw IOException("Unable to open destination file stream")
    }

    override fun openExistingPrefixStream(): InputStream? {
        val uri = partDocUri ?: return null
        return runCatching { resolver.openInputStream(uri) }.getOrNull()
    }

    override fun commitFinal(finalFileName: String, mimeType: String) {
        val uri = partDocUri ?: return
        val desiredName = chooseUniqueName(finalFileName)
        val renamed = runCatching {
            DocumentsContract.renameDocument(resolver, uri, desiredName)
        }.getOrNull()
        if (renamed == null) {
            copyToNewDocumentAndDeletePart(uri, desiredName, mimeType)
        }
    }

    private fun copyToNewDocumentAndDeletePart(
        partUri: Uri,
        desiredName: String,
        mimeType: String
    ) {
        val created = requireNonNull(
            DocumentsContract.createDocument(resolver, parentFolderUri, mimeType, desiredName),
            "Unable to finalize destination file"
        )
        val input = requireNonNull(
            resolver.openInputStream(partUri),
            "Unable to read temporary part file"
        )
        input.use { src ->
            val out = requireNonNull(
                resolver.openOutputStream(created, "w"),
                "Unable to open finalized output stream"
            )
            out.use { dst -> src.copyTo(dst) }
        }
        runCatching { DocumentsContract.deleteDocument(resolver, partUri) }
    }

    private fun <T> requireNonNull(value: T?, message: String): T =
        value ?: throw IOException(message)

    private fun resolveInitialPartSize(): Long {
        val existing = AndroidSafRecoveryDestinationFactory.findChildByName(
            resolver,
            treeUri,
            parentFolderUri,
            partName
        )
        partDocUri = existing?.uri
        return existing?.sizeBytes ?: 0L
    }

    private fun ensurePartDoc(truncate: Boolean): Uri {
        val current = partDocUri
        if (current != null && truncate) {
            runCatching { DocumentsContract.deleteDocument(resolver, current) }
            partDocUri = null
            cachedExistingBytes = 0L
        }
        val active = partDocUri ?: DocumentsContract.createDocument(
            resolver,
            parentFolderUri,
            "application/octet-stream",
            partName
        )?.also { created -> partDocUri = created }
            ?: throw IOException("Unable to create partial destination document")
        return active
    }

    private fun chooseUniqueName(baseName: String): String {
        val existing = AndroidSafRecoveryDestinationFactory.findChildByName(
            resolver,
            treeUri,
            parentFolderUri,
            baseName
        )
        var chosen: String? = if (existing == null) baseName else null
        if (chosen == null) {
            val dotIdx = baseName.lastIndexOf('.')
            val stem = if (dotIdx > 0) baseName.substring(0, dotIdx) else baseName
            val ext = if (dotIdx > 0) baseName.substring(dotIdx) else ""
            var suffix = 1
            while (suffix <= MAX_DEDUP_ATTEMPTS && chosen == null) {
                val candidate = "$stem ($suffix)$ext"
                val conflict = AndroidSafRecoveryDestinationFactory.findChildByName(
                    resolver,
                    treeUri,
                    parentFolderUri,
                    candidate
                )
                if (conflict == null) chosen = candidate
                suffix += 1
            }
            if (chosen == null) chosen = "${stem}_${System.currentTimeMillis()}$ext"
        }
        return chosen
    }

    private companion object {
        const val MAX_DEDUP_ATTEMPTS = 99
    }
}
