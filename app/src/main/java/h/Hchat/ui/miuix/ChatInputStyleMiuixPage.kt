package h.Hchat.ui.miuix

import android.app.Activity
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import h.Hchat.hooks.items.chatinputstyle.ChatInputStore
import h.Hchat.hooks.items.homebackground.HomeBackgroundPicker
import h.Hchat.hooks.items.homebackground.ThemeImageStore
import h.Hchat.ui.FeatureSettingsProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

@Composable
internal fun ChatInputStyleMiuixPage(context: Context, provider: FeatureSettingsProvider, onBack: () -> Unit) {
    val scroll = MiuixScrollBehavior()
    val prefs = remember(context) { ChatInputStore.prefs(context) }
    PageScaffold(title = provider.title(), largeTitle = provider.title(), onBack = onBack,
        showBackIcon = false, scrollBehavior = scroll) { padding ->
        LazyColumn(Modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 16.dp)) {
            item {
                SettingsCard {
                    SwitchRow(prefs, ChatInputStore.ENABLED, "聊天输入栏美化", "可单独设置长条背景和按钮图标；留空时输入框沿用聊天壁纸", false)
                }
            }
            item { SettingsSectionTitle("背景与按钮图标") }
            item { ThemePicturesCard(context, ChatInputStore, ChatInputStore.OPACITY, 80) }
        }
    }
}

@Composable
internal fun ThemePicturesCard(context: Context, store: ThemeImageStore, opacityKey: String, defaultOpacity: Int,
    slots: List<Int> = store.targets.indices.toList(), showOpacity: Boolean = true,
    opacityLabel: String = "背景不透明度") {
    val prefs = remember(context, store) { store.prefs(context) }
    val app = context.applicationContext
    val activity = context as? Activity
    val picker = remember(activity) { activity?.let(::HomeBackgroundPicker) }
    val scope = rememberCoroutineScope()
    var names by remember(prefs) { mutableStateOf(store.images(prefs)) }
    var opacity by remember(prefs) { mutableIntStateOf(prefs.getInt(opacityKey, defaultOpacity)) }
    var busy by remember { mutableStateOf(false) }
    DisposableEffect(picker, prefs) {
        val changed = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == ThemeImageStore.IMAGES) names = store.images(prefs)
            if (key == opacityKey) opacity = prefs.getInt(opacityKey, defaultOpacity)
        }
        prefs.registerOnSharedPreferenceChangeListener(changed)
        onDispose { picker?.close(); prefs.unregisterOnSharedPreferenceChangeListener(changed) }
    }
    fun report(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    fun save(action: () -> Unit) {
        busy = true
        scope.launch {
            try { withContext(Dispatchers.IO) { action() }; names = store.images(prefs) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { report("保存失败，请重新选择图片") }
            finally { busy = false }
        }
    }
    fun pick(index: Int) {
        if (picker == null) { report("当前页面无法打开相册"); return }
        busy = true
        runCatching {
            picker.launch { uri ->
                if (uri == null) busy = false else save { store.import(app, index, uri) }
            }
        }.onFailure { busy = false; report("无法打开图片选择器") }
    }
    SettingsCard {
        slots.forEachIndexed { position, index ->
            val label = store.targets[index]
            if (position > 0) InsetDivider()
            WallpaperRow(app, label, names[index], if (names[index].isEmpty()) "默认 · 从相册选择" else "更换图片或恢复默认",
                !busy, store) {
                if (names[index].isEmpty() || activity == null) pick(index)
                else VoiceForwardMiuixDialog.showChoices(activity, label, "已选择图片",
                    listOf("更换图片" to "从相册选择", "恢复默认" to "清除这张图片"),
                    onSelected = { if (it == 0) pick(index) else save { store.assign(app, index, "") } }, onDismiss = {})
            }
        }
        if (!showOpacity) return@SettingsCard
        InsetDivider()
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text("$opacityLabel $opacity%", color = MiuixTheme.colorScheme.onSurface)
            Slider(value = opacity.toFloat(), onValueChange = { opacity = it.roundToInt() }, modifier = Modifier.fillMaxWidth(),
                valueRange = 0f..100f, onValueChangeFinished = { prefs.edit().putInt(opacityKey, opacity).apply() })
        }
    }
}
