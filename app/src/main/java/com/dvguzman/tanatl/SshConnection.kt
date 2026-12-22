package com.dvguzman.tanatl

import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.SecurityUtils
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import net.schmizz.sshj.userauth.UserAuthException
import java.io.IOException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.util.Base64
import javax.crypto.KeyAgreement

internal class UnknownSshHost(val pin: String) : IOException()

private class ServerVerifier(private val expected: String) : HostKeyVerifier {
    @Volatile var observed: String? = null
        private set

    override fun findExistingAlgorithms(hostname: String, port: Int) = emptyList<String>()

    override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
        val bytes = Buffer.PlainBuffer().putPublicKey(key).compactData
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val value = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(digest)
        observed = value
        return value == expected
    }
}

// SSHJ's desktop provider registration conflicts with the stripped BC provider on Android.
// Restrict negotiation to algorithms supported by this device's JCA providers.
private fun androidSshConfig(): DefaultConfig {
    SecurityUtils.setRegisterBouncyCastle(false)
    val curve = runCatching {
        KeyAgreement.getInstance("X25519")
        KeyPairGenerator.getInstance("X25519")
        KeyFactory.getInstance("X25519")
    }.isSuccess
    val ed = runCatching {
        KeyFactory.getInstance("Ed25519")
        Signature.getInstance("Ed25519")
    }.isSuccess
    return DefaultConfig().apply {
        setKeyExchangeFactories(keyExchangeFactories.filter {
            (!it.name.contains("25519") || curve) && !it.name.startsWith("mlkem")
        })
        keyAlgorithms = keyAlgorithms.filter {
            !it.name.contains("-cert-") && !it.name.startsWith("sk-") && (ed || !it.name.contains("ed25519"))
        }.sortedBy { if (it.name == "ecdsa-sha2-nistp256") 0 else 1 }
        setCipherFactories(cipherFactories.filter { it.name.startsWith("aes") })
    }
}

internal fun openSftp(account: Account): NetworkDrive {
    val location = sshLocation(account.address)
    val verifier = ServerVerifier(account.fingerprint)
    val ssh = SSHClient(androidSshConfig())
    try {
        ssh.connectTimeout = 10_000
        ssh.timeout = 30_000
        ssh.addHostKeyVerifier(verifier)
        checkCancelled()
        ssh.connect(location.host, location.port)
        checkCancelled()
        require(account.fingerprint.isNotEmpty() && account.fingerprint == verifier.observed)
        ssh.authPassword(account.user, account.password.toCharArray())
        checkCancelled()
        return SftpDrive(ssh, ssh.newSFTPClient(), location.base)
    } catch (error: Exception) {
        runCatching { ssh.close() }
        checkCancelled()
        val pin = verifier.observed
        when {
            pin != null && account.fingerprint.isEmpty() -> throw UnknownSshHost(pin)
            pin != null && pin != account.fingerprint ->
                throw RemoteException("Cambió la huella SSH. Se bloqueó la conexión. Verifica el servidor antes de agregarlo de nuevo.")
            error is UserAuthException ->
                throw RemoteException("No se aceptó el usuario o la contraseña. Comprueba que SSH permita ese acceso.")
            error is RemoteException || error is java.net.SocketException || error is java.net.UnknownHostException ||
                error is java.net.SocketTimeoutException -> throw error
            else -> throw RemoteException("No se pudo abrir SFTP. Revisa el puerto, la ruta y la configuración SSH del servidor.")
        }
    }
}
