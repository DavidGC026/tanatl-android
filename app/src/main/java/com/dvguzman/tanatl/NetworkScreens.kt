package com.dvguzman.tanatl

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.content.edit
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File

val Provider.art get() = when (this) {
    Provider.NEXTCLOUD -> R.drawable.cloud
    Provider.SMB -> R.drawable.server
    Provider.WEBDAV -> R.drawable.network
    Provider.SFTP -> R.drawable.ssh
}

// Displaying the connection manager only reads device storage, even when accounts are saved.
fun MainActivity.networkListing(destination: Route, showHidden: Boolean, order: Order): Listing {
    val path = destination.remote ?: return Listing(emptyList(), profiles = accounts.all())
    val account = accounts.read(path.id)
    val info = accounts.info(path.id)
    val profiles = listOf(info)
    return try {
        val rows = account.openDrive().use { it.list(path.parts) }
        // Count only hidden entries matching this folder's current filter.
        val matches = remoteListing(rows, true, order, destination.query)
        Listing(profiles = profiles, remoteFolder = FolderContents(matches, RemoteItem::hidden), showHidden = showHidden)
    } catch (e: Exception) {
        Listing(emptyList(), profiles = profiles, error = networkMessage(e))
    }
}

fun MainActivity.openNetwork(path: RemotePath) {
    go(Route(Page.NETWORK,remote = path))
}

fun MainActivity.networkHeader(data: Listing) = row().apply {
    minimumHeight = dp(if (compact) 50 else if (wide) 56 else 62)
    val path = route.remote
    if (path == null) {
        put(label("Red y nube", if (wide) 25 else 24, Dvg.ivory, true),0,WRAP,1f)
        if (data.profiles.isNotEmpty()) {
            if (wide) {
                put(control(Glyph.TV,"Recibir servidor",true,Dvg.gold,Dvg.card) { receiveServer() })
                gap(7)
            }
            put(control(Glyph.ADD,"Agregar",wide,Dvg.gold) { chooseProvider() })
        }
    } else {
        put(control(Glyph.BACK,"Volver") { back() })
        val profile = data.profiles.firstOrNull()
        val title = path.parts.lastOrNull() ?: profile?.label ?: "Conexión"
        put(row().apply {
            pad(6,0)
            minimumHeight = dp(48)
            put(label(title, if (wide) 23 else 19,Dvg.ivory,true),0,WRAP,1f)
            put(LineIcon(context,Glyph.DOWN,Dvg.gold),dp(18),dp(18))
            action("Ruta de $title") { networkBreadcrumbs(path,profile) }
        },0,WRAP,1f)
        put(control(Glyph.SEARCH,"Buscar",wide,Dvg.soft,if(wide) Dvg.card else 0) { networkSearch() })
    }
    gap(3)
    put(control(Glyph.MORE,"Más opciones") { networkMore() })
}

fun MainActivity.networkScreen(data: Listing): View {
    if (data.error != null) return retryPanel(data.error)
    if (route.remote == null) return connections(data.profiles)
    return networkFolder(data)
}

private fun MainActivity.retryPanel(reason: String) = ScrollView(this).apply {
    isFillViewport = true
    addView(col().apply {
        gravity = Gravity.CENTER
        if (!compact) put(picture(R.drawable.network),dp(76),dp(76))
        put(label("Conexión no disponible",19,Dvg.ivory,true,2).apply { gravity = Gravity.CENTER },MATCH)
        gap(8)
        put(label(reason,15,Dvg.soft,lines=6).apply { gravity=Gravity.CENTER },MATCH)
        gap(15)
        put(control(Glyph.REFRESH,"Reintentar",true,Dvg.gold,Dvg.wine) { refresh() }.apply { tag="primary" })
        put(control(Glyph.CLOUD,"Ver conexiones",true,Dvg.soft) { tab(Page.NETWORK) })
    },MATCH,WRAP)
}

private fun MainActivity.connections(profiles: List<ConnectionInfo>) = ScrollView(this).apply {
    homeScroll = this
    isFillViewport = true
    isFocusable = false
    descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
    val content = col()
    val horizontal = wide && config.screenWidthDp >= 800 && config.fontScale < 1.35f
    with(content) {
        gap(if (wide) 10 else 12)
        if (!wide || profiles.isEmpty()) {
            put(row().apply {
                val iconSize = if (wide) 24 else 23
                pad(14,10)
                minimumHeight = dp(60)
                put(LineIcon(context,Glyph.TV,Dvg.gold),dp(iconSize),dp(iconSize))
                gap(12)
                put(col().apply {
                    put(label("Recibir servidor",16,Dvg.gold,true),MATCH)
                    gap(3)
                    put(label(if (tv) "Configura la TV desde tu móvil por la red local" else "Desde otro dispositivo con Tanatl",14,Dvg.soft,lines=2),MATCH)
                },0,WRAP,1f)
                put(LineIcon(context,Glyph.NEXT,Dvg.gold),dp(20),dp(20))
                tag = "receive"
                action("Recibir servidor",states(Dvg.card,14,Dvg.line)) { receiveServer() }
                setOnFocusChangeListener { _,focus -> if (focus) route.focus = "receive" }
            },MATCH)
            gap(15)
        }
        if (profiles.isNotEmpty()) {
            put(label("Mis conexiones",18,Dvg.ivory,true))
            gap(10)
            for (profile in profiles) {
                val key = "account-${profile.id}"
                val tile = HoldActionLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    tag = key
                    setTag(R.id.network_target,profile)
                    val iconSize = dp(if (horizontal) 42 else 46)
                    pad(13,if (horizontal) 7 else 10)
                    put(picture(profile.provider.art),iconSize,iconSize)
                    gap(12)
                    put(col().apply {
                        put(label(profile.label,17,Dvg.ivory,true,2),MATCH)
                        gap(4)
                        val type = if (!profile.available) "Quitar y volver a conectar" else profile.provider.title +
                            (if (profile.label == profile.host) "" else "  ·  ${profile.host}") +
                            (if (!profile.remembered) "  ·  Temporal" else if (profile.inPicker) "  ·  Selector" else "")
                        put(label(type,14,Dvg.soft,lines=2),MATCH)
                    },0,WRAP,1f)
                    if (tv) put(LineIcon(context,Glyph.NEXT,Dvg.gold),dp(22),dp(22))
                    else put(control(Glyph.MORE,"Opciones de ${profile.label}") { connectionOptions(profile) })
                    action("Abrir ${profile.label}", states(Dvg.card,14,Dvg.line)) {
                        route.focus = key
                        if (!profile.available) connectionOptions(profile)
                        else withNetworkPermission(profile.provider == Provider.SMB || localServer(profile.host)) {
                            openNetwork(RemotePath(profile.id))
                        }
                    }
                    setOnLongClickListener { route.focus = key; connectionOptions(profile); true }
                    setOnFocusChangeListener { _, focus -> if (focus) route.focus = key }
                }
                put(tile,MATCH)
                gap(if (horizontal) 7 else 9)
            }
            gap(if (wide) 6 else 12)
        } else {
            if (!wide) gap(4)
        }
        put(label("Agregar conexión",18,Dvg.ivory,true))
        gap(10)
        val group = row(!horizontal)
        for ((i,p) in Provider.entries.withIndex()) {
            if (i>0) group.gap(10)
            val key = "new-$p"
            val button = row(horizontal).apply {
                val dense = horizontal && profiles.size >= 3
                pad(if (horizontal) 10 else 12,if (dense) 8 else 14)
                gravity = if (horizontal) Gravity.CENTER else Gravity.CENTER_VERTICAL
                val size = dp(if (horizontal && !dense) 56 else 46)
                put(picture(p.art),size,size)
                gap(if (horizontal) 6 else 13)
                val desc = when (p) {
                    Provider.NEXTCLOUD -> if (tv) "Vincular con QR" else "QR o navegador"
                    Provider.WEBDAV -> "Servidor HTTPS"
                    Provider.SMB -> "PC o NAS"
                    Provider.SFTP -> "Ruta del servidor"
                }
                val unit = col().apply {
                    if (horizontal) gravity = Gravity.CENTER
                    put(label(p.title,17,Dvg.ivory,true,2).apply { if (horizontal) gravity = Gravity.CENTER })
                    gap(4)
                    put(label(desc,14,Dvg.soft,lines=2).apply { if (horizontal) gravity = Gravity.CENTER })
                }
                if (horizontal) put(unit,MATCH) else {
                    put(unit,0,WRAP,1f)
                    put(LineIcon(context,Glyph.ADD,Dvg.gold),dp(21),dp(21))
                }
                tag = key
                action("Agregar ${p.title}. $desc",states(Dvg.card,15,Dvg.line)) { route.focus = key; newConnection(p) }
                setOnFocusChangeListener { _, focus -> if (focus) route.focus = key }
            }
            if (horizontal) group.put(button,0,WRAP,1f) else group.put(button,MATCH)
        }
        put(group,MATCH)
        gap(if (horizontal && profiles.size >= 3) 10 else 16)
        put(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            put(LineIcon(context,Glyph.SHIELD,Dvg.gold),dp(20),dp(20))
            gap(9)
            put(label("Las conexiones guardadas se cifran en este dispositivo.",14,Dvg.muted,lines=3),0,WRAP,1f)
        },MATCH)
        gap(18)
    }
    addView(content,MATCH,WRAP)
}

private fun MainActivity.networkFolder(data: Listing) = col().apply {
    val path = requireNotNull(route.remote)
    val rows = data.remoteItems
    val query = route.query
    val info = data.profiles.first()
    val detail = if (wide) "${info.provider.title}   ·   " else ""
    put(row().apply {
        minimumHeight = dp(48)
        put(folderSummary(data,detail),0,WRAP,1f)
        val expand = wide && config.fontScale < 1.3f && (data.hiddenCount == 0 || config.screenWidthDp >= 840)
        put(control(Glyph.NEW,"Nueva carpeta",expand,Dvg.gold) { newRemoteFolder(path) })
        put(control(Glyph.SORT,"Ordenar") { sortMenu() })
        put(control(if (grid) Glyph.LIST else Glyph.GRID, if (grid) "Lista" else "Cuadrícula") {
            prefs.edit { putBoolean("grid", !grid) }
            redraw()
        })
    },MATCH)
    if (query.isNotBlank()) put(control(Glyph.CLOSE, "Quitar filtro «$query»",true,Dvg.gold,Dvg.wine) { back() },MATCH)
    put(View(context).apply { setBackgroundColor(Dvg.line) },MATCH,dp(1))
    if (rows.isEmpty()) {
        put(ScrollView(context).apply {
            isFillViewport = true
            addView(col().apply {
                gravity = Gravity.CENTER
                if (!compact) put(picture(R.drawable.folder),dp(76),dp(76))
                gap(8)
                val title = when {
                    data.onlyHidden && query.isNotBlank() -> "Solo hay coincidencias ocultas"
                    data.onlyHidden -> "Solo hay elementos ocultos"
                    query.isNotBlank() -> "Sin coincidencias"
                    else -> "Esta carpeta está vacía"
                }
                put(label(title,18,Dvg.ivory,true,2).apply { gravity = Gravity.CENTER })
                gap(12)
                val action = when {
                    data.onlyHidden -> revealHidden()
                    query.isNotBlank() -> control(Glyph.CLOSE,"Quitar filtro",true,Dvg.gold,Dvg.card) { back() }
                    session.clip?.move == false -> control(Glyph.UPLOAD,"Subir aquí",true,Dvg.gold,Dvg.card) { uploadHere() }
                    else -> control(Glyph.NEW,"Nueva carpeta",true,Dvg.gold,Dvg.card) { newRemoteFolder(path) }
                }
                put(action.apply { tag="primary" })
            }, MATCH,WRAP)
        },MATCH,0,1f)
    } else {
        val width = config.screenWidthDp - if (wide) 248 else 32
        val columns = if (grid) (width / if (config.fontScale > 1.3f) 168 else 128).coerceIn(2,8) else 1
        val manager = GridLayoutManager(context,columns)
        val list = RecyclerView(context).apply {
            layoutManager = manager
            adapter = RemoteAdapter(this@networkFolder, rows, grid)
            isVerticalScrollBarEnabled = true
            itemAnimator = null
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            pad(0,6)
        }
        listView = list
        manager.scrollToPositionWithOffset(route.position.coerceIn(0,rows.lastIndex),route.offset)
        put(list,MATCH,0,1f)
    }
}

private class RemoteAdapter(
    private val host: MainActivity, private val rows: List<RemoteItem>, private val tile: Boolean
) : RecyclerView.Adapter<RemoteAdapter.Holder>() {
    class Holder(val layout: LinearLayout) : RecyclerView.ViewHolder(layout)
    override fun getItemCount() = rows.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(HoldActionLayout(host).apply {
        orientation = if (tile) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        layoutParams = RecyclerView.LayoutParams(MATCH,WRAP).apply {
            if (tile) setMargins(host.dp(4),host.dp(4),host.dp(4),host.dp(4))
            else setMargins(0,host.dp(2),0,host.dp(2))
        }
        pad(if (tile) 6 else 9, if (tile) 11 else 9)
        gravity = if (tile) Gravity.CENTER else Gravity.CENTER_VERTICAL
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    })
    override fun onBindViewHolder(holder: Holder, position: Int) = with(host) {
        val item = rows[position]
        with(holder.layout) {
            removeAllViews()
            val key = "remote-${item.name}"
            tag = key
            setTag(R.id.network_target,item)
            val px = dp(if (tile) 58 else 44)
            put(picture(item.kind.iconFor(File(item.name))),px,px)
            gap(if (tile) 6 else 12)
            val info = if (item.directory || item.size < 0) item.kind.title else bytes(item.size)
            val hiddenLabel = if (item.directory) "Carpeta oculta" else "Oculto"
            val date = if (tile || item.modified < 1) "" else "   ·   ${whenText(item.modified)}"
            val title = col().apply {
                put(label(item.name, if(tile) 14 else 16,Dvg.ivory,true,if(tile || config.fontScale>1.3f) 2 else 1)
                    .apply { if (tile) { gravity = Gravity.CENTER; minLines = 2 } },MATCH)
                gap(4)
                val description = when {
                    !item.hidden -> info + date
                    tile && config.fontScale >= 1.2f -> if (item.directory) "Oculta" else "Oculto"
                    item.directory -> hiddenLabel
                    else -> "$hiddenLabel  ·  $info$date"
                }
                put(label(description,13,if(item.hidden) Dvg.gold else Dvg.muted)
                    .apply { if(tile) gravity = Gravity.CENTER },MATCH)
            }
            if (tile) put(title,MATCH) else {
                put(title,0,WRAP,1f)
                if (!tv) put(control(Glyph.MORE,"Opciones de ${item.name}") { networkOptions(item) })
                else if (item.directory) put(LineIcon(context,Glyph.NEXT,Dvg.soft),dp(18),dp(18))
            }
            val spoken = if (item.hidden && item.directory) "${item.name}, $hiddenLabel"
                else "${item.name}, $info" + if (item.hidden) ", oculto" else ""
            action(spoken,states(if (tile) Dvg.card else 0,12,if(tile) Dvg.line else 0)) {
                route.focus = key
                openRemoteItem(item)
            }
            setOnFocusChangeListener { _, focus -> if (focus) route.focus = key }
            setOnLongClickListener { route.focus = key; networkOptions(item); true }
        }
        Unit
    }
}
