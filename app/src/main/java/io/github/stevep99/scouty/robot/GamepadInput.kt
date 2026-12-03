package io.github.stevep99.scouty.robot

import android.view.KeyEvent
import io.github.stevep99.scouty.core.Action
import io.github.stevep99.scouty.core.Motion
import io.github.stevep99.scouty.core.MovementMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import co.touchlab.kermit.Logger

private val log = Logger.withTag("GamepadInput")

/**
 * Every key the pad owns, regardless of whether it currently maps to an action.
 *
 * Ownership is mode-independent so a key is still consumed (and debounced) in IMMEDIATE
 * mode even though execute resolves to nothing there.
 */
val GAMEPAD_KEYS: Set<Int> = setOf(
    KeyEvent.KEYCODE_DPAD_UP,
    KeyEvent.KEYCODE_DPAD_DOWN,
    KeyEvent.KEYCODE_DPAD_LEFT,
    KeyEvent.KEYCODE_DPAD_RIGHT,
    KeyEvent.KEYCODE_BUTTON_A,
    KeyEvent.KEYCODE_BUTTON_B,
    KeyEvent.KEYCODE_BUTTON_X,
    KeyEvent.KEYCODE_BUTTON_Y,
    KeyEvent.KEYCODE_BUTTON_L1,
    KeyEvent.KEYCODE_BUTTON_R1,
    KeyEvent.KEYCODE_BUTTON_SELECT
)

/**
 * Maps a gamepad keycode to the action it should trigger in the given mode, or null if
 * the key does nothing right now.
 *
 * The layout is the standard Android gamepad mapping, which is what this controller
 * presents as over USB:
 *
 * ```
 *   d-pad            forward / backward / turn left / turn right
 *   A                wiggle
 *   B                dance
 *   Y                execute queue   - only in QUEUE mode
 *   X                cancel all movement
 *   R1               clear queue
 *   L1               undo
 *   select           toggle QUEUE / IMMEDIATE
 * ```
 *
 * The face buttons are listed by Android keycode rather than by the label printed on
 * this controller: the printed labels do not line up with the standard HID button names
 * (triangle reports as west, square as north), so the physical assignment was confirmed
 * on the robot by hand rather than derived from the standard layout.
 *
 * `X` is deliberately "cancel everything" rather than "stop the current step": stopping
 * part-way through a sequence has no well-defined meaning, and a robot that is moving
 * needs a button that reliably ends all of it.
 *
 * Only discrete buttons are mapped: the analog sticks drift by 1-3 counts at rest on a
 * 0-255 range, so they are unsuitable for driving.
 */
fun gamepadActionFor(keyCode: Int, mode: MovementMode): Action? = when (keyCode) {
    KeyEvent.KEYCODE_DPAD_UP -> Action.MovementAction(Motion.Forward)
    KeyEvent.KEYCODE_DPAD_DOWN -> Action.MovementAction(Motion.Backward)
    KeyEvent.KEYCODE_DPAD_LEFT -> Action.MovementAction(Motion.Left)
    KeyEvent.KEYCODE_DPAD_RIGHT -> Action.MovementAction(Motion.Right)

    KeyEvent.KEYCODE_BUTTON_A -> Action.MovementAction(Motion.Wiggle)
    KeyEvent.KEYCODE_BUTTON_B -> Action.MovementAction(Motion.Dance)

    // Execute is meaningful only for a program that has been built up; in IMMEDIATE
    // there is nothing pending, so it is a no-op rather than a misleading no-op action.
    KeyEvent.KEYCODE_BUTTON_Y -> if (mode == MovementMode.QUEUE) Action.Execute else null

    // Action.Stop clears the queue and halts the robot, i.e. cancel everything.
    KeyEvent.KEYCODE_BUTTON_X -> Action.Stop

    KeyEvent.KEYCODE_BUTTON_R1 -> Action.Clear
    KeyEvent.KEYCODE_BUTTON_L1 -> Action.Undo

    else -> null
}

/**
 * Translates gamepad key events into robot actions.
 *
 * The dpad on the controller has severe contact bounce: a single press reports
 * DOWN/UP/DOWN/UP within ~40ms. Firing straight on ACTION_DOWN would turn one press
 * into a burst of queued turns, so a press only counts once the button has been held
 * for [MIN_HOLD_MS]. The cost is [MIN_HOLD_MS] of latency, which is imperceptible;
 * the benefit is that a press maps to exactly one action.
 *
 * In IMMEDIATE mode, a new gamepad movement replaces the current one. In QUEUE mode
 * the pad builds a routine (D-pad to add, L1 to undo, R1 to clear, Y to execute).
 */
class GamepadInput(
    private val submit: (Action) -> Unit = { RobotController.instance.submit(it, replaceImmediate = true) }
) {

    // Main.immediate, not Default: `pending` is written from onKeyEvent (which arrives
    // on the main thread) and read from the hold coroutine, so the two must share a
    // thread. It also makes reading movementMode safe, since the controller mutates it
    // on the main thread.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val pending = HashMap<Int, Job>()

    fun cancelPending() {
        pending.values.forEach { it.cancel() }
        pending.clear()
    }

    /**
     * @return true when the key is one we own, so the caller can consume the event and
     *   stop it reaching the rest of the app.
     */
    fun onKeyEvent(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        if (keyCode !in GAMEPAD_KEYS) return false

        // Some pads auto-repeat while held, which would flood the queue.
        if (event.repeatCount > 0) return true

        if (event.action == KeyEvent.ACTION_DOWN) {
            if (pending.containsKey(keyCode)) return true
            val robot = RobotController.instance
            val epoch = robot.movementEpoch
            val available = robot.canSubmitMovement
            val job = scope.launch {
                delay(MIN_HOLD_MS)
                pending.remove(keyCode)
                if (keyCode == KEY_MODE_TOGGLE || (available && epoch == robot.movementEpoch)) {
                    fire(keyCode)
                }
            }
            pending[keyCode] = job
        } else {
            // Released before the hold threshold: treat as contact bounce.
            pending.remove(keyCode)?.cancel()
        }
        return true
    }

    private fun fire(keyCode: Int) {
        if (keyCode == KEY_MODE_TOGGLE) {
            val next = if (RobotController.instance.movementMode == MovementMode.QUEUE) {
                MovementMode.IMMEDIATE
            } else {
                MovementMode.QUEUE
            }
            log.i { "Toggling movement mode to ${next.name}" }
            RobotController.instance.setMode(next)
            return
        }
        // Mode is read here, at fire time, so a mode change during the hold is honoured.
        val action = gamepadActionFor(keyCode, RobotController.instance.movementMode)
        if (action == null) {
            log.i { "Gamepad: key=$keyCode no-op in current mode" }
            return
        }
        if (action == Action.Stop) cancelPending()
        log.i { "Gamepad: $action" }
        submit(action)
    }

    private companion object {
        const val KEY_MODE_TOGGLE = KeyEvent.KEYCODE_BUTTON_SELECT
        const val MIN_HOLD_MS = 100L
    }
}
