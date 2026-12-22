package com.dvguzman.tanatl

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.widget.*
import java.io.File
import java.util.concurrent.Future
import kotlin.math.roundToInt

data class PdfPage(val bitmap: Bitmap, val count: Int)
fun pdfPage(file: File, index: Int, maxWidth: Int, maxHeight: Int): PdfPage {
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
        PdfRenderer(fd).use { pdf ->
            pdf.openPage(index).use { page ->
                val ratio = minOf(maxWidth.toFloat() / page.width, maxHeight.toFloat() / page.height)
                val bitmap = createBitmap((page.width * ratio).roundToInt().coerceIn(1, maxWidth),
                    (page.height * ratio).roundToInt().coerceIn(1, maxHeight), Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                return PdfPage(bitmap, pdf.pageCount)
            }
        }
    }
}

val MainActivity.canInspect: Boolean get() = tv && config.screenWidthDp >= 880 &&
    config.screenHeightDp >= 500 && config.fontScale < 1.3f && route.page != Page.BIN

// The inspector never acquires focus. Postpone expensive decodes while the remote scrolls.
class Inspector(val host: MainActivity) {
    val layout = host.col().apply {
        background = host.surface(Dvg.rail, 14, Dvg.line)
        pad(16, 14)
    }
    private val art = FrameLayout(host)
    private val name = host.label("", 16, Dvg.ivory, true, 2)
    private val info = host.label("", 14, Dvg.soft, lines = 2)
    private val date = host.label("", 13, Dvg.muted, lines = 2)
    private val place = host.label("", 13, Dvg.muted, lines = 2)
    private var task: Future<*>? = null
    private var current: Entry? = null
    private var waiting: Runnable? = null
    init {
        layout.put(host.label("Vista previa", 15, Dvg.gold, true))
        layout.gap(10)
        layout.put(art, MATCH, 0, 1f)
        layout.gap(12)
        layout.put(name, MATCH)
        layout.gap(5)
        layout.put(info, MATCH)
        layout.gap(8)
        layout.put(date, MATCH)
        layout.gap(4)
        layout.put(place, MATCH)
    }

    fun clear() {
        waiting?.let { layout.removeCallbacks(it) }
        task?.cancel(true)
        current = null
    }

    fun focus(entry: Entry) {
        if (entry == current) return
        clear()
        current = entry
        name.text = entry.name
        info.text = if (entry.dir) "Carpeta" else "${entry.kind.title}  ·  ${bytes(entry.size)}"
        date.text = whenText(entry.modified)
        val parent = entry.file.parentFile
        place.text = host.library.folderLabel(parent)
        art.removeAllViews()
        val icon = host.picture(entry.icon())
        art.addView(icon, FrameLayout.LayoutParams(host.dp(100), host.dp(100), Gravity.CENTER))
        val work = Runnable {
            if (current != entry || !layout.isAttachedToWindow) return@Runnable
            task = host.io.submit {
                var text: String? = null
                var image: Bitmap? = null
                var detail: String? = null
                runCatching {
                    val file = host.library.checked(entry.file)
                    when (entry.kind) {
                        Kind.DIRECTORY -> {
                            val names = file.list() ?: return@runCatching
                            val n = names.count { it != Library.BIN && (host.hidden || !it.startsWith('.')) }
                            detail = "Carpeta  ·  ${count(n)}"
                        }
                        Kind.IMAGE -> image = decodeImage(file, 680)
                        Kind.TEXT, Kind.CODE -> {
                            // Dotfiles can hold credentials. Open them explicitly before showing their contents on TV.
                            if (entry.hidden) return@runCatching
                            val chars = CharArray(600)
                            val read = file.bufferedReader().use { it.read(chars) }
                            if (read > 0) text = String(chars, 0, read)
                        }
                        Kind.PDF -> {
                            val first = pdfPage(file, 0, 500, 580)
                            image = first.bitmap
                            detail = "PDF  ·  ${first.count} pág.  ·  ${bytes(entry.size)}"
                        }
                        else -> Unit
                    }
                }
                host.runOnUiThread {
                    if (current != entry || !layout.isAttachedToWindow) return@runOnUiThread
                    detail?.let { info.text = it }
                    image?.let { bitmap ->
                        icon.layoutParams = FrameLayout.LayoutParams(MATCH, MATCH)
                        icon.setImageBitmap(bitmap)
                    }
                    text?.let { sample ->
                        art.removeAllViews()
                        art.addView(host.label(sample, 13, Dvg.soft, lines = 9).apply {
                            gravity = Gravity.TOP
                            background = host.surface(Dvg.base, 8)
                            pad(10)
                        }, MATCH, MATCH)
                    }
                }
            }
        }
        waiting = work
        layout.postDelayed(work, 190)
    }
}
