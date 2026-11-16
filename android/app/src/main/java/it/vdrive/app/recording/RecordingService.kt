package it.vdrive.app.recording

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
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
import it.vdrive.app.AppStore
import it.vdrive.app.MainActivity
import it.vdrive.app.ObdCodec
import it.vdrive.app.data.FaultEntity
import it.vdrive.app.data.SampleEntity
import it.vdrive.app.data.TripDao
import it.vdrive.app.data.TripEntity
import it.vdrive.app.data.VDriveDatabase
import it.vdrive.app.data.ZoneEntity
import it.vdrive.app.sync.SyncScheduler
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Registra un viaggio in foreground. I dati vanno prima in Room, così nulla dipende dalla rete. */
@SuppressLint("MissingPermission")
class RecordingService : Service() {
    private val database by lazy { VDriveDatabase.get(this) }
    private val trips: TripDao by lazy { database.trips() }
    private var locationListener: LocationListener? = null
    private var zones: List<ZoneEntity> = emptyList()
    private var state = RecorderState.Idle
    private var tripId: String? = null
    private var nextSeq = 0
    private var supportedPids: Set<Int> = emptySet()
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
        thread(name = "vdrive-recorder") {
            try {
                if (gpsAllowed) Looper.getMainLooper().let { startGps(it) } else log("GPS non disponibile in background")
                zones = database.records().zones()
                closeAbandonedTrips()
                record()
            } catch (error: Exception) {
                log("ERRORE registratore: ${error.javaClass.simpleName}")
            } finally {
                finishTrip()
                move(RecorderEvent.Finished)
                stopGps()
                running.set(false)
                LiveState.update { LiveData() }
                SyncScheduler.syncNow(this)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun move(event: RecorderEvent) {
        state = RecorderMachine.next(state, event)
        LiveState.update { it.copy(state = state) }
    }

    private fun log(message: String) = AppStore.log(this, message)

    private fun canUseGps(manual: Boolean): Boolean {
        val fine = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        return fine && (manual || hasPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
    }

    private fun hasPermission(permission: String) =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Toccando la notifica si apre l'app sulla pagina Live, anche se era già aperta altrove. */
    private fun openLive(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN, MainActivity.OPEN_LIVE)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun enterForeground(gpsAllowed: Boolean): Boolean {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Registrazione viaggi", NotificationManager.IMPORTANCE_LOW),
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("VDrive")
            .setContentText("Registrazione del viaggio attiva")
            .setContentIntent(openLive())
            .setOngoing(true)
            .build()
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (gpsAllowed) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        return try {
            startForeground(NOTIFICATION_ID, notification, type)
            true
        } catch (error: RuntimeException) {
            log("ERRORE foreground service: ${error.javaClass.simpleName}")
            false
        }
    }

    private fun startGps(looper: Looper) {
        val listener = LocationListener { location ->
            lastLocation = location
            LiveState.update { it.copy(gpsReady = true) }
        }
        try {
            getSystemService(LocationManager::class.java)
                .requestLocationUpdates(LocationManager.GPS_PROVIDER, GPS_INTERVAL_MS, 0f, listener, looper)
            locationListener = listener
        } catch (error: RuntimeException) {
            log("ERRORE GPS: ${error.javaClass.simpleName}")
        }
    }

    private fun stopGps() {
        locationListener?.let { getSystemService(LocationManager::class.java).removeUpdates(it) }
        locationListener = null
    }

    private fun closeAbandonedTrips() {
        trips.findOpen().forEach { trip ->
            val samples = trips.samples(trip.id)
            val ended = samples.lastOrNull()?.timeMs ?: trip.startedAt
            trips.save(trip.withSummary(samples).copy(endedAt = ended))
            log("Viaggio interrotto recuperato")
        }
    }

    private fun record() {
        move(RecorderEvent.CarConnected)
        while (!stopRequested.get()) {
            val reconnecting = state == RecorderState.Reconnecting
            val socket = connect(if (reconnecting) RECONNECT_WINDOW_MS else CONNECT_WINDOW_MS)
            if (socket == null) {
                log("vLinker non raggiunto")
                move(RecorderEvent.AdapterUnavailable)
                return
            }
            move(RecorderEvent.AdapterConnected)
            LiveState.update { it.copy(adapterConnected = true) }
            try {
                ElmConnection(socket).use { connection ->
                    prepare(connection)
                    if (sampleLoop(connection)) return
                }
            } catch (error: IOException) {
                log("Connessione OBD interrotta: ${error.message}")
                LiveState.update { it.copy(adapterConnected = false) }
                move(RecorderEvent.LinkLost)
            }
        }
        move(RecorderEvent.StopRequested)
    }

    private fun adapterCandidates(): List<BluetoothDevice> {
        val adapter = getSystemService(BluetoothManager::class.java).adapter
        if (adapter == null || !adapter.isEnabled) return emptyList()
        val address = AppStore.adapterAddress(this)
        val name = AppStore.adapterName(this)
        return adapter.bondedDevices
            .filter { it.address == address || (name != null && it.name == name) }
            .sortedByDescending { it.address == address }
    }

    private fun connect(windowMs: Long): BluetoothSocket? {
        val deadline = SystemClock.elapsedRealtime() + windowMs
        var attempt = 0
        while (!stopRequested.get() && SystemClock.elapsedRealtime() < deadline) {
            attempt++
            for (device in adapterCandidates()) {
                val socket = open(device, attempt)
                if (socket != null) return socket
            }
            SystemClock.sleep(CONNECT_RETRY_MS)
        }
        return null
    }

    private fun open(device: BluetoothDevice, attempt: Int): BluetoothSocket? {
        val startedAt = SystemClock.elapsedRealtime()
        var socket: BluetoothSocket? = null
        return try {
            socket = device.createRfcommSocketToServiceRecord(SPP_UUID)
            socket.connect()
            log("vLinker connesso in ${SystemClock.elapsedRealtime() - startedAt} ms, tentativo $attempt")
            socket
        } catch (error: IOException) {
            log("vLinker: tentativo $attempt fallito")
            try {
                socket?.close()
            } catch (_: IOException) {
            }
            null
        }
    }

    private fun prepare(connection: ElmConnection) {
        val reset = connection.send("ATZ", RESET_TIMEOUT_MS)
        log("Adattatore: ${ObdCodec.cleanLines(reset).joinToString(" ")}")
        listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATSP0").forEach(connection::send)
        val supported = sortedSetOf<Int>()
        for ((command, base) in listOf("0100" to 0x00, "0120" to 0x20, "0140" to 0x40)) {
            val raw = connection.send(command, OBD_TIMEOUT_MS)
            supported += ObdCodec.parseSupportedPids(raw, base)
            if (0x20 + base !in supported) break
        }
        supportedPids = supported
        log("Protocollo: ${ObdCodec.cleanLines(connection.send("ATDPN")).joinToString(" ")}")
        log("PID supportati: ${supported.joinToString(" ") { "%02X".format(it) }}")
    }

    /** Ritorna true quando il viaggio è concluso e la registrazione deve fermarsi. */
    private fun sampleLoop(connection: ElmConnection): Boolean {
        var lastEngineOn = SystemClock.elapsedRealtime()
        var lastSlowRead = 0L
        var coolant: Int? = null
        var voltage: Double? = null

        while (!stopRequested.get()) {
            val cycleStart = SystemClock.elapsedRealtime()
            val rpm = readValue(connection, "010C", 0x0C, ObdCodec::parseRpm)
            val speed = readValue(connection, "010D", 0x0D, ObdCodec::parseSpeedKmh)
            val engineOn = (rpm ?: 0.0) > 0

            if (engineOn) {
                lastEngineOn = cycleStart
                if (state == RecorderState.Ready) startTrip(connection)
            } else if (cycleStart - lastEngineOn >= ENGINE_OFF_TIMEOUT_MS) {
                if (tripId != null) {
                    move(RecorderEvent.EngineOffTimeout)
                    readLastFaults(connection)
                }
                return true
            }

            if (cycleStart - lastSlowRead >= SLOW_INTERVAL_MS) {
                lastSlowRead = cycleStart
                coolant = readValue(connection, "0105", 0x05, ObdCodec::parseCoolantC)
                voltage = ObdCodec.parseVoltage(connection.send("ATRV"))
            }

            LiveState.update {
                it.copy(speedKmh = speed, rpm = rpm?.toInt(), coolantC = coolant, voltageV = voltage)
            }
            if (state == RecorderState.Recording) {
                saveSample(connection, rpm, speed, coolant, voltage)
            }
            val elapsed = SystemClock.elapsedRealtime() - cycleStart
            if (elapsed < SAMPLE_INTERVAL_MS) SystemClock.sleep(SAMPLE_INTERVAL_MS - elapsed)
        }
        if (tripId != null) readLastFaults(connection)
        return true
    }

    /** Il viaggio è già concluso: un errore di lettura qui non deve riaprire la connessione. */
    private fun readLastFaults(connection: ElmConnection) {
        try {
            readFaults(connection, tripId)
        } catch (error: IOException) {
            log("Lettura errori finale non riuscita")
        }
    }

    private fun <T> readValue(connection: ElmConnection, command: String, pid: Int, parse: (String) -> T?): T? {
        if (supportedPids.isNotEmpty() && pid !in supportedPids) return null
        val raw = connection.send(command, OBD_TIMEOUT_MS)
        return if (ObdCodec.hasError(raw)) null else parse(raw)
    }

    private fun startTrip(connection: ElmConnection) {
        val id = tripId ?: UUID.randomUUID().toString().also {
            trips.insert(TripEntity(id = it, startedAt = System.currentTimeMillis()))
            tripId = it
            log("Motore acceso: viaggio iniziato")
        }
        nextSeq = trips.lastSeq(id) + 1
        move(RecorderEvent.EngineRunning)
        readFaults(connection, id)
    }

    private fun saveSample(connection: ElmConnection, rpm: Double?, speed: Int?, coolant: Int?, voltage: Double?) {
        val id = tripId ?: return
        val location = lastLocation?.takeIf { !isPrivate(it) }
        trips.insertSample(
            SampleEntity(
                tripId = id,
                seq = nextSeq++,
                timeMs = System.currentTimeMillis(),
                lat = location?.latitude,
                lon = location?.longitude,
                accuracyM = location?.accuracy?.toDouble(),
                altitudeM = location?.takeIf { it.hasAltitude() }?.altitude,
                gpsSpeedKmh = lastLocation?.takeIf { it.hasSpeed() }?.let { it.speed * 3.6 },
                obdSpeedKmh = speed?.toDouble(),
                rpm = rpm,
                coolantC = coolant?.toDouble(),
                loadPercent = readValue(connection, "0104", 0x04, ObdCodec::parseLoadPercent),
                mafGs = readValue(connection, "0110", 0x10, ObdCodec::parseMafGramsPerSecond),
                mapKpa = readValue(connection, "010B", 0x0B, ObdCodec::parseManifoldKpa)?.toDouble(),
                fuelLph = readValue(connection, "015E", 0x5E, ObdCodec::parseFuelRateLitersPerHour),
                voltageV = voltage,
            ),
        )
    }

    private fun isPrivate(location: Location) = zones.any {
        TripCalculator.distanceMeters(location.latitude, location.longitude, it.lat, it.lon) <= it.radiusM
    }

    private fun readFaults(connection: ElmConnection, id: String?) {
        for ((command, prefix, label) in FAULT_MODES) {
            val raw = connection.send(command, OBD_TIMEOUT_MS)
            ObdCodec.parseFaultCodes(raw, prefix).forEach { code ->
                database.records().insertFault(
                    FaultEntity(
                        id = "$id-$label-$code",
                        code = code,
                        state = label,
                        observedAt = System.currentTimeMillis(),
                        tripId = id,
                    ),
                )
            }
        }
    }

    private fun finishTrip() {
        val id = tripId ?: return
        val trip = trips.find(id) ?: return
        val samples = trips.samples(id)
        trips.save(trip.withSummary(samples).copy(endedAt = samples.lastOrNull()?.timeMs ?: trip.startedAt))
        tripId = null
        log("Viaggio salvato sul telefono")
    }

    private fun TripEntity.withSummary(samples: List<SampleEntity>): TripEntity {
        val summary = TripCalculator.summarize(
            samples.map { TripPoint(it.timeMs, it.obdSpeedKmh, it.gpsSpeedKmh, it.rpm, it.mafGs, it.fuelLph) },
        )
        return copy(
            distanceKm = summary.distanceKm,
            durationSeconds = summary.durationSeconds,
            averageKmh = summary.averageKmh,
            maxKmh = summary.maxKmh,
            idlePercent = summary.idlePercent,
            fuelLiters = summary.fuelLiters,
            fuelEstimated = summary.fuelEstimated,
        )
    }

    companion object {
        const val EXTRA_MANUAL = "manual"
        private const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 1
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private const val CONNECT_WINDOW_MS = 180_000L
        private const val RECONNECT_WINDOW_MS = 60_000L
        private const val CONNECT_RETRY_MS = 5_000L
        private const val SAMPLE_INTERVAL_MS = 1_000L
        private const val SLOW_INTERVAL_MS = 15_000L
        private const val ENGINE_OFF_TIMEOUT_MS = 120_000L
        private const val GPS_INTERVAL_MS = 1_000L
        private const val RESET_TIMEOUT_MS = 5_000L
        private const val OBD_TIMEOUT_MS = 10_000L
        private val FAULT_MODES = listOf(
            Triple("03", "43", "stored"),
            Triple("07", "47", "pending"),
            Triple("0A", "4A", "permanent"),
        )

        private val running = AtomicBoolean(false)
        private val stopRequested = AtomicBoolean(false)

        fun requestStop() {
            stopRequested.set(true)
        }
    }
}
