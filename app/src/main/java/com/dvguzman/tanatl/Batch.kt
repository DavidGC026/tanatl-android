package com.dvguzman.tanatl

import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption

data class BatchResult(
    val completed: Map<File, File?>,
    val conflicts: List<Entry>,
    val failure: Pair<Entry, Exception>?
)

fun topLevel(rows: List<Entry>): List<Entry> {
    val paths = rows.map { it.file }.toSet()
    return rows.distinctBy { it.file }.filter { row ->
        generateSequence(row.file.parentFile) { it.parentFile }.none { it in paths }
    }
}

// A numbered copy is made only after the user has explicitly chosen to keep both.
private fun alternateName(entry: Entry, dest: File): String {
    val dot = if (entry.dir) -1 else entry.name.lastIndexOf('.')
    val stem = if (dot > 0) entry.name.substring(0, dot) else entry.name
    val ext = entry.name.removePrefix(stem)
    for (number in 2..10000) {
        val candidate = "$stem ($number)$ext"
        if (!Files.exists(File(dest, candidate).toPath(), LinkOption.NOFOLLOW_LINKS)) return candidate
    }
    throw IOException("No se encontró un nombre disponible para «${entry.name}».")
}

fun Library.runBatch(
    entries: List<Entry>, directory: File?, move: Boolean, keepBoth: Boolean = false,
    onProgress: (Int, Entry, Long) -> Unit = { _, _, _ -> }
): BatchResult {
    val completed = linkedMapOf<File, File?>()
    val conflicts = mutableListOf<Entry>()
    if (directory != null) checked(directory)
    for ((index, item) in entries.withIndex()) {
        try {
            onProgress(index, item, 0L)
            val source = currentItem(item)
            if (directory == null) {
                trash(source)
                completed[source] = null
                continue
            }
            if (move && directory == source.parentFile) {
                // Already at its destination. In particular, never rename a move onto itself.
                if (!source.exists()) throw IOException("El origen ya no está disponible.")
                completed[source] = source
                continue
            }
            val targetName = if (keepBoth && File(directory, item.name).exists())
                alternateName(item, directory) else item.name
            val result = FileOps.transferAs(source, directory, targetName, move) {
                onProgress(index, item, it)
            }
            completed[source] = result
        } catch (error: FileAlreadyExistsException) {
            if (directory == null) return BatchResult(completed, conflicts, item to error)
            conflicts += item
        } catch (error: Exception) {
            return BatchResult(completed, conflicts, item to error)
        }
    }
    return BatchResult(completed, conflicts, null)
}
