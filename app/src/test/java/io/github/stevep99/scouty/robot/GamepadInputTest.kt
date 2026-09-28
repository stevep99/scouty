package io.github.stevep99.scouty.robot

import io.github.stevep99.scouty.core.Action
import io.github.stevep99.scouty.core.Motion
import io.github.stevep99.scouty.core.MovementMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GamepadInputTest {

    /**
     * Keys that resolve to a real action in QUEUE mode, i.e. everything except select
     * (which toggles the mode) and keys we do not own.
     */
    private val MAPPED_KEYS = listOf(
        KeyEventConstants.DPAD_UP,
        KeyEventConstants.DPAD_DOWN,
        KeyEventConstants.DPAD_LEFT,
        KeyEventConstants.DPAD_RIGHT,
        KeyEventConstants.BUTTON_A,
        KeyEventConstants.BUTTON_B,
        KeyEventConstants.BUTTON_X,
        KeyEventConstants.BUTTON_Y,
        KeyEventConstants.BUTTON_L1,
        KeyEventConstants.BUTTON_R1
    )

    /** Resolve as if the pad were in QUEUE mode, which is where every key means something. */
    private fun gamepadActionForInQueue(keyCode: Int): Action? =
        gamepadActionFor(keyCode, MovementMode.QUEUE)

    // --- D-pad drives the robot ---

    @Test
    fun `d-pad up is forward`() {
        assertEquals(
            Action.MovementAction(Motion.Forward),
            gamepadActionForInQueue(KeyEventConstants.DPAD_UP)
        )
    }

    @Test
    fun `d-pad down is backward`() {
        assertEquals(
            Action.MovementAction(Motion.Backward),
            gamepadActionForInQueue(KeyEventConstants.DPAD_DOWN)
        )
    }

    @Test
    fun `d-pad left turns left`() {
        assertEquals(
            Action.MovementAction(Motion.Left),
            gamepadActionForInQueue(KeyEventConstants.DPAD_LEFT)
        )
    }

    @Test
    fun `d-pad right turns right`() {
        assertEquals(
            Action.MovementAction(Motion.Right),
            gamepadActionForInQueue(KeyEventConstants.DPAD_RIGHT)
        )
    }

    // --- Face buttons ---
    //
    // Named by keycode, not by silkscreen label: on this controller the printed labels
    // do not line up with the standard HID button names, so "X"/"Y" here mean the
    // Android keycodes and nothing more. The physical assignment was confirmed on the
    // robot by hand.

    @Test
    fun `A wiggles`() {
        assertEquals(
            Action.MovementAction(Motion.Wiggle),
            gamepadActionForInQueue(KeyEventConstants.BUTTON_A)
        )
    }

    @Test
    fun `B dances`() {
        assertEquals(
            Action.MovementAction(Motion.Dance),
            gamepadActionForInQueue(KeyEventConstants.BUTTON_B)
        )
    }

    @Test
    fun `execute button is BUTTON_Y`() {
        assertEquals(Action.Execute, gamepadActionForInQueue(KeyEventConstants.BUTTON_Y))
    }

    @Test
    fun `execute does nothing in immediate mode`() {
        assertNull(gamepadActionFor(KeyEventConstants.BUTTON_Y, MovementMode.IMMEDIATE))
    }

    @Test
    fun `cancel button is BUTTON_X`() {
        assertEquals(Action.Stop, gamepadActionForInQueue(KeyEventConstants.BUTTON_X))
    }

    @Test
    fun `cancel stays available in immediate mode`() {
        assertEquals(Action.Stop, gamepadActionFor(KeyEventConstants.BUTTON_X, MovementMode.IMMEDIATE))
    }

    // --- Shoulders ---

    @Test
    fun `r1 clears the queue`() {
        assertEquals(Action.Clear, gamepadActionForInQueue(KeyEventConstants.BUTTON_R1))
    }

    @Test
    fun `l1 undoes`() {
        assertEquals(Action.Undo, gamepadActionForInQueue(KeyEventConstants.BUTTON_L1))
    }

    // --- Unmapped keys ---

    @Test
    fun `start is not mapped`() {
        assertNull(gamepadActionForInQueue(KeyEventConstants.BUTTON_START))
    }

    @Test
    fun `ps button is not mapped`() {
        assertNull(gamepadActionForInQueue(KeyEventConstants.BUTTON_MODE))
    }

    @Test
    fun `stick clicks are not mapped`() {
        assertNull(gamepadActionForInQueue(KeyEventConstants.BUTTON_THUMBL))
        assertNull(gamepadActionForInQueue(KeyEventConstants.BUTTON_THUMBR))
    }

    @Test
    fun `select is not mapped to an action because it toggles mode instead`() {
        assertNull(gamepadActionForInQueue(KeyEventConstants.BUTTON_SELECT))
    }

    @Test
    fun `every mapped key resolves to an action in queue mode`() {
        val unmapped = GAMEPAD_KEYS.filter { gamepadActionForInQueue(it) == null }
        assertEquals("only select should map to no action", listOf(KeyEventConstants.BUTTON_SELECT), unmapped)
    }

    @Test
    fun `non gamepad keys are not mapped`() {
        assertNull(gamepadActionForInQueue(KeyEventConstants.ENTER))
        assertNull(gamepadActionForInQueue(KeyEventConstants.BACK))
    }

    // --- Mapping invariants ---

    @Test
    fun `no two buttons trigger the same action`() {
        val actions = MAPPED_KEYS.map { gamepadActionForInQueue(it) }
        assertEquals(
            "each button should have a distinct action",
            actions.size,
            actions.toSet().size
        )
    }

    @Test
    fun `a physical stop is always reachable from the pad`() {
        val stops = MAPPED_KEYS.count { gamepadActionForInQueue(it) == Action.Stop }
        assertEquals("exactly one button must be Stop", 1, stops)
    }

    @Test
    fun `the full queue workflow is drivable from the pad`() {
        // add moves (d-pad), undo, clear, execute
        assertEquals(Action.Undo, gamepadActionForInQueue(KeyEventConstants.BUTTON_L1))
        assertEquals(Action.Clear, gamepadActionForInQueue(KeyEventConstants.BUTTON_R1))
        assertEquals(Action.Execute, gamepadActionForInQueue(KeyEventConstants.BUTTON_Y))
    }

    @Test
    fun `execute is the only key that changes meaning between modes`() {
        val differs = GAMEPAD_KEYS.filter {
            gamepadActionFor(it, MovementMode.QUEUE) != gamepadActionFor(it, MovementMode.IMMEDIATE)
        }
        assertEquals(listOf(KeyEventConstants.BUTTON_Y), differs)
    }
}

/**
 * Mirrors the android.view.KeyEvent constants.
 *
 * The app's unit tests run on the JVM with no Android framework, so the values are
 * duplicated here rather than read from KeyEvent. These are the standard AOSP gamepad
 * keycodes and are part of the platform's stable input contract.
 */
object KeyEventConstants {
    const val DPAD_UP = 19
    const val DPAD_DOWN = 20
    const val DPAD_LEFT = 21
    const val DPAD_RIGHT = 22
    const val BUTTON_A = 96
    const val BUTTON_B = 97
    const val BUTTON_X = 99
    const val BUTTON_Y = 100
    const val BUTTON_L1 = 102
    const val BUTTON_R1 = 103
    const val BUTTON_THUMBR = 107
    const val BUTTON_THUMBL = 106
    const val BUTTON_START = 108
    const val BUTTON_SELECT = 109
    const val BUTTON_MODE = 110
    const val ENTER = 66
    const val BACK = 4
}
