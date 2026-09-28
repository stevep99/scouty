package io.github.stevep99.scouty.robot

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import co.touchlab.kermit.Logger
import io.github.stevep99.scouty.core.Action
import io.github.stevep99.scouty.core.Motion
import io.github.stevep99.scouty.core.MovementMode
import io.github.stevep99.scouty.motors.sdk.SdkCommon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val log = Logger.withTag("RobotController")

/**
 * Process-scoped owner of all robot movement.
 *
 * It deliberately does not live in the ViewModel: movement is driven from sources other
 * than the UI (gamepad, broadcast receiver, network server), and those must keep working
 * while the Activity is destroyed or in the background.
 *
 * Every state mutation happens on the main thread. [submit] is the only entry point and
 * is safe to call from any thread; UI callers run inline thanks to `Main.immediate`.
 */
class RobotController private constructor() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val immediateActions = Channel<Action>(Channel.UNLIMITED)

    private var sdkService: SdkCommon? = null
    private var stopRequested = false

    var movementMode by mutableStateOf(MovementMode.IMMEDIATE)
        private set
    val movementQueue = mutableStateListOf<Action>()
    var movementExecuting by mutableStateOf(false)
        private set

    /** Narration for movements, supplied by the UI layer. */
    var onSpeak: ((String) -> Unit)? = null

    /** Sink for the activity log, supplied by the UI layer. */
    var onLog: ((String) -> Unit)? = null

    init {
        scope.launch { runImmediateExecutor() }
    }

    fun attachSdk(service: SdkCommon) {
        scope.launch {
            sdkService = service
            addLog("[SDK] Robot service connected")
        }
    }

    fun detachSdk() {
        scope.launch {
            sdkService = null
            addLog("[SDK] Robot service disconnected")
        }
    }

    fun setMode(mode: MovementMode) {
        scope.launch {
            movementMode = mode
            addLog("[MOVEMENT] Mode: ${mode.name.lowercase()}")
        }
    }

    /**
     * The single entry point for robot movement, from any thread.
     *
     * [movementMode] decides how a submitted action is treated:
     *
     * - **QUEUE** appends to the pending queue for later, nothing runs until `Execute`.
     *   This is the one mode for building a multi-step program.
     * - **IMMEDIATE** acts at once: any movement already running is hard-stopped and this
     *   action starts immediately. Sequential behaviour is what QUEUE is for, so making a
     *   press wait behind the previous move would only ever surprise.
     *
     * `Stop` is honoured in both modes and cancels in-flight work.
     */
    fun submit(action: Action) {
        scope.launch {
            when (action) {
                is Action.MovementAction, is Action.Stop -> when (movementMode) {
                    MovementMode.QUEUE -> queueCommand(action)
                    MovementMode.IMMEDIATE -> immediateActions.send(action)
                }
                Action.Undo, Action.Execute, Action.Clear -> queueCommand(action)
                else -> {}
            }
        }
    }

    private fun queueCommand(action: Action) {
        when (action) {
            is Action.MovementAction -> movementQueue.add(action)
            Action.Undo -> if (movementQueue.isNotEmpty()) {
                movementQueue.removeAt(movementQueue.lastIndex)
                addLog("[MOVEMENT] Undo — removed last action")
            }
            Action.Clear -> movementQueue.clear()
            Action.Execute -> runQueue()
            Action.Stop -> {
                movementQueue.clear()
                stopRequested = true
                scope.launch { executeStop() }
            }
            else -> {}
        }
    }

    private fun runQueue() {
        if (movementExecuting || movementQueue.isEmpty()) return
        scope.launch {
            movementExecuting = true
            try {
                while (movementQueue.isNotEmpty()) {
                    if (stopRequested) {
                        stopRequested = false
                        movementQueue.clear()
                        executeRobotAction(Action.Stop)
                        break
                    }
                    val action = movementQueue.removeAt(0)
                    executeSingleAction(action)
                    delay(ACTION_GAP_MS)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                addLog("[ERROR] Queue execution failed: ${e.message}")
            } finally {
                movementExecuting = false
            }
        }
    }

    private suspend fun runImmediateExecutor() {
        var currentJob: Job? = null
        for (action in immediateActions) {
            when (action) {
                is Action.Stop -> {
                    currentJob?.cancel()
                    currentJob = null
                    movementExecuting = false
                    executeStop()
                }
                else -> {
                    // IMMEDIATE means "act now", so stop whatever is still running.
                    // Cancelling mid-`delay()` skips the SDK's trailing dcmotorStop(),
                    // so the motors have to be stopped explicitly or they keep running.
                    if (currentJob?.isActive == true) {
                        currentJob?.cancel()
                        currentJob = null
                        executeRobotAction(Action.Stop)
                    }
                    movementExecuting = true
                    currentJob = scope.launch {
                        executeSingleAction(action)
                        movementExecuting = false
                    }
                }
            }
        }
    }

    private suspend fun executeStop() {
        onSpeak?.invoke("Stopping!")
        executeRobotAction(Action.Stop)
    }

    private suspend fun executeSingleAction(action: Action) {
        when (action) {
            is Action.MovementAction -> executeRobotAction(action)
            else -> {}
        }
    }

    private suspend fun executeRobotAction(action: Action) {
        val sdk = sdkService ?: return
        when (action) {
            is Action.MovementAction -> action.motions.forEach { motion ->
                motionSpeech(motion)?.let { onSpeak?.invoke(it) }
                when (motion) {
                    Motion.Forward -> {
                        addLog("[ROBOT] Move forward")
                        sdk.moveForwards()
                    }
                    Motion.Backward -> {
                        addLog("[ROBOT] Move backward")
                        sdk.moveBackwards()
                    }
                    Motion.Left -> {
                        addLog("[ROBOT] Turn left")
                        sdk.moveLeft()
                    }
                    Motion.Right -> {
                        addLog("[ROBOT] Turn right")
                        sdk.moveRight()
                    }
                    Motion.Wiggle -> {
                        addLog("[ROBOT] Wiggle")
                        sdk.performWiggle()
                    }
                    Motion.Dance -> {
                        addLog("[ROBOT] Dance")
                        sdk.performDanceDemo()
                    }
                }
                delay(ACTION_GAP_MS)
            }
            is Action.Stop -> {
                addLog("[ROBOT] Stop")
                sdk.moveStop()
            }
            else -> {}
        }
    }

    private fun motionSpeech(motion: Motion): String? = when (motion) {
        Motion.Wiggle -> "Wiggle wiggle!"
        Motion.Dance -> "Let's dance!"
        Motion.Forward -> "Moving forward!"
        Motion.Backward -> "Moving backward!"
        Motion.Left -> "Turning left!"
        Motion.Right -> "Turning right!"
    }

    private fun addLog(message: String) {
        log.i(message)
        onLog?.invoke(message)
    }

    companion object {
        const val ACTION_GAP_MS = 400L

        val instance: RobotController by lazy { RobotController() }
    }
}
