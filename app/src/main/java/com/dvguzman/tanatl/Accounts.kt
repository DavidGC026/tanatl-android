package com.dvguzman.tanatl

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class ConnectionInfo(
    val id: String, val label: String, val provider: Provider, val host: String,
    val remembered: Boolean, val available: Boolean = true, val inPicker: Boolean = false
)

// Only metadata reaches the views. The full profile is decrypted on a worker for each operation.
@android.annotation.SuppressLint("UseKtx") // Each synchronous commit must report success to the worker.
class AccountStore(context: Context, private val temporary: ConcurrentHashMap<String, Account>) {
    private val prefs = context.getSharedPreferences("network_profiles", Context.MODE_PRIVATE)
    private val picker = context.getSharedPreferences("network_picker", Context.MODE_PRIVATE)
    private val resolver = context.contentResolver
    private val alias = "tanatl.red.v1"

    @Synchronized private fun key(create: Boolean): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) throw RemoteException("Vuelve a vincular la cuenta en este dispositivo.")
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }

    fun save(account: Account, remember: Boolean) {
        if (!remember) {
            temporary[account.id] = account
            return
        }
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(true))
            cipher.updateAAD(account.id.toByteArray())
            val json = JSONObject().put("label",account.label).put("provider",account.provider.name)
                .put("url",account.address).put("user",account.user).put("pwd",account.password).put("uid",account.uid)
                .put("key",account.fingerprint).put("mount",JSONArray(account.mount))
            val encrypted = cipher.iv + cipher.doFinal(json.toString().toByteArray())
            val stored = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            check(prefs.edit().putString(account.id, stored).commit())
            temporary.remove(account.id)
            if (picker.contains(account.id)) pickerChanged()
        } catch (_: Exception) {
            throw RemoteException("No se pudo guardar la conexión cifrada. Prueba a desactivar «Recordar» para usarla solo en esta sesión.")
        }
    }

    fun read(id: String): Account {
        temporary[id]?.let { return it }
        try {
            val saved = requireNotNull(prefs.getString(id, null))
            val bytes = Base64.decode(saved, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes, 0, 12))
            cipher.updateAAD(id.toByteArray())
            val json = JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
            val mount = json.optJSONArray("mount") ?: JSONArray()
            return Account(id, json.getString("label"), Provider.valueOf(json.getString("provider")),
                json.getString("url"), json.getString("user"), json.getString("pwd"), json.getString("uid"),
                json.optString("key"), List(mount.length()) { checkedSegment(mount.getString(it)) })
        } catch (_: Exception) {
            throw RemoteException("Esta conexión ya no está disponible. Elimínala de Tanatl y vuelve a agregarla.")
        }
    }

    fun info(id: String): ConnectionInfo = try {
        val a = read(id)
        ConnectionInfo(id, a.label, a.provider, a.host, !temporary.containsKey(id), inPicker=picker.contains(id))
    } catch (_: Exception) {
        ConnectionInfo(id, "Conexión no disponible", Provider.WEBDAV, "", true, false)
    }

    fun all() = (prefs.all.keys + temporary.keys).map { info(it) }.sortedBy { it.label.lowercase() }
    internal fun pickerUnits(): Map<String,String> = picker.all.keys.mapNotNull { id ->
        picker.getString(id,null)?.let { it to id }
    }.toMap()
    internal fun pickerAllows(grant: String, id: String) = picker.getString(id,null) == grant
    internal fun showInPicker(id: String, show: Boolean) {
        if (show == picker.contains(id)) return
        val change = picker.edit()
        if (show) {
            require(prefs.contains(id) && !temporary.containsKey(id))
            change.putString(id,java.util.UUID.randomUUID().toString())
        } else change.remove(id)
        if (!change.commit()) throw RemoteException("No se pudo actualizar el selector de Android.")
        pickerChanged()
    }
    private fun pickerChanged() {
        runCatching {
            resolver.notifyChange(android.provider.DocumentsContract.buildRootsUri(RemoteDocuments.AUTH),null)
        }
    }
    fun forget(id: String) {
        showInPicker(id,false)
        temporary.remove(id)
        if (prefs.contains(id) && !prefs.edit().remove(id).commit()) {
            throw RemoteException("No se pudo quitar la conexión del dispositivo.")
        }
    }
}
