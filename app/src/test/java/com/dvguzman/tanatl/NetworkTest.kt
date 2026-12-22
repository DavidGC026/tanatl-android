package com.dvguzman.tanatl

import org.junit.Assert.*
import org.junit.Test

class NetworkTest {
    private val folder = webAddress("https://nube.example/Documentos de viaje/")
    @Test fun supportsSpacesAndUtf8WithoutTreatingPlusAsSpace() {
        assertEquals("https://nube.example/Documentos%20de%20viaje/", folder.toString())
        assertEquals("Música + 40%.mp3", childOf(folder, "/Documentos%20de%20viaje/M%C3%BAsica%20+%2040%25.mp3"))
        assertEquals("A+1.txt", childOf(folder, "A+1.txt"))
        assertNull(childOf(folder, folder.toString()))
        assertEquals("Prueba", childOf(folder, "Prueba/"))
        assertEquals("Informe#1", childOf(folder, "Informe%231"))
    }

    @Test fun rejectsInsecureOrAmbiguousEndpoints() {
        for (address in listOf("", "http://host/", "ftp://host/", "https://user:pw@host/", "https://user@host",
            "https://host?x=abc", "https://host#tag", "https://host/a/../b", "host/%2e%2e",
            "https://host/a%2Fb", "https://host/a%5Cb", "https://host:99999/")) {
            assertThrows(IllegalArgumentException::class.java) { webAddress(address) }
        }
    }
    @Test fun unrelatedResponsesAreNeverFollowed() {
        for (value in listOf("https://other.example/x", "https://nube.example:9999/x", "../x", "other/sub",
            "abc%2Fdef", "a%5Cb", "x?tag=1", "%2e%2e/x", "//nube.example/x", "/otra/carpeta")) {
            assertThrows(IllegalArgumentException::class.java) { childOf(folder, value) }
        }
    }
    @Test fun uncAndSmbInput() {
        assertEquals(SmbLocation("nas",445,"Fotos de viaje",listOf("2025")), smbLocation("\\\\nas\\Fotos de viaje\\2025"))
        assertEquals(SmbLocation("192.168.0.4",1445,"Música",emptyList()), smbLocation("smb://192.168.0.4:1445/Música"))
        assertEquals(SmbLocation("::1",445,"Fotos",emptyList()), smbLocation("[::1]/Fotos/"))
        assertEquals(445, smbLocation("equipo/publico").port)
    }
    @Test fun smbRejectsTraversalAndInvalidNames() {
        for (address in listOf("smb://equipo", "smb://user@equipo/share", "smb://equipo/datos/..",
            "smb://equipo/datos/archivo:flujo", "smb://equipo/recurso/%5C", "smb://equipo/recurso/a%20", "smb://equipo/datos/a.")) {
            assertThrows(IllegalArgumentException::class.java) { smbLocation(address) }
        }
    }

    @Test fun scopedSearchAndSorting() {
        val children = listOf(RemoteItem("Música mía", true), RemoteItem("Musica.mp3", false, 5),
             RemoteItem(".musica", false), RemoteItem("Anexo", false, 8))
        assertEquals(3, remoteListing(children,false,Order.SIZE).size)
        assertEquals("Música mía", remoteListing(children,true,Order.SIZE).first().name)
        assertEquals("Anexo", remoteListing(children,true,Order.SIZE)[1].name)
        assertEquals("Musica.mp3", remoteListing(children,false,Order.NAME,"mp3 música").single().name)
    }
    @Test fun maliciousXmlAndInvalidResponsesRejected() {
        listOf("<!DOCTYPE foo><d:multistatus xmlns:d='DAV:'/>", "<!ENTITY x 'bad'>", "<html/>",
            "<d:multistatus xmlns:d='DAV:'/>").forEach {
            assertThrows(RemoteException::class.java) { parseListing(folder, it) }
        }
    }
    @Test fun secretsNotExposedByMessages() {
        val account = Account("id","nube", Provider.NEXTCLOUD, "example.org","someone","secret")
        assertFalse(account.toString().contains("secret"))
        assertFalse(networkMessage(Exception("https://someone:secret@example.org")).contains("secret"))
    }
}
