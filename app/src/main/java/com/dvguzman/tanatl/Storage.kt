package com.dvguzman.tanatl

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.util.UUID
import java.util.Locale

fun Context.hasAccess(): Boolean =
    if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
        checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

fun Context.volumes(): List<Volume> {
    val roots = mutableListOf<Volume>()
    if (hasAccess()) {
        @Suppress("DEPRECATION")
        val primary = Environment.getExternalStorageDirectory().canonicalFile
        roots += Volume(primary, "Almacenamiento interno")
        val manager = getSystemService(StorageManager::class.java)
        val mounted = manager.storageVolumes.filter {
            it.state == Environment.MEDIA_MOUNTED || it.state == Environment.MEDIA_MOUNTED_READ_ONLY
        }
        for (v in mounted.filterNot { it.isPrimary }) {
            val location = if (Build.VERSION.SDK_INT >= 30) v.directory
                else v.uuid?.takeIf { it.matches(Regex("[a-fA-F0-9-]+")) }?.let { File("/storage", it) }
            if (location != null && location.isDirectory && location.canRead()) {
                roots += Volume(location.canonicalFile, v.getDescription(this))
            }
        }
    }
    val local = File(filesDir, "Archivos")
    if (roots.isEmpty() || local.isDirectory) {
        if (!local.exists() && !local.mkdir()) throw IOException("No se pudo abrir el espacio de Tanatl.")
        roots += Volume(local.canonicalFile, "Espacio de Tanatl")
    }
    return roots.distinctBy { it.root }
}

data class Shortcut(val file: File, val title: String, val count: Int?)
data class Home(val dirs: List<Shortcut>, val recent: List<Entry>, val total: Long, val free: Long)

val quickFolders = listOf("Download" to "Descargas", "Pictures" to "Imágenes", "Movies" to "Videos",
        "Music" to "Música", "Documents" to "Documentos", "DCIM" to "Cámara")

fun Library.folderLabel(dir: File?): String {
    if (dir == null) return ""
    volumes.find { it.root == dir }?.let { return it.label }
    if (dir.parentFile == volumes.first().root) {
        quickFolders.firstOrNull { it.first == dir.name }?.let { return it.second }
    }
    return dir.name
}

fun Context.home(library: Library, hidden: Boolean): Home {
    val root = library.volumes.first().root
    val candidates = LinkedHashSet<File>()
    val folders = quickFolders.map { (path, title) ->
        val dir = File(root, path)
        val items = runCatching { library.checked(dir).list() }.getOrNull()
        var n = 0
        items?.forEach { name ->
            if ((hidden || !name.startsWith('.')) && !name.equals(Library.BIN, true)) {
                if (n < 400) candidates.add(File(dir, name))
                n++
            }
        }
        Shortcut(dir, title, if (items != null || !dir.exists()) n else null)
    }
    root.listFiles()?.take(400)?.let { candidates.addAll(it) }
    if (hasAccess()) {
        // MediaStore includes nested camera folders without walking every volume on launch.
        runCatching {
            val args = Bundle().apply {
                putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, 100)
                putStringArray(android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.MediaColumns.DATE_MODIFIED))
                putInt(android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION, android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
            }
            contentResolver.query(MediaStore.Files.getContentUri("external"),
                arrayOf(MediaStore.MediaColumns.DATA), args, null)?.use { cursor ->
                var left = 100
                while (left-- > 0 && cursor.moveToNext()) cursor.getString(0)?.let { candidates.add(File(it)) }
            }
        }
    }
    val recent = candidates.asSequence().filter { f ->
        val relative = f.path.removePrefix(root.path)
        !relative.startsWith("/Android/") && !relative.contains("/${Library.BIN}/") &&
            (hidden || !relative.contains("/."))
    }.mapNotNull { library.inspect(it, hidden) }.filterNot { it.dir }
        .sortedByDescending { it.modified }.filter { runCatching { library.checked(it.file) }.isSuccess }
        .take(40).toList()
    return Home(folders, recent, root.totalSpace, root.usableSpace)
}

fun Context.importFile(uri: Uri, directory: File, onProgress: (Long) -> Unit): File {
    require(uri.scheme == "content" && uri.authority != ShareProvider.AUTH) { "Origen no disponible." }
    val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: "Archivo importado"
    FileOps.validateName(name)
    require(!name.equals(Library.BIN, true)) { "Nombre reservado para la papelera." }
    val folder = FileOps.mkdir(directory, ".tanatl-import-${UUID.randomUUID()}")
    val temp = File(folder, name)
    try {
        val input = contentResolver.openInputStream(uri) ?: throw IOException("No se pudo abrir el archivo.")
        input.use {
            Files.newOutputStream(temp.toPath(), CREATE_NEW).use { output ->
                val buffer = ByteArray(65536)
                var bytes = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n == -1) break
                    output.write(buffer, 0, n)
                    bytes += n
                    onProgress(bytes)
                }
            }
        }
        return FileOps.transfer(temp, directory, true, onProgress)
    } finally {
        temp.delete()
        folder.delete()
    }
}

fun mime(file: File): String = MimeTypeMap.getSingleton()
    .getMimeTypeFromExtension(file.extension.lowercase(Locale.ROOT)) ?: "application/octet-stream"

// A narrow, read-only grant to the selected file. No broad root-path or prefix grants.
class ShareProvider : ContentProvider() {
    companion object {
        const val AUTH = "com.dvguzman.tanatl.files"
        fun uri(file: File): Uri = Uri.Builder().scheme("content").authority(AUTH)
            .appendPath(file.parent).appendPath(file.name).build()
    }

    override fun onCreate() = true
    private fun resolve(uri: Uri): File {
        if (uri.authority != AUTH || uri.pathSegments.size != 2) throw FileNotFoundException()
        val file = File(uri.pathSegments[0], uri.pathSegments[1])
        if (!file.isFile || uri != Companion.uri(file)) throw FileNotFoundException()
        return Library(requireNotNull(context).volumes()).checked(file, allowRoot = false)
    }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Solo lectura")
        if (uri.pathSegments.firstOrNull() == "stream") return NetworkStreams.descriptor(requireNotNull(context),uri)
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun getType(uri: Uri) = mime(File(uri.lastPathSegment.orEmpty()))
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val file = resolve(uri)
        val columns = projection?.toList() ?: listOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns.toTypedArray()).apply {
            addRow(columns.map {
                when (it) {
                    OpenableColumns.DISPLAY_NAME -> file.name
                    OpenableColumns.SIZE -> file.length()
                    else -> null
                }
            })
        }
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
