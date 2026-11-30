package eu.kanade.tachiyomi.util.devicesync

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DeviceSyncSessionTest {

    private val now = 1_000_000L

    @Test
    fun `start ack wait is bounded`() {
        assertFalse(DeviceSyncSessionRules.isTimedOut(now, now))
        assertFalse(DeviceSyncSessionRules.isTimedOut(now, now - DeviceSyncSessionRules.ACK_TIMEOUT_MS + 1))
        assertTrue(DeviceSyncSessionRules.isTimedOut(now, now - DeviceSyncSessionRules.ACK_TIMEOUT_MS))
    }

    @Test
    fun `a session retries twice and then stops until a real change`() {
        val last = now - DeviceSyncSessionRules.ACK_TIMEOUT_MS
        assertTrue(DeviceSyncSessionRules.shouldRetry(now, last, 0))
        assertTrue(DeviceSyncSessionRules.shouldRetry(now, last, 1))
        assertFalse(DeviceSyncSessionRules.shouldRetry(now, last, 2))
        assertTrue(DeviceSyncSessionRules.isExhausted(now, last, 2))
        assertFalse(DeviceSyncSessionRules.isExhausted(now, now, 2))
    }

    @Test
    fun `a session has a hard duration ceiling`() {
        assertFalse(DeviceSyncSessionRules.isExpired(now, now))
        assertTrue(
            DeviceSyncSessionRules.isExpired(
                now,
                now - DeviceSyncSessionRules.MAX_DURATION_MS,
            ),
        )
    }

    @Test
    fun `a failed link does not open sessions during its cooldown`() {
        assertTrue(DeviceSyncSessionRules.canOpen(now, 0L, false))
        assertFalse(DeviceSyncSessionRules.canOpen(now, now + 1L, false))
        assertFalse(DeviceSyncSessionRules.canOpen(now, 0L, true))
    }

    @Test
    fun `idle polls back off while active exchanges stay fast`() {
        assertEquals(DeviceSyncSessionRules.FAST_POLL_MS, DeviceSyncSessionRules.pollDelay(true))
        assertEquals(DeviceSyncSessionRules.IDLE_POLL_MS, DeviceSyncSessionRules.pollDelay(false))
        assertEquals(DeviceSyncSessionRules.FAST_SYNC_MS, DeviceSyncSessionRules.syncDelay(true))
        assertEquals(DeviceSyncSessionRules.IDLE_SYNC_MS, DeviceSyncSessionRules.syncDelay(false))
        assertTrue(DeviceSyncSessionRules.IDLE_POLL_MS > DeviceSyncSessionRules.FAST_POLL_MS * 3)
    }

    @Test
    fun `session control message carries its correlation fields`() {
        val message = DeviceSyncMessage(
            type = "SYNC_START",
            from = "phone",
            to = "wsa",
            sessionId = "session-1",
            stateDigest = "digest",
        ).toJson().toDeviceSyncMessage()
        assertEquals("session-1", message.sessionId)
        assertEquals("digest", message.stateDigest)
        assertFalse(message.sessionVerified)
    }
}
