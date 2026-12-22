package com.dvguzman.tanatl

import android.app.Dialog
import android.content.ClipData
import android.content.Intent
import android.graphics.*
import androidx.core.graphics.drawable.toDrawable
import android.view.*
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.util.concurrent.Future

fun MainActivity.sendFile(entry: Entry, share: Boolean) {
    val target = ShareProvider.uri(entry.file)
    val intent = if (share) {
        Intent(Intent.ACTION_SEND).setType(mime(entry.file)).putExtra(Intent.EXTRA_STREAM, target)
    } else Intent(Intent.ACTION_VIEW).setDataAndType(target, mime(entry.file))
    intent.clipData = ClipData.newRawUri(entry.name, target)
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        startActivity(Intent.createChooser(intent, if (share) "Compartir" else "Abrir con"))
    } catch (_: Exception) {
        message("Sin aplicación compatible", "No se encontró una aplicación para este tipo de archivo.")
    }
}

fun MainActivity.preview(entry: Entry, remote: RemoteCopy? = null) {
    when (entry.kind) {
        Kind.IMAGE, Kind.TEXT, Kind.CODE, Kind.PDF, Kind.VIDEO, Kind.AUDIO ->
            Viewer(this, entry, remote).show()
        else -> sendFile(entry, false)
    }
}

fun MainActivity.playRemote(copy: RemoteCopy) {
    val item = copy.item
    Viewer(this, Entry(java.io.File(item.name),item.kind,item.size,item.modified), copy).show()
}

private class Viewer(val host: MainActivity, val entry: Entry, val remote: RemoteCopy?) {
    private var stream: android.net.Uri? = null
    private val dialog = Dialog(host, android.R.style.Theme_Material_NoActionBar)
    private val canvas = FrameLayout(host)
    private val controls = host.row()
    private var task: Future<*>? = null
    private var player: VideoView? = null
    private var ticket = 0
    private var fitPage = true

    fun show() = with(host) {
        val box = col().apply {
            setBackgroundColor(Dvg.base)
            val top = row().apply {
                pad(10, 3)
                setBackgroundColor(Dvg.rail)
                put(control(Glyph.CLOSE, "Cerrar vista previa") { dialog.dismiss() })
                gap(8)
                put(label(entry.name, 17, Dvg.ivory, true), 0, WRAP, 1f)
                if (remote == null) {
                    put(control(Glyph.SHARE, "Compartir") { sendFile(entry, true) })
                    put(control(Glyph.OPEN, "Abrir con…", wide) { sendFile(entry, false) })
                } else put(control(Glyph.DOWNLOAD, "Guardar en Descargas", wide, Dvg.gold) {
                    dialog.dismiss()
                    downloadToDefault(remote)
                })
            }
            put(top, MATCH)
            put(canvas, MATCH, 0, 1f)
            controls.gravity = Gravity.CENTER
            put(controls, MATCH)
        }
        ViewCompat.setOnApplyWindowInsetsListener(box) { view, insets ->
            val system = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(system.left, system.top, system.right, system.bottom)
            insets
        }
        dialog.setContentView(box)
        dialog.window?.setBackgroundDrawable(Color.BLACK.toDrawable())
        dialog.setOnDismissListener {
            task?.cancel(true)
            player?.stopPlayback()
            stream?.let(NetworkStreams::forget)
            if (remote != null && entry.file.isAbsolute && entry.file.parentFile?.parentFile == cacheDir) {
                entry.file.delete()
                entry.file.parentFile?.delete()
            }
            canvas.removeAllViews()
            if (activeDialog === dialog) activeDialog = null
        }
        activeDialog?.dismiss()
        activeDialog = dialog
        dialog.show()
        if (entry.kind == Kind.VIDEO || entry.kind == Kind.AUDIO) play() else render(0)
    }

    private fun centered(view: View, w: Int = WRAP, h: Int = WRAP) {
        canvas.addView(view, FrameLayout.LayoutParams(w, h, Gravity.CENTER))
    }
    private fun failed() {
        canvas.removeAllViews()
        controls.removeAllViews()
        val reason = if (remote != null) "No se pudo abrir en línea. Puedes guardar el archivo en Descargas."
            else "No se pudo mostrar este archivo. Prueba «Abrir con…»."
        centered(host.label(reason, 16, Dvg.soft, lines = 4)
            .apply { pad(28); gravity = Gravity.CENTER })
        val open = if (remote == null) host.control(Glyph.OPEN, "Abrir con…", true, Dvg.gold, Dvg.card) { host.sendFile(entry, false) }
        else host.control(Glyph.DOWNLOAD, "Guardar en Descargas", true, Dvg.gold, Dvg.card) {
            dialog.dismiss()
            host.downloadToDefault(remote)
        }
        controls.put(open)
        open.requestFocus()
    }

    private fun render(page: Int) {
        task?.cancel(true)
        val version = ++ticket
        canvas.removeAllViews()
        centered(ProgressBar(host))
        task = host.io.submit {
            val preview = runCatching {
                val file = if (remote == null) host.library.checked(entry.file, allowRoot = false)
                    else previewFile(host.cacheDir,entry.file)
                when (entry.kind) {
                    Kind.PDF -> pdfPage(file, page, 1700, 2600).let { Rendered(it.bitmap, pages = it.count) }
                    Kind.IMAGE -> Rendered(bitmap = requireNotNull(decodeImage(file, 2560)))
                    else -> {
                        val text = file.bufferedReader(Charsets.UTF_8).use { reader ->
                            val chars = CharArray(128 * 1024)
                            var offset = 0
                            while (offset < chars.size) {
                                val n = reader.read(chars, offset, chars.size - offset)
                                if (n < 0) break
                                offset += n
                            }
                            String(chars, 0, offset) + if (reader.read() != -1) "\n\n[… Vista parcial …]" else ""
                        }
                        Rendered(text = text.ifEmpty { "Archivo vacío" })
                    }
                }
            }.getOrNull()
            host.runOnUiThread {
                if (dialog.isShowing && version == ticket) {
                    if (preview == null) failed() else display(preview, page)
                }
            }
        }
    }

    private fun display(rendered: Rendered, page: Int): Unit = with(host) {
        canvas.removeAllViews()
        controls.removeAllViews()
        if (rendered.text != null) {
            val scroll = ScrollView(host).apply {
                addView(label(rendered.text, 16, Dvg.ivory, lines = Int.MAX_VALUE).apply {
                    pad(24)
                    typeface = Typeface.MONOSPACE
                    setTextIsSelectable(!tv)
                    ellipsize = null
                    setLineSpacing(dp(3).toFloat(), 1f)
                }, MATCH, WRAP)
            }
            centered(scroll, MATCH, MATCH)
            scroll.requestFocus()
        } else {
            val image = ImageView(host).apply {
                contentDescription = entry.name
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageBitmap(rendered.bitmap)
                adjustViewBounds = true
            }
            if (entry.kind == Kind.PDF) {
                val scroll = ScrollView(host).apply {
                    isFillViewport = true
                    isFocusable = true
                    addView(image, MATCH, if (fitPage) MATCH else WRAP)
                }
                if (fitPage) {
                    scroll.removeView(image)
                    centered(image, MATCH, MATCH)
                    image.isFocusable = true
                    image.defaultFocusHighlightEnabled = false
                } else centered(scroll, MATCH, MATCH)
                val target = if (fitPage) image else scroll
                fun changeFit() {
                    fitPage = !fitPage
                    display(rendered, page)
                }
                image.setOnClickListener { changeFit() }
                target.setOnKeyListener { _, key, e ->
                    if (e.action != KeyEvent.ACTION_DOWN) false
                    else when (key) {
                        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_PAGE_UP ->
                            if (page > 0) { render(page - 1); true } else false
                        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_PAGE_DOWN ->
                            if (page + 1 < rendered.pages) { render(page + 1); true } else false
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            if (e.repeatCount == 0) changeFit()
                            true
                        }
                        else -> false
                    }
                }
                val prev = control(Glyph.BACK, "Página anterior") { render(page - 1) }
                val next = control(Glyph.MOVE, "Página siguiente") { render(page + 1) }
                prev.isEnabled = page > 0
                next.isEnabled = page + 1 < rendered.pages
                prev.alpha = if (prev.isEnabled) 1f else .3f
                next.alpha = if (next.isEnabled) 1f else .3f
                controls.put(prev)
                controls.put(label("${page + 1} de ${rendered.pages}", 16).apply { pad(18, 5) })
                controls.put(next)
                controls.put(control(Glyph.SEARCH, if (fitPage) "Ampliar" else "Ajustar", wide, Dvg.gold) {
                    changeFit()
                })
                if (tv) target.requestFocus()
            } else centered(image, MATCH, MATCH)
        }
    }

    private fun play() = with(host) {
        val media = VideoView(host)
        player = media
        centered(media, MATCH, MATCH)
        if (entry.kind == Kind.AUDIO) centered(picture(R.drawable.file_audio), dp(150), dp(150))
        val controller = MediaController(host)
        media.setMediaController(controller)
        media.keepScreenOn = true
        controller.setAnchorView(canvas)
        media.setOnErrorListener { _, _, _ -> failed(); true }
        media.setOnPreparedListener {
            if (!dialog.isShowing) return@setOnPreparedListener
            media.start()
            controller.show(3500)
        }
        media.setOnCompletionListener { controller.show(0) }
        val url = if (remote == null) ShareProvider.uri(entry.file)
            else NetworkStreams.register(accounts, remote).also { stream = it }
        media.setVideoURI(url)
        media.requestFocus()
    }

    private data class Rendered(val bitmap: Bitmap? = null, val text: String? = null, val pages: Int = 1)
}
