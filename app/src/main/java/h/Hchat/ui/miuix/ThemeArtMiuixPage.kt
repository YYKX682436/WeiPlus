package h.Hchat.ui.miuix

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import h.Hchat.hooks.items.themeart.*
import h.Hchat.ui.FeatureSettingsProvider
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior

@Composable
internal fun ThemeArtMiuixPage(context: Context, provider: FeatureSettingsProvider, onBack: () -> Unit) {
    val prefs = remember(context) { ThemeArtStore.prefs(context) }
    val groups = remember { ThemeArt.entries.groupBy { it.group } }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    val scroll = MiuixScrollBehavior()
    PageScaffold(title = provider.title(), largeTitle = provider.title(), onBack = onBack,
        showBackIcon = false, scrollBehavior = scroll) { padding ->
        LazyColumn(Modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 16.dp)) {
            item { SettingsCard { SwitchRow(prefs, ThemeArtStore.ENABLED, "场景图标与卡片",
                "图标支持透明图片，更换后重新进入对应页面查看", false) } }
            groups.forEach { (name, assets) ->
                item(key = name) {
                    SettingsCard { ActionRow(name, if (expanded == name) "收起" else "${assets.size} 项") {
                        expanded = if (expanded == name) null else name
                    } }
                    if (expanded == name) ThemePicturesCard(context, ThemeArtStore, ThemeArtStore.OPACITY,
                        ThemeArtStore.DEFAULT_OPACITY, assets.map { it.ordinal }, assets.any { it.resources.isEmpty() },
                        "菜单与卡片背景不透明度")
                }
            }
        }
    }
}
