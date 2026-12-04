package io.github.stevep99.scouty

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.stevep99.scouty.command.RobotCommandParser
import io.github.stevep99.scouty.core.Action
import io.github.stevep99.scouty.core.Motion
import io.github.stevep99.scouty.core.MovementMode
import io.github.stevep99.scouty.core.Screen
import io.github.stevep99.scouty.core.ScoutyState
import io.github.stevep99.scouty.llm.LlmSettings
import io.github.stevep99.scouty.llm.LlmService
import io.github.stevep99.scouty.llm.RemoteLlmService
import io.github.stevep99.scouty.motors.sdk.RobotConnectionState
import io.github.stevep99.scouty.motors.sdk.RobotSdkConfigProvider
import io.github.stevep99.scouty.robot.RobotController
import io.github.stevep99.scouty.speech.AndroidSpeechRecognizer
import io.github.stevep99.scouty.speech.SpeechResultListener
import io.github.stevep99.scouty.speech.SpeechRecognizer
import io.github.stevep99.scouty.tts.AndroidTtsService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import co.touchlab.kermit.Logger

private val log = Logger.withTag("MainViewModel")

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val ttsService = AndroidTtsService(application)
    private val llmSettings = LlmSettings(application)
    private val commandParser = RobotCommandParser()
    private var speechRecognizer: SpeechRecognizer? = null
    private var llmService: LlmService? = null
    private val robot = RobotController.instance
    private val robotSettings = application.getSharedPreferences("robot_settings", 0)
    private val savedMovementMode: MovementMode
        get() {
            val saved = robotSettings.getString("movement_mode", null)
            return MovementMode.entries.firstOrNull { it.name == saved } ?: MovementMode.IMMEDIATE
        }
    var robotHost by mutableStateOf(robotSettings.getString("host", "").orEmpty())
        private set
    private var robotHostError by mutableStateOf<RobotConnectionState.Error?>(null)
    val robotConnectionState get() = robotHostError ?: robot.connectionState
    val movementAvailable get() = robot.movementAvailable
    val supportsDrive get() = robot.supportsDrive
    val driveReady get() = robot.driveReady
    val driveStatus get() = robot.driveStatus
    fun beginDrive(motion: Motion) = robot.beginDrive(motion)
    fun endDrive(motion: Motion) = robot.endDrive(motion)
    val robotCamera get() = robot.camera
    val supportsLineFollowing get() = robot.supportsLineFollowing
    val lineFollowing get() = robot.lineFollowing

    fun setLineFollowing(enabled: Boolean) = robot.requestLineFollowing(enabled)
    private val canSubmitMovement get() = robot.canSubmitMovement
    private val movementEpoch get() = robot.movementEpoch

    private val speakMovement: (String) -> Unit = { ttsService.speak(it) }
    private val logMovement: (String) -> Unit = { appendLog(it) }

    // Whether this build has a physical robot (movement SDK). Resolved from the build parameter ROBOT_SDK.
    val supportsMovement: Boolean = RobotSdkConfigProvider.instance.supportsMovement

    var ttsReady by mutableStateOf(false)
        private set
    var llmReady by mutableStateOf(false)
        private set
    var sttReady by mutableStateOf(false)
        private set
    var llmBaseUrl by mutableStateOf(llmSettings.baseUrl)
        private set
    var llmApiKey by mutableStateOf(llmSettings.apiKey)
        private set
    var llmModelName by mutableStateOf(llmSettings.modelName)
        private set
    var currentState by mutableStateOf(ScoutyState.Idle)
        private set
    val logs = mutableStateListOf<String>()
    var currentScreen by mutableStateOf(Screen.Face)
        private set
    var movementListening by mutableStateOf(false)
        private set
    var movementVoiceText by mutableStateOf<String?>(null)
        private set
    val movementMode get() = robot.movementMode
    val movementQueue: List<Action> get() = robot.movementQueue
    val movementExecuting get() = robot.movementExecuting

    private var silenceTimeoutJob: Job? = null
    private var voiceSession = 0

    init {
        ttsService.setOnReadyListener { ttsReady = true }
        robot.onSpeak = speakMovement
        robot.onLog = logMovement
        viewModelScope.launch {
            snapshotFlow { robot.connectionState }.collect { state ->
                if (state != null && state != RobotConnectionState.Connected && movementListening) {
                    stopMovementListening()
                }
            }
        }

        if (savedMovementMode != MovementMode.DRIVE) robot.setMode(savedMovementMode)
        viewModelScope.launch {
            snapshotFlow { currentScreen == Screen.Movement && supportsDrive }.collect { canRestoreDrive ->
                if (canRestoreDrive && savedMovementMode == MovementMode.DRIVE) {
                    robot.setMode(MovementMode.DRIVE)
                }
            }
        }

        if (llmSettings.isConfigured()) {
            connectLlm()
        } else {
            addLog("[LLM] No endpoint configured. Enter a Base URL below.")
        }
    }

    fun initSpeechRecognizer() {
        speechRecognizer = AndroidSpeechRecognizer(getApplication())
        sttReady = true
        addLog("[STT] Android speech recognizer ready")
    }

    fun updateRobotHost(host: String) {
        robotHost = host
        robotHostError = null
    }

    fun connectRobot() {
        val host = robotHost.trim()
        if (!HOST_PATTERN.matches(host)) {
            robotHostError = RobotConnectionState.Error("Enter a LAN hostname or IPv4 address")
            return
        }
        robotHostError = null
        robotHost = host
        robotSettings.edit().putString("host", host).apply()
        robot.connect(host)
    }

    fun disconnectRobot() {
        if (robot.connectionState == null) return
        robot.disconnect()
        if (movementListening) stopMovementListening()
    }

    fun navigateTo(screen: Screen) {
        if (currentScreen == Screen.Movement && screen != Screen.Movement && movementMode == MovementMode.DRIVE) {
            robot.setMode(MovementMode.IMMEDIATE)
        }
        if (screen == Screen.Movement && !supportsMovement) {
            addLog("[NAV] Movement screen not available in this build")
            return
        }
        currentScreen = screen
    }

    fun startListeningFromButton() {
        if (currentState != ScoutyState.Idle) return
        if (!sttReady || !ttsReady) {
            addLog("[ERROR] Not all services ready")
            return
        }
        addLog("[STT] Manual trigger")
        viewModelScope.launch { startListening() }
    }

    fun stopVoiceInteraction() {
        if (currentState != ScoutyState.Listening) return
        voiceSession++
        silenceTimeoutJob?.cancel()
        speechRecognizer?.stopListening()
        backToIdle()
        addLog("[STT] Stopped by tap")
    }

    fun updateLlmBaseUrl(value: String) { llmBaseUrl = value }
    fun updateLlmApiKey(value: String) { llmApiKey = value }
    fun updateLlmModelName(value: String) { llmModelName = value }

    fun connectLlm() {
        llmSettings.baseUrl = llmBaseUrl
        llmSettings.apiKey = llmApiKey
        llmSettings.modelName = llmModelName

        val service = RemoteLlmService(llmBaseUrl, llmApiKey, llmModelName)
        service.setOnReadyListener { llmReady = true }
        llmService = service

        addLog("[LLM] Connecting to ${llmBaseUrl.trimEnd('/')} (model: ${llmModelName.ifBlank { "auto-detect" }})...")
        viewModelScope.launch {
            withContext(Dispatchers.IO) { service.loadModel() }
            if (service.isReady) {
                service.resolvedModelName?.let { resolved ->
                    llmModelName = resolved
                    llmSettings.modelName = resolved
                }
            } else {
                addLog("[ERROR] Endpoint unreachable. Check URL/key and that the server is running.")
            }
        }
    }

    fun generateResponse(prompt: String) {
        val service = llmService
        if (service == null || !service.isReady) {
            addLog("[ERROR] LLM not ready")
            return
        }
        if (currentState == ScoutyState.Thinking) return

        addLog("[INPUT] $prompt")
        viewModelScope.launch {
            addLog("[LLM] Generating...")
            currentState = ScoutyState.Thinking
            try {
                val startTime = System.currentTimeMillis()
                val response = withContext(Dispatchers.IO) { service.generate(prompt) }
                val elapsed = System.currentTimeMillis() - startTime
                addLog("[LLM] Response (${elapsed}ms): $response")
            } catch (e: Exception) {
                addLog("[ERROR] ${e.message}")
            } finally {
                backToIdle()
            }
        }
    }

    fun speak(text: String) {
        addLog("[TTS] Speaking: $text")
        ttsService.speak(text)
    }

    fun onMicPermissionDenied() {
        addLog("[ERROR] Microphone permission denied")
    }

    fun changeMovementMode(mode: MovementMode) = robot.setMode(mode) {
        robotSettings.edit().putString("movement_mode", mode.name).apply()
    }

    fun startMovementListening() {
        if (movementListening || !canSubmitMovement) return
        if (!sttReady) {
            addLog("[ERROR] STT not ready")
            return
        }

        val epoch = movementEpoch
        movementListening = true
        addLog("[STT] Movement voice listening...")

        speechRecognizer?.startListening(object : SpeechResultListener {
            override fun onResult(text: String) {
                if (!movementListening) return
                if (epoch != movementEpoch) {
                    movementListening = false
                    return
                }
                addLog("[SPEECH] $text")
                movementVoiceText = text

                val parsed = commandParser.parse(text)
                if (Action.Stop in parsed.actions) {
                    submitMovementAction(Action.Stop)
                } else {
                    parsed.actions.forEach { submitMovementAction(it) }
                }

                val isTerminating = parsed.actions.any { it in TERMINATING_ACTIONS }
                if (isTerminating) {
                    movementListening = false
                } else {
                    movementListening = false
                    viewModelScope.launch {
                        delay(100)
                        if (epoch == movementEpoch && currentScreen == Screen.Movement) {
                            startMovementListening()
                        }
                    }
                }
            }

            override fun onError(error: String) {
                if (epoch != movementEpoch) {
                    movementListening = false
                    return
                }
                addLog("[STT] $error")
                if (error in CONTINUABLE_ERRORS && movementListening) {
                    movementListening = false
                    viewModelScope.launch {
                        delay(100)
                        if (epoch == movementEpoch && currentScreen == Screen.Movement) {
                            startMovementListening()
                        }
                    }
                } else {
                    movementListening = false
                }
            }
        })

        silenceTimeoutJob?.cancel()
        silenceTimeoutJob = viewModelScope.launch {
            delay(SILENCE_TIMEOUT_MS)
            addLog("[STT] Silence timeout")
            speechRecognizer?.stopListening()
            movementListening = false
        }
    }

    fun stopMovementListening() {
        silenceTimeoutJob?.cancel()
        speechRecognizer?.stopListening()
        movementListening = false
    }

    fun stopMovementListeningOnBack() {
        if (movementListening) {
            speechRecognizer?.stopListening()
            movementListening = false
        }
    }

    fun consumeVoiceText() {
        movementVoiceText = null
    }

    fun submitMovementAction(action: Action) {
        if (action == Action.Stop && movementListening) stopMovementListening()
        robot.submit(action)
    }

    private fun startListening() {
        silenceTimeoutJob?.cancel()
        currentState = ScoutyState.Listening
        addLog("[STT] Listening...")

        val session = ++voiceSession
        val epoch = movementEpoch.takeIf { canSubmitMovement }

        speechRecognizer?.startListening(object : SpeechResultListener {
            override fun onResult(text: String) {
                if (session != voiceSession) return
                addLog("[SPEECH] $text")
                silenceTimeoutJob?.cancel()
                runPipeline(text, epoch)
            }

            override fun onError(error: String) {
                if (session != voiceSession) return
                addLog("[STT] $error")
                silenceTimeoutJob?.cancel()
                backToIdle()
            }
        })

        silenceTimeoutJob = viewModelScope.launch {
            delay(SILENCE_TIMEOUT_MS)
            addLog("[STT] Silence timeout — going back to idle")
            speechRecognizer?.stopListening()
            backToIdle()
        }
    }

    private fun backToIdle() {
        currentState = ScoutyState.Idle
        silenceTimeoutJob?.cancel()
    }

    private fun runPipeline(userMessage: String, epoch: Int?) {
        currentState = ScoutyState.Thinking

        val response = commandParser.parse(userMessage)

        if (response.actions.isNotEmpty()) {
            addLog("[RESPONSE] $response")
            viewModelScope.launch {
                try {
                    val speech = handlePipelineActions(response.actions, epoch)
                    if (!speech.isNullOrBlank()) speakAndListen(speech) else {
                        delay(POST_ACTION_GRACE_MS)
                        startListening()
                    }
                } catch (e: Exception) {
                    addLog("[ERROR] Pipeline failed: ${e.message}")
                    backToIdle()
                }
            }
            return
        }

        val service = llmService
        if (service == null || !service.isReady) {
            addLog("[ERROR] LLM not ready")
            backToIdle()
            return
        }

        viewModelScope.launch {
            try {
                addLog("[LLM] Thinking...")
                val startTime = System.currentTimeMillis()
                val rawResponse = withContext(Dispatchers.IO) { service.generate(userMessage) }
                val elapsed = System.currentTimeMillis() - startTime
                addLog("[LLM] Raw (${elapsed}ms): $rawResponse")

                val llmParsed = commandParser.parseLlmOutput(rawResponse)
                addLog("[PARSE] speech=\"${llmParsed.speech}\" actions=${llmParsed.actions}")

                val speech = handlePipelineActions(llmParsed.actions, epoch)
                val finalSpeech = if (llmParsed.actions.isNotEmpty()) speech else llmParsed.speech.ifBlank { null }

                if (!finalSpeech.isNullOrBlank()) speakAndListen(finalSpeech) else {
                    addLog("[LLM] Reply was empty — saying fallback")
                    speakAndListen(NO_REPLY_FALLBACK)
                }
            } catch (e: Exception) {
                addLog("[ERROR] Pipeline failed: ${e.message}")
                speakAndListen(NO_REPLY_FALLBACK)
            }
        }
    }

    private fun speakAndListen(text: String) {
        if (text.isBlank()) {
            addLog("[TTS] Empty speech, going back to idle")
            backToIdle()
            return
        }
        currentState = ScoutyState.Speaking
        addLog("[TTS] Speaking: $text")
        ttsService.setOnUtteranceDoneListener {
            viewModelScope.launch {
                addLog("[TTS] Done, listening again...")
                startListening()
            }
        }
        ttsService.speak(text)
    }

    private suspend fun handlePipelineActions(actions: List<Action>, epoch: Int?): String? {
        val speechParts = mutableListOf<String>()
        val hasStop = Action.Stop in actions
        if (hasStop && epoch == movementEpoch) submitMovementAction(Action.Stop)
        for (action in actions) {
            when (action) {
                is Action.MovementAction, is Action.Stop,
                is Action.Undo, is Action.Execute, is Action.Clear -> {
                    if (!hasStop && epoch == movementEpoch) submitMovementAction(action)
                }
                is Action.GetTime -> speechParts.add(handleTime())
                is Action.GetDate -> speechParts.add(handleDate())
                is Action.NavigateTo -> {
                    navigateTo(action.screen)
                    speechParts.add(navigateSpeech(action.screen))
                }
                else -> {}
            }
        }
        return speechParts.joinToString(" ").ifBlank { null }
    }

    private fun navigateSpeech(screen: Screen): String = when (screen) {
        Screen.Movement -> "Opening the movement screen."
        Screen.Face -> "Okay, back to my face."
        else -> ""
    }

    private fun handleTime(): String =
        "It's ${SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())} right now."

    private fun handleDate(): String =
        "Today is ${SimpleDateFormat("EEEE d MMMM yyyy", Locale.getDefault()).format(Date())}."

    private fun addLog(message: String) {
        log.i(message)
        appendLog(message)
    }

    private fun appendLog(message: String) {
        logs.add(message)
        if (logs.size > MAX_LOG_ENTRIES) {
            logs.removeRange(0, logs.size - MAX_LOG_ENTRIES)
        }
    }

    override fun onCleared() {
        silenceTimeoutJob?.cancel()
        speechRecognizer?.destroy()
        if (robot.onSpeak === speakMovement) robot.onSpeak = null
        if (robot.onLog === logMovement) robot.onLog = null
        ttsService.shutdown()
        llmService?.unloadModel()
        super.onCleared()
    }

    companion object {
        private val HOST_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9.-]{0,252}")
        private const val MAX_LOG_ENTRIES = 10
        private const val POST_ACTION_GRACE_MS = 600L
        private const val SILENCE_TIMEOUT_MS = 15_000L
        private const val NO_REPLY_FALLBACK = "Sorry, I could not answer that time. Can you ask me again?"
        private val TERMINATING_ACTIONS = setOf(Action.Execute, Action.Clear, Action.Stop)
        private val CONTINUABLE_ERRORS = setOf("No speech detected", "Speech timeout")
    }
}
