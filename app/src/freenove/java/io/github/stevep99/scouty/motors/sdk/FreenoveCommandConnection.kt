package io.github.stevep99.scouty.motors.sdk

import io.github.stevep99.scouty.core.Motion
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel
import java.nio.channels.UnresolvedAddressException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Call from the service's owning dispatcher. Socket operations run on Dispatchers.IO. */
internal class FreenoveCommandConnection(
    private val scope: CoroutineScope,
    private val port: Int = 5000
) : NetworkRobotConnection {
    private val state = MutableStateFlow<RobotConnectionState>(RobotConnectionState.Disconnected)
    override val connectionState = state.asStateFlow()

    private class Session(val host: String) {
        val aim = CameraAxis.entries.associateWith { Channel<Int>(Channel.CONFLATED) }
        val writer = Mutex()
        val driveConfirmed = CompletableDeferred<Unit>()
        var channel: SocketChannel? = null
        lateinit var job: Job
        var failure: String? = null
    }

    private var session: Session? = null

    override fun connect(host: String) {
        if (session != null) return
        val current = Session(host)
        session = current
        state.value = RobotConnectionState.Connecting
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            current.job = coroutineContext.job
            try {
                val channel = withContext(Dispatchers.IO) {
                    val address = InetSocketAddress(host, port)
                    ensureActive()
                    val socket = SocketChannel.open()
                    // Record ownership before a cancellation can discard the return value.
                    current.channel = socket
                    socket.configureBlocking(false)
                    socket.socket().tcpNoDelay = true
                    socket.socket().keepAlive = true
                    val connected = withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
                        socket.connect(address)
                        while (!socket.finishConnect()) delay(POLL_INTERVAL_MS)
                        true
                    }
                    if (connected == null) throw IOException("Connection timed out")
                    socket
                }
                write(current, MANUAL_STOP)
                ensureActive()
                state.value = RobotConnectionState.Connected
                coroutineScope {
                    for ((axis, angles) in current.aim) {
                        launch {
                            val channelNumber = if (axis == CameraAxis.Pan) 0 else 1
                            for (angle in angles) {
                                write(current, "CMD_SERVO#$channelNumber#$angle\n", connectedOnly = true)
                                delay(SERVO_INTERVAL_MS)
                            }
                        }
                    }
                    withContext(Dispatchers.IO) {
                        val input = ByteBuffer.allocate(1024)
                        val line = StringBuilder()
                        var overflow = false
                        while (true) {
                            ensureActive()
                            input.clear()
                            when (channel.read(input)) {
                                -1 -> throw EOFException("Car closed the connection")
                                0 -> delay(100)
                                else -> {
                                    input.flip()
                                    while (input.hasRemaining()) {
                                        val character = input.get().toInt().toChar()
                                        if (character == '\n') {
                                            if (!overflow && line.toString() == "@DRIVE#OK") {
                                                current.driveConfirmed.complete(Unit)
                                            }
                                            line.clear()
                                            overflow = false
                                        } else if (line.length < 64) {
                                            line.append(character)
                                        } else {
                                            overflow = true
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (e: IOException) {
                current.failure = e.message ?: "Network I/O failed"
            } catch (e: SecurityException) {
                current.failure = "Local network access denied"
            } catch (e: UnresolvedAddressException) {
                current.failure = "Host could not be resolved"
            } finally {
                val wasConnected = state.value == RobotConnectionState.Connected ||
                    state.value == RobotConnectionState.Disconnecting
                state.value = RobotConnectionState.Disconnecting
                withContext(NonCancellable) {
                    try {
                        if (wasConnected && current.failure == null && current.channel?.isConnected == true) {
                            write(current, MANUAL_STOP)
                        }
                    } finally {
                        withContext(Dispatchers.IO) {
                            runCatching { current.channel?.close() }
                        }
                        session = null
                        state.value = current.failure?.let { RobotConnectionState.Error(it) }
                            ?: RobotConnectionState.Disconnected
                    }
                }
            }
        }
    }

    override fun disconnect() {
        val current = session ?: run {
            state.value = RobotConnectionState.Disconnected
            return
        }
        state.value = RobotConnectionState.Disconnecting
        current.job.cancel()
    }

    suspend fun awaitDisconnect() {
        session?.job?.join()
    }

    suspend fun forwards() = pulse(DUTY, DUTY)
    suspend fun backwards() = pulse(-DUTY, -DUTY)
    suspend fun left() = pulse(-TURN_DUTY, TURN_DUTY)
    suspend fun right() = pulse(TURN_DUTY, -TURN_DUTY)

    private suspend fun pulse(left: Int, right: Int) {
        val current = connectedSession() ?: return
        try {
            write(current, "CMD_MOTOR#$left#$left#$right#$right\n", connectedOnly = true)
            delay(PULSE_MS)
        } finally {
            withContext(NonCancellable) {
                write(current, STOP, connectedOnly = true)
            }
        }
    }

    suspend fun checkDriveSupport(): Boolean {
        val current = connectedSession() ?: return false
        if (!current.driveConfirmed.isCompleted &&
            !write(current, "@DRIVE?\n", connectedOnly = true)
        ) return false
        return withTimeoutOrNull(1200) { current.driveConfirmed.await() } != null &&
            connectedSession() === current
    }

    suspend fun drive(motion: Motion) {
        val current = connectedSession() ?: return
        val (left, right) = when (motion) {
            Motion.Forward -> DUTY to DUTY
            Motion.Backward -> -DUTY to -DUTY
            Motion.Left -> -TURN_DUTY to TURN_DUTY
            Motion.Right -> TURN_DUTY to -TURN_DUTY
            else -> return
        }
        try {
            while (write(current, "@DRIVE#$left#$right\n", connectedOnly = true)) {
                delay(100)
            }
        } finally {
            withContext(NonCancellable) {
                write(current, "@DRIVE#0#0\n", connectedOnly = true)
            }
        }
    }

    suspend fun stop() {
        connectedSession()?.let { write(it, MANUAL_STOP, connectedOnly = true) }
    }

    fun connectedHost(): String? = connectedSession()?.host

    fun aim(axis: CameraAxis, degrees: Int) {
        connectedSession()?.aim?.getValue(axis)?.trySend(degrees.coerceIn(30, 150))
    }

    suspend fun startLineFollowing(): Boolean {
        val current = connectedSession() ?: return false
        return write(current, "CMD_MODE#2\n", connectedOnly = true) &&
            connectedSession() === current
    }

    private fun connectedSession(): Session? =
        session.takeIf { state.value == RobotConnectionState.Connected }

    private suspend fun write(current: Session, command: String, connectedOnly: Boolean = false): Boolean =
        current.writer.withLock {
            if (current.failure != null || (connectedOnly && connectedSession() !== current)) {
                return@withLock false
            }
            val channel = current.channel ?: return@withLock false
            // Complete a frame even if its caller is cancelled. Drop the socket on a partial write.
            withContext(NonCancellable) {
                try {
                    withContext(Dispatchers.IO) {
                        val bytes = ByteBuffer.wrap(command.toByteArray(Charsets.UTF_8))
                        val written = withTimeoutOrNull(WRITE_TIMEOUT_MS) {
                            while (bytes.hasRemaining()) {
                                if (channel.write(bytes) == 0) delay(POLL_INTERVAL_MS)
                            }
                            true
                        }
                        if (written == null) throw IOException("Command write timed out")
                    }
                    true
                } catch (e: IOException) {
                    current.failure = e.message ?: "Command write failed"
                    state.value = RobotConnectionState.Disconnecting
                    current.job.cancel()
                    false
                } catch (e: SecurityException) {
                    current.failure = "Local network access denied"
                    state.value = RobotConnectionState.Disconnecting
                    current.job.cancel()
                    false
                }
            }
        }

    companion object {
        private const val DUTY = 1000
        private const val TURN_DUTY = 1500
        private const val STOP = "CMD_MOTOR#0#0#0#0\n"
        private const val MANUAL_STOP = "CMD_MODE#0\n" + STOP
        private const val SERVO_INTERVAL_MS = 75L
        private const val PULSE_MS = 350L
        private const val CONNECT_TIMEOUT_MS = 3000L
        private const val POLL_INTERVAL_MS = 10L
        private const val WRITE_TIMEOUT_MS = 250L
    }
}
