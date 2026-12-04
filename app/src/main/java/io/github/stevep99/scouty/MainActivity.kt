package io.github.stevep99.scouty

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import co.touchlab.kermit.Logger
import io.github.stevep99.scouty.core.Action
import io.github.stevep99.scouty.core.Screen
import io.github.stevep99.scouty.motors.sdk.RobotSdkConfigProvider
import io.github.stevep99.scouty.robot.GamepadInput
import io.github.stevep99.scouty.ui.face.RobotFaceScreen
import io.github.stevep99.scouty.ui.menu.MenuScreen
import io.github.stevep99.scouty.ui.movement.MovementScreen
import io.github.stevep99.scouty.ui.settings.SettingsScreen
import io.github.stevep99.scouty.ui.theme.ScoutyTheme

private val log = Logger.withTag("MainActivity")

class MainActivity : ComponentActivity() {

    private lateinit var vm: MainViewModel

    // Flavor-specific: which robot SDK service (if any) is available in this build,
    // resolved from the build parameter ROBOT_SDK. The binding itself is owned by
    // ScoutyApplication so it outlives this Activity.
    private val robotSdkConfig = RobotSdkConfigProvider.instance
    private val supportsMovement = robotSdkConfig.supportsMovement

    private val gamepadInput = GamepadInput()

    /**
     * Gamepad input is handled here rather than per-screen so the controller works from
     * any screen, including while the voice pipeline owns the UI. Keys we don't map fall
     * through so text fields still behave normally.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val source = event.source
        log.d {
            "key=${event.keyCode} act=${event.action} src=0x${Integer.toHexString(source)} dev=${event.deviceId}"
        }
        val isGamepad = source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
        if (isGamepad && supportsMovement && gamepadInput.onKeyEvent(event)) return true
        return super.dispatchKeyEvent(event)
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            vm.initSpeechRecognizer()
        } else {
            vm.onMicPermissionDenied()
            Toast.makeText(this, "Microphone permission required for voice", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        vm = ViewModelProvider(this)[MainViewModel::class.java]

        requestMicPermission()

        setContent {
            ScoutyTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    when (vm.currentScreen) {
                        Screen.Face -> RobotFaceScreen(
                            currentState = vm.currentState,
                            ready = vm.sttReady && vm.ttsReady,
                            onStartListening = { vm.startListeningFromButton() },
                            onStopListening = { vm.stopVoiceInteraction() },
                            onOpenMenu = { vm.navigateTo(Screen.Menu) },
                            modifier = Modifier.padding(innerPadding)
                        )
                        Screen.Menu -> MenuScreen(
                            onFace = { vm.navigateTo(Screen.Face) },
                            onMovement = { vm.navigateTo(Screen.Movement) },
                            onSettings = { vm.navigateTo(Screen.Settings) },
                            showMovement = supportsMovement,
                            modifier = Modifier.padding(innerPadding)
                        )
                        Screen.Movement -> MovementScreen(
                            onAction = { action -> vm.submitMovementAction(action) },
                            onBack = {
                                vm.stopMovementListeningOnBack()
                                vm.navigateTo(Screen.Menu)
                            },
                            onStartListening = { vm.startMovementListening() },
                            onStopListening = { vm.stopMovementListening() },
                            isListening = vm.movementListening,
                            voiceText = vm.movementVoiceText,
                            onVoiceTextConsumed = { vm.consumeVoiceText() },
                            movementMode = vm.movementMode,
                            onMovementModeChange = { mode -> vm.changeMovementMode(mode) },
                            queue = vm.movementQueue,
                            movementAvailable = vm.movementAvailable,
                            requiresConnection = vm.robotConnectionState != null,
                            camera = vm.robotCamera,
                            supportsDrive = vm.supportsDrive,
                            driveReady = vm.driveReady,
                            driveStatus = vm.driveStatus,
                            onDrivePress = vm::beginDrive,
                            onDriveRelease = vm::endDrive,
                            supportsLineFollowing = vm.supportsLineFollowing,
                            lineFollowing = vm.lineFollowing,
                            onLineFollowingChange = vm::setLineFollowing,
                            executing = vm.movementExecuting,
                            onExecute = { vm.submitMovementAction(Action.Execute) },
                            onUndo = { vm.submitMovementAction(Action.Undo) },
                            onClear = { vm.submitMovementAction(Action.Clear) },
                            modifier = Modifier.padding(innerPadding)
                        )
                        else -> SettingsScreen(
                            ttsReady = vm.ttsReady,
                            llmReady = vm.llmReady,
                            sttReady = vm.sttReady,
                            currentState = vm.currentState,
                            llmBaseUrl = vm.llmBaseUrl,
                            llmApiKey = vm.llmApiKey,
                            llmModelName = vm.llmModelName,
                            onLlmBaseUrlChange = { vm.updateLlmBaseUrl(it) },
                            onLlmApiKeyChange = { vm.updateLlmApiKey(it) },
                            onLlmModelNameChange = { vm.updateLlmModelName(it) },
                            onConnectLlm = { vm.connectLlm() },
                            onSpeak = { vm.speak(it) },
                            onGenerate = { vm.generateResponse(it) },
                            onStartListening = { vm.startListeningFromButton() },
                            onOpenMenu = { vm.navigateTo(Screen.Menu) },
                            logs = vm.logs,
                            robotConnectionState = vm.robotConnectionState,
                            robotHost = vm.robotHost,
                            onRobotHostChange = vm::updateRobotHost,
                            onConnectRobot = vm::connectRobot,
                            onDisconnectRobot = vm::disconnectRobot,
                            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding)
                        )
                    }
                }
            }
        }
    }

    private fun requestMicPermission() {
        when {
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> {
                vm.initSpeechRecognizer()
            }
            else -> {
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    override fun onStop() {
        gamepadInput.cancelPending()
        vm.disconnectRobot()
        super.onStop()
    }
}
