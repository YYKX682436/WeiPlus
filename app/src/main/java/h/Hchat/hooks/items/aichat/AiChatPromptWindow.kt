package h.Hchat.hooks.items.aichat

/** Immutable message snapshots. Grow from a half-full window and discard whole chunks only at capacity.
 * Ephemeral current-turn data is never stored here. Windows are isolated by account/config/chat/schema. */
internal class AiChatPromptWindow {
    data class Entry(val key: String, val input: AiInput, val time: Long = 0, val id: Long = 0)
    private data class Window(val entries: MutableList<Entry>, val capacity: Int)
    private val windows = LinkedHashMap<String, Window>(16, .75f, true)

    @Synchronized fun select(key: String, candidates: List<Entry>, budget: Int): List<AiInput> {
        if (budget <= 0) { windows.remove(key); return emptyList() }
        var window = windows[key]?.takeIf { it.capacity == budget }
        if (window == null) {
            val initial = mutableListOf<Entry>()
            var used = 0
            for (entry in candidates.asReversed()) {
                val cost = cost(entry)
                if (used + cost > budget / 2) break
                initial += entry; used += cost
            }
            window = Window(initial.asReversed().toMutableList(), budget)
            windows[key] = window
        } else {
            val lastEntry = window.entries.lastOrNull()
            val start = candidates.indexOfLast { it.key == lastEntry?.key }
            // Candidate pages can slide, but only new entries after our last immutable snapshot append.
            val additions = if (start >= 0) candidates.drop(start + 1) else candidates.filter { c ->
                window.entries.none { it.key == c.key } && (lastEntry == null || lastEntry.time <= 0 ||
                    c.time > lastEntry.time || (c.time == lastEntry.time && c.id > lastEntry.id))
            }
            window.entries += additions
        }
        var used = window.entries.sumOf(::cost)
        while (used > budget && window.entries.isNotEmpty()) {
            // Free at least a quarter of capacity, rather than moving the first message every turn.
            var freed = 0
            do { freed += cost(window.entries.removeAt(0)) }
            while (window.entries.isNotEmpty() && freed < budget / 4)
            used -= freed
        }
        while (windows.size > 32) windows.remove(windows.keys.first())
        return window.entries.map { it.input }
    }

    @Synchronized fun remember(key: String, entries: List<Entry>) {
        val window = windows[key] ?: return
        entries.forEach { entry -> if (window.entries.none { it.key == entry.key }) window.entries += entry }
    }
    @Synchronized fun clear() = windows.clear()
    private fun cost(entry: Entry) = AiChatHistory.estimateTokens(entry.input.content.toString()) + 16
}
