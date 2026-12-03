package io.github.stevep99.scouty.motors.sdk

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class FreenoveSdkService : SdkService(), NetworkRobotConnection {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val connection = FreenoveCommandConnection(scope)
    override val connectionState = connection.connectionState

    override fun connect(host: String) = connection.connect(host)
    override fun disconnect() = connection.disconnect()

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
