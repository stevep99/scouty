package io.github.stevep99.scouty.ui.movement

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import io.github.stevep99.scouty.motors.sdk.CameraAxis
import io.github.stevep99.scouty.motors.sdk.RobotCamera
import io.github.stevep99.scouty.motors.sdk.RobotVideoState
import kotlin.math.roundToInt

@Composable
internal fun RobotCameraControls(
    camera: RobotCamera,
    connected: Boolean,
    aimControls: @Composable () -> Unit
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Camera", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            OutlinedButton(
                onClick = { expanded = !expanded },
                enabled = connected || expanded
            ) { Text(if (expanded) "Hide preview" else "Show preview") }
        }
        if (expanded && connected) {
            CameraPreview(camera)
            aimControls()
        }
    }
}

@Composable
internal fun CameraAimControls(camera: RobotCamera, pan: MutableIntState, tilt: MutableIntState) {
    AimSlider(camera, CameraAxis.Pan, "Pan", pan)
    AimSlider(camera, CameraAxis.Tilt, "Tilt", tilt)
}

@Composable
internal fun CameraPreview(camera: RobotCamera) {
    var attempt by remember { mutableIntStateOf(0) }
    var visible by remember { mutableStateOf(false) }
    var video by remember(camera, attempt, visible) { mutableStateOf<RobotVideoState?>(null) }
    if (visible) {
        LaunchedEffect(camera, attempt) {
            camera.video().collect { video = it }
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(180.dp)
            .onGloballyPositioned { visible = !it.boundsInWindow().isEmpty },
        contentAlignment = Alignment.Center
    ) {
        when (val state = video) {
            null -> Text("Connecting to camera…")
            is RobotVideoState.Frame -> Image(
                bitmap = state.bitmap.asImageBitmap(),
                contentDescription = "Live robot camera",
                modifier = Modifier.fillMaxSize()
            )
            is RobotVideoState.Error -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Camera unavailable. ${state.message}", color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = { attempt++ }) { Text("Retry camera") }
            }
        }
    }
}

@Composable
private fun AimSlider(
    camera: RobotCamera,
    axis: CameraAxis,
    label: String,
    position: MutableIntState
) {
    Text("$label ${position.intValue}°")
    Slider(
        value = position.intValue.toFloat(),
        onValueChange = {
            val angle = it.roundToInt()
            if (angle != position.intValue) {
                position.intValue = angle
                camera.aim(axis, angle)
            }
        },
        onValueChangeFinished = { camera.aim(axis, position.intValue) },
        valueRange = 30f..150f
    )
}
