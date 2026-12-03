package io.github.stevep99.scouty.motors.sdk

import kotlinx.coroutines.flow.StateFlow

interface NetworkRobotConnection {
    val connectionState: StateFlow<RobotConnectionState>
    fun connect(host: String)
    fun disconnect()
}

sealed interface RobotConnectionState {
    data object Disconnected : RobotConnectionState
    data object Connecting : RobotConnectionState
    data object Connected : RobotConnectionState
    data object Disconnecting : RobotConnectionState
    data class Error(val message: String) : RobotConnectionState
}
