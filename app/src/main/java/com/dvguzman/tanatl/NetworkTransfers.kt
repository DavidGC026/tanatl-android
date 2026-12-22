package com.dvguzman.tanatl

import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.CREATE_NEW

data class RemoteCopy(val parent: RemotePath, val item: RemoteItem)
internal const val PREVIEW_LIMIT = 96L * 1024 * 1024

// Android may alias /data/user/0 to /data/data. Resolve only the trusted cache root,
// then require both the random directory and the file to match without following links.
internal fun previewFile(cache: File, file: File): File {
    val folder = requireNotNull(file.parentFile)
    require(folder.parentFile == cache && folder.name.matches(Regex("red-[0-9a-f-]{36}")))
    val expected = File(File(cache.canonicalFile, folder.name), checkedSegment(file.name))
    require(expected == file.canonicalFile && file.isFile)
    return expected
}

private fun validateCopyName(name: String) {
    checkedSegment(name)
    if (name.equals(Library.BIN, true)) throw RemoteException("El nombre está reservado para la papelera local.")
}

private class Progress(private val report: (String, Long) -> Unit, private val limit: Long = Long.MAX_VALUE) {
    private var count = 0
    private var total = 0L
    fun enter(name: String, depth: Int) {
        checkCancelled()
        if (depth > 64 || ++count > 20_000) throw RemoteException("Carpeta demasiado grande. Copia las subcarpetas por separado.")
        validateCopyName(name)
        report(name, total)
    }
    fun add(name: String, bytes: Long) {
        checkCancelled()
        if (bytes > limit - total) throw RemoteException("Este archivo es grande. Descárgalo para abrirlo.")
        total += bytes
        report(name,total)
    }
}

/** One staging directory per download, inside the destination filesystem. The final name is never replaced. */
fun NetworkDrive.download(
    folder: List<String>, item: RemoteItem, dest: File,
    limit: Long = Long.MAX_VALUE, report: (String, Long) -> Unit
): File {
    validateCopyName(item.name)
    if (Files.exists(File(dest, item.name).toPath(), NOFOLLOW_LINKS)) throw FileAlreadyExistsException(item.name)
    val status = Progress(report, limit)
    val staging = FileOps.mkdir(dest, ".tanatl-${java.util.UUID.randomUUID()}.part")
    fun copy(parent: List<String>, child: RemoteItem, dir: File, depth: Int) {
        status.enter(child.name, depth)
        val path = parent + child.name
        if (child.directory) {
            val out = FileOps.mkdir(dir, child.name)
            for (next in list(path)) copy(path, next, out, depth + 1)
        } else {
            if (child.size > limit) throw RemoteException("Este archivo es grande. Descárgalo para abrirlo.")
            val target = File(dir, child.name)
            var length = 0L
            read(path, child).use { input ->
                Files.newOutputStream(target.toPath(), CREATE_NEW).use { sink ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        status.add(child.name, n.toLong())
                        sink.write(buffer,0,n)
                        length += n
                    }
                }
            }
            if (child.size >= 0 && child.size != length) throw RemoteException("Se interrumpió la descarga. Inténtalo de nuevo.")
            if (child.modified > 0) target.setLastModified(child.modified)
        }
    }
    try {
        copy(folder, item, staging, 0)
        status.add(item.name,0)
        return FileOps.transfer(File(staging,item.name), dest, true)
    } finally {
        runCatching { FileOps.purge(staging) }
    }
}

/** Copies only. A local move must not become a delete when a remote service disconnects. */
fun NetworkDrive.uploadSelection(
    library: Library, entries: List<Entry>, dest: List<String>, report: (String, Long) -> Unit
) {
    val status = Progress(report)
    fun copy(item: Entry, directory: List<String>, depth: Int) {
        status.enter(item.name, depth)
        val source = library.currentItem(item)
        val path = directory + item.name
        if (item.dir) {
            val children = library.list(source, true)
            mkdir(path)
            for (entry in children) copy(entry, path, depth + 1)
        } else {
            Files.newInputStream(source.toPath(), NOFOLLOW_LINKS).use { input ->
                var previous = 0L
                upload(path, item.size, input) { now ->
                    status.add(item.name, now - previous)
                    previous = now
                    if (now == item.size) library.currentItem(item)
                }
            }
        }
    }
    val roots = topLevel(entries)
    val existing = list(dest).mapTo(mutableSetOf()) { it.name }
    for (item in roots) {
        if (!existing.add(item.name)) throw FileAlreadyExistsException(item.name)
        library.currentItem(item)
    }
    for (item in roots) copy(item, dest, 0)
}

/** Sequential playback reuses the open response. Seeking reopens just the requested range. */
class SeekReader(private val drive: NetworkDrive, private val copy: RemoteCopy) : java.io.Closeable {
    private var current: java.io.InputStream? = null
    private var position = 0L
    fun read(offset: Long, buffer: ByteArray, size: Int): Int {
        require(offset >= 0 && size in 0..buffer.size)
        val item = copy.item
        if (offset >= item.size || size == 0) return 0
        if (offset != position || current == null) {
            current?.close()
            current = drive.read(copy.parent.parts + item.name, item, offset)
            position = offset
        }
        val target = minOf(item.size-offset, size.toLong()).toInt()
        var count = 0
        while (count < target) {
            val n = requireNotNull(current).read(buffer,count,target-count)
            if (n <= 0) throw RemoteException("Se interrumpió la reproducción.")
            count += n
            position += n
        }
        return count
    }
    override fun close() { try { current?.close() } finally { drive.close() } }
}
