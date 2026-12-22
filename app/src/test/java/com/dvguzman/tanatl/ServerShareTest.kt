package com.dvguzman.tanatl

import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicBoolean

class ServerShareTest {
    private val pin = "SHA256:" + "A".repeat(43)
    private val sample = Account("original","Cine en casa",Provider.SFTP,
        "sshfs://192.168.1.12:2222/srv","usuario","secreto-ficticio",fingerprint=pin,mount=listOf("Películas"))
    private val ip = InetAddress.getByAddress(byteArrayOf(127,0,0,1))

    @Test fun acceptsOnlyPrivateNumericDestinations() {
        assertEquals("192.168.1.20:45321", Destination.parse(" 192.168.1.20:45321 ").toString())
        assertEquals(60123,Destination.parse("172.31.12.4:60123").port)
        assertEquals(1024,Destination.parse("10.1.2.3:1024").port)
        for (input in listOf("localhost:8888","10.1.2.3","127.0.0.1:8080","8.8.8.8:4430","172.32.5.1:8080",
            "10.2.3.4:80","10.1.2.3:99999","10.001.2.3:1234","10.0.1.256:1234","10.0.0.1:2345/x","10.9.4.5:5000:80")) {
            assertThrows(IllegalArgumentException::class.java) { Destination.parse(input) }
        }
    }

    @Test fun addressPortAndAbsoluteOrHomeDirectory() {
        val loc = sshLocation("ssh://host:2202/srv/cine+TV/Mi%20serie")
        assertEquals(SshLocation("host",2202,listOf("srv","cine+TV","Mi serie")),loc)
        assertNull(sshLocation("host").base)
        assertEquals(emptyList<String>(),sshLocation("host/").base)
        assertEquals(22,sshLocation("sshfs://[fd34::1]/").port)
        for (input in listOf("sftp://u@host/a","host:0","host:-1","host:/a","host/%2e%2e","host/a%2fb","host/a\\b",
            "host//x","http://host/x","sftp://host?a=b","sftp://host:65536","#host"))
            assertThrows(IllegalArgumentException::class.java) { sshLocation(input) }
    }

    @Test fun noPasswordOrLocalIdentifierWithoutExplicitChoice() {
        val bytes = SharedProfile.encode(sample,false)
        assertFalse(String(bytes).contains("secreto-ficticio"))
        assertFalse(String(bytes).contains("original"))
        val received = SharedProfile.decode(bytes)
        assertNotEquals(sample.id,received.id)
        assertEquals("",received.password)
        assertEquals(sample.user,received.user)
        assertEquals(sample.fingerprint,received.fingerprint)
        assertEquals(sample.mount,received.mount)
        assertEquals("",received.uid)
    }

    @Test fun rejectInvalidImportedProfiles() {
        val original = org.json.JSONObject(String(SharedProfile.encode(sample,false)))
        for ((key,value) in listOf("label" to "bad\nname","type" to "FTP","fingerprint" to "",
                "user" to "a:b","address" to "sftp://usuario:mala@host","label" to " ".repeat(90),
                "mount" to org.json.JSONArray(listOf("..")),"v" to 2)) {
            val data = org.json.JSONObject(original.toString()).put(key,value)
            assertThrows(IllegalArgumentException::class.java) { SharedProfile.decode(data.toString().toByteArray()) }
        }
        assertThrows(IllegalArgumentException::class.java) { SharedProfile.decode(ByteArray(SharedProfile.LIMIT+1)) }
    }

    @Test fun encryptedSingleUseChannelRequiresCodeConfirmation() {
        val ready = CompletableFuture<Pair<Destination,String>>()
        ServerShare().use { receiver ->
            val result = CompletableFuture.supplyAsync {
                receiver.receive(ip,{ address,code -> ready.complete(address to code) },{})
            }
            val (target,display) = ready.get(8,SECONDS)
            assertEquals(16,display.replace(" ","").length)
            val approved = AtomicBoolean(false)
            ServerShare().use { sender ->
                sender.send(target,{ code -> approved.set(display == code); approved.get() }) {
                    assertTrue(approved.get())
                    SharedProfile.encode(sample,true)
                }
            }
            val received = result.get(8,SECONDS)
            assertEquals(sample.password,received.password)
            assertEquals(sample.address,received.address)
            assertThrows(java.io.IOException::class.java) { Socket(ip,target.port).close() }
        }
    }

    @Test fun rejectedComparisonNeverReadsTheProfile() {
        val ready = CompletableFuture<Destination>()
        ServerShare().use { receiver ->
            val result = CompletableFuture.supplyAsync {
                receiver.receive(ip,{ address,_ -> ready.complete(address) },{})
            }
            val target = ready.get(8,SECONDS)
            ServerShare().use { sender ->
                assertThrows(CancellationException::class.java) {
                    sender.send(target,{ false }) { error("No debía solicitar credenciales") }
                }
            }
            assertThrows(ExecutionException::class.java) { result.get(8,SECONDS) }
        }
    }

    @Test fun closingInvitationInterruptsAccept() {
        val ready = CompletableFuture<Destination>()
        val receiver = ServerShare()
        val result = CompletableFuture.supplyAsync { receiver.receive(ip,{ address,_ -> ready.complete(address) },{}) }
        val target = ready.get(8,SECONDS)
        receiver.close()
        assertThrows(ExecutionException::class.java) { result.get(4,SECONDS) }
        assertThrows(java.io.IOException::class.java) { Socket(ip,target.port).close() }
    }
    @Test fun unusedInvitationExpiresAndClosesItsPort() {
        var port = 0
        ServerShare(60).use { receiver ->
            assertThrows(java.net.SocketTimeoutException::class.java) {
                receiver.receive(ip,{ destination,_ -> port = destination.port },{})
            }
            assertTrue(port > 0)
            assertThrows(java.io.IOException::class.java) { Socket(ip,port).close() }
        }
    }
}
