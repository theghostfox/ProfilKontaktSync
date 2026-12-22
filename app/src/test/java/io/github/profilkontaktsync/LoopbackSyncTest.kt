package io.github.profilkontaktsync

import io.github.profilkontaktsync.model.SyncContact
import io.github.profilkontaktsync.model.SyncPayload
import io.github.profilkontaktsync.sync.LoopbackSyncClient
import io.github.profilkontaktsync.sync.LoopbackSyncServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger

class LoopbackSyncTest {
    private val scope = CoroutineScope(Job() + Dispatchers.IO)
    private val port = ServerSocket(0).use { it.localPort }
    private val delivered = AtomicInteger()
    private val lockedOut = AtomicInteger()
    private val server = LoopbackSyncServer(
        port, "123456",
        payloadProvider = { SyncPayload(contacts = listOf(SyncContact("Jörg", photoBase64 = "A".repeat(300_000)))) },
        onDelivered = { delivered.incrementAndGet() },
        onLockedOut = { lockedOut.incrementAndGet() }
    )

    @After
    fun tearDown() {
        server.stop()
        scope.cancel()
    }

    @Test
    fun `correct pin transfers contacts`() = runBlocking {
        server.start(scope)
        val payload = LoopbackSyncClient.fetchFromLocalhost(port, "123456").getOrThrow()
        assertEquals("Jörg", payload.contacts.single().displayName)
        Thread.sleep(200)
        assertEquals(1, delivered.get())
    }

    @Test
    fun `server locks after five wrong pins even for the right one`() = runBlocking {
        server.start(scope)
        repeat(LoopbackSyncServer.MAX_FAILED_ATTEMPTS) {
            assertTrue(LoopbackSyncClient.fetchFromLocalhost(port, "000000").isFailure)
        }
        assertTrue(LoopbackSyncClient.fetchFromLocalhost(port, "123456").isFailure)
        Thread.sleep(200)
        assertEquals(1, lockedOut.get())
        assertEquals(0, delivered.get())
    }
}
