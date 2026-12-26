package org.oricoprint.print

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothSocket
import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.UUID

interface PrinterTransport : AutoCloseable { fun send(bytes: ByteArray) }

/** Classic Bluetooth SPP — most Orico portable A4 thermal printers expose this. */
class BluetoothSppTransport(private val mac: String) : PrinterTransport {
    private var socket: BluetoothSocket? = null
    private var out: OutputStream? = null
    @SuppressLint("MissingPermission")
    fun connect() {
        val dev = BluetoothAdapter.getDefaultAdapter().getRemoteDevice(mac)
        socket = dev.createRfcommSocketToServiceRecord(UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")).also { it.connect() }
        out = socket!!.outputStream
    }
    override fun send(bytes: ByteArray) { out!!.write(bytes); out!!.flush() }
    val isConnected get() = socket?.isConnected == true
    override fun close() { socket?.close() }
}

/** Writes a printer job to a file for debugging. */
class FileTransport(private val os: OutputStream) : PrinterTransport {
    override fun send(bytes: ByteArray) = os.write(bytes)
    override fun close() = os.close()
}

/** Converts a page into printer data. The C80 implementation uses ESC/POS raster commands. */
interface PrinterProtocol { fun encode(page: Bitmap): ByteArray }

class EscPosRasterProtocol(private val headDots: Int = 1728, private val bandLines: Int = 256,
    /** C80 density command (10 FF 10 00 nn). null = keep printer setting. Range unverified. */
    private val density: Int? = null,
    /** C80 positioning commands; hardware behavior unverified. */
    private val autoPosition: Boolean = true) : PrinterProtocol {
    override fun encode(page: Bitmap): ByteArray {
        val bytesPerRow = headDots / 8
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x1B, 0x40))                       // ESC @  init
        density?.let { out.write(byteArrayOf(0x10, 0xFF.toByte(), 0x10, 0x00, it.coerceIn(0, 255).toByte())) }
        if (autoPosition) out.write(byteArrayOf(0x1F, 0x11, 0x51))  // enable positioning
        var y0 = 0
        while (y0 < page.height) {
            val lines = minOf(bandLines, page.height - y0)
            out.write(byteArrayOf(0x1D, 0x76, 0x30, 0x00,            // GS v 0, normal mode
                (bytesPerRow and 0xFF).toByte(), (bytesPerRow shr 8).toByte(),
                (lines and 0xFF).toByte(), (lines shr 8).toByte()))
            val row = IntArray(page.width)
            for (y in y0 until y0 + lines) {
                page.getPixels(row, 0, page.width, 0, y, page.width, 1)
                for (b in 0 until bytesPerRow) {
                    var v = 0
                    for (bit in 0 until 8) {
                        val x = b * 8 + bit
                        if (x < page.width && isBlack(row[x])) v = v or (0x80 shr bit)
                    }
                    out.write(v)
                }
            }
            y0 += lines
        }
        out.write(byteArrayOf(0x0C))                              // FF  eject sheet (verify on device)
        if (autoPosition) out.write(byteArrayOf(0x1F, 0x11, 0x50))  // finish positioning
        return out.toByteArray()
    }
    private fun isBlack(c: Int) = Color.alpha(c) > 127 && (Color.red(c) + Color.green(c) + Color.blue(c)) / 3 < 128
}

/**
 * One shared Bluetooth connection kept open between prints.
 * Closing the socket right after writing made the C80 drop the link while it was still printing,
 * so the next job failed ("phone reconnected"). Now we connect once, reuse it, send in small
 * chunks, and reconnect once automatically if the link died.
 */
object PrinterConnection {
    private var mac: String? = null
    private var transport: BluetoothSppTransport? = null

    @Synchronized
    @SuppressLint("MissingPermission")
    fun print(address: String, bytes: ByteArray) {
        runCatching { BluetoothAdapter.getDefaultAdapter()?.cancelDiscovery() }
        try {
            ensure(address).sendChunked(bytes)
        } catch (e: java.io.IOException) {
            close()
            Thread.sleep(800)                 // give the printer time to notice the drop
            ensure(address).sendChunked(bytes)
        }
    }

    private fun ensure(address: String): BluetoothSppTransport {
        if (transport == null || mac != address || !transport!!.isConnected) {
            close()
            transport = BluetoothSppTransport(address).also { it.connect() }
            mac = address
            Thread.sleep(300)
        }
        return transport!!
    }

    @Synchronized fun close() { runCatching { transport?.close() }; transport = null }
}

private fun BluetoothSppTransport.sendChunked(bytes: ByteArray, chunk: Int = 2048) {
    var i = 0
    while (i < bytes.size) {
        val n = minOf(chunk, bytes.size - i)
        send(bytes.copyOfRange(i, i + n))
        i += n
        Thread.sleep(5)
    }
}
