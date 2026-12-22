package com.dvguzman.tanatl

import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.concurrent.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileOpsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var origin: File
    private lateinit var dest: File

    @Before
    fun setUp() {
        origin = temp.newFolder("origin")
        dest = temp.newFolder("dest")
    }

    private fun file(parent: File, name: String, text: String = "contenido"): File =
        File(parent, name).apply { writeText(text) }

    /** album/uno.txt, album/sub/dos.txt y album/vacia/ */
    private fun album(): File = File(origin, "album").apply {
        File(this, "sub").mkdirs()
        File(this, "vacia").mkdirs()
        file(this, "uno.txt", "uno")
        file(File(this, "sub"), "dos.txt", "dos")
    }

    private fun assertAlbum(album: File) {
        assertEquals("uno", File(album, "uno.txt").readText())
        assertEquals("dos", File(album, "sub/dos.txt").readText())
        assertTrue(File(album, "vacia").isDirectory)
    }

    private fun link(parent: File, name: String, target: File): File =
        File(parent, name).also { Files.createSymbolicLink(it.toPath(), target.toPath()) }

    private fun assertEmpty(directory: File) =
        assertEquals(emptyList<String>(), directory.list().orEmpty().toList())

    /** Recorre el camino usado entre unidades, aunque las carpetas temporales compartan unidad. */
    private fun moveByCopy(source: File, progress: (Long) -> Unit = {}) =
        FileOps.copyTree(source.toPath(), File(dest, source.name).toPath(), true, progress)

    // Nombres

    @Test
    fun validateName_acceptsOrdinaryNames() {
        for (name in listOf("foto.jpg", ".oculto", "año nuevo", "a..b", "...")) {
            assertEquals(name, FileOps.validateName(name))
        }
    }

    @Test
    fun validateName_rejectsInvalidNames() {
        for (name in listOf("", "  ", ".", "..", "a/b", "a\\b", "a\nb", "a\u0000b", "a\u007Fb")) {
            assertThrows(IllegalArgumentException::class.java) { FileOps.validateName(name) }
        }
    }

    // Crear y renombrar

    @Test
    fun mkdir_createsDirectoryAndRejectsCollision() {
        val created = FileOps.mkdir(dest, "nueva")

        assertEquals(File(dest, "nueva"), created)
        assertTrue(created.isDirectory)
        assertThrows(FileAlreadyExistsException::class.java) { FileOps.mkdir(dest, "nueva") }
    }

    @Test
    fun mkdir_rejectsInvalidParentAndName() {
        val linked = link(origin, "enlace", dest)

        assertThrows(IOException::class.java) { FileOps.mkdir(File(dest, "falta"), "a") }
        assertThrows(IOException::class.java) { FileOps.mkdir(linked, "a") }
        assertThrows(IllegalArgumentException::class.java) { FileOps.mkdir(dest, "../a") }
        assertEmpty(dest)
    }

    @Test
    fun rename_changesNameOfFileAndDirectory() {
        val renamedFile = FileOps.rename(file(origin, "a.txt"), "b.txt")
        val renamedDirectory = FileOps.rename(album(), "viaje")

        assertEquals("contenido", renamedFile.readText())
        assertAlbum(renamedDirectory)
        assertEquals(setOf("b.txt", "viaje"), origin.list().orEmpty().toSet())
    }

    @Test
    fun rename_neverOverwrites() {
        val a = file(origin, "a", "A")
        val b = file(origin, "b", "B")
        val emptyDirectory = File(origin, "vacia").apply { mkdir() }

        assertThrows(FileAlreadyExistsException::class.java) { FileOps.rename(a, "b") }
        assertThrows(FileAlreadyExistsException::class.java) { FileOps.rename(album(), "vacia") }

        assertEquals("A", a.readText())
        assertEquals("B", b.readText())
        assertTrue(emptyDirectory.isDirectory)
        assertAlbum(File(origin, "album"))
    }

    @Test
    fun rename_detectsBrokenLinkAsCollision() {
        val source = file(origin, "a")
        val broken = link(origin, "roto", File(origin, "falta"))

        assertThrows(FileAlreadyExistsException::class.java) { FileOps.rename(source, "roto") }

        assertTrue(source.exists())
        assertTrue(Files.isSymbolicLink(broken.toPath()))
    }

    @Test
    fun rename_allowsSameNameAndCaseChange() {
        val source = file(origin, "foto")

        assertEquals(source, FileOps.rename(source, "foto"))
        FileOps.rename(source, "Foto")

        assertEquals(listOf("Foto"), origin.list().orEmpty().toList())
    }

    @Test
    fun rename_rejectsMissingSource() {
        assertThrows(IOException::class.java) { FileOps.rename(File(origin, "falta"), "b") }
        assertEmpty(origin)
    }

    // Copiar y mover

    @Test
    fun copy_reportsProgressAndKeepsContentAndDate() {
        val bytes = ByteArray(300_000) { (it % 251).toByte() }
        val source = File(origin, "datos.bin").apply {
            writeBytes(bytes)
            setLastModified(1_600_000_000_000)
        }
        val reported = mutableListOf<Long>()

        val copy = FileOps.transfer(source, dest, move = false) { reported += it }

        assertArrayEquals(bytes, copy.readBytes())
        assertEquals(source.lastModified(), copy.lastModified())
        assertTrue(source.exists())
        assertEquals(reported.sorted(), reported)
        assertEquals(0L, reported.first())
        assertEquals(bytes.size.toLong(), reported.last())
        assertEquals(listOf("datos.bin"), dest.list().orEmpty().toList())
    }

    @Test
    fun copy_copiesDirectoryRecursively() {
        val source = album()

        val copy = FileOps.transfer(source, dest, move = false)

        assertEquals(File(dest, "album"), copy)
        assertAlbum(copy)
        assertAlbum(source)
    }

    @Test
    fun move_movesFileAndDirectory() {
        FileOps.transfer(file(origin, "a.txt"), dest, move = true)
        FileOps.transfer(album(), dest, move = true)

        assertEquals("contenido", File(dest, "a.txt").readText())
        assertAlbum(File(dest, "album"))
        assertEmpty(origin)
    }

    @Test
    fun transfer_neverOverwrites() {
        val source = file(origin, "a", "nuevo")
        val existing = file(dest, "a", "previo")

        for (move in listOf(false, true)) {
            assertThrows(FileAlreadyExistsException::class.java) {
                FileOps.transfer(source, dest, move)
            }
            assertThrows(FileAlreadyExistsException::class.java) {
                FileOps.transfer(source, origin, move)
            }
        }

        assertEquals("nuevo", source.readText())
        assertEquals("previo", existing.readText())
    }

    @Test
    fun transfer_rejectsDirectoryInsideItself() {
        val source = album()
        val throughLink = File(link(dest, "enlace", source), "sub")

        for (move in listOf(false, true)) {
            for (inside in listOf(source, File(source, "sub"), throughLink)) {
                assertThrows(IOException::class.java) { FileOps.transfer(source, inside, move) }
            }
        }

        assertAlbum(source)
        assertEquals(setOf("dos.txt"), File(source, "sub").list().orEmpty().toSet())
    }

    @Test
    fun transfer_allowsSiblingWithSamePrefix() {
        val sibling = File(origin, "album2").apply { mkdir() }

        assertAlbum(FileOps.transfer(album(), sibling, move = false))
    }

    @Test
    fun transfer_rejectsMissingSourceAndInvalidDestination() {
        val source = file(origin, "a")
        val linkedDest = link(origin, "enlace", dest)

        assertThrows(IOException::class.java) {
            FileOps.transfer(File(origin, "falta"), dest, move = false)
        }
        for (invalid in listOf(File(dest, "falta"), source, linkedDest)) {
            assertThrows(IOException::class.java) { FileOps.transfer(source, invalid, move = true) }
        }

        assertTrue(source.exists())
        assertEmpty(dest)
    }

    @Test
    fun copy_withLinkInsideFailsWithoutLeavingAnything() {
        val outside = file(origin, "fuera", "intacto")
        val source = album()
        link(source, "enlace", outside)

        assertThrows(IOException::class.java) { FileOps.transfer(source, dest, move = false) }

        assertEmpty(dest)
        assertAlbum(source)
        assertEquals("intacto", outside.readText())
    }

    @Test
    fun transfer_cancelledBeforeStartingChangesNothing() {
        val source = file(origin, "a")

        assertThrows(CancellationException::class.java) {
            FileOps.transfer(source, dest, move = true) { throw CancellationException() }
        }

        assertTrue(source.exists())
        assertEmpty(dest)
    }

    // Mover entre unidades

    @Test
    fun moveByCopy_removesOriginalAfterCopying() {
        moveByCopy(album())

        assertAlbum(File(dest, "album"))
        assertEquals(listOf("album"), dest.list().orEmpty().toList())
        assertEmpty(origin)
    }

    @Test
    fun moveByCopy_cancelledKeepsOriginalAndCleansDestination() {
        val source = album()

        assertThrows(CancellationException::class.java) {
            moveByCopy(source) { if (it > 0) throw CancellationException() }
        }

        assertAlbum(source)
        assertEmpty(dest)
    }

    @Test
    fun moveByCopy_keepsOriginalIfItChanges() {
        val source = album()

        assertThrows(IOException::class.java) {
            moveByCopy(source) { if (it > 0) file(source, "nuevo.txt", "nuevo") }
        }

        assertAlbum(source)
        assertEquals("nuevo", File(source, "nuevo.txt").readText())
        assertEmpty(dest)
    }

    @Test
    fun moveByCopy_respectsEntryCreatedMeanwhile() {
        val source = file(origin, "a", "original")

        assertThrows(FileAlreadyExistsException::class.java) {
            moveByCopy(source) { if (it > 0) file(dest, "a", "ajeno") }
        }

        assertEquals("original", source.readText())
        assertEquals("ajeno", File(dest, "a").readText())
        assertEquals(listOf("a"), dest.list().orEmpty().toList())
    }

    // Borrar

    @Test
    fun purge_deletesOnlyTheGivenEntry() {
        val source = album()
        val sibling = file(origin, "hermano")

        FileOps.purge(source)

        assertFalse(source.exists())
        assertTrue(sibling.exists())
    }

    @Test
    fun purge_doesNotFollowLinks() {
        val outside = file(dest, "fuera")
        val source = album()
        link(source, "enlace", dest)
        val direct = link(origin, "directo", dest)

        FileOps.purge(source)
        FileOps.purge(direct)

        assertFalse(Files.exists(direct.toPath(), NOFOLLOW_LINKS))
        assertTrue(outside.exists())
        assertEmpty(origin)
    }

    @Test
    fun purge_rejectsMissingOrAmbiguousPaths() {
        val source = album()

        for (path in listOf(File(origin, "falta"), File(source, ".."), File(source, "."), File(""))) {
            assertThrows(IOException::class.java) { FileOps.purge(path) }
        }

        assertAlbum(source)
    }
}
