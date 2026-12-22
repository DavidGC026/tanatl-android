package com.dvguzman.tanatl

import com.hierynomus.sshj.sftp.RemoteResourceSelector
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.sftp.FileAttributes
import net.schmizz.sshj.sftp.FileMode
import net.schmizz.sshj.sftp.OpenMode
import net.schmizz.sshj.sftp.RemoteFile
import net.schmizz.sshj.sftp.RemoteResourceInfo
import net.schmizz.sshj.sftp.Response.StatusCode
import net.schmizz.sshj.sftp.SFTPClient
import net.schmizz.sshj.sftp.SFTPException
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.FileAlreadyExistsException
import java.util.EnumSet
import java.util.UUID

private const val SFTP_BLOCK = 32 * 1024
private const val SFTP_PIPELINE = 16
private const val SFTP_MAX_ENTRIES = 20_000
private const val SFTP_CHANGED = "El archivo cambió en el servidor. Actualiza la carpeta."

/** Operaciones sobre una conexión SFTP ya autenticada, que esta clase cierra. */
internal class SftpDrive(
    private val ssh: SSHClient,
    private val sftp: SFTPClient,
    private val base: List<String>?,
) : NetworkDrive {

    private val root: String by lazy(LazyThreadSafetyMode.NONE) {
        if (base != null) {
            walk("/", base)
        } else {
            val home = sftp.canonicalize(".")
            if (!home.startsWith("/")) throw RemoteException("El servidor no indicó una carpeta de inicio válida.")
            "/" + checkedNames(home.split('/').filter { it.isNotEmpty() }).joinToString("/")
        }
    }

    override fun list(folder: List<String>): List<RemoteItem> = sftpCall {
        val location = walk(root, folder)
        val items = ArrayList<RemoteItem>()
        var seen = 0
        // El selector no acumula entradas en la biblioteca y permite cortar carpetas enormes.
        sftp.ls(location, RemoteResourceSelector { entry ->
            checkCancelled()
            if (++seen > SFTP_MAX_ENTRIES) throw RemoteException("La carpeta tiene demasiados elementos.")
            remoteItem(entry)?.let { items.add(it) }
            RemoteResourceSelector.Result.CONTINUE
        })
        items
    }

    override fun read(path: List<String>, expected: RemoteItem, offset: Long): InputStream = sftpCall {
        if (expected.directory || expected.name != path.lastOrNull()) throw RemoteException(SFTP_CHANGED)
        val location = destination(path)
        val found = sftp.lstat(location)
        // Se comprueba antes de abrir: abrir una tubería o un dispositivo podría bloquear.
        if (found.type != FileMode.Type.REGULAR) throw RemoteException("Solo se pueden abrir archivos normales.")
        verify(expected, found)
        val file = sftp.open(location)
        try {
            val opened = file.fetchAttributes()
            verify(expected, opened)
            val size = if (opened.has(FileAttributes.Flag.SIZE)) opened.size else expected.size
            if (offset < 0 || size in 0 until offset) throw RemoteException("La posición está fuera del archivo.")
            SftpInput(file, offset, if (size < 0) -1L else size - offset)
        } catch (e: Throwable) {
            runCatching { file.close() }
            throw e
        }
    }

    override fun mkdir(path: List<String>) = sftpCall {
        val location = destination(path)
        createNew(location) { sftp.mkdir(location) }
    }

    override fun upload(path: List<String>, length: Long, source: InputStream, progress: (Long) -> Unit) = sftpCall {
        if (length < 0) throw RemoteException("No se conoce el tamaño del archivo de origen.")
        val target = destination(path)
        if (attributes(target) != null) throw FileAlreadyExistsException(path.last())
        val temp = child(target.substringBeforeLast('/').ifEmpty { "/" }, ".tanatl-${UUID.randomUUID()}.part")
        val file = createTemp(temp)
        var closed = false
        var published = false
        try {
            copy(source, file, length, progress)
            closed = true
            file.close()
            checkCancelled()
            // Sin flags: RENAME de SFTP v3, que no debe reemplazar el destino.
            createNew(target) {
                sftp.rename(temp, target)
                published = true
            }
        } finally {
            if (!published) discard(file.takeUnless { closed }, temp)
        }
    }

    override fun close() {
        runCatching { sftp.close() }
        runCatching { ssh.close() }
    }

    /** Baja por los segmentos con lstat; todos deben ser carpetas reales, nunca enlaces. */
    private fun walk(start: String, segments: List<String>): String =
        checkedNames(segments).fold(start) { parent, name ->
            child(parent, name).also { location ->
                when (sftp.lstat(location).type) {
                    FileMode.Type.DIRECTORY -> Unit
                    FileMode.Type.SYMLINK -> throw RemoteException("No se abren enlaces simbólicos.")
                    else -> throw RemoteException("La ruta no es una carpeta.")
                }
            }
        }

    /** Ruta del último segmento, con su carpeta ya comprobada. */
    private fun destination(path: List<String>): String {
        val names = checkedNames(path)
        if (names.isEmpty()) throw RemoteException("La ruta no es válida.")
        return child(walk(root, names.dropLast(1)), names.last())
    }

    private fun checkedNames(names: List<String>): List<String> = try {
        names.map { checkedSegment(it) }
    } catch (e: IllegalArgumentException) {
        throw RemoteException("La ruta no es válida.")
    }

    private fun child(parent: String, name: String) = if (parent == "/") "/$name" else "$parent/$name"

    /** Atributos sin seguir enlaces, o null si no existe. */
    private fun attributes(location: String): FileAttributes? = try {
        sftp.lstat(location)
    } catch (e: SFTPException) {
        if (e.statusCode != StatusCode.NO_SUCH_FILE && e.statusCode != StatusCode.NO_SUCH_PATH) throw e
        null
    }

    private fun remoteItem(entry: RemoteResourceInfo): RemoteItem? {
        val name = try {
            checkedSegment(entry.name)
        } catch (e: IllegalArgumentException) {
            return null
        }
        var attrs = entry.attributes
        if (attrs.type == FileMode.Type.UNKNOWN) attrs = attributes(entry.path) ?: return null
        val modified = if (attrs.has(FileAttributes.Flag.ACMODTIME)) attrs.mtime * 1000 else 0L
        return when (attrs.type) {
            FileMode.Type.DIRECTORY -> RemoteItem(name, true, 0L, modified)
            FileMode.Type.REGULAR -> {
                val size = if (attrs.has(FileAttributes.Flag.SIZE)) attrs.size.coerceAtLeast(-1L) else -1L
                RemoteItem(name, false, size, modified)
            }
            else -> null
        }
    }

    private fun verify(expected: RemoteItem, actual: FileAttributes) {
        val resized = expected.size >= 0 && actual.has(FileAttributes.Flag.SIZE) && actual.size != expected.size
        // SFTP v3 solo guarda segundos.
        val touched = expected.modified > 0 && actual.has(FileAttributes.Flag.ACMODTIME) &&
            actual.mtime != expected.modified / 1000
        if (resized || touched) throw RemoteException(SFTP_CHANGED)
    }

    /** Ejecuta una creación que no reemplaza y traduce las colisiones, incluso si aparecen a mitad. */
    private inline fun createNew(location: String, action: () -> Unit) {
        val name = location.substringAfterLast('/')
        if (attributes(location) != null) throw FileAlreadyExistsException(name)
        try {
            action()
        } catch (e: SFTPException) {
            // SFTP v3 informa las colisiones como un fallo genérico.
            if (e.statusCode != StatusCode.UNKNOWN && attributes(location) != null) {
                throw FileAlreadyExistsException(name)
            }
            throw e
        }
    }

    private fun createTemp(temp: String): RemoteFile =
        sftp.open(temp, EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.EXCL))

    private fun copy(source: InputStream, file: RemoteFile, length: Long, progress: (Long) -> Unit) {
        val packet = sftp.getSFTPEngine().subsystem.remoteMaxPacketSize - file.outgoingPacketOverhead
        val buffer = ByteArray(packet.coerceIn(1024, SFTP_BLOCK))
        val output = file.RemoteFileOutputStream(0L, SFTP_PIPELINE)
        var sent = 0L
        while (true) {
            checkCancelled()
            val count = readSource(source, buffer)
            if (count < 0) break
            if (count > length - sent) throw RemoteException("El archivo de origen cambió durante la subida.")
            output.write(buffer, 0, count)
            sent += count
            progress(sent)
        }
        if (sent == 0L) progress(0)
        if (sent != length) throw RemoteException("El archivo de origen cambió durante la subida.")
        output.flush()
        val stored = file.fetchAttributes()
        if (stored.has(FileAttributes.Flag.SIZE) && stored.size != length) {
            throw RemoteException("El servidor no guardó el archivo completo.")
        }
    }

    private fun readSource(source: InputStream, buffer: ByteArray): Int = try {
        source.read(buffer)
    } catch (e: RemoteException) {
        throw e
    } catch (e: IOException) {
        checkCancelled()
        throw RemoteException("No se pudo leer el archivo de origen.")
    }

    /** Borra el temporal propio. Aparta la interrupción para poder esperar la respuesta del servidor. */
    private fun discard(file: RemoteFile?, temp: String) {
        val interrupted = Thread.interrupted()
        runCatching { file?.close() }
        runCatching { sftp.rm(temp) }
        if (interrupted) Thread.currentThread().interrupt()
    }

    /** Lectura anticipada en bloques; [remaining] es -1 si se desconoce el tamaño. */
    private class SftpInput(
        private val file: RemoteFile,
        offset: Long,
        private var remaining: Long,
    ) : InputStream() {
        private val input = BufferedInputStream(
            file.ReadAheadRemoteFileInputStream(SFTP_PIPELINE, offset, remaining), SFTP_BLOCK,
        )
        private var closed = false

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int = sftpCall {
            if (closed) throw RemoteException("El archivo ya está cerrado.")
            if (len == 0) return 0
            if (remaining == 0L) return -1
            // Pedir más de un bloque por solicitud haría que el servidor la recorte.
            var limit = minOf(len, SFTP_BLOCK)
            if (remaining > 0) limit = minOf(limit.toLong(), remaining).toInt()
            val count = input.read(b, off, limit)
            if (count < 0 && remaining > 0) throw RemoteException(SFTP_CHANGED)
            if (count > 0 && remaining > 0) remaining -= count
            count
        }

        override fun close() {
            if (closed) return
            closed = true
            runCatching { file.close() }
        }
    }
}

/** Convierte los fallos de la biblioteca en mensajes sin rutas, credenciales ni causa original. */
private inline fun <T> sftpCall(action: () -> T): T = try {
    action()
} catch (e: RemoteException) {
    throw e
} catch (e: FileAlreadyExistsException) {
    throw e
} catch (e: IOException) {
    checkCancelled()
    throw RemoteException(
        when ((e as? SFTPException)?.statusCode) {
            StatusCode.NO_SUCH_FILE, StatusCode.NO_SUCH_PATH -> "El elemento ya no existe en el servidor."
            StatusCode.PERMISSION_DENIED, StatusCode.WRITE_PROTECT -> "No tienes permiso en el servidor."
            StatusCode.NO_SPACE_ON_FILESYSTEM, StatusCode.QUOTA_EXCEEDED -> "No queda espacio en el servidor."
            StatusCode.OP_UNSUPPORTED -> "El servidor no admite esta operación."
            null, StatusCode.UNKNOWN -> "Falló la comunicación con el servidor."
            else -> "El servidor rechazó la operación."
        },
    )
}
