package com.dvguzman.tanatl

import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SelectionTest {
    @get:Rule val temporary = TemporaryFolder()
    private val root get() = temporary.root.canonicalFile
    private val library get() = Library(listOf(Volume(root, "Unidad")))

    @Test fun clipboardCannotMoveANewFileAtTheOldPath() {
        val file = temporary.newFile("prueba.txt").apply { writeText("uno") }
        val original = Entry(file)
        val destination = temporary.newFolder("Destino")
        file.writeText("dos archivos distintos")
        val result = library.runBatch(listOf(original), destination, move = true)
        assertTrue(result.failure?.second is IOException)
        assertTrue(result.completed.isEmpty())
        assertEquals("dos archivos distintos", file.readText())
        assertFalse(File(destination, file.name).exists())
    }

    @Test fun trashCannotTakeAReplacementDirectory() {
        val file = temporary.newFile("antes.txt")
        val row = Entry(file)
        assertTrue(file.delete())
        assertTrue(file.mkdir())
        val result = library.runBatch(listOf(row), null, move = true)
        assertNotNull(result.failure)
        assertTrue(file.isDirectory)
        assertTrue(library.bin().entries.isEmpty())
    }

    @Test fun androidAndRecoveryFoldersAreProtectedRegardlessOfCase() {
        listOf("ANDROID/DATA/privado", "android/OBB", ".TANATL-PAPELERA", ".Tanatl-Papelera/datos").forEach {
            assertThrows(IOException::class.java) { library.checked(File(root, it)) }
        }
        assertThrows(IOException::class.java) { library.writableItem(File(root, "aNdRoId")) }
        assertEquals(File(root, "Android/media"), library.checked(File(root, "Android/media")))
    }

    @Test fun storageVolumesHaveIndependentBins() {
        val first = temporary.newFolder("interno")
        val second = temporary.newFolder("externo")
        val both = Library(listOf(Volume(first, "Principal"), Volume(second, "USB")))
        val path = File(second, "proyecto").apply { mkdir(); File(this, "f").writeText("contenido") }
        both.trash(path)
        assertFalse(File(first, Library.BIN).exists())
        assertTrue(File(second, Library.BIN).isDirectory)
        both.resolveTrash(both.bin().entries.single(), true)
        assertEquals("contenido", File(path, "f").readText())
    }
}
