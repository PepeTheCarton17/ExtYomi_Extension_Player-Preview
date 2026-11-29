package eu.kanade.tachiyomi.util.devicesync

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * The outbox is selected by per-peer ACK, not by "I sent it". A mailbox queue or a stale endpoint
 * that answered HTTP 200 must not make an event disappear from the retry set.
 */
class DeviceSyncOutboxLifecycleTest {

    @TempDir
    lateinit var filesDir: File

    private fun store(): DeviceSyncStore {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        every { context.filesDir } returns filesDir
        return DeviceSyncStore(context)
    }

    private fun event(opId: String, createdAt: Long) = DeviceSyncEvent(
        opId = opId,
        author = "phone",
        seq = createdAt,
        createdAt = createdAt,
        entry = DeviceSyncEntry(
            key = "anime:1:/show-$opId",
            kind = "anime",
            sourceId = 1L,
            url = "/show-$opId",
            title = "Show $opId",
            favorite = true,
            updatedAt = createdAt,
            chapters = emptyList(),
        ),
    )

    private suspend fun DeviceSyncStore.configure(vararg peers: DeviceSyncPeer) {
        saveConfig(
            DeviceSyncConfig(
                deviceId = "phone",
                code = "12345678",
                peers = peers.toList(),
            ),
        )
    }

    private fun peer(id: String) = DeviceSyncPeer(
        deviceId = id,
        name = id,
        model = "Test",
        endpoint = "",
        code = "12345678",
    )

    @Test
    fun `unacknowledged events are retried after a mailbox-only send`() = runTest {
        val store = store()
        store.configure(peer("wsa"))
        val events = listOf(event("op-1", 1L), event("op-2", 2L), event("op-3", 3L))
        events.forEach { store.enqueue(it) }

        // Simulate the old bug: the cursor advanced even though no ACK came back.
        store.saveOutboxCursor("wsa", OutboxCursor(3L, "op-3"))

        assertEquals(events.map { it.opId }, store.outboxBatchForPeer("wsa", 24, 400_000).map { it.opId })
        assertEquals(3, store.outgoingPending())
    }

    @Test
    fun `ack removes the event only when every active peer confirms`() = runTest {
        val store = store()
        store.configure(peer("phone2"), peer("wsa"))
        val events = listOf(event("op-1", 1L), event("op-2", 2L))
        events.forEach { store.enqueue(it) }

        store.acknowledge("phone2", listOf("op-1"))
        assertEquals(2, store.outgoingPending())
        assertEquals(listOf("op-2"), store.outboxBatchForPeer("phone2", 24, 400_000).map { it.opId })
        assertEquals(events.map { it.opId }, store.outboxBatchForPeer("wsa", 24, 400_000).map { it.opId })

        store.acknowledge("wsa", listOf("op-1", "op-2"))
        store.acknowledge("phone2", listOf("op-2"))
        assertEquals(0, store.outgoingPending())
        assertTrue(store.outboxBatchForPeer("phone2", 24, 400_000).isEmpty())
        assertTrue(store.outboxBatchForPeer("wsa", 24, 400_000).isEmpty())
    }

    @Test
    fun `a peer from an old session does not block pruning`() = runTest {
        val store = store()
        store.configure(peer("phone2"), peer("wsa"), peer("old").copy(code = "87654321"))
        val only = event("op-1", 1L)
        store.enqueue(only)

        store.acknowledge("phone2", listOf("op-1"))
        store.acknowledge("wsa", listOf("op-1"))

        assertEquals(0, store.outgoingPending())
    }

    @Test
    fun `an old oversized outbox event is repaired in place`() = runTest {
        val store = store()
        store.configure(peer("wsa"), peer("phone2"))
        val chapters = (0 until 500).map { index ->
            DeviceSyncChapter(
                url = "/chapter/$index",
                name = "Chapter $index ${"x".repeat(40)}",
            )
        }
        val huge = event("huge-op", 1L).copy(
            entry = event("huge-op", 1L).entry!!.copy(chapters = chapters),
        )
        store.enqueue(huge)
        // An ACK that arrived before the repair must keep protecting the split chunks.
        store.acknowledge("wsa", listOf("huge-op"))
        assertEquals(1, store.outgoingPending(), "the original event must still be queued")

        val splits = store.splitOversizedOutbox(20_000)

        assertTrue(splits > 1, "expected several chunks, got $splits")
        assertEquals(
            splits,
            store.outgoingPending(),
            "one outbox file per created chunk; got ${store.outgoingPending()} for $splits",
        )
        val repaired = store.outboxBatchForPeer("phone2", 1_000, 1_000_000)
        assertEquals(
            chapters.map { it.url }.toSet(),
            repaired.flatMap { it.entry!!.chapters }.map { it.url }.toSet(),
            "chapters must survive the repair; got ${repaired.sumOf { it.entry!!.chapters.size }}",
        )
        assertTrue(
            repaired.all { it.toJson().length <= 20_000 },
            "every chunk must fit: ${repaired.map { it.toJson().length }}",
        )
        // The scan is one-time: library observers call init() many times.
        assertEquals(0, store.splitOversizedOutbox(20_000), "the repair must run only once")
    }

    @Test
    fun `compaction keeps only the newest generation and drops stale acks`() = runTest {
        val store = store()
        store.configure(peer("wsa"), peer("phone2"))
        val old = event("op-old", 1L).copy(
            entry = event("op-old", 1L).entry!!.copy(
                key = "anime:1:/show",
                url = "/show",
                revision = 1L,
            ),
            revision = 1L,
        )
        val newer = event("op-new", 2L).copy(
            entry = event("op-new", 2L).entry!!.copy(
                key = "anime:1:/show",
                url = "/show",
                revision = 2L,
            ),
            revision = 2L,
        )
        store.enqueue(old)
        store.enqueue(newer)
        store.acknowledge("wsa", listOf("op-old"))
        store.addPendingAcks("wsa", listOf("op-old"))

        assertEquals(1, store.compactOutbox())
        assertEquals(1, store.outgoingPending())
        assertEquals(listOf("op-new"), store.outboxBatchForPeer("wsa", 24, 400_000).map { it.opId })
        assertTrue(store.pendingAcks("wsa", 10).isEmpty())
    }

    @Test
    fun `compaction does not merge split chunks of the same generation`() = runTest {
        val store = store()
        store.configure(peer("wsa"))
        val chapters = (0 until 500).map { index ->
            DeviceSyncChapter(url = "/chapter/$index", name = "Chapter $index ${"x".repeat(40)}")
        }
        val source = event("huge-op", 1L).copy(
            entry = event("huge-op", 1L).entry!!.copy(chapters = chapters, revision = 1L),
            revision = 1L,
        )
        store.enqueue(source)
        val chunks = store.splitOversizedOutbox(20_000)

        assertTrue(chunks > 1)
        assertEquals(0, store.compactOutbox())
        assertEquals(chunks, store.outgoingPending())
    }

    @Test
    fun `pending join survives a restart as waiting for password`() = runTest {
        val store = store()
        val target = DevicePairingMessage(
            type = "OFFER",
            from = "host-id",
            deviceName = "Host",
            code = "12345678",
            endpoint = "192.168.1.2:8789",
        )
        store.saveConfig(DeviceSyncConfig(deviceId = "joiner", code = "12345678", joinTarget = target))

        val restored = store.loadConfig()
        assertEquals(target, restored.joinTarget)
        assertEquals("host-id", restored.joinTarget?.from)
    }

    @Test
    fun `forgetting the last peer ends the published session`() = runTest {
        val store = store()
        store.saveConfig(
            DeviceSyncConfig(
                deviceId = "phone",
                code = "12345678",
                password = "ABCDEF23456",
                hosting = true,
                peers = listOf(peer("wsa")),
            ),
        )

        store.forgetPeer("wsa")
        val config = store.loadConfig()
        assertTrue(config.peers.isEmpty())
        assertEquals(false, config.hosting)
        assertEquals(null, config.joinTarget)
    }

    @Test
    fun `forgetting one of two peers keeps the published session`() = runTest {
        val store = store()
        store.saveConfig(
            DeviceSyncConfig(
                deviceId = "phone",
                code = "12345678",
                password = "ABCDEF23456",
                hosting = true,
                peers = listOf(peer("phone2"), peer("wsa")),
            ),
        )

        store.forgetPeer("phone2")
        val config = store.loadConfig()
        assertEquals(listOf("wsa"), config.peers.map { it.deviceId })
        assertEquals(true, config.hosting)
    }

    @Test
    fun `configs written before the hosting flag do not publish a QR`() {
        val legacy = """{"deviceId":"phone","code":"12345678","password":"ABCDEF23456","peers":[]}"""
        assertEquals(false, deviceSyncJson.decodeFromString<DeviceSyncConfig>(legacy).hosting)
    }

    @Test
    fun `background sync is opt in and survives a config round trip`() {
        assertEquals(false, DeviceSyncConfig().backgroundSync)
        val legacy = """{"deviceId":"phone","code":"12345678","password":"ABCDEF23456","peers":[]}"""
        assertEquals(false, deviceSyncJson.decodeFromString<DeviceSyncConfig>(legacy).backgroundSync)
        val enabled = DeviceSyncConfig(backgroundSync = true)
        assertEquals(true, deviceSyncJson.decodeFromString<DeviceSyncConfig>(enabled.toJson()).backgroundSync)
    }

    @Test
    fun `background activity ignores heartbeats and tracks real events`() = runTest {
        val store = store()
        val activity = File(filesDir, "device-sync/last-activity.txt")
        activity.parentFile?.mkdirs()
        val stale = System.currentTimeMillis() - 10 * 60_000L
        activity.writeText(stale.toString())

        // Heartbeats are sent directly and never persisted; reads and polling must not reset the
        // five minute quiet window either.
        store.inboxCount()
        store.outgoingPending()
        store.pendingAckPeers()
        store.outboxCursor("wsa")
        assertEquals(stale, store.lastActivityAt())

        store.enqueue(event("real-change", 1L))
        assertTrue(store.lastActivityAt() > stale)

        activity.writeText(stale.toString())
        store.addPendingAcks("wsa", listOf("real-change"))
        assertTrue(store.lastActivityAt() > stale)

        // The toggle and opening the app explicitly restart the window.
        activity.writeText(stale.toString())
        store.touchActivity()
        assertTrue(store.lastActivityAt() > stale)
    }
}
