package h.Hchat.hooks.items.linkparse

import h.Hchat.hooks.api.model.WeChatMessage
import org.junit.Assert.*
import org.junit.Test

class LinkParseMessageGateTest {
    private val now = 1_770_000_000_000L
    private fun msg(type: Int = 1, id: Long = 4, time: Long = now, text: String = "https://v.douyin.com/bg9DH--cvOc/") =
        WeChatMessage(id, 0, type, 0, 1, time, "filehelper", text, "", "", "", 0)

    @Test fun onlyFreshTextWithStableIdentityIsEligible() {
        assertEquals(now, LinkParseMessageGate.eligibleTime(msg(), now))
        assertEquals(now, LinkParseMessageGate.eligibleTime(msg(time = now / 1000), now))
        assertEquals(now - 30_000, LinkParseMessageGate.eligibleTime(msg(time = now - 30_000), now))
        assertNull(LinkParseMessageGate.eligibleTime(msg(time = now - LinkParseMessageGate.MAX_AGE), now))
        assertNull(LinkParseMessageGate.eligibleTime(msg(time = now + 5_001), now))
        assertNull(LinkParseMessageGate.eligibleTime(msg(id = 0), now))
        assertNull(LinkParseMessageGate.eligibleTime(msg(type = 3), now))
        assertNull(LinkParseMessageGate.eligibleTime(msg(type = 49), now))
        assertNull(LinkParseMessageGate.eligibleTime(msg(text = "x".repeat(16_385)), now))
    }

    @Test fun serverIdentityUnifiesLiveGroupEventsAndDatabaseRows() {
        val live = WeChatMessage.fromTransient("test@chatroom", "wxid_peer",
            "https://v.douyin.com/bg9DH--cvOc/", now, false, 1, 987L)
        val row = WeChatMessage(42, 987L, 1, 0, 0, now, "test@chatroom",
            "wxid_peer:\nhttps://v.douyin.com/bg9DH--cvOc/", "", "", "", 0)
        assertEquals(now, LinkParseMessageGate.eligibleTime(live, now))
        assertEquals(live.bodyContent(), row.bodyContent())
        assertTrue(LinkParseMessageGate.identities(row).containsAll(LinkParseMessageGate.identities(live)))
        assertEquals(1, LinkParseMessageGate.identities(live).size)
        assertEquals(2, LinkParseMessageGate.identities(row).size)
    }
}
