package h.Hchat.hooks.items.linkparse

import h.Hchat.hooks.api.model.WeChatMessage

internal object LinkParseMessageGate {
    const val MAX_AGE = 5 * 60_000L
    const val FUTURE_TOLERANCE = 5_000L
    const val MAX_TEXT = 16_384

    fun eligibleTime(message: WeChatMessage, now: Long): Long? {
        if (!message.isText() || message.isSystem() || identities(message).isEmpty() || message.talker.isBlank()) return null
        if (message.bodyContent().length > MAX_TEXT) return null
        val time = message.createTime.let { if (it in 1 until 100_000_000_000L) it * 1000 else it }
        return time.takeIf { it > 0 && it <= now + FUTURE_TOLERANCE && now - it < MAX_AGE }
    }

    /** PB and database observations must claim the same server identity. */
    fun identities(message: WeChatMessage): Set<String> = buildSet {
        if (message.msgSvrId > 0) add("${message.talker}\u0000s${message.msgSvrId}")
        if (message.msgId > 0) add("${message.talker}\u0000m${message.msgId}")
    }
}
