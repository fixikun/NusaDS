package me.magnum.melonds.ui.emulator.input.skin

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.preference.PreferenceManager
import me.magnum.melonds.domain.model.layout.LayoutComponent

/**
 * A button skin is a folder of PNG images, one pair per button, in the style of Pizza Boy skins:
 *
 * - `<name>.png`: the button as it normally looks
 * - `<name>_pressed.png`: the button while it is held down (optional)
 *
 * Names: `dpad`, `buttons` (A/B/X/Y), `l`, `r`, `start`, `select`, `lid`, `pause`, `fast_forward`, `reset`,
 * `swap_screens`, `quick_save`, `quick_load`, `rewind`, `microphone`, `toggle_input`.
 *
 * For `dpad` and `buttons` the pressed image covers the whole cluster; only the part of it that belongs to the
 * pressed direction or button is shown. Missing images fall back to the default NusaDS buttons, and a missing
 * pressed image falls back to the built-in press effect.
 */
class ButtonSkin private constructor(private val images: Map<String, Drawable>) {

    companion object {
        private const val TAG = "ButtonSkin"
        const val PREF_SKIN_DIRECTORY = "input_button_skin_dir"
        const val PREF_PRESS_EFFECT = "input_button_press_effect"

        val EMPTY = ButtonSkin(emptyMap())

        fun skinName(component: LayoutComponent): String? {
            return when (component) {
                LayoutComponent.DPAD -> "dpad"
                LayoutComponent.BUTTONS -> "buttons"
                LayoutComponent.BUTTON_L -> "l"
                LayoutComponent.BUTTON_R -> "r"
                LayoutComponent.BUTTON_START -> "start"
                LayoutComponent.BUTTON_SELECT -> "select"
                LayoutComponent.BUTTON_HINGE -> "lid"
                LayoutComponent.BUTTON_PAUSE -> "pause"
                LayoutComponent.BUTTON_FAST_FORWARD_TOGGLE -> "fast_forward"
                LayoutComponent.BUTTON_RESET -> "reset"
                LayoutComponent.BUTTON_SWAP_SCREENS -> "swap_screens"
                LayoutComponent.BUTTON_QUICK_SAVE -> "quick_save"
                LayoutComponent.BUTTON_QUICK_LOAD -> "quick_load"
                LayoutComponent.BUTTON_REWIND -> "rewind"
                LayoutComponent.BUTTON_MICROPHONE_TOGGLE -> "microphone"
                LayoutComponent.BUTTON_TOGGLE_SOFT_INPUT -> "toggle_input"
                LayoutComponent.TOP_SCREEN, LayoutComponent.BOTTOM_SCREEN -> null
            }
        }

        fun isPressEffectEnabled(context: Context): Boolean {
            return PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PREF_PRESS_EFFECT, true)
        }

        /**
         * Loads the skin folder selected in the input settings. Returns [EMPTY] when none is set or it can't be read.
         */
        fun loadFromPreferences(context: Context): ButtonSkin {
            val directory = PreferenceManager.getDefaultSharedPreferences(context)
                .getStringSet(PREF_SKIN_DIRECTORY, null)
                ?.firstOrNull()
                ?.toUri()
                ?: return EMPTY
            return load(context, directory)
        }

        fun load(context: Context, directoryUri: Uri): ButtonSkin {
            return try {
                val directory = DocumentFile.fromTreeUri(context, directoryUri) ?: return EMPTY
                val images = mutableMapOf<String, Drawable>()
                directory.listFiles().forEach { file ->
                    val name = file.name ?: return@forEach
                    if (!file.isFile || !name.endsWith(".png", ignoreCase = true)) return@forEach
                    val bitmap = context.contentResolver.openInputStream(file.uri)?.use { BitmapFactory.decodeStream(it) } ?: return@forEach
                    images[name.substringBeforeLast('.').lowercase()] = BitmapDrawable(context.resources, bitmap)
                }
                ButtonSkin(images)
            } catch (e: Exception) {
                Log.w(TAG, "Could not load button skin from $directoryUri", e)
                EMPTY
            }
        }
    }

    fun normalImage(component: LayoutComponent, suffix: String = ""): Drawable? {
        val name = skinName(component) ?: return null
        return images["$name$suffix"]?.constantState?.newDrawable()?.mutate()
    }

    fun pressedImage(component: LayoutComponent): Drawable? = normalImage(component, "_pressed")
}
