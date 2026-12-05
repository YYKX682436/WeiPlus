package h.Hchat.ui.miuix

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import h.Hchat.hooks.items.homebackground.HomeBackgroundPicker
import h.Hchat.hooks.items.homebackground.HomeBackgroundStore
import h.Hchat.hooks.items.homebackground.ThemeImageStore
import h.Hchat.ui.FeatureSettingsProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

@Composable
internal fun HomeBackgroundMiuixPage(context: Context, provider: FeatureSettingsProvider, onBack: () -> Unit) {
    val app = context.applicationContext
    val prefs = remember(context) { HomeBackgroundStore.prefs(app) }
    val scope = rememberCoroutineScope()
    val scroll = MiuixScrollBehavior()
    var names by remember(prefs) { mutableStateOf(HomeBackgroundStore.images(prefs)) }
    var opacity by remember(prefs) { mutableIntStateOf(prefs.getInt(HomeBackgroundStore.OPACITY, HomeBackgroundStore.DEFAULT_OPACITY)) }
    var busy by remember { mutableStateOf(false) }
    val activity = context as? Activity
    val picker = remember(activity) { activity?.let(::HomeBackgroundPicker) }
    DisposableEffect(picker) { onDispose { picker?.close() } }

    fun report(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    fun save(action: () -> Unit) {
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
                names = HomeBackgroundStore.images(prefs)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                report("保存失败，请重新选择图片")
            } finally { busy = false }
        }
    }
    fun pick(tab: Int?) {
        if (busy) return
        if (picker == null) { report("当前页面无法打开相册"); return }
        busy = true
        runCatching {
            picker.launch { uri ->
                if (uri == null) busy = false else save { HomeBackgroundStore.import(app, tab, uri) }
            }
        }.onFailure { busy = false; report("无法打开图片选择器") }
    }
    fun manage(tab: Int) {
        val name = names[tab]
        if (tab == HomeBackgroundStore.chatIndex && activity != null) {
            val choices = buildList {
                add("从相册选择" to "设置所有聊天的背景")
                if (names.first().isNotEmpty()) add("使用「微信」页背景" to "使用当前会话列表的图片")
                if (name.isNotEmpty()) {
                    add("应用到全部" to "所有页面使用这张图片")
                    add("恢复默认" to "恢复微信聊天背景")
                }
            }
            VoiceForwardMiuixDialog.showChoices(activity, "聊天背景", "图片延伸至标题栏和状态栏", choices,
                onSelected = { choice ->
                    when (choices[choice].first) {
                        "从相册选择" -> pick(tab)
                        "应用到全部" -> save { HomeBackgroundStore.assign(app, null, name) }
                        "恢复默认" -> save { HomeBackgroundStore.assign(app, tab, "") }
                        else -> save { HomeBackgroundStore.assign(app, tab, names.first()) }
                    }
                }, onDismiss = {})
            return
        }
        if (name.isEmpty() || activity == null) { pick(tab); return }
        VoiceForwardMiuixDialog.showChoices(
            activity, HomeBackgroundStore.targets[tab], "页面背景",
            listOf("更换图片" to "从相册选择", "应用到全部" to "所有页面使用这张图片", "恢复默认" to "清除本页背景"),
            onSelected = { choice ->
                when (choice) {
                    0 -> pick(tab)
                    1 -> save { HomeBackgroundStore.assign(app, null, name) }
                    2 -> save { HomeBackgroundStore.assign(app, tab, "") }
                }
            }, onDismiss = {}
        )
    }

    PageScaffold(title = provider.title(), largeTitle = provider.title(), onBack = onBack,
        showBackIcon = false, scrollBehavior = scroll) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 16.dp)) {
            item {
                SettingsCard {
                    SwitchRow(prefs, HomeBackgroundStore.ENABLED, "自定义背景", "为首页、聊天及深层页面设置背景", false)
                    InsetDivider()
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text("背景不透明度 $opacity%", color = MiuixTheme.colorScheme.onSurface)
                        Slider(value = opacity.toFloat(), onValueChange = { opacity = it.roundToInt() },
                            modifier = Modifier.fillMaxWidth(), valueRange = 0f..100f,
                            onValueChangeFinished = { prefs.edit().putInt(HomeBackgroundStore.OPACITY, opacity).apply() })
                    }
                }
            }
            item { SettingsSectionTitle("标签页背景") }
            item {
                SettingsCard {
                    HomeBackgroundStore.tabs.forEachIndexed { tab, label ->
                        if (tab != 0) InsetDivider()
                        WallpaperRow(app, label, names[tab], if (names[tab].isEmpty()) "默认 · 选择图片" else "更换、应用到全部或清除", !busy) { manage(tab) }
                    }
                    InsetDivider()
                    ActionRow("一键应用到全部", if (busy) "正在处理图片" else "首页、聊天和本页列出的所有深层页面") { pick(null) }
                }
            }
            item { SettingsSectionTitle("聊天与深层页面") }
            item {
                SettingsCard {
                    WallpaperRow(app, "聊天背景", names[HomeBackgroundStore.chatIndex],
                        "覆盖消息区、标题栏及聊天输入栏", !busy) { manage(HomeBackgroundStore.chatIndex) }
                    for (tab in HomeBackgroundStore.momentsIndex..HomeBackgroundStore.targets.lastIndex) {
                        InsetDivider()
                        WallpaperRow(app, HomeBackgroundStore.targets[tab], names[tab], if (names[tab].isEmpty())
                            "默认 · 选择图片" else "更换、应用到全部或清除", !busy) { manage(tab) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun WallpaperRow(app: Context, label: String, name: String, summary: String, enabled: Boolean, store: ThemeImageStore = HomeBackgroundStore, onClick: () -> Unit) {
    val preview by produceState<Bitmap?>(null, store, name) {
        value = null
        if (name.isNotEmpty()) value = withContext(Dispatchers.IO) { store.read(app, name, thumbnail = true) }
    }
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = MiuixTheme.colorScheme.onSurface)
            Text(summary,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        preview?.let { Image(it.asImageBitmap(), "$label 预览",
            Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop) }
    }
}
