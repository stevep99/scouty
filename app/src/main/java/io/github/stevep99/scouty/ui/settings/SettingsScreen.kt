package io.github.stevep99.scouty.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.stevep99.scouty.core.ScoutyState
import io.github.stevep99.scouty.motors.sdk.RobotConnectionState

@Composable
fun SettingsScreen(
    ttsReady: Boolean,
    llmReady: Boolean,
    sttReady: Boolean,
    currentState: ScoutyState,
    llmBaseUrl: String,
    llmApiKey: String,
    llmModelName: String,
    onLlmBaseUrlChange: (String) -> Unit,
    onLlmApiKeyChange: (String) -> Unit,
    onLlmModelNameChange: (String) -> Unit,
    onConnectLlm: () -> Unit,
    onSpeak: (String) -> Unit,
    onGenerate: (String) -> Unit,
    onStartListening: () -> Unit,
    onOpenMenu: () -> Unit,
    logs: List<String>,
    robotConnectionState: RobotConnectionState?,
    robotHost: String,
    onRobotHostChange: (String) -> Unit,
    onConnectRobot: () -> Unit,
    onDisconnectRobot: () -> Unit,
    modifier: Modifier = Modifier
) {
    var inputText by rememberSaveable { mutableStateOf("") }
    var promptText by rememberSaveable { mutableStateOf("Hello! Who are you?") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Scouty Settings",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge
                )
                OutlinedButton(onClick = onOpenMenu) { Text("Menu") }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                StatusChip("TTS", ttsReady)
                StatusChip("LLM", llmReady)
                StatusChip("STT", sttReady)
                if (robotConnectionState != null) {
                    Text(
                        text = "Freenove: ${robotConnectionState.statusLabel}",
                        color = when (robotConnectionState) {
                            RobotConnectionState.Connected -> Color(0xFF4CAF50)
                            is RobotConnectionState.Error -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontSize = 13.sp
                    )
                }
                Text("State: $currentState", fontSize = 13.sp)
                if (currentState == ScoutyState.Listening) {
                    Text("REC", color = Color(0xFFF44336), fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }

        SettingsSection("Event log") {
            val lineHeight = 16.sp
            val minimumLogHeight = with(LocalDensity.current) { lineHeight.toDp() * 4 }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1E1E1E))
                    .padding(6.dp)
                    .heightIn(min = minimumLogHeight),
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                if (logs.isEmpty()) {
                    Text("No events yet", color = Color(0xFFB0BEC5), fontSize = 12.sp, lineHeight = lineHeight)
                }
                logs.forEach { entry ->
                    Text(
                        text = entry,
                        color = when {
                            entry.startsWith("[SPEECH]") -> Color(0xFF89DDFF)
                            entry.startsWith("[INPUT]") -> Color(0xFF82B1FF)
                            entry.startsWith("[TTS]") -> Color(0xFFC3E88D)
                            entry.startsWith("[LLM]") -> Color(0xFFFFCB6B)
                            entry.startsWith("[MODEL]") -> Color(0xFFC792EA)
                            entry.startsWith("[PARSE]") -> Color(0xFFC792EA)
                            entry.startsWith("[ERROR]") -> Color(0xFFFF5370)
                            entry.startsWith("[STT]") -> Color(0xFF80CBC4)
                            else -> Color(0xFFB0BEC5)
                        },
                        fontSize = 12.sp,
                        lineHeight = lineHeight,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        SettingsSection("LLM settings") {
            OutlinedTextField(
                value = llmBaseUrl,
                onValueChange = onLlmBaseUrlChange,
                label = { Text("Base URL") },
                placeholder = { Text("http://192.168.1.1:8080/v1") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = llmApiKey,
                onValueChange = onLlmApiKeyChange,
                label = { Text("API key") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = llmModelName,
                onValueChange = onLlmModelNameChange,
                label = { Text("Model") },
                placeholder = { Text("auto") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Button(onClick = onConnectLlm, enabled = llmBaseUrl.isNotBlank()) {
                Text("Connect")
            }
        }

        if (robotConnectionState != null) {
            SettingsSection("Freenove") {
                val canConnect = robotConnectionState == RobotConnectionState.Disconnected ||
                    robotConnectionState is RobotConnectionState.Error
                OutlinedTextField(
                    value = robotHost,
                    onValueChange = onRobotHostChange,
                    label = { Text("Host") },
                    placeholder = { Text("Hostname or IPv4 address") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = canConnect
                )
                Text(
                    if (robotConnectionState is RobotConnectionState.Error) {
                        "${robotConnectionState.statusLabel}. ${robotConnectionState.message}"
                    } else {
                        robotConnectionState.statusLabel
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                if (canConnect) {
                    Button(onClick = onConnectRobot, enabled = robotHost.isNotBlank()) {
                        Text("Connect")
                    }
                } else {
                    OutlinedButton(
                        onClick = onDisconnectRobot,
                        enabled = robotConnectionState != RobotConnectionState.Disconnecting
                    ) {
                        Text("Disconnect")
                    }
                }
            }
        }

        SettingsSection("Test controls") {
            when (currentState) {
                ScoutyState.Thinking -> {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp),
                        color = Color(0xFFFFCB6B),
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                }
                ScoutyState.Listening -> {
                    Button(
                        onClick = { /* speech recognizer handles this */ },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF44336))
                    ) {
                        Text("Listening... speak now")
                    }
                }
                ScoutyState.Speaking -> {
                    Button(
                        onClick = { /* TTS handles this */ },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF89DDFF))
                    ) {
                        Text("Speaking...")
                    }
                }
                else -> {
                    // Idle / Moving
                    Button(
                        onClick = onStartListening,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = sttReady && ttsReady,
                    ) {
                        Text("Tap to talk")
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top
            ) {
                OutlinedTextField(
                    value = promptText,
                    onValueChange = { promptText = it },
                    label = { Text("Prompt") },
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
                Button(
                    onClick = {
                        if (promptText.isNotBlank()) onGenerate(promptText)
                    },
                    modifier = Modifier.padding(top = 8.dp),
                    enabled = llmReady && promptText.isNotBlank()
                ) { Text("Go") }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    label = { Text("TTS") },
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
                Button(
                    onClick = {
                        if (inputText.isNotBlank()) onSpeak(inputText)
                    },
                    enabled = ttsReady && inputText.isNotBlank()
                ) { Text("Speak") }
            }
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        HorizontalDivider()
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() }
        )
        content()
    }
}

@Composable
private fun StatusChip(label: String, ready: Boolean) {
    Text(
        text = "$label:${if (ready) "Ok" else "--"}",
        color = if (ready) Color(0xFF4CAF50) else Color(0xFFF44336),
        fontSize = 13.sp
    )
}

private val RobotConnectionState.statusLabel: String
    get() = when (this) {
        RobotConnectionState.Disconnected -> "Disconnected"
        RobotConnectionState.Connecting -> "Connecting…"
        RobotConnectionState.Connected -> "Connected"
        RobotConnectionState.Disconnecting -> "Disconnecting…"
        is RobotConnectionState.Error -> "Connection failed"
    }
