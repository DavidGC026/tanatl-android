package com.dvguzman.tanatl

import android.os.Build
import java.io.File
import java.util.UUID

fun MainActivity.chooseProvider() = menu("Agregar conexión", listOf(
    Choice(Glyph.CLOUD, "Nextcloud") { newConnection(Provider.NEXTCLOUD) },
    Choice(Glyph.DRIVE, "WebDAV · HTTPS") { newConnection(Provider.WEBDAV) },
    Choice(Glyph.SERVER, "Carpeta SMB · PC o NAS") { newConnection(Provider.SMB) },
    Choice(Glyph.TERMINAL, "SSH / SFTP · Ruta SSHFS") { newConnection(Provider.SFTP) }
))

fun MainActivity.connectionOptions(info: ConnectionInfo) {
    val options = mutableListOf<Choice>()
    if (info.available) {
        options += Choice(Glyph.OPEN,"Abrir conexión") {
            withNetworkPermission(info.provider == Provider.SMB || localServer(info.host)) { openNetwork(RemotePath(info.id)) }
        }
        options += Choice(Glyph.SHARE,"Compartir servidor con…", Dvg.gold) { shareServer(info) }
        if (info.remembered && !tv) {
            val pickerAction = if (info.inPicker) "Quitar del selector de Android" else "Mostrar en el selector de Android"
            options += Choice(Glyph.DRIVE,pickerAction) {
                val note = if (info.inPicker) "El selector dejará de mostrar esta unidad. Los accesos concedidos dejarán de funcionar. Se conserva la conexión en Tanatl."
                    else "Otras apps podrán abrir en modo de solo lectura los archivos que elijas con el selector de Android. La unidad se verá como «${info.label}»."
                confirm(pickerAction,note,if (info.inPicker) "Quitar" else "Mostrar unidad") {
                    networkJob("Actualizando unidad") {
                        accounts.showInPicker(info.id,!info.inPicker)
                        Outcome(if (info.inPicker) "Unidad retirada del selector" else "Unidad disponible en el selector")
                    }
                }
            }
        }
        options += Choice(Glyph.EDIT,"Cambiar nombre") {
            ask("Nombre de la conexión", "Nombre",info.label,"Guardar") { value ->
                if (!validProfileText(value,80)) toast("Usa un nombre de hasta 80 caracteres.")
                else networkJob("Guardando conexión") {
                    accounts.save(accounts.read(info.id).named(value),info.remembered)
                    Outcome("Nombre actualizado")
                }
            }
        }
    }
    options += Choice(Glyph.CLOSE, if (info.remembered) "Olvidar conexión" else "Cerrar sesión", Dvg.danger) {
        val hint = if (info.provider == Provider.NEXTCLOUD) "\n\nPara revocar la autorización de Tanatl también en Nextcloud, abre Seguridad en los ajustes de tu cuenta." else ""
        confirm("Quitar «${info.label}»", "Se quitará el acceso de este dispositivo. Tus archivos seguirán en el servidor.$hint", "Quitar conexión", true) {
            if (session.download?.parent?.id == info.id) session.download = null
            networkJob("Quitando conexión") {
                accounts.forget(info.id)
                Outcome("Conexión eliminada",networkHome=true)
            }
        }
    }
    menu(info.label,options, if (info.available) "${info.provider.title}  ·  ${info.host}" else "")
}

fun MainActivity.networkMore() {
    val path = route.remote
    val options = mutableListOf<Choice>()
    if (path == null) {
        options += Choice(Glyph.ADD,"Agregar conexión") { chooseProvider() }
        options += Choice(Glyph.TV,"Recibir servidor") { receiveServer() }
    }
    options += hiddenChoice()
    if (path != null) {
        options += Choice(Glyph.CLOUD,"Ver conexiones") { tab(Page.NETWORK) }
        if (listing?.error == null) {
            options += Choice(Glyph.NEW,"Nueva carpeta") { newRemoteFolder(path) }
            if (session.clip?.move == false) options += Choice(Glyph.UPLOAD,"Subir aquí", Dvg.gold) { uploadHere() }
            else options += Choice(Glyph.UPLOAD,"Subir desde el dispositivo") {
                confirm("Subir archivos", "En Archivos, elige «Copiar» en las opciones de un archivo o carpeta. Regresa a Red y pulsa «Subir aquí» en el destino.", "Ir a Archivos") { tab(Page.FILES) }
            }
        }
        listing?.profiles?.firstOrNull()?.let { profile ->
            options += Choice(Glyph.SHARE,"Compartir servidor con…",Dvg.gold) { shareServer(profile,path.parts) }
            if (path.parts.isNotEmpty() && listing?.error == null)
                options += Choice(Glyph.DRIVE,"Montar esta carpeta en Tanatl") { mountFolder(path,profile) }
            options += Choice(Glyph.SETTINGS,"Administrar conexión") { connectionOptions(profile) }
        }
    }
    options += Choice(Glyph.REFRESH,"Actualizar") { refresh() }
    if (Build.VERSION.SDK_INT >= 37 &&
        checkSelfPermission(android.Manifest.permission.ACCESS_LOCAL_NETWORK) != android.content.pm.PackageManager.PERMISSION_GRANTED)
        options += Choice(Glyph.SHIELD,"Permitir red local") { withNetworkPermission(true) { refresh() } }
    options += Choice(Glyph.SETTINGS,"Ajustes") { settings() }
    menu("Red y nube",options)
}

private fun MainActivity.mountFolder(path: RemotePath, profile: ConnectionInfo) {
    ask("Montar en Tanatl","Nombre de la unidad",path.parts.last().take(80),"Montar") { name ->
        if (!validProfileText(name,80)) toast("Usa un nombre de hasta 80 caracteres.")
        else networkJob("Montando carpeta") {
            val source = accounts.read(path.id)
            if (source.mount.size + path.parts.size > 64) throw RemoteException("La ruta es demasiado larga para guardarla como unidad.")
            val account = source.rooted(source.mount + path.parts, name, UUID.randomUUID().toString())
            accounts.save(account, profile.remembered)
            Outcome("Unidad añadida a Red y nube",networkHome=true)
        }
    }
}

fun MainActivity.networkBreadcrumbs(path: RemotePath, info: ConnectionInfo?) {
    val options = mutableListOf(Choice(Glyph.CLOUD,"Red y nube") { tab(Page.NETWORK) })
    for (i in 0..path.parts.size) {
        val name = if (i==0) info?.label ?: "Raíz" else path.parts[i-1]
        options += Choice(if (i==0) Glyph.SERVER else Glyph.FOLDER, name, if (i==path.parts.size) Dvg.gold else Dvg.ivory) {
            if (i < path.parts.size) openNetwork(path.copy(parts = path.parts.take(i)))
        }
    }
    menu("Ubicación",options)
}

fun MainActivity.networkSearch() {
    val path = route.remote ?: return
    ask("Filtrar esta carpeta","Nombre o extensión",route.query,"Buscar",isSearch=true) { query ->
        val result = Route(Page.NETWORK,query = query,remote = path)
        if (route.query.isEmpty()) go(result)
        else {
            session.history[session.history.lastIndex] = result
            load()
        }
    }
}

private fun MainActivity.networkJob(
    title: String, cancel: Boolean = false, work: ((String) -> Unit) -> Outcome
) {
    session.jobs.start(title,cancel) { status ->
        try { work(status) }
        catch (error: Exception) { Outcome(error = networkMessage(error)) }
    }
}

fun MainActivity.newRemoteFolder(path: RemotePath) {
    ask("Nueva carpeta","Nombre de la carpeta","","Crear") { name ->
        networkJob("Creando carpeta") {
            accounts.read(path.id).openDrive().use { it.mkdir(path.child(name).parts) }
            Outcome("Carpeta creada")
        }
    }
}

fun MainActivity.networkOptions(item: RemoteItem) {
    val path = route.remote ?: return
    val file = RemoteCopy(path,item)
    val options = mutableListOf<Choice>()
    if (item.directory || item.kind in previewable)
        options += Choice(Glyph.OPEN,if (item.directory) "Abrir carpeta" else "Abrir") { openRemoteItem(item) }
    options += Choice(Glyph.DOWNLOAD, "Guardar en Descargas", Dvg.gold) { downloadToDefault(file) }
    if (item.directory) listing?.profiles?.firstOrNull()?.let { info ->
        options += Choice(Glyph.DRIVE,"Montar en Tanatl") { mountFolder(path.child(item.name),info) }
        options += Choice(Glyph.SHARE,"Compartir servidor con…") { shareServer(info,path.parts+item.name) }
    }
    options += Choice(Glyph.COPY, "Copiar al dispositivo…") {
        session.clip = null
        session.download = file
        tab(Page.FILES)
    }
    options += Choice(Glyph.INFO,"Detalles") {
        val place = listing?.profiles?.firstOrNull()?.label.orEmpty()
        val size = if (item.directory || item.size<0) "" else "\nTamaño: ${bytes(item.size)}"
        val date = if (item.modified <= 0) "" else "\nModificado: ${whenText(item.modified)}"
        message("Detalles", "${item.name}\n\n${item.kind.title}$size$date\n\n${(listOf(place)+path.parts).joinToString("  ›  ")}")
    }
    menu(item.name,options)
}

private val previewable = setOf(Kind.IMAGE,Kind.TEXT,Kind.CODE,Kind.PDF,Kind.VIDEO,Kind.AUDIO)
fun MainActivity.openRemoteItem(item: RemoteItem) {
    val path = route.remote ?: return
    val copy = RemoteCopy(path,item)
    when {
        item.directory -> openNetwork(path.child(item.name))
        item.kind !in previewable -> networkOptions(item)
        item.kind == Kind.VIDEO || item.kind == Kind.AUDIO -> {
            if (item.size <= 0) offerDownload(copy) else playRemote(copy)
        }
        item.size > PREVIEW_LIMIT -> offerDownload(copy)
        else -> networkJob("Abriendo archivo",true) { status ->
            val dir = FileOps.mkdir(cacheDir,"red-${UUID.randomUUID()}")
            try {
                val file = accounts.read(path.id).openDrive().use { drive ->
                    drive.download(path.parts,item,dir,PREVIEW_LIMIT) { name,done -> status("$name\n${bytes(done)}") }
                }
                Outcome(cached = Entry(file),remoteFile = copy)
            } catch (e: Exception) {
                runCatching { FileOps.purge(dir) }
                throw e
            }
        }
    }
}

private fun MainActivity.offerDownload(copy: RemoteCopy) =
    confirm("Guardar antes de abrir","La vista previa no está disponible para este archivo. Puedes guardarlo en Descargas.","Guardar") { downloadToDefault(copy) }

fun MainActivity.downloadToDefault(copy: RemoteCopy) {
    val folder = File(root,"Download")
    download(copy,folder,true)
}

fun MainActivity.pasteDownload() {
    val copy = session.download ?: return
    val dir = route.dir ?: return
    if (route.page == Page.FILES && listing?.error == null) download(copy,dir,false)
}

private fun MainActivity.download(copy: RemoteCopy, dir: File, create: Boolean) {
    val lib = library
    networkJob("Descargando",true) { status ->
        lib.checked(dir)
        if (create && !dir.exists()) FileOps.mkdir(requireNotNull(dir.parentFile),dir.name)
        lib.writableItem(File(dir,checkedSegment(copy.item.name)))
        accounts.read(copy.parent.id).openDrive().use { drive ->
            drive.download(copy.parent.parts,copy.item,dir) { name,done -> status("$name\n${bytes(done)}") }
        }
        Outcome("Guardado en ${lib.folderLabel(dir)}",downloaded=!create)
    }
}

fun MainActivity.uploadHere() {
    val path = route.remote ?: return
    val clip = session.clip?.takeIf { !it.move } ?: return
    val profile = listing?.profiles?.firstOrNull() ?: return
    val title = if (clip.entries.size == 1) "«${clip.entries.first().name}»" else count(clip.entries.size)
    val dest = (listOf(profile.label) + path.parts).joinToString("  ›  ")
    val lib = library
    confirm("Subir a ${profile.label}","Se copiará $title en $dest (${profile.host}). Los originales se conservarán en el dispositivo.","Subir") {
        networkJob("Subiendo",true) { status ->
            try {
                accounts.read(path.id).openDrive().use { drive ->
                    drive.uploadSelection(lib,clip.entries,path.parts) { name,done -> status("$name\n${bytes(done)}") }
                }
                Outcome("Copia completada", pasted=clip.entries.map { it.file }.toSet())
            } catch (e: Exception) {
                Outcome(error=networkMessage(e) + "\nLos elementos ya subidos se conservan.")
            }
        }
    }
}

fun MainActivity.networkBar() = row().apply {
    val file = session.download
    val move = session.clip?.move == true
    background = surface(Dvg.wine)
    pad(5,4)
    put(control(Glyph.CLOSE,"Cancelar copia") {
        session.clip = null
        session.download = null
        redraw()
    })
    val label = when {
        file != null -> file.item.name
        move -> "Mover solo está disponible entre carpetas locales."
        else -> "Subir · ${count(requireNotNull(session.clip).entries.size)}"
    }
    put(label(label,14,Dvg.ivory,true,2),0,WRAP,1f)
    if (move) put(control(Glyph.FOLDER,"Archivos",true,Dvg.gold) { tab(Page.FILES) })
    else if (file != null) {
        if (route.page == Page.FILES && listing?.error == null)
            put(control(Glyph.DOWNLOAD,"Guardar aquí",true,Dvg.gold) { pasteDownload() })
        else put(control(Glyph.FOLDER,"Elegir destino",true,Dvg.gold) { tab(Page.FILES) })
    } else if (route.remote != null && listing?.error == null)
        put(control(Glyph.UPLOAD,"Subir aquí",true,Dvg.gold) { uploadHere() })
    else put(label("Elige una conexión",14,Dvg.gold,true).apply { pad(9,12) })
}
