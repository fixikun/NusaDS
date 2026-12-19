package me.magnum.melonds.ui.emulator.input.view

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.AttributeSet

class ToggleableImageView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : SkinButtonView(context, attrs) {

    var enabledDrawable: Int? = null
    var disabledDrawable: Int? = null

    /** Skin images, used instead of [enabledDrawable] and [disabledDrawable] when set. */
    var enabledImage: Drawable? = null
    var disabledImage: Drawable? = null

    fun setToggleState(enabled: Boolean) {
        val image = if (enabled) enabledImage else disabledImage
        if (image != null) {
            setImageDrawable(image)
            return
        }
        val drawable = if (enabled) enabledDrawable else disabledDrawable
        if (drawable != null) {
            setImageResource(drawable)
        }
    }
}
