package com.dvguzman.tanatl

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.FileAlreadyExistsException

class LibraryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val root get() = tmp.root.canonicalFile
    private val lib get() = Library(listOf(Volume(root, "Local")))

    @Test fun hiddenAndBin() {
        val f = tmp.newFile("prueba")
        tmp.newFile(".privado")
        lib.trash(f)
        assertTrue(lib.list(root, false).isEmpty())
        assertEquals(listOf(".privado"), lib.list(root, true).map { it.name })
        assertTrue(lib.search(root, "prueba", true).entries.isEmpty())
    }

    @Test fun trashSurvivesRestartAndNameConflict() {
        val f = tmp.newFile("Música 01.mp3").apply { writeText("original") }
        lib.trash(f)
        assertFalse(f.exists())
        val entry = lib.bin().entries.single()
        f.writeText("nuevo")
        assertThrows(FileAlreadyExistsException::class.java) { lib.resolveTrash(entry, true) }
        assertEquals("nuevo", f.readText())
        assertEquals("original", entry.file.readText())
        f.delete()
        lib.resolveTrash(entry, true)
        assertEquals("original", f.readText())
        assertTrue(lib.bin().entries.isEmpty())
    }

    @Test fun deleteFromTrashOnly() {
        val f = tmp.newFolder("Colección")
        File(f, "a").writeText("test")
        val item = lib.trash(f)
        f.mkdir()
        lib.resolveTrash(item, false)
        assertTrue(f.isDirectory)
        assertFalse(item.file.exists())
    }

    @Test fun restoreDoesNotInventMissingParents() {
        val dir = tmp.newFolder("dir")
        val item = lib.trash(File(dir, "foto").apply { writeText("abc") })
        dir.delete()
        assertThrows(IOException::class.java) { lib.resolveTrash(item, true) }
        assertTrue(item.file.isFile)
    }

    @Test fun rejectsTamperedMetadata() {
        val f = tmp.newFile("uno")
        val old = lib.trash(f)
        File(old.file.parentFile!!.parentFile, "origen").writeText("../uno")
        assertTrue(lib.bin().entries.isEmpty())
        assertThrows(IOException::class.java) { lib.resolveTrash(old, true) }
        assertTrue(old.file.exists())
    }

    @Test fun refusesEscapesAndProtectedFolders() {
        val folder = tmp.newFolder("Archivos")
        val onlyFolder = Library(listOf(Volume(folder, "permitted")))
        val alias = Files.createSymbolicLink(File(folder, "alias").toPath(), root.toPath())
        assertThrows(IOException::class.java) { onlyFolder.checked(alias.toFile()) }
        assertThrows(IOException::class.java) { onlyFolder.checked(File(folder, "../otro")) }
        assertThrows(IOException::class.java) { onlyFolder.trash(folder) }
        assertThrows(IOException::class.java) { onlyFolder.checked(File(folder, "Android/data")) }
        assertTrue(onlyFolder.list(folder, true).isEmpty())
    }

    @Test fun searchNestedNoAccentsAndNoSymlinkLoop() {
        val dir = tmp.newFolder("folder")
        File(dir, "MÚSICA del día.MP3").writeText("a")
        tmp.newFile(".Música Día")
        Files.createSymbolicLink(File(dir, "bucle").toPath(), root.toPath())
        val match = lib.search(root, "dia Musica", false).entries.single()
        assertEquals(Kind.AUDIO, match.kind)
        assertEquals(2, lib.search(root, "MUSICA", true).entries.size)
    }

    @Test fun orderKeepsFoldersFirst() {
        tmp.newFile("ab.PDF").writeText("x")
        tmp.newFile("bc").writeText("abc")
        tmp.newFolder("z")
        val items = lib.list(root, false)
        assertEquals(listOf("z", "ab.PDF", "bc"), items.ordered(Order.NAME).map { it.name })
        assertEquals(listOf("z", "bc", "ab.PDF"), items.ordered(Order.SIZE).map { it.name })
        assertEquals(Kind.PDF, items.first { it.name == "ab.PDF" }.kind)
    }
}
