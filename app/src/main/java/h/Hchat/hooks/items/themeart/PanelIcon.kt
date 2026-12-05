package h.Hchat.hooks.items.themeart

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import h.Hchat.R
import kotlin.math.roundToInt

// AppGrid's WeImageView tints its entire icon. Draw within its non-clickable
// parent overlay to keep the uploaded colors and the original grid hit targets.
internal class PanelIcon private constructor(private val view: ImageView, val image: Bitmap,
    private val host: ViewGroup) : View.OnLayoutChangeListener {
    private val originalAlpha = view.alpha
    private val art = BitmapDrawable(view.resources, image).apply { isFilterBitmap = true }

    init {
        view.alpha = 0f
        host.overlay.add(art)
        view.addOnLayoutChangeListener(this)
        position()
    }

    private fun position() {
        val edge = minOf(view.width, view.height, (32 * view.resources.displayMetrics.density).roundToInt())
        val scale = edge.toFloat() / maxOf(image.width, image.height)
        val width = (scale * image.width).roundToInt()
        val height = (scale * image.height).roundToInt()
        val left = view.left + (view.width - width) / 2
        val top = view.top + (view.height - height) / 2
        art.setBounds(left, top, left + width, top + height)
    }
    override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) = position()

    companion object {
        fun apply(view: ImageView, bitmap: Bitmap?) {
            val old = view.getTag(R.id.hchat_panel_art) as? PanelIcon
            if (old?.image === bitmap) return
            clear(view)
            val parent = view.parent as? ViewGroup ?: return
            if (bitmap != null && view.visibility == View.VISIBLE) view.setTag(R.id.hchat_panel_art, PanelIcon(view, bitmap, parent))
        }

        fun clear(view: ImageView) {
            val old = view.getTag(R.id.hchat_panel_art) as? PanelIcon ?: return
            old.host.overlay.remove(old.art)
            view.removeOnLayoutChangeListener(old)
            if (view.alpha == 0f) view.alpha = old.originalAlpha
            view.setTag(R.id.hchat_panel_art, null)
        }
    }
}
