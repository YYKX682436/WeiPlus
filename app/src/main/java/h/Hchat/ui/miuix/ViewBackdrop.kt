package h.Hchat.ui.miuix

import android.view.View
import android.view.ViewTreeObserver
import h.Hchat.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import top.yukonga.miuix.kmp.blur.Backdrop
import kotlin.math.round

/** Captures a native Android [View] for use by the Compose blur pipeline. */
@Composable
fun rememberViewBackdrop(sourceView: View): ViewBackdrop {
    val graphicsLayer = rememberGraphicsLayer()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val backdrop = remember(graphicsLayer) { ViewBackdrop(graphicsLayer) }
    backdrop.sourceView = sourceView
    backdrop.density = density
    backdrop.layoutDirection = layoutDirection

    DisposableEffect(sourceView) {
        val observer = sourceView.viewTreeObserver
        var previousUnderlay: View? = null
        val listener = ViewTreeObserver.OnPreDrawListener {
            val underlay = sourceView.getTag(R.id.hchat_home_background_underlay) as? View
            if (sourceView.isDirty || underlay !== previousUnderlay || underlay?.isDirty == true) backdrop.bumpVersion()
            previousUnderlay = underlay
            true
        }
        observer.addOnPreDrawListener(listener)
        onDispose {
            (if (observer.isAlive) observer else sourceView.viewTreeObserver)
                .removeOnPreDrawListener(listener)
        }
    }
    return backdrop
}

@Stable
class ViewBackdrop internal constructor(
    private val graphicsLayer: GraphicsLayer
) : Backdrop {
    internal var sourceView: View? = null
    internal var density: Density = Density(1f)
    internal var layoutDirection: LayoutDirection = LayoutDirection.Ltr
    private var version by mutableIntStateOf(0)
    private val sourceLocation = IntArray(2)
    private val underlayLocation = IntArray(2)

    override val isCoordinatesDependent: Boolean = true

    override var offsetResidualX: Float = 0f
        private set

    override var offsetResidualY: Float = 0f
        private set

    internal fun bumpVersion() {
        version++
    }

    private fun recordSource(): Boolean {
        val view = sourceView ?: return false
        val width = view.width
        val height = view.height
        if (width <= 0 || height <= 0) return false

        graphicsLayer.record(density, layoutDirection, IntSize(width, height)) {
            drawIntoCanvas { canvas ->
                val nativeCanvas = canvas.nativeCanvas
                // The full-window photo sits behind the pager and is outside view.draw().
                // Record it in pager coordinates, then draw the scrolling native rows over it.
                val underlay = view.getTag(R.id.hchat_home_background_underlay) as? View
                if (underlay != null && underlay.isAttachedToWindow) {
                    underlay.getLocationInWindow(underlayLocation)
                    view.getLocationInWindow(sourceLocation)
                    val save = nativeCanvas.save()
                    nativeCanvas.translate((underlayLocation[0] - sourceLocation[0]).toFloat(),
                        (underlayLocation[1] - sourceLocation[1]).toFloat())
                    underlay.draw(nativeCanvas)
                    nativeCanvas.restoreToCount(save)
                }
                val saveCount = nativeCanvas.save()
                nativeCanvas.translate(-view.scrollX.toFloat(), -view.scrollY.toFloat())
                view.draw(nativeCanvas)
                nativeCanvas.restoreToCount(saveCount)
            }
        }
        return true
    }

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Int
    ) {
        @Suppress("UNUSED_EXPRESSION") version
        val view = sourceView ?: return
        val barCoordinates = coordinates ?: return
        recordSource()

        val barInWindow = barCoordinates.positionInWindow()
        // A pressed pill scales around its center. Sample in window coordinates,
        // then undo that scale just as LayerBackdrop does for the icon layer.
        val span = if (layerBlock != null) barCoordinates.localToWindow(
            Offset(barCoordinates.size.width.toFloat(), barCoordinates.size.height.toFloat())
        ) - barInWindow else Offset.Zero
        val inverseX = if (span.x > 0f) barCoordinates.size.width / span.x else 1f
        val inverseY = if (span.y > 0f) barCoordinates.size.height / span.y else 1f
        val viewLocation = IntArray(2).also(view::getLocationInWindow)
        val offsetX = barInWindow.x - viewLocation[0]
        val offsetY = barInWindow.y - viewLocation[1]

        scale(inverseX, inverseY, Offset.Zero) {
            if (downscaleFactor > 1) {
                val inverse = 1f / downscaleFactor
                val scaledX = offsetX * inverse
                val scaledY = offsetY * inverse
                val roundedX = round(scaledX * 0.5f).toInt().toFloat() * 2f
                val roundedY = round(scaledY * 0.5f).toInt().toFloat() * 2f
                offsetResidualX = (scaledX - roundedX) * downscaleFactor
                offsetResidualY = (scaledY - roundedY) * downscaleFactor
                translate(-roundedX, -roundedY) {
                    scale(inverse, inverse, Offset.Zero) {
                        drawLayer(graphicsLayer)
                    }
                }
            } else {
                offsetResidualX = 0f
                offsetResidualY = 0f
                translate(-offsetX, -offsetY) {
                    drawLayer(graphicsLayer)
                }
            }
        }
    }
}
