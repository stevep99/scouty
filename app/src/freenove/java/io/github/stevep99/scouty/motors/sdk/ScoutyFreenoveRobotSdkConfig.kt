package io.github.stevep99.scouty.motors.sdk

class ScoutyFreenoveRobotSdkConfig : RobotSdkConfig {
    override val supportsMovement = true
    override fun sdkServiceClass(): Class<out SdkService> = FreenoveSdkService::class.java
}
