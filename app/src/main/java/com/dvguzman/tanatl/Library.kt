package com.dvguzman.tanatl

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes
import java.text.Collator
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CancellationException

enum class Kind(val title: String) {
    DIRECTORY("Carpeta"), IMAGE("Imagen"), VIDEO("Video"), AUDIO("Audio"), PDF("PDF"),
    TEXT("Texto"), CODE("Código"), ARCHIVE("Comprimido"), APK("Aplicación"),
    DOC("Documento"), TABLE("Hoja de cálculo"), SLIDES("Presentación"), OTHER("Archivo");

    companion object {
        private val dotTextFiles = setOf(
            ".gitignore", ".gitattributes", ".gitconfig", ".gitmodules", ".dockerignore", ".editorconfig",
            ".bashrc", ".bash_profile", ".zshrc", ".profile", ".vimrc", ".htaccess", ".env"
        )

        fun of(file: File, dir: Boolean = file.isDirectory): Kind {
            if (dir) return DIRECTORY
            if (file.name.startsWith('.') && file.name.lowercase(Locale.ROOT) in dotTextFiles) return TEXT
            return when (file.extension.lowercase(Locale.ROOT)) {
                "jpg","jpeg","png","gif","bmp","heic","heif","webp","avif" -> IMAGE
                "mp4","m4v","mkv","webm","avi","3gp","mov","ts","mpg" -> VIDEO
                "mp3","m4a","wav","ogg","opus","aac","flac","amr" -> AUDIO
                "pdf" -> PDF
                "txt","md","log","srt","lrc","ini","vtt" -> TEXT
                "json","xml","kt","java","py","css","html","js","tsv","sh","rs","yml","yaml","svg" -> CODE
                "zip","gz","rar","7z","tar","bz2","xz" -> ARCHIVE
                "apk","apks","xapk" -> APK
                "doc","docx","odt","rtf","epub" -> DOC
                "xls","xlsx","ods","csv" -> TABLE
                "ppt","pptx","odp" -> SLIDES
                else -> OTHER
            }
        }
    }
}

data class Entry(
    val file: File, val kind: Kind = Kind.of(file),
    val size: Long = if (kind == Kind.DIRECTORY) 0L else file.length(),
    val modified: Long = file.lastModified(), val origin: File? = null
) {
    val dir get() = kind == Kind.DIRECTORY
    val name get() = file.name
    val hidden get() = name.startsWith('.')
}

/** Both projections are built on the listing worker. Switching views needs no second directory read. */
class FolderContents<T>(private val all: List<T>, isHidden: (T) -> Boolean) {
    private val regular = if (all.none(isHidden)) all else all.filterNot(isHidden)
    val hiddenCount get() = all.size - regular.size
    fun visible(showHidden: Boolean) = if (showHidden) all else regular
}

enum class Order(val title: String) {
    NAME("Nombre · A a Z"), REVERSE("Nombre · Z a A"), DATE("Más recientes"), SIZE("Mayor tamaño")
}

fun List<Entry>.ordered(order: Order): List<Entry> {
    val collator = Collator.getInstance(Locale.forLanguageTag("es-MX")).apply { strength = Collator.SECONDARY }
    val names = Comparator<Entry> { a, b -> collator.compare(a.name, b.name) }
    val byField = when (order) {
        Order.NAME -> names
        Order.REVERSE -> names.reversed()
        Order.DATE -> compareByDescending<Entry> { it.modified }.then(names)
        Order.SIZE -> compareByDescending<Entry> { it.size }.then(names)
    }
    return sortedWith(compareBy<Entry> { !it.dir }.then(byField))
}

private val marks = Regex("\\p{M}+")
fun normalized(text: String): String =
    Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(marks, "")

data class Volume(val root: File, val label: String)
data class Results(val entries: List<Entry>, val notice: String? = null)

class Library(val volumes: List<Volume>) {
    companion object {
        const val BIN = ".tanatl-papelera"
        private const val MAX_RESULTS = 2000
        private val bucketPattern = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
    }

    fun volume(file: File): Volume = volumes.firstOrNull { file.toPath().startsWith(it.root.toPath()) }
        ?: throw IOException("La unidad ya no está disponible.")

    // The root is canonicalized when mounted. Reject aliases, including links in ancestors.
    fun checked(file: File, allowRoot: Boolean = true, allowBin: Boolean = false): File {
        val root = volume(file).root
        if (file != file.canonicalFile || (!allowRoot && file == root)) throw IOException("Ruta no permitida.")
        val rel = file.relativeTo(root).path
        val folded = rel.lowercase(Locale.ROOT)
        if (!allowBin && (folded == BIN || folded.startsWith("$BIN/"))) throw IOException("Usa la sección Papelera.")
        if (folded == "android/data" || folded == "android/obb" || folded.startsWith("android/data/") ||
            folded.startsWith("android/obb/")) throw IOException("Android restringe esta carpeta.")
        return file
    }

    fun currentItem(entry: Entry): File {
        val file = writableItem(entry.file)
        val now = inspect(file, hidden = true)
        if (now == null || entry.kind != now.kind || entry.size != now.size || entry.modified != now.modified) {
            throw IOException("«${entry.name}» cambió o ya no existe. Vuelve a seleccionarlo.")
        }
        return file
    }

    fun writableItem(file: File): File {
        checked(file, allowRoot = false)
        if (file.parentFile == volume(file).root && file.name.equals("Android", true)) throw IOException("Carpeta protegida de Android.")
        return file
    }

    // One metadata lookup per entry. Do not follow a symlink while collecting a listing.
    fun inspect(file: File, hidden: Boolean): Entry? {
        if (!hidden && file.name.startsWith('.') || file.name.equals(BIN, true)) return null
        val attrs = try {
            Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        } catch (_: IOException) { return null }
        catch (_: SecurityException) { return null }
        if (!attrs.isDirectory && !attrs.isRegularFile) return null
        return Entry(file, Kind.of(file, attrs.isDirectory), if (attrs.isDirectory) 0L else attrs.size(),
            attrs.lastModifiedTime().toMillis())
    }

    fun list(dir: File, hidden: Boolean): List<Entry> {
        val items = ArrayList<Entry>()
        checked(dir)
        try {
            Files.newDirectoryStream(dir.toPath()).use { children ->
                for (child in children) {
                    if (Thread.currentThread().isInterrupted) throw CancellationException()
                    inspect(child.toFile(), hidden)?.let(items::add)
                }
            }
        } catch (e: IOException) {
            throw IOException("No se pudo leer la carpeta. Revisa el acceso o la unidad.", e)
        }
        return items
    }

    fun search(start: File, query: String, hidden: Boolean): Results {
        val words = normalized(query.trim()).split(Regex("\\s+"))
        val hits = mutableListOf<Entry>()
        val pending = ArrayDeque<File>()
        pending.add(checked(start))
        var skipped = 0
        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            if (Thread.currentThread().isInterrupted) throw CancellationException()
            try {
                Files.newDirectoryStream(checked(current).toPath()).use { children ->
                    for (path in children) {
                        if (Thread.currentThread().isInterrupted) throw CancellationException()
                        val entry = inspect(path.toFile(), hidden) ?: continue
                        if (entry.dir) pending.addLast(entry.file)
                        val name = normalized(entry.name)
                        if (words.all(name::contains)) hits.add(entry)
                        if (hits.size == MAX_RESULTS)
                            return Results(hits, "Primeros $MAX_RESULTS resultados. Escribe más para acotar.")
                    }
                }
            } catch (_: IOException) { skipped++ }
            catch (_: SecurityException) { skipped++ }
            catch (_: java.nio.file.DirectoryIteratorException) { skipped++ }
        }
        return Results(hits, if (skipped > 0) "Carpetas sin acceso: $skipped" else null)
    }

    fun trash(file: File): Entry {
        writableItem(file)
        val root = volume(file).root
        val bin = checked(File(root, BIN), allowBin = true)
        if (!bin.isDirectory && !bin.mkdir()) throw IOException("No se pudo abrir la papelera de esta unidad.")
        val bucket = FileOps.mkdir(bin, UUID.randomUUID().toString())
        val meta = File(bucket, "origen")
        val container = FileOps.mkdir(bucket, "datos")
        try {
            Files.write(meta.toPath(), file.relativeTo(root).path.toByteArray(), java.nio.file.StandardOpenOption.CREATE_NEW)
            val moved = FileOps.transfer(file, container, true)
            return Entry(moved, modified = meta.lastModified(), origin = file)
        } catch (e: Exception) {
            // Remove only empty metadata, never remove a possibly recovered file.
            if (container.delete()) { meta.delete(); bucket.delete() }
            throw e
        }
    }

    private fun readBucket(bucket: File): Entry {
        val root = volume(bucket).root
        require(bucket.parentFile == File(root, BIN) && bucketPattern.matches(bucket.name))
        val meta = checked(File(bucket, "origen"), allowBin = true)
        require(meta.isFile && meta.length() in 1..8192)
        val origin = writableItem(File(root, meta.readText()))
        val file = checked(File(File(bucket, "datos"), origin.name), allowBin = true)
        require(file.exists())
        return Entry(file, modified = meta.lastModified(), origin = origin)
    }

    fun bin(): Results {
        var missing = 0
        val entries = volumes.flatMap { volume ->
            val bin = File(volume.root, BIN)
            if (!bin.exists()) return@flatMap emptyList()
            val buckets = runCatching { checked(bin, allowBin = true).listFiles() }.getOrNull()
            if (buckets == null) missing++
            buckets.orEmpty().mapNotNull {
                runCatching { readBucket(it) }.onFailure { missing++ }.getOrNull()
            }
        }
        return Results(entries.sortedByDescending { it.modified },
            if (missing > 0) "No se pudieron leer $missing registros de la papelera." else null)
    }

    fun resolveTrash(entry: Entry, restore: Boolean) {
        val container = entry.file.parentFile ?: error("Falta la carpeta de recuperación.")
        val bucket = requireNotNull(container.parentFile)
        val live = readBucket(bucket)
        require(live == entry) { "Cambió el elemento de la papelera." }
        if (restore) {
            val parent = requireNotNull(live.origin?.parentFile)
            if (!parent.isDirectory) throw IOException("Falta la carpeta original. Créala de nuevo antes de restaurar.")
            FileOps.transfer(entry.file, checked(parent), true)
        } else {
            FileOps.purge(entry.file)
        }
        if (container.delete()) { File(bucket, "origen").delete(); bucket.delete() }
    }
}
