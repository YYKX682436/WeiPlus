package h.Hchat.hooks.items.homebackground

import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.Drawable
import android.view.View
import kotlinx.coroutines.*

/** Immutable files can finish decoding after a window or selection has changed. */
internal class ThemePicture(private val store: ThemeImageStore, private val view: View) {
    private var request: Job? = null
    private var name = ""
    var bitmap: Bitmap? = null
        private set

    fun select(next: String, changed: () -> Unit) {
        if (next == name) return
        clear()
        name = next
        changed()
        if (next.isEmpty()) return
        request = CoroutineScope(Dispatchers.Main.immediate).launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.read(view.context.applicationContext, next) }.getOrNull() }
            if (name == next) {
                bitmap = result
                changed()
            }
        }
    }

    fun clear() {
        request?.cancel()
        request = null
        name = ""
        bitmap = null
    }
}

internal fun View.themeBase(): Int {
    val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    return if (night) Color.rgb(28, 28, 28) else Color.WHITE
}

internal class ThemeCropDrawable(
    private val bitmap: Bitmap, percent: Int, private val radius: Float = 0f,
    private val base: Int = Color.TRANSPARENT
) : Drawable() {
    private val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        shader = this@ThemeCropDrawable.shader
        alpha = percent.coerceIn(0, 100) * 255 / 100
    }
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = base }
    private val area = RectF()

    override fun onBoundsChange(bounds: Rect) {
        area.set(bounds)
        val scale = maxOf(area.width() / bitmap.width, area.height() / bitmap.height)
        shader.setLocalMatrix(Matrix().apply {
            setScale(scale, scale)
            postTranslate(area.centerX() - bitmap.width * scale / 2, area.centerY() - bitmap.height * scale / 2)
        })
    }

    override fun draw(canvas: Canvas) {
        if (base != Color.TRANSPARENT) canvas.drawRoundRect(area, radius, radius, basePaint)
        canvas.drawRoundRect(area, radius, radius, paint)
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun getAlpha() = paint.alpha
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
    @Deprecated("Deprecated in Android") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Preserve host padding and only roll back the drawable we installed. */
internal class ThemeSurface(val view: View) {
    private var original: Drawable? = null
    var installed: Drawable? = null
        private set

    fun apply(next: Drawable) {
        if (view.background !== installed || installed == null) original = view.background
        if (view.background !== next) set(next)
        installed = next
    }

    fun enforce() {
        installed?.let { if (view.background !== it) apply(it) }
    }

    fun restore() {
        if (installed != null && view.background === installed) set(original)
        installed = null
        original = null
    }

    private fun set(value: Drawable?) {
        val left = view.paddingLeft
        val top = view.paddingTop
        val right = view.paddingRight
        val bottom = view.paddingBottom
        view.background = value
        view.setPadding(left, top, right, bottom)
    }
}
