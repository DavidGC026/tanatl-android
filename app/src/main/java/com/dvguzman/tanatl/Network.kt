package com.dvguzman.tanatl

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.CancellationException

enum class Provider(val title: String) { NEXTCLOUD("Nextcloud"), WEBDAV("WebDAV"), SMB("Carpeta SMB"), SFTP("SSH / SFTP") }

// Deliberately not a data class. A profile's string representation must never contain credentials.
class Account(
    val id: String, val label: String, val provider: Provider, val address: String,
    val user: String, val password: String, val uid: String = "",
    val fingerprint: String = "", val mount: List<String> = emptyList()
) {
    val host get() = when (provider) {
        Provider.SMB -> smbLocation(address).host
        Provider.SFTP -> sshLocation(address).host
        else -> webAddress(address).host
    }
    fun named(name: String) = Account(id, name, provider, address, user, password, uid, fingerprint, mount)
    fun pinned(pin: String) = Account(id, label, provider, address, user, password, uid, pin, mount)
    fun rooted(parts: List<String>, name: String = label, newId: String = id) =
        Account(newId, name, provider, address, user, password, uid, fingerprint, parts.map(::checkedSegment))
}

data class RemoteItem(
    val name: String, val directory: Boolean, val size: Long = -1L, val modified: Long = 0L,
    val etag: String? = null, val serverHidden: Boolean = false
) {
    val hidden get() = serverHidden || name.startsWith('.')
    val kind get() = Kind.of(File(name), directory)
}

data class RemotePath(val id: String, val parts: List<String> = emptyList()) {
    fun child(name: String) = copy(parts = parts + checkedSegment(name))
}
data class SmbLocation(val host: String, val port: Int, val share: String, val base: List<String>)
class RemoteException(message: String) : IOException(message)

interface NetworkDrive : Closeable {
    fun list(folder: List<String>): List<RemoteItem>
    fun read(path: List<String>, expected: RemoteItem, offset: Long = 0): InputStream
    fun mkdir(path: List<String>)
    fun upload(path: List<String>, length: Long, source: InputStream, progress: (Long) -> Unit)
}

fun checkCancelled() {
    if (Thread.currentThread().isInterrupted) throw CancellationException()
}

internal fun validProfileText(value: String, max: Int) =
    value.length <= max && value.none { it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }

fun checkedSegment(name: String): String {
    FileOps.validateName(name)
    require(name.length <= 1024 && name.none { it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }) {
        "El nombre contiene caracteres no admitidos."
    }
    return name
}

internal fun rawSegments(rawPath: String): List<String> {
    val path = rawPath.removePrefix("/").removeSuffix("/")
    if (path.isEmpty()) return emptyList()
    return path.split('/').map {
        val decoded = URLDecoder.decode(it.replace("+", "%2B"), "UTF-8")
        require('\uFFFD' !in decoded) { "La dirección contiene texto no válido." }
        checkedSegment(decoded)
    }
}

private fun endpoint(input: String, scheme: String): URI {
    val text = input.trim()
    require(text.isNotEmpty() && text.length <= 2048 && text.none { it.isISOControl() || it == '\\' }) {
        "Escribe la dirección del servidor."
    }
    val value = if ("://" in text) text else "$scheme://$text"
    val uri = runCatching { URI(value.replace(" ", "%20")) }.getOrNull()
    require(uri != null && scheme.equals(uri.scheme, true) && !uri.rawAuthority.isNullOrBlank() &&
        uri.rawUserInfo == null && '@' !in uri.rawAuthority && uri.rawQuery == null && uri.rawFragment == null &&
        (uri.port == -1 || uri.port in 1..65535)) {
        if (scheme == "https") "Usa una dirección HTTPS sin credenciales, parámetros ni fragmentos."
        else if (scheme == "sftp") "Usa sftp://servidor:22/ruta sin usuario ni contraseña."
        else "Escribe el servidor y el recurso compartido, por ejemplo smb://equipo/Música."
    }
    return uri
}

// A missing path means the SSH account's home. An explicit slash means the server root.
data class SshLocation(val host: String, val port: Int, val base: List<String>?)

fun sshLocation(address: String): SshLocation {
    val text = address.trim().replaceFirst(Regex("^(sshfs|ssh)://", RegexOption.IGNORE_CASE), "sftp://")
    val uri = endpoint(text, "sftp")
    val host = uri.host?.removeSurrounding("[", "]")
    require(!host.isNullOrBlank() && '%' !in host && !uri.rawAuthority.endsWith(':')) {
        "Escribe una IP o nombre de equipo y un puerto válido."
    }
    val path = uri.rawPath
    return SshLocation(host, if (uri.port == -1) 22 else uri.port, if (path.isEmpty()) null else rawSegments(path))
}

fun webAddress(address: String): HttpUrl {
    val uri = endpoint(address, "https")
    val parts = rawSegments(uri.rawPath)
    val url = requireNotNull(uri.toString().toHttpUrlOrNull()) { "Dirección HTTPS no válida." }
    require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
        url.pathSegments.filter { it.isNotEmpty() } == parts) { "Revisa la dirección del servidor." }
    return url.newBuilder().apply {
        if (url.pathSegments.last().isNotEmpty()) addPathSegment("")
    }.build()
}

fun smbLocation(address: String): SmbLocation {
    val text = address.trim().replace('\\', '/').removePrefix("//")
    val uri = endpoint(text, "smb")
    val host = uri.host?.removeSurrounding("[", "]")
    require(!host.isNullOrBlank() && '%' !in host) { "Escribe la IP o el nombre del equipo." }
    val segments = rawSegments(uri.rawPath)
    require(segments.isNotEmpty()) { "Falta la carpeta compartida, por ejemplo smb://equipo/Música." }
    segments.forEach {
        require(!it.endsWith('.') && !it.endsWith(' ') && it.none { c -> c in ":*?\"<>|" }) {
            "Revisa los nombres de las carpetas de red."
        }
    }
    return SmbLocation(host, if (uri.port < 0) 445 else uri.port, segments.first(), segments.drop(1))
}

fun HttpUrl.childUrl(parts: List<String>, folder: Boolean = false): HttpUrl = newBuilder().apply {
    parts.forEach { addPathSegment(checkedSegment(it)) }
    if (folder && parts.isNotEmpty()) addPathSegment("")
}.build()

fun remoteListing(items: List<RemoteItem>, hidden: Boolean, order: Order, filter: String = ""): List<RemoteItem> {
    val words = normalized(filter.trim()).split(Regex("\\s+"))
    val collator = java.text.Collator.getInstance(Locale.forLanguageTag("es-MX"))
    val names = Comparator<RemoteItem> { a,b -> collator.compare(a.name, b.name) }
    val sort = when (order) {
        Order.NAME -> names
        Order.REVERSE -> names.reversed()
        Order.DATE -> compareByDescending<RemoteItem> { it.modified }.then(names)
        Order.SIZE -> compareByDescending<RemoteItem> { it.size }.then(names)
    }
    return items.filter {
        (hidden || !it.hidden) && (filter.isBlank() || words.all(normalized(it.name)::contains))
    }.sortedWith(compareBy<RemoteItem> { !it.directory }.then(sort))
}

// Surface only errors that we control. HTTP exceptions may include addresses or one-time tokens.
fun networkMessage(error: Throwable): String = when (error) {
    is RemoteException -> error.message ?: "No se pudo abrir la conexión."
    is java.nio.file.FileAlreadyExistsException -> "Ya existe un elemento con ese nombre. No se reemplazó."
    is javax.net.ssl.SSLException -> "No se pudo verificar la conexión HTTPS. Revisa el certificado y la fecha del equipo."
    is java.net.UnknownHostException -> "No se encontró el servidor. Revisa la dirección y la red."
    is java.net.SocketTimeoutException -> "El servidor tardó demasiado en responder."
    is java.net.ConnectException -> "No se pudo conectar. Comprueba la red, el servidor y el puerto."
    is CancellationException, is InterruptedException -> "Operación cancelada."
    is java.net.SocketException, is java.net.NoRouteToHostException -> "Se interrumpió la conexión. Revisa tu red y vuelve a intentar."
    else -> "No se pudo completar la operación. Revisa la conexión y los permisos."
}

internal fun Account.openDrive(): NetworkDrive {
    val root = mount.map(::checkedSegment)
    val drive = when (provider) {
        Provider.SMB -> SmbDrive(this)
        Provider.SFTP -> openSftp(this)
        Provider.NEXTCLOUD, Provider.WEBDAV -> DavDrive(this)
    }
    return if (root.isEmpty()) drive else MountedDrive(drive, root)
}

// A shortcut changes the starting directory. Only the server can restrict the account's permissions.
internal class MountedDrive(private val remote: NetworkDrive, private val root: List<String>) : NetworkDrive {
    override fun list(folder: List<String>) = remote.list(root + folder)
    override fun read(path: List<String>, expected: RemoteItem, offset: Long) =
        remote.read(root + path, expected, offset)
    override fun mkdir(path: List<String>) = remote.mkdir(root + path)
    override fun upload(path: List<String>, length: Long, source: InputStream, progress: (Long) -> Unit) =
        remote.upload(root + path, length, source, progress)
    override fun close() = remote.close()
}
