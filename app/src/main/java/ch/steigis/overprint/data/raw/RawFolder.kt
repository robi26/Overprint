package ch.steigis.overprint.data.raw

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract

/**
 * A folder the person picked (for example one Syncthing shares) that holds plain copies of the
 * original activity files, named by [mirrorFileName].
 */
interface RawFolder {
    /** The files in the folder by name. Subfolders are left out. */
    fun list(): Map<String, FolderFile>

    fun read(fileId: String): ByteArray

    /**
     * Writes [bytes] as [name], replacing the file [existingId] (its id from [list]) when the
     * folder already has one of that name.
     */
    fun write(name: String, bytes: ByteArray, existingId: String? = null)

    fun delete(fileId: String)
}

/** A file in a [RawFolder]: [id] is what [RawFolder.read] takes. */
data class FolderFile(val id: String, val size: Long)

/** Suffix of a file still being written; a finished file is renamed to drop it. */
const val PARTIAL_SUFFIX = ".part"

/** A [RawFolder] reached through the Storage Access Framework, from a tree the person granted. */
class SafRawFolder(private val context: Context, private val tree: Uri) : RawFolder {
    private val resolver get() = context.contentResolver
    private val treeDocId: String = DocumentsContract.getTreeDocumentId(tree)
    private val folderUri: Uri = DocumentsContract.buildDocumentUriUsingTree(tree, treeDocId)

    override fun list(): Map<String, FolderFile> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeDocId)
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val files = HashMap<String, FolderFile>()
        resolver.query(children, columns, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) continue
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                files[name] = FolderFile(id, if (c.isNull(3)) -1L else c.getLong(3))
            }
        } ?: error("Could not open the folder. Choose it again in Settings.")
        return files
    }

    override fun read(fileId: String): ByteArray =
        resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, fileId))?.use { it.readBytes() }
            ?: error("Could not read a file in the folder")

    override fun write(name: String, bytes: ByteArray, existingId: String?) {
        // Write under a temporary name first, so a sync tool never picks up half a file. A file
        // being replaced goes only once the new one is complete: at worst it is missing for a
        // moment, never truncated.
        val partial = DocumentsContract.createDocument(resolver, folderUri, MIME, name + PARTIAL_SUFFIX)
            ?: error("Could not create $name in the folder")
        try {
            resolver.openOutputStream(partial, "w")?.use { it.write(bytes) } ?: error("Could not write $name")
            if (existingId != null) {
                DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, existingId))
            }
            DocumentsContract.renameDocument(resolver, partial, name) ?: error("Could not rename $name")
        } catch (err: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, partial) }
            throw err
        }
    }

    override fun delete(fileId: String) {
        DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, fileId))
    }

    /** The folder's name as the file manager shows it. */
    fun displayName(): String? = runCatching {
        resolver.query(folderUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    companion object {
        /** No extension is tied to it, so providers keep the `.fit` / `.gpx` / `.tcx` name as given. */
        private const val MIME = "application/octet-stream"

        const val PERMISSION_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        /** Whether the app still holds read and write access to [tree] across restarts. */
        fun hasAccess(context: Context, tree: Uri): Boolean =
            context.contentResolver.persistedUriPermissions.any {
                it.uri == tree && it.isReadPermission && it.isWritePermission
            }
    }
}
