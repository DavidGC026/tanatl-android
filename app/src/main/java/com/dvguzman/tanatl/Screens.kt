package com.dvguzman.tanatl

import android.graphics.*
import android.graphics.drawable.*
import android.view.*
import android.widget.*
import java.io.File
import kotlin.math.roundToInt

private val pages = listOf(Page.HOME, Page.FILES, Page.NETWORK, Page.STARS, Page.BIN)

private fun MainActivity.brand() = row().apply {
    put(picture(R.drawable.app_mark), dp(46), dp(46))
    gap(6)
    put(label("Tanatl", 25, Dvg.ivory, true).apply { letterSpacing = -.025f })
}

fun MainActivity.showAccess() {
    rootView.removeAllViews()
    val scroll = ScrollView(this).apply { isFillViewport = true }
    val outer = col().apply { gravity = Gravity.CENTER; pad(24, if (tv) 20 else 32) }
    val card = col().apply {
        gravity = Gravity.CENTER
        put(picture(R.drawable.app_icon), dp(if (tv) 88 else 106), dp(if (tv) 88 else 106))
        gap(12)
        put(label("Tanatl", 32, Dvg.ivory, true))
        gap(16)
        put(label("Explora tus archivos", 22, Dvg.gold, true, 2).apply { gravity = Gravity.CENTER })
        gap(12)
        put(label("Permite a Tanatl administrar los archivos del dispositivo para abrir tus carpetas y descargas. También puedes usar la red y el espacio privado sin este permiso.", 16, Dvg.soft, lines = 8).apply {
            gravity = Gravity.CENTER
            setLineSpacing(dp(4).toFloat(), 1f)
        }, MATCH)
        gap(24)
        val grant = control(Glyph.SHIELD, "Permitir acceso", true, Dvg.ivory, Dvg.red) { permissions() }
        put(grant, MATCH)
        gap(10)
        put(control(Glyph.FOLDER, "Usar espacio local y red", true, Dvg.gold, Dvg.card) { usePrivate() }, MATCH)
        if (tv) grant.post { grant.requestFocus() }
    }
    outer.put(card, if (config.screenWidthDp > 490) dp(430) else MATCH)
    scroll.addView(outer, MATCH, WRAP)
    rootView.addView(scroll, MATCH, MATCH)
}

fun MainActivity.showStorageError(error: Throwable) {
    rootView.removeAllViews()
    val box = col().apply {
        pad(30)
        gravity = Gravity.CENTER
        put(label(describe(error), 16, lines = 4))
        gap(16)
        put(control(Glyph.REFRESH, "Reintentar", true, fill = Dvg.wine) { load() })
    }
    rootView.addView(box, MATCH, MATCH)
}

private fun MainActivity.nav(rail: Boolean) = row(rail).apply {
    setBackgroundColor(Dvg.rail)
    if (rail) {
        pad(if (tv) 18 else 12, if (tv) 18 else 12)
        put(brand(), MATCH, dp(50))
        gap(if (compact) 6 else 22)
    } else pad(6, 5)
    for (page in pages) {
        val active = route.page == page || page == Page.HOME && route.page == Page.RECENT
        val color = if (active) Dvg.gold else Dvg.soft
        val button = row(!rail).apply {
            gravity = if (rail) Gravity.CENTER_VERTICAL else Gravity.CENTER
            pad(if (rail) 14 else 1, if (rail) 10 else 5)
            put(LineIcon(context, page.icon, color), dp(22), dp(22))
            gap(if (rail) 13 else 5)
            val caption = label(if (rail && page == Page.NETWORK) "Red y nube" else page.title, if (rail) 16 else 12, color, active)
            if (!rail && (config.fontScale > 1.15f || config.screenWidthDp < 400)) {
                caption.gravity = Gravity.CENTER
                caption.setAutoSizeTextTypeUniformWithConfiguration(dp(10), maxOf(dp(13), caption.textSize.toInt()),
                    1, android.util.TypedValue.COMPLEX_UNIT_PX)
                put(caption, MATCH, dp(23))
            } else put(caption)
            action(page.title, states(if (active) Dvg.wine else 0, 12)) { tab(page) }
            tag = "nav-${page.name}"
        }
        if (rail) { put(button, MATCH, dp(48)); gap(if (compact) 2 else 5) }
        else put(button, 0, WRAP, 1f, dp(2))
    }
    if (rail) {
        spring()
        if (!compact && library.volumes.size > 1) put(control(Glyph.DRIVE, "Unidades", true, Dvg.soft) { units() }, MATCH)
        put(control(Glyph.SETTINGS, "Ajustes", true, Dvg.soft) { settings() }.apply {
            gravity = Gravity.CENTER_VERTICAL
        }, MATCH)
    }
}

private fun MainActivity.header() = row().apply {
    val atHome = route.page == Page.HOME
    minimumHeight = dp(if (compact) 50 else if (tv) 56 else 62)
    pad(if (atHome) 0 else 1, 2)
    if (!atHome) put(control(Glyph.BACK, "Volver") { back() })
    if (atHome && !wide) {
        put(brand())
        spring()
    } else {
        val dir = route.dir
        val heading = when (route.page) {
            Page.FILES -> library.folderLabel(dir)
            Page.SEARCH -> "«${route.query}»"
            else -> route.page.title
        }
        val title = label(heading, if (wide) 25 else 20, Dvg.ivory, true)
        val box = row().apply {
            put(title, 0, WRAP, 1f)
            if (dir != null && route.page == Page.FILES) {
                put(LineIcon(context, Glyph.DOWN, Dvg.gold), dp(19), dp(19))
                action("Ruta de $heading") { breadcrumbs(dir) }
                minimumHeight = dp(48)
                pad(6, 0)
            }
        }
        put(box, 0, WRAP, 1f)
    }
    if (route.page != Page.BIN) {
        val expanded = wide && config.fontScale < 1.3f
        put(control(Glyph.SEARCH, "Buscar", expanded, Dvg.soft, if (expanded) Dvg.card else 0) { search() })
        gap(4)
    }
    put(control(Glyph.MORE, "Más opciones") { more() })
}

fun MainActivity.drawScreen(data: Listing) {
    rootView.removeAllViews()
    inspector?.clear()
    inspector = null
    homeScroll = null
    listView = null
    val frame = row()
    if (wide) {
        val rail = nav(true)
        if (compact) {
            frame.put(ScrollView(this).apply { isFillViewport = true; addView(rail, MATCH, WRAP) },
                dp(176), MATCH)
        } else frame.put(rail, dp(if (tv) 196 else 176), MATCH)
        frame.put(View(this).apply { setBackgroundColor(Dvg.line) }, dp(1), MATCH)
    }
    val main = col()
    val side = if (wide) 26 else 16
    val body = col().apply {
        setPadding(dp(side), dp(if (tv) 14 else 4), dp(side), 0)
        when {
            route.page == Page.NETWORK -> put(networkHeader(data), MATCH)
            session.selected.isEmpty() -> put(header(), MATCH)
            else -> put(selectionBar(), MATCH)
        }
    }
    val content = when {
        route.page == Page.NETWORK -> networkScreen(data)
        route.page == Page.HOME && data.home != null -> dashboard(data.home)
        else -> browser(data)
    }
    body.put(content, MATCH, 0, 1f)
    if (session.download != null || route.page == Page.NETWORK && session.clip != null)
        body.put(networkBar(), MATCH)
    else if (session.clip != null) body.put(clipboardBar(), MATCH)
    if (tv) {
        body.put(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            val hint = if (route.page == Page.NETWORK && route.remote == null)
                "OK  Conectar     ·     Menú o mantener OK  Opciones"
                else if (session.selected.isEmpty()) "OK  Abrir     ·     Menú o mantener OK  Opciones" else "OK  Marcar      ·      Atrás  Cancelar selección"
            put(label(hint, 13, Dvg.muted), 0, WRAP, 1f)
            if (privateMode && route.page != Page.NETWORK) put(label("Espacio local", 13, Dvg.gold))
            else put(label("Atrás  Volver", 13, Dvg.muted))
        }, MATCH, dp(36))
        body.setPadding(dp(side), dp(12), dp(side), dp(8))
    }
    main.put(body, MATCH, 0, 1f)
    if (!wide && session.selected.isEmpty() && (!compact || (session.clip == null && session.download == null))) {
        main.put(View(this).apply { setBackgroundColor(Dvg.line) }, MATCH, dp(1))
        main.put(nav(false), MATCH)
    }
    frame.put(main, 0, MATCH, 1f)
    rootView.addView(frame, MATCH, MATCH)
    val current = route
    val key = current.focus
    content.post {
        if (route !== current || !content.isAttachedToWindow) return@post
        homeScroll?.scrollTo(0, current.offset)
        if (tv || !content.isInTouchMode) {
            val focus = key?.let { content.findViewWithTag<View>(it) }
                ?: content.findViewWithTag<View>("primary")
                ?: listView?.getChildAt(0)
                ?: content.getFocusables(View.FOCUS_FORWARD).firstOrNull()
            focus?.requestFocus()
        }
    }
}

private fun MainActivity.volumeCard(volume: Volume, total: Long, free: Long): View {
    val percent = if (total > 0) (100.0 * (total - free) / total).roundToInt().coerceIn(0, 100) else null
    val amount = if (percent != null) "${bytes(free)} libres de ${bytes(total)}" else "Espacio sin calcular"
    val box = FrameLayout(this)
    fun panel(focused: Boolean): Drawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(Color.rgb(99, 30, 37), Color.rgb(63, 23, 29), Color.rgb(41, 24, 25))
    ).apply {
        cornerRadius = dp(18).toFloat()
        setStroke(if (focused) dp(2) else dp(1), if (focused) Dvg.ring else Color.rgb(118, 54, 54))
    }
    val decor = object : View(this) {
        val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x0ffff7c0
            style = Paint.Style.STROKE
            strokeWidth = dp(17).toFloat()
        }
        val path = Path()
        override fun onDraw(canvas: Canvas) {
            for (shift in listOf(43, 82)) {
                val x = width - dp(shift).toFloat()
                path.rewind()
                path.moveTo(x - height * .7f, -height * .2f)
                path.lineTo(x, height * .5f)
                path.lineTo(x - height * .7f, height * 1.2f)
                canvas.drawPath(path, pen)
            }
        }
    }
    box.clipToOutline = true
    box.addView(decor, MATCH, MATCH)
    val info = col().apply {
        pad(if (wide) 22 else 16, if (tv) 13 else 17)
        val head = row()
        val lines = col().apply {
            put(label(volume.label, if (wide) 19 else 17, Dvg.ivory, true, 2), MATCH)
            gap(4)
            put(label(amount, if (wide) 15 else 14, Dvg.soft, lines = 2), MATCH)
        }
        if (config.screenWidthDp > 350 || wide) {
            head.put(picture(R.drawable.drive), dp(46), dp(46))
            head.gap(12)
        }
        head.put(lines, 0, WRAP, 1f)
        if (wide && percent != null) {
            head.put(label("$percent % en uso", 15, Dvg.gold, true))
            head.gap(14)
        }
        head.put(LineIcon(context, Glyph.NEXT, Dvg.ivory), dp(22), dp(22))
        put(head, MATCH)
        if (percent != null) {
            gap(if (tv) 10 else 14)
            val track = FrameLayout(context).apply {
                background = surface(0x33fff7e6, 8)
                val ink = View(context).apply { background = surface(Dvg.gold, 8) }
                addView(ink, 0, MATCH)
                addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    val desired = width * percent / 100
                    if (ink.layoutParams.width != desired) ink.layoutParams = FrameLayout.LayoutParams(desired, MATCH)
                }
            }
            put(track, MATCH, dp(6))
        }
    }
    box.addView(info, MATCH, WRAP)
    box.action("${volume.label}, $amount", StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), panel(true))
        addState(intArrayOf(android.R.attr.state_pressed), panel(true))
        addState(intArrayOf(), panel(false))
    }) { route.focus = "primary"; folder(volume.root) }
    box.tag = "primary"
    return box
}

private fun MainActivity.dashboard(home: Home): ScrollView {
    val scroll = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        isFocusable = false
        descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
    }
    homeScroll = scroll
    val box = col()
    box.gap(if (wide) 4 else 10)
    val volume = volumeCard(library.volumes.first(), home.total, home.free)
    volume.id = View.generateViewId()
    box.put(volume, MATCH)
    if (privateMode || library.volumes.size > 1) {
        box.gap(6)
        val btn = if (privateMode) control(Glyph.SHIELD, "Acceder al dispositivo", true, Dvg.gold) { permissions() }
            else control(Glyph.DRIVE, "Ver todas las unidades", true, Dvg.gold) { units() }
        box.put(btn)
    }
    box.gap(if (tv) 14 else 22)
    box.put(label("Acceso rápido", if (wide) 19 else 18, Dvg.ivory, true))
    box.gap(8)
    val columns = when {
        wide && config.screenWidthDp >= 880 && config.fontScale < 1.25 -> 6
        config.screenWidthDp < 355 || config.fontScale > 1.25f -> 2
        else -> 3
    }
    home.dirs.chunked(columns).forEach { shortcuts ->
        val line = row()
        shortcuts.forEachIndexed { i, shortcut ->
            if (i > 0) line.gap(if (tv) 10 else 8)
            val title = shortcut.title
            val key = shortcut.file.path
            val tile = col().apply {
                pad(2, if (tv) 7 else 10)
                gravity = Gravity.CENTER
                put(picture(folderIcon(shortcut.file)), dp(if (tv) 48 else 46), dp(if (tv) 48 else 46))
                gap(3)
                put(label(title, 14, Dvg.ivory, true, 2).apply { gravity = Gravity.CENTER })
                gap(3)
                val number = shortcut.count?.let { count(it) } ?: "Sin acceso"
                put(label(number, 12, Dvg.muted))
                tag = key
                id = View.generateViewId()
                if (shortcut == home.dirs.first()) volume.nextFocusDownId = id
                action("$title, $number", states(Dvg.card, 14, Dvg.line)) {
                    route.focus = key
                    openShortcut(shortcut.file)
                }
            }
            line.put(tile, 0, WRAP, 1f)
        }
        box.put(line, MATCH)
        box.gap(8)
    }
    val recent = row().apply {
        put(label("Recientes", 18, Dvg.ivory, true), 0, WRAP, 1f)
        if (home.recent.isNotEmpty()) {
            put(label("Ver todos", 14, Dvg.gold, true).apply {
                pad(10, 5)
                minimumHeight = dp(48)
                action("Ver todos los recientes") { go(Route(Page.RECENT)) }
            })
        }
    }
    box.put(recent, MATCH)
    if (home.recent.isEmpty()) {
        box.put(label("Cuando guardes archivos, aparecerán aquí.", 15, Dvg.muted, lines = 3).apply { pad(0, 12) }, MATCH)
        if (privateMode) box.put(control(Glyph.IMPORT, "Importar archivo", true, Dvg.gold, Dvg.card) { pickFile(root) })
    }
    home.recent.forEach { entry ->
        val cell = FileCell(this, false)
        cell.bind(entry)
        box.put(cell, MATCH)
    }
    box.gap(12)
    scroll.addView(box, MATCH, WRAP)
    return scroll
}
