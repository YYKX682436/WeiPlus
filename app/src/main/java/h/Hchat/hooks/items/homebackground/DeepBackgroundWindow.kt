package h.Hchat.hooks.items.homebackground

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver

internal class DeepBackgroundWindow(activity: Activity, private val slot: Int) :
    ViewTreeObserver.OnGlobalLayoutListener, ViewTreeObserver.OnScrollChangedListener {
    private val root = activity.window.decorView
    // 3220 eog/bl3 (Moments), ept (new settings), MMPreference.onCreate.
    private val listId = when {
        slot == HomeBackgroundStore.momentsIndex -> id("hbs")
        activity.javaClass.name == "com.tencent.mm.ui.AlbumUI" -> id("r9")
        activity.javaClass.name == "com.tencent.mm.plugin.collect.ui.WalletCollectQrCodeUI" -> id("c5_")
        slot == HomeBackgroundStore.albumIndex -> id("na4")
        slot == HomeBackgroundStore.postIndex -> id("p7")
        slot == HomeBackgroundStore.servicesIndex -> id("j9u")
        slot == HomeBackgroundStore.walletIndex -> id("k2w")
        slot == HomeBackgroundStore.collectIndex -> id("c59")
        slot == HomeBackgroundStore.paymentIndex -> id("cg7")
        inherits(activity, NEW_SETTINGS) -> id("lqa")
        else -> android.R.id.list
    }
    // UIPageFragmentActivity is shared by distinct Kinda pages in the same window.
    private val kinda = slot == HomeBackgroundStore.paymentIndex
    private val titleSlots = if (kinda)
        mapOf("fv" to slot, "hkz" to slot, "j4i" to slot, "kmv" to slot,
            "gr7" to HomeBackgroundStore.walletIndex, "hdw" to HomeBackgroundStore.collectIndex).mapNotNull { (key, index) ->
            val res = root.resources.getIdentifier(key, "string", root.context.packageName)
            if (res == 0) null else root.resources.getString(res) to index
        }.toMap() else emptyMap()
    private var names = emptyList<String>()
    private var activeSlot: Int? = null
    private val platformId = if (kinda) id("kinda_main_container") else 0
    private val kindaFill by lazy {
        runCatching {
            val border = root.context.classLoader.loadClass("com.tencent.kinda.framework.widget.base.MMKViewBackgroundBorderDrawable")
            border.getDeclaredField("backgroundColor").apply { isAccessible = true } to
                border.getDeclaredField("insetDrawable").apply { isAccessible = true }
        }.getOrNull()
    }
    private val picture = ThemePicture(HomeBackgroundStore, root)
    private val rows = mutableMapOf<View, ThemeSurface>()
    private var list: ThemeSurface? = null
    private var wallpaper: ThemeCropDrawable? = null
    private var baseColor = 0
    private var opacity = 0
    private var observing = false
    private val albumRowId = if (slot == HomeBackgroundStore.albumIndex) id("cgi") else 0
    private fun id(name: String) = root.resources.getIdentifier(name, "id", root.context.packageName)

    fun configure(selected: List<String>, percent: Int) {
        if (opacity != percent) wallpaper = null
        opacity = percent
        names = selected
        refresh()
    }

    private fun refresh() {
        if (!observing) {
            root.viewTreeObserver.addOnGlobalLayoutListener(this)
            root.viewTreeObserver.addOnScrollChangedListener(this)
            observing = true
        }
        val platform = if (kinda) visiblePlatform(root) else null
        val title = (platform?.findViewById<View>(android.R.id.text1) as? android.widget.TextView)?.text
        activeSlot = if (kinda) titleSlots[title?.toString()] else slot
        picture.select(activeSlot?.let(names::getOrNull).orEmpty()) { wallpaper = null; refresh() }
        val image = picture.bitmap
        val host = (platform ?: root).findViewById<View>(listId) as? ViewGroup
        if (host == null || image == null || (kinda && platform == null)) {
            restoreSurfaces()
            return
        }
        if (list?.view !== host) {
            restoreSurfaces()
            list = ThemeSurface(host)
        }
        val base = host.themeBase()
        if (base != baseColor) { baseColor = base; wallpaper = null }
        val surface = wallpaper ?: ThemeCropDrawable(image, opacity, base = base).also { wallpaper = it }
        list?.apply(surface)
        rows.entries.removeAll { (view, entry) ->
            (!view.isAttachedToWindow).also { if (it) entry.restore() }
        }
        // The collection code, card and amount keep their own native background.
        if (slot == HomeBackgroundStore.collectIndex) return
        for (i in 0 until host.childCount) {
            val row = host.getChildAt(i)
            if (slot == HomeBackgroundStore.albumIndex && row.id == albumRowId) {
                val entry = rows.getOrPut(row) { ThemeSurface(row) }
                val previous = entry.installed as? AlbumRowBackground
                if (previous?.wallpaper !== surface || previous !== row.background) {
                    entry.apply(AlbumRowBackground(row, host, surface))
                }
                row as? ViewGroup ?: continue
                for (j in 0 until row.childCount) clearRow(row.getChildAt(j))
            } else clearRow(row)
        }
    }

    private fun visiblePlatform(view: View): ViewGroup? {
        if (view !is ViewGroup || view.visibility != View.VISIBLE) return null
        if (view.id == platformId) return view
        for (i in view.childCount - 1 downTo 0) visiblePlatform(view.getChildAt(i))?.let { return it }
        return null
    }

    private fun clearRow(view: View) {
        if (view !is ViewGroup || view.visibility != View.VISIBLE) return
        if (kinda && activeSlot != HomeBackgroundStore.walletIndex) {
            val host = list?.view ?: return
            // Only full-width outer layers. The code and payment controls sit inside inset cards.
            if (view.width < host.width || view.height < host.height || view.isClickable) return
        }
        val type = view.javaClass.name
        if (type.contains(".cover.") || type.contains("SnsHeader") || type.contains("Video") ||
            type.contains("ImageView") || type.contains("Sight") || type.contains("Media")) return
        val bg = view.background
        if (bg != null && rows[view]?.installed !== bg && (neutralSurface(bg.current) || (kinda && activeSlot == HomeBackgroundStore.paymentIndex &&
                    (bg is ColorDrawable || kindaFill?.let { (color, inset) -> color.declaringClass.isInstance(bg) && inset.get(bg) == null } == true)))) {
            val entry = rows.getOrPut(view) { ThemeSurface(view) }
            val normal = ColorDrawable(Color.TRANSPARENT)
            val feedback = if (bg.isStateful || view.isClickable) StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(0x28888888))
                addState(intArrayOf(android.R.attr.state_focused), ColorDrawable(0x20888888))
                addState(intArrayOf(), normal)
            } else normal
            entry.apply(feedback)
        }
        for (i in 0 until view.childCount) clearRow(view.getChildAt(i))
    }

    private fun neutralSurface(bg: Drawable): Boolean {
        val color = when (bg) {
            is ColorDrawable -> bg.color
            is GradientDrawable -> bg.color?.defaultColor
            is android.graphics.drawable.LayerDrawable -> return (0 until bg.numberOfLayers).any { neutralSurface(bg.getDrawable(it).current) }
            is android.graphics.drawable.InsetDrawable -> return bg.drawable?.let { neutralSurface(it.current) } == true
            else -> if (kinda) kindaFill?.let { (color, inset) ->
                if (color.declaringClass.isInstance(bg) && inset.get(bg) == null) color.getInt(bg) else null
            } else null
        } ?: return false
        val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
        return Color.alpha(color) > 100 && maxOf(r, g, b) - minOf(r, g, b) < 26
    }

    override fun onGlobalLayout() = refresh()
    override fun onScrollChanged() {
        refresh()
        if (slot == HomeBackgroundStore.albumIndex) rows.values.forEach {
            if (it.installed is AlbumRowBackground) it.view.invalidate()
        }
    }

    private fun restoreSurfaces() {
        list?.restore()
        list = null
        rows.values.forEach(ThemeSurface::restore)
        rows.clear()
    }

    private fun detach() {
        if (observing && root.viewTreeObserver.isAlive) {
            root.viewTreeObserver.removeOnGlobalLayoutListener(this)
            root.viewTreeObserver.removeOnScrollChangedListener(this)
        }
        observing = false
        restoreSurfaces()
    }

    fun close() { picture.clear(); wallpaper = null; detach() }

    companion object {
        private const val NEW_SETTINGS = "com.tencent.mm.plugin.setting.ui.setting_new.base.BaseSettingPrefUI"
        private fun inherits(activity: Activity, name: String): Boolean =
            generateSequence<Class<*>>(activity.javaClass) { it.superclass }.any { it.name == name }
        fun slot(activity: Activity): Int? = when {
            activity.javaClass.name == "com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI" -> HomeBackgroundStore.momentsIndex
            activity.javaClass.name in setOf("com.tencent.mm.ui.AlbumUI", "com.tencent.mm.plugin.sns.ui.SnsUserUI") -> HomeBackgroundStore.albumIndex
            activity.javaClass.name == "com.tencent.mm.plugin.sns.ui.SnsCommentDetailUI" -> HomeBackgroundStore.postIndex
            activity.javaClass.name in setOf("com.tencent.mm.plugin.mall.ui.MallIndexUI",
                "com.tencent.mm.plugin.mall.ui.MallIndexUIv2") -> HomeBackgroundStore.servicesIndex
            activity.javaClass.name == "com.tencent.mm.plugin.mall.ui.MallWalletUI" -> HomeBackgroundStore.walletIndex
            activity.javaClass.name == "com.tencent.mm.framework.app.UIPageFragmentActivity" -> HomeBackgroundStore.paymentIndex
            activity.javaClass.name in setOf("com.tencent.mm.plugin.collect.ui.CollectMainUI",
                "com.tencent.mm.plugin.collect.ui.WalletCollectQrCodeUI") -> HomeBackgroundStore.collectIndex
            inherits(activity, NEW_SETTINGS) || inherits(activity, "com.tencent.mm.ui.base.preference.MMPreference") -> HomeBackgroundStore.detailIndex
            else -> null
        }
    }
}

// Album rows can paint an opaque cached list color. Sample the same fixed wallpaper
// in list coordinates so recycling or scrolling never restarts the crop at each row.
private class AlbumRowBackground(
    private val row: View, private val host: View, val wallpaper: ThemeCropDrawable
) : Drawable() {
    override fun draw(canvas: android.graphics.Canvas) {
        val count = canvas.save()
        canvas.clipRect(bounds)
        canvas.translate(-row.left.toFloat(), -row.top.toFloat())
        wallpaper.setBounds(0, 0, host.width, host.height)
        wallpaper.draw(canvas)
        canvas.restoreToCount(count)
        if (row.isPressed) canvas.drawColor(0x20888888)
    }
    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean { invalidateSelf(); return true }
    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) = Unit
    @Deprecated("Deprecated in Android") override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
}
