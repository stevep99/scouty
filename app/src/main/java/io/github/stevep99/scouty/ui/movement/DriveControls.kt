package io.github.stevep99.scouty.ui.movement

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.stevep99.scouty.core.Motion
import io.github.stevep99.scouty.motors.sdk.RobotCamera

@Composable
internal fun DriveControls(
    camera: RobotCamera?,
    connected: Boolean,
    enabled: Boolean,
    onPress: (Motion) -> Boolean,
    onRelease: (Motion) -> Unit,
    aimControls: @Composable () -> Unit
) {
    BoxWithConstraints {
        val pad: @Composable () -> Unit = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Hold an arrow to drive. Release to stop.", style = MaterialTheme.typography.bodySmall)
                DriveArrow(Motion.Forward, "▲", "Forward", enabled, onPress, onRelease)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DriveArrow(Motion.Left, "◀", "Left", enabled, onPress, onRelease)
                    DriveArrow(Motion.Backward, "▼", "Reverse", enabled, onPress, onRelease)
                    DriveArrow(Motion.Right, "▶", "Right", enabled, onPress, onRelease)
                }
            }
        }
        if (maxWidth >= 520.dp && camera != null && connected) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    CameraPreview(camera)
                    aimControls()
                }
                pad()
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (camera != null && connected) CameraPreview(camera)
                pad()
                if (camera != null && connected) {
                    Column { aimControls() }
                }
            }
        }
    }
}

@Composable
private fun DriveArrow(
    motion: Motion,
    arrow: String,
    label: String,
    enabled: Boolean,
    onPress: (Motion) -> Boolean,
    onRelease: (Motion) -> Unit
) {
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    var pressed by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier
            .size(width = 72.dp, height = 54.dp)
            .semantics { contentDescription = "Hold to drive $label" }
            .pointerInput(enabled, motion) {
                if (!enabled) return@pointerInput
                detectTapGestures(onPress = {
                    if (press(motion)) {
                        pressed = true
                        try {
                            tryAwaitRelease()
                        } finally {
                            release(motion)
                            pressed = false
                        }
                    }
                })
            },
        shape = RoundedCornerShape(8.dp),
        color = when {
            pressed -> MaterialTheme.colorScheme.primary
            enabled -> MaterialTheme.colorScheme.secondaryContainer
            else -> MaterialTheme.colorScheme.surfaceVariant
        }
    ) {
        Box(contentAlignment = Alignment.Center) { Text(arrow, style = MaterialTheme.typography.titleLarge) }
    }
}
