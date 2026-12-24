package it.vdrive.app.sync

import android.content.Context
import android.os.Build
import it.vdrive.app.ExploreCodec
import it.vdrive.app.data.ClearEventEntity
import it.vdrive.app.data.DiagnosticScanEntity
import it.vdrive.app.data.ExplorationEntity
import it.vdrive.app.data.ExplorationEntryEntity
import it.vdrive.app.data.FaultEntity
import it.vdrive.app.data.FuelEntity
import it.vdrive.app.data.SampleEntity
import it.vdrive.app.data.TripEntity
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit

class SessionExpiredException : IOException("Sessione scaduta")

/** Il server ha risposto, ma con un errore. */
class ServerErrorException(val status: Int) : IOException("Risposta del server: $status")

/** Accesso rifiutato dal server, con un messaggio da mostrare. */
class LoginException(message: String) : IOException(message)

/** Accesso riuscito ma non ancora salvato: prima si controlla di chi sono i dati sul telefono. */
class Login(val serverUrl: String, val userId: String, val username: String, val tokens: JSONObject)

class ApiClient(context: Context) {
    private val vault = TokenVault(context)
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()
    private var accessToken: String? = null
    private var owner = vault.ownerId

    fun login(serverUrl: String, username: String, password: String): Login {
        val base = normalizeServerUrl(serverUrl)
        val body = JSONObject()
            .put("username", username.trim())
            .put("password", password)
            .put("device_name", Build.MODEL.take(80))
        val (status, text) = execute(request("$base/v1/auth/login").post(json(body)).build())
        when (status) {
            200 -> Unit
            401, 422 -> throw LoginException("Email o password non validi")
            404 -> throw LoginException("Il server va aggiornato prima di accedere con email e password")
            429 -> throw LoginException("Troppi tentativi: riprova tra qualche minuto")
            else -> throw IOException("Accesso non riuscito: $status")
        }
        val tokens = JSONObject(text)
        return Login(base, tokens.getString("user_id"), tokens.getString("username"), tokens)
    }

    fun accept(login: Login) {
        synchronized(sessionLock) {
            owner = login.userId
            vault.setOwner(login.userId, login.username)
            vault.serverUrl = login.serverUrl
            store(login.tokens)
        }
    }

    /** Annulla un accesso non salvato, così sul server non resta un dispositivo collegato. */
    fun discard(login: Login) {
        val token = login.tokens.getString("access_token")
        val revoke = request("${login.serverUrl}/v1/auth/revoke").header("Authorization", "Bearer $token")
        runCatching { execute(revoke.post(json(JSONObject())).build()) }
    }

    fun logout() {
        runCatching { call("POST", "/v1/auth/revoke", JSONObject()) }
        synchronized(sessionLock) { vault.clearSession() }
        accessToken = null
    }

    fun deleteServerData() {
        call("DELETE", "/v1/data", JSONObject().put("confirm", "CANCELLA TUTTO"))
    }

    fun uploadTripStart(trip: TripEntity) {
        call("POST", "/v1/trips", JSONObject().put("id", trip.id).put("started_at", iso(trip.startedAt)))
    }

    fun uploadSamples(tripId: String, samples: List<SampleEntity>) {
        val items = JSONArray()
        samples.forEach { items.put(sampleJson(it)) }
        call("POST", "/v1/trips/$tripId/samples/batch", JSONObject().put("samples", items))
    }

    fun uploadTripEnd(trip: TripEntity) {
        call("POST", "/v1/trips/${trip.id}/finish", JSONObject().put("ended_at", iso(trip.endedAt ?: trip.startedAt)))
    }

    fun uploadFault(fault: FaultEntity) {
        val body = JSONObject()
            .put("id", java.util.UUID.nameUUIDFromBytes(fault.id.toByteArray()).toString())
            .put("code", fault.code)
            .put("state", fault.state)
            .put("observed_at", iso(fault.observedAt))
            .put("trip_id", fault.tripId ?: JSONObject.NULL)
        call("POST", "/v1/dtc-events", body)
    }

    fun uploadFuel(entry: FuelEntity) {
        val body = JSONObject()
            .put("id", entry.id)
            .put("filled_at", iso(entry.filledAt))
            .put("liters", entry.liters ?: JSONObject.NULL)
            .put("price_eur_l", entry.priceEurL ?: JSONObject.NULL)
            .put("total_eur", entry.totalEur ?: JSONObject.NULL)
            .put("odometer_km", entry.odometerKm ?: JSONObject.NULL)
            .put("full_tank", entry.fullTank)
        call("POST", "/v1/fuel-logs", body)
    }

    fun uploadScan(scan: DiagnosticScanEntity) {
        val body = JSONObject()
            .put("id", scan.id)
            .put("started_at", iso(scan.startedAt))
            .put("finished_at", iso(scan.finishedAt))
            .put("voltage_v", scan.voltageV ?: JSONObject.NULL)
            .put("ecus", JSONArray(scan.ecusJson))
        call("POST", "/v1/diagnostics/scans", body)
    }

    fun uploadClear(event: ClearEventEntity) {
        val body = JSONObject()
            .put("id", event.id)
            .put("at", iso(event.at))
            .put("ecu_address", event.ecuAddress)
            .put("ecu_name", event.ecuName)
            .put("protocol", event.protocol ?: JSONObject.NULL)
            .put("success", event.success)
            .put("message", event.message)
            .put("before", JSONArray(event.beforeJson))
            .put("after", event.afterJson?.let { JSONArray(it) } ?: JSONObject.NULL)
        call("POST", "/v1/diagnostics/clears", body)
    }

    fun uploadExploration(exploration: ExplorationEntity) {
        val body = JSONObject()
            .put("kind", exploration.kind)
            .put("ecu_address", exploration.ecuAddress ?: JSONObject.NULL)
            .put("started_at", iso(exploration.startedAt))
            .put("finished_at", exploration.finishedAt?.let { iso(it) } ?: JSONObject.NULL)
            .put("next_identifier", exploration.nextIdentifier ?: JSONObject.NULL)
            .put("voltage_v", exploration.voltageV ?: JSONObject.NULL)
            .put("message", exploration.message ?: JSONObject.NULL)
        call("PUT", "/v1/diagnostics/explorations/${exploration.id}", body)
    }

    fun uploadExplorationEntries(explorationId: String, entries: List<ExplorationEntryEntity>) {
        val items = JSONArray()
        entries.forEach {
            items.put(
                JSONObject()
                    .put("ecu_address", it.ecuAddress)
                    .put("service", it.service)
                    .put("identifier", it.identifier)
                    .put("name", ExploreCodec.name(it.service, it.identifier))
                    .put("raw", it.raw)
                    .put("decoded", it.decoded ?: JSONObject.NULL),
            )
        }
        call("POST", "/v1/diagnostics/explorations/$explorationId/entries", JSONObject().put("entries", items))
    }

    /** Gli ultimi [FUEL_LIMIT] rifornimenti, dal più recente. */
    fun fuel(): List<FuelEntity> {
        val items = JSONArray(get("/v1/fuel-logs?limit=$FUEL_LIMIT"))
        return (0 until items.length()).map { index ->
            val item = items.getJSONObject(index)
            fun number(name: String) = if (item.isNull(name)) null else item.getDouble(name)
            FuelEntity(
                id = item.getString("id"),
                filledAt = OffsetDateTime.parse(item.getString("filled_at")).toInstant().toEpochMilli(),
                liters = number("liters"),
                priceEurL = number("price_eur_l"),
                totalEur = number("total_eur"),
                odometerKm = number("odometer_km")?.toInt(),
                fullTank = item.getBoolean("full_tank"),
                synced = true,
            )
        }
    }

    fun deleteFuel(id: String) {
        call("DELETE", "/v1/fuel-logs/$id", null, acceptNotFound = true)
    }

    /** Lettura autenticata: restituisce il JSON della risposta. */
    fun get(path: String): String = call("GET", path, null)

    private fun call(method: String, path: String, body: JSONObject?, acceptNotFound: Boolean = false): String {
        repeat(2) { attempt ->
            val token = accessToken ?: refresh()
            val base = vault.serverUrl ?: throw SessionExpiredException()
            val payload = (body ?: JSONObject()).toString().toRequestBody(JSON)
            val request = request("$base$path")
                .header("Authorization", "Bearer $token")
                .method(method, if (body == null) null else payload)
                .build()
            val (status, text) = execute(request)
            when {
                status in 200..299 || (acceptNotFound && status == 404) -> return text
                status == 401 && attempt == 0 -> accessToken = null
                status == 401 -> throw SessionExpiredException()
                else -> throw ServerErrorException(status)
            }
        }
        throw SessionExpiredException()
    }

    /**
     * Un rinnovo alla volta in tutta l'app: due insieme userebbero lo stesso token e il telefono
     * potrebbe conservare quello già sostituito, che al rinnovo dopo fa scollegare il dispositivo.
     */
    private fun refresh(): String = synchronized(sessionLock) {
        // Un invio rimasto in corso non deve proseguire con la sessione di un altro utente.
        if (owner != null && vault.ownerId != owner) throw SessionExpiredException()
        val base = vault.serverUrl ?: throw SessionExpiredException()
        val token = vault.refreshToken ?: throw SessionExpiredException()
        val body = JSONObject().put("refresh_token", token)
        val (status, text) = execute(request("$base/v1/auth/refresh").post(json(body)).build())
        if (status == 401) {
            vault.expired = true
            throw SessionExpiredException()
        }
        if (status != 200) throw ServerErrorException(status)
        val tokens = JSONObject(text)
        // I telefoni collegati con il vecchio codice scoprono qui a quale utente appartengono,
        // gli altri se l'email è cambiata dal sito.
        val userId = tokens.optString("user_id")
        if (userId.isNotEmpty() && (owner == null || owner == userId)) {
            owner = userId
            vault.setOwner(userId, tokens.getString("username"))
        }
        store(tokens)
    }

    private fun store(tokens: JSONObject): String {
        vault.refreshToken = tokens.getString("refresh_token")
        vault.expired = false
        return tokens.getString("access_token").also { accessToken = it }
    }

    private fun request(url: String) = Request.Builder().url(url).header("User-Agent", "VDrive-Android")

    private fun json(body: JSONObject) = body.toString().toRequestBody(JSON)

    private fun execute(request: Request): Pair<Int, String> =
        http.newCall(request).execute().use { it.code to it.body?.string().orEmpty() }

    private fun iso(timeMs: Long) = Instant.ofEpochMilli(timeMs).toString()

    private fun sampleJson(sample: SampleEntity) = JSONObject().apply {
        put("seq", sample.seq)
        put("ts", iso(sample.timeMs))
        putOptional("lat", sample.lat)
        putOptional("lon", sample.lon)
        putOptional("accuracy_m", sample.accuracyM)
        putOptional("altitude_m", sample.altitudeM)
        putOptional("gps_speed_kmh", sample.gpsSpeedKmh)
        putOptional("obd_speed_kmh", sample.obdSpeedKmh)
        putOptional("rpm", sample.rpm)
        putOptional("coolant_c", sample.coolantC)
        putOptional("load_pct", sample.loadPercent)
        putOptional("maf_gs", sample.mafGs)
        putOptional("map_kpa", sample.mapKpa)
        putOptional("fuel_lph", sample.fuelLph)
        putOptional("voltage_v", sample.voltageV)
    }

    private fun JSONObject.putOptional(name: String, value: Double?) {
        if (value != null) put(name, value)
    }

    companion object {
        /** Il massimo accettato dal server. */
        const val FUEL_LIMIT = 500

        private val JSON = "application/json".toMediaType()
        private val sessionLock = Any()

        /** Pagina del sito per chi ha dimenticato la password. */
        fun forgotPasswordUrl(serverUrl: String) = "${normalizeServerUrl(serverUrl)}/#/password-dimenticata"

        /** Accetta solo indirizzi HTTPS, senza credenziali o percorsi. */
        fun normalizeServerUrl(value: String): String {
            val uri = requireNotNull(runCatching { URI(value.trim().trimEnd('/')) }.getOrNull()) { "Indirizzo non valido" }
            require(uri.scheme.equals("https", ignoreCase = true)) { "Serve un indirizzo https" }
            require(!uri.host.isNullOrBlank() && uri.userInfo == null) { "Indirizzo non valido" }
            require(uri.path.isNullOrEmpty() && uri.query == null) { "Inserisci solo l'indirizzo del server" }
            return "https://${uri.authority}"
        }
    }
}
