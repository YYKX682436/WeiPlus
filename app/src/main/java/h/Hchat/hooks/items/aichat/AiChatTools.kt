package h.Hchat.hooks.items.aichat

import android.content.Context
import h.Hchat.hooks.api.core.WeChatApis
import h.Hchat.hooks.api.message.WeChatMessageStoreApi
import h.Hchat.hooks.api.model.WeChatMessage
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal class AiChatTools(
    private val context: Context, private val self: String, private val talker: String,
    private val settings: AiChatSettings, private val memory: AiChatMemory,
    private val allowed: () -> Boolean,
    private val store: WeChatMessageStoreApi? = WeChatApis.messageStore(),
    completedAction: String? = null
) {
    private val actions = settings.actions().filter { it.enabled }.sortedBy { it.toolName }
    private val usedActions = HashSet<String>().apply { completedAction?.let(::add) }
    var replyOverride: String? = null
        private set
    private var webCalls = 0
    var suppressReply = false
        private set
    val tavily = settings.prefs.getBoolean(AiChatSettings.KEY_SEARCH_ENABLED, false) &&
        (settings.prefs.getString(AiChatSettings.KEY_SEARCH_SOURCE, "") != AiChatSettings.SEARCH_OFFICIAL ||
            settings.activeConfig()?.let { !AiChatClient.supportsWebSearch(it) } == true)
    val definitions: List<JSONObject> = buildList {
        add(function("search_chat_history", "检索当前会话本地历史，包括文本、引用、已缓存媒体描述。先用群成员昵称找人；结果有范围与截断标记。可用游标翻页。", schema(
            "keyword" to "string", "member" to "string", "start_time" to "string", "end_time" to "string", "recent_days" to "integer",
            "before_time" to "string", "before_id" to "string", "limit" to "integer")))
        add(function("get_chat_history_around", "按本地 message_id 或 server_id 或 timestamp 查看当前会话前后语境。ID 使用字符串避免精度损失；时间支持毫秒、秒、ISO8601、yyyy-MM-dd HH:mm:ss。", schema(
            "message_id" to "string", "server_id" to "string", "timestamp" to "string", "count" to "integer")))
        add(function("get_group_info", "读取当前群名称、人数、群主和管理员的本地快照。", schema()))
        add(function("get_group_members", "按群名片、昵称、备注或 wxid 模糊查当前群成员，支持 offset 翻页。", schema(
            "keyword" to "string", "offset" to "integer", "limit" to "integer")))
        if (tavily) add(function("web_search", "需要实时信息或用户明确要求搜索时，提炼干净关键词联网搜索。", schema("query" to "string", required = listOf("query"))))
        actions.forEach { action -> add(function(action.toolName, "${action.name}：${action.description.take(800)}。${if (action.mediaOnly) "媒体成功提交后不要再发文字。" else "成功提交媒体后可简短回应。"}", schema("query" to "string"))) }
    }

    fun execute(name: String, args: JSONObject): String {
        if (!allowed()) throw AiRequestException("会话已关闭，工具未执行")
        return when (name) {
            "search_chat_history" -> search(args)
            "get_chat_history_around" -> around(args)
            "get_group_info" -> groupInfo()
            "get_group_members" -> members(args)
            "web_search" -> {
                if (!tavily) throw AiRequestException("联网搜索未启用")
                web(args.optString("query"))
            }
            else -> {
                val action = actions.firstOrNull { it.toolName == name } ?: throw AiRequestException("未知工具")
                if (usedActions.isNotEmpty() || !usedActions.add(action.id)) throw AiRequestException("本轮已调用媒体动作，不会重复提交")
                val result = AiChatActions.run(context, self, talker, action, args.optString("query")) {
                    allowed() && settings.actions().any { it == action && it.enabled }
                }
                if (result.file != null && action.mediaOnly) suppressReply = true
                if (result.file == null) replyOverride = result.text
                JSONObject().put("media_submitted", result.file != null).put("reply", result.text)
                    .put("media_only", result.file != null && action.mediaOnly).toString()
            }
        }
    }
    fun web(query: String): String {
        if (++webCalls > 2) throw AiRequestException("本轮搜索次数已达上限")
        val started = System.currentTimeMillis()
        val result = AiChatSearch.search(self, talker, settings.prefs.getString(AiChatSettings.KEY_TAVILY_KEY, "").orEmpty(), query.trim().take(400)) { credits, state ->
            memory.recordSearchUsage(self, started, credits, state)
        }
        return result.data
    }
    private fun ids(member: String): List<String> {
        if (member.isBlank()) return emptyList()
        val candidates = if (WeChatMessage.isGroupTalker(talker)) WeChatApis.chatrooms()?.getMemberIds(talker).orEmpty() else listOf(self, talker)
        val roomNames = if (WeChatMessage.isGroupTalker(talker)) WeChatApis.contacts()?.getGroupMemberRoomDisplayNames(talker).orEmpty() else emptyMap()
        val contacts = WeChatApis.contacts()?.getContactsByIds(candidates).orEmpty().associateBy { it.wxId }
        return candidates.filter { id ->
            val contact = contacts[id]
            matchesMember(member, id, roomNames[id].orEmpty(), contact?.nickname.orEmpty(), contact?.remarkName.orEmpty())
        }
    }
    private fun records(rows: List<WeChatMessage>): JSONArray = JSONArray().apply {
        rows.filter { it.talker == talker }.forEach { message ->
            val text = AiChatHistory.content(message, self, memory).ifBlank { memory.media(self, talker, message.msgId).orEmpty() }
            if (text.isNotBlank()) put(JSONObject().put("message_id", message.msgId.toString()).put("server_id", message.msgSvrId.toString())
                .put("time", time(message.createTime)).put("timestamp", message.createTime.toString())
                .put("speaker", AiChatHistory.displaySpeaker(message, self, memory)).put("text", text.take(500)))
        }
    }
    fun search(args: JSONObject): String {
        val api = store?.takeIf { it.isAvailable } ?: throw AiRequestException("本地消息存储不可用")
        val keyword = args.optString("keyword").trim().take(120)
        val member = args.optString("member").trim().take(100)
        val senders = ids(member)
        if (member.isNotBlank() && senders.isEmpty()) return JSONObject().put("records", JSONArray()).put("note", "本地群成员未匹配，未扩大检索范围").toString()
        if (senders.size > 100) throw AiRequestException("匹配成员过多，请提供更明确的昵称")
        val end = timestamp(args.optString("end_time"), endOfDay = true) ?: System.currentTimeMillis()
        val start = timestamp(args.optString("start_time")) ?: if (args.optInt("recent_days") > 0)
            (end - args.optInt("recent_days").coerceAtMost(3650) * 86400_000L).coerceAtLeast(0) else 0
        if (start > end) throw AiRequestException("起始时间不能晚于结束时间")
        val limit = args.optInt("limit", 15).coerceIn(1, 30)
        val rows = api.searchChatMessages(talker, keyword, senders, self, start, end,
            timestamp(args.optString("before_time")) ?: 0, args.optString("before_id").toLongOrNull() ?: Long.MAX_VALUE,
            memory.matchingMedia(self, talker, keyword), limit + 1)
        val selected = rows.take(limit)
        return JSONObject().put("records", records(selected)).put("has_more", rows.size > limit)
            .put("next_before_time", selected.lastOrNull()?.createTime?.toString().orEmpty())
            .put("next_before_id", selected.lastOrNull()?.msgId?.toString().orEmpty())
            .put("range", "${time(start)} 至 ${time(end)}；仅本地记录，未识别媒体不会现场解析").toString()
    }
    fun around(args: JSONObject): String {
        val api = store?.takeIf { it.isAvailable } ?: throw AiRequestException("本地消息存储不可用")
        val id = args.optString("message_id").toLongOrNull() ?: 0
        val svr = args.optString("server_id").toLongOrNull() ?: 0
        val anchor = if (id > 0) api.getMessageById(id)?.takeIf { it.talker == talker }
            else if (svr > 0) api.getMessageBySvrId(talker, svr) else null
        if ((id > 0 || svr > 0) && anchor == null) throw AiRequestException("当前会话找不到该消息")
        val at = anchor?.createTime ?: timestamp(args.optString("timestamp")) ?: throw AiRequestException("请提供消息 ID 或时间")
        val count = args.optInt("count", 5).coerceIn(1, 15)
        val before = api.getMessagesBefore(talker, at, anchor?.msgId ?: Long.MAX_VALUE, count).asReversed()
        val after = api.getMessagesAfter(talker, at, anchor?.msgId ?: 0, count)
        return records((before + listOfNotNull(anchor) + after).distinctBy { it.msgId to it.msgSvrId }).toString()
    }
    private fun requireGroup() {
        if (!WeChatMessage.isGroupTalker(talker)) throw AiRequestException("当前会话不是群聊")
    }
    private fun member(id: String) = JSONObject().put("wxid", id).put("display_name", AiChatIdentity.label(talker, id, self))
    private fun groupInfo(): String {
        requireGroup()
        val rooms = WeChatApis.chatrooms()?.takeIf { it.isAvailable } ?: throw AiRequestException("本地群资料不可用")
        val count = rooms.getMemberCount(talker)
        return JSONObject().put("name", rooms.getChatroomName(talker)).put("member_count", if (count > 0) count else JSONObject.NULL)
            .put("owner", rooms.getOwner(talker).takeIf { it.isNotBlank() }?.let(::member) ?: JSONObject.NULL)
            .put("admins", JSONArray().apply { rooms.getAdminMemberIds(talker).forEach { put(member(it)) } })
            .put("note", "本地快照，可能尚未同步").toString()
    }
    private fun members(args: JSONObject): String {
        requireGroup()
        if (WeChatApis.chatrooms()?.isAvailable != true) throw AiRequestException("本地群资料不可用")
        val keyword = args.optString("keyword").trim()
        val all = if (keyword.isBlank()) WeChatApis.chatrooms()?.getMemberIds(talker).orEmpty() else ids(keyword)
        val offset = args.optInt("offset").coerceAtLeast(0)
        val selected = all.drop(offset).take(args.optInt("limit", 30).coerceIn(1, 50))
        return JSONObject().put("members", JSONArray().apply { selected.forEach { put(member(it)) } })
            .put("total_matches", all.size).put("next_offset", offset + selected.size).toString()
    }
    companion object {
        internal fun matchesMember(query: String, vararg names: String): Boolean =
            names.any { it.isNotBlank() && it.contains(query, true) }

        fun function(name: String, description: String, parameters: JSONObject): JSONObject = JSONObject().put("type", "function")
            .put("function", JSONObject().put("name", name).put("description", description).put("parameters", parameters))
        private fun schema(vararg fields: Pair<String, String>, required: List<String> = emptyList()): JSONObject = JSONObject()
            .put("type", "object").put("properties", JSONObject().apply { fields.forEach { (name, type) -> put(name, JSONObject().put("type", type)) } })
            .put("required", JSONArray(required)).put("additionalProperties", false)
        fun timestamp(raw: String, endOfDay: Boolean = false): Long? {
            if (raw.isBlank()) return null
            raw.toLongOrNull()?.let { if (it < 0) throw AiRequestException("时间不能为负数"); return if (it < 100_000_000_000) it * 1000 else it }
            runCatching { java.time.Instant.parse(raw).toEpochMilli() }.getOrNull()?.let { return it }
            for (format in listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd")) {
                val position = java.text.ParsePosition(0)
                val date = SimpleDateFormat(format, Locale.ROOT).apply { isLenient = false }.parse(raw, position)
                if (date != null && position.index == raw.length) {
                    return if (endOfDay && format == "yyyy-MM-dd") date.time + 86_400_000L - 1 else date.time
                }
            }
            throw AiRequestException("时间格式无效")
        }
        private fun time(at: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(at))
    }
}
