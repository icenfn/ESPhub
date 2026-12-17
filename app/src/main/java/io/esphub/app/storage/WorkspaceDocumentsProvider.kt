package io.esphub.app.storage

import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import io.esphub.app.R
import io.esphub.app.core.linux.LinuxPaths
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.Locale

class WorkspaceDocumentsProvider : DocumentsProvider() {
    private lateinit var storage: WorkspaceStorage
    private val appContext: Context get() = requireNotNull(context)
    private val authority: String get() = authority(appContext)

    override fun onCreate(): Boolean {
        storage = WorkspaceStorage(LinuxPaths(appContext).workspace)
        return true
    }

    override fun queryRoots(projection: Array<out String>?): Cursor = io {
        val root = storage.resolve(WorkspaceStorage.ROOT_ID)
        MatrixCursor(projection ?: ROOT_COLUMNS).apply {
            addRow(mapOf(
                Root.COLUMN_ROOT_ID to WorkspaceStorage.ROOT_ID,
                Root.COLUMN_DOCUMENT_ID to WorkspaceStorage.ROOT_ID,
                Root.COLUMN_TITLE to appContext.getString(R.string.workspace_provider_title),
                Root.COLUMN_ICON to R.mipmap.ic_launcher,
                Root.COLUMN_FLAGS to (Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD or Root.FLAG_LOCAL_ONLY),
                Root.COLUMN_MIME_TYPES to "*/*",
                Root.COLUMN_AVAILABLE_BYTES to root.usableSpace,
            ))
        }
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor = io {
        MatrixCursor(projection ?: DOCUMENT_COLUMNS).apply {
            addDocument(this, storage.resolve(documentId))
            setNotificationUri(appContext.contentResolver, DocumentsContract.buildDocumentUri(authority, documentId))
        }
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?,
    ): Cursor = io {
        MatrixCursor(projection ?: DOCUMENT_COLUMNS).apply {
            storage.children(parentDocumentId)
                .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
                .forEach { addDocument(this, it) }
            setNotificationUri(appContext.contentResolver, DocumentsContract.buildChildDocumentsUri(authority, parentDocumentId))
        }
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor = io {
        signal?.throwIfCanceled()
        val file = storage.resolve(documentId)
        if (!file.isFile) throw FileNotFoundException("Not a file")
        val access = ParcelFileDescriptor.parseMode(mode)
        if (access and ParcelFileDescriptor.MODE_WRITE_ONLY != 0) {
            ParcelFileDescriptor.open(file, access, Handler(Looper.getMainLooper())) {
                notifyChanged(documentId, storage.id(file.parentFile!!))
            }
        } else ParcelFileDescriptor.open(file, access)
    }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String = io {
        val file = storage.create(parentDocumentId, displayName, mimeType == Document.MIME_TYPE_DIR)
        storage.id(file).also { notifyChanged(it, parentDocumentId) }
    }

    override fun renameDocument(documentId: String, displayName: String): String = io {
        val file = storage.rename(documentId, displayName)
        storage.id(file).also {
            notifyChanged(documentId, storage.id(file.parentFile!!))
            notifyChanged(it, storage.id(file.parentFile!!))
        }
    }

    override fun deleteDocument(documentId: String) = io {
        val file = storage.resolve(documentId)
        val parentId = storage.id(file.parentFile!!)
        storage.delete(documentId)
        notifyChanged(documentId, parentId)
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean = io {
        val parent = storage.resolve(parentDocumentId).toPath()
        val child = storage.resolve(documentId).toPath()
        child != parent && child.startsWith(parent)
    }

    private fun addDocument(cursor: MatrixCursor, file: File) {
        val id = storage.id(file)
        val isRoot = id == WorkspaceStorage.ROOT_ID
        val flags = (if (file.isDirectory) Document.FLAG_DIR_SUPPORTS_CREATE else Document.FLAG_SUPPORTS_WRITE) or
            (if (isRoot) 0 else Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME)
        cursor.addRow(mapOf(
            Document.COLUMN_DOCUMENT_ID to id,
            Document.COLUMN_DISPLAY_NAME to if (isRoot) appContext.getString(R.string.workspace_provider_title) else file.name,
            Document.COLUMN_MIME_TYPE to if (file.isDirectory) Document.MIME_TYPE_DIR else mimeType(file),
            Document.COLUMN_FLAGS to flags,
            Document.COLUMN_SIZE to if (file.isDirectory) null else file.length(),
            Document.COLUMN_LAST_MODIFIED to file.lastModified(),
        ))
    }

    private fun MatrixCursor.addRow(values: Map<String, Any?>) {
        newRow().apply {
            values.forEach { (column, value) ->
                if (getColumnIndex(column) >= 0) add(column, value)
            }
        }
    }

    private fun mimeType(file: File): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase(Locale.ROOT))
            ?: if (file.name in setOf("Makefile", "Dockerfile") || file.name.startsWith('.')) "text/plain"
            else "application/octet-stream"

    private fun notifyChanged(documentId: String, parentId: String) {
        appContext.contentResolver.apply {
            notifyChange(DocumentsContract.buildDocumentUri(authority, documentId), null)
            notifyChange(DocumentsContract.buildChildDocumentsUri(authority, parentId), null)
        }
    }

    private inline fun <T> io(block: () -> T): T = try {
        block()
    } catch (failure: IOException) {
        throw FileNotFoundException(failure.message).apply { initCause(failure) }
    }

    companion object {
        fun authority(context: Context): String = "${context.packageName}.documents"

        private val ROOT_COLUMNS = arrayOf(
            Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_ICON,
            Root.COLUMN_FLAGS, Root.COLUMN_MIME_TYPES, Root.COLUMN_AVAILABLE_BYTES,
        )
        private val DOCUMENT_COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_FLAGS, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
        )
    }
}
