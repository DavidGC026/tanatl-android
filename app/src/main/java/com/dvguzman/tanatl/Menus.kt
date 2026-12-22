package com.dvguzman.tanatl

import androidx.core.content.edit
import android.app.Dialog
import android.graphics.Color
import androidx.core.graphics.drawable.toDrawable
import android.text.InputType
import android.view.*
import android.view.inputmethod.EditorInfo
import android.widget.*
import java.io.File

data class Choice(val icon: Glyph, val title: String, val tint: Int = Dvg.ivory, val run: () -> Unit)

fun MainActivity.sizePanel(dialog: Dialog) {
    dialog.window?.run {
        setGravity(if (wide || compact) Gravity.CENTER else Gravity.BOTTOM)
        setLayout(minOf(dp(480), resources.displayMetrics.widthPixels - dp(24)), WRAP)
    }
}

fun MainActivity.panel(title: String, description: String = "", cancelable: Boolean = true,
                       build: LinearLayout.(Dialog) -> Unit): Dialog {
    val dialog = Dialog(this)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.setCancelable(cancelable)
    dialog.setCanceledOnTouchOutside(cancelable)
    val content = col().apply {
        background = surface(Dvg.rail, 20, Dvg.line)
        pad(16)
        put(label(title, 21, Dvg.ivory, true, 3).apply { pad(8, 6) }, MATCH)
        if (description.isNotEmpty()) {
            put(label(description, 15, Dvg.soft, lines = 80).apply {
                pad(8, 8)
                setLineSpacing(dp(3).toFloat(), 1f)
            }, MATCH)
        }
        gap(8)
        build(dialog)
    }
    val scroll = ScrollView(this).apply {
        isFocusable = false
        descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        addView(content, MATCH, WRAP)
    }
    dialog.setContentView(scroll)
    dialog.window?.apply {
        setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        setDimAmount(.62f)
        @Suppress("DEPRECATION") // Keep dialogs above the IME on API 26–29.
        setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        if (!cancelable) addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        attributes = attributes.apply { verticalMargin = .035f }
    }
    if (cancelable) {
        activeDialog?.dismiss()
        activeDialog = dialog
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
    }
    dialog.show()
    sizePanel(dialog)
    if (tv) content.getFocusables(View.FOCUS_FORWARD).firstOrNull()?.requestFocus()
    return dialog
}

fun MainActivity.menu(title: String, choices: List<Choice>, description: String = "") {
    panel(title, description) { dialog ->
        for (item in choices) {
            val button = row().apply {
                minimumHeight = dp(49)
                pad(10, 10)
                put(LineIcon(context, item.icon, item.tint), dp(22), dp(22))
                gap(15)
                put(label(item.title, 16, item.tint, lines = 3), 0, WRAP, 1f)
                action(item.title) { dialog.dismiss(); item.run() }
            }
            put(button, MATCH)
        }
    }
}

fun MainActivity.message(title: String, body: String) =
    menu(title, listOf(Choice(Glyph.CHECK, "Entendido", Dvg.gold) {}), body)

fun MainActivity.confirm(title: String, body: String, accept: String, dangerous: Boolean = false,
                         yes: () -> Unit) =
    menu(title, listOf(Choice(Glyph.CLOSE, "Cancelar") {},
        Choice(if (dangerous) Glyph.BIN else Glyph.CHECK, accept, if (dangerous) Dvg.danger else Dvg.gold, yes)), body)

fun MainActivity.ask(title: String, hint: String, value: String, submit: String, isSearch: Boolean = false,
                     action: (String) -> Unit) {
    panel(title) { dialog ->
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine()
            setTextColor(Dvg.ivory)
            setHintTextColor(Dvg.muted)
            this.hint = hint
            contentDescription = hint
            textSize = 17f
            minimumHeight = dp(54)
            background = states(Dvg.card, 12, Dvg.line, Dvg.card)
            pad(12, 9)
            imeOptions = if (isSearch) EditorInfo.IME_ACTION_SEARCH else EditorInfo.IME_ACTION_DONE
            setText(value)
            setSelection(0, if (isSearch) value.length else value.lastIndexOf('.').takeIf { it > 0 } ?: value.length)
        }
        put(input, MATCH)
        val error = label("", 14, Dvg.danger, lines = 3).apply { visibility = View.GONE }
        put(error, MATCH)
        fun send() {
            val text = input.text.toString().trim()
            val invalid = when {
                text.isEmpty() -> "Escribe un nombre para continuar."
                isSearch -> null
                text.equals(Library.BIN, true) -> "Nombre reservado para la papelera."
                else -> runCatching { FileOps.validateName(text) }.exceptionOrNull()?.message
            }
            if (invalid != null) {
                error.text = invalid
                error.visibility = View.VISIBLE
                input.requestFocus()
                return
            }
            dialog.dismiss()
            action(text)
        }
        input.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_DONE || id == EditorInfo.IME_ACTION_SEARCH) { send(); true } else false
        }
        gap(16)
        val buttons = row().apply {
            val cancel = label("Cancelar", 16, Dvg.soft, true).apply {
                minimumHeight = dp(48)
                gravity = Gravity.CENTER
                action("Cancelar", states(Dvg.card)) { dialog.dismiss() }
            }
            put(cancel, 0, WRAP, 1f)
            gap(10)
            put(label(submit, 16, Dvg.ivory, true, 2).apply {
                minimumHeight = dp(48)
                gravity = Gravity.CENTER
                action(submit, states(Dvg.red)) { send() }
            }, 0, WRAP, 1f)
        }
        put(buttons, MATCH)
        input.requestFocus()
        if (!tv) input.post {
            if (dialog.isShowing) {
                val keyboard = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                keyboard?.showSoftInput(input, 0)
            }
        }
    }
}

fun MainActivity.search() {
    val scope = route.dir ?: root
    val location = library.folderLabel(scope)
    ask("Buscar en $location", "Nombre o extensión", route.query, "Buscar", true) {
        go(Route(Page.SEARCH, scope, it))
    }
}

fun MainActivity.sortMenu() {
    menu("Ordenar", Order.entries.map { choice ->
        Choice(if (order == choice) Glyph.CHECK else Glyph.SORT, choice.title,
            if (order == choice) Dvg.gold else Dvg.ivory) {
            prefs.edit { putInt("order", choice.ordinal) }
            route.position = 0
            route.offset = 0
            route.focus = null
            load()
        }
    })
}

fun MainActivity.units() {
    menu("Unidades", library.volumes.map {
        Choice(Glyph.DRIVE, it.label) { go(Route(Page.FILES, it.root), reset = true) }
    })
}

fun MainActivity.breadcrumbs(dir: File) {
    val volume = runCatching { library.volume(dir) }.getOrElse { units(); return }
    val chain = generateSequence(dir) { if (it == volume.root) null else it.parentFile }.toList().asReversed()
    menu("Ubicación", chain.map {
        Choice(if (it == volume.root) Glyph.DRIVE else Glyph.FOLDER,
            if (it == volume.root) volume.label else it.name, if (it == dir) Dvg.gold else Dvg.ivory) {
            if (dir != it) folder(it)
        }
    })
}

fun MainActivity.settings() {
    val choices = mutableListOf(
        Choice(Glyph.EYE, if (hidden) "Ocultar archivos ocultos" else "Mostrar archivos ocultos") {
            prefs.edit { putBoolean("hidden", !hidden) }
            refresh()
        },
        Choice(Glyph.SHIELD, if (privateMode) "Permitir acceso al dispositivo" else "Permisos de almacenamiento") { permissions() },
        Choice(Glyph.INFO, "Acerca de Tanatl") {
            message("Tanatl 0.2.0-preview", "Explorador para Android y TV · DVG\n\nMantén pulsado un archivo para abrir sus opciones. La papelera conserva los archivos en su unidad hasta que decidas eliminarlos.\n\nEl espacio local pertenece a Tanatl y se borra al desinstalar la aplicación.\n\nDiseño e iconos de Tanatl. Licencia MIT incluida en la aplicación.")
        }
    )
    if (privateMode) choices.add(0, Choice(Glyph.IMPORT, "Importar archivo") { pickFile(root) })
    menu("Ajustes", choices, if (privateMode) "Espacio local · Los archivos locales se borran al desinstalar Tanatl." else "Almacenamiento del dispositivo")
}

fun MainActivity.more() {
    val choices = mutableListOf<Choice>()
    val path = route.dir
    if (route.page == Page.FILES && path != null) {
        choices += Choice(Glyph.NEW, "Nueva carpeta") { createFolder() }
        choices += Choice(Glyph.IMPORT, "Importar archivo") { pickFile(path) }
        if (library.volumes.none { it.root == path }) {
            choices += Choice(Glyph.STAR, if (path.path in stars) "Quitar carpeta de favoritos" else "Añadir carpeta a favoritos") { favorite(path) }
        }
        if (session.download != null) choices += Choice(Glyph.DOWNLOAD, "Guardar aquí", Dvg.gold) { pasteDownload() }
        if (session.clip != null) choices += Choice(Glyph.PASTE, "Pegar aquí", Dvg.gold) { paste() }
    }
    if (route.page !in setOf(Page.BIN, Page.HOME) && !listing?.rows.isNullOrEmpty())
        choices += Choice(Glyph.SELECT, "Seleccionar todo") { selectAll() }
    if (library.volumes.size > 1) choices += Choice(Glyph.DRIVE, "Unidades") { units() }
    choices += Choice(Glyph.REFRESH, "Actualizar") { refresh() }
    choices += Choice(Glyph.SETTINGS, "Ajustes") { settings() }
    menu("Más opciones", choices)
}

fun MainActivity.options(entry: Entry) {
    route.focus = entry.file.path
    val items = mutableListOf<Choice>()
    if (entry.origin != null) {
        items += Choice(Glyph.HISTORY, "Restaurar", Dvg.gold) { resolveBin(entry, true) }
        items += Choice(Glyph.INFO, "Detalles") { details(entry) }
        items += Choice(Glyph.BIN, "Eliminar definitivamente", Dvg.danger) {
            confirm("Eliminar definitivamente", "«${entry.name}» se borrará de la unidad. Esta acción es irreversible.", "Eliminar", true) {
                resolveBin(entry, false)
            }
        }
    } else {
        if (!entry.dir) {
            items += Choice(Glyph.OPEN, "Abrir con…") { sendFile(entry, false) }
            items += Choice(Glyph.SHARE, "Compartir") { sendFile(entry, true) }
        }
        items += Choice(Glyph.SELECT, "Seleccionar") { toggleSelection(entry) }
        items += Choice(Glyph.STAR, if (entry.file.path in stars) "Quitar de favoritos" else "Añadir a favoritos") { favorite(entry.file) }
        items += Choice(Glyph.COPY, "Copiar") { clip(listOf(entry), false) }
        items += Choice(Glyph.MOVE, "Mover") { clip(listOf(entry), true) }
        items += Choice(Glyph.UPLOAD, "Subir a la red") { prepareUpload(listOf(entry)) }
        items += Choice(Glyph.EDIT, "Cambiar nombre") { rename(entry) }
        if (route.page != Page.FILES && entry.file.parentFile != null)
            items += Choice(Glyph.FOLDER, "Ver en su carpeta") { folder(requireNotNull(entry.file.parentFile)) }
        items += Choice(Glyph.INFO, "Detalles") { details(entry) }
        items += Choice(Glyph.BIN, "Enviar a la papelera", Dvg.danger) { trash(listOf(entry)) }
    }
    menu(entry.name, items)
}

fun MainActivity.details(entry: Entry) {
    val size = if (entry.dir) "" else "\nTamaño: ${bytes(entry.size)} (${entry.size} bytes)"
    val date = if (entry.origin != null) "En la papelera desde" else "Modificado"
    val at = entry.origin ?: entry.file
    message("Detalles", "${entry.name}\n\nTipo: ${entry.kind.title}$size\n$date: ${whenText(entry.modified)}\n\nUbicación\n${at.parent}")
}
