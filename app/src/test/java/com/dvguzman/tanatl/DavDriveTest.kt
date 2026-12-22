package com.dvguzman.tanatl

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.nio.file.FileAlreadyExistsException
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

class DavDriveTest {
    private val server = MockWebServer()
    private val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost")
        .addSubjectAlternativeName("127.0.0.1").build()
    private val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
    private val client = cloudClient.newBuilder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
        .readTimeout(3,TimeUnit.SECONDS).build()
    private val root get() = server.url("/dav/")
    private val drive get() = DavDrive(Account("1","test",Provider.WEBDAV,root.toString(),"demo","test"), client)
    private val nc get() = Nextcloud(server.url("/").toString(), client)

    @Before fun startServer() {
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory())
        server.start()
    }
    @After fun closeServer() { server.close() }
    private fun reply(code: Int, body: String = "") = server.enqueue(MockResponse.Builder().code(code).body(body).build())
    private fun recorded() = requireNotNull(server.takeRequest(3,TimeUnit.SECONDS))
    private fun row(path:String, prop:String) =
        """<d:response><d:href>$path</d:href><d:propstat><d:prop>$prop</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"""

    @Test fun listingsStayUnderTheChosenRoot() {
        val dir = "<d:resourcetype><d:collection/></d:resourcetype>"
        val txt = """<d:getcontentlength>2000</d:getcontentlength><d:getetag>"123"</d:getetag>
          <d:getlastmodified>Sun, 12 Jul 2026 22:01:00 GMT</d:getlastmodified>"""
        reply(207, """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:">""" +
            row("/dav/",dir) + row("/dav/Libro/",dir) + row("/dav/Notas+1.txt",txt) +
            row("/dav/Libro/hijo.txt",txt) + row("/fuera",txt) + row("/dav/%2e%2e",txt) +
            row("https://another.invalid/dav/file",txt) + "</d:multistatus>")
        val items = drive.list(emptyList())
        assertEquals(2, items.size)
        assertTrue(items[0].directory)
        assertEquals("Notas+1.txt", items[1].name)
        assertEquals(2000L, items[1].size)
        assertEquals("\"123\"", items[1].etag)
        assertTrue(items[1].modified > 0)
        val req = recorded()
        assertEquals("PROPFIND",req.method)
        assertEquals("1",req.headers["Depth"])
        assertTrue(req.headers["Authorization"]!!.startsWith("Basic "))
    }

    @Test fun davAndNextcloudExposeHiddenFoldersAndFilesIncludingEncodedDots() {
        val dir = "<d:resourcetype><d:collection/></d:resourcetype>"
        val txt = "<d:getcontentlength>3</d:getcontentlength>"
        val cloud = Account("2","Nube",Provider.NEXTCLOUD,server.url("/").toString(),"demo","test","demo")
        for ((base,connection) in listOf("/dav/" to drive,"/remote.php/dav/files/demo/" to DavDrive(cloud,client))) {
            reply(207, """<d:multistatus xmlns:d="DAV:">""" + row(base,dir) +
                row(base+"%2Econfig/",dir) + row(base+".env",txt) + row(base+"manual.txt",txt) +
                row(base+"%2E%2E/",dir) + row(base+"./",dir) + "</d:multistatus>")
            val all = connection.list(emptyList())
            assertEquals(base,recorded().url.encodedPath)
            assertEquals("manual.txt",remoteListing(all,false,Order.NAME).single().name)
            val contents = FolderContents(remoteListing(all,true,Order.NAME),RemoteItem::hidden)
            assertEquals(2,contents.hiddenCount)
            assertEquals(".config",contents.visible(true).first().name)
            reply(207,"""<d:multistatus xmlns:d="DAV:">""" + row(base+".config/",dir) +
                row(base+".config/.ini",txt) + "</d:multistatus>")
            assertTrue(connection.list(listOf(".config")).single().hidden)
            assertEquals(base+".config/",recorded().url.encodedPath)
            reply(200,"XYZ")
            val item = all.first { it.name == ".env" }
            assertEquals("XYZ",connection.read(listOf(item.name),item).bufferedReader().use { it.readText() })
            assertEquals(base+".env",recorded().url.encodedPath)
        }
    }

    @Test fun uploadPublishesExclusively() {
        reply(201); reply(201)
        drive.upload(listOf("Libro", "Sesión 4.txt"), 4, "Hola".byteInputStream()) {}
        val put = recorded()
        assertEquals("PUT",put.method)
        assertEquals("Hola",put.body?.utf8())
        assertEquals("*",put.headers["If-None-Match"])
        val move = recorded()
        assertEquals("MOVE",move.method)
        assertEquals(put.target,move.target)
        assertEquals("F",move.headers["Overwrite"])
        assertEquals(server.url("/dav/Libro/Sesi%C3%B3n%204.txt").toString(), move.headers["Destination"])
    }

    @Test fun conflictRemovesOnlyTheTemporaryFile() {
        reply(201); reply(412); reply(204)
        assertThrows(FileAlreadyExistsException::class.java) {
            drive.upload(listOf("viaje.txt"), 2, "ab".byteInputStream()) {}
        }
        val temp=recorded().target
        assertTrue(temp.contains(".tanatl-"))
        assertEquals("MOVE",recorded().method)
        val del=recorded()
        assertEquals("DELETE",del.method)
        assertEquals(temp,del.target)
    }
    @Test fun refusedCreationNeverTriggersDeletion() {
        reply(403)
        assertThrows(RemoteException::class.java) {
            drive.upload(listOf("hola.txt"), 0, "".byteInputStream()) {}
        }
        assertEquals(1,server.requestCount)
    }
    @Test fun cancellationBeforePublishingCleansUpTemporaryFile() {
        reply(201); reply(204)
        assertThrows(CancellationException::class.java) {
            drive.upload(listOf("cero.txt"), 0, "".byteInputStream()) { throw CancellationException() }
        }
        assertEquals("PUT",recorded().method)
        assertEquals("DELETE",recorded().method)
    }
    @Test fun rangeAndVersionAreEnforced() {
        val file=RemoteItem("a.txt",false,5,etag="\"v1\"")
        server.enqueue(MockResponse.Builder().code(206).addHeader("Content-Range","bytes 2-4/5").body("cde").build())
        assertEquals("cde",drive.read(listOf(file.name),file,2).bufferedReader().use { it.readText() })
        val get=recorded()
        assertEquals("bytes=2-",get.headers["Range"])
        assertEquals("\"v1\"",get.headers["If-Match"])
        reply(200,"abcde")
        assertThrows(RemoteException::class.java) { drive.read(listOf(file.name),file,2) }
        reply(200,"abcd")
        assertThrows(RemoteException::class.java) { drive.read(listOf(file.name),file) }
    }
    @Test fun noRedirectsWithCredentials() {
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location",server.url("/other").toString()).build())
        assertThrows(RemoteException::class.java) { drive.list(emptyList()) }
        assertEquals(1,server.requestCount)
    }
    @Test fun connectionUsesNextcloudDeviceFlowAndDavUid() {
        val base=server.url("/")
        reply(200,"""{"poll":{"token":"abc","endpoint":"${base}login/v2/poll"},"login":"${base}login/v2/flow/temp"}""")
        val login=nc.begin()
        assertEquals("/index.php/login/v2",recorded().target)
        reply(404)
        assertNull(nc.poll(login,"nube"))
        assertEquals("token=abc",recorded().body?.utf8())
        reply(200,"""{"server":"$base","loginName":"me@example.org","appPassword":"device"}""")
        val profile=nc.poll(login,"nube")!!
        assertNull(recorded().headers["Authorization"])
        reply(200,"""{"ocs":{"data":{"id":"mi usuario"}}}""")
        val account=nc.withUid(profile)
        assertEquals("me@example.org",account.user)
        assertEquals("mi usuario",account.uid)
        assertEquals("true",recorded().headers["OCS-APIRequest"])
        reply(201)
        DavDrive(account,client).mkdir(listOf("Fotos"))
        assertEquals("/remote.php/dav/files/mi%20usuario/Fotos/",recorded().target)
    }
    @Test fun externalPollEndpointsAreRefused() {
        reply(200,"""{"poll":{"token":"x","endpoint":"https://other.invalid/login/v2/poll"},"login":"${server.url("/")}login/v2/flow/abc"}""")
        assertThrows(RemoteException::class.java) { nc.begin() }
        assertEquals(1,server.requestCount)
    }
}
