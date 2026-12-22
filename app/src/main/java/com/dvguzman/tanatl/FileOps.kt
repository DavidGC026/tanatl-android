package com.dvguzman.tanatl

import java.io.File
import java.io.IOException
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import java.util.UUID

/**
 * Operaciones de archivos bloqueantes: deben llamarse fuera del hilo principal.
 *
 * Nunca sobrescriben ni siguen enlaces simbólicos. Quien llama decide qué raíces están permitidas.
 * Un nombre inválido lanza [IllegalArgumentException]; una colisión,
 * [java.nio.file.FileAlreadyExistsException]; cualquier otro fallo, [IOException].
 */
object FileOps {
    private const val BUFFER_SIZE = 128 * 1024

    private class OperationException(message: String, cause: Throwable? = null) :
        IOException(message, cause)

    /** Lo que permite detectar que un elemento cambió. En carpetas solo importa el tipo. */
    private data class Stamp(val directory: Boolean, val size: Long, val modified: FileTime)

    /** Devuelve [name] sin modificar si sirve como nombre de archivo. */
    fun validateName(name: String): String {
        require(name.isNotBlank()) { "El nombre no puede estar vacío." }
        require(name != "." && name != "..") { "«$name» no es un nombre válido." }
        require('/' !in name && '\\' !in name) { "El nombre no puede contener «/» ni «\\»." }
        require(name.none { it.isISOControl() }) {
            "El nombre no puede contener caracteres de control."
        }
        return name
    }

    fun mkdir(parent: File, name: String): File {
        validateName(name)
        return explainErrors("No se pudo crear la carpeta «$name»") {
            val target = directoryPath(parent).resolve(name)
            try {
                Files.createDirectory(target)
            } catch (ignored: FileAlreadyExistsException) {
                throw collision(target)
            }
            target.toFile()
        }
    }

    fun rename(source: File, name: String): File {
        validateName(name)
        return explainErrors("No se pudo renombrar «${source.name}»") {
            val path = entryPath(source)
            val target = path.resolveSibling(name)
            when {
                name == source.name -> Unit
                isCaseOnlyRename(path, target) -> Files.move(path, target, ATOMIC_MOVE)
                else -> moveWithoutReplacing(path, target)
            }
            target.toFile()
        }
    }

    /**
     * Copia o mueve [source] dentro de [destDir] con el mismo nombre.
     *
     * [progress] recibe los bytes copiados acumulados; puede repetir un valor (al revisar o
     * verificar) y puede lanzar CancellationException para cancelar. Si basta con renombrar,
     * solo recibe 0.
     */
    fun transfer(
        source: File,
        destDir: File,
        move: Boolean,
        progress: (Long) -> Unit = {},
    ): File = transferAs(source, destDir, source.name, move, progress)

    internal fun transferAs(
        source: File,
        destDir: File,
        targetName: String,
        move: Boolean,
        progress: (Long) -> Unit = {},
    ): File {
        validateName(targetName)
        val action = if (move) "mover" else "copiar"
        return explainErrors("No se pudo $action «${source.name}»") {
            val path = entryPath(source)
            val directory = directoryPath(destDir)
            rejectInsideItself(path, directory)
            val target = directory.resolve(targetName)
            if (exists(target)) throw collision(target)

            progress(0)
            if (!move || !tryDirectMove(path, target)) copyTree(path, target, move, progress)
            target.toFile()
        }
    }

    /** Borra definitivamente [source]. De un enlace borra el enlace, nunca su destino. */
    fun purge(source: File) {
        explainErrors("No se pudo borrar por completo «${source.name}»") {
            deleteTree(entryPath(source))
        }
    }

    /**
     * Copia a un nombre temporal en el destino y lo publica al terminar. Con [move], además
     * verifica el contenido y solo entonces retira el original.
     *
     * Es `internal` para probar el traslado entre unidades sin necesitar dos unidades reales.
     */
    internal fun copyTree(source: Path, target: Path, move: Boolean, progress: (Long) -> Unit) {
        val staging = target.resolveSibling(".tanatl-${UUID.randomUUID()}.part")
        var copied = 0L
        val snapshot = scan(source) { progress(copied) }

        try {
            for ((relative, stamp) in snapshot) {
                val to = staging.resolve(relative)
                if (stamp.directory) {
                    Files.createDirectory(to)
                    continue
                }
                val expected = copyFile(source.resolve(relative), to, sync = move) { count ->
                    copied += count
                    progress(copied)
                }
                if (Files.size(to) != stamp.size) {
                    throw OperationException("Cambió el tamaño de «${to.fileName}» durante la transferencia.")
                }
                if (move && !digest(to) { progress(copied) }.contentEquals(expected)) {
                    throw OperationException("La copia de «${source.fileName}» no coincide con el original.")
                }
                // La fecha es deseable, pero algunas unidades no permiten cambiarla.
                try {
                    Files.setLastModifiedTime(to, stamp.modified)
                } catch (ignored: IOException) {
                }
            }
            if (scan(source) { progress(copied) } != snapshot) {
                throw OperationException("«${source.fileName}» cambió durante la transferencia. El original se conserva.")
            }
            moveWithoutReplacing(staging, target)
        } catch (error: Throwable) {
            try {
                if (exists(staging)) deleteTree(staging)
            } catch (cleanupError: IOException) {
                error.addSuppressed(cleanupError)
            }
            throw error
        }

        if (move) removeOriginal(source, snapshot)
    }

    /** Retira solo lo que se copió: si algo cambió o se añadió después, se conserva. */
    private fun removeOriginal(source: Path, snapshot: Map<Path, Stamp>) {
        try {
            for ((relative, stamp) in snapshot.toList().asReversed()) {
                val path = source.resolve(relative)
                val attributes =
                    Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                if (stampOf(path, attributes) != stamp) {
                    throw OperationException("«${path.fileName}» cambió después de copiarse.")
                }
                Files.delete(path)
            }
        } catch (error: IOException) {
            throw OperationException(
                "«${source.fileName}» se copió completo, pero no se pudo retirar todo el original.",
                error,
            )
        }
    }

    /** Inventario por ruta relativa, con cada carpeta antes que su contenido. */
    private fun scan(root: Path, onEntry: () -> Unit): Map<Path, Stamp> {
        val entries = LinkedHashMap<Path, Stamp>()
        fun add(path: Path, attributes: BasicFileAttributes): FileVisitResult {
            onEntry()
            entries[root.relativize(path)] = stampOf(path, attributes)
            return FileVisitResult.CONTINUE
        }
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes) = add(dir, attrs)
            override fun visitFile(file: Path, attrs: BasicFileAttributes) = add(file, attrs)
        })
        return entries
    }

    private fun stampOf(path: Path, attributes: BasicFileAttributes): Stamp = when {
        attributes.isDirectory -> Stamp(true, 0, FileTime.fromMillis(0))
        attributes.isRegularFile -> Stamp(false, attributes.size(), attributes.lastModifiedTime())
        else -> throw OperationException(
            "«${path.fileName}» es un enlace o archivo especial y no se puede copiar.",
        )
    }

    /** Devuelve el SHA-256 de lo leído del original. */
    private fun copyFile(from: Path, to: Path, sync: Boolean, onBytes: (Int) -> Unit): ByteArray =
        FileChannel.open(to, CREATE_NEW, WRITE).use { channel ->
            val output = Channels.newOutputStream(channel)
            val result = readFile(from) { buffer, count ->
                output.write(buffer, 0, count)
                onBytes(count)
            }
            if (sync) channel.force(true)
            result
        }

    private fun digest(path: Path, onRead: () -> Unit): ByteArray = readFile(path) { _, _ -> onRead() }

    private fun readFile(path: Path, onChunk: (ByteArray, Int) -> Unit): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        Files.newInputStream(path, NOFOLLOW_LINKS).use { input ->
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
                onChunk(buffer, count)
            }
        }
        return digest.digest()
    }

    private fun deleteTree(root: Path) {
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (exc != null) throw exc
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    /** Devuelve `false` si origen y destino están en unidades distintas. */
    private fun tryDirectMove(source: Path, target: Path): Boolean = try {
        moveWithoutReplacing(source, target)
        true
    } catch (ignored: AtomicMoveNotSupportedException) {
        false
    }

    /**
     * ATOMIC_MOVE nunca copia, pero reemplaza un archivo existente. Por eso se reserva antes el
     * nombre con un archivo vacío propio. Una carpeta no lo necesita: el sistema no permite que
     * reemplace un archivo ni una carpeta con contenido.
     */
    private fun moveWithoutReplacing(source: Path, target: Path) {
        if (exists(target)) throw collision(target)
        val reserve = !Files.isDirectory(source, NOFOLLOW_LINKS)
        if (reserve) {
            try {
                Files.createFile(target)
            } catch (ignored: FileAlreadyExistsException) {
                throw collision(target)
            }
        }
        try {
            Files.move(source, target, ATOMIC_MOVE)
        } catch (error: IOException) {
            try {
                if (reserve && Files.size(target) == 0L) Files.delete(target)
            } catch (cleanupError: IOException) {
                error.addSuppressed(cleanupError)
            }
            throw error
        }
    }

    /** El almacenamiento de Android suele ignorar mayúsculas: «foto» y «Foto» son lo mismo. */
    private fun isCaseOnlyRename(source: Path, target: Path): Boolean {
        val name = target.fileName.toString()
        return name.equals(source.fileName.toString(), ignoreCase = true) &&
            exists(target) &&
            source.parent.toFile().list()?.none { it == name } == true &&
            Files.isSameFile(source, target)
    }

    private fun rejectInsideItself(source: Path, destination: Path) {
        if (!Files.isDirectory(source, NOFOLLOW_LINKS)) return
        val realSource = source.toRealPath()
        val inside = generateSequence(destination.toRealPath()) { it.parent }.any {
            it == realSource ||
                it.toString().equals(realSource.toString(), ignoreCase = true) &&
                Files.isSameFile(it, realSource)
        }
        if (inside) throw OperationException("Una carpeta no puede copiarse ni moverse dentro de sí misma.")
    }

    private fun entryPath(file: File): Path {
        if (file.name in setOf("", ".", "..")) {
            throw OperationException("La ruta «${file.path}» no indica un archivo o carpeta concretos.")
        }
        val path = file.absoluteFile.toPath()
        if (!exists(path)) throw OperationException("«${file.name}» no existe o no es accesible.")
        return path
    }

    private fun directoryPath(directory: File): Path {
        val path = directory.absoluteFile.toPath()
        if (!Files.isDirectory(path, NOFOLLOW_LINKS)) {
            throw OperationException("«${directory.path}» no es una carpeta accesible.")
        }
        return path
    }

    private fun exists(path: Path) = Files.exists(path, NOFOLLOW_LINKS)

    private fun collision(target: Path) = FileAlreadyExistsException(
        target.toString(),
        null,
        "Ya existe un elemento con ese nombre.",
    )

    private inline fun <T> explainErrors(action: String, block: () -> T): T = try {
        block()
    } catch (error: FileAlreadyExistsException) {
        throw error
    } catch (error: OperationException) {
        throw error
    } catch (error: IOException) {
        val reason = when {
            error is AccessDeniedException -> "acceso denegado"
            error is NoSuchFileException -> "un elemento ya no existe"
            error.message.orEmpty().contains("No space left") -> "no hay espacio suficiente"
            else -> "error de lectura o escritura"
        }
        throw OperationException("$action: $reason.", error)
    }
}
