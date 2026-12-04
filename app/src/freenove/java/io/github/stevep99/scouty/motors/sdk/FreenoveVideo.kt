package io.github.stevep99.scouty.motors.sdk

import android.graphics.BitmapFactory
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch

internal fun freenoveVideo(host: String, port: Int = 8000) = callbackFlow<RobotVideoState> {
    val socket = Socket()
    launch(Dispatchers.IO) {
        try {
            socket.connect(InetSocketAddress(host, port), 3000)
            socket.soTimeout = 3000
            val input = DataInputStream(socket.getInputStream().buffered())
            while (true) {
                ensureActive()
                val jpeg = readFreenoveJpeg(input)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
                if (bounds.outMimeType != "image/jpeg" || bounds.outWidth !in 1..4096 ||
                    bounds.outHeight !in 1..4096 || bounds.outWidth * bounds.outHeight > 4_194_304
                ) throw IOException("Invalid camera image")
                val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                    ?: throw IOException("Could not decode camera image")
                trySend(RobotVideoState.Frame(bitmap))
            }
        } catch (e: IOException) {
            trySend(RobotVideoState.Error(e.message ?: "Camera connection closed"))
        } catch (_: SecurityException) {
            trySend(RobotVideoState.Error("Local network access denied"))
        } finally {
            close()
        }
    }
    awaitClose { runCatching { socket.close() } }
}.buffer(Channel.CONFLATED)

internal fun readFreenoveJpeg(input: DataInputStream): ByteArray {
    val size = Integer.toUnsignedLong(Integer.reverseBytes(input.readInt()))
    if (size !in 1L..MAX_FRAME_BYTES.toLong()) throw IOException("Invalid camera frame size: $size")
    return ByteArray(size.toInt()).also { input.readFully(it) }
}

private const val MAX_FRAME_BYTES = 2 * 1024 * 1024
