package io.github.stevep99.scouty.motors.sdk

import android.graphics.Bitmap
import kotlinx.coroutines.flow.Flow

interface RobotCamera {
    fun video(): Flow<RobotVideoState>
    fun aim(axis: CameraAxis, degrees: Int)
}

enum class CameraAxis { Pan, Tilt }

sealed interface RobotVideoState {
    data class Frame(val bitmap: Bitmap) : RobotVideoState
    data class Error(val message: String) : RobotVideoState
}

interface LineFollowingRobot {
    /** Returns true when the request was written to the current command connection. */
    suspend fun startLineFollowing(): Boolean
}
