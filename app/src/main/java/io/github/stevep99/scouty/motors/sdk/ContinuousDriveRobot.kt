package io.github.stevep99.scouty.motors.sdk

import io.github.stevep99.scouty.core.Motion

interface ContinuousDriveRobot {
    suspend fun checkDriveSupport(): Boolean

    /** Drives until cancelled, then attempts to stop on the same command connection. */
    suspend fun drive(motion: Motion)
}
