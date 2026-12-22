package com.dvguzman.tanatl

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class HiddenFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val root get() = tmp.root.canonicalFile
    private val library get() = Library(listOf(Volume(root, "Local")))

    private fun folder(vararg rows: RemoteItem, filter: String = ""): Listing {
        val sorted = remoteListing(rows.toList(), true, Order.NAME, filter)
        return Listing(remoteFolder = FolderContents(sorted, RemoteItem::hidden))
    }

    @Test fun hiddenOnlyIsNotEmptyAndCanBeRestoredWithoutReadingAgain() {
        val all = folder(RemoteItem(".perfil",false), RemoteItem(".config",true))
        assertTrue(all.onlyHidden)
        assertEquals(2,all.hiddenCount)
        assertTrue(all.remoteItems.isEmpty())
        val shown = all.copy(showHidden = true)
        assertSame(all.remoteFolder,shown.remoteFolder)
        assertFalse(shown.onlyHidden)
        assertEquals(listOf(".config",".perfil"),shown.remoteItems.map { it.name })
        assertEquals(all,shown.copy(showHidden = false))
        assertFalse(folder().onlyHidden)
    }

    @Test fun countsOnlyMatchesAndKeepsTheCurrentFilter() {
        val matches = listOf(RemoteItem(".música",true),RemoteItem(".config",true),
            RemoteItem("musica.mp3",false),RemoteItem("publico",true))
        val filtered = folder(*matches.toTypedArray(),filter="musica")
        assertEquals(1,filtered.hiddenCount)
        assertEquals("musica.mp3",filtered.remoteItems.single().name)
        assertEquals(listOf(".música","musica.mp3"),filtered.copy(showHidden=true).remoteItems.map { it.name })
        assertTrue(folder(*matches.toTypedArray(),filter=".musica").onlyHidden)
        assertFalse(folder(*matches.toTypedArray(),filter="ausente").onlyHidden)
    }

    @Test fun smbAttributeAndDotAreIndependentAndDoNotDoubleCount() {
        val rows = listOf(RemoteItem(".config",true),RemoteItem("Marcado.txt",false,serverHidden=true),
            RemoteItem(".ambos",true,serverHidden=true),RemoteItem("archivo.tar.gz",false))
        val data = folder(*rows.toTypedArray())
        assertEquals(3,data.hiddenCount)
        assertEquals("archivo.tar.gz",data.remoteItems.single().name)
        // Same selection as Android DocumentsProvider, including Windows hidden attributes.
        assertEquals(data.remoteItems, remoteListing(rows,false,Order.NAME))
        assertEquals(4,data.copy(showHidden=true).remoteItems.size)
        val renamed = rows.last().copy(name=".perfil")
        assertTrue(renamed.hidden)
        assertFalse(renamed.copy(name="perfil").hidden)
    }

    @Test fun localFolderDoesNotCountTrashSymlinksOrDotSegments() {
        tmp.newFolder(".config")
        tmp.newFile(".gitignore")
        tmp.newFolder(Library.BIN)
        tmp.newFile("foto.jpg")
        Files.createSymbolicLink(File(root,".alias").toPath(),root.toPath())
        val all = library.list(root,true).ordered(Order.SIZE)
        val data = Listing(localFolder=FolderContents(all,Entry::hidden))
        assertEquals(2,data.hiddenCount)
        assertEquals(library.list(root,false),data.rows)
        assertEquals(all,data.copy(showHidden=true).rows)
        assertEquals(3,all.size)
        assertEquals(".config",all.first().name)
        for (part in listOf(".","..")) assertThrows(IllegalArgumentException::class.java) {
            checkedSegment(part)
        }
    }

    @Test fun localSearchSkipsHiddenTreesUntilEnabled() {
        val dir=tmp.newFolder(".ajustes")
        File(dir,"color.txt").writeText("oro")
        tmp.newFile(".color.txt")
        assertTrue(library.search(root,"color",false).entries.isEmpty())
        assertEquals(setOf("color.txt",".color.txt"),library.search(root,"color",true).entries.map { it.name }.toSet())
    }

    @Test fun pathAndMountKeepDotNamesAcrossProtocols() {
        assertEquals(listOf(".config","tema"),sshLocation("sshfs://equipo/.config/tema").base)
        assertEquals(listOf(".config"),smbLocation("smb://equipo/archivos/.config").base)
        assertEquals("/dav/.config/.tema",webAddress("equipo/dav/").childUrl(listOf(".config",".tema")).encodedPath)
        assertEquals(listOf(".config"),RemotePath("servidor").child(".config").parts)
        val account = Account("uno","Servidor",Provider.WEBDAV,"https://nube.example/dav/","","")
        val restored = SharedProfile.decode(SharedProfile.encode(account.rooted(listOf(".config")),false))
        assertEquals(listOf(".config"),restored.mount)
    }

    @Test fun commonDotfilesOpenAsTextWhileOtherTypesKeepTheirViewer() {
        for (name in listOf(".gitignore",".env",".bashrc",".profile",".editorconfig"))
            assertEquals(Kind.TEXT,RemoteItem(name,false).kind)
        assertEquals(Kind.DIRECTORY,RemoteItem(".env",true).kind)
        assertEquals(Kind.IMAGE,RemoteItem(".portada.png",false).kind)
        assertEquals(Kind.OTHER,RemoteItem(".desconocido",false).kind)
        assertEquals("1 oculto",hiddenQuantity(1))
        assertEquals("3 ocultos",hiddenQuantity(3))
    }
}
