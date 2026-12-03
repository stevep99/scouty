package io.github.stevep99.scouty.motors.sdk

import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FreenoveCommandConnectionTest {
    @Test
    fun sendsExactDirectionFramesAndStopsEachPulse() = runBlocking {
        ServerSocket(0).use { server ->
            val connection = FreenoveCommandConnection(this, server.localPort)
            connection.connect("127.0.0.1")
            accept(server).use { peer ->
                try {
                    connection.awaitConnected()
                    peer.expect(STOP)
                    val moves = listOf(
                        "CMD_MOTOR#1000#1000#1000#1000\n" to connection::forwards,
                        "CMD_MOTOR#-1000#-1000#-1000#-1000\n" to connection::backwards,
                        "CMD_MOTOR#-1000#-1000#1000#1000\n" to connection::left,
                        "CMD_MOTOR#1000#1000#-1000#-1000\n" to connection::right
                    )
                    for ((frame, move) in moves) {
                        val pulse = launch { move() }
                        peer.expect(frame)
                        peer.expect(STOP)
                        pulse.join()
                    }
                } finally {
                    connection.disconnect()
                    connection.awaitDisconnect()
                }
                peer.expect(STOP)
                assertEquals(-1, withContext(Dispatchers.IO) { peer.getInputStream().read() })
            }
        }
    }

    @Test
    fun cancellationStopsPulseAndReconnectStartsIdle() = runBlocking {
        ServerSocket(0).use { server ->
            val connection = FreenoveCommandConnection(this, server.localPort)
            try {
                connection.connect("127.0.0.1")
                accept(server).use { peer ->
                    connection.awaitConnected()
                    peer.expect(STOP)
                    val pulse = launch { connection.forwards() }
                    peer.expect("CMD_MOTOR#1000#1000#1000#1000\n")
                    pulse.cancelAndJoin()
                    peer.expect(STOP)
                }
                assertTrue(withTimeout(3000) {
                    connection.connectionState.first { it is RobotConnectionState.Error }
                } is RobotConnectionState.Error)
                connection.connect("127.0.0.1")
                accept(server).use { peer ->
                    connection.awaitConnected()
                    peer.expect(STOP)
                    connection.disconnect()
                    connection.awaitDisconnect()
                    peer.expect(STOP)
                    assertEquals(-1, withContext(Dispatchers.IO) { peer.getInputStream().read() })
                }
            } finally {
                connection.disconnect()
                connection.awaitDisconnect()
            }
        }
    }

    private suspend fun accept(server: ServerSocket): Socket = withContext(Dispatchers.IO) {
        server.soTimeout = 3000
        server.accept().apply { soTimeout = 3000 }
    }

    private suspend fun FreenoveCommandConnection.awaitConnected() = withTimeout(3000) {
        connectionState.first { it == RobotConnectionState.Connected }
    }

    private suspend fun Socket.expect(frame: String) = withContext(Dispatchers.IO) {
        val expected = frame.toByteArray()
        val actual = ByteArray(expected.size)
        java.io.DataInputStream(getInputStream()).readFully(actual)
        assertArrayEquals(expected, actual)
    }

    companion object {
        private const val STOP = "CMD_MOTOR#0#0#0#0\n"
    }
}
