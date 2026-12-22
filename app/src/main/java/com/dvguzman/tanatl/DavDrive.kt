package com.dvguzman.tanatl

import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.file.FileAlreadyExistsException
import java.util.UUID
import java.util.concurrent.TimeUnit

internal val cloudClient by lazy {
    OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(12, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS).build()
}

internal const val CLIENT_LABEL = "Tanatl Android / 0.2.0"
internal fun Request.Builder.forTanatl() = header("User-Agent", CLIENT_LABEL)

internal fun Response.boundedText(limit: Int = 64 * 1024): String {
    val error = "La respuesta es demasiado grande. Abre una carpeta más pequeña."
    if (body.contentLength() > limit) throw RemoteException(error)
    val out = ByteArrayOutputStream()
    body.byteStream().use { input ->
        val buffer = ByteArray(16384)
        while (true) {
            checkCancelled()
            val n = input.read(buffer)
            if (n < 0) break
            if (out.size() + n > limit) throw RemoteException(error)
            out.write(buffer, 0, n)
        }
    }
    return out.toString("UTF-8")
}

internal fun Response.checkStatus(vararg codes: Int) {
    if (code in codes) return
    throw RemoteException(when (code) {
        401 -> "El servidor no aceptó el acceso. Revisa el usuario y la contraseña de aplicación."
        403 -> "La cuenta no tiene permiso para esta operación."
        404, 410 -> "No se encontró la ruta. Comprueba el servidor y la carpeta."
        405, 501 -> "Esta dirección no admite la operación WebDAV. Revisa la ruta."
        409 -> "No se encontró la carpeta de destino."
        412 -> "El archivo cambió en el servidor. Actualiza la carpeta."
        413 -> "El archivo supera el límite del servidor."
        416 -> "El servidor no permite reproducir desde esa posición."
        423 -> "El servidor tiene bloqueado el archivo."
        429 -> "Demasiadas solicitudes. Inténtalo más tarde."
        507 -> "No hay espacio suficiente en el servidor."
        in 300..399 -> "El servidor redirige la solicitud. Usa la dirección HTTPS definitiva."
        else -> "El servidor no pudo completar la operación (HTTP $code)."
    })
}

internal fun Request.Builder.authenticate(account: Account): Request.Builder {
    if (account.user.isNotEmpty()) {
        header("Authorization", Credentials.basic(account.user, account.password, Charsets.UTF_8))
    }
    return this
}

private val propfind = """<?xml version="1.0" encoding="utf-8"?>
    <d:propfind xmlns:d="DAV:"><d:prop>
      <d:resourcetype/><d:getlastmodified/><d:getcontentlength/><d:getetag/>
    </d:prop></d:propfind>""".toRequestBody("application/xml; charset=utf-8".toMediaType())

internal class DavDrive(
    private val account: Account, private val http: OkHttpClient = cloudClient
) : NetworkDrive {
    private val base = webAddress(account.address).let { server ->
        if (account.provider == Provider.NEXTCLOUD)
            server.childUrl(listOf("remote.php", "dav", "files", checkedSegment(account.uid)), true)
        else server
    }
    // OkHttp may reconnect a stale pooled socket only on read-only requests.
    private val reads = http.newBuilder().retryOnConnectionFailure(true).build()
    private fun request(url: HttpUrl) = Request.Builder().url(url).forTanatl().authenticate(account)
    private fun execute(request: Request.Builder): Response {
        checkCancelled()
        val call = request.build()
        val client = if (call.method == "GET" || call.method == "PROPFIND") reads else http
        return client.newCall(call).execute()
    }

    override fun list(folder: List<String>): List<RemoteItem> {
        val url = base.childUrl(folder, true)
        val req = request(url).header("Depth", "1").method("PROPFIND", propfind)
        return execute(req).use {
            it.checkStatus(207)
            parseListing(url, it.boundedText(8 * 1024 * 1024))
        }
    }

    override fun read(path: List<String>, expected: RemoteItem, offset: Long): InputStream {
        require(offset >= 0 && expected.name == path.last() && !expected.directory)
        val req = request(base.childUrl(path)).header("Accept-Encoding", "identity")
        if (offset > 0) req.header("Range", "bytes=$offset-")
        expected.etag?.let { req.header("If-Match", it) }
        val response = execute(req)
        try {
            if (offset == 0L) response.checkStatus(200)
            else {
                response.checkStatus(206)
                if (response.header("Content-Range")?.startsWith("bytes $offset-") != true)
                    throw RemoteException("El servidor devolvió una posición incorrecta.")
            }
            val bytes = response.body.contentLength()
            val tag = response.header("ETag")
            if ((expected.size >= 0 && bytes >= 0 && bytes != expected.size - offset) ||
                (expected.etag != null && tag != null && expected.etag != tag)) {
                throw RemoteException("El archivo cambió. Actualiza la carpeta.")
            }
            return object : FilterInputStream(response.body.byteStream()) {
                override fun close() = response.close()
            }
        } catch (e: Throwable) { response.close(); throw e }
    }

    override fun mkdir(path: List<String>) {
        require(path.isNotEmpty())
        execute(request(base.childUrl(path, true)).method("MKCOL", null)).use {
            if (it.code == 405 || it.code == 412) throw FileAlreadyExistsException(path.last())
            it.checkStatus(201)
        }
    }

    override fun upload(path: List<String>, length: Long, source: InputStream, progress: (Long) -> Unit) {
        require(length >= 0 && path.isNotEmpty())
        val destination = base.childUrl(path)
        val temp = base.childUrl(path.dropLast(1) + ".tanatl-${UUID.randomUUID()}.tmp")
        val bytes = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength() = length
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                val buffer = ByteArray(128 * 1024)
                var written = 0L
                while (true) {
                    checkCancelled()
                    val n = source.read(buffer)
                    if (n < 0) break
                    if (written + n > length) throw RemoteException("El tamaño del archivo cambió durante la subida.")
                    sink.write(buffer, 0, n)
                    written += n
                    progress(written)
                }
                if (written != length) throw RemoteException("El archivo quedó incompleto durante la lectura.")
            }
        }
        // Publish only a completed upload. MOVE with Overwrite:F protects the final name atomically.
        execute(request(temp).header("If-None-Match", "*").put(bytes)).use { it.checkStatus(201) }
        var published = false
        try {
            progress(length)
            execute(request(temp).method("MOVE", null).header("Destination", destination.toString())
                .header("Overwrite", "F")).use {
                if (it.code == 412) throw FileAlreadyExistsException(path.last())
                it.checkStatus(201)
                published = true
            }
        } finally {
            if (!published) runCatching {
                http.newCall(request(temp).delete().build()).execute().close()
            }
        }
    }
    override fun close() = Unit
}
