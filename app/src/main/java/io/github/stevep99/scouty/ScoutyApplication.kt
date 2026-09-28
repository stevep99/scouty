package io.github.stevep99.scouty

import android.app.Application
import io.github.stevep99.scouty.robot.RobotSdkBinding

class ScoutyApplication : Application() {

    val sdkBinding: RobotSdkBinding by lazy { RobotSdkBinding(this) }

    override fun onCreate() {
        super.onCreate()
        sdkBinding.bind()
    }
}
