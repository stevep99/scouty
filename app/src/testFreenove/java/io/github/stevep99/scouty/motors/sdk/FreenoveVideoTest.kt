package io.github.stevep99.scouty.motors.sdk

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.FilterInputStream
import java.io.IOException
import java.net.ServerSocket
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
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FreenoveVideoTest {
    @Test
    fun readsFragmentedHeaderAndPayloadAcrossConsecutiveFrames() {
        val payload = ByteArray(258) { it.toByte() }
        val secondPayload = byteArrayOf(42)
        val input = object : FilterInputStream(
            ByteArrayInputStream(byteArrayOf(2, 1, 0, 0) + payload + byteArrayOf(1, 0, 0, 0) + secondPayload)
        ) {
            override fun read(bytes: ByteArray, offset: Int, count: Int): Int =
                super.read(bytes, offset, count.coerceAtMost(1))
        }
        val frames = DataInputStream(input)
        assertArrayEquals(payload, readFreenoveJpeg(frames))
        assertArrayEquals(secondPayload, readFreenoveJpeg(frames))
        assertThrows(EOFException::class.java) { readFreenoveJpeg(frames) }
    }

    @Test
    fun rejectsMalformedLengthsAndTruncatedFrames() {
        for (bytes in listOf(byteArrayOf(0, 0, 0, 0), byteArrayOf(-1, -1, -1, -1), byteArrayOf(1, 0, 32, 0))) {
            assertThrows(IOException::class.java) {
                readFreenoveJpeg(DataInputStream(ByteArrayInputStream(bytes)))
            }
        }
        for (bytes in listOf(byteArrayOf(2, 0), byteArrayOf(2, 0, 0, 0, 42))) {
            assertThrows(EOFException::class.java) {
                readFreenoveJpeg(DataInputStream(ByteArrayInputStream(bytes)))
            }
        }
    }

    @Test
    fun malformedVideoLeavesCommandConnectionAvailableAndPreviewCancellationClosesSocket() = runBlocking {
        ServerSocket(0).use { commands ->
            ServerSocket(0).use { video ->
                val connection = FreenoveCommandConnection(this, commands.localPort)
                connection.connect("127.0.0.1")
                try {
                    withContext(Dispatchers.IO) {
                        commands.soTimeout = 3000
                        video.soTimeout = 3000
                    }
                    withContext(Dispatchers.IO) { commands.accept() }.use { commandPeer ->
                        commandPeer.soTimeout = 3000
                        withTimeout(3000) {
                            connection.connectionState.first { it == RobotConnectionState.Connected }
                        }
                        val result = async { withTimeout(3000) { freenoveVideo("127.0.0.1", video.localPort).first() } }
                        withContext(Dispatchers.IO) {
                            video.accept().use { it.getOutputStream().write(byteArrayOf(0, 0, 0, 0)) }
                        }
                        assertTrue(result.await() is RobotVideoState.Error)

                        connection.aim(CameraAxis.Pan, 93)
                        withContext(Dispatchers.IO) {
                            val lines = commandPeer.getInputStream().bufferedReader()
                            assertEquals("CMD_MODE#0", lines.readLine())
                            assertEquals("CMD_MOTOR#0#0#0#0", lines.readLine())
                            assertEquals("CMD_SERVO#0#93", lines.readLine())
                        }

                        val preview = launch { freenoveVideo("127.0.0.1", video.localPort).collect {} }
                        withContext(Dispatchers.IO) { video.accept() }.use { blockedPeer ->
                            blockedPeer.soTimeout = 3000
                            preview.cancelAndJoin()
                            assertEquals(-1, withContext(Dispatchers.IO) { blockedPeer.getInputStream().read() })
                        }
                    }
                } finally {
                    connection.disconnect()
                    connection.awaitDisconnect()
                }
            }
        }
    }
}
