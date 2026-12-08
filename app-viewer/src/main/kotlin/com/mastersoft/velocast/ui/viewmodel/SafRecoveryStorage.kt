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

    fun deletePartial() = Unit
}

/** Creates [RecoveryTargetSink] instances for a SAF destination tree URI. */
fun interface RecoveryDestinationFactory {
    fun openSink(treeUriString: String, item: RecoverableFileItem): RecoveryTargetSink
}

/** Deletes `.velocast.part` temporary state for cancelled recovery transfers (`S18A`). */
fun interface PartialRecoveryCleaner {
    fun deletePartial(treeUriString: String, item: RecoverableFileItem)
}

/** Writes exported device backup documents (`.vcf`, `.json`, `.csv`) into a SAF tree (`S18A`). */
fun interface BackupDestinationWriter {
    fun writeTextDocument(
        treeUriString: String,
        fileName: String,
        mimeType: String,
        content: String
    ): String
}

/**
 * Storage Access Framework (`OpenDocumentTree`) destination implementation using
 * [DocumentsContract] with zero broad storage permissions (`S18A`).
 */
class AndroidSafRecoveryDestinationFactory(private val context: Context) :
    RecoveryDestinationFactory,
    BackupDestinationWriter,
    PartialRecoveryCleaner {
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

    override fun writeTextDocument(
        treeUriString: String,
        fileName: String,
        mimeType: String,
        content: String
    ): String {
        val treeUri = Uri.parse(treeUriString)
        val resolver = context.contentResolver
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        val backupsUri = ensureFolderHierarchy(
            resolver,
            treeUri,
            rootDocUri,
            listOf(BACKUPS_FOLDER_NAME)
        )
        val finalName = chooseUniqueName(resolver, treeUri, backupsUri, fileName)
        val created = DocumentsContract.createDocument(resolver, backupsUri, mimeType, finalName)
            ?: throw IOException("Unable to create backup document")
        val out = resolver.openOutputStream(created, "w")
            ?: throw IOException("Unable to open backup output stream")
        out.use { stream ->
            stream.write(content.toByteArray(Charsets.UTF_8))
            stream.flush()
        }
        return "$BACKUPS_FOLDER_NAME/$finalName"
    }

    override fun deletePartial(treeUriString: String, item: RecoverableFileItem) {
        val treeUri = Uri.parse(treeUriString)
        val resolver = context.contentResolver
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        val parentFolderUri = findExistingFolderHierarchy(
            resolver,
            treeUri,
            rootDocUri,
            item.relativeFolderSegments()
        ) ?: return
        val partChild = findChildByName(
            resolver,
            treeUri,
            parentFolderUri,
            partFileName(item.name)
        ) ?: return
        runCatching { DocumentsContract.deleteDocument(resolver, partChild.uri) }
    }

    private fun findExistingFolderHierarchy(
        resolver: ContentResolver,
        treeUri: Uri,
        rootDocUri: Uri,
        segments: List<String>
    ): Uri? {
        var currentUri: Uri? = rootDocUri
        for (segment in segments) {
            val parent = currentUri ?: break
            val existing = findChildByName(resolver, treeUri, parent, segment)
            currentUri = if (existing != null && existing.isDirectory) existing.uri else null
        }
        return currentUri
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
        private const val BACKUPS_FOLDER_NAME = "Backups"
        private const val OCTET_STREAM = "application/octet-stream"
        private const val MAX_DEDUP_ATTEMPTS = 99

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

        internal fun chooseUniqueName(
            resolver: ContentResolver,
            treeUri: Uri,
            parentFolderUri: Uri,
            baseName: String
        ): String {
            val existing = findChildByName(resolver, treeUri, parentFolderUri, baseName)
            var chosen: String? = if (existing == null) baseName else null
            if (chosen == null) {
                val dotIdx = baseName.lastIndexOf('.')
                val stem = if (dotIdx > 0) baseName.substring(0, dotIdx) else baseName
                val ext = if (dotIdx > 0) baseName.substring(dotIdx) else ""
                var suffix = 1
                while (suffix <= MAX_DEDUP_ATTEMPTS && chosen == null) {
                    val candidate = "$stem ($suffix)$ext"
                    val conflict = findChildByName(resolver, treeUri, parentFolderUri, candidate)
                    if (conflict == null) chosen = candidate
                    suffix += 1
                }
                if (chosen == null) chosen = "${stem}_${System.currentTimeMillis()}$ext"
            }
            return chosen
        }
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
        val desiredName = AndroidSafRecoveryDestinationFactory.chooseUniqueName(
            resolver,
            treeUri,
            parentFolderUri,
            finalFileName
        )
        val renamed = runCatching {
            DocumentsContract.renameDocument(resolver, uri, desiredName)
        }.getOrNull()
        if (renamed == null) {
            copyToNewDocumentAndDeletePart(uri, desiredName, mimeType)
        }
    }

    override fun deletePartial() {
        val uri = partDocUri ?: AndroidSafRecoveryDestinationFactory.findChildByName(
            resolver,
            treeUri,
            parentFolderUri,
            partName
        )?.uri ?: return
        runCatching { DocumentsContract.deleteDocument(resolver, uri) }
        partDocUri = null
        cachedExistingBytes = 0L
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
}
