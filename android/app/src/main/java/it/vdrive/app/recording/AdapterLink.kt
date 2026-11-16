package it.vdrive.app.recording

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.SystemClock
import it.vdrive.app.AppStore
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Connessione Bluetooth al vLinker scelto, condivisa da registrazione e diagnosi. */
@SuppressLint("MissingPermission")
object AdapterLink {
    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    /** Una sola connessione alla volta: la diagnosi lo prende e la registrazione non parte. */
    val diagnosticsActive = AtomicBoolean(false)

    private fun candidates(context: Context): List<BluetoothDevice> {
        val adapter = context.getSystemService(BluetoothManager::class.java).adapter
        if (adapter == null || !adapter.isEnabled) return emptyList()
        val address = AppStore.adapterAddress(context)
        val name = AppStore.adapterName(context)
        return adapter.bondedDevices
            .filter { it.address == address || (name != null && it.name == name) }
            .sortedByDescending { it.address == address }
    }

    fun connect(context: Context, windowMs: Long, retryMs: Long, shouldStop: () -> Boolean): BluetoothSocket? {
        val deadline = SystemClock.elapsedRealtime() + windowMs
        var attempt = 0
        while (!shouldStop() && SystemClock.elapsedRealtime() < deadline) {
            attempt++
            for (device in candidates(context)) {
                val socket = open(context, device, attempt)
                if (socket != null) return socket
            }
            SystemClock.sleep(retryMs)
        }
        return null
    }

    private fun open(context: Context, device: BluetoothDevice, attempt: Int): BluetoothSocket? {
        val startedAt = SystemClock.elapsedRealtime()
        var socket: BluetoothSocket? = null
        return try {
            socket = device.createRfcommSocketToServiceRecord(SPP_UUID)
            socket.connect()
            AppStore.log(context, "vLinker connesso in ${SystemClock.elapsedRealtime() - startedAt} ms, tentativo $attempt")
            socket
        } catch (error: IOException) {
            AppStore.log(context, "vLinker: tentativo $attempt fallito")
            try {
                socket?.close()
            } catch (_: IOException) {
            }
            null
        }
    }
}
