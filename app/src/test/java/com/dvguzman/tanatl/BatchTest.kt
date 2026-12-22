package com.dvguzman.tanatl

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CancellationException

class BatchTest {
    @get:Rule val tmp = TemporaryFolder()
    private val lib get() = Library(listOf(Volume(tmp.root.canonicalFile, "Test")))

    @Test fun conflictDoesNotBlockRemainderAndRetryKeepsBoth() {
        val original = tmp.newFile("A.txt").apply { writeText("uno") }
        val other = tmp.newFile("B.txt").apply { writeText("dos") }
        val dest = tmp.newFolder("Destino")
        val previous = File(dest, "A.txt").apply { writeText("ya existe") }
        val rejected = Entry(original)
        val first = lib.runBatch(listOf(rejected, Entry(other)), dest, move = false)
        assertNull(first.failure)
        assertEquals(listOf(rejected), first.conflicts)
        assertEquals("dos", File(dest, other.name).readText())
        assertEquals("ya existe", previous.readText())
        val second = lib.runBatch(first.conflicts, dest, move = false, keepBoth = true)
        assertEquals("uno", second.completed[original]!!.readText())
        assertEquals("A (2).txt", second.completed[original]!!.name)
        assertEquals("ya existe", previous.readText())
        assertTrue(original.isFile)
    }

    @Test fun numberedMovePreservesExtensionAndPriorCopies() {
        val dir = tmp.newFolder("folder")
        val f = tmp.newFile("Título.v1.pdf").apply { writeText("nuevo") }
        listOf("Título.v1.pdf", "Título.v1 (2).pdf").forEach { File(dir, it).writeText("anterior") }
        val result = lib.runBatch(listOf(Entry(f)), dir, true, keepBoth = true)
        assertFalse(f.exists())
        assertEquals("Título.v1 (3).pdf", result.completed[f]?.name)
        assertEquals("nuevo", result.completed[f]?.readText())
        assertEquals("anterior", File(dir, "Título.v1 (2).pdf").readText())
    }

    @Test fun sameDirectoryMoveIsHarmless() {
        val f = tmp.newFile("foto.jpg").apply { writeText("foto") }
        val result = lib.runBatch(listOf(Entry(f)), tmp.root, true, keepBoth = true)
        assertEquals(f, result.completed[f])
        assertEquals(1, tmp.root.listFiles()!!.size)
        assertEquals("foto", f.readText())
    }

    @Test fun nestedSelectionDoesNotDoubleMove() {
        val dir = tmp.newFolder("padre")
        val child = File(dir, "hijo.txt").apply { writeText("hijo") }
        val rows = listOf(Entry(child), Entry(dir), Entry(child))
        val selected = topLevel(rows)
        assertEquals(listOf(dir), selected.map { it.file })
        val target = tmp.newFolder("final")
        assertNull(lib.runBatch(selected, target, true).failure)
        assertEquals("hijo", File(target, "padre/hijo.txt").readText())
    }

    @Test fun cancelledBatchReportsOnlyCompletedItems() {
        val one = tmp.newFile("uno").apply { writeText("1") }
        val two = tmp.newFile("dos").apply { writeText("2") }
        val out = tmp.newFolder("dest")
        val result = lib.runBatch(listOf(Entry(one), Entry(two)), out, false) { index, _, _ ->
            if (index == 1) throw CancellationException()
        }
        assertEquals(setOf(one), result.completed.keys)
        assertTrue(result.failure?.second is CancellationException)
        assertTrue(File(out, "uno").isFile)
        assertFalse(File(out, "dos").exists())
        assertTrue(one.exists() && two.exists())
    }

    @Test fun refusesToPublishChangedCopy() {
        val f = tmp.newFile("prueba").apply { writeBytes(ByteArray(260000)) }
        val out = tmp.newFolder("dest")
        var changed = false
        val result = lib.runBatch(listOf(Entry(f)), out, false) { _, _, bytes ->
            if (bytes > 0 && !changed) { f.appendText("más"); changed = true }
        }
        assertNotNull(result.failure)
        assertTrue(out.listFiles()!!.isEmpty())
        assertTrue(f.length() > 260000)
    }

    @Test fun changedFileIsNotSentToTrash() {
        val f = tmp.newFile("selección.txt").apply { writeText("inicial") }
        val previouslySelected = Entry(f)
        f.writeText("texto nuevo, no borrar")
        val result = lib.runBatch(listOf(previouslySelected), null, true)
        assertTrue(result.completed.isEmpty())
        assertTrue(result.failure?.second is java.io.IOException)
        assertEquals("texto nuevo, no borrar", f.readText())
        assertTrue(lib.bin().entries.isEmpty())
    }

    @Test fun caseVariantsOfSystemFoldersStayProtected() {
        for (name in listOf("android/DATA", "Android/OBB/otro", ".TANATL-PAPELERA/origen")) {
            assertThrows(java.io.IOException::class.java) { lib.checked(File(tmp.root, name)) }
        }
        assertThrows(java.io.IOException::class.java) { lib.writableItem(File(tmp.root, "ANDROID")) }
    }

    @Test fun cancelledSearchStopsAndNextOneWorks() {
        val f = tmp.newFile("Año 2026.txt")
        Thread.currentThread().interrupt()
        try {
            assertThrows(CancellationException::class.java) { lib.search(tmp.root, "2026", true) }
        } finally { Thread.interrupted() }
        assertEquals(f, lib.search(tmp.root, "2026", true).entries.single().file)
    }

    @Test fun changingTrashedDataBlocksPermanentDeletionUntilReload() {
        val f = tmp.newFile("nota.md").apply { writeText("inicial") }
        val original = lib.trash(f)
        original.file.appendText(" y final")
        assertThrows(IllegalArgumentException::class.java) { lib.resolveTrash(original, false) }
        assertEquals("inicial y final", original.file.readText())
        lib.resolveTrash(lib.bin().entries.single(), true)
        assertEquals("inicial y final", f.readText())
    }
}
