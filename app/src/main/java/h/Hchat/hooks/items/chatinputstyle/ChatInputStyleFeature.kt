package h.Hchat.hooks.items.chatinputstyle

import android.app.Activity
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.BitmapDrawable
import h.Hchat.R
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView
import h.Hchat.hooks.api.core.WeChatApis
import h.Hchat.hooks.core.*
import h.Hchat.hooks.items.homebackground.*
import h.Hchat.ui.FeatureSettingsProvider
import h.Hchat.ui.SimpleFeatureSettingsProvider
import io.github.libxposed.api.XposedInterface

internal object ChatInputStore : ThemeImageStore(
    "Hchat_chat_input_style", "hchat_chat_input_style",
    listOf("输入框背景", "语音", "键盘", "表情", "更多 / 加号"), 1440, setOf(1, 2, 3, 4)
) {
    const val ENABLED = "enabled"
    const val OPACITY = "opacity"
}

internal class ChatInputStyleFeature : BaseFeature() {
    private val main = Handler(Looper.getMainLooper())
    private val attached = mutableMapOf<ViewGroup, FooterStyle>()
    private var closed = false
    private val refresh = Runnable { attached.values.toList().forEach { it.configure() } }
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        main.removeCallbacks(refresh)
        main.post(refresh)
    }

    override fun featureId() = ID
    override fun name() = "聊天输入栏美化"
    override fun onFeatureInit(context: FeatureContext) {
        registerSettingsProvider(object : SimpleFeatureSettingsProvider(ID, name(),
            "自定义聊天输入框背景和按钮图标", FeatureSettingsProvider.CATEGORY_PRACTICAL) {})
    }
    override fun onFeatureInstall(context: FeatureContext) {
        closed = false
        val footer = context.hostClassLoader().loadClass(FOOTER)
        val observe = XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            (chain.thisObject as? ViewGroup)?.let(::attach)
            result
        }
        HookRegistry.get().hook(footer.getDeclaredMethod("onAttachedToWindow"), observe)
        HookRegistry.get().hook(footer.getDeclaredMethod("onWindowFocusChanged", Boolean::class.javaPrimitiveType), observe)
        ChatInputStore.prefs(context.hostContext()).registerOnSharedPreferenceChangeListener(listener)
        main.post {
            // Embedded chats may already be attached before feature installation and
            // never leave the launcher window between individual conversations.
            val launcher = runCatching { context.hostClassLoader().loadClass("com.tencent.mm.ui.LauncherUI")
                .getMethod("getInstance").invoke(null) as? Activity }.getOrNull()
            listOfNotNull(launcher, WeChatApis.currentActivity()?.currentActivity()).distinct().forEach { activity ->
                val id = activity.resources.getIdentifier("k52", "id", activity.packageName)
                val candidate = activity.findViewById<View>(id)
                if (candidate is ViewGroup && footer.isInstance(candidate)) attach(candidate)
            }
        }
    }

    private fun attach(view: ViewGroup) {
        if (closed || !view.isAttachedToWindow || view in attached) return
        attached[view] = FooterStyle(view) { attached.remove(view) }.also { it.configure() }
    }
    override fun onFeatureDestroy(context: FeatureContext) {
        closed = true
        ChatInputStore.prefs(context.hostContext()).unregisterOnSharedPreferenceChangeListener(listener)
        main.post { attached.values.toList().forEach { it.close() } }
    }
    companion object {
        const val ID = "chat_input_style"
        private const val FOOTER = "com.tencent.mm.pluginsdk.ui.chat.ChatFooter"
    }
}

private class FooterStyle(private val root: ViewGroup, private val detached: () -> Unit) :
    View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
    // ChatFooter 3220 inflates t8. Keep the edit, send and recording controls in place.
    private fun <T : View> find(name: String): T? =
        root.findViewById(root.resources.getIdentifier(name, "id", root.context.packageName))
    private val pictures = ChatInputStore.targets.map { ThemePicture(ChatInputStore, root) }
    private val strips = listOfNotNull(find<View>("d9e"), find<View>("p6x")).map(::ThemeSurface)
    private val outer = find<View>("bfp")
    private val voiceButton = find<View>("p6x")
    private val buttons = listOf("bpe", "bqr", "bjz").map {
        FooterIcon(root, root.resources.getIdentifier(it, "id", root.context.packageName))
    }
    private var observing = false
    private var opacity = 80
    private var wallpaper = false

    init { root.addOnAttachStateChangeListener(this) }

    fun configure() {
        val sp = ChatInputStore.prefs(root.context)
        val enabled = sp.getBoolean(ChatInputStore.ENABLED, false)
        val names = ChatInputStore.images(sp)
        opacity = sp.getInt(ChatInputStore.OPACITY, 80).coerceIn(0, 100)
        pictures.forEachIndexed { i, picture ->
            picture.select(if (enabled) names[i] else "") { updateSurfaces(); updateIcons() }
        }
        val needed = root.isAttachedToWindow
        if (needed != observing) {
            if (needed) root.viewTreeObserver.addOnPreDrawListener(this)
            else if (root.viewTreeObserver.isAlive) root.viewTreeObserver.removeOnPreDrawListener(this)
            observing = needed
        }
        updateSurfaces()
        updateIcons()
    }

    private fun updateSurfaces() {
        val image = pictures[0].bitmap.takeIf { opacity > 0 }
        wallpaper = outer?.getTag(R.id.hchat_input_blend) == true
        strips.forEach {
            when {
                image != null -> it.apply(ThemeCropDrawable(image, opacity, 12 * root.resources.displayMetrics.density,
                    if (wallpaper) Color.TRANSPARENT else root.themeBase()))
                wallpaper -> it.apply(ColorDrawable(Color.TRANSPARENT))
                else -> it.restore()
            }
        }

    }

    private fun updateIcons() {
        val mode = if (voiceButton?.visibility == View.VISIBLE) 2 else 1
        buttons[0].apply(pictures[mode].bitmap)
        buttons[1].apply(pictures[3].bitmap)
        buttons[2].apply(pictures[4].bitmap)
    }
    override fun onPreDraw(): Boolean {
        if (wallpaper != (outer?.getTag(R.id.hchat_input_blend) == true)) updateSurfaces()
        strips.forEach { it.enforce() }
        updateIcons()
        return true
    }
    override fun onViewAttachedToWindow(v: View) = Unit
    override fun onViewDetachedFromWindow(v: View) = close()
    fun close() {
        root.removeOnAttachStateChangeListener(this)
        if (observing && root.viewTreeObserver.isAlive) root.viewTreeObserver.removeOnPreDrawListener(this)
        pictures.forEach(ThemePicture::clear)
        strips.forEach(ThemeSurface::restore)
        buttons.forEach { it.apply(null) }
        detached()
    }
}

private class FooterIcon(private val footer: ViewGroup, private val id: Int) {
    private var button: ImageView? = null
    private var art: BitmapDrawable? = null
    private var current: Bitmap? = null
    private var originalAlpha = 1f
    private val area = Rect()

    fun apply(bitmap: Bitmap?) {
        if (current !== bitmap) {
            art?.let { footer.overlay.remove(it) }
            current = bitmap
            art = bitmap?.let { BitmapDrawable(footer.resources, it).apply { isFilterBitmap = true } }
            art?.let { footer.overlay.add(it) }
        }
        val drawable = art
        if (drawable == null) { restoreButton(); return }
        if (button?.isAttachedToWindow != true) {
            restoreButton()
            button = footer.findViewById(id)
            originalAlpha = button?.alpha ?: 1f
        }
        val target = button
        if (target == null || !target.isShown) {
            drawable.setBounds(0, 0, 0, 0)
            return
        }
        // WeChat's themed buttons tint their complete rendering. Draw above them in
        // ChatFooter coordinates while the original controls keep handling all input.
        if (target.alpha != 0f) { originalAlpha = target.alpha; target.alpha = 0f }
        area.set(target.paddingLeft, target.paddingTop, target.width - target.paddingRight, target.height - target.paddingBottom)
        footer.offsetDescendantRectToMyCoords(target, area)
        val edge = minOf(area.width(), area.height(), (32 * footer.resources.displayMetrics.density).toInt())
        val image = drawable.bitmap
        val scale = edge.toFloat() / maxOf(image.width, image.height)
        val width = (image.width * scale).toInt()
        val height = (image.height * scale).toInt()
        val left = area.centerX() - width / 2
        val top = area.centerY() - height / 2
        drawable.alpha = ((if (target.isPressed) 0.65f else 1f) * originalAlpha * 255).toInt().coerceIn(0, 255)
        drawable.setBounds(left, top, left + width, top + height)
    }

    private fun restoreButton() {
        button?.let { if (it.alpha == 0f) it.alpha = originalAlpha }
        button = null
    }
}
