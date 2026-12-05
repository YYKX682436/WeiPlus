package h.Hchat.hooks.items.aichat

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import h.Hchat.hooks.api.core.WeChatApis
import h.Hchat.hooks.api.media.WeChatChatImageSender
import h.Hchat.hooks.api.media.WeChatModernVideoSender
import h.Hchat.hooks.core.FeatureContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

internal enum class AiActionResultType(val label: String) {
    IMAGE("直接返回图片"), VIDEO("直接返回视频"), JSON_MEDIA("JSON 提取媒体链接"), TEXT("JSON / 纯文本回复")
}
internal data class AiApiAction(
    val id: String = UUID.randomUUID().toString(), val name: String = "", val enabled: Boolean = true,
    val keywords: String = "", val description: String = "", val url: String = "", val method: String = "GET",
    val headers: String = "", val body: String = "", val resultType: AiActionResultType = AiActionResultType.IMAGE,
    val field: String = "data.url", val video: Boolean = false, val cooldown: Int = 8,
    val mediaOnly: Boolean = true, val direct: Boolean = false
) {
    val toolName: String get() = "api_" + id.replace(Regex("[^A-Za-z0-9_]"), "_").take(56)
    fun matches(text: String): Boolean = direct && enabled && keywords.split(',', '，').map(String::trim)
        .any { it.isNotEmpty() && it.equals(text.trim(), true) }
    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("enabled", enabled)
        .put("keywords", keywords).put("description", description).put("url", url).put("method", method)
        .put("headers", headers).put("body", body).put("type", resultType.name).put("field", field)
        .put("video", video).put("cooldown", cooldown).put("mediaOnly", mediaOnly).put("direct", direct)
    companion object {
        fun decode(raw: String): List<AiApiAction> {
            val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
            return (0 until array.length()).mapNotNull { i -> runCatching {
                val o = array.getJSONObject(i)
                AiApiAction(o.getString("id"), o.optString("name"), o.optBoolean("enabled", true),
                    o.optString("keywords"), o.optString("description"), o.optString("url"), o.optString("method", "GET"),
                    o.optString("headers"), o.optString("body"), AiActionResultType.valueOf(o.getString("type")),
                    o.optString("field", "data.url"), o.optBoolean("video"), o.optInt("cooldown", 8).coerceIn(0, 86400),
                    o.optBoolean("mediaOnly", true), o.optBoolean("direct"))
            }.getOrNull() }.filter { it.id.isNotBlank() }.distinctBy { it.toolName }.take(32)
        }
    }
}

/** Atomic per-conversation concurrency plus per-action cooldown, even for zero-second cooldown. */
internal class AiActionGate {
    private val busy = HashSet<String>()
    private val last = LinkedHashMap<String, Long>()
    @Synchronized fun enter(chat: String, action: AiApiAction, now: Long): Boolean {
        val key = "$chat/${action.id}"
        val previous = last[key]
        if (chat in busy || (previous != null && now - previous < action.cooldown.toLong() * 1000)) return false
        busy += chat; last[key] = now
        while (last.size > 2048) last.remove(last.keys.first())
        return true
    }
    @Synchronized fun leave(chat: String) { busy -= chat }
}

internal data class AiActionResult(val text: String = "", val file: File? = null, val video: Boolean = false)

internal object AiChatActions {
    const val TTL = 6 * 60 * 60_000L
    private const val MAX_MEDIA = 50L * 1024 * 1024
    private const val MAX_TEXT = 1024L * 1024
    private const val MAX_CACHE = 256L * 1024 * 1024
    internal val http = OkHttpClient.Builder().followRedirects(true).followSslRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).build()
    private val gate = AiActionGate()
    private val quotaLock = Any()
    private var reservedBytes = 0L
    @Volatile private var feature = java.lang.ref.WeakReference<FeatureContext>(null)
    fun attach(context: FeatureContext?) { feature = java.lang.ref.WeakReference(context) }

    fun extract(text: String, path: String): String {
        if (path.isBlank()) return text.trim()
        var value: Any = JSONObject(text)
        for (part in path.split('.')) value = when (val current = value) {
            is JSONObject -> current.opt(part) ?: throw AiRequestException("返回 JSON 缺少配置字段")
            is JSONArray -> current.opt(part.toIntOrNull() ?: -1) ?: throw AiRequestException("返回 JSON 数组字段无效")
            else -> throw AiRequestException("返回 JSON 字段路径无效")
        }
        if (value == JSONObject.NULL) throw AiRequestException("返回 JSON 字段为空")
        return value.toString().trim().takeIf { it.isNotEmpty() } ?: throw AiRequestException("API 返回为空")
    }
    fun validate(action: AiApiAction) {
        if (action.name.isBlank() || action.description.isBlank()) throw AiRequestException("请填写动作名称和用途说明")
        checkUrl(action.url.replace("{query}", "test"))
        if (action.method !in setOf("GET", "POST")) throw AiRequestException("请求方法只支持 GET / POST")
        if (action.cooldown !in 0..86400) throw AiRequestException("冷却秒数应在 0–86400 之间")
        if (action.headers.isNotBlank()) {
            val headers = JSONObject(action.headers)
            headers.keys().forEach { key -> Request.Builder().url("https://example.com").header(key, headers.getString(key)) }
        }
        if (action.resultType == AiActionResultType.JSON_MEDIA && action.field.isBlank()) throw AiRequestException("请填写媒体链接字段")
    }
    private fun checkUrl(url: String) {
        val uri = runCatching { java.net.URI(url) }.getOrNull()
        if (uri?.scheme !in setOf("http", "https") || uri?.host.isNullOrBlank() || !uri?.userInfo.isNullOrBlank())
            throw AiRequestException("请填写有效的 HTTP / HTTPS 地址")
    }
    internal fun copyLimited(input: InputStream, output: java.io.OutputStream, limit: Long) {
        val buffer = ByteArray(16 * 1024)
        var size = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            size += read
            if (size > limit) throw AiRequestException("API 响应或媒体超过大小限制")
            output.write(buffer, 0, read)
        }
        if (size == 0L) throw AiRequestException("API 返回为空")
    }
    fun fetch(context: Context, action: AiApiAction, query: String = ""): AiActionResult {
        validate(action)
        val encoded = java.net.URLEncoder.encode(query.take(1000), "UTF-8")
        val builder = Request.Builder().url(action.url.replace("{query}", encoded))
        if (action.headers.isNotBlank()) JSONObject(action.headers).let { headers ->
            headers.keys().forEach { key -> builder.header(key, headers.getString(key)) }
        }
        if (action.method == "POST") builder.post(action.body.replace("{query}",
            JSONObject.quote(query.take(1000)).let { it.substring(1, it.length - 1) })
            .toRequestBody((builder.build().header("Content-Type") ?: "application/json; charset=utf-8").toMediaType()))
        return http.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw AiRequestException("自定义 API 请求失败（HTTP ${response.code}）")
            val body = response.body ?: throw AiRequestException("API 返回为空")
            when (action.resultType) {
                AiActionResultType.IMAGE, AiActionResultType.VIDEO -> save(context, body.byteStream(), body.contentLength(), action.resultType == AiActionResultType.VIDEO)
                else -> {
                    val output = java.io.ByteArrayOutputStream()
                    body.byteStream().use { copyLimited(it, output, MAX_TEXT) }
                    val text = output.toString("UTF-8")
                    if (action.resultType == AiActionResultType.TEXT) AiActionResult(text = extract(text, action.field).take(4000))
                    else {
                        val url = extract(text, action.field); checkUrl(url)
                        // Credentials belong to the configured API only, never to the returned media host.
                        http.newCall(Request.Builder().url(url).build()).execute().use { media ->
                            if (!media.isSuccessful) throw AiRequestException("媒体下载失败（HTTP ${media.code}）")
                            val data = media.body ?: throw AiRequestException("媒体为空")
                            save(context, data.byteStream(), data.contentLength(), action.video)
                        }
                    }
                }
            }
        }
    }
    private fun save(context: Context, stream: InputStream, length: Long, video: Boolean): AiActionResult {
        if (length > MAX_MEDIA) throw AiRequestException("媒体超过 50 MB")
        val dir = File(context.cacheDir, "Hchat_ai_actions").apply { mkdirs() }
        cleanup(context)
        synchronized(quotaLock) {
            if ((dir.listFiles()?.sumOf(File::length) ?: 0) + reservedBytes > MAX_CACHE - MAX_MEDIA)
                throw AiRequestException("媒体缓存暂满，请稍后再试")
            reservedBytes += MAX_MEDIA
        }
        var file: File? = null
        try {
            file = File.createTempFile("action_", if (video) ".mp4" else ".img", dir)
            file.outputStream().use { output -> stream.use { copyLimited(it, output, MAX_MEDIA) } }
            if (video) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.absolutePath)
                    if ((retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) <= 0 ||
                        (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0) <= 0)
                        throw AiRequestException("返回内容不是可发送的视频")
                } finally { retriever.release() }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw AiRequestException("返回内容不是可发送的图片")
            }
            return AiActionResult(file = file, video = video)
        } catch (e: Exception) { file?.delete(); throw e }
        finally { synchronized(quotaLock) { reservedBytes -= MAX_MEDIA } }
    }
    fun cleanup(context: Context, now: Long = System.currentTimeMillis()) {
        File(context.cacheDir, "Hchat_ai_actions").listFiles()?.filter {
            it.isFile && (it.name.startsWith("action_") || it.name.startsWith("video_thumb_")) && now - it.lastModified() >= TTL
        }?.forEach(File::delete)
    }
    fun run(context: Context, self: String, talker: String, action: AiApiAction, query: String,
            allowed: () -> Boolean): AiActionResult {
        if (!allowed()) throw AiRequestException("会话或动作已关闭")
        val chat = "$self/$talker"
        if (!gate.enter(chat, action, android.os.SystemClock.elapsedRealtime())) throw AiRequestException("该会话动作冷却中或请求正在执行")
        var result: AiActionResult? = null
        var enteredHost = false
        try {
            result = fetch(context, action, query)
            val file = result.file ?: return result
            if (!allowed()) throw AiRequestException("会话或动作已关闭，未发送")
            val media = WeChatApis.media() ?: throw AiRequestException("微信媒体发送能力不可用")
            val fc = feature.get()
            // Entering a host async send can have an uncertain result. Retain sources even on exceptions.
            enteredHost = true
            val submitted = if (result.video) {
                val videos = media.videos()
                if (videos.canSendSilently()) videos.send(talker, file.absolutePath)
                else fc != null && WeChatModernVideoSender(fc.dexBridgeHolder(), videos).send(talker, file.absolutePath)
            } else {
                val images = media.images()
                val native = fc?.let { WeChatChatImageSender.locate(images, it.dexFinder(), WeChatApis.version()?.versionCode() ?: 0) }
                if (native != null) native.prepare(talker, self, file.absolutePath, UUID.randomUUID().toString(), 0, null, null).invoke.call() != null
                else images.send(talker, file.absolutePath)
            }
            if (!submitted) throw AiRequestException("微信未确认媒体发送提交；不会自动重发")
            return result
        } finally {
            if (!enteredHost) result?.file?.delete()
            gate.leave(chat)
        }
    }
}
