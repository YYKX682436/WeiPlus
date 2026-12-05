package h.Hchat.hooks.items.linkparse

/** Own messages require success; incoming content updates cover deferred row population. */
internal object LinkParseEntryPolicy {
    fun acceptDatabase(insert: Boolean, update: Boolean, outgoing: Boolean, rowStatus: Int, changedStatus: Int?, contentChanged: Boolean = false): Boolean =
        if (outgoing) (insert || update) && changedStatus == SENT && rowStatus == SENT
        else insert || update && contentChanged

    private const val SENT = 2
}
