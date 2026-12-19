package me.magnum.melonds.ui.emulator.input.componentbuilder

import android.content.Context
import android.view.View
import me.magnum.melonds.R
import me.magnum.melonds.domain.model.layout.LayoutComponent
import me.magnum.melonds.ui.common.LayoutComponentViewBuilder
import me.magnum.melonds.ui.emulator.input.skin.ButtonSkin
import me.magnum.melonds.ui.emulator.input.view.ToggleableImageView

class ToggleableSingleButtonLayoutComponentViewBuilder(
    private val layoutComponent: LayoutComponent,
    private val skin: ButtonSkin = ButtonSkin.EMPTY,
    private val pressEffectEnabled: Boolean = true,
) : LayoutComponentViewBuilder() {

    override fun build(context: Context): View {
        return ToggleableImageView(context).apply {
            val drawables = getToggleableImageViewDrawables()
            enabledDrawable = drawables.first
            disabledDrawable = drawables.second
            // Skin images: <name>.png when on, <name>_off.png when off
            enabledImage = skin.normalImage(layoutComponent)
            disabledImage = skin.normalImage(layoutComponent, "_off") ?: enabledImage
            this.pressEffectEnabled = this@ToggleableSingleButtonLayoutComponentViewBuilder.pressEffectEnabled
        }
    }

    override fun getAspectRatio() = 1f

    private fun getToggleableImageViewDrawables(): Pair<Int?, Int?> {
        return when (layoutComponent) {
            LayoutComponent.BUTTON_FAST_FORWARD_TOGGLE -> R.drawable.button_fast_forward to R.drawable.button_fast_forward_disabled
            LayoutComponent.BUTTON_MICROPHONE_TOGGLE -> R.drawable.button_microphone to R.drawable.button_microphone_disabled
            LayoutComponent.BUTTON_TOGGLE_SOFT_INPUT -> R.drawable.ic_touch_enabled to R.drawable.ic_touch_disabled
            else -> null to null
        }
    }
}
