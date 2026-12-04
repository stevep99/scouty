package io.github.stevep99.scouty.motors.sdk

import io.github.stevep99.scouty.core.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.flowOf

class FreenoveSdkService : SdkService(), NetworkRobotConnection, RobotCamera, LineFollowingRobot, ContinuousDriveRobot {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val connection = FreenoveCommandConnection(scope)
    override val connectionState = connection.connectionState

    override fun connect(host: String) = connection.connect(host)
    override fun disconnect() = connection.disconnect()
    override fun video() = connection.connectedHost()?.let { freenoveVideo(it) }
        ?: flowOf(RobotVideoState.Error("Car is disconnected"))
    override fun aim(axis: CameraAxis, degrees: Int) = connection.aim(axis, degrees)
    override suspend fun startLineFollowing() = connection.startLineFollowing()

    override suspend fun checkDriveSupport() = connection.checkDriveSupport()

    override suspend fun drive(motion: Motion) = connection.drive(motion)

    override suspend fun moveForwards() = connection.forwards()
    override suspend fun moveBackwards() = connection.backwards()
    override suspend fun moveLeft() = connection.left()
    override suspend fun moveRight() = connection.right()
    override suspend fun moveStop() = connection.stop()
    override suspend fun performWiggle() = Unit
    override suspend fun performDanceDemo() = Unit

    override fun onDestroy() {
        disconnect()
        scope.launch {
            connection.awaitDisconnect()
            scope.cancel()
        }
        super.onDestroy()
    }
}
