package h.Hchat.hooks.items.homebackground

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.AbsListView
import android.widget.RelativeLayout
import android.widget.ImageView
import android.widget.TextView
import h.Hchat.R
import kotlinx.coroutines.*
import java.util.WeakHashMap

/** WeChat 3220: only the home ActionBarOverlayLayout owns the pager and bottom tab.
 * Embedded chats, multitask panels and Hchat's floating Compose host are siblings. */
internal class HomeBackgroundWindow(private val activity: Activity, private val standaloneChat: Boolean = false) : ViewTreeObserver.OnPreDrawListener {
    private val decor = activity.window.decorView
    private fun id(name: String) = activity.resources.getIdentifier(name, "id", activity.packageName)
    private val overlayId = id("crd")
    private val pagerId = id("kod")
    private val barId = id("huj")
    private val conversationListId = id("j8g")
    private val rowId = id("cj1")
    private val rowBodyId = id("cj0")
    private val conversationStatus = id("nhm")
    private val pageStatus = id("og9")
    private val actionId = id("ei")
    private val profileHeader = id("gxn")
    private val profileFooter = id("gxp")
    private val profileIdentity = id("gxv")
    private val profileStatus = id("o4w")
    private val profileStatusContent = id("hxi")
    private val preferenceRow = id("m7k")
    // 3220 b3d/byv: the title and accessory columns can draw their own bottom edge.
    private val preferenceColumns = intArrayOf(id("cgi"), id("oct"), id("mg2"), id("m43"))
    private val photoPosition = IntArray(2)
    private val listPosition = IntArray(2)
    private val panelShade = Paint().apply { color = Color.BLACK }
    private var conversation: ViewGroup? = null
    private var titleDivider: Paint? = null
    private var dividerAlpha = 0
    private val taskbarFooter = id("wk")
    private val taskbarTitle = id("cg7")
    private val chatId = id("bks")
    private var overlay: ViewGroup? = null
    private var pager: ViewGroup? = null
    private var bottom: View? = null
    private var chat: View? = null
    private var realToolbar: View? = null
    private var secondTitle: View? = null
    private var originalClip: Rect? = null
    private var titleClipped = false
    private val emptyClip = Rect()
    private var foreground = true
    private var clearedSecure = false
    private var names = emptyList<String>()
    private val chatLayers = ChatBackgroundLayers(decor, standaloneChat)
    private var chatName = ""
    private var chatImage: Bitmap? = null
    private var chatLoad: Job? = null
    private var opacity = 0
    private var tab = -1
    private var dirty = true
    private var request: Job? = null
    private var requested = ""
    private var renderedTab = -1
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val cache = object : LruCache<String, Bitmap>(20 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val photo = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    // bvn.xml places the conversation list over WeChat's dynamic mini-program
    // backdrop. A sibling stays put even while AbsListView scrolls past its last row.
    private val listUnderlay = object : View(activity) {
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        override fun onDraw(canvas: Canvas) = drawPhoto(this, canvas)
    }
    // This draws above the pager independently of ListView overscroll and cached rows.
    // The actual toolbar is a sibling above the pager and retains all input and icons.
    private val toolbarBackdrop = object : Drawable() {
        override fun draw(canvas: Canvas) {
            val pages = pager ?: return
            val save = canvas.save()
            canvas.clipRect(bounds)
            drawPhoto(pages, canvas)
            canvas.restoreToCount(save)
        }
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        @Deprecated("Deprecated in Android") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
    private val toolbarPosition = IntArray(2)
    private val pagerPosition = IntArray(2)
    private val statusBar by lazy { decor.findViewById<View>(android.R.id.statusBarBackground) }
    private val navigationBar by lazy { decor.findViewById<View>(android.R.id.navigationBarBackground) }
    private data class Surface(val original: Drawable?, val installed: Drawable)
    private val surfaces = WeakHashMap<View, Surface>()
    private val selectors = WeakHashMap<AbsListView, Surface>()
    private val rowForegrounds = WeakHashMap<View, Surface>()
    private val decorations = WeakHashMap<View, Float>()
    private val barDrawables = WeakHashMap<Drawable, Int>()
    private var frosted: View? = null
    private var frostedColor = 0
    private val frostClass = runCatching { activity.classLoader.loadClass("com.tencent.mm.ui.FrostedContentView") }.getOrNull()
    private val getFrost = runCatching { frostClass?.getMethod("getFrostedColor") }.getOrNull()
    private val setFrost = runCatching { frostClass?.getMethod("setFrostedColor", Int::class.javaPrimitiveType) }.getOrNull()
    private val layout = ViewTreeObserver.OnGlobalLayoutListener { dirty = true }
    private val scroll = ViewTreeObserver.OnScrollChangedListener { dirty = true }
    init {
        decor.viewTreeObserver.addOnGlobalLayoutListener(layout)
        decor.viewTreeObserver.addOnScrollChangedListener(scroll)
        decor.viewTreeObserver.addOnPreDrawListener(this)
    }

    fun configure(images: List<String>, value: Int) {
        names = images
        opacity = value
        (cache.snapshot().keys - images.toSet()).forEach(cache::remove)
        val next = images.getOrNull(HomeBackgroundStore.chatIndex).orEmpty()
        if (next != chatName) {
            chatLoad?.cancel()
            chatName = next
            chatImage = cache.get(next)
            if (next.isNotEmpty() && chatImage == null) {
                val app = activity.applicationContext
                chatLoad = scope.launch {
                    val bitmap = withContext(Dispatchers.IO) { runCatching { HomeBackgroundStore.read(app, next) }.getOrNull() }
                    if (next == chatName && bitmap != null) {
                        chatImage = bitmap
                        cache.put(next, bitmap)
                        chatLayers.configure(bitmap, opacity)
                    }
                }
            }
        }
        chatLayers.configure(chatImage, value)
        dirty = true
        decor.invalidate()
    }

    fun selected(bar: View, index: Int) {
        if (bar === bottom && index in HomeBackgroundStore.tabs.indices && tab != index) {
            tab = index
            dirty = true
            decor.invalidate()
        }
    }

    override fun onPreDraw(): Boolean {
        if (standaloneChat) {
            updateBar(statusBar, chatLayers.update(decor))
            return true
        }
        if (overlay?.isAttachedToWindow != true || bottom?.isAttachedToWindow != true) {
            val root = decor.findViewById<ViewGroup>(overlayId) ?: return true
            val bar = root.findViewById<View>(barId) ?: return true
            val pages = root.findViewById<ViewGroup>(pagerId) ?: return true
            if (pages.javaClass.name != "com.tencent.mm.ui.base.CustomViewPager" ||
                bar.javaClass.name != "com.tencent.mm.ui.LauncherUIBottomTabView" || root.parent !is FrameLayout) return true
            hide()
            overlay = root
            pager = pages
            bottom = bar
            realToolbar = root.findViewById(actionId)
            chat = decor.findViewById(chatId)
            tab = bar.javaClass.getMethod("getCurIdx").invoke(bar) as Int
            dirty = true
        }
        if (chat?.isAttachedToWindow != true) chat = decor.findViewById(chatId)
        val chatVisible = chatLayers.update(chat, sharedWithHome = chatName == names.getOrNull(tab))
        val homeVisible = overlay?.isShown == true && chat?.isShown != true
        syncScreenshot(foreground && homeVisible && decor.windowVisibility == View.VISIBLE)
        // Embedded chat slides over the home hierarchy. Both are visible during the
        // transition, so keep the outgoing home styled until its configuration changes.
        val name = names.getOrNull(tab).orEmpty()
        if (requested != name || renderedTab != tab) {
            hide()
            renderedTab = tab
            requested = name
            if (name.isNotEmpty()) load(name)
        }
        if (photo.parent != null && dirty) {
            dirty = false
            applySurfaces()
        }
        updateBar(statusBar, (photo.parent != null && homeVisible) || chatVisible)
        updateBar(navigationBar, photo.parent != null && homeVisible)
        if (photo.parent != null) {
            if (tab != 0 && homeVisible) refreshRowStyles()
            if (tab == 0 && overlay?.isShown == true) {
                updateToolbarBackdrop()
                conversation?.let { list ->
                    clear(list)
                    updateRows(list)
                }
            }
        }
        secondTitle?.let { copy ->
            val bar = realToolbar
            val covered = bar != null && bar.isShown && bar.alpha > 0f
            if (covered && !titleClipped) {
                originalClip = copy.clipBounds
                copy.clipBounds = emptyClip
                titleClipped = true
            } else if (!covered) restoreTitle()
        }
        return true
    }

    // Only the ordinary home window is in scope. An embedded chat shares this Window.
    private fun syncScreenshot(home: Boolean) {
        val window = activity.window
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        if (home && window.attributes.flags and flag != 0) {
            window.clearFlags(flag)
            clearedSecure = true
        } else if (!home && clearedSecure) {
            clearedSecure = false
            window.addFlags(flag)
        }
    }

    fun setForeground(value: Boolean) {
        foreground = value
        if (value) decor.invalidate() else syncScreenshot(false)
    }

    private fun restoreTitle() {
        if (titleClipped) secondTitle?.clipBounds = originalClip
        titleClipped = false
        originalClip = null
    }

    private fun load(name: String) {
        cache.get(name)?.let { show(it); return }
        val app = activity.applicationContext
        request = scope.launch {
            val bitmap = withContext(Dispatchers.IO) { runCatching { HomeBackgroundStore.read(app, name) }.getOrNull() }
            if (requested == name && bitmap != null) {
                cache.put(name, bitmap)
                show(bitmap)
            }
        }
    }

    private fun show(bitmap: Bitmap) {
        val host = overlay?.parent as? FrameLayout ?: return
        photo.setImageBitmap(bitmap)
        host.addView(photo, host.indexOfChild(overlay), FrameLayout.LayoutParams(-1, -1))
        pager?.setTag(R.id.hchat_home_background_underlay, photo)
        if (tab == 0) pager?.overlay?.add(toolbarBackdrop)
        pager?.invalidate()
        dirty = true
        decor.invalidate()
    }

    private fun applySurfaces() {
        val root = overlay ?: return
        val pages = pager ?: return
        val dark = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val base = if (dark) Color.rgb(25, 25, 25) else Color.WHITE
        val alpha = opacity * 255 / 100
        if ((photo.background as? ColorDrawable)?.color != base || photo.imageAlpha != alpha) {
            photo.setBackgroundColor(base)
            photo.imageAlpha = alpha
            pages.findViewById<View>(conversationListId)?.invalidate()
            listUnderlay.invalidate()
            toolbarBackdrop.invalidateSelf()
            pages.invalidate()
        }
        var ancestor: View? = pages
        while (ancestor != null) {
            clear(ancestor)
            if (ancestor === root) break
            ancestor = ancestor.parent as? View
        }
        // After activity recreation ViewPager can anchor *any* selected page at x=0.
        // The other children may then have negative coordinates.
        val page = (0 until pages.childCount).asSequence().map(pages::getChildAt)
            .filter { it.width > 0 && frostClass?.isInstance(it) == true }
            .minByOrNull { kotlin.math.abs(it.left - pages.scrollX - pages.paddingLeft) }
        if (page !== frosted) restoreFrost()
        if (page != null) {
            val color = getFrost?.invoke(page) as? Int
            if (color != null && color != Color.TRANSPARENT && setFrost != null) {
                frosted = page
                frostedColor = color
                setFrost.invoke(page, Color.TRANSPARENT)
                page.invalidate()
            }
            if (tab == 3) {
                page.findViewById<View>(profileStatus)?.findViewById<View>(profileStatusContent)?.let(::clear)
            }
            clearTree(page)
            val list = conversation
            val host = list?.parent as? RelativeLayout
            if (tab == 0 && list != null && host != null && listUnderlay.parent == null &&
                host.javaClass.name == "com.tencent.mm.ui.conversation.MainUIView") {
                host.addView(listUnderlay, host.indexOfChild(list), RelativeLayout.LayoutParams(-1, -1))
            }
        }
        bottom?.let { bar ->
            // Floating/hidden bottom bars save and later reinstall this very Drawable.
            // Keep its identity so either feature can be turned off first.
            hideBarBackground(bar)
            if (bar is ViewGroup) for (i in 0 until bar.childCount) {
                val row = bar.getChildAt(i)
                if (row is android.widget.LinearLayout) {
                    hideBarBackground(row)
                    for (index in 0 until row.childCount) clearTree(row.getChildAt(index))
                } else clearTree(row)
            }
        }
        root.findViewById<View>(actionId)?.let(::clearTree)
    }

    private fun hideBarBackground(view: View) {
        val drawable = view.background?.takeUnless { it is ThemeCropDrawable }?.mutate() ?: return
        if (drawable.alpha != 0) {
            barDrawables[drawable] = drawable.alpha
            drawable.alpha = 0
        }
    }

    private fun updateBar(view: View?, hidden: Boolean) {
        if (view == null) return
        if (hidden) hideDecoration(view)
        else decorations.remove(view)?.let { if (view.alpha == 0f) view.alpha = it }
    }

    private fun clearTree(view: View, inList: Boolean = false) {
        if (view.visibility != View.VISIBLE || view.width < (pager?.width ?: 0) / 2 || view.height == 0) return
        // Keep badges, avatars, icons, search controls and the floating bar's Compose tree intact.
        if (view.javaClass.name.contains("ComposeView") || view.javaClass.name == "com.tencent.mm.plugin.taskbar.ui.TaskBarView") return
        if (view.id == conversationStatus || view.id == pageStatus ||
            (view is ImageView && tab == 3 && (view.id == profileHeader || view.id == profileFooter)) ||
            view.javaClass.name == "com.tencent.mm.plugin.taskbar.ui.TaskBarBottomView") {
            hideDecoration(view)
            return
        }
        // Profile header controls use native padding and inset backgrounds for alignment.
        if (tab == 3 && (view.id == profileIdentity || view.id == profileStatus)) return
        if (tab == 0 && view.id == taskbarFooter) {
            val copy = view.findViewById<View>(taskbarTitle)
            if (copy !== secondTitle) {
                restoreTitle()
                secondTitle = copy
            }
        }
        val listChild = inList || (tab != 0 && (view is AbsListView ||
            view.javaClass.name == "com.tencent.mm.view.recyclerview.WxRecyclerView"))
        if (listChild && (tab == 2 || tab == 3) && view.id == preferenceRow) {
            // Badge text can shrink either column below the traversal's width threshold.
            for (column in preferenceColumns) view.findViewById<View>(column)?.let(::clear)
        }
        if (listChild && view is AbsListView) {
            val native = view.selector
            if (native != null && native !== selectors[view]?.installed) {
                val feedback = rowFeedback()
                selectors[view] = Surface(native, feedback)
                view.selector = feedback
            }
        }
        if (listChild && view.foreground?.isStateful == true && view.foreground !== rowForegrounds[view]?.installed) {
            val feedback = rowFeedback()
            rowForegrounds[view] = Surface(view.foreground, feedback)
            view.foreground = feedback
        }
        if (view.id == conversationListId && view is ViewGroup) setConversation(view)
        if (tab == 3 && view is AbsListView && view.id == android.R.id.list) {
            // StoryMuteView is below the pager. Keep this moving list opaque to
            // that sibling, just like the native profile page, even during recreation.
            if (surfaces[view]?.installed !== view.background || view.background == null) {
                replace(view, object : Drawable() {
                    override fun draw(canvas: Canvas) = drawPhoto(view, canvas)
                    override fun setAlpha(alpha: Int) = Unit
                    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
                    @Deprecated("Deprecated in Android") override fun getOpacity() = PixelFormat.TRANSLUCENT
                })
            }
        } else if (view is ViewGroup || view is TextView || view.javaClass == View::class.java) clear(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) clearTree(view.getChildAt(i), listChild)
    }

    private fun setConversation(list: ViewGroup?) {
        if (list === conversation) return
        titleDivider?.let { if (it.alpha == 0) it.alpha = dividerAlpha }
        (listUnderlay.parent as? ViewGroup)?.removeView(listUnderlay)
        conversation?.invalidate()
        conversation = list
        // ConversationListView.dispatchDraw uses q only for the full-width line at s + I.
        titleDivider = list?.let { runCatching { it.javaClass.getField("q").get(it) as? Paint }.getOrNull() }
        titleDivider?.let {
            dividerAlpha = it.alpha
            it.alpha = 0
        }
        list?.invalidate()
    }

    // 3220 replaces the list background during the pull animation. Draw after that
    // background and before all native rows, controls and the scrolling selector.
    fun drawConversationBackdrop(list: ViewGroup, canvas: Canvas) {
        if (list !== conversation || photo.parent == null || tab != 0) return
        // AbsListView translates this canvas during bottom overscroll. In normal
        // scrolling the fixed sibling supplies the entire wallpaper; only the pull
        // panel needs an extra draw over ConversationListView.onDraw's native fill.
        if (!listUnderlay.isLaidOut) drawPhoto(list, canvas)
        val header = list.getChildAt(0) ?: return
        if (header.javaClass.name != "com.tencent.mm.plugin.taskbar.ui.TaskBarContainer") return
        val toolbar = realToolbar ?: return
        val travel = header.height - toolbar.bottom
        if (travel <= 0 || header.bottom <= toolbar.bottom) return
        drawPhoto(list, canvas)
        // The mini-program labels are white. Reveal a shade with their panel,
        // leaving the conversation rows and the floating bar sampler below untouched.
        val reveal = ((header.bottom - toolbar.bottom).toFloat() / travel).coerceIn(0f, 1f)
        // Start the shade with the native taskbar content fade (3220 b0.T).
        // A short elastic return never reaches it.
        val fadeStart = (header.height * 0.2f + 60f) / travel
        panelShade.alpha = (140 * ((reveal - fadeStart) * 3).coerceIn(0f, 1f)).toInt()
        val footerHeight = (secondTitle?.parent as? View)?.height ?: toolbar.height
        val panelBottom = header.bottom - footerHeight
        // The footer and navigation inset are exposed as the last row slides offscreen.
        val finish = ((reveal - 0.9f) * 10).coerceIn(0f, 1f)
        val shadeBottom = panelBottom + (list.height - panelBottom) * finish
        canvas.drawRect(0f, 0f, list.width.toFloat(), shadeBottom, panelShade)
    }

    private fun updateToolbarBackdrop() {
        val toolbar = realToolbar ?: return
        val pages = pager ?: return
        toolbar.getLocationInWindow(toolbarPosition)
        pages.getLocationInWindow(pagerPosition)
        val top = toolbarPosition[1] - pagerPosition[1]
        // While the native panel is within its close distance (b0.i), the strip
        // exposed above the moving toolbar still belongs to the home wallpaper.
        val header = conversation?.getChildAt(0)
        val closeDistance = if (header?.javaClass?.name == "com.tencent.mm.plugin.taskbar.ui.TaskBarContainer") {
            header.height / 20
        } else 0
        val visible = toolbar.isShown && toolbar.alpha > 0f
        val start = if (visible && top > toolbar.top + closeDistance) top else 0
        val end = if (visible) top + toolbar.height else 0
        val bounds = toolbarBackdrop.bounds
        if (bounds.top != start || bounds.right != pages.width || bounds.bottom != end) {
            toolbarBackdrop.setBounds(0, start, pages.width, end)
            toolbarBackdrop.invalidateSelf()
        }
    }

    private fun updateRows(list: ViewGroup) {
        for (index in 0 until list.childCount) {
            val row = list.getChildAt(index) as? ViewGroup ?: continue
            if (row.id != rowId) continue
            clear(row)
            val body = row.getChildAt(0)
            if (body?.id == rowBodyId) clear(body)
        }
    }

    private fun drawPhoto(target: View, canvas: Canvas) {
        photo.getLocationInWindow(photoPosition)
        target.getLocationInWindow(listPosition)
        val save = canvas.save()
        canvas.translate((photoPosition[0] - listPosition[0] + (if (target === conversation) target.scrollX else 0)).toFloat(),
            (photoPosition[1] - listPosition[1] + (if (target === conversation) target.scrollY else 0)).toFloat())
        photo.draw(canvas)
        canvas.restoreToCount(save)
    }

    private fun hideDecoration(view: View) {
        if (view.alpha == 0f) return
        decorations[view] = view.alpha
        view.alpha = 0f
    }

    private fun clear(view: View) {
        val original = view.background ?: return
        if (surfaces[view]?.installed === original || original is ColorDrawable && original.alpha == 0) return
        // A ColorDrawable placeholder can be recolored in place by WeChat's
        // setBackgroundColor(). A state list lets us detect and retain the new background.
        val feedback = if (tab == 0 && view.id == rowBodyId) false else original.isStateful || view.id == rowId
        val replacement = if (feedback) rowFeedback() else StateListDrawable().apply {
            addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
        }
        replace(view, replacement)
    }

    private fun rowFeedback(): StateListDrawable {
        val night = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val tint = if (night) 0x22ffffff else 0x14000000
        return StateListDrawable().apply {
            for (state in intArrayOf(android.R.attr.state_pressed, android.R.attr.state_focused,
                android.R.attr.state_selected, android.R.attr.state_activated)) {
                addState(intArrayOf(state), ColorDrawable(tint))
            }
            addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
        }
    }

    private fun refreshRowStyles() {
        // Adapters can replace a background on touch-down without triggering layout.
        surfaces.forEach { (view, surface) ->
            if (view.background !== surface.installed && view.isAttachedToWindow) clear(view)
        }
    }

    private fun replace(view: View, replacement: Drawable) {
        surfaces[view] = Surface(view.background, replacement)
        setBackgroundKeepingPadding(view, replacement)
    }

    private fun setBackgroundKeepingPadding(view: View, drawable: Drawable?) {
        val relative = view.isPaddingRelative
        val start = if (relative) view.paddingStart else view.paddingLeft
        val end = if (relative) view.paddingEnd else view.paddingRight
        val top = view.paddingTop
        val bottom = view.paddingBottom
        view.background = drawable
        if (relative) view.setPaddingRelative(start, top, end, bottom)
        else view.setPadding(start, top, end, bottom)
    }

    private fun restoreFrost() {
        frosted?.let {
            if (getFrost?.invoke(it) == Color.TRANSPARENT) setFrost?.invoke(it, frostedColor)
            it.invalidate()
        }
        frosted = null
    }

    private fun hide() {
        request?.cancel()
        requested = ""
        pager?.let { pages ->
            pages.overlay.remove(toolbarBackdrop)
            toolbarBackdrop.setBounds(0, 0, 0, 0)
            if (pages.getTag(R.id.hchat_home_background_underlay) === photo) {
                pages.setTag(R.id.hchat_home_background_underlay, null)
                pages.invalidate()
            }
        }
        (photo.parent as? ViewGroup)?.removeView(photo)
        photo.setImageDrawable(null)
        restoreTitle()
        secondTitle = null
        setConversation(null)
        surfaces.forEach { (view, surface) ->
            if (view.background === surface.installed) setBackgroundKeepingPadding(view, surface.original)
        }
        surfaces.clear()
        selectors.forEach { (list, surface) -> if (list.selector === surface.installed) list.selector = surface.original }
        selectors.clear()
        rowForegrounds.forEach { (view, surface) -> if (view.foreground === surface.installed) view.foreground = surface.original }
        rowForegrounds.clear()
        decorations.forEach { (view, alpha) -> if (view.alpha == 0f) view.alpha = alpha }
        decorations.clear()
        barDrawables.forEach { (drawable, alpha) -> if (drawable.alpha == 0) drawable.alpha = alpha }
        barDrawables.clear()
        restoreFrost()
    }

    fun close() {
        val observer = decor.viewTreeObserver
        if (observer.isAlive) {
            observer.removeOnGlobalLayoutListener(layout)
            observer.removeOnScrollChangedListener(scroll)
            observer.removeOnPreDrawListener(this)
        }
        syncScreenshot(false)
        chatLayers.configure(null, 0)
        chatImage = null
        scope.cancel()
        hide()
        cache.evictAll()
    }
}
