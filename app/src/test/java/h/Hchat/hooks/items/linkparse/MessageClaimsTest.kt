package h.Hchat.hooks.items.linkparse

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MessageClaimsTest {
    @Test fun claimsPersistAcrossInstancesAndBoundTheActiveSet() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("link-claims-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val a = MessageClaims(prefs, 2)
        assertTrue(a.claim("one", 200, 100))
        assertFalse(MessageClaims(prefs, 2).claim("one", 200, 100))
        assertTrue(a.claim("two", 200, 100))
        assertFalse(a.claim("three", 200, 100))
        assertTrue(MessageClaims(prefs, 2).claim("three", 300, 201))
    }
    @Test fun malformedHistoryFailsClosed() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("link-claims-bad-test", Context.MODE_PRIVATE)
        prefs.edit().putString("recent", "not-json").commit()
        assertFalse(MessageClaims(prefs).claim("one", 200, 100))
    }

    @Test fun parallelLiveAndDatabaseObservationsClaimOnlyOnce() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("link-claims-parallel", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val start = java.util.concurrent.CountDownLatch(1)
        val accepted = java.util.concurrent.atomic.AtomicInteger()
        val threads = (0..7).map { index -> Thread {
            start.await()
            val keys = if (index % 2 == 0) setOf("server") else setOf("server", "local")
            if (MessageClaims(prefs).claimAll(keys, 200, 100)) accepted.incrementAndGet()
        }.also(Thread::start) }
        start.countDown()
        threads.forEach { it.join(5000); assertFalse(it.isAlive) }
        assertEquals(1, accepted.get())
        assertFalse(MessageClaims(prefs).claimAll(setOf("server"), 200, 100))
        assertFalse(MessageClaims(prefs).claimAll(emptySet(), 200, 100))
        assertFalse(MessageClaims(prefs).claimAll(setOf("expired"), 100, 100))
    }
}
