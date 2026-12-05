package h.Hchat.hooks.items.custombottombar

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import h.Hchat.hooks.items.homebackground.*

internal object BottomBarImageStore : ThemeImageStore(
    CustomBottomBarSettings.PREFS_NAME, "hchat_bottom_bar_background", listOf("底栏背景图"), 1440
) {
    const val OPACITY = "background_opacity"
    fun selection(view: android.content.Context): BottomBarPictureConfig {
        val prefs = prefs(view)
        return BottomBarPictureConfig(images(prefs).first(), prefs.getInt(OPACITY, 100).coerceIn(0, 100))
    }
}

internal data class BottomBarPictureConfig(val image: String, val opacity: Int)

internal class BottomBarPicture(private val view: View, private val nativeBar: ViewGroup? = null) {
    private val picture = ThemePicture(BottomBarImageStore, view)
    private val surface = ThemeSurface(view)
    private var row: ThemeSurface? = null
    private val clear = StateListDrawable().apply { addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT)) }
    private var config: BottomBarPictureConfig? = null

    fun configure(next: BottomBarPictureConfig) {
        if (config == next) return
        config = next
        picture.select(next.image.takeIf { next.opacity > 0 }.orEmpty(), ::apply)
        apply()
    }

    private fun apply() {
        val bitmap = picture.bitmap
        if (bitmap == null) {
            row?.restore()
            row = null
            surface.restore()
        } else {
            surface.apply(ThemeCropDrawable(bitmap, config?.opacity ?: 100))
            enforce()
        }
    }
    fun enforce() {
        if (picture.bitmap == null) return
        surface.enforce()
        // LauncherUIBottomTabView.c() adds an opaque horizontal LinearLayout
        // between the full-height background and its four native buttons.
        val bar = nativeBar ?: return
        if (row?.view?.parent !== bar) {
            row?.restore()
            val container = (0 until bar.childCount).map(bar::getChildAt).filterIsInstance<LinearLayout>().firstOrNull()
            row = container?.let(::ThemeSurface)
        }
        row?.apply(clear)
    }

    fun close() { picture.clear(); apply(); config = null }
}
