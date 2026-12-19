package me.magnum.melonds.ui.emulator.input.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatImageView
import me.magnum.melonds.domain.model.Input

/**
 * Image view for on-screen buttons that reacts when it is pressed. Two modes:
 *
 * - With a pressed image (from a button skin) the view swaps to it while held, like Pizza Boy skins. For the D-pad
 *   and A/B/X/Y clusters only the wedge of the pressed image that belongs to the pressed input is drawn.
 * - Without one, a built-in effect is used: single buttons shrink slightly and darken, cluster buttons show a glow
 *   on the pressed side.
 */
open class SkinButtonView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : AppCompatImageView(context, attrs), PressFeedbackView {

    private companion object {
        const val PRESSED_SCALE = 0.9f
        const val PRESS_ANIMATION_MS = 60L
        const val RELEASE_ANIMATION_MS = 110L
        val PRESSED_TINT = PorterDuffColorFilter(0x55000000, PorterDuff.Mode.SRC_ATOP)
    }

    /** Inputs at the top, left, bottom and right of a cluster image, or null for a single button. */
    var clusterInputs: ClusterInputs? = null

    var pressedImage: Drawable? = null
    var pressEffectEnabled = true

    private var normalImage: Drawable? = null
    private val pressedInputs = mutableSetOf<Input>()
    private val clipPath = Path()
    private val contentRect = Rect()
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    data class ClusterInputs(val top: Input, val left: Input, val bottom: Input, val right: Input)

    fun setNormalImage(drawable: Drawable?) {
        normalImage = drawable
        setImageDrawable(drawable)
    }

    override fun onPressedInputsChanged(inputs: Collection<Input>) {
        val wasPressed = pressedInputs.isNotEmpty()
        pressedInputs.clear()
        pressedInputs.addAll(inputs)
        val isPressed = pressedInputs.isNotEmpty()

        if (clusterInputs == null && wasPressed != isPressed) {
            updateSingleButtonState(isPressed)
        }
        invalidate()
    }

    private fun updateSingleButtonState(isPressed: Boolean) {
        val pressed = pressedImage
        if (pressed != null) {
            super.setImageDrawable(if (isPressed) pressed else normalImage ?: drawable)
            return
        }
        if (!pressEffectEnabled) return

        colorFilter = if (isPressed) PRESSED_TINT else null
        val scale = if (isPressed) PRESSED_SCALE else 1f
        animate().cancel()
        animate()
            .scaleX(scale)
            .scaleY(scale)
            .setDuration(if (isPressed) PRESS_ANIMATION_MS else RELEASE_ANIMATION_MS)
            .start()
    }

    override fun setImageDrawable(drawable: Drawable?) {
        // Remember the latest normal image (toggle buttons change it at runtime) unless it is the pressed image
        if (drawable !== pressedImage) normalImage = drawable
        super.setImageDrawable(drawable)
    }

    override fun setImageResource(resId: Int) {
        super.setImageResource(resId)
        normalImage = drawable
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cluster = clusterInputs ?: return
        if (pressedInputs.isEmpty()) return

        // Cluster images are square and centred (fitCenter with a 1:1 aspect ratio)
        val size = minOf(width - paddingLeft - paddingRight, height - paddingTop - paddingBottom)
        if (size <= 0) return
        val left = paddingLeft + (width - paddingLeft - paddingRight - size) / 2
        val top = paddingTop + (height - paddingTop - paddingBottom - size) / 2
        contentRect.set(left, top, left + size, top + size)

        pressedInputs.forEach { input ->
            val side = when (input) {
                cluster.top -> Side.TOP
                cluster.left -> Side.LEFT
                cluster.bottom -> Side.BOTTOM
                cluster.right -> Side.RIGHT
                else -> return@forEach
            }
            val pressed = pressedImage
            if (pressed != null) {
                drawPressedWedge(canvas, pressed, side)
            } else if (pressEffectEnabled) {
                drawGlow(canvas, side)
            }
        }
    }

    private enum class Side { TOP, LEFT, BOTTOM, RIGHT }

    private fun drawPressedWedge(canvas: Canvas, image: Drawable, side: Side) {
        val r = contentRect
        val cx = r.exactCenterX()
        val cy = r.exactCenterY()
        clipPath.reset()
        clipPath.moveTo(cx, cy)
        when (side) {
            Side.TOP -> { clipPath.lineTo(r.left.toFloat(), r.top.toFloat()); clipPath.lineTo(r.right.toFloat(), r.top.toFloat()) }
            Side.RIGHT -> { clipPath.lineTo(r.right.toFloat(), r.top.toFloat()); clipPath.lineTo(r.right.toFloat(), r.bottom.toFloat()) }
            Side.BOTTOM -> { clipPath.lineTo(r.right.toFloat(), r.bottom.toFloat()); clipPath.lineTo(r.left.toFloat(), r.bottom.toFloat()) }
            Side.LEFT -> { clipPath.lineTo(r.left.toFloat(), r.bottom.toFloat()); clipPath.lineTo(r.left.toFloat(), r.top.toFloat()) }
        }
        clipPath.close()

        canvas.save()
        canvas.clipPath(clipPath)
        image.bounds = r
        image.draw(canvas)
        canvas.restore()
    }

    private fun drawGlow(canvas: Canvas, side: Side) {
        val r = contentRect
        val size = r.width().toFloat()
        // Button centres in the default cluster images sit about a third of the way in from each edge
        val offset = size * 0.30f
        val (gx, gy) = when (side) {
            Side.TOP -> r.exactCenterX() to r.top + offset
            Side.BOTTOM -> r.exactCenterX() to r.bottom - offset
            Side.LEFT -> r.left + offset to r.exactCenterY()
            Side.RIGHT -> r.right - offset to r.exactCenterY()
        }
        val radius = size * 0.22f
        glowPaint.shader = RadialGradient(gx, gy, radius, intArrayOf(0x99FFFFFF.toInt(), 0x33FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(gx, gy, radius, glowPaint)
    }
}

/**
 * Implemented by views that show feedback for the inputs currently held on them.
 */
interface PressFeedbackView {
    fun onPressedInputsChanged(inputs: Collection<Input>)
}
