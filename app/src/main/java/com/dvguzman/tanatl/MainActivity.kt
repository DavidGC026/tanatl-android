package com.dvguzman.tanatl

import androidx.core.content.edit
import android.Manifest
import android.app.Dialog
import android.content.Intent
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.net.Uri
import androidx.core.net.toUri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.util.concurrent.*

enum class Page(val title: String, val icon: Glyph) {
    HOME("Inicio", Glyph.HOME), FILES("Archivos", Glyph.FOLDER),
    NETWORK("Red", Glyph.CLOUD), STARS("Favoritos", Glyph.STAR), BIN("Papelera", Glyph.BIN),
    SEARCH("Resultados", Glyph.SEARCH), RECENT("Recientes", Glyph.HISTORY)
}
data class Route(val page: Page = Page.HOME, val dir: File? = null, val query: String = "", val remote: RemotePath? = null) {
    var focus: String? = null
    var position = 0
    var offset = 0
}
data class Clipboard(val entries: List<Entry>, val move: Boolean)
data class Listing(
    private val entries: List<Entry> = emptyList(), val home: Home? = null,
    val notice: String? = null, val error: String? = null, val profiles: List<ConnectionInfo> = emptyList(),
    val localFolder: FolderContents<Entry>? = null, val remoteFolder: FolderContents<RemoteItem>? = null,
    val showHidden: Boolean = false
) {
    val rows get() = localFolder?.visible(showHidden) ?: entries
    val remoteItems get() = remoteFolder?.visible(showHidden).orEmpty()
    val hiddenCount get() = localFolder?.hiddenCount ?: remoteFolder?.hiddenCount ?: 0
    val onlyHidden get() = hiddenCount > 0 && rows.isEmpty() && remoteItems.isEmpty()
}
class Session : ViewModel() {
    val history = mutableListOf(Route())
    val temporary = ConcurrentHashMap<String, Account>()
    var download: RemoteCopy? = null
    var clip: Clipboard? = null
        set(value) {
            if (value != null) download = null
            field = value
        }
    val selected = linkedMapOf<File, Entry>()
    var importTarget: File? = null
    var importUri: Uri? = null
    val jobs = JobRunner()
    override fun onCleared() { jobs.close(); temporary.clear() }
}

class MainActivity : ComponentActivity() {
    val prefs by lazy { getSharedPreferences("tanatl", MODE_PRIVATE) }
    val session by lazy { ViewModelProvider(this)[Session::class.java] }
    val route get() = session.history.last()
    val config get() = resources.configuration
    val tv get() = config.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION ||
        packageManager.hasSystemFeature("android.software.leanback") || packageManager.hasSystemFeature("amazon.hardware.fire_tv")
    val wide get() = tv || (config.screenWidthDp >= 700 && config.screenHeightDp >= 350 &&
        config.fontScale <= 1.35f)
    val compact get() = config.screenHeightDp < 480
    val grid get() = prefs.getBoolean("grid", tv) && route.page != Page.BIN
    val hidden get() = prefs.getBoolean("hidden", false)
    val stars get() = prefs.getStringSet("stars", emptySet()).orEmpty().toSet()
    val order get() = Order.entries.getOrElse(prefs.getInt("order", 0)) { Order.NAME }
    val privateMode get() = !hasAccess()
    val rootView by lazy { FrameLayout(this).apply { setBackgroundColor(Dvg.base) } }
    lateinit var library: Library
    val root get() = library.volumes.first().root
    val accounts by lazy { AccountStore(applicationContext, session.temporary) }
    val networkIo = Executors.newFixedThreadPool(3)
    val io = Executors.newSingleThreadExecutor()
    private var continueLocal: (() -> Unit)? = null
    private val localAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val next = continueLocal
        continueLocal = null
        if (granted) next?.invoke()
        else if (Build.VERSION.SDK_INT >= 37 && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_LOCAL_NETWORK)) {
            confirm("Permitir red local","Activa el permiso de dispositivos cercanos de Tanatl y vuelve a intentarlo.","Abrir ajustes") {
                runCatching {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,"package:$packageName".toUri()))
                }.onFailure { toast("Abre Ajustes → Aplicaciones → Tanatl → Permisos.") }
            }
        } else toast("Sin permiso de red local. Puedes activarlo en los ajustes de Tanatl.")
    }
    fun withNetworkPermission(local: Boolean, run: () -> Unit) {
        if (local && Build.VERSION.SDK_INT >= 37 &&
            checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            continueLocal = run
            localAccess.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        } else run()
    }
    val thumbnails = Thumbnails()
    var listing: Listing? = null
    var listView: RecyclerView? = null
    var homeScroll: ScrollView? = null
    var lastEntry: Entry? = null
    var inspector: Inspector? = null
    var activeDialog: Dialog? = null
    var pairingDialog: Dialog? = null
    var progressDialog: Dialog? = null
    var progressLabel: TextView? = null
    private var request = 0L
    private var pending: Future<*>? = null
    private var paused = false
    private var lastGranted: Boolean? = null

    private val legacy = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (!hasAccess()) message("Sin permiso", "Puedes habilitar el acceso desde Ajustes o usar el espacio local.")
        resumeLibrary()
    }
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) session.importTarget = null
        session.importUri = uri
        resumeImport()
    }

    private fun resumeImport() {
        val uri = session.importUri ?: return
        if (!::library.isInitialized || session.jobs.running) return
        val target = session.importTarget
        session.importUri = null
        session.importTarget = null
        if (target != null) importSelected(uri, target)
        else message("Importación pendiente", "Vuelve a elegir la carpeta de destino y el archivo.")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        session.importTarget?.let { outState.putString("importTarget", it.path) }
        session.importUri?.let { outState.putString("importUri", it.toString()) }
        super.onSaveInstanceState(outState)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (listing != null) redraw()
        else if (privateMode && !prefs.getBoolean("private", false)) showAccess()
        listOfNotNull(activeDialog, progressDialog).forEach { dialog ->
            if (dialog.window?.attributes?.width != MATCH) sizePanel(dialog)
        }
    }
    fun pickFile(target: File) {
        session.importTarget = target
        runCatching { picker.launch(arrayOf("*/*")) }.onFailure {
            session.importTarget = null
            message("No hay selector", "Este dispositivo no tiene un selector de archivos compatible.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cache = cacheDir
        io.submit {
            val previous = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(1)
            cache.listFiles()?.filter { it.isDirectory && it.name.matches(Regex("red-[0-9a-f-]{36}")) &&
                it.lastModified() < previous && !java.nio.file.Files.isSymbolicLink(it.toPath()) }
                ?.forEach { runCatching { FileOps.purge(it) } }
        }
        if (savedInstanceState != null && session.importTarget == null) {
            session.importTarget = savedInstanceState.getString("importTarget")?.let(::File)
            session.importUri = savedInstanceState.getString("importUri")?.toUri()
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(rootView)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = back()
        })
        session.jobs.state.observe(this) { event -> observeJob(event) }
    }

    override fun onStop() {
        pairingDialog?.dismiss()
        super.onStop()
    }

    override fun onPause() {
        rememberPosition()
        paused = true
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (paused || lastGranted == null) resumeLibrary()
        paused = false
    }

    private fun resumeLibrary() {
        val granted = hasAccess()
        if (lastGranted != null && lastGranted != granted) {
            session.history.apply { clear(); add(Route()) }
            session.selected.clear()
            session.clip = null
            session.download = null
            activeDialog?.dismiss()
            listing = null
            thumbnails.clear()
        }
        lastGranted = granted
        if (!granted && !prefs.getBoolean("private", false)) {
            pending?.cancel(true)
            request++
            showAccess()
            return
        }
        if (session.jobs.running && ::library.isInitialized) return
        load()
    }

    fun usePrivate() {
        prefs.edit { putBoolean("private", true) }
        resumeLibrary()
    }

    fun permissions() {
        if (Build.VERSION.SDK_INT < 30 && privateMode) {
            legacy.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
            return
        }
        val app = "package:$packageName".toUri()
        val intents = mutableListOf<Intent>()
        if (Build.VERSION.SDK_INT >= 30) {
            intents.add(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, app))
            intents.add(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
        intents.add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))
        intents.add(Intent(Settings.ACTION_SETTINGS))
        if (!intents.any { runCatching { startActivity(it) }.isSuccess })
            message("Acceso a archivos", "En los ajustes del dispositivo, abre Aplicaciones y permite el acceso a archivos para Tanatl.")
    }

    fun rememberPosition() {
        listView?.let { list ->
            val lm = list.layoutManager as? LinearLayoutManager ?: return@let
            val index = lm.findFirstVisibleItemPosition()
            if (index >= 0) {
                route.position = index
                route.offset = (lm.findViewByPosition(index)?.top ?: 0) - list.paddingTop
            }
        }
        homeScroll?.let { route.offset = it.scrollY }
    }

    fun go(to: Route, reset: Boolean = false) {
        rememberPosition()
        if (reset) {
            session.history.clear()
            if (to.page != Page.HOME) session.history += Route()
        }
        if (session.history.lastOrNull() != to) session.history += to
        session.selected.clear()
        load()
    }

    fun folder(dir: File) = go(Route(Page.FILES, dir))
    fun tab(page: Page) = go(Route(page, if (page == Page.FILES) root else null), reset = true)
    fun back() {
        when {
            session.selected.isNotEmpty() -> { session.selected.clear(); redraw() }
            session.history.size > 1 -> {
                session.history.removeAt(session.history.lastIndex)
                load()
            }
            session.clip != null || session.download != null -> { session.clip = null; session.download = null; redraw() }
            else -> finish()
        }
    }

    fun refresh() { rememberPosition(); load() }

    fun load() {
        val number = ++request
        pending?.cancel(true)
        val destination = route
        val showHidden = hidden
        val sort = order
        val pinned = stars
        val context = applicationContext
        inspector?.clear()
        inspector = null
        lastEntry = null
        listing = null
        listView = null
        homeScroll = null
        rootView.removeAllViews()
        val loading = col().apply {
            gravity = Gravity.CENTER
            put(ProgressBar(context).apply { indeterminateTintList = ColorStateList.valueOf(Dvg.gold) }, dp(36), dp(36))
            gap(12)
            put(label(if (destination.page == Page.SEARCH) "Buscando…" else if (destination.remote != null) "Conectando…" else "Abriendo…", 16))
        }
        rootView.postDelayed({
            if (request == number && listing == null && !isDestroyed) rootView.addView(loading, MATCH, MATCH)
        }, 170)
        val worker = if (destination.page == Page.NETWORK) networkIo else io
        pending = worker.submit {
            val lib = runCatching { Library(context.volumes()) }.getOrElse { error ->
                runOnUiThread { if (number == request) showStorageError(error) }
                return@submit
            }
            val result = try {
                when (destination.page) {
                    Page.NETWORK -> networkListing(destination, showHidden, sort)
                    Page.HOME, Page.RECENT -> {
                        val home = context.home(lib, showHidden)
                        // Select-all may only affect the entries rendered on the current page.
                        val visible = if (destination.page == Page.HOME) home.recent.take(6) else home.recent
                        Listing(visible, home.copy(recent = visible))
                    }
                    Page.FILES -> {
                        val all = lib.list(requireNotNull(destination.dir), hidden = true).ordered(sort)
                        Listing(localFolder = FolderContents(all, Entry::hidden), showHidden = showHidden)
                    }
                    Page.STARS -> {
                        val files = pinned.mapNotNull { path ->
                            runCatching { lib.checked(File(path), allowRoot = false) }.getOrNull()
                                ?.takeIf { it.exists() }?.let { Entry(it) }
                        }
                        Listing(files.ordered(sort), notice = if (files.size != pinned.size) "Algunos favoritos no están disponibles." else null)
                    }
                    Page.BIN -> lib.bin().let { Listing(it.entries, notice = it.notice) }
                    Page.SEARCH -> lib.search(destination.dir ?: lib.volumes.first().root,
                        destination.query, showHidden).let { Listing(it.entries.ordered(sort), notice = it.notice) }
                }
            } catch (_: CancellationException) {
                return@submit
            } catch (error: Exception) {
                Listing(emptyList(), error = if (destination.page == Page.NETWORK) networkMessage(error) else describe(error))
            }
            runOnUiThread {
                if (!isDestroyed && number == request) {
                    library = lib
                    listing = result
                    session.selected.keys.retainAll(result.rows.map { it.file }.toSet())
                    drawScreen(result)
                    resumeImport()
                }
            }
        }
    }

    fun redraw() {
        rememberPosition()
        listing?.let { drawScreen(it) }
    }

    override fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_H && event.hasModifiers(KeyEvent.META_CTRL_ON) &&
            listing != null && activeDialog == null && progressDialog == null &&
            (route.page == Page.FILES || route.remote != null || route.page == Page.SEARCH)) {
            toggleHidden()
            return true
        }
        return super.onKeyShortcut(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (listing != null && keyCode == KeyEvent.KEYCODE_MENU) {
            if (route.page == Page.NETWORK) {
                val item = currentFocus?.getTag(R.id.network_target)
                when (item) {
                    is RemoteItem -> networkOptions(item)
                    is ConnectionInfo -> connectionOptions(item)
                    else -> networkMore()
                }
                return true
            }
            val entry = lastEntry
            if (entry != null && currentFocus?.tag == entry.file.path) options(entry) else more()
            return true
        }
        if (listing != null && keyCode == KeyEvent.KEYCODE_SEARCH) {
            if (route.page == Page.NETWORK) networkSearch() else search()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onDestroy() {
        request++
        pending?.cancel(true)
        inspector?.clear()
        io.shutdownNow()
        networkIo.shutdownNow()
        continueLocal = null
        thumbnails.close()
        activeDialog?.dismiss()
        progressDialog?.dismiss()
        super.onDestroy()
    }
}

fun describe(error: Throwable): String = when (error) {
    is FileAlreadyExistsException -> "Ya existe un elemento con ese nombre. No se reemplazó."
    is SecurityException -> "El sistema no permite acceder a este elemento."
    is CancellationException -> "Operación cancelada."
    is java.io.FileNotFoundException -> "El archivo ya no está disponible."
    else -> error.message?.take(280) ?: "No se pudo completar la operación."
}
