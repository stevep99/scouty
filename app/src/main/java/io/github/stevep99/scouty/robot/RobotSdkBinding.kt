package io.github.stevep99.scouty.robot

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import co.touchlab.kermit.Logger
import io.github.stevep99.scouty.motors.sdk.RobotSdkConfigProvider
import io.github.stevep99.scouty.motors.sdk.SdkService

private val log = Logger.withTag("RobotSdkBinding")

/**
 * Binds the flavor's robot SDK service and wires it into [RobotController].
 *
 * The binding is taken out on the Application context rather than an Activity, so the
 * robot stays connected while the UI is destroyed, recreated, or backgrounded. Without
 * this, `unbindService` in `Activity.onDestroy` leaves the controller with no SDK and
 * movement silently no-ops.
 *
 * Flavor selection is delegated to [RobotSdkConfigProvider], so builds without a robot
 * (`supportsMovement == false`) bind nothing.
 */
class RobotSdkBinding(private val app: Application) {

    private val config = RobotSdkConfigProvider.instance
    private var bound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            val sdk = (service as SdkService.LocalBinder).getService()
            RobotController.instance.attachSdk(sdk)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            RobotController.instance.detachSdk()
        }

        override fun onBindingDied(name: ComponentName) {
            bound = false
            RobotController.instance.detachSdk()
        }

        override fun onNullBinding(name: ComponentName) {
            bound = false
            RobotController.instance.detachSdk()
        }
    }

    val supportsMovement: Boolean get() = config.supportsMovement

    fun bind() {
        if (bound || !config.supportsMovement) return
        val serviceClass = config.sdkServiceClass() ?: return
        bound = app.bindService(Intent(app, serviceClass), connection, Context.BIND_AUTO_CREATE)
        log.i { "Binding ${serviceClass.simpleName} (bound=$bound)" }
    }

    fun unbind() {
        if (!bound) return
        app.unbindService(connection)
        bound = false
        RobotController.instance.detachSdk()
        log.i { "Unbound robot SDK" }
    }
}
