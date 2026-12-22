package com.dvguzman.tanatl

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.nio.file.FileAlreadyExistsException
import java.util.concurrent.CancellationException

class NetworkTransferTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dest get() = tmp.root.canonicalFile
    private val library get() = Library(listOf(Volume(dest,"Pruebas")))
    private val content = "Desde el servidor".toByteArray()
    private val sample = RemoteItem("Entrada.txt",false,content.size.toLong())
    private val folder = RemoteItem("Carpeta",true,0)

    private class FakeDrive(val data: ByteArray) : NetworkDrive {
        var closed = false
        val children = mutableMapOf<List<String>,List<RemoteItem>>()
        val uploaded = mutableMapOf<List<String>,ByteArray>()
        val created = mutableListOf<List<String>>()
        val reads = mutableListOf<Pair<List<String>,Long>>()
        override fun list(folder: List<String>) = children[folder].orEmpty()
        override fun mkdir(path: List<String>) { created.add(path) }
        override fun read(path: List<String>, expected: RemoteItem, offset: Long): InputStream {
            check(path.last() == expected.name)
            reads.add(path to offset)
            return data.inputStream(offset.toInt(),data.size - offset.toInt())
        }
        override fun upload(path: List<String>, length: Long, source: InputStream, progress: (Long) -> Unit) {
            val bytes = source.readBytes()
            assertEquals(length,bytes.size.toLong())
            progress(length)
            uploaded[path] = bytes
        }
        override fun close() { closed = true }
    }

    private val drive = FakeDrive(content)

    @Test fun folderAndHiddenFileDownloadWithProgress() {
        val child = sample.copy(name=".oculto")
        drive.children[listOf("Carpeta")] = listOf(sample,folder.copy(name="Vacía"),child)
        var total = 0L
        val out = drive.download(emptyList(),folder,dest) { _,sent -> total=sent }
        assertTrue(File(out,"Vacía").isDirectory)
        assertArrayEquals(content,File(out,sample.name).readBytes())
        assertArrayEquals(content,File(out,child.name).readBytes())
        assertEquals(content.size*2L,total)
        assertEquals(listOf(out),dest.listFiles()!!.toList())
    }

    @Test fun duplicateDoesNotReadOrOverwrite() {
        val old = tmp.newFile(sample.name).apply { writeText("local") }
        assertThrows(FileAlreadyExistsException::class.java) {
            drive.download(emptyList(),sample,dest) { _,_ -> }
        }
        assertEquals("local",old.readText())
        assertTrue(drive.reads.isEmpty())
    }

    @Test fun cancellingOrTruncationCleansStaging() {
        assertThrows(CancellationException::class.java) {
            drive.download(emptyList(),sample,dest) { _,size -> if (size > 0) throw CancellationException() }
        }
        assertThrows(RemoteException::class.java) {
            drive.download(emptyList(),sample.copy(size=sample.size+1),dest) { _,_ -> }
        }
        assertTrue(dest.listFiles()!!.isEmpty())
    }

    @Test fun previewLimitEvenWhenLengthMissing() {
        assertThrows(RemoteException::class.java) {
            drive.download(emptyList(),sample.copy(size=-1),dest,4L) { _,_ -> }
        }
        assertTrue(dest.listFiles()!!.isEmpty())
    }

    @Test fun unsafeChildrenAndReservedNamesCannotEscape() {
        for (name in listOf("../salir","..","a/b",Library.BIN)) {
            drive.children[listOf(folder.name)] = listOf(sample.copy(name=name))
            assertThrows(Exception::class.java) { drive.download(emptyList(),folder,dest) { _,_ -> } }
            assertTrue(dest.listFiles()!!.isEmpty())
        }
    }

    @Test fun uploadFolderAndChildOnlyOncePreservesOriginal() {
        val parent=tmp.newFolder("Fotos")
        val child=File(parent,"A.png").apply { writeBytes(content) }
        drive.uploadSelection(library,listOf(Entry(parent),Entry(child)),listOf("Destino")) { _,_ -> }
        assertArrayEquals(content,child.readBytes())
        assertEquals(listOf(listOf("Destino","Fotos")),drive.created)
        assertArrayEquals(content,drive.uploaded.getValue(listOf("Destino","Fotos","A.png")))
    }

    @Test fun preflightStopsBeforeFirstUploadOnDuplicateOrStaleSource() {
        val a = Entry(tmp.newFile("A"))
        val b = Entry(tmp.newFile(sample.name))
        drive.children[emptyList()] = listOf(sample)
        assertThrows(FileAlreadyExistsException::class.java) {
            drive.uploadSelection(library,listOf(a,b),emptyList()) { _,_ -> }
        }
        drive.children.clear()
        b.file.writeText("distinto")
        assertThrows(java.io.IOException::class.java) {
            drive.uploadSelection(library,listOf(a,b),emptyList()) { _,_ -> }
        }
        assertTrue(drive.uploaded.isEmpty())
    }

    @Test fun sequentialReadAndSeekUseMountedPath() {
        val copy = RemoteCopy(RemotePath("id",listOf("Hija")),sample)
        val reader = SeekReader(MountedDrive(drive,listOf("Raíz")),copy)
        val part = ByteArray(4)
        reader.use {
            assertEquals(4,it.read(0,part,4))
            assertEquals(4,it.read(4,part,4))
            assertArrayEquals(content.copyOfRange(4,8),part)
            assertEquals(4,it.read(2,part,4))
            assertEquals(1,it.read(sample.size-1,part,4))
            assertEquals(0,it.read(sample.size,part,4))
        }
        assertTrue(drive.closed)
        assertEquals(listOf(0L,2L,sample.size-1),drive.reads.map { it.second })
        assertTrue(drive.reads.all { it.first == listOf("Raíz","Hija",sample.name) })
    }
    @Test fun aliasedAndroidCacheRootIsAllowedButChildSymlinksAreNot() {
        val real = tmp.newFolder("data")
        val alias = File(dest,"user0")
        java.nio.file.Files.createSymbolicLink(alias.toPath(),real.toPath())
        val cache = FileOps.mkdir(alias.canonicalFile,"cache").let { File(alias,it.name) }
        val dir = FileOps.mkdir(cache,"red-${java.util.UUID.randomUUID()}")
        val file = File(dir,"foto.png").apply { writeBytes(content) }
        assertEquals(file.canonicalFile,previewFile(cache,file))
        val link = File(dir,"otro.png")
        java.nio.file.Files.createSymbolicLink(link.toPath(),file.toPath())
        assertThrows(IllegalArgumentException::class.java) { previewFile(cache,link) }
        assertThrows(IllegalArgumentException::class.java) { previewFile(cache,tmp.newFile("otra.png")) }
    }
}
