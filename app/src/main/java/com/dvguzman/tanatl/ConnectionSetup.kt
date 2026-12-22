package com.dvguzman.tanatl

import android.app.Dialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ProgressBar
import androidx.core.net.toUri
import androidx.core.view.isVisible
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.Future

internal fun localServer(host: String): Boolean {
    val value = host.lowercase().trimEnd('.')
    if (value == "localhost" || value.startsWith("127.") || value == "::1") return false
    if (':' in value) return value.startsWith("fc") || value.startsWith("fd") || value.startsWith("fe80:")
    return '.' !in value || value.endsWith(".local") || value.endsWith(".lan") || value.endsWith(".home.arpa") ||
        value.startsWith("10.") || value.startsWith("192.168.") || value.startsWith("169.254.") ||
        value.startsWith("172.") && value.substringAfter('.').substringBefore('.').toIntOrNull() in 16..31
}

private fun loginCode(link: String): Bitmap {
    // Generate the QR entirely on-device. Only the short lived browser URL is in the image.
    val matrix = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 640, 640, mapOf(EncodeHintType.MARGIN to 4))
    val pixels = IntArray(matrix.width * matrix.height) {
        if (matrix[it % matrix.width, it / matrix.width]) Color.BLACK else Color.WHITE
    }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.RGB_565)
}

internal fun MainActivity.connectionField(hintText: String, secret: Boolean = false, url: Boolean = false) =
    EditText(this).apply {
        hint = hintText
        setHintTextColor(Dvg.muted)
        textSize = 16f
        setTextColor(Dvg.ivory)
        isSaveEnabled = false
        setSingleLine()
        minimumHeight = dp(48)
        pad(12, 9)
        background = states(Dvg.base, 10, Dvg.line, Dvg.base)
        inputType = InputType.TYPE_CLASS_TEXT or when {
            secret -> InputType.TYPE_TEXT_VARIATION_PASSWORD
            url -> InputType.TYPE_TEXT_VARIATION_URI
            else -> InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
            if (secret) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT
    }

fun MainActivity.newConnection(
    provider: Provider, manual: Boolean = false, address: String = "", alias: String = "", remember: Boolean = true,
    received: Account? = null
) {
    val next = provider == Provider.NEXTCLOUD
    val smb = provider == Provider.SMB
    val ssh = provider == Provider.SFTP
    val mount = received?.mount.orEmpty()
    var accepted = received?.takeIf { ssh && it.fingerprint.isNotEmpty() }
    val link = next && !manual
    val description = when {
        link -> if (tv) "Escanea el QR con tu teléfono y autoriza a Tanatl en tu nube."
            else "Autoriza a Tanatl en tu navegador o desde otro dispositivo con un QR."
        next -> "Usa una contraseña de aplicación de Nextcloud. Puedes crearla en Ajustes personales → Seguridad."
        ssh -> "Indica la IP o el nombre del servidor y la ruta. Sin ruta se abre la carpeta del usuario. Puerto predeterminado 22."
        smb -> "Usa una cuenta del equipo o NAS. Se requiere SMB 2 o 3 con firma."
        else -> "Usa la URL HTTPS de la carpeta WebDAV. Para una carpeta pública deja la cuenta en blanco."
    }
    var task: Future<*>? = null
    panel("Conectar · ${provider.title}", description) { dialog ->
        val server = connectionField(when {
            ssh -> "sftp://192.168.1.20/srv/peliculas"
            smb -> "smb://equipo/Carpeta"
            next -> "https://nube.ejemplo.com"
            else -> "https://servidor.ejemplo.com/dav/"
        }, url = true).apply { setText(address) }
        val title = connectionField("Ej. Archivos de casa").apply { setText(alias) }
        val user = connectionField(if (smb) "Usuario o DOMINIO\\usuario" else "Usuario")
        user.setText(received?.user.orEmpty())
        val pass = connectionField(if (next) "Contraseña de aplicación" else "Contraseña", secret = true)
        fun field(caption: String, v: View) {
            put(label(caption, 14, Dvg.soft, true, 2).apply { pad(3,4) }, MATCH)
            put(v, MATCH)
            gap(6)
        }
        field(if (smb) "Servidor y carpeta compartida" else if (ssh) "Servidor SSH y ruta" else if (next) "Dirección de Nextcloud" else "Dirección WebDAV", server)
        field("Nombre de la conexión · Opcional", title)
        if (!link) {
            field(if (smb) "Usuario del equipo" else "Usuario", user)
            field(if (next) "Contraseña de aplicación" else "Contraseña", pass)
        }
        val save = CheckBox(this@newConnection).apply {
            setText(R.string.remember_connection)
            textSize = 15f
            setTextColor(Dvg.ivory)
            buttonTintList = ColorStateList.valueOf(Dvg.gold)
            isChecked = remember
            minimumHeight = dp(48)
            isFocusable = true
            background = states()
        }
        put(save, MATCH)
        val note = label("", 14, Dvg.muted, lines = 3).apply { pad(4,2) }
        fun updateNote() {
            note.text = if (save.isChecked) "La conexión se guarda cifrada aquí."
                else "Solo durante esta sesión de Tanatl."
        }
        updateNote()
        save.setOnCheckedChangeListener { _, _ -> updateNote() }
        put(note, MATCH)
        val error = label("", 15, Dvg.danger, lines = 6).apply { pad(4,8); visibility = View.GONE }
        val busy = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        put(error,MATCH)
        put(busy,MATCH)
        gap(8)
        fun fail(text: String) {
            busy.visibility = View.GONE
            error.text = text
            error.visibility = View.VISIBLE
            error.post { error.requestRectangleOnScreen(android.graphics.Rect(0,0,error.width,error.height)) }
        }

        val trust = col()
        put(trust,MATCH)
        fun submit() {
            if (busy.isVisible) return
            val input = server.text.toString().trim()
            val host = try {
                when {
                    smb -> smbLocation(input).host
                    ssh -> sshLocation(input).host
                    else -> webAddress(input).host
                }
            } catch (_: Exception) {
                fail(if (smb) "Escribe un equipo y su carpeta, por ejemplo smb://equipo/Viajes."
                    else if (ssh) "Usa sftp://servidor:22/ruta y escribe tu usuario por separado."
                    else "Revisa la dirección HTTPS. No incluyas contraseñas ni parámetros.")
                server.requestFocus()
                return
            }
            val name = title.text.toString().trim().ifEmpty { host }
            val username = user.text.toString().trim()
            val password = pass.text.toString()
            if (!validProfileText(name,80)) {
                fail("Usa un nombre de hasta 80 caracteres."); title.requestFocus(); return
            }
            if (!link && (':' in username || !validProfileText(username,256) || password.length > 4096 ||
                ((smb || ssh || next || username.isNotEmpty() || password.isNotEmpty()) && (username.isBlank() || password.isEmpty())))) {
                fail("Revisa el usuario y la contraseña.")
                if (username.isBlank()) user.requestFocus() else pass.requestFocus()
                return
            }
            val persist = save.isChecked
            val url = if (smb || ssh) input else webAddress(input).toString()
            val pin = accepted?.takeIf { it.address == url }?.fingerprint.orEmpty()
            withNetworkPermission(smb || localServer(host)) {
                if (!dialog.isShowing) return@withNetworkPermission
                trust.removeAllViews()
                busy.visibility = View.VISIBLE
                error.visibility = View.GONE
                task = networkIo.submit {
                    try {
                        if (link) {
                            val cloud = Nextcloud(url)
                            val flow = cloud.begin()
                            val bitmap = loginCode(flow.login.toString())
                            runOnUiThread {
                                if (dialog.isShowing && !isDestroyed) {
                                    dialog.dismiss()
                                    authorizeCloud(cloud, flow, bitmap, name, persist, mount)
                                }
                            }
                        } else {
                            val login = Account(UUID.randomUUID().toString(), name, provider, url, username, password,
                                fingerprint = pin, mount = mount)
                            try {
                                validateAndConnect(dialog, if (next) Nextcloud(url).withUid(login) else login, persist)
                            } catch (challenge: UnknownSshHost) {
                                runOnUiThread {
                                    if (!dialog.isShowing || isDestroyed) return@runOnUiThread
                                    busy.visibility = View.GONE
                                    trust.removeAllViews()
                                    trust.put(label("Verifica la huella de $host antes de enviar tu contraseña.",15,Dvg.gold,true,4)
                                        .apply { pad(5,8) },MATCH)
                                    trust.put(label(challenge.pin,15,Dvg.ivory,lines=4).apply {
                                        typeface = android.graphics.Typeface.MONOSPACE
                                        pad(8,8)
                                        background = surface(Dvg.base,8)
                                    },MATCH)
                                    val accept = control(Glyph.SHIELD,"La huella coincide · Conectar",true,Dvg.gold,Dvg.wine) {
                                        accepted = login.pinned(challenge.pin)
                                        submit()
                                    }
                                    trust.gap(8)
                                    trust.put(accept,MATCH)
                                    accept.post {
                                        accept.requestFocus()
                                        trust.requestRectangleOnScreen(android.graphics.Rect(0,0,trust.width,trust.height))
                                    }
                                }
                            }
                        }
                    } catch (_: CancellationException) {
                    } catch (e: Exception) {
                        runOnUiThread { if (dialog.isShowing && !isDestroyed) fail(networkMessage(e)) }
                    }
                }
            }
        }
        pass.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { submit(); true } else false
        }
        put(control(if (link) Glyph.CLOUD else Glyph.CHECK, if (link) "Vincular Nextcloud" else "Probar y conectar",
            true, Dvg.ivory, Dvg.red) { submit() }, MATCH)
        if (next) {
            gap(5)
            put(control(Glyph.SHIELD, if (link) "Usar contraseña de aplicación" else "Vincular con QR", true, Dvg.gold) {
                dialog.dismiss()
                newConnection(provider, !manual, server.text.toString(), title.text.toString(), save.isChecked, received)
            }, MATCH)
        }
        put(control(Glyph.CLOSE, "Cancelar", true, Dvg.soft) { dialog.dismiss() }, MATCH)
        if (!link) dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.setOnDismissListener {
            task?.cancel(true)
            pass.text.clear()
            if (activeDialog === dialog) activeDialog = null
        }
    }
}

internal fun MainActivity.validateAndConnect(dialog: Dialog, account: Account, remember: Boolean) {
    account.openDrive().use { it.list(emptyList()) }
    checkCancelled()
    accounts.save(account, remember)
    runOnUiThread {
        if (!dialog.isShowing || isDestroyed) return@runOnUiThread
        dialog.dismiss()
        toast(if (remember) "Conexión guardada" else "Conexión temporal")
        openNetwork(RemotePath(account.id))
    }
}

private fun MainActivity.authorizeCloud(
    cloud: Nextcloud, flow: Challenge, qr: Bitmap, label: String, remember: Boolean, mount: List<String>
) {
    var task: Future<*>? = null
    panel("Vincular Nextcloud") { dialog ->
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val message = label("Escanea con tu teléfono y autoriza a Tanatl en ${cloud.base.host}.",16,Dvg.soft,lines=5)
        put(message,MATCH)
        gap(10)
        val art = android.widget.ImageView(context).apply {
            contentDescription = "Código QR para vincular Nextcloud"
            setImageBitmap(qr)
        }
        val side = dp(if (tv) 204 else 220)
        put(row().apply { gravity = Gravity.CENTER; put(art,side,side) },MATCH)
        gap(8)
        val status = label("Esperando autorización…",14,Dvg.gold,lines=5).apply { gravity = Gravity.CENTER }
        put(status,MATCH)
        gap(8)
        val browser = control(Glyph.OPEN, "Abrir en navegador", true, Dvg.ivory, Dvg.wine) {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW,flow.login.toString().toUri())) }
                .onFailure { toast("Usa la cámara de tu teléfono para escanear el código.") }
        }
        put(browser,MATCH)
        put(control(Glyph.CLOSE, "Cerrar", true, Dvg.soft) { dialog.dismiss() }, MATCH)
        dialog.setOnDismissListener {
            task?.cancel(true)
            if (activeDialog === dialog) activeDialog = null
        }
        task = networkIo.submit {
            try {
                val start = SystemClock.elapsedRealtime()
                while (SystemClock.elapsedRealtime() - start < 20 * 60_000) {
                    Thread.sleep(2000)
                    checkCancelled()
                    val account = cloud.poll(flow,label) ?: continue
                    runOnUiThread {
                        status.setText(R.string.checking_account)
                        art.visibility = View.GONE
                        browser.visibility = View.GONE
                    }
                    validateAndConnect(dialog, cloud.withUid(account).rooted(mount), remember)
                    return@submit
                }
                throw RemoteException("El código venció. Inicia una nueva vinculación.")
            } catch (_: InterruptedException) {
            } catch (_: CancellationException) {
            } catch (e: Exception) {
                runOnUiThread {
                    if (dialog.isShowing && !isDestroyed) {
                        art.visibility = View.GONE
                        browser.visibility = View.GONE
                        status.text = networkMessage(e)
                        status.setTextColor(Dvg.danger)
                    }
                }
            }
        }
    }
}
