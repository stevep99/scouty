# Freenove support in Scouty

## Scope

Add a `freenove` Android product flavor for the Raspberry Pi car. Support forward, backward, left turn, right turn and stop through Scouty's existing movement inputs, plus live camera video, camera pan and tilt, and starting and stopping the car's IR line-following mode. Use the existing Freenove TCP protocol. Wi-Fi discovery, mecanum strafing, rotation mode, dance, wiggle, lights, buzzer, battery telemetry, and the light- and ultrasonic-following modes are outside this release.

Use the existing Movement screen for the car controls and Settings for a saved host and explicit Connect/Disconnect. Treat line following as a UI control in the first release. Existing directional voice and queue inputs continue to use the same movement actions. Use the desktop client's four-wheel forward/turn mapping as the baseline and confirm direction and speed on the installed wheels before tuning durations.

## 1. Add the flavor and connection

- Add `freenove` to the `robot` dimension in `app/build.gradle.kts` and add `app/src/freenove/` with a Freenove `RobotSdkConfig`, a bound `SdkService` implementation, and a manifest declaration for the non-exported service. Point `BuildConfig.ROBOT_SDK` at the config and reuse the existing binding in `MainActivity` and `sdk:common`. The TCP implementation can live in the flavor source set and uses Android/JVM sockets without A133 native dependencies or ABI filters.
- Expose small optional capabilities for connection, video, pan/tilt and line follow through interfaces visible to main source. Keep Freenove protocol code flavor-local and gate the controls from those capabilities. `MainViewModel.executeRobotAction` already calls `SdkService`; the older `robot/RobotService` stub is not the movement executor.
- Save the LAN hostname or IPv4 address in robot settings, independently of LLM settings. Show disconnected, connecting, connected and error states, and gate movement on the command connection. Handle permission or LAN access failures on supported Android versions. Freenove has a single client per port, so disconnect the vendor client before testing. The protocol has no authentication; use the car on the trusted LAN.
- Use port 5000 for the command socket. Use a serialized writer, bounded connection timeouts and off-main-thread I/O. Monitor EOF/errors, drain incoming data, and close the socket to cancel blocked reads. Cancel pending movements on error or host change. Reconnect into idle manual mode and require a fresh movement action.

## 2. Implement direction and Stop

Commands are UTF-8 text with `#` separators and a trailing LF. For `CMD_MOTOR`, the four duties follow front-left, rear-left, front-right, rear-right order.

| Direction | Duty signs |
| --- | --- |
| Forward | + + + + |
| Backward | − − − − |
| Turn left | − − + + |
| Turn right | + + − − |
| Stop | 0 0 0 0 |

For example, Stop sends `CMD_MOTOR#0#0#0#0\n` (where `\n` represents LF). Use a conservative initial duty and calibrate on the Pi. The server already applies its own scaling, limits and installed motor polarity. Leave the client independent of that polarity.

- Implement the four existing suspend SDK movement methods as timed pulses so voice, D-pad and queued actions have consistent behavior. Follow each pulse with zero duty, including on coroutine cancellation. Surface unsupported dance/wiggle clearly in this flavor without sending movement commands.
- Give Stop priority over pending work and send zero duty before any spoken confirmation. Check both queue and immediate executors in `MainViewModel`: the immediate loop currently waits for the active job when processing a queued direction, and Stop currently speaks before sending the command. Ensure Stop can interrupt either executor and that cancellation cannot replay stale commands or stop a later movement.
- On intentional disconnect and app backgrounding, attempt a bounded stop before releasing the command socket. Test abrupt socket and Wi-Fi loss separately. The current Pi server removes disconnected clients without zeroing motors or cancelling line following. An app cannot send Stop over a dead connection. Track a small companion server change separately for disconnect handling and command liveness, and verify it on hardware before relying on untethered driving or line following. Include TCP framing in that review: the current server splits individual receive chunks, so a single app write can still be split in transit. Any server fix should preserve compatibility with the existing clients.

## 3. Add camera video and aim controls

- Port 8000 is a separate TCP connection. Read exactly four bytes as an unsigned little-endian length, then exactly that many JPEG bytes. Apply a bounded frame size before allocation. Handle partial reads, EOF, invalid lengths and decode failures. Decode off the UI thread and publish only the latest frame so a slow display cannot build a queue. Start streaming when the preview is visible and close its socket when leaving the preview or backgrounding. A video error leaves command controls available.
- Put the live preview and two sliders on the Movement screen. Use `CMD_SERVO#0#ANGLE\n` for pan and `CMD_SERVO#1#ANGLE\n` for tilt. Start the UI at a nominal 90° and verify actual travel limits and orientation on the mounted assembly. The local server already reverses tilt, so avoid a second inversion in Scouty. Coalesce slider updates, send the final value on release, and avoid sending a position merely because the UI was recreated.

## 4. Add explicit line following

- Send `CMD_MODE#2\n` to start the IR mode and `CMD_MODE#0\n` to return to manual mode and stop. Use numeric values from server dispatch. The desktop client's `four` line-mode token maps to numeric 2 in `message.py`; numeric 4 is not the equivalent.
- Show Manual and Line follow as distinct states. The protocol has no mode acknowledgement, so show the requested state while connected and reset it on disconnect. Before starting line follow, stop current motion and clear pending movement work. While active, disable queued/manual movement until the user selects Manual or presses Stop. Stop should request manual mode and zero duty. Reconnection must never resume line following automatically.
- Keep steering on the Pi. `CMD_LINE` can request three IR readings (a `CMD_MODE#4#LEFT#CENTER#RIGHT\n` response), but sensor indicators are unnecessary to start and stop autonomous tracking.

## 5. Verify and document

- Add flavor tests for exact encoded bytes, direction signs, servo channels, mode transitions, timed stop on cancellation, urgent Stop with queued actions, reconnect without replay, and the JPEG reader with fragmented and malformed input. Exercise the two sockets with a fake Pi server before hardware tests.
- Run `./gradlew assembleFreenoveDebug testFreenoveDebugUnitTest` and regression builds and unit tests for `generic` and `a133`. The vendor native binary is needed to exercise A133 movement on-device.
- Test against the Pi's systemd service with the wheels lifted first. Confirm four directions and prompt stop from D-pad, voice and queued movements. Check video while driving, both camera axes, entering and leaving line mode, and Stop during line follow. Test preview reopen, backgrounding, app termination, command and video socket loss, and Wi-Fi interruption. Verify actual motor idle after loss against the companion server behavior before floor testing. Then run a short line-following course.
- Update Scouty's README and `AGENTS.md` during implementation with the new flavor, build commands, configuration and feature limits.

## Source references

Scouty entry points are `app/build.gradle.kts`, `RobotSdkConfigProvider.kt`, `MainActivity.kt`, `MainViewModel.kt`, and `sdk/common/.../SdkService.kt`. Freenove protocol references are `Code/Client/Main.py` (movement, servo and mode commands), `Code/Client/Video.py` (TCP ports and framing), and `Code/Server/main.py`, `message.py`, `motor.py`, `servo.py`, `car.py`, `server.py` and `tcp_server.py` (actual dispatch and connection behavior) in the sibling Freenove repository.
