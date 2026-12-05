package h.Hchat.hooks.items.linkparse

import org.junit.Assert.*
import org.junit.Test

class LinkParseVideoPolicyTest {
    @Test fun fiveMinutesIsAllowedAndLongOrUnknownFilesAreRejected() {
        assertTrue(LinkParseVideoPolicy.canSend(300_000))
        assertFalse(LinkParseVideoPolicy.canSend(300_001))
        assertTrue(LinkParseVideoPolicy.exceedsLimit(300_001))
        assertTrue(LinkParseVideoPolicy.exceedsLimit(600_000))
        assertFalse(LinkParseVideoPolicy.exceedsLimit(null))
        assertFalse(LinkParseVideoPolicy.canSend(0))
        assertFalse(LinkParseVideoPolicy.canSend(-1))
    }
}
