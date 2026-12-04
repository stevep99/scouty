package io.github.stevep99.scouty.ui.movement

import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.stevep99.scouty.core.Action
import io.github.stevep99.scouty.core.Motion
import io.github.stevep99.scouty.core.MovementMode
import io.github.stevep99.scouty.motors.sdk.RobotCamera

private val Motion.label: String
    get() = when (this) {
        Motion.Forward -> "Forward"
        Motion.Backward -> "Back"
        Motion.Left -> "Left"
        Motion.Right -> "Right"
        Motion.Wiggle -> "Wiggle"
        Motion.Dance -> "Dance"
    }

private val Motion.icon: String
    get() = when (this) {
        Motion.Forward -> "\u25B2"
        Motion.Backward -> "\u25BC"
        Motion.Left -> "\u25C0"
        Motion.Right -> "\u25B6"
        Motion.Wiggle -> "~"
        Motion.Dance -> "\u266B"
    }

private val Motion.containerColor: Color
    get() = when (this) {
        Motion.Wiggle -> Color(0xFFFF9800)
        Motion.Dance -> Color(0xFF9C27B0)
        else -> Color(0xFF455A64)
    }

private fun Action.label(motion: Motion): String = when (this) {
    Action.Stop -> "Stop"
    is Action.MovementAction -> motion.label
    else -> ""
}

private fun Action.icon(motion: Motion): String = when (this) {
    Action.Stop -> "\u25A0"
    is Action.MovementAction -> motion.icon
    else -> ""
}

@Composable
fun MovementScreen(
    onAction: (Action) -> Unit,
    onBack: () -> Unit,
    onStartListening: () -> Unit,
    onStopListening: () -> Unit,
    isListening: Boolean,
    voiceText: String?,
    onVoiceTextConsumed: () -> Unit,
    movementMode: MovementMode,
    onMovementModeChange: (MovementMode) -> Unit,
    queue: List<Action>,
    executing: Boolean,
    movementAvailable: Boolean,
    requiresConnection: Boolean,
    camera: RobotCamera?,
    supportsDrive: Boolean,
    driveReady: Boolean,
    driveStatus: String?,
    onDrivePress: (Motion) -> Boolean,
    onDriveRelease: (Motion) -> Unit,
    supportsLineFollowing: Boolean,
    lineFollowing: Boolean,
    onLineFollowingChange: (Boolean) -> Unit,
    onExecute: () -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pan = remember(camera, movementAvailable) { mutableIntStateOf(90) }
    val tilt = remember(camera, movementAvailable) { mutableIntStateOf(90) }
    val driving = movementMode == MovementMode.DRIVE
    val showSpecialMoves = !requiresConnection
    val manualAvailable = movementAvailable && !lineFollowing
    val scrollControls = camera != null || supportsLineFollowing
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Movement", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (scrollControls) {
                    Button(
                        onClick = { onAction(Action.Stop) },
                        enabled = movementAvailable,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) { Text("Stop") }
                }
                OutlinedButton(onClick = onBack) { Text("Menu") }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider()
        Column(
            modifier = if (scrollControls) Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                else Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) controls@{
            Spacer(modifier = Modifier.height(12.dp))

            if (requiresConnection && !movementAvailable) {
                Text("Connect to the robot in Settings to enable movement.")
                Spacer(modifier = Modifier.height(8.dp))
            }

            if (supportsLineFollowing) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = !lineFollowing,
                        onClick = { onLineFollowingChange(false) },
                        enabled = movementAvailable && lineFollowing,
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                    ) { Text("Manual") }
                    SegmentedButton(
                        selected = lineFollowing,
                        onClick = { onLineFollowingChange(true) },
                        enabled = movementAvailable && !lineFollowing && !driving,
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                    ) { Text("Line follow") }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            val modes = if (supportsDrive) {
                listOf(MovementMode.QUEUE, MovementMode.IMMEDIATE, MovementMode.DRIVE)
            } else {
                listOf(MovementMode.QUEUE, MovementMode.IMMEDIATE)
            }
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                modes.forEachIndexed { index, mode ->
                    SegmentedButton(
                        selected = movementMode == mode,
                        onClick = { onMovementModeChange(mode) },
                        enabled = manualAvailable && (!executing || mode == MovementMode.DRIVE || driving),
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = modes.size)
                    ) {
                        Text(when (mode) {
                            MovementMode.QUEUE -> "Queue"
                            MovementMode.IMMEDIATE -> "Immediate"
                            MovementMode.DRIVE -> "Drive"
                        })
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (driving) {
                if (driveStatus != null) {
                    Text(driveStatus, style = MaterialTheme.typography.bodyMedium)
                    Spacer(modifier = Modifier.height(8.dp))
                }
                DriveControls(camera, movementAvailable, driveReady, onDrivePress, onDriveRelease) {
                    if (camera != null) CameraAimControls(camera, pan, tilt)
                }
                return@controls
            }

            // D-Pad
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ActionButton(
                    Action.MovementAction(Motion.Forward),
                    enabled = manualAvailable && !executing
                ) { onAction(it) }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ActionButton(
                        Action.MovementAction(Motion.Left),
                        enabled = manualAvailable && !executing
                    ) { onAction(it) }
                    if (scrollControls) {
                        Spacer(Modifier.width(90.dp))
                    } else {
                        ActionButton(Action.Stop, enabled = movementAvailable) { onAction(it) }
                    }
                    ActionButton(
                        Action.MovementAction(Motion.Right),
                        enabled = manualAvailable && !executing
                    ) { onAction(it) }
                }
                ActionButton(
                    Action.MovementAction(Motion.Backward),
                    enabled = manualAvailable && !executing
                ) { onAction(it) }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Special actions + Voice
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (showSpecialMoves) {
                    ActionButton(
                        Action.MovementAction(Motion.Wiggle),
                        enabled = manualAvailable && !executing
                    ) { onAction(it) }
                    ActionButton(
                        Action.MovementAction(Motion.Dance),
                        enabled = manualAvailable && !executing
                    ) { onAction(it) }
                }
                // Voice button
                Button(
                    onClick = { if (isListening) onStopListening() else onStartListening() },
                    enabled = movementAvailable || isListening,
                    modifier = Modifier.width(90.dp).height(72.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isListening) Color(0xFFF44336) else Color(0xFF00897B)
                    )
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("\uD83C\uDF99", fontSize = 18.sp)
                        Text(
                            if (isListening) "Listening" else "Voice",
                            fontSize = 9.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            // Voice hint
            if (isListening) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    if (lineFollowing) {
                        "Say stop to return to manual mode"
                    } else if (movementMode == MovementMode.IMMEDIATE) {
                        if (showSpecialMoves) "Say forward, left, right, back, stop, or dance"
                        else "Say forward, left, right, back, or stop"
                    } else {
                        "Say: forward, left, then forward (queued, then say execute)"
                    },
                    fontSize = 11.sp,
                    color = Color(0xFF80CBC4),
                    textAlign = TextAlign.Center
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))

            if (lineFollowing) {
                Text("Line following requested", style = MaterialTheme.typography.bodySmall)
            } else if (movementMode == MovementMode.IMMEDIATE) {
                Text(
                    "Immediate mode - commands run right away",
                    fontSize = 12.sp,
                    color = Color(0xFF888888)
                )
            } else {
                // Queue display
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Queue (${queue.size})",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onUndo,
                            enabled = manualAvailable && queue.isNotEmpty() && !executing
                        ) { Text("Undo") }
                        OutlinedButton(
                            onClick = onClear,
                            enabled = manualAvailable && queue.isNotEmpty() && !executing
                        ) { Text("Clear") }
                        Button(
                            onClick = onExecute,
                            enabled = manualAvailable && queue.isNotEmpty() && !executing,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4CAF50))
                        ) { Text("Execute (${queue.size})") }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(queue) { action ->
                        Box(
                            modifier = Modifier
                                .height(36.dp)
                                .border(1.dp, Color(0xFF888888), RoundedCornerShape(6.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (action is Action.MovementAction) {
                                Text(
                                    action.motions.joinToString(" ") { it.icon + " " + it.label },
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFFCCCCCC)
                                )
                            } else {
                                Text(
                                    action.label(Motion.Forward),
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFFCCCCCC)
                                )
                            }
                        }
                    }
                }

                if (queue.isEmpty() && !executing) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "Tap buttons or use voice to queue actions",
                            fontSize = 12.sp,
                            color = Color(0xFF888888)
                        )
                    }
                }
            }

            if (camera != null) {
                Spacer(modifier = Modifier.height(16.dp))
                RobotCameraControls(camera, connected = movementAvailable) {
                    CameraAimControls(camera, pan, tilt)
                }
            }
        }
    }
}

@Composable
private fun ActionButton(
    action: Action,
    enabled: Boolean,
    onClick: (Action) -> Unit
) {
    val motion = (action as? Action.MovementAction)?.motions?.firstOrNull()
    Button(
        onClick = { onClick(action) },
        enabled = enabled,
        modifier = Modifier.width(90.dp).height(72.dp),
        shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = motion?.containerColor ?: Color(0xFFF44336)
        )
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(action.icon(motion ?: Motion.Forward), fontSize = 18.sp)
            Text(action.label(motion ?: Motion.Forward), fontSize = 9.sp, textAlign = TextAlign.Center)
        }
    }
}
