package io.github.stevep99.scouty.robot

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import co.touchlab.kermit.Logger
import io.github.stevep99.scouty.core.Action
import io.github.stevep99.scouty.core.Motion
import io.github.stevep99.scouty.core.MovementMode
import io.github.stevep99.scouty.motors.sdk.NetworkRobotConnection
import io.github.stevep99.scouty.motors.sdk.RobotConnectionState
import io.github.stevep99.scouty.motors.sdk.RobotSdkConfigProvider
import io.github.stevep99.scouty.motors.sdk.SdkCommon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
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
 * Every state mutation happens on the main thread. [submit] accepts actions from any
 * thread. UI callers run inline via `Main.immediate`.
 */
class RobotController private constructor() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var boundSdk by mutableStateOf<SdkCommon?>(null)
    private val networkRobot get() = boundSdk as? NetworkRobotConnection
    private var connectionObserver: Job? = null

    var connectionState by mutableStateOf<RobotConnectionState?>(null)
        private set

    val movementAvailable: Boolean
        get() = (!RobotSdkConfigProvider.instance.supportsMovement || boundSdk != null) &&
            (connectionState == null || connectionState == RobotConnectionState.Connected)

    val canSubmitMovement: Boolean
        get() = movementAvailable &&
            networkRobot?.let { it.connectionState.value == RobotConnectionState.Connected } != false

    var movementEpoch = 0
        private set
    private val immediateActions = ArrayDeque<Action.MovementAction>()
    private var movementJob: Job? = null
    private var stopping = false

    var movementMode by mutableStateOf(MovementMode.IMMEDIATE)
        private set
    val movementQueue = mutableStateListOf<Action>()
    var movementExecuting by mutableStateOf(false)
        private set

    /** Narration for movements, supplied by the UI layer. */
    var onSpeak: ((String) -> Unit)? = null

    /** Sink for the activity log, supplied by the UI layer. */
    var onLog: ((String) -> Unit)? = null

    fun attachSdk(service: SdkCommon) {
        scope.launch {
            if (boundSdk === service) return@launch
            connectionObserver?.cancel()
            cancelMovementWork()
            boundSdk = service
            val network = networkRobot
            connectionState = network?.connectionState?.value
            connectionObserver = network?.let { robot ->
                scope.launch {
                    robot.connectionState.collect { state ->
                        connectionState = state
                        if (state != RobotConnectionState.Connected) cancelMovementWork()
                        if (state is RobotConnectionState.Error) addLog("[ROBOT] ${state.message}")
                    }
                }
            }
            addLog("[SDK] Robot service connected")
        }
    }

    fun detachSdk() {
        scope.launch {
            connectionObserver?.cancel()
            connectionObserver = null
            if (networkRobot != null) connectionState = RobotConnectionState.Disconnected
            boundSdk = null
            cancelMovementWork()
            addLog("[SDK] Robot service disconnected")
        }
    }

    fun connect(host: String) {
        scope.launch {
            networkRobot?.let { robot ->
                robot.connect(host)
                connectionState = robot.connectionState.value
            }
        }
    }

    fun disconnect() {
        scope.launch {
            val robot = networkRobot ?: return@launch
            robot.disconnect()
            connectionState = robot.connectionState.value
            cancelMovementWork()
        }
    }

    private fun cancelMovementWork() {
        movementEpoch++
        movementQueue.clear()
        immediateActions.clear()
        if (!stopping) movementJob?.cancel()
    }

    fun setMode(mode: MovementMode) {
        scope.launch {
            if (movementExecuting || stopping) return@launch
            movementMode = mode
            addLog("[MOVEMENT] Mode: ${mode.name.lowercase()}")
        }
    }

    /** Submits voice, screen or gamepad actions on the controller's owning dispatcher. */
    fun submit(action: Action, replaceImmediate: Boolean = false) {
        scope.launch { submitOnMain(action, replaceImmediate) }
    }

    private fun submitOnMain(action: Action, replaceImmediate: Boolean) {
        if (action == Action.Stop) {
            stopMovement()
            return
        }
        if (!canSubmitMovement || stopping) return
        when (action) {
            is Action.MovementAction -> {
                val motions = if (networkRobot != null) {
                    action.motions.filterNot { it == Motion.Dance || it == Motion.Wiggle }
                } else {
                    action.motions
                }
                if (motions.size != action.motions.size) {
                    val message = "Dance and wiggle are unavailable on Freenove."
                    addLog("[ROBOT] $message")
                    if (motions.isEmpty()) onSpeak?.invoke(message)
                }
                if (motions.isEmpty()) return
                val movement = Action.MovementAction(motions)
                if (movementMode == MovementMode.QUEUE) {
                    movementQueue.add(movement)
                } else {
                    val preempt = replaceImmediate && movementJob?.isActive == true
                    if (preempt) {
                        immediateActions.clear()
                        movementJob?.cancel()
                    }
                    immediateActions.addLast(movement)
                    runMovements(MovementMode.IMMEDIATE, preempt)
                }
            }
            Action.Undo -> if (movementQueue.isNotEmpty()) {
                movementQueue.removeAt(movementQueue.lastIndex)
                addLog("[MOVEMENT] Undo — removed last action")
            }
            Action.Clear -> movementQueue.clear()
            Action.Execute -> if (movementQueue.isNotEmpty()) runMovements(MovementMode.QUEUE)
            else -> Unit
        }
    }

    private fun runMovements(mode: MovementMode, preempt: Boolean = false) {
        val previous = movementJob
        if (previous?.isActive == true) return
        movementJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            // A replacement may itself be replaced. Keep the join chain until pulse cleanup ends.
            withContext(NonCancellable) { previous?.join() }
            ensureActive()
            movementExecuting = true
            try {
                if (preempt && canSubmitMovement) executeRobotAction(Action.Stop)
                while (canSubmitMovement) {
                    val action = when (mode) {
                        MovementMode.IMMEDIATE -> immediateActions.removeFirstOrNull()
                        MovementMode.QUEUE -> movementQueue.firstOrNull()?.also {
                            movementQueue.removeAt(0)
                        }
                    } ?: break
                    executeRobotAction(action)
                    if (mode == MovementMode.QUEUE) delay(ACTION_GAP_MS)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                addLog("[ERROR] Movement failed: ${e.message}")
            } finally {
                movementExecuting = false
            }
        }
    }

    private fun stopMovement() {
        if (stopping) return
        val previous = movementJob
        cancelMovementWork()
        val stopEpoch = movementEpoch
        stopping = true
        movementJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                previous?.join()
                movementExecuting = true
                if (stopEpoch == movementEpoch && canSubmitMovement) {
                    executeRobotAction(Action.Stop)
                    onSpeak?.invoke("Stopping!")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                addLog("[ERROR] Stop failed: ${e.message}")
            } finally {
                movementExecuting = false
                stopping = false
            }
        }
    }

    private suspend fun executeRobotAction(action: Action) {
        val sdk = boundSdk ?: return
        when (action) {
            is Action.MovementAction -> action.motions.forEach { motion ->
                if (!canSubmitMovement) return
                onSpeak?.invoke(motionSpeech(motion))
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
            is Action.Stop -> { addLog("[ROBOT] Stop"); sdk.moveStop() }
            else -> {}
        }
    }

    private fun motionSpeech(motion: Motion): String = when (motion) {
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
