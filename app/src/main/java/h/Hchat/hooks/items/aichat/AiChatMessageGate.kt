package h.Hchat.hooks.items.aichat

import h.Hchat.hooks.api.model.WeChatMessage
import java.security.MessageDigest

internal object AiChatMessageGate {
    const val FRESH_MS = 120_000L
    fun fresh(message: WeChatMessage, started: Long, now: Long): Boolean = message.createTime > 0 &&
        message.createTime >= started - 10_000 && now - message.createTime in -10_000..FRESH_MS

    fun identities(message: WeChatMessage): List<String> = buildList {
        if (message.msgId > 0) add("m${message.msgId}")
        if (message.msgSvrId > 0) add("s${message.msgSvrId}")
        val quote = message.getQuoteMsg()
        // PB and DB differ in envelope XML and may have different IDs. Use semantic quote fields.
        val text = if (quote != null) "${quote.svrId}/${quote.title}" else message.bodyContent()
        val sender = if (message.isSend()) "" else message.sendTalker()
        val fingerprint = "${message.type}/${message.createTime / 1000}/${message.isSend()}/$sender/$text"
        add("f" + MessageDigest.getInstance("SHA-256").digest(fingerprint.toByteArray()).joinToString("") { "%02x".format(it) })
    }

    fun outgoingEligible(message: WeChatMessage, target: AiChatTarget, self: String,
                         source: WeChatMessage?, generated: Boolean): Boolean = self.isNotBlank() && target.enabled &&
        message.isSend() && message.isGroupChat() && target.quoteMe && !generated &&
        (message.getQuoteMsg()?.svrId ?: 0) > 0 && source != null && source.talker == message.talker &&
        source.msgSvrId == message.getQuoteMsg()?.svrId && source.isSend()
}
