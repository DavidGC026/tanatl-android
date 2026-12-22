package com.dvguzman.tanatl

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msdtyp.FileTime
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msfscc.fileinformation.FileBasicInformation
import com.hierynomus.msfscc.fileinformation.FileStandardInformation
import com.hierynomus.mssmb.SMB1NotSupportedException
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2Dialect
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.protocol.transport.PacketFactory
import com.hierynomus.protocol.transport.PacketHandlers
import com.hierynomus.protocol.transport.PacketReceiver
import com.hierynomus.protocol.transport.TransportException
import com.hierynomus.protocol.transport.TransportLayer
import com.hierynomus.smb.SMBPacket
import com.hierynomus.smb.SMBPacketData
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.auth.NtlmAuthenticator
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.paths.PathResolver
import com.hierynomus.smbj.session.SMB2GuestSigningRequiredException
import com.hierynomus.smbj.share.Directory
import com.hierynomus.smbj.share.DiskEntry
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.transport.TransportLayerFactory
import com.hierynomus.smbj.transport.tcp.direct.DirectTcpTransportFactory
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.FileAlreadyExistsException
import java.util.EnumSet
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.net.SocketFactory
import com.hierynomus.smbj.share.File as SmbFile

private const val CONNECT_TIMEOUT_MS = 10_000
private const val IO_TIMEOUT_SECONDS = 30L
private const val READ_BLOCK = 256 * 1024
private const val WRITE_BLOCK = 128 * 1024
private const val TRANSACT_BLOCK = 64 * 1024

// Un bloque de subida cabe entero en el búfer del sistema: así la escritura del socket no se queda
// bloqueada y quien limita la espera es el tiempo máximo de la respuesta.
private const val SEND_BUFFER = 4 * WRITE_BLOCK

private const val CONNECT_FAILED = "No se pudo conectar con el servidor"
private const val CONNECTION_LOST = "Se perdió la conexión con el servidor"
private const val GUEST_REJECTED = "El servidor solo ofrece acceso de invitado, que no se admite"
private const val LINK_REJECTED = "Los enlaces de la carpeta de red no se admiten"

/** Carpeta de red SMB2/3 autenticada y firmada. Conecta con la primera operación. */
class SmbDrive(private val account: Account) : NetworkDrive {
    private val location = smbLocation(account.address)
    private val verifiedFolders = HashSet<String>()
    private var sockets: SingleSocketFactory? = null
    private var connection: Connection? = null
    private var disk: DiskShare? = null
    private var closed = false

    override fun list(folder: List<String>): List<RemoteItem> {
        val parts = resolve(folder)
        checkFolders(parts.dropLast(1))
        return smb {
            val directory = openExisting(
                parts.smbPath(),
                SMB2CreateOptions.FILE_DIRECTORY_FILE,
                EnumSet.of(AccessMask.FILE_LIST_DIRECTORY, AccessMask.FILE_READ_ATTRIBUTES),
            )
            try {
                val items = ArrayList<RemoteItem>()
                for (info in directory as Directory) {
                    checkCancelled()
                    if (items.size >= 20_000) throw RemoteException("La carpeta tiene demasiados elementos.")
                    val name = info.fileName
                    val attributes = info.fileAttributes
                    if (attributes.has(FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT) || !isSafeName(name)) continue
                    val isDirectory = attributes.has(FileAttributes.FILE_ATTRIBUTE_DIRECTORY)
                    items += RemoteItem(
                        name = name,
                        directory = isDirectory,
                        size = if (isDirectory) 0L else info.endOfFile,
                        modified = millis(info.lastWriteTime),
                        hidden = name.startsWith(".") || attributes.has(FileAttributes.FILE_ATTRIBUTE_HIDDEN),
                    )
                }
                items
            } finally {
                closeQuietly(directory)
            }
        }
    }

    override fun read(path: List<String>, expected: RemoteItem, offset: Long): InputStream {
        val parts = resolve(path)
        if (expected.directory || path.lastOrNull() != expected.name) throw changedFile()
        checkFolders(parts.dropLast(1))
        return smb {
            val entry = openExisting(
                parts.smbPath(),
                SMB2CreateOptions.FILE_NON_DIRECTORY_FILE,
                EnumSet.of(AccessMask.FILE_READ_DATA, AccessMask.FILE_READ_ATTRIBUTES),
            )
            var ready = false
            try {
                val file = entry as SmbFile
                val stamp = stampOf(file)
                val sizeChanged = expected.size >= 0 && expected.size != stamp.size
                val dateChanged = expected.modified > 0 && stamp.modified > 0 && expected.modified != stamp.modified
                if (sizeChanged || dateChanged) throw changedFile()
                if (offset !in 0..stamp.size) throw RemoteException("La posición de lectura no es válida")
                SmbInput(file, stamp, offset).also { ready = true }
            } finally {
                if (!ready) closeQuietly(entry)
            }
        }
    }

    override fun mkdir(path: List<String>) {
        val parts = resolveNew(path)
        checkFolders(parts.dropLast(1))
        smb(parts.last()) {
            closeQuietly(
                share().open(
                    parts.smbPath(),
                    EnumSet.of(AccessMask.FILE_READ_ATTRIBUTES),
                    EnumSet.of(FileAttributes.FILE_ATTRIBUTE_DIRECTORY),
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_CREATE,
                    EnumSet.of(SMB2CreateOptions.FILE_DIRECTORY_FILE, SMB2CreateOptions.FILE_OPEN_REPARSE_POINT),
                ),
            )
        }
    }

    override fun upload(path: List<String>, length: Long, source: InputStream, progress: (Long) -> Unit) {
        val parts = resolveNew(path)
        val name = parts.last()
        val parent = parts.dropLast(1)
        val target = parts.smbPath()
        checkFolders(parent)
        if (smb(name) { exists(target) }) throw alreadyExists(name)

        val temporary = (parent + ".tanatl-${UUID.randomUUID()}.part").smbPath()
        var entry: DiskEntry? = null
        var discardTemporary = false
        try {
            val created = smb(name) {
                share().open(
                    temporary,
                    EnumSet.of(AccessMask.FILE_WRITE_DATA, AccessMask.FILE_READ_ATTRIBUTES, AccessMask.DELETE),
                    EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                    // Nadie más lee ni escribe; compartir DELETE permite limpiarlo aunque se pierda este identificador.
                    EnumSet.of(SMB2ShareAccess.FILE_SHARE_DELETE),
                    SMB2CreateDisposition.FILE_CREATE,
                    EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE, SMB2CreateOptions.FILE_OPEN_REPARSE_POINT),
                )
            }
            entry = created
            discardTemporary = true
            val file = smb(name) { created as SmbFile }
            val sent = transfer(file, name, length, source, progress)
            smb(name) {
                file.flush()
                if (stampOf(file).size != sent) throw incompleteUpload()
                checkCancelled()
                file.rename(target, false)
            }
            discardTemporary = false
        } finally {
            entry?.let { closeQuietly(it) }
            if (discardTemporary) discard(temporary)
        }
    }

    override fun close() {
        closed = true
        disconnect()
    }

    private fun transfer(
        file: SmbFile,
        name: String,
        length: Long,
        source: InputStream,
        progress: (Long) -> Unit,
    ): Long {
        val buffer = ByteArray(WRITE_BLOCK)
        var sent = 0L
        while (true) {
            var filled = 0
            while (filled < buffer.size) {
                checkCancelled()
                val count = source.read(buffer, filled, buffer.size - filled)
                if (count < 0) break
                filled += count
            }
            if (filled == 0) break
            if (length >= 0 && sent + filled > length) throw changedSource()
            checkCancelled()
            if (smb(name) { file.write(buffer, sent, 0, filled) } != filled.toLong()) throw incompleteUpload()
            sent += filled
            progress(sent)
        }
        if (sent == 0L) progress(0)
        if (length >= 0 && sent != length) throw changedSource()
        return sent
    }

    /** Borra por su nombre aleatorio: si el cambio de nombre llegó a aplicarse, no toca el archivo publicado. */
    private fun discard(temporary: String) {
        val current = disk ?: return
        // Con el hilo interrumpido SMBJ abandona cualquier espera, así que la marca se restaura después.
        val interrupted = Thread.interrupted()
        try {
            val entry = current.open(
                temporary,
                EnumSet.of(AccessMask.DELETE),
                null,
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN,
                EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE, SMB2CreateOptions.FILE_OPEN_REPARSE_POINT),
            )
            try {
                entry.deleteOnClose()
            } finally {
                entry.close()
            }
        } catch (ignored: RuntimeException) {
            // Se conserva el error original de la subida.
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    private fun exists(path: String): Boolean = try {
        closeQuietly(
            share().open(
                path,
                EnumSet.of(AccessMask.FILE_READ_ATTRIBUTES),
                null,
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN,
                EnumSet.of(SMB2CreateOptions.FILE_OPEN_REPARSE_POINT),
            ),
        )
        true
    } catch (error: SMBApiException) {
        when (error.status) {
            NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_NO_SUCH_FILE -> false
            else -> throw error
        }
    }

    /** Abre el propio elemento, nunca el destino de un enlace, y rechaza los puntos de reanálisis. */
    private fun openExisting(path: String, kind: SMB2CreateOptions, access: EnumSet<AccessMask>): DiskEntry {
        val entry = share().open(
            path,
            access,
            null,
            SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN,
            EnumSet.of(kind, SMB2CreateOptions.FILE_OPEN_REPARSE_POINT),
        )
        var accepted = false
        try {
            val attributes = entry.getFileInformation(FileBasicInformation::class.java).fileAttributes
            if (path.isNotEmpty() && attributes.has(FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT)) {
                throw RemoteException(LINK_REJECTED)
            }
            accepted = true
            return entry
        } finally {
            if (!accepted) closeQuietly(entry)
        }
    }

    /** El servidor sigue por su cuenta las uniones intermedias; por eso se revisa cada carpeta de la ruta. */
    private fun checkFolders(folders: List<String>) {
        for (depth in 1..folders.size) {
            val path = folders.take(depth).smbPath()
            if (path in verifiedFolders) continue
            checkCancelled()
            smb {
                closeQuietly(
                    openExisting(
                        path,
                        SMB2CreateOptions.FILE_DIRECTORY_FILE,
                        EnumSet.of(AccessMask.FILE_READ_ATTRIBUTES),
                    ),
                )
            }
            verifiedFolders += path
        }
    }

    private fun share(): DiskShare {
        if (closed) throw RemoteException("La conexión ya está cerrada")
        return disk ?: connect().also { disk = it }
    }

    private fun connect(): DiskShare {
        checkCancelled()
        val shareName = segment(location.share)
        val user = account.user.substringAfter('\\')
        val domain = account.user.substringBefore('\\', "")
        if (user.isBlank() || account.password.isEmpty()) throw RemoteException("Indica el usuario y la contraseña")

        val socketFactory = SingleSocketFactory()
        sockets = socketFactory
        var ready = false
        try {
            val config = SmbConfig.builder()
                .withDialects(
                    SMB2Dialect.SMB_3_1_1,
                    SMB2Dialect.SMB_3_0_2,
                    SMB2Dialect.SMB_3_0,
                    SMB2Dialect.SMB_2_1,
                    SMB2Dialect.SMB_2_0_2,
                )
                .withMultiProtocolNegotiate(false)
                .withSigningEnabled(true)
                .withSigningRequired(true)
                .withDfsEnabled(false)
                .withDirectoryLeasingEnabled(false)
                .withAuthenticators(NtlmAuthenticator.Factory())
                .withSocketFactory(socketFactory)
                .withTransportLayerFactory(GuardedTransportFactory)
                .withReadBufferSize(READ_BLOCK)
                .withWriteBufferSize(WRITE_BLOCK)
                .withTransactBufferSize(TRANSACT_BLOCK)
                .withTimeout(IO_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
            val opened = SMBClient(config).connect(location.host, location.port)
            connection = opened
            checkCancelled()
            val session = opened.authenticate(
                AuthenticationContext(user, account.password.toCharArray(), domain),
            )
            if (session.isGuest || session.isAnonymous) throw RemoteException(GUEST_REJECTED)
            // El cliente exige firma y deja que SMBJ gestione las sesiones cifradas de SMB3.
            val tree = session.connectShare(shareName) as? DiskShare
                ?: throw RemoteException("El recurso compartido no contiene archivos")
            // SMBJ sigue enlaces simbólicos aun sin DFS; el resolutor local lo impide.
            val local = DiskShare(tree.getSmbPath(), tree.getTreeConnect(), PathResolver.LOCAL)
            ready = true
            return local
        } catch (error: CancellationException) {
            throw error
        } catch (error: RemoteException) {
            throw error
        } catch (error: Exception) {
            throw translate(error, "", CONNECT_FAILED)
        } finally {
            if (!ready) disconnect()
        }
    }

    /** Cierre directo del transporte: el servidor libera la sesión y no se espera a uno que no responde. */
    private fun disconnect() {
        val openConnection = connection
        val openSockets = sockets
        connection = null
        sockets = null
        disk = null
        verifiedFolders.clear()
        try {
            openConnection?.close(true)
        } catch (ignored: Exception) {
            // El socket se cierra igualmente a continuación.
        } finally {
            openSockets?.close()
        }
    }

    private fun resolve(path: List<String>): List<String> = (location.base + path).map { segment(it) }

    private fun resolveNew(path: List<String>): List<String> {
        if (path.isEmpty()) throw RemoteException("Falta el nombre del elemento")
        val parts = resolve(path)
        if (parts.last().endsWith(".") || parts.last().endsWith(" ")) {
            throw RemoteException("El nombre no puede terminar en punto ni en espacio")
        }
        return parts
    }

    private inner class SmbInput(
        private val file: SmbFile,
        private val stamp: Stamp,
        private var next: Long,
    ) : InputStream() {
        private val buffer = ByteArray(READ_BLOCK)
        private var start = 0
        private var end = 0
        private var verified = false
        private var streamClosed = false

        override fun read(): Int {
            val single = ByteArray(1)
            return if (read(single, 0, 1) < 0) -1 else single[0].toInt() and 0xFF
        }

        override fun read(target: ByteArray, offset: Int, length: Int): Int {
            if (offset < 0 || length < 0 || length > target.size - offset) throw IndexOutOfBoundsException()
            if (streamClosed) throw RemoteException("La lectura ya está cerrada")
            if (length == 0) return 0
            checkCancelled()
            if (start == end && !fill()) return -1
            val count = minOf(length, end - start)
            System.arraycopy(buffer, start, target, offset, count)
            start += count
            return count
        }

        override fun available(): Int = if (streamClosed) 0 else end - start

        override fun close() {
            if (streamClosed) return
            streamClosed = true
            closeQuietly(file)
        }

        private fun fill(): Boolean {
            if (next >= stamp.size) {
                if (!verified && smb { stampOf(file) } != stamp) throw changedFile()
                verified = true
                return false
            }
            val wanted = minOf(buffer.size.toLong(), stamp.size - next).toInt()
            val count = smb { file.read(buffer, next, 0, wanted) }
            if (count <= 0) throw changedFile()
            next += count
            start = 0
            end = count
            return true
        }
    }
}

private data class Stamp(val size: Long, val modified: Long)

private fun stampOf(file: SmbFile) = Stamp(
    size = file.getFileInformation(FileStandardInformation::class.java).endOfFile,
    modified = millis(file.getFileInformation(FileBasicInformation::class.java).lastWriteTime),
)

// FileTime.toEpochMillis desborda con fechas extremas, incluida la fecha cero.
private fun millis(time: FileTime): Long =
    ((time.windowsTimeStamp - FileTime.WINDOWS_TO_UNIX_EPOCH) / FileTime.NANO100_TO_MILLI).coerceAtLeast(0L)

private fun Long.has(attribute: FileAttributes): Boolean = (this and attribute.value) != 0L

private fun List<String>.smbPath(): String = joinToString("\\")

/** Añade a la validación común lo que SMB interpreta: flujos alternativos, comodines y separadores. */
private fun segment(name: String): String {
    val checked = checkedSegment(name)
    if (checked.length > 255 || checked.any { it in "\\/:*?\"<>|" }) {
        throw RemoteException("El nombre contiene caracteres no admitidos o es demasiado largo")
    }
    return checked
}

private fun isSafeName(name: String): Boolean = try {
    segment(name)
    true
} catch (ignored: IllegalArgumentException) {
    false
} catch (ignored: RemoteException) {
    false
}

/** Envía el cierre sin esperar respuesta, de modo que también funciona con el hilo interrumpido. */
private fun closeQuietly(entry: DiskEntry) {
    try {
        entry.closeNoWait()
    } catch (ignored: RuntimeException) {
        // Al cerrar la conexión el servidor libera el identificador.
    }
}

private fun alreadyExists(name: String) =
    FileAlreadyExistsException(name, null, "Ya existe un elemento con ese nombre")

private fun changedFile() = RemoteException("El archivo cambió en el servidor; actualiza la carpeta")

private fun changedSource() = RemoteException("El archivo de origen cambió durante la subida")

private fun incompleteUpload() = RemoteException("El servidor no guardó el archivo completo")

private inline fun <T> smb(name: String = "", block: () -> T): T = try {
    block()
} catch (error: CancellationException) {
    throw error
} catch (error: RuntimeException) {
    throw translate(error, name, CONNECTION_LOST)
}

/** Los errores de SMBJ incluyen rutas y usuarios: solo se conserva el motivo, sin encadenar la causa. */
private fun translate(error: Throwable, name: String, fallback: String): Exception {
    checkCancelled()
    val causes = generateSequence<Throwable>(error) { it.cause }.take(10).toList()
    causes.filterIsInstance<SMBApiException>().firstOrNull()?.let { return statusError(it, name) }
    return RemoteException(
        when {
            causes.any { it is SMB2GuestSigningRequiredException } -> GUEST_REJECTED
            causes.any { it is SMB1NotSupportedException } -> "El servidor solo ofrece SMB1, que no se admite"
            causes.any { it is UnknownHostException } -> "No se encontró el servidor"
            causes.any { it is SocketTimeoutException || it is TimeoutException } -> "El servidor no responde"
            else -> fallback
        },
    )
}

private fun statusError(error: SMBApiException, name: String): Exception {
    val message = when (error.status) {
        NtStatus.STATUS_OBJECT_NAME_COLLISION -> return alreadyExists(name)
        NtStatus.STATUS_LOGON_FAILURE -> "Usuario o contraseña incorrectos"
        NtStatus.STATUS_PASSWORD_EXPIRED,
        NtStatus.STATUS_ACCOUNT_DISABLED,
        NtStatus.STATUS_LOGON_TYPE_NOT_GRANTED -> "La cuenta no puede iniciar sesión en el servidor"
        NtStatus.STATUS_ACCESS_DENIED,
        NtStatus.STATUS_PRIVILEGE_NOT_HELD -> "No tienes permiso para esta operación"
        NtStatus.STATUS_OBJECT_NAME_NOT_FOUND,
        NtStatus.STATUS_OBJECT_PATH_NOT_FOUND,
        NtStatus.STATUS_NO_SUCH_FILE,
        NtStatus.STATUS_NOT_FOUND -> "El elemento ya no existe"
        NtStatus.STATUS_BAD_NETWORK_NAME,
        NtStatus.STATUS_BAD_NETWORK_PATH,
        NtStatus.STATUS_NETWORK_NAME_DELETED -> "No se encontró el recurso compartido"
        NtStatus.STATUS_STOPPED_ON_SYMLINK,
        NtStatus.STATUS_IO_REPARSE_TAG_NOT_HANDLED,
        NtStatus.STATUS_PATH_NOT_COVERED -> LINK_REJECTED
        NtStatus.STATUS_SHARING_VIOLATION,
        NtStatus.STATUS_FILE_LOCK_CONFLICT,
        NtStatus.STATUS_DELETE_PENDING -> "El elemento está en uso"
        NtStatus.STATUS_DISK_FULL -> "No hay espacio suficiente en el servidor"
        NtStatus.STATUS_NOT_A_DIRECTORY -> "El elemento no es una carpeta"
        NtStatus.STATUS_FILE_IS_A_DIRECTORY -> "El elemento es una carpeta"
        NtStatus.STATUS_OBJECT_NAME_INVALID,
        NtStatus.STATUS_NAME_TOO_LONG -> "El servidor no admite ese nombre"
        NtStatus.STATUS_USER_SESSION_DELETED,
        NtStatus.STATUS_NETWORK_SESSION_EXPIRED -> "La sesión del servidor caducó"
        NtStatus.STATUS_IO_TIMEOUT -> "El servidor no responde"
        else -> when (error.statusCode) {
            0xC0000234L -> "La cuenta está bloqueada en el servidor" // STATUS_ACCOUNT_LOCKED_OUT
            0xC0000224L -> "Debes cambiar la contraseña de la cuenta" // STATUS_PASSWORD_MUST_CHANGE
            0xC0000044L -> "No hay espacio suficiente en el servidor" // STATUS_QUOTA_EXCEEDED
            0xC00000A2L -> "La carpeta de red es de solo lectura" // STATUS_MEDIA_WRITE_PROTECTED
            else -> "El servidor rechazó la operación"
        }
    }
    return RemoteException(message)
}

/** Permite una única conexión directa, así ninguna redirección puede llevar las credenciales a otro equipo. */
private class SingleSocketFactory : SocketFactory() {
    @Volatile
    private var socket: Socket? = null

    override fun createSocket(host: String, port: Int): Socket {
        if (socket != null) throw IOException("Conexión adicional rechazada")
        val created = Socket(Proxy.NO_PROXY)
        socket = created
        created.tcpNoDelay = true
        created.sendBufferSize = SEND_BUFFER
        created.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        return created
    }

    fun close() {
        try {
            socket?.close()
        } catch (ignored: IOException) {
            // Ya no queda nada que liberar.
        }
    }

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket = unsupported()
    override fun createSocket(host: InetAddress, port: Int): Socket = unsupported()
    override fun createSocket(host: InetAddress, port: Int, localHost: InetAddress, localPort: Int): Socket =
        unsupported()

    private fun unsupported(): Nothing = throw IOException("Tipo de conexión no admitido")
}

/**
 * Transporte TCP de SMBJ que trata una respuesta mal formada como error de conexión. Sin esto, la excepción
 * quedaría sin capturar en el hilo lector de SMBJ y Android cerraría la aplicación.
 */
private object GuardedTransportFactory : TransportLayerFactory<SMBPacketData<*>, SMBPacket<*, *>> {
    private val direct = DirectTcpTransportFactory<SMBPacketData<*>, SMBPacket<*, *>>()

    override fun createTransportLayer(
        handlers: PacketHandlers<SMBPacketData<*>, SMBPacket<*, *>>,
        config: SmbConfig,
    ): TransportLayer<SMBPacket<*, *>> {
        val receiver = object : PacketReceiver<SMBPacketData<*>> {
            override fun handle(packet: SMBPacketData<*>) = guarded { handlers.receiver.handle(packet) }
            override fun handleError(error: Throwable) = handlers.receiver.handleError(error)
        }
        val packets = object : PacketFactory<SMBPacketData<*>> {
            override fun read(data: ByteArray): SMBPacketData<*> = guarded { handlers.packetFactory.read(data) }
            override fun canHandle(data: ByteArray): Boolean = handlers.packetFactory.canHandle(data)
        }
        return direct.createTransportLayer(
            PacketHandlers<SMBPacketData<*>, SMBPacket<*, *>>(handlers.serializer, receiver, packets),
            config,
        )
    }

    private inline fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (error: RuntimeException) {
        throw TransportException(error)
    }
}
