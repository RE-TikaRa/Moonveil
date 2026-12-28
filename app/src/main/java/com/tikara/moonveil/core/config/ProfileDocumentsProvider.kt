package com.tikara.moonveil.core.config

import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document as D
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.widget.Toast
import com.tikara.moonveil.R
import com.tikara.moonveil.core.profile.ProfileRepository
import com.tikara.moonveil.core.runtime.RuntimeLog
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class ProfileDocumentsProvider : DocumentsProvider() {
    private val app by lazy { requireNotNull(context).applicationContext }
    private val configs by lazy { ConfigRepository(app) }
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val root = "profiles"
    private val columns = arrayOf(D.COLUMN_DOCUMENT_ID, D.COLUMN_DISPLAY_NAME, D.COLUMN_MIME_TYPE,
        D.COLUMN_FLAGS, D.COLUMN_SIZE, D.COLUMN_LAST_MODIFIED)

    override fun onCreate() = true

    override fun queryRoots(projection: Array<out String>?) =
        MatrixCursor(projection ?: arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_ICON,
            Root.COLUMN_FLAGS, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY)).apply {
            newRow().add(Root.COLUMN_ROOT_ID, root).add(Root.COLUMN_DOCUMENT_ID, root)
                .add(Root.COLUMN_ICON, R.drawable.moonveil_icon)
                .add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY or Root.FLAG_SUPPORTS_IS_CHILD)
                .add(Root.COLUMN_TITLE, app.getString(R.string.app_name))
                .add(Root.COLUMN_SUMMARY, app.getString(R.string.profile_files))
        }

    private data class Entry(
        val id: String,
        val name: String,
        val document: ConfigDocument? = null,
        val file: File? = null,
        val path: String? = null,
        val cached: Boolean = false,
    ) {
        val writable get() = file != null && (path != null || document?.source?.remote != true)
    }

    private suspend fun resolve(id: String, parent: ConfigDocument? = null, cached: Map<String, File>? = null): Entry {
        if (id == root) return Entry(root, app.getString(R.string.app_name))
        if (!id.startsWith("$root/")) throw FileNotFoundException()
        val relative = id.removePrefix("$root/")
        val document = parent ?: configs.find(relative.substringBefore('/')) ?: throw FileNotFoundException()
        val name = relative.substringAfter('/', "")
        if (name.isEmpty()) return Entry(id, document.name, document)
        if (name == "config.${document.targetCore.configExtension}") {
            val snapshot = document.nativeSnapshotId ?: throw FileNotFoundException()
            return Entry(id, name, document, configs.snapshotFile(document, snapshot))
        }
        val label = name.substringAfterLast('/')
        document.files[name]?.let { return Entry(id, label, document, configs.snapshotFile(document, it), name) }
        val downloads = cached ?: configs.cachedFiles(document)
        downloads[name]?.let { return Entry(id, label, document, it, name, cached = true) }
        if (downloads.keys.any { it.startsWith("$name/") }) return Entry(id, label, document, path = name, cached = true)
        if (document.files.keys.none { it.startsWith("$name/") }) throw FileNotFoundException()
        return Entry(id, label, document, path = name)
    }

    private fun MatrixCursor.add(entry: Entry) {
        val type = when {
            entry.file == null -> D.MIME_TYPE_DIR
            entry.name.endsWith(".json") -> "application/json"
            entry.name.substringAfterLast('.') in setOf("dat", "mmdb", "mrs", "srs") -> "application/octet-stream"
            else -> "text/plain"
        }
        val flags = when {
            entry.id == root -> D.FLAG_DIR_BLOCKS_OPEN_DOCUMENT_TREE
            entry.cached -> if (entry.writable) D.FLAG_SUPPORTS_WRITE else 0
            entry.file == null && entry.path != null -> D.FLAG_SUPPORTS_RENAME or D.FLAG_SUPPORTS_DELETE
            !entry.writable -> 0
            entry.path == null -> D.FLAG_SUPPORTS_WRITE
            else -> D.FLAG_SUPPORTS_WRITE or D.FLAG_SUPPORTS_RENAME or D.FLAG_SUPPORTS_DELETE
        }
        newRow().add(D.COLUMN_DOCUMENT_ID, entry.id).add(D.COLUMN_DISPLAY_NAME, entry.name)
            .add(D.COLUMN_MIME_TYPE, type).add(D.COLUMN_FLAGS, flags)
            .add(D.COLUMN_SIZE, entry.file?.length()).add(D.COLUMN_LAST_MODIFIED, entry.file?.lastModified())
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?) = runBlocking(Dispatchers.IO) {
        MatrixCursor(projection ?: columns).apply { add(resolve(documentId)) }
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?) =
        runBlocking(Dispatchers.IO) {
            val parent = resolve(parentDocumentId)
            if (parent.file != null) throw FileNotFoundException()
            val document = parent.document
            MatrixCursor(projection ?: columns).apply {
                if (document == null) {
                    for (item in configs.library.first().documents) {
                        if (item.nativeSnapshotId != null || item.files.isNotEmpty()) add(Entry("$root/${item.id}", item.name))
                    }
                } else {
                    val prefix = parent.path?.let { "$it/" }.orEmpty()
                    if (prefix.isEmpty() && document.nativeSnapshotId != null) {
                        add(resolve("$parentDocumentId/config.${document.targetCore.configExtension}"))
                    }
                    val downloads = configs.cachedFiles(document)
                    val children = (document.files.keys + downloads.keys).filter { it.startsWith(prefix) }
                        .map { it.removePrefix(prefix).substringBefore('/') }.toSortedSet()
                    for (name in children) add(resolve("$parentDocumentId/$name", document, downloads))
                }
                setNotificationUri(app.contentResolver, DocumentsContract.buildChildDocumentsUri("${app.packageName}.files", parentDocumentId))
            }
        }

    override fun isChildDocument(parentDocumentId: String, documentId: String) =
        documentId.startsWith("$parentDocumentId/") && documentId.split('/').none { it.isEmpty() || it == "." || it == ".." }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
        runBlocking(Dispatchers.IO) {
            signal?.throwIfCanceled()
            val entry = resolve(documentId)
            val file = entry.file ?: throw FileNotFoundException()
            val access = ParcelFileDescriptor.parseMode(mode)
            if ('w' !in mode) return@runBlocking ParcelFileDescriptor.open(file, access)
            if (!entry.writable) throw FileNotFoundException("Read-only subscription")
            val document = requireNotNull(entry.document)
            val draft = File.createTempFile("profile-edit-", ".tmp", app.cacheDir)
            try {
                if (access and ParcelFileDescriptor.MODE_TRUNCATE == 0) {
                    file.inputStream().use { input -> draft.outputStream().use { input.copyTo(it) } }
                }
                ParcelFileDescriptor.open(draft, access, handler) { error ->
                    CoroutineScope(Dispatchers.IO).launch {
                        try {
                            if (error != null) throw error
                            if (entry.path == null) {
                                val text = draft.readBytes().decodeToString(throwOnInvalidSequence = true)
                                ProfileRepository(app).saveContent(document, text, "editor")
                            } else configs.putFile(document, entry.path, draft.readBytes())
                            notifyParent(documentId)
                        } catch (failure: Exception) {
                            val detail = RuntimeLog.redact(failure.message ?: failure.javaClass.simpleName)
                            RuntimeLog.append("error", detail)
                            handler.post { Toast.makeText(app, app.getString(R.string.external_edit_failed, detail), Toast.LENGTH_LONG).show() }
                        } finally {
                            draft.delete()
                        }
                    }
                }
            } catch (failure: Exception) {
                draft.delete()
                throw failure
            }
        }

    override fun deleteDocument(documentId: String) = runBlocking(Dispatchers.IO) {
        val entry = resolve(documentId)
        val document = requireNotNull(entry.document)
        if (entry.cached) throw FileNotFoundException()
        configs.changePath(document, entry.path ?: throw FileNotFoundException())
        notifyParent(documentId)
    }

    override fun renameDocument(documentId: String, displayName: String): String = runBlocking(Dispatchers.IO) {
        val entry = resolve(documentId)
        val document = requireNotNull(entry.document)
        if (entry.cached || entry.path == null || '/' in displayName) throw FileNotFoundException()
        val path = entry.path.removeSuffix(entry.name) + displayName
        try {
            configs.changePath(document, entry.path, path)
        } catch (error: IllegalArgumentException) {
            throw FileNotFoundException(error.message)
        }
        notifyParent(documentId)
        "$root/${document.id}/$path"
    }

    private fun notifyParent(id: String) {
        val children = DocumentsContract.buildChildDocumentsUri("${app.packageName}.files", id.substringBeforeLast('/'))
        app.contentResolver.notifyChange(children, null)
    }
}
