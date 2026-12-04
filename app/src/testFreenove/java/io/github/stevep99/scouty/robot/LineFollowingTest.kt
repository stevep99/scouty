package io.github.stevep99.scouty.robot

import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import io.github.stevep99.scouty.core.Action
import io.github.stevep99.scouty.core.Motion
import io.github.stevep99.scouty.core.MovementMode
import io.github.stevep99.scouty.motors.sdk.LineFollowingRobot
import io.github.stevep99.scouty.motors.sdk.NetworkRobotConnection
import io.github.stevep99.scouty.motors.sdk.RobotConnectionState
import io.github.stevep99.scouty.motors.sdk.SdkCommon
import io.github.stevep99.scouty.motors.sdk.SdkEventListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LineFollowingTest {
    @Test
    fun lineFollowingCancelsQueueAndStopRestoresManualMovement() = runBlocking {
        val previousSeverity = Logger.config.minSeverity
        Logger.setMinSeverity(Severity.Assert)
        val robot = RobotController(this)
        val sdk = FakeCar()
        try {
            robot.attachSdk(sdk)
            robot.setMode(MovementMode.QUEUE)
            robot.submit(Action.MovementAction(Motion.Forward))
            robot.submit(Action.MovementAction(Motion.Right))
            robot.submit(Action.Execute)
            sdk.expect("forward")

            robot.requestLineFollowing(true)
            sdk.expect("pulse stopped")
            sdk.expect("stop")
            sdk.expect("line")
            yield()
            assertTrue(robot.lineFollowing)
            assertTrue(robot.movementQueue.isEmpty())

            robot.submit(Action.MovementAction(Motion.Right), replaceImmediate = true)
            robot.submit(Action.Execute)
            yield()
            assertTrue(robot.movementQueue.isEmpty())
            assertTrue(sdk.events.tryReceive().isFailure)

            robot.submit(Action.Stop)
            sdk.expect("stop")
            yield()
            assertFalse(robot.lineFollowing)
            robot.submit(Action.MovementAction(Motion.Right))
            robot.submit(Action.Execute)
            sdk.expect("right")
        } finally {
            robot.detachSdk()
            yield()
            Logger.setMinSeverity(previousSeverity)
        }
    }

    @Test
    fun stopDuringLineModeWriteSendsManualAgain() = runBlocking {
        val previousSeverity = Logger.config.minSeverity
        Logger.setMinSeverity(Severity.Assert)
        val robot = RobotController(this)
        val sdk = FakeCar().apply { lineWrite = CompletableDeferred() }
        try {
            robot.attachSdk(sdk)
            robot.requestLineFollowing(true)
            sdk.expect("stop")
            sdk.expect("line")
            robot.submit(Action.Stop)
            yield()
            sdk.lineWrite?.complete(Unit)
            sdk.expect("stop")
            yield()
            assertFalse(robot.lineFollowing)
        } finally {
            sdk.lineWrite?.complete(Unit)
            robot.detachSdk()
            yield()
            Logger.setMinSeverity(previousSeverity)
        }
    }

    private class FakeCar : SdkCommon, NetworkRobotConnection, LineFollowingRobot {
        override var sdkEventListener: SdkEventListener? = null
        override val connectionState =
            MutableStateFlow<RobotConnectionState>(RobotConnectionState.Connected)
        val events = Channel<String>(Channel.UNLIMITED)
        var lineWrite: CompletableDeferred<Unit>? = null

        suspend fun expect(event: String) {
            assertEquals(event, withTimeout(3000) { events.receive() })
        }

        override fun connect(host: String) {
            connectionState.value = RobotConnectionState.Connected
        }

        override fun disconnect() {
            connectionState.value = RobotConnectionState.Disconnected
        }

        override suspend fun startLineFollowing(): Boolean {
            events.send("line")
            lineWrite?.await()
            return true
        }

        override suspend fun moveStop() = events.send("stop")
        override suspend fun moveForwards() {
            events.send("forward")
            try {
                awaitCancellation()
            } finally {
                events.trySend("pulse stopped")
            }
        }
        override suspend fun moveRight() = events.send("right")
        override suspend fun moveBackwards() = Unit
        override suspend fun moveLeft() = Unit
        override suspend fun performWiggle() = Unit
        override suspend fun performDanceDemo() = Unit
    }
}
