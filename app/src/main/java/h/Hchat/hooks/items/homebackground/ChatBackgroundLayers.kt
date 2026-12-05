package h.Hchat.hooks.items.homebackground

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View

/** WeChat 3220 t2.xml puts the wallpaper inside bk_, below the message list.
 * The toolbar and status inset are outside that host. Paint one viewport across all three. */
internal class ChatBackgroundLayers(private val decor: View, private val standalone: Boolean) {
    private fun id(name: String) = decor.resources.getIdentifier(name, "id", decor.context.packageName)
    private val chatLayout = id("bkb")
    private val wallpaperFrame = id("bk_")
    private val stripId = id("bfp")
    private var strip: ThemeSurface? = null
    private val rowIds = listOf(id("bl8"), id("bl9"))
    private var rows = emptyList<ThemeSurface>()
    private val stripLayer = Slice()
    private val gestureLayer = Slice()
    private var gestureVisible = false
    private val titleContent = id("cob")
    private val actionBar = id("ei")
    private var origin: View? = null
    private var statusHost: View? = null
    private var title: View? = null
    private var frame: View? = null
    private var previousTitle: Drawable? = null
    private var image: Bitmap? = null
    private var imageAlpha = 0
    private val originAt = IntArray(2)
    private val at = IntArray(2)
    private val messageLayer = Slice()
    private val titleLayer = Slice()
    private val statusLayer = Slice()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var base = Color.WHITE

    fun configure(bitmap: Bitmap?, value: Int) {
        val alpha = value * 255 / 100
        if (image === bitmap && imageAlpha == alpha) return
        image = bitmap
        imageAlpha = alpha
        if (bitmap == null) detach()
        invalidate()
        decor.invalidate()
    }

    private fun invalidate() {
        gestureLayer.invalidateSelf()
        stripLayer.invalidateSelf()
        messageLayer.invalidateSelf()
        titleLayer.invalidateSelf()
        statusLayer.invalidateSelf()
    }

    fun update(container: View?, sharedWithHome: Boolean = false): Boolean {
        if (image == null || container == null) {
            setStatusHost(null)
            showGesture(false)
            return false
        }
        if (origin?.isAttachedToWindow != true || title?.isAttachedToWindow != true || frame?.isAttachedToWindow != true) {
            detach()
            val layout = container.findViewById<View>(chatLayout) ?: return false
            val bar = container.findViewById<View>(actionBar) ?: return false
            val controls = bar.findViewById<View>(titleContent) ?: return false
            val content = layout.findViewById<View>(wallpaperFrame) ?: return false
            origin = if (standalone) decor else layout
            title = controls
            frame = content
            content.overlay.add(messageLayer)
        }
        val root = origin ?: return false
        val controls = title ?: return false
        val content = frame ?: return false
        if (!root.isShown) {
            setStatusHost(null)
            showGesture(false)
            return false
        }
        // Shared wallpaper stays fixed under system icons while chat slides in/out.
        // With a separate image its status strip travels with the incoming chat instead.
        setStatusHost(if (sharedWithHome) decor else root)
        if (controls.background !== titleLayer) {
            previousTitle = controls.background
            controls.background = titleLayer
        }
        val night = decor.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val color = if (night) Color.rgb(25, 25, 25) else Color.WHITE
        if (base != color) { base = color; invalidate() }
        root.getLocationInWindow(originAt)
        controls.getLocationInWindow(at)
        val inset = (at[1] - originAt[1]).coerceIn(0, root.height)
        titleLayer.place(controls.width, controls.height, at[0] - originAt[0], inset)
        // Keep the crop fixed when the keyboard resizes the message viewport.
        content.getLocationInWindow(at)
        messageLayer.place(content.width, content.height, at[0] - originAt[0], at[1] - originAt[1])
        // The 3220 input strip is a sibling below the message wallpaper (ss.xml).
        if (strip?.view?.isAttachedToWindow != true) {
            restoreStrip()
            val host = container.findViewById<View>(chatLayout)
            strip = host?.findViewById<View>(stripId)?.let(::ThemeSurface)
            rows = rowIds.mapNotNull { id -> strip?.view?.findViewById<View>(id)?.let(::ThemeSurface) }
            rows.forEach { it.apply(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)) }
        }
        strip?.let { surface ->
            val host = surface.view
            host.setTag(h.Hchat.R.id.hchat_input_blend, true)
            surface.apply(stripLayer)
            rows.forEach { it.enforce() }
            host.getLocationInWindow(at)
            stripLayer.place(host.width, host.height, at[0] - originAt[0], at[1] - originAt[1])
        }
        val insetBottom = decor.rootWindowInsets?.stableInsetBottom ?: 0
        val row = rows.lastOrNull()?.view
        row?.getLocationInWindow(at)
        val bottom = decor.height - insetBottom
        val nearGesture = row != null && row.isShown && kotlin.math.abs(at[1] + row.height - bottom) < 16 * decor.resources.displayMetrics.density
        showGesture(nearGesture && insetBottom in 1..(32 * decor.resources.displayMetrics.density).toInt())
        if (gestureVisible) {
            gestureLayer.place(decor.width, insetBottom, -originAt[0], bottom - originAt[1])
            gestureLayer.setBounds(0, bottom, decor.width, decor.height)
        }
        statusLayer.place(statusHost?.width ?: 0, inset, 0, 0)
        return true
    }

    private fun showGesture(show: Boolean) {
        if (gestureVisible == show) return
        gestureVisible = show
        if (show) decor.overlay.add(gestureLayer) else decor.overlay.remove(gestureLayer)
    }

    private fun setStatusHost(host: View?) {
        if (statusHost === host) return
        statusHost?.overlay?.remove(statusLayer)
        statusHost = host
        host?.overlay?.add(statusLayer)
    }

    private fun restoreStrip() {
        strip?.view?.setTag(h.Hchat.R.id.hchat_input_blend, null)
        rows.forEach { it.restore() }
        rows = emptyList()
        strip?.restore()
        strip = null
    }

    fun detach() {
        setStatusHost(null)
        restoreStrip()
        showGesture(false)
        frame?.overlay?.remove(messageLayer)
        title?.let { if (it.background === titleLayer) it.background = previousTitle }
        origin = null
        frame = null
        title = null
        previousTitle = null
    }

    private inner class Slice : Drawable() {
        private val destination = RectF()
        fun place(width: Int, height: Int, x: Int, y: Int) {
            val bitmap = image ?: return
            val scale = maxOf(decor.width.toFloat() / bitmap.width, decor.height.toFloat() / bitmap.height)
            val w = bitmap.width * scale
            val h = bitmap.height * scale
            val left = (decor.width - w) / 2f - x
            val top = (decor.height - h) / 2f - y
            if (destination.left != left || destination.top != top || destination.right != left + w ||
                destination.bottom != top + h || bounds.width() != width || bounds.height() != height) {
                destination.set(left, top, left + w, top + h)
                setBounds(0, 0, width, height)
                invalidateSelf()
            }
        }
        override fun draw(canvas: Canvas) {
            val bitmap = image ?: return
            if (bounds.isEmpty) return
            val save = canvas.save()
            canvas.clipRect(bounds)
            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            canvas.drawColor(base)
            paint.alpha = imageAlpha
            canvas.drawBitmap(bitmap, null, destination, paint)
            canvas.restoreToCount(save)
        }
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        @Deprecated("Deprecated in Android") override fun getOpacity() = PixelFormat.OPAQUE
    }
}
