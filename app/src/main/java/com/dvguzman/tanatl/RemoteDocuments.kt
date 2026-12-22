package com.dvguzman.tanatl

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore

/** Read-only, opt-in access through Android's system picker. Roots can be listed offline. */
class RemoteDocuments : DocumentsProvider() {
    companion object {
        const val AUTH = "com.dvguzman.tanatl.documents"
        private val ROOT_COLUMNS = arrayOf(Root.COLUMN_ROOT_ID,Root.COLUMN_DOCUMENT_ID,Root.COLUMN_TITLE,
            Root.COLUMN_ICON,Root.COLUMN_FLAGS,Root.COLUMN_SUMMARY,Root.COLUMN_MIME_TYPES)
        private val DOC_COLUMNS = arrayOf(Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,Document.COLUMN_FLAGS,Document.COLUMN_SIZE,Document.COLUMN_LAST_MODIFIED)
    }

    private val store by lazy { AccountStore(requireNotNull(context),ConcurrentHashMap()) }
    private val pipes = Semaphore(4)
    override fun onCreate() = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val result = MatrixCursor(projection ?: ROOT_COLUMNS)
        for ((grant,id) in store.pickerUnits()) {
            val info = store.info(id)
            if (!info.available || !info.remembered || !info.inPicker) continue
            result.addRow(result.columnNames.map {
                when (it) {
                    Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID -> grant
                    Root.COLUMN_TITLE -> info.label
                    Root.COLUMN_ICON -> R.drawable.app_icon
                    Root.COLUMN_FLAGS -> Root.FLAG_SUPPORTS_IS_CHILD
                    Root.COLUMN_SUMMARY -> "Tanatl · ${info.provider.title}"
                    Root.COLUMN_MIME_TYPES -> "*/*"
                    else -> null
                }
            })
        }
        result.setNotificationUri(requireNotNull(context).contentResolver,DocumentsContract.buildRootsUri(AUTH))
        return result
    }

    private fun MatrixCursor.document(route: DocumentRoute, entry: RemoteItem) {
        addRow(columnNames.map {
            when (it) {
                Document.COLUMN_DOCUMENT_ID -> route.id()
                Document.COLUMN_DISPLAY_NAME -> entry.name
                Document.COLUMN_MIME_TYPE -> if (entry.directory) Document.MIME_TYPE_DIR else mime(File(entry.name))
                Document.COLUMN_FLAGS -> 0
                Document.COLUMN_SIZE -> entry.size.takeIf { size -> !entry.directory && size >= 0 }
                Document.COLUMN_LAST_MODIFIED -> entry.modified.takeIf { stamp -> stamp > 0 }
                else -> null
            }
        })
    }

    private fun <T> unit(documentId: String, block: (DocumentRoute,Account) -> T): T {
        try {
            val route = DocumentRoute.parse(documentId)
            val id = store.pickerUnits()[route.grant] ?: throw FileNotFoundException()
            val account = store.read(id)
            if (!store.pickerAllows(route.grant,id)) throw FileNotFoundException()
            return block(route,account)
        } catch (_: Exception) {
            // Do not relay backend exceptions or private account details to other applications.
            throw FileNotFoundException("La unidad de Tanatl no está disponible.")
        }
    }

    private fun item(route: DocumentRoute, account: Account): RemoteItem {
        if (route.parts.isEmpty()) return RemoteItem(account.label,true,0)
        return account.openDrive().use { drive ->
            drive.list(route.parts.dropLast(1)).firstOrNull { it.name == route.parts.last() }
                ?: throw FileNotFoundException()
        }
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor =
        unit(documentId) { route,account ->
            MatrixCursor(projection ?: DOC_COLUMNS).apply { document(route,item(route,account)) }
        }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor =
        unit(parentDocumentId) { route,account ->
            val items = account.openDrive().use { it.list(route.parts) }
            val showHidden = requireNotNull(context).getSharedPreferences("tanatl",0).getBoolean("hidden",false)
            MatrixCursor(projection ?: DOC_COLUMNS).apply {
                for (entry in remoteListing(items,showHidden,Order.NAME)) {
                    val child = route.copy(parts=route.parts + checkedSegment(entry.name))
                    if (child.parts.size <= 64 && child.id().length <= 16384) document(child,entry)
                }
            }
        }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean = runCatching {
        val parent = DocumentRoute.parse(parentDocumentId)
        parent.contains(DocumentRoute.parse(documentId)) && store.pickerUnits().containsKey(parent.grant)
    }.getOrDefault(false)

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Solo lectura.")
        signal?.throwIfCanceled()
        return unit(documentId) { route,account ->
            val file = item(route,account)
            if (file.directory) throw FileNotFoundException()
            val copy = RemoteCopy(RemotePath(account.id,route.parts.dropLast(1)),file)
            val available = { signal?.isCanceled != true && store.pickerAllows(route.grant,account.id) }
            if (file.size >= 0) NetworkStreams.openReadOnly(requireNotNull(context),store,copy,available)
            else pipe(account,route.parts,file,available)
        }
    }

    // Some WebDAV servers omit size. In that case only sequential reading is available.
    private fun pipe(account: Account, path: List<String>, item: RemoteItem, available: () -> Boolean): ParcelFileDescriptor {
        if (!pipes.tryAcquire()) throw FileNotFoundException()
        val ends = try { ParcelFileDescriptor.createReliablePipe() }
        catch (error: Exception) { pipes.release(); throw error }
        kotlin.concurrent.thread(name="Tanatl documentos") {
            val output = ParcelFileDescriptor.AutoCloseOutputStream(ends[1])
            try {
                account.openDrive().use { drive ->
                    drive.read(path,item).use { input ->
                        val buffer = ByteArray(64*1024)
                        while (available()) {
                            val read = input.read(buffer)
                            if (read < 0) return@thread
                            if (!available()) break
                            output.write(buffer,0,read)
                        }
                        throw FileNotFoundException()
                    }
                }
            } catch (_: Exception) {
                runCatching { ends[1].closeWithError("Lectura interrumpida.") }
            } finally {
                runCatching { output.close() }
                pipes.release()
            }
        }
        return ends[0]
    }
}
