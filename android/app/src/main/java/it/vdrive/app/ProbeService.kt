package it.vdrive.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Foreground service di prova: cerca il vLinker, legge pochi dati e registra GPS e diagnostica nel log. */
@SuppressLint("MissingPermission")
class ProbeService : Service() {
    private var locationListener: LocationListener? = null
    @Volatile private var lastLocation: Location? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manual = intent?.getBooleanExtra(EXTRA_MANUAL, false) == true
        val gpsAllowed = canUseGps(manual)
        if (!enterForeground(gpsAllowed)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!running.compareAndSet(false, true)) return START_NOT_STICKY

        stopRequested.set(false)
        if (gpsAllowed) startGps()
        else ProbeStore.log(this, "GPS non avviato: manca la posizione impostata su Consenti sempre")

        thread(name = "probe") {
            try {
                runProbe()
            } catch (error: Exception) {
                ProbeStore.log(this, "ERRORE: ${error.javaClass.simpleName}: ${error.message}")
            } finally {
                running.set(false)
                stopGps()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun canUseGps(manual: Boolean): Boolean {
        val fine = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        val background = hasPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        return fine && (manual || background)
    }

    private fun hasPermission(permission: String) =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun enterForeground(gpsAllowed: Boolean): Boolean {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Prova auto", NotificationManager.IMPORTANCE_LOW),
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("VDrive")
            .setContentText("Controllo OBD e GPS in corso")
            .setOngoing(true)
            .build()
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (gpsAllowed) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        return try {
            startForeground(NOTIFICATION_ID, notification, type)
            true
        } catch (error: RuntimeException) {
            ProbeStore.log(this, "ERRORE foreground service: ${error.javaClass.simpleName}: ${error.message}")
            false
        }
    }

    private fun startGps() {
        val manager = getSystemService(LocationManager::class.java)
        val listener = LocationListener { location ->
            if (lastLocation == null) {
                ProbeStore.log(this, "GPS: primo fix ricevuto, precisione ${location.accuracy.toInt()} m")
            }
            lastLocation = location
        }
        try {
            manager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                GPS_INTERVAL_MS,
                0f,
                listener,
                Looper.getMainLooper(),
            )
            locationListener = listener
            ProbeStore.log(this, "GPS: in attesa del primo fix")
        } catch (error: RuntimeException) {
            ProbeStore.log(this, "ERRORE GPS: ${error.javaClass.simpleName}: ${error.message}")
        }
    }

    private fun stopGps() {
        locationListener?.let { getSystemService(LocationManager::class.java).removeUpdates(it) }
        locationListener = null
    }

    private fun runProbe() {
        val socket = connectToAdapter()
        if (socket == null) {
            ProbeStore.log(this, "vLinker non raggiunto: prova terminata")
            return
        }
        socket.use {
            val input = socket.inputStream
            val output = socket.outputStream
            initAdapter(input, output)
            readSupportedPids(input, output)
            sampleLoop(input, output)
        }
    }

    private fun candidates(): List<BluetoothDevice> {
        val adapter = getSystemService(BluetoothManager::class.java).adapter
        if (adapter == null || !adapter.isEnabled) return emptyList()
        val savedAddress = ProbeStore.adapterAddress(this)
        val savedName = ProbeStore.adapterName(this)
        return adapter.bondedDevices
            .filter { it.address == savedAddress || (savedName != null && it.name == savedName) }
            .sortedByDescending { it.address == savedAddress }
    }

    private fun connectToAdapter(): BluetoothSocket? {
        val deadline = SystemClock.elapsedRealtime() + CONNECT_WINDOW_MS
        var attempt = 0
        while (!stopRequested.get() && SystemClock.elapsedRealtime() < deadline) {
            attempt++
            val devices = candidates()
            if (devices.isEmpty()) ProbeStore.log(this, "vLinker: nessun dispositivo associato trovato")
            for (device in devices) {
                val socket = openSocket(device, attempt)
                if (socket != null) return socket
            }
            SystemClock.sleep(CONNECT_RETRY_MS)
        }
        return null
    }

    private fun openSocket(device: BluetoothDevice, attempt: Int): BluetoothSocket? {
        val startedAt = SystemClock.elapsedRealtime()
        var socket: BluetoothSocket? = null
        return try {
            socket = device.createRfcommSocketToServiceRecord(SPP_UUID)
            socket.connect()
            val elapsed = SystemClock.elapsedRealtime() - startedAt
            ProbeStore.log(this, "vLinker connesso (${device.name}, ${device.address}) in $elapsed ms, tentativo $attempt")
            socket
        } catch (error: IOException) {
            ProbeStore.log(this, "vLinker: tentativo $attempt fallito (${error.message})")
            try {
                socket?.close()
            } catch (_: IOException) {
            }
            null
        }
    }

    private fun initAdapter(input: InputStream, output: OutputStream) {
        val reset = send(input, output, "ATZ", RESET_TIMEOUT_MS)
        ProbeStore.log(this, "Adattatore: ${ObdCodec.cleanLines(reset).joinToString(" ")}")
        for (command in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATSP0")) {
            send(input, output, command)
        }
        ProbeStore.log(this, "Versione: ${ObdCodec.cleanLines(send(input, output, "ATI")).joinToString(" ")}")
        ProbeStore.log(this, "Tensione: ${ObdCodec.cleanLines(send(input, output, "ATRV")).joinToString(" ")}")
    }

    private fun readSupportedPids(input: InputStream, output: OutputStream) {
        val supported = sortedSetOf<Int>()
        for ((command, base) in listOf("0100" to 0x00, "0120" to 0x20, "0140" to 0x40)) {
            val raw = send(input, output, command, OBD_TIMEOUT_MS)
            ProbeStore.log(this, "Risposta $command: ${ObdCodec.cleanLines(raw).joinToString(" | ")}")
            supported += ObdCodec.parseSupportedPids(raw, base)
        }
        ProbeStore.log(this, "Protocollo: ${ObdCodec.cleanLines(send(input, output, "ATDPN")).joinToString(" ")}")
        ProbeStore.log(this, "PID supportati: ${supported.joinToString(" ") { "%02X".format(it) }}")
        for ((pid, name) in listOf(0x0C to "giri", 0x0D to "velocità", 0x10 to "flusso aria", 0x5E to "consumo")) {
            ProbeStore.log(this, "PID %02X %s: %s".format(pid, name, if (pid in supported) "sì" else "no"))
        }
    }

    private fun sampleLoop(input: InputStream, output: OutputStream) {
        val deadline = SystemClock.elapsedRealtime() + SAMPLE_WINDOW_MS
        var engineOnLogged = false
        while (!stopRequested.get() && SystemClock.elapsedRealtime() < deadline) {
            val rpmRaw = send(input, output, "010C", OBD_TIMEOUT_MS)
            val speedRaw = send(input, output, "010D", OBD_TIMEOUT_MS)
            val rpm = ObdCodec.parseRpm(rpmRaw)
            val speed = ObdCodec.parseSpeedKmh(speedRaw)
            if (rpm != null && rpm > 0 && !engineOnLogged) {
                ProbeStore.log(this, "Motore acceso")
                engineOnLogged = true
            }
            ProbeStore.log(this, "Campione: giri=${rpm ?: "n/d"} velocità=${speed ?: "n/d"} ${gpsText()}")
            SystemClock.sleep(SAMPLE_INTERVAL_MS)
        }
        ProbeStore.log(this, "Campionamento terminato")
    }

    private fun gpsText(): String {
        val location = lastLocation ?: return "gps=n/d"
        return String.format(
            Locale.US,
            "gps=%.5f,%.5f precisione=%.0fm velocitàGps=%.0fkm/h",
            location.latitude,
            location.longitude,
            location.accuracy,
            location.speed * 3.6f,
        )
    }

    private fun send(
        input: InputStream,
        output: OutputStream,
        command: String,
        timeoutMs: Long = COMMAND_TIMEOUT_MS,
    ): String {
        require(ObdCodec.isAllowed(command)) { "Comando non consentito: $command" }
        while (input.available() > 0) input.read()
        output.write("$command\r".toByteArray(Charsets.US_ASCII))
        output.flush()

        val response = StringBuilder()
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (input.available() > 0) {
                val value = input.read()
                if (value < 0) throw IOException("Connessione chiusa")
                if (value.toChar() == '>') return response.toString()
                response.append(value.toChar())
            } else {
                SystemClock.sleep(POLL_MS)
            }
        }
        ProbeStore.log(this, "Timeout comando $command")
        return response.toString()
    }

    companion object {
        const val EXTRA_MANUAL = "manual"
        private const val CHANNEL_ID = "probe"
        private const val NOTIFICATION_ID = 1
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private const val CONNECT_WINDOW_MS = 180_000L
        private const val CONNECT_RETRY_MS = 5_000L
        private const val SAMPLE_WINDOW_MS = 300_000L
        private const val SAMPLE_INTERVAL_MS = 5_000L
        private const val GPS_INTERVAL_MS = 2_000L
        private const val COMMAND_TIMEOUT_MS = 2_000L
        private const val RESET_TIMEOUT_MS = 5_000L
        private const val OBD_TIMEOUT_MS = 10_000L
        private const val POLL_MS = 10L

        private val running = AtomicBoolean(false)
        private val stopRequested = AtomicBoolean(false)

        fun requestStop() {
            stopRequested.set(true)
        }
    }
}
