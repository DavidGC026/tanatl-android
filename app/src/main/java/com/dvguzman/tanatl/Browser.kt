package com.dvguzman.tanatl

import androidx.core.content.edit
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import android.util.LruCache
import android.view.*
import android.widget.*
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.util.concurrent.*

fun decodeImage(file: File, limit: Int): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    if (options.outWidth <= 0 || options.outHeight <= 0) return null
    options.inJustDecodeBounds = false
    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > limit)
        options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
    val bitmap = BitmapFactory.decodeFile(file.path, options) ?: return null
    val angle = runCatching {
        when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
            6 -> 90f
            3 -> 180f
            8 -> 270f
            else -> 0f
        }
    }.getOrDefault(0f)
    if (angle == 0f) return bitmap
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height,
        Matrix().apply { postRotate(angle) }, true)
}

class Thumbnails {
    private val cache = object : LruCache<String, Bitmap>(8192) {
        override fun sizeOf(key: String, value: Bitmap) = (value.byteCount / 1024).coerceAtLeast(1)
    }
    private val worker = ThreadPoolExecutor(2, 2, 12L, TimeUnit.SECONDS, ArrayBlockingQueue(48),
        ThreadPoolExecutor.DiscardOldestPolicy()).apply { allowCoreThreadTimeOut(true) }
    fun load(image: ImageView, entry: Entry) {
        val key = "${entry.file}:${entry.modified}:${entry.size}"
        image.tag = key
        image.scaleType = ImageView.ScaleType.FIT_CENTER
        image.setImageResource(entry.icon())
        if (entry.kind != Kind.IMAGE || entry.origin != null) return
        fun bind(bitmap: Bitmap) {
            if (image.tag != key) return
            image.scaleType = ImageView.ScaleType.CENTER_CROP
            image.setImageBitmap(bitmap)
        }
        cache[key]?.let { bind(it); return }
        worker.execute {
            val bitmap = runCatching { decodeImage(entry.file, 360) }.getOrNull() ?: return@execute
            cache.put(key, bitmap)
            image.post { bind(bitmap) }
        }
    }
    fun clear() { cache.evictAll(); worker.queue.clear() }
    fun close() { worker.shutdownNow(); clear() }
}

open class HoldActionLayout(context: android.content.Context) : LinearLayout(context) {
    // Some Fire TV remotes report a long press as a flagged repeat before
    // View's timeout. Do not also open the item when the button is released.
    private var heldCenter = false

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            if (event.repeatCount == 0) heldCenter = false
            if (event.isLongPress && !heldCenter) {
                cancelLongPress()
                isPressed = false
                heldCenter = true
                return performLongClick()
            }
            if (heldCenter) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (heldCenter && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
            heldCenter = false
            isPressed = false
            return true
        }
        return super.onKeyUp(keyCode, event)
    }
}

@android.annotation.SuppressLint("ViewConstructor") // RecyclerView creates these cells in code.
class FileCell(private val host: MainActivity, private val tile: Boolean) : HoldActionLayout(host) {
    private val icon = ImageView(host).apply {
        background = host.surface(0, 8)
        clipToOutline = true
    }
    private val largeText = host.config.fontScale > 1.3f
    private val name = host.label("", if (tile) 14 else 16, Dvg.ivory, true, if (tile || largeText) 2 else 1)
    private val subtitle = host.label("", if (tile) 12 else 13, Dvg.muted, lines = if (largeText) 2 else 1)
    private val end = FrameLayout(host)
    private val badge = LineIcon(host, Glyph.STAR, Dvg.gold)
    private val textGroup = host.col()
    private val wrap = host.row(tile)

    init {
        orientation = VERTICAL
        pad(if (tile) 4 else 0, if (tile) 4 else 2)
        wrap.gravity = if (tile) Gravity.CENTER else Gravity.CENTER_VERTICAL
        wrap.pad(if (tile) 6 else 9, if (tile) 9 else 8)
        val px = host.dp(if (tile) 62 else 44)
        wrap.put(icon, px, px)
        wrap.gap(if (tile) 4 else 12)
        if (tile) {
            name.gravity = Gravity.CENTER
            name.minLines = 2
            subtitle.gravity = Gravity.CENTER
        }
        textGroup.put(name, MATCH)
        textGroup.gap(4)
        textGroup.put(subtitle, MATCH)
        if (tile) wrap.put(textGroup, MATCH)
        else {
            wrap.put(textGroup, 0, WRAP, 1f)
            wrap.put(badge, host.dp(18), host.dp(18))
            wrap.put(end, host.dp(48), host.dp(48))
        }
        put(wrap, MATCH, WRAP)
        isFocusable = true
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
    }

    fun bind(entry: Entry) = with(host) {
        val cell = this@FileCell
        val key = entry.file.path
        val selected = entry.file in session.selected
        val favorite = key in stars
        val selecting = session.selected.isNotEmpty()
        val foot = when {
            entry.origin != null -> "${whenText(entry.modified)}  ·  ${entry.origin.parentFile?.name}"
            route.page == Page.SEARCH -> entry.file.parentFile?.name ?: entry.kind.title
            route.page in setOf(Page.HOME, Page.RECENT, Page.STARS) -> {
                val parent = entry.file.parentFile
                val place = library.folderLabel(parent)
                val type = if (entry.dir) "Carpeta" else bytes(entry.size)
                if (tile) place else "$place  ·  $type  ·  ${whenText(entry.modified)}"
            }
            entry.dir -> if (tile) "Carpeta" else "Carpeta  ·  ${whenText(entry.modified)}"
            tile -> bytes(entry.size)
            else -> "${bytes(entry.size)}  ·  ${whenText(entry.modified)}"
        }
        thumbnails.load(icon, entry)
        name.text = entry.name
        val hiddenLabel = if (entry.dir) "Carpeta oculta" else "Oculto"
        val marked = entry.hidden && entry.origin == null
        subtitle.text = when {
            tile && selected -> "Seleccionado"
            tile && favorite -> "Favorito"
            marked && tile && config.fontScale >= 1.2f -> if (entry.dir) "Oculta" else "Oculto"
            marked && entry.dir -> hiddenLabel
            marked -> "$hiddenLabel  ·  $foot"
            else -> foot
        }
        subtitle.setTextColor(if (marked || tile && (selected || favorite)) Dvg.gold else Dvg.muted)
        badge.visibility = if (favorite && !selecting) VISIBLE else GONE
        end.removeAllViews()
        if (selecting || tv) {
            if (selecting || entry.dir) {
                val glyph = if (selected) Glyph.CHECK else if (selecting) Glyph.SELECT else Glyph.NEXT
                end.addView(LineIcon(host, glyph, if (selected) Dvg.gold else Dvg.soft),
                    FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            }
        } else {
            end.addView(control(Glyph.MORE, "Opciones de ${entry.name}") { options(entry) })
        }
        cell.tag = key
        wrap.background = null
        val style = states(when { selected -> Dvg.wine; tile -> Dvg.card; else -> 0 },
            12, when { selected -> Dvg.gold; tile -> Dvg.line; else -> 0 })
        val description = "${entry.name}, $foot" + (if (marked) ", $hiddenLabel" else "")
        cell.action(description + if (selected) ", seleccionado" else "", style) {
            route.focus = key
            when {
                selecting -> toggleSelection(entry)
                entry.origin != null -> options(entry)
                entry.dir -> folder(entry.file)
                else -> preview(entry)
            }
        }
        cell.setOnLongClickListener {
            route.focus = key
            if (selecting) selectedOptions() else options(entry)
            true
        }
        cell.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) { lastEntry = entry; route.focus = key; inspector?.focus(entry) }
        }
    }
}

private class EntriesAdapter(val host: MainActivity, val items: List<Entry>, val tiles: Boolean) :
    RecyclerView.Adapter<EntriesAdapter.Holder>() {
    class Holder(val cell: FileCell) : RecyclerView.ViewHolder(cell)
    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(FileCell(host, tiles).apply {
            layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply {
                if (tiles) setMargins(host.dp(4), host.dp(4), host.dp(4), host.dp(4))
            }
        })
    override fun onBindViewHolder(holder: Holder, position: Int) = holder.cell.bind(items[position])
}

fun MainActivity.browser(data: Listing) = col().apply {
    val trash = route.page == Page.BIN
    val sorted = !trash && route.page != Page.RECENT
    val files = route.page == Page.FILES
    val bar = row().apply {
        minimumHeight = dp(48)
        val note = if (trash) "${count(data.rows.size)} · Sin borrado automático" else count(data.rows.size)
        if (files) put(folderSummary(data), 0, WRAP, 1f)
        else put(label(note, 14, Dvg.soft, lines = if (trash) 2 else 1), 0, WRAP, 1f)
        if (files && data.error == null)
            put(control(Glyph.NEW, "Nueva carpeta", wide && config.fontScale < 1.3f && (data.hiddenCount == 0 || config.screenWidthDp >= 840), Dvg.gold) { createFolder() })
        if (sorted) put(control(Glyph.SORT, "Ordenar") { sortMenu() })
        if (canInspect) {
            val enabled = prefs.getBoolean("inspector", true)
            put(control(Glyph.PANEL, if (enabled) "Ocultar vista previa" else "Mostrar vista previa",
                tint = if (enabled) Dvg.gold else Dvg.soft) {
                prefs.edit { putBoolean("inspector", !enabled) }
                redraw()
            })
        }
        if (!trash) put(control(if (grid) Glyph.LIST else Glyph.GRID, if (grid) "Lista" else "Cuadrícula") {
            rememberPosition()
            prefs.edit { putBoolean("grid", !grid) }
            drawScreen(data)
        })
    }
    put(bar, MATCH)
    put(View(context).apply { setBackgroundColor(Dvg.line) }, MATCH, dp(1))
    data.notice?.let { put(label(it, 14, Dvg.gold, lines = 3).apply { pad(4, 6) }, MATCH) }
    if (data.rows.isEmpty()) {
        val empty = col().apply {
            gravity = Gravity.CENTER
            val (symbol, title, hint) = when (route.page) {
                Page.STARS -> Triple(R.drawable.folder_favorite, "Todavía no hay favoritos", "Abre las opciones de un archivo o carpeta y elige «Añadir a favoritos».")
                Page.SEARCH -> Triple(R.drawable.folder, "Sin coincidencias", "Prueba otra palabra o busca desde Inicio.")
                Page.BIN -> Triple(R.drawable.trash, "Papelera vacía", "Aquí puedes recuperar lo que envíes a la papelera desde Tanatl.")
                Page.RECENT -> Triple(R.drawable.file, "Sin archivos recientes", "")
                else -> Triple(R.drawable.folder, if (data.onlyHidden) "Solo hay elementos ocultos" else "Esta carpeta está vacía", "")
            }
            if (!compact) put(picture(symbol), dp(72), dp(72))
            gap(8)
            put(label(if (data.error == null) title else "No se pudo abrir", 19, Dvg.ivory, true, 2))
            val reason = data.error ?: hint
            if (reason.isNotBlank()) put(label(reason, 15, Dvg.soft, lines = 5).apply {
                gravity = Gravity.CENTER
                pad(12, 8)
            }, MATCH)
            gap(8)
            val primary = when {
                data.error != null -> control(Glyph.REFRESH, "Reintentar", true, Dvg.gold, Dvg.card) { refresh() }
                data.onlyHidden -> revealHidden()
                files && session.download != null -> control(Glyph.DOWNLOAD, "Guardar aquí", true, Dvg.gold, Dvg.card) { pasteDownload() }
                files && session.clip != null -> control(Glyph.PASTE, "Pegar aquí", true, Dvg.gold, Dvg.card) { paste() }
                files -> control(Glyph.NEW, "Nueva carpeta", true, Dvg.gold, Dvg.card) { createFolder() }
                route.page == Page.SEARCH -> control(Glyph.SEARCH, "Buscar de nuevo", true, Dvg.gold, Dvg.card) { search() }
                else -> control(Glyph.FOLDER, "Ver archivos", true, Dvg.gold, Dvg.card) { tab(Page.FILES) }
            }
            primary.tag = "primary"
            put(primary)
        }
        put(ScrollView(context).apply { isFillViewport = true; addView(empty, MATCH, WRAP) }, MATCH, 0, 1f)
    } else {
        val detail = canInspect && prefs.getBoolean("inspector", true)
        val width = config.screenWidthDp - (if (wide) 248 else 32) - (if (detail) 248 else 0)
        val spans = if (grid) (width / if (config.fontScale > 1.4f) 165 else 116).coerceIn(2, 8) else 1
        val manager = GridLayoutManager(context, spans)
        val list = RecyclerView(context).apply {
            layoutManager = manager
            adapter = EntriesAdapter(this@browser, data.rows, grid)
            isVerticalScrollBarEnabled = true
            itemAnimator = null
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            pad(0, 6)
        }
        listView = list
        val target = route.position.coerceIn(0, data.rows.lastIndex)
        manager.scrollToPositionWithOffset(target, route.offset)
        if (detail) {
            val side = Inspector(this@browser)
            inspector = side
            put(row().apply {
                put(list, 0, MATCH, 1f)
                gap(12)
                put(side.layout, dp(236), MATCH)
                pad(0, 6)
            }, MATCH, 0, 1f)
            side.focus(data.rows.firstOrNull { it.file.path == route.focus } ?: data.rows[target])
        } else put(list, MATCH, 0, 1f)
    }
}
