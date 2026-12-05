package h.Hchat.hooks.items.aichat

import android.content.Context
import android.graphics.Bitmap
import h.Hchat.preferences.HchatStorage
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AiChatActionsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private fun action() = AiApiAction(name = "猫图", description = "用户请求猫图时使用", url = "https://example.org/cat",
        keywords = "猫图,#猫", direct = true)

    @Test fun settingsRoundtripAllFieldsAndExactKeywordsAndEditsTakeEffect() {
        val settings = AiChatSettings(context)
        settings.prefs.edit().remove(AiChatSettings.KEY_ACTIONS).commit()
        val original = action().copy(method = "POST", headers = "{\"X-Key\":\"secret\"}", body = "{\"q\":\"{query}\"}",
            resultType = AiActionResultType.JSON_MEDIA, field = "data.items.0.url", video = true, cooldown = 0, mediaOnly = false)
        settings.saveActions(listOf(original))
        assertEquals(original, AiChatSettings(context).actions().single())
        assertTrue(original.matches("猫图")); assertTrue(original.matches(" #猫 "))
        assertFalse(original.matches("来一张猫图")); assertFalse(original.matches("#猫咪"))
        settings.saveActions(listOf(original.copy(enabled = false)))
        assertFalse(AiChatSettings(context).actions().single().matches("猫图"))
        settings.saveActions(emptyList()); assertTrue(AiChatSettings(context).actions().isEmpty())
    }

    @Test fun jsonFieldsSupportNestedArraysTextAndRejectMissingNullOrMalformedValues() {
        val json = """{"data":{"items":[{"url":"https://cdn.example/cat.jpg"}]},"reply":"你好"}"""
        assertEquals("https://cdn.example/cat.jpg", AiChatActions.extract(json, "data.items.0.url"))
        assertEquals("你好", AiChatActions.extract(json, "reply"))
        assertEquals("plain text", AiChatActions.extract(" plain text ", ""))
        for ((body, path) in listOf("{}" to "data.url", "{\"data\":null}" to "data", json to "data.items.7.url", "not-json" to "data.url"))
            assertTrue(runCatching { AiChatActions.extract(body, path) }.isFailure)
        assertTrue(runCatching { AiChatActions.validate(action().copy(url = "file:///etc/passwd")) }.isFailure)
        assertTrue(runCatching { AiChatActions.validate(action().copy(url = "https://user:secret@example.org")) }.isFailure)
        assertTrue(runCatching { AiChatActions.validate(action().copy(cooldown = -1)) }.isFailure)
    }

    @Test fun cooldownIsAtomicPerChatEvenWhenZeroAndIndependentBetweenChatsAndActions() {
        val gate = AiActionGate(); val action = action().copy(cooldown = 0)
        assertTrue(gate.enter("self/room", action, 1000))
        assertFalse(gate.enter("self/room", action, 1000))
        assertFalse(gate.enter("self/room", action.copy(id = "other"), 1000))
        assertTrue(gate.enter("self/other-room", action, 1000))
        gate.leave("self/room")
        assertTrue(gate.enter("self/room", action, 1000))
        gate.leave("self/room")
        val cooled = action.copy(cooldown = 8)
        assertFalse(gate.enter("self/room", cooled, 8999))
        assertTrue(gate.enter("self/room", cooled, 9000))
        gate.leave("self/room")
        val ready = CountDownLatch(2); val start = CountDownLatch(1); val done = CountDownLatch(2); val winners = AtomicInteger()
        repeat(2) { thread {
            ready.countDown(); start.await()
            if (gate.enter("race/room", action, 1000)) winners.incrementAndGet()
            done.countDown()
        } }
        assertTrue(ready.await(2, TimeUnit.SECONDS)); start.countDown(); assertTrue(done.await(2, TimeUnit.SECONDS))
        assertEquals(1, winners.get())
    }

    @Test fun responseLimitsApplyToUnknownLengthStreamsAndEmptyBodies() {
        val output = ByteArrayOutputStream()
        assertTrue(runCatching { AiChatActions.copyLimited(ByteArrayInputStream(ByteArray(12)), output, 10) }.isFailure)
        assertTrue(runCatching { AiChatActions.copyLimited(ByteArrayInputStream(byteArrayOf()), output, 10) }.isFailure)
        output.reset()
        AiChatActions.copyLimited(ByteArrayInputStream(byteArrayOf(1, 2, 3)), output, 3)
        assertArrayEquals(byteArrayOf(1, 2, 3), output.toByteArray())
        assertTrue(AiChatActions.http.followRedirects); assertFalse(AiChatClient.http.followRedirects)
    }

    @Test fun postRequestEncodesQueryAndParsesTextWithoutAnyModelRequest() {
        var captured = ""
        server(listOf(Response(body = """{"data":{"reply":"今天周五"}}""".toByteArray())), { captured = it }) { base ->
            val cfg = action().copy(url = "$base/action?q={query}", method = "POST", body = "{\"query\":\"{query}\"}",
                resultType = AiActionResultType.TEXT, field = "data.reply")
            val result = AiChatActions.fetch(context, cfg, "hello \"cat\"\n世界")
            assertEquals("今天周五", result.text); assertNull(result.file)
        }
        assertTrue(captured.startsWith("POST /action?q=hello+%22cat%22%0A%E4%B8%96%E7%95%8C"))
        assertEquals("hello \"cat\"\n世界", JSONObject(captured.substringAfter("\r\n\r\n")).getString("query"))
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun redirectsAndJsonMediaDownloadValidateImageAndDoNotForwardApiCredentials() {
        val image = ByteArrayOutputStream()
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, image); bitmap.recycle()
        val captured = mutableListOf<String>()
        server(listOf(Response(body = image.toByteArray())), { captured += it }) { mediaBase ->
            server(listOf(Response(status = "302 Found", headers = "Location: /resolved\r\n"),
                Response(body = "{\"data\":{\"url\":\"$mediaBase/cat.png\"}}".toByteArray()))) { apiBase ->
                val result = AiChatActions.fetch(context, action().copy(url = "$apiBase/action", headers = "{\"Authorization\":\"Bearer api-secret\"}", resultType = AiActionResultType.JSON_MEDIA))
                try {
                    val file = checkNotNull(result.file)
                    assertTrue(file.isFile); assertTrue(file.length() > 0); assertFalse(result.video)
                    assertEquals(File(context.cacheDir, "Hchat_ai_actions"), file.parentFile)
                } finally { result.file?.delete() }
            }
        }
        assertFalse(captured.single().contains("api-secret"))
        server(listOf(Response(body = "not an image".toByteArray()))) { base ->
            assertTrue(runCatching { AiChatActions.fetch(context, action().copy(url = base)) }.isFailure)
        }
    }

    @Test fun acceptedMediaCacheSurvivesImmediateCleanupAndOldOwnedFilesExpire() {
        val dir = File(context.cacheDir, "Hchat_ai_actions").apply { mkdirs() }
        val now = System.currentTimeMillis()
        val old = File(dir, "action_old.img").apply { writeText("old"); setLastModified(now - AiChatActions.TTL - 1) }
        val fresh = File(dir, "action_fresh.img").apply { writeText("in async use"); setLastModified(now) }
        val unrelated = File(dir, "keep-user-file").apply { writeText("keep"); setLastModified(now - AiChatActions.TTL - 1) }
        try {
            AiChatActions.cleanup(context, now)
            assertFalse(old.exists()); assertTrue(fresh.exists()); assertTrue(unrelated.exists())
            AiChatActions.cleanup(context, now + AiChatActions.TTL + 1)
            assertFalse(fresh.exists()); assertTrue(unrelated.exists())
        } finally { old.delete(); fresh.delete(); unrelated.delete() }
    }

    private data class Response(val status: String = "200 OK", val headers: String = "", val body: ByteArray = byteArrayOf())
    private fun server(responses: List<Response>, capture: (String) -> Unit = {}, block: (String) -> Unit) {
        ServerSocket(0).use { server ->
            server.soTimeout = 6000
            val failures = mutableListOf<Throwable>()
            val worker = thread(isDaemon = true) {
                try { for (response in responses) server.accept().use { socket ->
                    socket.soTimeout = 6000
                    val input = socket.getInputStream(); val head = ByteArrayOutputStream()
                    while (!head.toString("ISO-8859-1").endsWith("\r\n\r\n")) { val c = input.read(); if (c < 0) error("closed"); head.write(c) }
                    val headers = head.toString("ISO-8859-1")
                    val length = headers.lineSequence().firstOrNull { it.startsWith("Content-Length:", true) }?.substringAfter(':')?.trim()?.toInt() ?: 0
                    capture(headers + String(input.readNBytes(length), Charsets.UTF_8))
                    socket.getOutputStream().write("HTTP/1.1 ${response.status}\r\n${response.headers}Content-Length: ${response.body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    socket.getOutputStream().write(response.body)
                } } catch (e: Throwable) { failures += e }
            }
            block("http://127.0.0.1:${server.localPort}")
            worker.join(7000)
            assertFalse(worker.isAlive); assertTrue(failures.toString(), failures.isEmpty())
        }
    }
}
