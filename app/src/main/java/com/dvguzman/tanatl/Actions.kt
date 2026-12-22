package com.dvguzman.tanatl

import androidx.core.content.edit
import android.net.Uri
import android.os.SystemClock
import android.widget.*
import androidx.lifecycle.MutableLiveData
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

sealed interface JobEvent {
    data class Busy(val title: String, val detail: String, val cancellable: Boolean) : JobEvent
    data class Finished(val outcome: Outcome) : JobEvent
}
data class Outcome(
    val note: String = "", val error: String? = null, val open: File? = null,
    val changes: Map<File, File?> = emptyMap(), val pasted: Set<File> = emptySet(),
    val conflicts: List<Entry> = emptyList(), val destination: File? = null, val move: Boolean = false,
    val downloaded: Boolean = false, val cached: Entry? = null, val remoteFile: RemoteCopy? = null,
    val networkHome: Boolean = false
)

// Retained by Session so a rotation never starts the operation a second time.
class JobRunner {
    val state = MutableLiveData<JobEvent?>()
    private val worker = Executors.newSingleThreadExecutor()
    private val cancelled = AtomicBoolean()
    val running get() = state.value is JobEvent.Busy
    fun cancel() = cancelled.set(true)
    fun close() { cancel(); worker.shutdown() }

    fun start(title: String, cancellable: Boolean = false, work: ((String) -> Unit) -> Outcome) {
        if (running) return
        cancelled.set(false)
        state.value = JobEvent.Busy(title, "Preparando…", cancellable)
        worker.execute {
            var last = 0L
            val outcome = try {
                work { status ->
                    if (cancellable && cancelled.get()) throw CancellationException()
                    val now = SystemClock.elapsedRealtime()
                    if (now - last > 100) {
                        state.postValue(JobEvent.Busy(title, status, cancellable))
                        last = now
                    }
                }
            } catch (e: Exception) {
                Outcome(error = describe(e))
            }
            state.postValue(JobEvent.Finished(outcome))
        }
    }
}

fun MainActivity.observeJob(event: JobEvent?) {
    when (event) {
        is JobEvent.Busy -> {
            if (progressDialog == null) {
                progressDialog = panel(event.title, cancelable = false) {
                    progressLabel = label(event.detail, 15, Dvg.soft, lines = 4)
                    put(requireNotNull(progressLabel), MATCH)
                    gap(14)
                    put(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                        isIndeterminate = true
                    }, MATCH)
                    if (event.cancellable) {
                        gap(14)
                        put(control(Glyph.CLOSE, "Cancelar", true, Dvg.gold, Dvg.card) {
                            session.jobs.cancel()
                            progressLabel?.setText(R.string.cancelling)
                        }, MATCH)
                    }
                }
            }
            progressLabel?.text = event.detail
        }
        is JobEvent.Finished -> {
            val outcome = event.outcome
            session.jobs.state.value = null
            progressDialog?.dismiss()
            progressDialog = null
            progressLabel = null
            if (outcome.changes.isNotEmpty()) {
                val updated = stars.mapNotNull { old ->
                    val path = File(old)
                    val match = outcome.changes.entries.firstOrNull { path.toPath().startsWith(it.key.toPath()) }
                    if (match == null) old else match.value?.let { File(it, path.relativeTo(match.key).path).path }
                }.toSet()
                prefs.edit { putStringSet("stars", updated) }
            }
            session.selected.clear()
            session.clip?.let { clip ->
                val remaining = clip.entries.filterNot { it.file in outcome.pasted || it.file in outcome.changes }
                session.clip = if (remaining.isEmpty()) null else clip.copy(entries = remaining)
            }
            if (outcome.downloaded) session.download = null
            if (outcome.networkHome) tab(Page.NETWORK)
            else if (outcome.cached != null) preview(outcome.cached, outcome.remoteFile)
            else if (outcome.open != null) folder(outcome.open)
            else if (hasAccess() || prefs.getBoolean("private", false)) refresh()
            when {
                outcome.error != null -> message("Operación incompleta", outcome.error)
                outcome.conflicts.isNotEmpty() && outcome.destination != null -> {
                    val names = outcome.conflicts.take(3).joinToString("\n") { it.name }
                    val extra = if (outcome.conflicts.size > 3) "\n…" else ""
                    menu("Nombres repetidos", listOf(
                        Choice(Glyph.COPY, "Conservar ambos", Dvg.gold) {
                            batch(outcome.conflicts, if (outcome.move) "Moviendo" else "Copiando",
                                outcome.destination, outcome.move, keepBoth = true)
                        },
                        Choice(Glyph.FOLDER, "Elegir otro destino") { tab(Page.FILES) },
                        Choice(Glyph.CLOSE, "Omitir duplicados") { session.clip = null; redraw() }
                    ), "${outcome.note}\n\n$names$extra\n\nYa existen en el destino. Puedes conservar ambas versiones con un número en el nombre.")
                }
                outcome.note.isNotEmpty() -> toast(outcome.note)
            }
        }
        null -> Unit
    }
}

fun MainActivity.toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

fun MainActivity.createFolder() {
    val dir = route.dir ?: return
    val lib = library
    ask("Nueva carpeta", "Nombre de la carpeta", "", "Crear") { name ->
        session.jobs.start("Creando carpeta") {
            FileOps.mkdir(lib.checked(dir), name)
            Outcome("Carpeta creada")
        }
    }
}

fun MainActivity.openShortcut(file: File) {
    val lib = library
    session.jobs.start("Abriendo carpeta") {
        lib.checked(file)
        if (!file.exists()) FileOps.mkdir(requireNotNull(file.parentFile), file.name)
        require(file.isDirectory) { "Esta ubicación no es una carpeta." }
        Outcome(open = file)
    }
}

fun MainActivity.importSelected(uri: Uri, target: File) {
    val lib = library
    val app = applicationContext
    session.jobs.start("Importando archivo", true) { update ->
        app.importFile(uri, lib.checked(target)) { update(bytes(it)) }
        Outcome("Archivo importado")
    }
}

fun MainActivity.rename(entry: Entry) {
    val lib = library
    ask("Cambiar nombre", "Nombre nuevo", entry.name, "Guardar") { newName ->
        session.jobs.start("Cambiando nombre") {
            val to = FileOps.rename(lib.currentItem(entry), newName)
            Outcome("Nombre actualizado", changes = mapOf(entry.file to to))
        }
    }
}

fun MainActivity.favorite(file: File) {
    val after = stars.toMutableSet()
    val added = after.add(file.path)
    if (!added) after.remove(file.path)
    prefs.edit { putStringSet("stars", after) }
    toast(if (added) "Añadido a favoritos" else "Se quitó de favoritos")
    if (route.page == Page.STARS) refresh() else redraw()
}

fun MainActivity.toggleSelection(entry: Entry) {
    val items = session.selected
    if (items.remove(entry.file) == null) items[entry.file] = entry
    redraw()
}

fun MainActivity.selectAll() {
    listing?.rows?.forEach { session.selected[it.file] = it }
    redraw()
}

fun MainActivity.selectedOptions() {
    val rows = session.selected.values.toList()
    if (rows.isEmpty()) return
    menu(count(rows.size), listOf(
        Choice(Glyph.COPY, "Copiar") { clip(rows, false) },
        Choice(Glyph.MOVE, "Mover") { clip(rows, true) },
        Choice(Glyph.UPLOAD, "Subir a la red") { prepareUpload(rows) },
        Choice(Glyph.SELECT, if (route.page == Page.HOME) "Seleccionar los recientes de Inicio" else "Seleccionar todo") { selectAll() },
        Choice(Glyph.BIN, "Enviar a la papelera", Dvg.danger) { trash(rows) }
    ))
}

fun MainActivity.selectionBar() = row().apply {
    minimumHeight = dp(56)
    put(control(Glyph.CLOSE, "Cancelar selección") { session.selected.clear(); redraw() })
    put(label("${session.selected.size} en selección", 15, Dvg.gold, true), 0, WRAP, 1f)
    put(control(Glyph.COPY, "Copiar") { clip(session.selected.values.toList(), false) })
    put(control(Glyph.MOVE, "Mover") { clip(session.selected.values.toList(), true) })
    put(control(Glyph.MORE, "Acciones de selección") { selectedOptions() })
}

fun MainActivity.prepareUpload(rows: List<Entry>) {
    session.clip = Clipboard(topLevel(rows), false)
    tab(Page.NETWORK)
}

fun MainActivity.clip(rows: List<Entry>, move: Boolean) {
    session.selected.clear()
    session.clip = Clipboard(topLevel(rows), move)
    redraw()
}

fun MainActivity.clipboardBar() = row().apply {
    val clip = requireNotNull(session.clip)
    val verb = if (clip.move) "Mover" else "Copiar"
    val here = route.page == Page.FILES && listing?.error == null
    background = surface(Dvg.wine)
    pad(5, 4)
    put(control(Glyph.CLOSE, "Cancelar $verb") { session.clip = null; redraw() })
    put(label("$verb · ${count(clip.entries.size)}", 14, Dvg.ivory, true, 2), 0, WRAP, 1f)
    put(control(if (here) Glyph.PASTE else Glyph.FOLDER, if (here) "Pegar aquí" else "Elegir destino", true,
        Dvg.gold) { if (here) paste() else tab(Page.FILES) })
}

fun MainActivity.paste() {
    val clipboard = session.clip ?: return
    val destination = route.dir ?: return
    if (route.page != Page.FILES) return
    batch(clipboard.entries, if (clipboard.move) "Moviendo" else "Copiando", destination, clipboard.move)
}

fun MainActivity.trash(rows: List<Entry>) {
    val entries = topLevel(rows)
    val title = if (entries.size == 1) "«${entries.first().name}»" else count(entries.size)
    confirm("Enviar a la papelera", "Podrás recuperar $title desde la papelera de Tanatl.", "Enviar a la papelera", true) {
        batch(entries, "Enviando a la papelera", null, true)
    }
}

private fun MainActivity.batch(rows: List<Entry>, title: String, destination: File?, move: Boolean, keepBoth: Boolean = false) {
    val lib = library
    session.jobs.start(title, true) { status ->
        val result = lib.runBatch(rows, destination, move, keepBoth) { index, item, size ->
            status("${index + 1} de ${rows.size} · ${item.name}" + if (size > 0) "\n${bytes(size)}" else "")
        }
        val summary = "Completados: ${result.completed.size} de ${rows.size}."
        val failure = result.failure?.let { (item, reason) -> "${item.name}\n${describe(reason)}\n\n$summary" }
        val note = when {
            result.conflicts.isNotEmpty() -> summary
            destination == null -> "En la papelera · ${count(result.completed.size)}"
            else -> "Listo · ${count(result.completed.size)}"
        }
        Outcome(note, error = failure, changes = if (move) result.completed else emptyMap(),
            pasted = if (destination != null) result.completed.keys else emptySet(),
            conflicts = result.conflicts, destination = destination, move = move)
    }
}

fun MainActivity.resolveBin(entry: Entry, restore: Boolean) {
    val lib = library
    session.jobs.start(if (restore) "Restaurando" else "Eliminando") {
        lib.resolveTrash(entry, restore)
        Outcome(if (restore) "Elemento restaurado" else "Elemento eliminado")
    }
}
