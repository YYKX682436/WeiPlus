package h.Hchat.ui.miuix

import android.content.Context
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import h.Hchat.hooks.items.aichat.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior

@Composable
internal fun AiApiActionsPage(context: Context, settings: AiChatSettings, onBack: () -> Unit) {
    var actions by remember { mutableStateOf(settings.actions()) }
    var draft by remember { mutableStateOf<AiApiAction?>(null) }
    var status by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var cooldown by remember { mutableStateOf("8") }
    var query by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val scroll = MiuixScrollBehavior()
    fun edit(action: AiApiAction) { draft = action; cooldown = action.cooldown.toString(); status = ""; query = "" }
    fun save(values: List<AiApiAction>) { actions = values; settings.saveActions(values) }
    PageScaffold(if (draft == null) "自定义 API 动作" else "编辑 API 动作", "自定义 API 动作", scroll,
        onBack = { if (draft != null) draft = null else onBack() }, showBackIcon = false) { padding ->
        LazyColumn(Modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection), contentPadding = PaddingValues(
            top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 16.dp)) {
            val value = draft
            if (value == null) {
                item { SettingsSectionTitle("动作") }
                item { SettingsCard { InfoRow("生效范围", "仅已启用 AI 聊天的会话，沿用原触发规则。关键词直出可省去模型请求。最多 32 条动作。") } }
                actions.forEach { action -> item(key = action.id) { SettingsCard(modifier = Modifier.padding(bottom = 8.dp)) {
                    SwitchRow(action.enabled, action.name, action.description) { enabled -> save(actions.map { if (it.id == action.id) it.copy(enabled = enabled) else it }) }
                    InsetDivider(); ActionRow("编辑", action.resultType.label) { edit(action) }
                } } }
                if (actions.size < 32) item { SettingsCard { AddActionRow("新增动作") { edit(AiApiAction()) } } }
            } else {
                item { SettingsSectionTitle("动作设置") }
                item { SettingsCard {
                    SwitchRow(value.enabled, "启用动作", "") { draft = value.copy(enabled = it) }
                    InputRow("名称", "例如 随机猫图", value.name) { draft = value.copy(name = it) }
                    InputRow("用途说明", "告诉 AI 什么时候使用此动作", value.description, minLines = 2) { draft = value.copy(description = it) }
                    InputRow("触发关键词 / 指令", "多个用逗号分隔，完整匹配", value.keywords) { draft = value.copy(keywords = it) }
                    SwitchRow(value.direct, "允许关键词直出", "命中后直接请求 API；同时向 AI 注册语义调用能力") { draft = value.copy(direct = it) }
                    InputRow("单群冷却秒数", "0 表示不冷却，仍限制同一会话并发", cooldown) {
                        cooldown = it
                        it.toIntOrNull()?.takeIf { n -> n in 0..86400 }?.let { n -> draft = value.copy(cooldown = n) }
                    }
                    SwitchRow(value.mediaOnly, "媒体成功后仅发送媒体", "关闭时允许附带 AI 话术；文字结果直接回复") { draft = value.copy(mediaOnly = it) }
                } }
                item { SettingsSectionTitle("请求") }
                item { SettingsCard {
                    InputRow("URL", "支持 {query}，自动编码为请求参数", value.url) { draft = value.copy(url = it.trim()) }
                    listOf("GET", "POST").forEach { method -> ContentActionRow("${if (value.method == method) "●" else "○"} $method") { draft = value.copy(method = method) } }
                    InputRow("请求头", "可选 JSON 对象，例如 {\"Accept\":\"application/json\"}", value.headers, minLines = 2) { draft = value.copy(headers = it) }
                    if (value.method == "POST") InputRow("Body", "简单 JSON / 文本，{query} 替换为 JSON 转义后的查询文字", value.body, minLines = 3) { draft = value.copy(body = it) }
                } }
                item { SettingsSectionTitle("返回处理") }
                item { SettingsCard {
                    AiActionResultType.entries.forEach { type -> ContentActionRow("${if (value.resultType == type) "●" else "○"} ${type.label}") {
                        draft = value.copy(resultType = type, field = if (type == AiActionResultType.TEXT) "" else "data.url")
                    } }
                    if (value.resultType in setOf(AiActionResultType.JSON_MEDIA, AiActionResultType.TEXT)) {
                        InputRow("JSON 字段路径", if (value.resultType == AiActionResultType.TEXT) "留空直接回复完整 JSON / 纯文本" else "例如 data.url 或 data.0.url", value.field) { draft = value.copy(field = it.trim()) }
                    }
                    if (value.resultType == AiActionResultType.JSON_MEDIA) SwitchRow(value.video, "链接指向视频", "关闭时按图片下载和校验") { draft = value.copy(video = it) }
                    InfoRow("请求限制", "支持 HTTP 重定向；请求最多 60 秒，文本最多 1 MB，单个媒体最多 50 MB。媒体提交后保留缓存供微信异步处理。")
                } }
                item { SettingsSectionTitle("测试与保存") }
                item { SettingsCard {
                    InputRow("测试查询文字", "可选，替换 {query}", query) { query = it }
                    ActionRow("测试请求", if (testing) "正在测试" else "实际请求此 API，校验返回内容") {
                        if (!testing) {
                            testing = true; status = "正在测试"
                            val snapshot = value; val testQuery = query
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val response = AiChatActions.fetch(context, snapshot, testQuery)
                                        try { if (response.file != null) "返回媒体有效，${response.file.length()} 字节；未提交到会话" else "返回文字：${response.text.take(180)}" }
                                        finally { response.file?.delete() }
                                    }.getOrElse { if (it is AiRequestException) it.message.orEmpty() else "请求或返回内容无效" }
                                }
                                if (draft?.id == snapshot.id) status = result
                                testing = false
                            }
                        }
                    }
                    if (status.isNotBlank()) InfoRow("状态", status)
                    ContentActionRow("保存动作", emphasis = ContentActionEmphasis.PRIMARY) {
                        val error = runCatching {
                            require(cooldown.toIntOrNull() == value.cooldown) { "请填写有效冷却秒数" }
                            AiChatActions.validate(value)
                        }.exceptionOrNull()
                        if (error != null) status = if (error is AiRequestException || error is IllegalArgumentException) error.message.orEmpty() else "配置格式无效"
                        else { save(actions.filterNot { it.id == value.id } + value); draft = null }
                    }
                    if (actions.any { it.id == value.id }) ContentActionRow("删除动作", emphasis = ContentActionEmphasis.DANGER) { confirmDelete = true }
                } }
            }
        }
    }
    BatchDeleteConfirmDialog(show = confirmDelete, message = "将删除该 API 动作。", labels = listOf(draft?.name.orEmpty()),
        onDismiss = { confirmDelete = false }, onConfirm = { save(actions.filterNot { it.id == draft?.id }); confirmDelete = false; draft = null })
}
