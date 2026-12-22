package com.dvguzman.tanatl

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.CheckBox
import androidx.core.view.isVisible
import java.net.SocketTimeoutException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

private fun MainActivity.codeView() = label("",if (wide) 24 else 20,Dvg.gold,true,2).apply {
    typeface = Typeface.MONOSPACE
    pad(6,13)
    gravity = Gravity.CENTER
    background = surface(Dvg.base,12,Dvg.line)
    setAutoSizeTextTypeUniformWithConfiguration(dp(12),textSize.toInt().coerceAtLeast(dp(14)),1,
        android.util.TypedValue.COMPLEX_UNIT_PX)
}

private class Invitation(val host: MainActivity, val panel: Dialog) {
    val transfer = ServerShare()
    val nearby = LocalDiscovery(host)
    private var task: Future<*>? = null
    private val expire = Runnable { fail(SocketTimeoutException()) }

    init {
        host.pairingDialog = panel
        panel.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        panel.setOnDismissListener {
            host.rootView.removeCallbacks(expire)
            task?.cancel(true)
            nearby.close()
            transfer.close()
            if (host.pairingDialog === panel) host.pairingDialog = null
            if (host.activeDialog === panel) host.activeDialog = null
        }
    }

    fun ui(block: () -> Unit) {
        host.runOnUiThread {
            if (!host.isDestroyed && !host.isFinishing && panel.isShowing) block()
        }
    }

    fun launch(action: () -> Unit) {
        host.rootView.postDelayed(expire,120_000)
        task = host.networkIo.submit {
            try {
                transfer.use { action() }
            } catch (error: Exception) {
                ui { fail(error) }
            }
        }
    }

    private fun fail(error: Exception) {
        if (!panel.isShowing) return
        panel.dismiss()
        val message = when (error) {
            is SocketTimeoutException, is TimeoutException ->
                "La invitación venció. Vuelve a abrir «Recibir servidor» para generar otra."
            is RemoteException -> networkMessage(error)
            is javax.net.ssl.SSLException, is java.security.cert.CertificateException ->
                "No se pudo verificar el canal cifrado. Revisa la hora en ambos dispositivos y genera otra invitación."
            else -> "Revisa la IP y el puerto. Ambos dispositivos deben estar en la misma red y tener abierta la invitación."
        }
        host.message("Envío interrumpido",message)
    }
}

fun MainActivity.receiveServer() = withNetworkPermission(true) {
    panel("Recibir servidor") { dialog ->
        val invitation = Invitation(this@receiveServer,dialog)
        val name = label("Preparando la conexión…",18,Dvg.ivory,true,2)
        val ip = label("",17,Dvg.gold,true,2).apply { typeface = Typeface.MONOSPACE }
        val code = codeView()
        val status = label("En el otro dispositivo, abre las opciones de la conexión y pulsa «Compartir servidor con…».",15,Dvg.soft,lines=5)
        put(row().apply {
            put(picture(R.drawable.network),dp(52),dp(52))
            gap(12)
            put(col().apply { put(name,MATCH); gap(4); put(ip,MATCH) },0,WRAP,1f)
        },MATCH)
        gap(14)
        put(status,MATCH)
        gap(14)
        put(label("Código de verificación",14,Dvg.soft,true),MATCH)
        gap(7)
        put(code,MATCH,dp(60))
        gap(10)
        put(label("Invitación de un solo uso · 2 minutos",14,Dvg.muted,lines=2).apply { gravity = Gravity.CENTER },MATCH)
        gap(12)
        put(control(Glyph.CLOSE,"Cancelar",true,Dvg.soft,Dvg.card) { dialog.dismiss() },MATCH)
        invitation.launch {
            val address = lanAddress()
            val received = invitation.transfer.receive(address,{ endpoint,verification ->
                invitation.ui {
                    val service = "Tanatl " + (if (tv) "TV" else "Android") + " · " + endpoint.port.toString().takeLast(4)
                    name.text = service
                    ip.text = endpoint.toString()
                    code.text = verification
                    invitation.nearby.advertise(service,endpoint.port) { actual ->
                        invitation.ui { name.text = actual ?: "Conectar por IP" }
                    }
                }
            },{
                invitation.ui {
                    invitation.nearby.close()
                    status.setText(R.string.compare_at_receiver)
                }
            })
            invitation.ui {
                dialog.dismiss()
                importServer(received)
            }
        }
    }
}

private fun MainActivity.importServer(profile: Account) {
    val withSecret = profile.password.isNotEmpty()
    val path = if (profile.mount.isEmpty()) "" else "\nCarpeta inicial · " + profile.mount.joinToString(" / ")
    val detail = "${profile.provider.title}  ·  ${profile.address}$path"
    val note = if (withSecret) "Incluye la contraseña. Acepta solo si reconoces al remitente y al servidor."
        else "No incluye contraseña. Podrás iniciar sesión en este dispositivo."
    fun accept(remember: Boolean) {
        if (!withSecret) {
            newConnection(profile.provider,address=profile.address,alias=profile.label,remember=remember,received=profile)
            return
        }
        // Re-validate the server. Never use a UID sent by another device or enable document sharing on import.
        var task: Future<*>? = null
        panel("Conectando a ${profile.host}","Comprobando el acceso a la carpeta…") { dialog ->
            put(control(Glyph.CLOSE,"Cancelar",true,Dvg.soft,Dvg.card) { dialog.dismiss() },MATCH)
            dialog.setOnDismissListener {
                task?.cancel(true)
                if (activeDialog === dialog) activeDialog = null
            }
            task = networkIo.submit {
                try {
                    val account = if (profile.provider == Provider.NEXTCLOUD)
                        Nextcloud(profile.address).withUid(profile) else profile
                    validateAndConnect(dialog,account,remember)
                } catch (e: Exception) {
                    runOnUiThread {
                        if (dialog.isShowing && !isDestroyed) {
                            dialog.dismiss()
                            message("No se pudo conectar",networkMessage(e))
                        }
                    }
                }
            }
        }
    }
    val options = mutableListOf(Choice(Glyph.CLOSE,"Rechazar") {})
    if (withSecret) {
        options += Choice(Glyph.OPEN,"Conectar solo esta vez") { accept(false) }
        options += Choice(Glyph.SHIELD,"Conectar y guardar",Dvg.gold) { accept(true) }
    } else options += Choice(Glyph.CHECK,"Revisar y conectar",Dvg.gold) { accept(true) }
    menu("Recibir «${profile.label}»",options,"$detail\n\n$note")
}

fun MainActivity.shareServer(profile: ConnectionInfo, path: List<String> = emptyList()) =
    withNetworkPermission(true) {
        panel("Compartir servidor con…") { dialog ->
            val nearby = LocalDiscovery(this@shareServer)
            pairingDialog = dialog
            dialog.setOnDismissListener {
                nearby.close()
                if (pairingDialog === dialog) pairingDialog = null
                if (activeDialog === dialog) activeDialog = null
            }
            val folder = path.lastOrNull()?.let { "  ›  $it" }.orEmpty()
            put(label("${profile.label}$folder",17,Dvg.gold,true,3),MATCH)
            gap(8)
            put(label("En el destino, abre Red y nube y pulsa «Recibir servidor». Elige el dispositivo o escribe su IP y puerto.",15,Dvg.soft,lines=5),MATCH)
            gap(12)
            val status = label("Buscando dispositivos cercanos…",14,Dvg.muted,lines=3)
            put(status,MATCH)
            val results = col()
            put(results,MATCH)
            gap(10)
            val ip = connectionField("192.168.1.20:45321",url=true).apply {
                contentDescription = "IP y puerto de destino"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE or
                    android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
            }
            put(label("IP y puerto de destino",14,Dvg.soft,true))
            gap(6)
            put(ip,MATCH)
            gap(10)
            fun choose(to: Destination?) {
                if (to == null) {
                    status.setText(R.string.check_lan_ip)
                    status.setTextColor(Dvg.danger)
                    ip.requestFocus()
                    return
                }
                dialog.dismiss()
                compareServer(profile,path,to)
            }
            fun manual() = choose(runCatching { Destination.parse(ip.text.toString()) }.getOrNull())
            ip.setOnEditorActionListener { _,action,_ ->
                if (action == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { manual(); true } else false
            }
            put(control(Glyph.NEXT,"Conectar por IP",true,Dvg.gold,Dvg.wine) { manual() },MATCH)
            put(control(Glyph.CLOSE,"Cancelar",true,Dvg.soft) { dialog.dismiss() },MATCH)
            val tiles = mutableMapOf<String,View>()
            nearby.discover({ service,found ->
                runOnUiThread {
                    if (!dialog.isShowing || isDestroyed) return@runOnUiThread
                    val name = service.serviceName
                    tiles.remove(name)?.let { results.removeView(it) }
                    if (found && tiles.size < 10) {
                        val button = control(Glyph.TV,name,true,Dvg.gold,Dvg.card) {
                            status.setText(R.string.locating_receiver)
                            nearby.resolve(service) { dest ->
                                runOnUiThread { if (dialog.isShowing && !isDestroyed) choose(dest) }
                            }
                        }
                        tiles[name] = button
                        results.put(button,MATCH,WRAP,margin=dp(3))
                    }
                    status.text = if (tiles.isEmpty()) "Buscando dispositivos cercanos…" else "Dispositivos cercanos"
                }
            },{
                runOnUiThread { if (dialog.isShowing) status.setText(R.string.manual_pairing) }
            })
        }
    }

private fun MainActivity.compareServer(profile: ConnectionInfo, path: List<String>, target: Destination) {
    panel("Verifica el dispositivo") { dialog ->
        val invitation = Invitation(this@compareServer,dialog)
        val approval = CompletableFuture<Boolean>()
        val status = label("Conectando a $target…",15,Dvg.soft,lines=4)
        put(status,MATCH)
        val code = codeView()
        val choices = col().apply { isVisible = false }
        put(choices,MATCH)
        val secret = CheckBox(context).apply {
            setText(R.string.include_password)
            isChecked = false
            isSaveEnabled = false
            textSize = 16f
            buttonTintList = ColorStateList.valueOf(Dvg.gold)
            minimumHeight = dp(48)
            isFocusable = true
            background = states()
            setTextColor(Dvg.ivory)
        }
        val hint = label("",14,Dvg.soft,lines=5)
        fun disclosure() {
            hint.text = if (secret.isChecked)
                "El destino tendrá los permisos de tu cuenta, incluso fuera de la carpeta inicial. Solo para dispositivos de confianza."
            else "Solo se enviarán la dirección, la carpeta, el usuario y la configuración. El destino deberá iniciar sesión."
            hint.setTextColor(if (secret.isChecked) Dvg.danger else Dvg.soft)
        }
        secret.setOnCheckedChangeListener { _,_ -> disclosure() }
        disclosure()
        val send = control(Glyph.SHARE,"Coincide · Enviar",true,Dvg.ivory,Dvg.red) {
            if (code.text.isNotEmpty()) {
                choices.isVisible = false
                status.setText(R.string.sending_server)
                approval.complete(secret.isChecked)
            }
        }
        with(choices) {
            gap(10)
            put(code,MATCH,dp(58))
            gap(9)
            val selection = (listOf(profile.label) + path).joinToString("  ›  ")
            put(label("$selection  ·  ${profile.host}",15,Dvg.ivory,true,3),MATCH)
            put(secret,MATCH)
            put(hint,MATCH)
            gap(10)
            put(send,MATCH)
        }
        put(control(Glyph.CLOSE,"Cancelar",true,Dvg.soft) { dialog.dismiss() },MATCH)
        invitation.launch {
            var include = false
            invitation.transfer.send(target,{ pin ->
                invitation.ui {
                    status.text = getString(R.string.compare_at_sender,target.toString())
                    code.text = pin
                    choices.isVisible = true
                    if (tv) secret.requestFocus()
                }
                include = approval.get(120,TimeUnit.SECONDS)
                true
            },{
                val account = accounts.read(profile.id)
                val name = path.lastOrNull()?.takeIf { validProfileText(it,80) } ?: account.label
                val targetProfile = account.rooted(account.mount + path,name)
                SharedProfile.encode(targetProfile,include)
            })
            invitation.ui {
                dialog.dismiss()
                message("Servidor enviado","La conexión llegó a $target. Confirma en el otro dispositivo para abrirla.")
            }
        }
    }
}
