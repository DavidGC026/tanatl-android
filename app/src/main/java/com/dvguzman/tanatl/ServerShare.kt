package com.dvguzman.tanatl

import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket

internal data class Destination(val ip: InetAddress, val port: Int) {
    init {
        require(ip is Inet4Address && (ip.isSiteLocalAddress || ip.isLoopbackAddress) && port in 1024..65535)
    }
    override fun toString() = "${ip.hostAddress}:$port"

    companion object {
        // Numeric LAN addresses only. Never resolve a user-supplied name or a public host for pairing.
        fun parse(input: String): Destination {
            val pieces = input.trim().split(':')
            require(pieces.size == 2 && pieces[1].matches(Regex("[0-9]{4,5}")))
            val octets = pieces[0].split('.')
            require(octets.size == 4)
            val bytes = ByteArray(4) { index ->
                val part = octets[index]
                require(part.matches(Regex("0|[1-9][0-9]{0,2}")) && part.toInt() <= 255)
                part.toInt().toByte()
            }
            val ip = InetAddress.getByAddress(bytes)
            require(ip.isSiteLocalAddress)
            return Destination(ip,pieces[1].toInt())
        }
    }
}

// Only one account travels. An import never carries a local ID, Android grants or a persistence decision.
internal object SharedProfile {
    const val LIMIT = 32 * 1024

    fun encode(account: Account, secret: Boolean): ByteArray {
        val json = JSONObject()
            .put("v",1).put("type",account.provider.name).put("label",account.label)
            .put("address",account.address).put("user",account.user).put("mount",JSONArray(account.mount))
            .put("fingerprint",account.fingerprint)
        if (secret && account.password.isNotEmpty()) json.put("password",account.password)
        return json.toString().toByteArray().also { require(it.size in 1..LIMIT) }
    }

    fun decode(bytes: ByteArray): Account {
        require(bytes.size in 1..LIMIT)
        val json = JSONObject(String(bytes,Charsets.UTF_8))
        require(json.getInt("v") == 1)
        val provider = Provider.valueOf(json.getString("type"))
        val title = json.getString("label")
        val address = json.getString("address")
        val user = json.getString("user")
        val secret = json.optString("password")
        val pin = json.getString("fingerprint")
        val path = json.getJSONArray("mount")
        require(path.length() <= 64)
        val mount = List(path.length()) { checkedSegment(path.getString(it)) }
        require(title.isNotBlank() && validProfileText(title,80) && validProfileText(address,2048))
        require(validProfileText(user,256) && ':' !in user && secret.length <= 4096)
        require(provider == Provider.WEBDAV && secret.isEmpty() || user.isNotBlank())
        if (provider == Provider.SFTP) require(pin.matches(Regex("SHA256:[A-Za-z0-9+/]{43}")))
        else require(pin.isEmpty())
        val result = Account(UUID.randomUUID().toString(),title,provider,address,user,secret,fingerprint=pin,mount=mount)
        require(result.host.isNotEmpty()) // Reparse endpoints and reject embedded credentials before presenting a choice.
        return result
    }
}

private const val MAGIC = 0x544E4C01
private const val MAX_CERT = 4096
private const val WAIT_MS = 120_000
private const val HANDSHAKE_MS = 10_000

// Public key pin with 64 visible bits. A fresh key is generated for every invitation.
// Trust is established by the user comparing the two displays, never by discovery or an IP address.
private fun displayCode(certificate: X509Certificate): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(certificate.publicKey.encoded)
    return digest.take(8).joinToString("") { "%02X".format(it) }.chunked(4).joinToString("  ")
}

private fun DataInputStream.frame(limit: Int): ByteArray {
    val length = readInt()
    require(length in 1..limit)
    return ByteArray(length).also { readFully(it) }
}

private fun DataOutputStream.frame(data: ByteArray) {
    writeInt(data.size)
    write(data)
    flush()
}

internal class ServerShare(private val invitationMillis: Int = WAIT_MS) : Closeable {
    @Volatile private var closed = false
    @Volatile private var listener: ServerSocket? = null
    @Volatile private var link: Socket? = null

    override fun close() {
        closed = true
        runCatching { listener?.close() }
        runCatching { link?.close() }
    }

    private fun checkActive() {
        checkCancelled()
        if (closed) throw CancellationException()
    }

    fun receive(ip: InetAddress, ready: (Destination,String) -> Unit, connected: () -> Unit): Account {
        require(ip is Inet4Address && (ip.isSiteLocalAddress || ip.isLoopbackAddress))
        val key = HeldCertificate.Builder().commonName("Tanatl")
            .validityInterval(System.currentTimeMillis()-TimeUnit.MINUTES.toMillis(5),
                System.currentTimeMillis()+TimeUnit.MINUTES.toMillis(10)).ecdsa256().build()
        val credentials = HandshakeCertificates.Builder().heldCertificate(key).build()
        val server = ServerSocket()
        listener = server
        server.use {
            checkActive()
            server.bind(InetSocketAddress(ip,0),1)
            server.soTimeout = invitationMillis.coerceIn(1,WAIT_MS)
            ready(Destination(ip,server.localPort),displayCode(key.certificate))
            server.accept().use { socket ->
                link = socket
                server.close()
                checkActive()
                require(socket.inetAddress is Inet4Address && (socket.inetAddress.isSiteLocalAddress ||
                    (ip.isLoopbackAddress && socket.inetAddress.isLoopbackAddress)))
                socket.soTimeout = HANDSHAKE_MS
                // Only a fresh public certificate is sent outside TLS.
                DataOutputStream(socket.getOutputStream()).apply {
                    writeInt(MAGIC)
                    frame(key.certificate.encoded)
                }
                return secure(socket,credentials,false).use { tls ->
                    connected()
                    val bytes = DataInputStream(tls.inputStream).frame(SharedProfile.LIMIT)
                    val profile = try { SharedProfile.decode(bytes) } finally { bytes.fill(0) }
                    checkActive()
                    DataOutputStream(tls.outputStream).apply { writeInt(MAGIC); flush() }
                    profile
                }
            }
        }
    }

    fun send(to: Destination, authorize: (String) -> Boolean, profile: () -> ByteArray) {
        Socket().use { socket ->
            link = socket
            checkActive()
            socket.connect(InetSocketAddress(to.ip,to.port),HANDSHAKE_MS)
            socket.soTimeout = HANDSHAKE_MS
            val input = DataInputStream(socket.getInputStream())
            require(input.readInt() == MAGIC)
            val cert = CertificateFactory.getInstance("X.509").generateCertificate(
                input.frame(MAX_CERT).inputStream()
            ) as X509Certificate
            require(cert.publicKey.algorithm == "EC" && cert.subjectX500Principal == cert.issuerX500Principal)
            cert.verify(cert.publicKey)
            cert.checkValidity()
            val credentials = HandshakeCertificates.Builder().addTrustedCertificate(cert).build()
            secure(socket,credentials,true).use { tls ->
                require(tls.session.peerCertificates.single() == cert)
                if (!authorize(displayCode(cert))) throw CancellationException()
                checkActive()
                val bytes = profile()
                try {
                    require(bytes.size in 1..SharedProfile.LIMIT)
                    checkActive()
                    DataOutputStream(tls.outputStream).frame(bytes)
                } finally { bytes.fill(0) }
                tls.soTimeout = HANDSHAKE_MS
                require(DataInputStream(tls.inputStream).readInt() == MAGIC)
            }
        }
    }

    private fun secure(socket: Socket, credentials: HandshakeCertificates, client: Boolean): SSLSocket {
        val tls = credentials.sslSocketFactory().createSocket(socket,socket.inetAddress.hostAddress,socket.port,true) as SSLSocket
        tls.useClientMode = client
        tls.enabledProtocols = tls.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
        tls.soTimeout = HANDSHAKE_MS
        tls.startHandshake()
        tls.soTimeout = WAIT_MS
        return tls
    }
}
