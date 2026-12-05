package h.Hchat.hooks.items.linkparse

internal object LinkParseVideoPolicy {
    const val MAX_DURATION_MS = 5 * 60_000L

    fun exceedsLimit(durationMs: Long?): Boolean = durationMs != null && durationMs > MAX_DURATION_MS

    fun canSend(durationMs: Long): Boolean = durationMs in 1..MAX_DURATION_MS
}
