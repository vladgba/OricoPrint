package org.oricoprint.print

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothSocket
import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/** Implementations must produce the C80 codeLihu wire format, not a generic compression format. */
fun interface C80BitmapCompressor {
    fun compress(raster: ByteArray): ByteArray
}

/** Complete the C80 challenge exchange, including validation, or throw on failure. */
fun interface C80Authenticator {
    fun authenticate(input: InputStream, output: OutputStream)
}

/** Experimental C80 packet layout; it has not yet been tested on hardware. */
class C80Protocol(private val compressor: C80BitmapCompressor) {
    fun encode(page: Bitmap, paperWidthMm: Int = 210, positionPaper: Boolean = false): ByteArray {
        require(paperWidthMm in 1..255) { "Paper width must fit in one byte" }
        require(page.width > 0 && page.height in 1..65535) { "Invalid bitmap dimensions" }
        val rowBytesLong = (page.width.toLong() + 7) / 8
        require(rowBytesLong <= 65535 && rowBytesLong * page.height <= Int.MAX_VALUE) { "Bitmap is too large" }
        val rowBytes = rowBytesLong.toInt()
        val raster = ByteArray(rowBytes * page.height)
        val row = IntArray(page.width)
        for (y in 0 until page.height) {
            page.getPixels(row, 0, page.width, 0, y, page.width, 1)
            for (x in row.indices) {
                val color = row[x]
                if (Color.alpha(color) != 0 && (Color.red(color) + Color.green(color) + Color.blue(color)) / 3 < 128) {
                    val offset = y * rowBytes + x / 8
                    raster[offset] = (raster[offset].toInt() or (0x80 ushr (x % 8))).toByte()
                }
            }
        }
        val data = compressor.compress(raster)
        val out = ByteArrayOutputStream()
        fun bytes(vararg values: Int) = out.write(ByteArray(values.size) { values[it].toByte() })
        bytes(0x1f, 0x90, 0x01, paperWidthMm)
        out.write(ByteArray(12))
        bytes(0x1f, 0x11, 0x51)
        bytes(0x1f, 0x10, rowBytes ushr 8, rowBytes, page.height ushr 8, page.height,
            data.size ushr 24, data.size ushr 16, data.size ushr 8, data.size)
        out.write(data)
        if (positionPaper) bytes(0x1d, 0x0c) else bytes(0x1b, 0x4a, 0x88)
        bytes(0x1f, 0x11, 0x50, 0x10, 0xff, 0xf1, 0x45)
        return out.toByteArray()
    }
}

/** Secure classic SPP transport. Call from a background thread; authentication is mandatory. */
class C80SppConnection(private val mac: String, private val authenticator: C80Authenticator) : AutoCloseable {
    private var socket: BluetoothSocket? = null

    @SuppressLint("MissingPermission")
    fun connect() {
        check(socket == null) { "Already connected" }
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: error("Bluetooth is unavailable")
        val candidate = adapter.getRemoteDevice(mac).createRfcommSocketToServiceRecord(
            UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")
        )
        try {
            candidate.connect()
            authenticator.authenticate(candidate.inputStream, candidate.outputStream)
            socket = candidate
        } catch (e: Exception) {
            candidate.close()
            throw e
        }
    }

    fun send(job: ByteArray) {
        val output = checkNotNull(socket) { "Printer is not connected" }.outputStream
        var offset = 0
        while (offset < job.size) {
            val length = minOf(1024, job.size - offset)
            output.write(job, offset, length)
            offset += length
        }
        output.flush()
    }

    override fun close() {
        socket?.close()
        socket = null
    }
}
