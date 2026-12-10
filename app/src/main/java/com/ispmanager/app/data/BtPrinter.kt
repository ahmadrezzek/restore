package com.ispmanager.app.data

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.graphics.Bitmap
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Prints a picture on a Bluetooth thermal printer (ESC/POS, the common 58 mm kind).
 * The receipt is sent as a picture, so Arabic letters print correctly even on printers
 * that have no Arabic font. The printer must be paired in the phone's Bluetooth settings first.
 */
object BtPrinter {
    private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    /** Paired devices, or an empty list when Bluetooth is off or the permission is missing. */
    @SuppressLint("MissingPermission")
    fun paired(context: Context): List<BluetoothDevice> = try {
        val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) emptyList() else adapter.bondedDevices.toList().sortedBy { it.name ?: "" }
    } catch (e: SecurityException) {
        emptyList()
    }

    /** One bit per dot, black = 1, rows padded to whole bytes. */
    internal fun toMono(src: Bitmap): Pair<ByteArray, Int> {
        val w = src.width
        val h = src.height
        val rowBytes = (w + 7) / 8
        val out = ByteArray(rowBytes * h)
        val px = IntArray(w)
        for (y in 0 until h) {
            src.getPixels(px, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val c = px[x]
                val a = c ushr 24
                val lum = (0.299 * ((c shr 16) and 255) + 0.587 * ((c shr 8) and 255) + 0.114 * (c and 255))
                if (a > 127 && lum < 140) out[y * rowBytes + x / 8] = (out[y * rowBytes + x / 8].toInt() or (0x80 shr (x % 8))).toByte()
            }
        }
        return out to rowBytes
    }

    @SuppressLint("MissingPermission")
    suspend fun print(device: BluetoothDevice, bmp: Bitmap) = withContext(Dispatchers.IO) {
        val (data, rowBytes) = toMono(bmp)
        val rows = bmp.height
        val socket = device.createRfcommSocketToServiceRecord(SPP)
        try {
            stopDiscovery()
            socket.connect()
            val out = socket.outputStream
            out.write(byteArrayOf(0x1B, 0x40)) // reset
            var y = 0
            while (y < rows) {
                val n = minOf(96, rows - y)
                // GS v 0: print a raster picture
                out.write(byteArrayOf(0x1D, 0x76, 0x30, 0x00, (rowBytes and 255).toByte(), (rowBytes shr 8).toByte(), (n and 255).toByte(), (n shr 8).toByte()))
                out.write(data, y * rowBytes, n * rowBytes)
                out.flush()
                y += n
                delay(30)
            }
            out.write(byteArrayOf(0x1B, 0x64, 0x04)) // feed 4 lines
            out.flush()
            delay(400)
        } finally {
            try { socket.close() } catch (e: Exception) { /* already closed */ }
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopDiscovery() {
        try { BluetoothAdapter.getDefaultAdapter()?.cancelDiscovery() } catch (e: Exception) { /* not important */ }
    }
}
