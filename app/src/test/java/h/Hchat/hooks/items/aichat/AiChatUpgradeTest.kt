package h.Hchat.hooks.items.aichat

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import h.Hchat.hooks.api.message.WeChatMessageStoreApi
import h.Hchat.hooks.api.model.WeChatMessage
import h.Hchat.hooks.api.runtime.WeChatDatabaseApi
import h.Hchat.hooks.items.quotetail.ChatQuoteTailXml
import h.Hchat.preferences.HchatStorage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.util.UUID
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AiChatUpgradeTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val room = "upgrade@chatroom"
    private val usage = AiUsage(2, 1, 1)
    private fun call(id: String = "call_1", name: String = "search_chat_history", args: String = "{}") = JSONArray().put(
        JSONObject().put("id", id).put("type", "function").put("function", JSONObject().put("name", name).put("arguments", args))).toString()
    private val definitions get() = listOf(AiChatTools.function("search_chat_history", "查询", JSONObject().put("type", "object")))
    private fun config(base: String) = AiChatConfig(provider = AiProvider.CUSTOM, apiKey = "test", baseUrl = base, model = "relay")

    @Test fun anchoredWindowKeepsSerializedPrefixWhenNamesFactsAndBudgetsOfCurrentQuestionsChange() {
        val window = AiChatPromptWindow()
        fun entry(i: Int, text: String = "群成员甲：第 $i 条") = AiChatPromptWindow.Entry("$i", AiInput("user", text, "member"))
        val first = window.select("self/config/chat", (1..4).map { entry(it) }, 1000)
        val current = entry(5)
        window.remember("self/config/chat", listOf(current))
        val previous = listOf(AiInput("system", "固定人设\n${AiChatRuntime.CHAT_FORMAT}")) + first + current.input
        val later = window.select("self/config/chat", (1..6).map { entry(it, "改过昵称：第 $it 条") }, 1000)
        val next = listOf(previous.first()) + later + AiInput("user", "本轮动态时间/事实/搜索变化")
        val cfg = AiChatConfig(model = "deepseek-flash")
        val beforeJson = AiChatClient.requestBody(cfg, previous, 512).getJSONArray("messages")
        val afterJson = AiChatClient.requestBody(cfg, next, 512).getJSONArray("messages")
        for (i in 0 until beforeJson.length()) assertEquals(beforeJson.getJSONObject(i).toString(), afterJson.getJSONObject(i).toString())
        assertEquals("改过昵称：第 6 条", later.last().content)
        assertTrue(window.select("another-account", listOf(entry(99)), 1000).none { it.content == current.input.content })
        assertTrue(window.select("self/config/chat", (1..6).map { entry(it) }, 0).isEmpty())
    }

    @Test fun windowMovesInChunksOnlyAtCapacityAndRemainsBounded() {
        val window = AiChatPromptWindow()
        fun entries(count: Int) = (1..count).map { AiChatPromptWindow.Entry("$it", AiInput("user", "$it:" + "x".repeat(80))) }
        val initial = window.select("key", entries(8), 600)
        val expanded = window.select("key", entries(9), 600)
        assertEquals(initial, expanded.take(initial.size))
        val overflow = window.select("key", entries(22), 600)
        assertNotEquals(initial.first(), overflow.first())
        assertTrue(overflow.sumOf { AiChatHistory.estimateTokens(it.content.toString()) + 16 } <= 600)
        assertEquals("22:" + "x".repeat(80), overflow.last().content)
    }

    @Test fun officialToolsHaveStableOrderForUrlsAndFunctionsAndDisabledThinking() {
        for ((provider, model) in listOf(AiProvider.MIMO to "mimo-v2.6-flash", AiProvider.DEEPSEEK to "deepseek-flash")) {
            val cfg = AiChatConfig(provider = provider, model = model, webSearch = true)
            val plain = AiChatClient.requestBody(cfg, listOf(AiInput("user", "你好")), 512, tools = definitions)
            val url = AiChatClient.requestBody(cfg, listOf(AiInput("user", "https://example.org")), 512, tools = definitions)
            assertEquals(plain.getJSONArray("tools").toString(), url.getJSONArray("tools").toString())
            assertEquals("disabled", plain.getJSONObject("thinking").getString("type"))
            assertEquals("auto", plain.getString("tool_choice"))
            val tools = plain.getJSONArray("tools")
            assertEquals("function", tools.getJSONObject(tools.length() - 1).getString("type"))
            assertFalse(AiChatClient.requestBody(cfg, listOf(AiInput("user", "x")), 16, AiPurpose.MEMORY, definitions).has("tools"))
        }
        val body = AiChatClient.requestBody(AiChatConfig(provider = AiProvider.CUSTOM), emptyList(), 512, tools = definitions)
        assertFalse(body.has("thinking"))
        assertEquals("function", body.getJSONArray("tools").getJSONObject(0).getString("type"))
    }

    @Test fun officialNoSearchKeepsNormalDirectAnswerAndActualFailureIsDetected() {
        val cfg = AiChatConfig(provider = AiProvider.MIMO, model = "mimo-v2.6-flash", webSearch = true)
        val response = JSONObject("""{"choices":[{"message":{"content":"你好呀，今天过得怎么样？"}}]}""")
        val answer = AiChatClient.parseResponse(cfg, response)
        assertEquals("你好呀，今天过得怎么样？", answer.text)
        assertFalse(answer.webSucceeded)
        response.getJSONArray("choices").getJSONObject(0).getJSONObject("message").put("content", "已查到了最新消息")
        assertFalse(AiChatClient.parseResponse(cfg, response).text.contains("已查到了"))
        response.getJSONArray("choices").getJSONObject(0).getJSONObject("message").put("server_tool_calls", JSONArray("""[{"calls":[{"status":"failed"}]}]"""))
        assertTrue(runCatching { AiChatClient.parseResponse(cfg, response) }.exceptionOrNull()!!.message!!.contains("联网工具执行失败"))
    }

    @Test fun searchOnlyParsesExplicitCommandsAndNeverGuessesKnowledgeOrHistoryIntent() {
        for (text in listOf("你知道这是什么吗", "今天的黄金价格是多少", "你知道搜索是什么吗", "帮我查一下上次聊天", "你调查一下", "这只猫的颜色")) {
            assertNull(text, AiChatSearch.query(text)); assertFalse(text, AiChatSearch.isExplicit(text))
        }
        assertEquals("明天天气", AiChatSearch.query("帮我搜一下明天天气"))
        assertEquals("杭州天气", AiChatSearch.query("@机器人\u2005#搜索 杭州天气"))
        assertEquals("杭州天气", AiChatSearch.query("请在网上查询杭州天气"))
    }

    @Test fun realHttpFunctionLoopSendsIdsAndAccountsForEveryRound() {
        val requests = mutableListOf<JSONObject>()
        val responses = listOf(
            "200 OK" to JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", JSONObject.NULL).put("tool_calls", JSONArray(call())))))
                .put("usage", JSONObject().put("prompt_tokens", 10).put("completion_tokens", 2).put("prompt_cache_hit_tokens", 5)).toString(),
            "200 OK" to """{"choices":[{"message":{"content":"小明上次说周五见。"}}],"usage":{"prompt_tokens":15,"completion_tokens":5,"prompt_cache_hit_tokens":10}}"""
        )
        val account = UUID.randomUUID().toString()
        val memory = AiChatMemory.get(context)
        var executed = 0
        serve(responses, { requests += JSONObject(it) }) { base ->
            val cfg = config(base)
            val answer = AiChatToolLoop.run(listOf(AiInput("system", "固定"), AiInput("user", "上次说什么")), definitions,
                { messages, tools, choice, external -> AiChatClient.complete(cfg, messages, 512, tools = tools, toolChoice = choice, externalSources = external) {
                    memory.recordUsage(account, cfg, AiPurpose.CHAT, System.currentTimeMillis(), it)
                } }, { name, _ -> assertEquals("search_chat_history", name); executed++; "周五见。" }, { "" })
            assertEquals("小明上次说周五见。", answer.text)
        }
        assertEquals(1, executed)
        val second = requests[1].getJSONArray("messages")
        assertEquals("assistant", second.getJSONObject(2).getString("role"))
        assertEquals("call_1", second.getJSONObject(3).getString("tool_call_id"))
        assertEquals("tool", second.getJSONObject(3).getString("role"))
        assertEquals(25L, memory.usage(account).sumOf { it.usage?.input ?: 0 })
        assertEquals(7L, memory.usage(account).sumOf { it.usage?.output ?: 0 })
        assertEquals(15L, memory.usage(account).sumOf { it.usage?.cached ?: 0 })
    }

    @Test fun toolParameterRejectionRetriesOnceWithoutToolsAndUsesLocalEvidence() {
        val captured = mutableListOf<JSONObject>()
        var executed = false
        serve(listOf("400 Bad Request" to """{"error":{"message":"unknown parameter tools"}}""",
            "200 OK" to """{"choices":[{"message":{"content":"历史中约定了周五。"}}]}"""), { captured += JSONObject(it) }) { base ->
            val answer = AiChatToolLoop.run(listOf(AiInput("user", "旧约定")), definitions,
                { messages, tools, choice, _ -> AiChatClient.complete(config(base), messages, 512, tools = tools, toolChoice = choice) },
                { _, _ -> executed = true; "" }, { "本地旧约定：周五" })
            assertTrue(answer.text.contains("周五"))
        }
        assertFalse(executed)
        assertTrue(captured[0].has("tools")); assertFalse(captured[1].has("tools"))
        assertTrue(captured[1].getJSONArray("messages").toString().contains("本地旧约定"))
        assertFalse(AiChatClient.toolsRejected(401, "tools forbidden"))
        assertFalse(AiChatClient.toolsRejected(500, "tools failure"))
        assertFalse(AiChatClient.toolsRejected(400, "invalid model"))
    }

    @Test fun fallbackAfterAnActionNeverReplaysItAndStripsUnsupportedProtocolMessages() {
        var requests = 0; var executions = 0
        val answer = AiChatToolLoop.run(listOf(AiInput("user", "动作")), definitions, { messages, tools, _, _ ->
            when (++requests) {
                1 -> AiCompletion("", usage, toolCalls = call())
                2 -> throw AiRequestException("unsupported tool messages", toolsRejected = true)
                else -> {
                    assertTrue(tools.isEmpty()); assertTrue(messages.none { it.role == "tool" || it.toolCalls.isNotBlank() })
                    assertTrue(messages.any { it.content.toString().contains("已完成") })
                    AiCompletion("好", usage)
                }
            }
        }, { _, _ -> executions++; "已完成" }, { "" })
        assertEquals("好", answer.text); assertEquals(1, executions); assertEquals(3, requests)
    }

    @Test fun invalidArgumentsAreReturnedAsToolErrorsAndRoundsAreBounded() {
        var executed = 0; var requests = 0
        AiChatToolLoop.run(listOf(AiInput("user", "问题")), definitions, { messages, _, _, _ ->
            if (++requests == 1) AiCompletion("", usage, toolCalls = call(args = "bad json"))
            else { assertTrue(messages.last().content.toString().contains("error")); AiCompletion("请提供明确条件", usage) }
        }, { _, _ -> executed++; "" }, { "" })
        assertEquals(0, executed)
        requests = 0
        val failure = runCatching {
            AiChatToolLoop.run(listOf(AiInput("user", "问题")), definitions, { _, _, choice, _ ->
                requests++; if (requests == 5) assertEquals("none", choice)
                AiCompletion("", usage, toolCalls = call(id = "call_$requests"))
            }, { _, _ -> "结果" }, { "" })
        }.exceptionOrNull()
        assertTrue(failure!!.message!!.contains("上限")); assertEquals(5, requests)
        val emptyCalls = AiChatClient.parseResponse(AiChatConfig(model = "relay"), JSONObject("""{"choices":[{"message":{"content":"直接回答","tool_calls":[]}}]}"""))
        assertEquals("", emptyCalls.toolCalls)
        var emptyLoopCount = 0
        assertEquals("直接回答", AiChatToolLoop.run(listOf(AiInput("user", "你好")), definitions,
            { _, _, _, _ -> emptyLoopCount++; AiCompletion("直接回答", usage, toolCalls = "[]") }, { _, _ -> "" }, { "" }).text)
        assertEquals(1, emptyLoopCount)
    }

    @Test fun groupIdentityAndQuoteBodiesAreReadableWithoutChangingParticipantKeys() {
        assertEquals("小明（账号主人本人、群主）", AiChatIdentity.render("小明", true, 2))
        assertEquals("小红（管理员）", AiChatIdentity.render("小红", false, 1))
        val memory = AiChatMemory.get(context)
        val message = WeChatMessage.fromTransient(room, "wxid_alice", "你好", 1000, false, 1, 1, "", "self")
        val input = AiChatHistory.recent(listOf(message), "self", memory, 1000).single()
        assertTrue(input.content.toString().contains("wxid_alice"))
        assertTrue(input.content.toString().endsWith("：你好"))
        assertEquals(AiChatHistory.participant("wxid_alice"), input.name)
        assertTrue(AiChatTools.matchesMember("明", "wxid_1", "明哥", "小明", "老同学"))
        assertTrue(AiChatTools.matchesMember("同学", "wxid_1", "明哥", "小明", "老同学"))
        assertFalse(AiChatTools.matchesMember("红", "wxid_1", "明哥", "小明", "老同学"))
    }

    class NativeDb(val db: SQLiteDatabase) { fun query(sql: String, args: Array<String>?): Cursor = db.rawQuery(sql, args) }
    private fun store(db: SQLiteDatabase): WeChatMessageStoreApi {
        val finder = h.Hchat.dexkit.DexFinder(null, javaClass.classLoader, null)
        finder.coreStorageGetter = NativeDb::class.java.getDeclaredMethod("query", String::class.java, Array<String>::class.java)
        finder.sqliteDbWrapperClass = NativeDb::class.java
        val api = WeChatDatabaseApi(finder) {}
        WeChatDatabaseApi::class.java.getDeclaredField("dbWrapper").apply { isAccessible = true }.set(api, NativeDb(db))
        WeChatDatabaseApi::class.java.getDeclaredField("queryMethod").apply { isAccessible = true }.set(api,
            NativeDb::class.java.getDeclaredMethod("query", String::class.java, Array<String>::class.java))
        @Suppress("UNCHECKED_CAST")
        val cache = WeChatDatabaseApi::class.java.getDeclaredField("messageTableCache").apply { isAccessible = true }.get(api) as MutableMap<String, String>
        cache[room] = "message"
        return WeChatMessageStoreApi(api) {}
    }

    @Test fun historyToolsQueryScopedDatabaseWithTimeSenderKeywordQuotesAndCachedMedia() {
        SQLiteDatabase.create(null).use { sqlite ->
            sqlite.execSQL("CREATE TABLE message(msgId INTEGER,msgSvrId INTEGER,type INTEGER,status INTEGER,isSend INTEGER,createTime INTEGER,talker TEXT,content TEXT,imgPath TEXT,reserved TEXT,transContent TEXT,flag INTEGER,lvbuffer BLOB)")
            val now = 1_800_000_000_000L
            fun insert(id: Long, sender: String, text: String, chat: String = room, sent: Boolean = false, type: Int = 1) {
                sqlite.execSQL("INSERT INTO message(msgId,msgSvrId,type,status,isSend,createTime,talker,content) VALUES(?,?,?,0,?,?,?,?)",
                    arrayOf<Any>(id, id + 100, type, if (sent) 1 else 0, now + id * 1000, chat, if (sent) text else "$sender:\n$text"))
            }
            insert(1, "alice", "周五见")
            insert(2, "bob", "周五见", "other@chatroom")
            insert(3, "alice", "<msg><img/></msg>", type = 3)
            insert(4, "bob", "周五不行")
            insert(5, "self", "周五可以", sent = true)
            insert(6, "bob", "<msg><appmsg><type>57</type><title>周五确认</title><refermsg><svrid>101</svrid><chatusr>alice</chatusr><content>周五见</content></refermsg></appmsg></msg>", type = 49)
            val store = store(sqlite)
            val memory = AiChatMemory.get(context)
            val self = UUID.randomUUID().toString()
            memory.saveMedia(self, room, 3, "照片显示周五聚会的菜单")
            val matches = memory.matchingMedia(self, room, "周五")
            val rows = store.searchChatMessages(room, "周五", listOf("alice"), self, now, now + 10_000, 0, 0, matches, 20)
            assertEquals(listOf(3L, 1L), rows.map { it.msgId })
            assertEquals(listOf(1L), store.searchChatMessages(room, "周五", listOf("alice"), self, now, now + 10_000, now + 3000, 3, matches, 20).map { it.msgId })
            val tools = AiChatTools(context, self, room, AiChatSettings(context), memory, { true }, store)
            val result = JSONObject(tools.search(JSONObject().put("keyword", "周五").put("start_time", now.toString()).put("end_time", (now + 10_000).toString()).put("limit", 2)))
            assertTrue(result.getBoolean("has_more"))
            val records = result.getJSONArray("records")
            assertEquals("6", records.getJSONObject(0).getString("message_id"))
            assertTrue(records.getJSONObject(0).getString("text").contains("周五确认"))
            assertTrue(records.getJSONObject(0).has("speaker")); assertTrue(records.getJSONObject(0).has("time"))
            val around = JSONArray(tools.around(JSONObject().put("message_id", "3").put("count", 1)))
            assertEquals(listOf("1", "3", "4"), (0 until around.length()).map { around.getJSONObject(it).getString("message_id") })
            assertTrue(runCatching { tools.around(JSONObject().put("message_id", "2")) }.isFailure)
            assertEquals(1_800_000_000_000L, AiChatTools.timestamp("1800000000"))
            assertNotNull(AiChatTools.timestamp("2026-11-30 12:00:00"))
            val dayStart = AiChatTools.timestamp("2026-11-30")!!
            val dayEnd = AiChatTools.timestamp("2026-11-30", endOfDay = true)!!
            assertEquals(86_400_000L - 1, dayEnd - dayStart)
            assertTrue(runCatching { AiChatTools.timestamp("2026-99-30") }.isFailure)
        }
    }

    private fun quote(id: Long, server: Long, time: Long, target: Long, sent: Boolean = true) = WeChatMessage(
        id, server, 49, 0, if (sent) 1 else 0, time, room,
        "<msg><appmsg><title>继续说</title><type>57</type><refermsg><type>1</type><svrid>$target</svrid><fromusr>$room</fromusr><chatusr>self</chatusr><content>旧消息</content></refermsg></appmsg></msg>", "", "", "", 0, "", "self")

    @Test fun outgoingSelfQuoteRequiresRealOwnedSourceAndNeverAcceptsTailOrPrivateOrDisabled() {
        val source = WeChatMessage(1, 101, 1, 0, 1, 1000, room, "手动或 AI 历史回复", "", "", "", 0, "", "self")
        val message = quote(2, 0, 2000, 101)
        val target = AiChatTarget(room)
        assertTrue(AiChatMessageGate.outgoingEligible(message, target, "self", source, false))
        assertFalse(AiChatMessageGate.outgoingEligible(message, target.copy(quoteMe = false), "self", source, false))
        assertFalse(AiChatMessageGate.outgoingEligible(message, target, "self", null, false))
        assertFalse(AiChatMessageGate.outgoingEligible(message, target, "self", source, true))
        assertFalse(AiChatMessageGate.outgoingEligible(quote(2, 0, 2000, 0), target, "self", source, false))
        val private = WeChatMessage.fromTransient("friend", "self", message.content, 2000, true, 49, 2, "", "self")
        assertFalse(AiChatMessageGate.outgoingEligible(private, target, "self", source, false))
        val tail = ChatQuoteTailXml.build(room, "self", "AI回答", "我", "AI小尾巴")!!
        val generated = WeChatMessage(9, 999, 49, 0, 1, 3000, room, tail, "", "", "", 0, "", "self")
        assertFalse(AiChatMessageGate.outgoingEligible(generated, target, "self", source, true))
    }

    @Test fun outgoingInsertUpdateAndChangedIdsSharePersistedClaimAcrossReopen() {
        val account = UUID.randomUUID().toString()
        val now = 1_800_000_000_000L
        val memory = AiChatMemory.get(context)
        val inserted = quote(12, 0, now, 101)
        assertTrue(AiChatMessageGate.fresh(inserted, now, now + 1000))
        assertFalse(AiChatMessageGate.fresh(inserted, now + 300_000, now + 300_000))
        assertFalse(AiChatMessageGate.fresh(inserted, now - 100_000, now - 20_000))
        assertTrue(memory.claimTrigger(account, inserted, now))
        assertFalse(memory.claimTrigger(account, quote(12, 222, now, 101), now + 1000))
        assertFalse(memory.claimTrigger(account, quote(0, 222, now + 1000, 101), now + 2000))
        memory.close()
        assertFalse(AiChatMemory.get(context).claimTrigger(account, quote(99, 0, now, 101), now + 3000))
        assertTrue(AiChatMemory.get(context).claimTrigger("other-account", inserted, now + 3000))
        assertTrue(memory.claimTrigger(account, quote(13, 333, now + 30_000, 101), now + 30_000))
    }

    @Test fun completedMediaOnlyActionStopsBeforeAnotherPaidModelRequest() {
        var requests = 0; var submitted = false
        val result = AiChatToolLoop.run(listOf(AiInput("user", "给我一张猫图")), definitions,
            { _, _, _, _ -> requests++; AiCompletion("", usage, toolCalls = call(name = "api_cat")) },
            { name, _ -> assertEquals("api_cat", name); submitted = true; "{\"media_submitted\":true}" }, { "" },
            stop = { submitted })
        assertTrue(submitted); assertEquals(1, requests); assertEquals("", result.text)
    }

    @Test fun fingerprintsIncludeGroupSenderButBridgeServerAndLocalIdsForTheSameMessage() {
        fun message(sender: String, id: Long, svr: Long) = WeChatMessage(id, svr, 1, 0, 0, 1_800_000_000_123,
            room, "$sender:\n你好", "", "", "", 0, "", "self")
        val pb = message("alice", 0, 777)
        val db = message("alice", 333, 777)
        val bob = message("bob", 334, 778)
        assertEquals(AiChatMessageGate.identities(pb).last(), AiChatMessageGate.identities(db).last())
        assertNotEquals(AiChatMessageGate.identities(pb).last(), AiChatMessageGate.identities(bob).last())
    }

    @Test fun quoteDisplayNameFallbackIsReadableAndZeroIdTailDoesNotLoop() {
        val xml = "<msg><appmsg><title>继续</title><type>57</type><refermsg><type>1</type><svrid>101</svrid>" +
            "<fromusr>$room</fromusr><chatusr>wxid_alice</chatusr><displayname>小明</displayname><content>周五见</content></refermsg></appmsg></msg>"
        val message = WeChatMessage.fromTransient(room, "bob", xml, 1000, false, 49, 1002, "", "self")
        val plain = AiChatHistory.plain(message)
        assertTrue(plain.contains("小明")); assertFalse(plain.contains("wxid_alice")); assertTrue(plain.contains("周五见"))
    }

    @Test fun officialSearchEvidenceSurvivesAnInterleavedLocalFunctionRound() {
        var requests = 0
        AiChatToolLoop.run(listOf(AiInput("user", "查实时并核对旧聊天")), definitions, { _, _, _, external ->
            if (++requests == 1) AiCompletion("", usage, webSucceeded = true, toolCalls = call())
            else { assertTrue(external); AiCompletion("查到了，和上次约定一致。", usage, webSucceeded = external) }
        }, { _, _ -> "旧聊天记录" }, { "" })
        assertEquals(2, requests)
    }

    private fun serve(responses: List<Pair<String, String>>, capture: (String) -> Unit = {}, block: (String) -> Unit) {
        ServerSocket(0).use { server ->
            server.soTimeout = 6000
            val errors = mutableListOf<Throwable>()
            val worker = thread(isDaemon = true) {
                try { responses.forEach { (status, response) ->
                    server.accept().use { socket ->
                        socket.soTimeout = 6000
                        val stream = socket.getInputStream(); val head = ByteArrayOutputStream()
                        while (!head.toString("ISO-8859-1").endsWith("\r\n\r\n")) { val c = stream.read(); if (c < 0) error("request ended"); head.write(c) }
                        val size = head.toString("ISO-8859-1").lineSequence().firstOrNull { it.startsWith("Content-Length:", true) }?.substringAfter(':')?.trim()?.toInt() ?: 0
                        capture(String(stream.readNBytes(size), Charsets.UTF_8))
                        val data = response.toByteArray()
                        socket.getOutputStream().write("HTTP/1.1 $status\r\nContent-Length: ${data.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        socket.getOutputStream().write(data)
                    }
                } } catch (e: Throwable) { errors += e }
            }
            block("http://127.0.0.1:${server.localPort}")
            worker.join(7000)
            assertFalse(worker.isAlive); assertTrue(errors.toString(), errors.isEmpty())
        }
    }
}
