package io.github.helterfall.ramen.importer

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import io.github.helterfall.ramen.library.GameRecord
import java.io.File
import java.io.IOException
import java.util.UUID

class SafFolderImporter(
    private val context: Context,
    private val copier: SafeFolderCopier = SafeFolderCopier(),
    private val detector: VisualNovelDetector = VisualNovelDetector()
) {
    fun import(treeUri: Uri): GameRecord {
        val rootMetadata = queryTreeRootMetadata(context, treeUri)
        val root = SafFolderEntryNode(context, treeUri, rootMetadata)
        if (!root.isDirectory) {
            throw IOException("The selected item is not a folder.")
        }

        val id = UUID.randomUUID().toString()
        val gamesDirectory = File(context.filesDir, "games")
        if (!gamesDirectory.mkdirs() && !gamesDirectory.isDirectory) {
            throw IOException("Could not create the private games directory.")
        }

        val stagingDirectory = File(gamesDirectory, ".$id.importing")
        val finalDirectory = File(gamesDirectory, id)

        try {
            copier.copyContents(root = root, destination = stagingDirectory)

            val detection = detector.detect(stagingDirectory)
            if (!stagingDirectory.renameTo(finalDirectory)) {
                throw IOException("Could not finalize the imported folder.")
            }

            val title = root.name
                ?.filterNot { it.isISOControl() }
                ?.trim()
                ?.take(MAX_TITLE_LENGTH)
                ?.takeIf { it.isNotBlank() }
                ?: "Visual novel"

            return GameRecord(
                id = id,
                title = title,
                relativeDirectory = "games/$id",
                engineId = detection.engineId,
                engineLabel = detection.engineLabel,
                compatibilityStatus = detection.compatibilityStatus,
                evidence = detection.evidence,
                importedAtEpochMillis = System.currentTimeMillis()
            )
        } catch (error: Exception) {
            stagingDirectory.deleteRecursively()
            finalDirectory.deleteRecursively()
            throw error
        }
    }

    private data class SafDocumentMetadata(
        val documentId: String,
        val displayName: String?,
        val mimeType: String?,
        val sizeBytes: Long?
    )

    /**
     * DocumentFile.listFiles() returns child handles; asking each handle for
     * name/type/length can cause additional provider metadata queries. Read
     * all required columns from the root/child cursor and retain them in the
     * node instead.
     */
    private class SafFolderEntryNode(
        private val context: Context,
        private val treeUri: Uri,
        private val metadata: SafDocumentMetadata
    ) : FolderEntryNode {
        private val documentUri: Uri =
            DocumentsContract.buildDocumentUriUsingTree(treeUri, metadata.documentId)

        override val name: String?
            get() = metadata.displayName

        override val sourceId: String
            get() = documentUri.toString()

        override val isDirectory: Boolean
            get() = metadata.mimeType == Document.MIME_TYPE_DIR

        override val declaredSizeBytes: Long?
            get() = metadata.sizeBytes?.takeIf { it >= 0L && !isDirectory }

        override fun listChildren(): List<FolderEntryNode> {
            if (!isDirectory) {
                throw IOException("A file cannot be enumerated as a folder.")
            }

            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                metadata.documentId
            )
            val cursor = context.contentResolver.query(
                childrenUri,
                DOCUMENT_PROJECTION,
                null,
                null,
                null
            ) ?: throw IOException("Android could not enumerate a selected folder.")

            return cursor.use { childrenCursor ->
                val columns = ColumnIndexes.from(childrenCursor)
                val children = ArrayList<FolderEntryNode>()
                while (childrenCursor.moveToNext()) {
                    val childMetadata = readMetadata(childrenCursor, columns)
                    if (childMetadata.mimeType.isNullOrBlank()) {
                        throw IOException("The selected folder contains an unsupported item.")
                    }
                    children += SafFolderEntryNode(context, treeUri, childMetadata)
                }
                children
            }
        }

        override fun openInputStream() =
            context.contentResolver.openInputStream(documentUri)
                ?: throw IOException("Android could not read a selected file.")

        private data class ColumnIndexes(
            val documentId: Int,
            val displayName: Int,
            val mimeType: Int,
            val size: Int
        ) {
            companion object {
                fun from(cursor: Cursor): ColumnIndexes {
                    val documentId = cursor.getColumnIndex(Document.COLUMN_DOCUMENT_ID)
                    val displayName = cursor.getColumnIndex(Document.COLUMN_DISPLAY_NAME)
                    val mimeType = cursor.getColumnIndex(Document.COLUMN_MIME_TYPE)
                    val size = cursor.getColumnIndex(Document.COLUMN_SIZE)
                    if (documentId < 0 || displayName < 0 || mimeType < 0) {
                        throw IOException("The document provider omitted required child metadata.")
                    }
                    return ColumnIndexes(documentId, displayName, mimeType, size)
                }
            }
        }

        private fun readMetadata(cursor: Cursor, columns: ColumnIndexes): SafDocumentMetadata {
            val documentId = cursor.getString(columns.documentId)
                ?.takeIf { it.isNotBlank() }
                ?: throw IOException("The document provider returned a child without a document ID.")
            val name = if (cursor.isNull(columns.displayName)) null
                else cursor.getString(columns.displayName)
            val mimeType = if (cursor.isNull(columns.mimeType)) null
                else cursor.getString(columns.mimeType)
            val size = if (columns.size >= 0 && !cursor.isNull(columns.size)) {
                cursor.getLong(columns.size).takeIf { it >= 0L }
            } else {
                null
            }
            return SafDocumentMetadata(documentId, name, mimeType, size)
        }
    }

    companion object {
        private const val MAX_TITLE_LENGTH = 100
        private val DOCUMENT_PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE
        )

        private fun queryTreeRootMetadata(context: Context, treeUri: Uri): SafDocumentMetadata {
            if (!DocumentsContract.isTreeUri(treeUri)) {
                throw IOException("The selected URI is not a SAF document tree.")
            }
            val treeDocumentId = try {
                DocumentsContract.getTreeDocumentId(treeUri)
            } catch (error: Exception) {
                throw IOException("Android could not resolve the selected folder identifier.", error)
            }
            val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocumentId)
            val cursor = context.contentResolver.query(
                documentUri,
                DOCUMENT_PROJECTION,
                null,
                null,
                null
            ) ?: throw IOException("Android could not read the selected folder metadata.")

            return cursor.use { rootCursor ->
                if (!rootCursor.moveToFirst()) {
                    throw IOException("The selected folder is no longer available.")
                }
                val idColumn = rootCursor.getColumnIndex(Document.COLUMN_DOCUMENT_ID)
                val nameColumn = rootCursor.getColumnIndex(Document.COLUMN_DISPLAY_NAME)
                val mimeColumn = rootCursor.getColumnIndex(Document.COLUMN_MIME_TYPE)
                val sizeColumn = rootCursor.getColumnIndex(Document.COLUMN_SIZE)
                if (idColumn < 0 || nameColumn < 0 || mimeColumn < 0) {
                    throw IOException("The document provider omitted required folder metadata.")
                }
                val documentId = rootCursor.getString(idColumn)
                    ?.takeIf { it.isNotBlank() }
                    ?: throw IOException("The document provider returned an empty folder identifier.")
                if (documentId != treeDocumentId) {
                    throw IOException("The document provider returned metadata for a different folder.")
                }
                val displayName = if (rootCursor.isNull(nameColumn)) null
                    else rootCursor.getString(nameColumn)
                val mimeType = if (rootCursor.isNull(mimeColumn)) null
                    else rootCursor.getString(mimeColumn)
                val size = if (sizeColumn >= 0 && !rootCursor.isNull(sizeColumn)) {
                    rootCursor.getLong(sizeColumn).takeIf { it >= 0L }
                } else {
                    null
                }
                SafDocumentMetadata(documentId, displayName, mimeType, size)
            }
        }
    }
}
