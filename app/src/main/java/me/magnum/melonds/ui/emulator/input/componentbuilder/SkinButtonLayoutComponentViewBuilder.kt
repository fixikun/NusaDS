package me.magnum.melonds.ui.emulator.input.componentbuilder

import android.content.Context
import android.view.View
import me.magnum.melonds.domain.model.Input
import me.magnum.melonds.domain.model.layout.LayoutComponent
import me.magnum.melonds.ui.common.LayoutComponentViewBuilder
import me.magnum.melonds.ui.common.componentbuilders.SingleButtonLayoutComponentViewBuilder
import me.magnum.melonds.ui.emulator.input.skin.ButtonSkin
import me.magnum.melonds.ui.emulator.input.view.SkinButtonView

/**
 * Builds in-game buttons that use the selected [ButtonSkin] and show press feedback.
 */
class SkinButtonLayoutComponentViewBuilder(
    private val layoutComponent: LayoutComponent,
    private val skin: ButtonSkin,
    private val pressEffectEnabled: Boolean,
) : LayoutComponentViewBuilder() {

    override fun build(context: Context): View {
        return SkinButtonView(context).apply {
            val skinImage = skin.normalImage(layoutComponent)
            if (skinImage != null) {
                setNormalImage(skinImage)
            } else {
                val resource = SingleButtonLayoutComponentViewBuilder.getInputDrawable(layoutComponent)
                if (resource != -1) setImageResource(resource)
            }
            pressedImage = skin.pressedImage(layoutComponent)
            this.pressEffectEnabled = this@SkinButtonLayoutComponentViewBuilder.pressEffectEnabled
            clusterInputs = when (layoutComponent) {
                LayoutComponent.DPAD -> SkinButtonView.ClusterInputs(top = Input.UP, left = Input.LEFT, bottom = Input.DOWN, right = Input.RIGHT)
                LayoutComponent.BUTTONS -> SkinButtonView.ClusterInputs(top = Input.X, left = Input.Y, bottom = Input.B, right = Input.A)
                else -> null
            }
        }
    }

    override fun getAspectRatio() = 1f
}
