package com.dvguzman.tanatl

import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.UUID

internal class Challenge(val login: HttpUrl, val endpoint: HttpUrl, val token: String)

internal class Nextcloud(
    address: String, private val http: OkHttpClient = cloudClient
) {
    val base = webAddress(address)

    // Never send a browser, poll token or app password to a different origin.
    private fun sameServer(address: String): HttpUrl {
        val url = address.toHttpUrlOrNull()
        if (url == null || url.scheme != base.scheme || url.host != base.host || url.port != base.port ||
            url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null ||
            !url.encodedPath.startsWith(base.encodedPath)) {
            throw RemoteException("Nextcloud respondió con otra dirección. Usa la URL HTTPS principal de tu nube.")
        }
        return url
    }

    fun begin(): Challenge {
        val url = base.childUrl(listOf("index.php","login","v2"))
        val req = Request.Builder().url(url).forTanatl().post(ByteArray(0).toRequestBody()).build()
        return http.newCall(req).execute().use {
            it.checkStatus(200)
            val json = JSONObject(it.boundedText())
            val poll = json.getJSONObject("poll")
            val token = poll.getString("token")
            val login = sameServer(json.getString("login"))
            val endpoint = sameServer(poll.getString("endpoint"))
            if (token.isBlank() || token.length > 2048 || !endpoint.encodedPath.endsWith("/login/v2/poll") ||
                !login.encodedPath.contains("/login/v2/flow/") || login.toString().length > 2048)
                throw RemoteException("El servidor no admite este método de vinculación.")
            Challenge(login, endpoint, token)
        }
    }

    fun poll(challenge: Challenge, label: String): Account? {
        val body = FormBody.Builder().add("token", challenge.token).build()
        val req = Request.Builder().url(sameServer(challenge.endpoint.toString())).forTanatl().post(body).build()
        return http.newCall(req).execute().use {
            if (it.code == 404) return null
            it.checkStatus(200)
            val json = JSONObject(it.boundedText())
            val server = webAddress(sameServer(json.getString("server").trimEnd('/') + "/").toString())
            if (server != base) throw RemoteException("La dirección de Nextcloud no coincide con la que elegiste.")
            val name = json.getString("loginName")
            val secret = json.getString("appPassword")
            require(name.isNotBlank() && ':' !in name && secret.isNotEmpty())
            Account(UUID.randomUUID().toString(), label, Provider.NEXTCLOUD, base.toString(), name, secret)
        }
    }

    // A login can be an email address. The DAV path needs the user's actual Nextcloud ID.
    fun withUid(account: Account): Account {
        require(account.provider == Provider.NEXTCLOUD && webAddress(account.address) == base)
        val url = base.childUrl(listOf("ocs","v2.php","cloud","user")).newBuilder()
            .addQueryParameter("format","json").build()
        val req = Request.Builder().url(url).forTanatl().authenticate(account)
            .header("OCS-APIRequest", "true").header("Accept", "application/json").build()
        return http.newCall(req).execute().use {
            it.checkStatus(200)
            val user = JSONObject(it.boundedText()).getJSONObject("ocs").getJSONObject("data")
            val uid = checkedSegment(user.getString("id"))
            Account(account.id, account.label, account.provider, account.address, account.user, account.password, uid, mount = account.mount)
        }
    }
}
