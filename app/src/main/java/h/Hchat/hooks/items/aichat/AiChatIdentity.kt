package h.Hchat.hooks.items.aichat

import h.Hchat.hooks.api.contact.WeChatChatroomApi
import h.Hchat.hooks.api.core.WeChatApis
import h.Hchat.hooks.api.model.WeChatMessage

/** Presentation only. Stable participant keys remain based on wxid, never on a mutable nickname. */
internal object AiChatIdentity {
    fun name(talker: String, id: String): String {
        if (id.isBlank()) return "未知成员"
        val users = WeChatApis.users()
        val groupName = if (WeChatMessage.isGroupTalker(talker))
            runCatching { users?.displayNameInGroup(talker, id) }.getOrNull() else null
        return groupName?.takeIf { it.isNotBlank() && it != id }
            ?: runCatching { users?.displayName(id) }.getOrNull()?.takeIf { it.isNotBlank() && it != id }
            ?: runCatching { WeChatApis.contacts()?.getContact(id)?.displayName() }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: id
    }

    fun label(talker: String, id: String, self: String): String {
        val role = if (WeChatMessage.isGroupTalker(talker)) runCatching {
            WeChatApis.chatrooms()?.getMemberRole(talker, id)
        }.getOrNull() else null
        return render(name(talker, id), id == self && self.isNotBlank(), role)
    }

    internal fun render(name: String, self: Boolean, role: Int?): String {
        val roles = buildList {
            if (self) add("账号主人本人")
            when (role) {
                WeChatChatroomApi.ROLE_OWNER -> add("群主")
                WeChatChatroomApi.ROLE_ADMIN -> add("管理员")
                WeChatChatroomApi.ROLE_MEMBER -> add("群成员")
            }
        }
        return name.replace('\n', ' ').take(100) + if (roles.isEmpty()) "" else "（${roles.joinToString("、")}）"
    }
}
