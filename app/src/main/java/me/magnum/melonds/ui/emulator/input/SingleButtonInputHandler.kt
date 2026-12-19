package me.magnum.melonds.ui.emulator.input

import android.view.MotionEvent
import android.view.View
import me.magnum.melonds.common.vibration.TouchVibrator
import me.magnum.melonds.domain.model.Input
import me.magnum.melonds.ui.emulator.input.view.PressFeedbackView

class SingleButtonInputHandler(inputListener: IInputListener, private val input: Input, enableHapticFeedback: Boolean, touchVibrator: TouchVibrator) : FeedbackInputHandler(inputListener, enableHapticFeedback, touchVibrator) {
    override fun onTouch(v: View, event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                inputListener.onKeyPress(input)
                performHapticFeedback(v, HapticFeedbackType.KEY_PRESS)
                (v as? PressFeedbackView)?.onPressedInputsChanged(listOf(input))
            }
            MotionEvent.ACTION_UP -> {
                inputListener.onKeyReleased(input)
                performHapticFeedback(v, HapticFeedbackType.KEY_RELEASE)
                (v as? PressFeedbackView)?.onPressedInputsChanged(emptyList())
            }
            MotionEvent.ACTION_CANCEL -> {
                // Only clear the visual state: the key release behaviour on cancel stays as it was
                (v as? PressFeedbackView)?.onPressedInputsChanged(emptyList())
            }
        }
        return true
    }
}