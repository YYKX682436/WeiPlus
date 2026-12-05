package h.Hchat.hooks.items.linkparse

import android.content.SharedPreferences
import org.json.JSONObject

/** Claims are persisted before work starts so a restart cannot replay a processed source message. */
internal class MessageClaims(private val prefs: SharedPreferences, private val maxEntries: Int = 512) {
    fun claim(key: String, expiry: Long, now: Long): Boolean = claimAll(setOf(key), expiry, now)

    fun claimAll(keys: Set<String>, expiry: Long, now: Long): Boolean = synchronized(prefs) {
        if (keys.isEmpty() || expiry <= now) return false
        val raw = prefs.getString(KEY, "{}") ?: return false
        val values = runCatching { JSONObject(raw) }.getOrElse { return false }
        val previousKeys = values.keys().asSequence().toList()
        for (old in previousKeys) if (values.optLong(old, 0L) <= now) values.remove(old)
        if (keys.any(values::has) || values.length() + keys.size > maxEntries) return false
        keys.forEach { values.put(it, expiry) }
        prefs.edit().putString(KEY, values.toString()).commit()
    }
    companion object { private const val KEY = "recent" }
}
