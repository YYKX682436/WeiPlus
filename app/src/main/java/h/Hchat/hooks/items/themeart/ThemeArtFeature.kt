package h.Hchat.hooks.items.themeart

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.graphics.*
import android.graphics.drawable.*
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.AbsListView
import h.Hchat.R
import h.Hchat.hooks.core.*
import h.Hchat.hooks.items.homebackground.ThemeCropDrawable
import h.Hchat.hooks.items.homebackground.ThemeSurface
import h.Hchat.ui.FeatureSettingsProvider
import h.Hchat.ui.SimpleFeatureSettingsProvider
import io.github.libxposed.api.XposedInterface
import kotlinx.coroutines.*
import java.util.Collections
import java.util.WeakHashMap

internal class ThemeArtFeature : BaseFeature() {
    override fun featureId() = ID
    override fun name() = "场景图标与卡片"
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var reload: Job? = null
    private lateinit var app: Context
    private var byFile = emptyMap<String, Bitmap>()
    @Volatile private var images = emptyMap<ThemeArt, Bitmap>()
    private var opacity = ThemeArtStore.DEFAULT_OPACITY
    private val bindings = WeakHashMap<View, ThemeArt>()
    private val panelItems = WeakHashMap<ImageView, ThemeArt>()
    private val icons = Collections.synchronizedMap(WeakHashMap<ArtIcon, Boolean>())
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> scheduleLoad() }

    override fun onFeatureInit(context: FeatureContext) {
        registerSettingsProvider(object : SimpleFeatureSettingsProvider(ID, name(),
            "首页菜单、朋友圈、通话、支付及聊天面板的配图", FeatureSettingsProvider.CATEGORY_PRACTICAL) {})
    }

    override fun onFeatureInstall(context: FeatureContext) {
        val version = h.Hchat.hooks.api.core.WeChatApis.version()?.current() ?: return
        if (version.versionCode != 3220L || version.packageName != "com.tencent.mm") return
        app = context.hostContext().applicationContext
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val loader = context.hostClassLoader()
        val ids = buildMap<Int, ThemeArt> {
            for (asset in ThemeArt.entries.filterNot { it == ThemeArt.LIKED }) for (name in asset.resources) {
                val type = if (asset == ThemeArt.PACKET) "drawable" else "raw"
                val id = app.resources.getIdentifier(name, type, app.packageName)
                if (id != 0) put(id, asset)
            }
        }
        fun icon(original: Any?, id: Int, resources: Resources): Any? {
            val asset = ids[id] ?: return original
            if (original !is Drawable || original is ArtIcon || images[asset] == null ||
                resources.assets !== app.resources.assets &&
                runCatching { resources.getResourcePackageName(id) }.getOrNull() != app.packageName) return original
            return wrap(original, asset)
        }
        val int = Int::class.javaPrimitiveType!!
        HookRegistry.get().hook(Resources::class.java.getDeclaredMethod("getDrawableForDensity", int, int,
            Resources.Theme::class.java), XposedInterface.Hooker { chain ->
            val original = chain.proceed()
            icon(original, chain.args[0] as Int, chain.thisObject as Resources)
        })
        // 3220 SVGResourceLoader's factory also serves direct (non-Resources) SVG requests.
        loader.loadClass("ji5.a").getDeclaredMethod("e", Resources::class.java, int,
            Float::class.javaPrimitiveType).let { method ->
            HookRegistry.get().hook(method, XposedInterface.Hooker { chain ->
                val original = chain.proceed()
                icon(original, chain.args[1] as Int, chain.args[0] as Resources)
            })
        }

        // 3220 cqy/cr2 and bw4/bw5 inflate some icons through TypedArray.
        // WeImageView can rebind qc when toggling between the like and unlike actions.
        val viewIds = mapOf("qc" to ThemeArt.LIKE, "p5" to ThemeArt.COMMENT, "r2" to ThemeArt.ACTIONS,
            "jkf" to ThemeArt.PAY, "jkj" to ThemeArt.WALLET).mapKeys { (name, _) ->
            app.resources.getIdentifier(name, "id", app.packageName)
        }
        val filledLike = app.resources.getIdentifier("icons_filled_like", "raw", app.packageName)
        val panelIcon = app.resources.getIdentifier("a10", "id", app.packageName)
        fun applyIcon(view: ImageView, target: ThemeArt, resource: Int?) {
            val original = view.drawable ?: return
            if (original is ArtIcon && resource == null) return
            if (images[target] == null) return
            view.setImageDrawable(wrap((original as? ArtIcon)?.drawable ?: original, target))
        }
        fun bindIcon(view: ImageView, resource: Int?) {
            if (view.id == panelIcon) {
                if (resource != null) {
                    val target = ids[resource]?.takeIf { it.group == ThemeArt.PHOTO.group }
                    if (target == null) panelItems.remove(view) else panelItems[view] = target
                }
                return
            }
            val asset = viewIds[view.id] ?: return
            val page = generateSequence(view.context) { (it as? android.content.ContextWrapper)?.baseContext }
                .filterIsInstance<android.app.Activity>().firstOrNull()?.javaClass?.name ?: return
            if (asset == ThemeArt.PAY || asset == ThemeArt.WALLET) {
                if (!page.startsWith("com.tencent.mm.plugin.mall.ui.")) return
            } else if (!page.startsWith("com.tencent.mm.plugin.sns.ui.")) return
            val target = if (asset == ThemeArt.LIKE && resource == filledLike) ThemeArt.LIKED else asset
            applyIcon(view, target, resource)
        }
        val attached = ImageView::class.java.getDeclaredMethod("onAttachedToWindow")
        HookRegistry.get().hook(attached, XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            bindIcon(chain.thisObject as ImageView, null)
            result
        })
        val themedImage = loader.loadClass("com.tencent.mm.ui.widget.imageview.WeImageView")
        HookRegistry.get().hook(themedImage.getDeclaredMethod("setImageResource", int), XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            bindIcon(chain.thisObject as ImageView, chain.args[0] as Int)
            result
        })

        val actions = mapOf("album" to ThemeArt.PHOTO, "camera" to ThemeArt.TAKE_PHOTO,
            "location" to ThemeArt.LOCATION, "favorite" to ThemeArt.FAVORITE,
            "contact_card" to ThemeArt.CONTACT, "file" to ThemeArt.FILE, "transfer" to ThemeArt.MONEY,
            "red_packet" to ThemeArt.RED_PACKET, "voip_video" to ThemeArt.VIDEO_CALL)
        val gridRow = loader.loadClass("com.tencent.mm.pluginsdk.ui.chat.c").getDeclaredMethod("getView",
            int, View::class.java, ViewGroup::class.java)
        val gridHolder = loader.loadClass("com.tencent.mm.pluginsdk.ui.chat.e")
        val action = gridHolder.getField("p")
        val gridIcon = gridHolder.getField("g")
        HookRegistry.get().hook(gridRow, XposedInterface.Hooker { chain ->
            val old = (chain.args[1] as? View)?.tag
            if (gridHolder.isInstance(old)) (gridIcon.get(old) as? ImageView)?.let {
                PanelIcon.clear(it)
                panelItems.remove(it)
            }
            val row = chain.proceed() as View
            val holder = row.tag
            if (gridHolder.isInstance(holder)) {
                val iconView = gridIcon.get(holder) as? ImageView
                val asset = panelItems[iconView] ?: actions[action.get(holder)]
                if (iconView != null && asset != null) {
                    panelItems[iconView] = asset
                    PanelIcon.apply(iconView, images[asset])
                }
            }
            row
        })

        val menu = loader.loadClass("com.tencent.mm.ui.ug").getDeclaredMethod("getView",
            int, View::class.java, ViewGroup::class.java)
        HookRegistry.get().hook(menu, XposedInterface.Hooker { chain ->
            val row = chain.proceed() as View
            val parent = chain.args[2] as? AbsListView
            if (parent != null) {
                bind(parent, ThemeArt.MENU)
                bind(row, ThemeArt.MENU)
            }
            row
        })

        val prefix = "com.tencent.mm.ui.chatting.viewitems."
        val holder = loader.loadClass(prefix + "h0")
        val area = holder.getField("clickArea")
        val args = arrayOf(holder, loader.loadClass("wk5.d"), loader.loadClass("qm5.d"), String::class.java)
        mapOf("kd" to ThemeArt.TRANSFER_FROM, "md" to ThemeArt.TRANSFER_TO,
            "e4" to ThemeArt.PACKET_FROM, "i4" to ThemeArt.PACKET_TO).forEach { (name, art) ->
            val method = loader.loadClass(prefix + name).getDeclaredMethod("n", *args)
            HookRegistry.get().hook(method, XposedInterface.Hooker { chain ->
                // Release the previous binding first: WeChat may reuse a holder for a new state.
                (area.get(chain.args[0]) as? View)?.let(::restore)
                val result = chain.proceed()
                (area.get(chain.args[0]) as? View)?.let { bind(it, art) }
                result
            })
        }
        ThemeArtStore.prefs(app).registerOnSharedPreferenceChangeListener(listener)
        scheduleLoad()
    }

    private fun wrap(original: Drawable, asset: ThemeArt): ArtIcon {
        val icon = ArtIcon(original, { images[asset] }, { clone -> wrap(clone, asset) }, asset.group == ThemeArt.MIC.group)
        icons[icon] = true
        return icon
    }

    private fun scheduleLoad() {
        scope.launch {
            reload?.cancel()
            reload = launch {
                val prefs = ThemeArtStore.prefs(app)
                val names = if (prefs.getBoolean(ThemeArtStore.ENABLED, false)) ThemeArtStore.images(prefs) else emptyList()
                val previous = byFile
                val decoded = withContext(Dispatchers.IO) {
                    names.filter(String::isNotEmpty).distinct().mapNotNull { name ->
                        (previous[name] ?: ThemeArtStore.read(app, name))?.let { name to it }
                    }.toMap()
                }
                byFile = decoded
                opacity = prefs.getInt(ThemeArtStore.OPACITY, ThemeArtStore.DEFAULT_OPACITY).coerceIn(0, 100)
                images = names.mapIndexedNotNull { index, name -> decoded[name]?.let { ThemeArt.entries[index] to it } }.toMap()
                panelItems.toMap().forEach { (view, asset) -> PanelIcon.apply(view, images[asset]) }
                bindings.toMap().forEach { (view, asset) -> restore(view); bind(view, asset) }
                synchronized(icons) { icons.keys.toList() }.forEach { it.invalidateSelf() }
            }
        }
    }

    private fun bind(view: View, asset: ThemeArt) {
        bindings[view] = asset
        val bitmap = images[asset] ?: return
        if (opacity == 0) return
        val state = view.getTag(R.id.hchat_scene_surface) as? ThemeSurface
        if (state != null && state.installed === view.background) return
        val surface = state ?: ThemeSurface(view).also { view.setTag(R.id.hchat_scene_surface, it) }
        val density = view.resources.displayMetrics.density
        val drawable = if (asset == ThemeArt.MENU && view !is AbsListView) {
            StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(0x44888888))
                addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
            }
        } else {
            val picture = ThemeCropDrawable(bitmap, opacity, 8 * density)
            val native = view.background?.constantState?.newDrawable(view.resources)?.mutate()
                ?: ColorDrawable(if (asset == ThemeArt.MENU) Color.DKGRAY else Color.TRANSPARENT)
            LayerDrawable(arrayOf(native, picture))
        }
        surface.apply(drawable)
    }

    private fun restore(view: View) {
        (view.getTag(R.id.hchat_scene_surface) as? ThemeSurface)?.restore()
        view.setTag(R.id.hchat_scene_surface, null)
    }

    override fun onFeatureDestroy(context: FeatureContext) {
        if (::app.isInitialized) ThemeArtStore.prefs(app).unregisterOnSharedPreferenceChangeListener(listener)
        scope.cancel()
        images = emptyMap()
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            panelItems.keys.toList().forEach(PanelIcon::clear)
            panelItems.clear()
            bindings.keys.toList().forEach(::restore)
            bindings.clear()
            byFile = emptyMap()
            synchronized(icons) { icons.keys.toList() }.forEach { it.invalidateSelf() }
        }
    }

    companion object { const val ID = "theme_art" }
}

// Retain the host icon's measured size, bounds, padding and state. Native tint is
// still delivered to the original drawable so clearing a selection restores it.
private class ArtIcon(original: Drawable, val selected: () -> Bitmap?,
    val copy: (Drawable) -> ArtIcon, val callsOnly: Boolean) : DrawableWrapper(original) {
    private var lastCallback = java.lang.ref.WeakReference<Drawable.Callback>(null)
    private var isCall = false

    private fun inCallView(): Boolean {
        var owner = callback
        while (owner is Drawable) owner = owner.callback
        val view = owner as? View ?: return false
        if (view !== lastCallback.get()) {
            lastCallback = java.lang.ref.WeakReference(view)
            isCall = generateSequence(view) { it.parent as? View }.any {
                it.javaClass.name.startsWith("com.tencent.mm.plugin.voip.") || it.javaClass.name.startsWith("com.tencent.mm.voipmp.")
            } || generateSequence(view.context) { (it as? android.content.ContextWrapper)?.baseContext }
                .any { it.javaClass.name.startsWith("com.tencent.mm.plugin.voip.") }
        }
        return isCall
    }

    private val target = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    override fun getConstantState(): ConstantState? {
        val state = drawable?.constantState ?: return null
        val clone = copy
        return object : ConstantState() {
            override fun getChangingConfigurations() = state.changingConfigurations
            override fun newDrawable(): Drawable = clone(state.newDrawable())
            override fun newDrawable(res: Resources?): Drawable = clone(state.newDrawable(res))
            override fun newDrawable(res: Resources?, theme: Resources.Theme?): Drawable = clone(state.newDrawable(res, theme))
        }
    }
    override fun draw(canvas: Canvas) {
        val image = selected() ?: return super.draw(canvas)
        if (callsOnly && !inCallView()) return super.draw(canvas)
        val scale = minOf(bounds.width().toFloat() / image.width, bounds.height().toFloat() / image.height)
        val w = image.width * scale / 2
        val h = image.height * scale / 2
        target.set(bounds.exactCenterX() - w, bounds.exactCenterY() - h,
            bounds.exactCenterX() + w, bounds.exactCenterY() + h)
        paint.alpha = drawable?.alpha ?: 255
        canvas.drawBitmap(image, null, target, paint)
    }
}
