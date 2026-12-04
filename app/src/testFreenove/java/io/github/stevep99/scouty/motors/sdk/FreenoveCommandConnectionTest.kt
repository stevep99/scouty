package io.github.stevep99.scouty.motors.sdk

import io.github.stevep99.scouty.core.Motion
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
                    peer.expect(MANUAL_STOP)
                    val moves = listOf(
                        "CMD_MOTOR#1000#1000#1000#1000\n" to connection::forwards,
                        "CMD_MOTOR#-1000#-1000#-1000#-1000\n" to connection::backwards,
                        "CMD_MOTOR#-1500#-1500#1500#1500\n" to connection::left,
                        "CMD_MOTOR#1500#1500#-1500#-1500\n" to connection::right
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
                peer.expect(MANUAL_STOP)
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
                    peer.expect(MANUAL_STOP)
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
                    peer.expect(MANUAL_STOP)
                    connection.disconnect()
                    connection.awaitDisconnect()
                    peer.expect(MANUAL_STOP)
                    assertEquals(-1, withContext(Dispatchers.IO) { peer.getInputStream().read() })
                }
            } finally {
                connection.disconnect()
                connection.awaitDisconnect()
            }
        }
    }

    @Test
    fun servoChannelsAndLineModeUseExactFramesAndReconnectInManual() = runBlocking {
        ServerSocket(0).use { server ->
            val connection = FreenoveCommandConnection(this, server.localPort)
            try {
                connection.connect("127.0.0.1")
                accept(server).use { peer ->
                    connection.awaitConnected()
                    peer.expect(MANUAL_STOP)
                    connection.aim(CameraAxis.Pan, 60)
                    peer.expect("CMD_SERVO#0#60\n")
                    connection.aim(CameraAxis.Tilt, 125)
                    peer.expect("CMD_SERVO#1#125\n")

                    connection.aim(CameraAxis.Pan, 65)
                    connection.aim(CameraAxis.Pan, 70)
                    connection.aim(CameraAxis.Pan, 75)
                    peer.expect("CMD_SERVO#0#75\n")

                    assertTrue(connection.startLineFollowing())
                    peer.expect("CMD_MODE#2\n")
                    connection.stop()
                    peer.expect(MANUAL_STOP)
                    assertTrue(connection.startLineFollowing())
                    peer.expect("CMD_MODE#2\n")
                    connection.disconnect()
                    connection.awaitDisconnect()
                    peer.expect(MANUAL_STOP)
                }

                connection.connect("127.0.0.1")
                accept(server).use { peer ->
                    connection.awaitConnected()
                    peer.expect(MANUAL_STOP)
                    connection.disconnect()
                    connection.awaitDisconnect()
                    peer.expect(MANUAL_STOP)
                    assertEquals(-1, withContext(Dispatchers.IO) { peer.getInputStream().read() })
                }
            } finally {
                connection.disconnect()
                connection.awaitDisconnect()
            }
        }
    }

    @Test
    fun driveRefreshesWhileHeldAndWritesZeroOnRelease() = runBlocking {
        ServerSocket(0).use { server ->
            val connection = FreenoveCommandConnection(this, server.localPort)
            try {
                connection.connect("127.0.0.1")
                accept(server).use { peer ->
                    connection.awaitConnected()
                    peer.expect(MANUAL_STOP)
                    val drive = launch { connection.drive(Motion.Left) }
                    val reader = peer.getInputStream().bufferedReader()
                    withContext(Dispatchers.IO) {
                        assertEquals("@DRIVE#-1500#1500", reader.readLine())
                        assertEquals("@DRIVE#-1500#1500", reader.readLine())
                    }
                    drive.cancelAndJoin()
                    withContext(Dispatchers.IO) {
                        var frame = reader.readLine()
                        while (frame == "@DRIVE#-1500#1500") frame = reader.readLine()
                        assertEquals("@DRIVE#0#0", frame)
                    }
                    connection.disconnect()
                    connection.awaitDisconnect()
                    withContext(Dispatchers.IO) {
                        assertEquals("CMD_MODE#0", reader.readLine())
                        assertEquals("CMD_MOTOR#0#0#0#0", reader.readLine())
                    }
                }
            } finally {
                connection.disconnect()
                connection.awaitDisconnect()
            }
        }
    }

    @Test
    fun driveProbeHandlesLegacySilenceAndFragmentedSupportReply() = runBlocking {
        ServerSocket(0).use { server ->
            val connection = FreenoveCommandConnection(this, server.localPort)
            try {
                connection.connect("127.0.0.1")
                accept(server).use { peer ->
                    connection.awaitConnected()
                    peer.expect(MANUAL_STOP)
                    val legacyCheck = async { connection.checkDriveSupport() }
                    peer.expect("@DRIVE?\n")
                    assertFalse(legacyCheck.await())
                    assertEquals(RobotConnectionState.Connected, connection.connectionState.value)

                    val updatedCheck = async { connection.checkDriveSupport() }
                    peer.expect("@DRIVE?\n")
                    withContext(Dispatchers.IO) {
                        peer.getOutputStream().write("@DRIVE#".toByteArray())
                        peer.getOutputStream().write("OK\n".toByteArray())
                    }
                    assertTrue(updatedCheck.await())
                    assertTrue(connection.checkDriveSupport())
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
        private const val MANUAL_STOP = "CMD_MODE#0\nCMD_MOTOR#0#0#0#0\n"
        private const val STOP = "CMD_MOTOR#0#0#0#0\n"
    }
}
