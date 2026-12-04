# Scouty

Scouty is an AI robot companion Android app for children. It understands spoken commands and answers back by voice while driving a differential-drive robot.

| ![Scouty Face screen](docs/screenshot_1.png) | ![Scouty Movement screen](docs/screenshot_2.png) |
|----------------------------------------------|--------------------------------------------------|
| Face Screen                                  | Movement Screen                                  |

## Features

- **Voice control** via Android's built-in speech recognizer — say "turn left", "go forward", "dance", or "wiggle"
- **Remote LLM** behind any OpenAI-compatible endpoint — a local server on your network or a cloud provider
- **Voice responses** through Android TTS, spoken concurrently with robot movements
- **Movement screen** with an on-screen D-pad and voice queue:
  - **QUEUE mode** — commands are queued and executed in sequence
  - **IMMEDIATE mode** — each command runs immediately, and "stop" halts the robot
- **Gamepad support** — plug in a USB controller and drive the robot directly, no touching the screen required. See [Gamepad](#gamepad)
- **Time & date** support: ask "what time is it?" or "what's today's date?"
- **Voice navigation**: say "go to the movement screen" or "show your face" to switch screens by voice
- **Face screen** — a face bled out to the screen edges, with eyes and mouth that react to listening, thinking, speaking, and moving
- Continuous listening, so commands flow naturally without repeated button presses

## Architecture

- `MainViewModel` orchestrates the voice pipeline: speech → command parsing → robot actions + spoken confirmation → listen again
- The process-scoped `RobotController` owns the global movement queue and mode for voice, the Movement screen and the gamepad.
- `RobotCommandParser` turns recognized text into `Action`s (`MovementAction` holding an ordered `List<Motion>`, `NavigateTo`, `Stop`, `GetTime`, `GetDate`, `Undo`, `Execute`, `Clear`) via regex, merging consecutive movements into one sequence and parsing LLM-returned `{"motions": [...]}` JSON. Direction words are only intercepted after a movement verb ("turn left", "go forward"); once triggered, remaining direction words in the utterance are parsed as a sequence, so "that's right" is treated as conversation. Full keyword matching applies to voice input (`parse`); LLM replies use `parseLlmOutput`, which only honors the movement JSON and speaks free-text chat verbatim — so casual replies like "how are you today?" never trigger a spurious action.
- Remote LLM behind any OpenAI-compatible Chat Completions endpoint; configured in the Settings screen
- Robot control goes through a flavor-specific bound service with suspend methods per movement, wired in per flavor via `RobotSdkConfig`. Each flavor sets a `ROBOT_SDK` build parameter; `RobotSdkConfigProvider` reflectively instantiates it at runtime. `supportsMovement` gates movement UI and SDK binding, so the `generic` build has no robot at all.
- `ScoutyApplication` and `RobotSdkBinding` keep the Android SDK service bound across Activity recreation. Freenove closes its TCP connection when Scouty goes into the background.
- Gamepad input arrives via `MainActivity.dispatchKeyEvent`. In IMMEDIATE mode, a gamepad movement replaces the active move after it stops. Voice and screen movement requests run in order.

## Gamepad

Plug a USB controller into the Android device running Scouty. The app reads it as a standard Android gamepad while it has focus.

| Control | Action |
|---|---|
| D-pad | forward / backward / turn left / turn right |
| ✕ cross | wiggle |
| ○ circle | dance |
| △ triangle | cancel all movement — queue cleared, robot halted |
| □ square | execute the queue (QUEUE mode only; no-op in IMMEDIATE) |
| R1 | clear the queue |
| L1 | undo the last queued action |
| select | toggle QUEUE / IMMEDIATE |

A full routine is drivable without touching the screen: d-pad to add moves, L1 to correct a mistake, R1 to wipe it, then square to run it.

Notes:

- **Gamepad movement works on A133 and connected Freenove builds.** Wiggle and dance require A133.
- **Analog sticks are ignored.** They drift 1-3 counts at rest on a 0-255 range, which is enough to cause phantom movement.
- **Gamepad input requires the focused Scouty window.** A133 can finish an active move after the Activity closes. Freenove attempts to stop before disconnecting when the Activity stops.

## Build

Scouty uses three build flavors on the `robot` dimension.

```bash
./gradlew assembleGenericDebug    # Default (tablet/generic) build — no robot movement
./gradlew assembleA133Debug       # A133 robot build — movement + proprietary native SDK
./gradlew assembleFreenoveDebug   # Raspberry Pi Freenove car over Wi-Fi
```

`generic` (the default) runs on any tablet with no robot attached and ships all ABIs (minSdk 26, targetSdk 36); `a133` adds the A133 movement SDK and native libraries, restricted to `armeabi-v7a` (32-bit ARM) since the A133 native SDK is only built for that ABI.

> **Note:** the A133 robot build depends on a native binary,
> `libjnicmd_a133.so`, that is **not included** in this repository (unknown license).
> The `a133` flavor compiles without it but won't drive a robot until you restore your
> own vendor copy into `sdk/a133/src/main/jniLibs/armeabi-v7a/`. The `generic` 
> build is unaffected.

Run the corresponding tests with `./gradlew testGenericDebugUnitTest testA133DebugUnitTest testFreenoveDebugUnitTest`.

## Freenove 4WD Smart Car

Run the Freenove server on the Raspberry Pi and put the Android device on the same trusted LAN. Close the Freenove desktop or mobile client first because the server accepts one command client. In Scouty **Settings**, scroll to **Freenove**, enter the Pi's LAN hostname or IPv4 address in **Host**, then tap **Connect**. Scouty saves the host and connects to TCP port 5000. The command connection is independent of the LLM endpoint.

Open **Movement** for the D-pad, voice input and the movement queue. Forward, backward, left and right each send a 350 ms pulse. Straight moves use duty 1000 and turns use duty 1500. Stop interrupts current movement and clears pending commands. Disconnect and app backgrounding attempt to stop the car before closing the connection. Tap Connect again when ready to drive.

Use **Queue** to build a sequence, **Immediate** for short individual moves, and **Drive** for real-time touch control. In Drive, hold an arrow to move, release to stop, and use the live preview to steer. Drive requires the companion Freenove server update that replies to `@DRIVE?`. Scouty shows a message in Drive if the running server does not confirm support. Restart that server after deploying the update. If Drive refreshes stop for 400 ms, the Pi stops the motors and closes the command connection.

On **Movement**, open **Camera** to view the live feed and use the **Pan** and **Tilt** sliders. Video uses TCP port 8000 independently of the command connection. The sliders start at a nominal 90° and send positions from 30° to 150°.

Select **Line follow** to hand steering to the Pi’s IR sensors. Scouty clears the movement queue and disables manual driving while line follow is requested. Select **Manual** or press **Stop** to return to manual control.

Test with the wheels lifted first to confirm direction, speed, stopping and servo travel on your hardware. Verify the Pi server stops the motors after an abrupt connection loss, since Scouty can only send Stop over a working connection. The command protocol is unauthenticated. Dance, wiggle, mecanum strafing, and the Pi’s other autonomous modes are outside this release.

## LLM

For natural language chat, Scouty needs access to a running LLM server speaking the OpenAI Chat Completions API. You can run this locally on a machine in the same network or use a cloud-based service.

In **Settings**, scroll to **LLM settings** and fill in these fields.

- **Base URL** — e.g. `http://your-local-ip-address:8080/v1`
- **API key** — only needed for cloud services; leave blank for local servers
- **Model** — optional for local servers serving a single model (auto-detected); required by most cloud providers

Tap **Connect**. The settings are saved on the device and restored on startup.

### Local server (llama.cpp)

On a machine in the same network as the robot:

```bash
# Install llama.cpp, then fetch and serve a model in one go:
llama-server --host 0.0.0.0 --port 8080 -hf Qwen/Qwen3-14B-GGUF:Q4_K_M
```

Then enter `http://<machine-ip-address>:8080/v1` as the Base URL in Scouty.

Other OpenAI-compatible servers work the same way, e.g. Ollama (`http://<ip>:11434/v1`) or LM Studio (`http://<ip>:1234/v1`).

### Cloud provider

Any OpenAI-compatible provider works, e.g. Groq (`https://api.groq.com/openai/v1`), Google Gemini (`https://generativelanguage.googleapis.com/v1beta/openai`), or Mistral (`https://api.mistral.ai/v1`). Sign up with the provider, create an API key, then enter the Base URL, the key, and a model name in Scouty.

Note: using a cloud provider sends the child's spoken requests to that provider.

