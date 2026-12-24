package it.vdrive.app.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import it.vdrive.app.AppStore
import it.vdrive.app.recording.LiveState
import it.vdrive.app.recording.RecorderState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class UpdateStatus(val message: String? = null, val busy: Boolean = false)

/**
 * Aggiorna l'app con l'ultima versione pubblicata su GitHub, solo quando lo chiede l'utente.
 * Android rifiuta un APK rovinato o firmato con una chiave diversa da quella dell'app installata.
 */
object AppUpdater {
    private const val LATEST = "https://api.github.com/repos/Vito-Dem/VDrive/releases/latest"
    private const val TAG_PREFIX = "app-"
    private const val TRIP_RUNNING = "Termina il viaggio in corso prima di aggiornare"

    private class Release(val version: Long, val url: String, val size: Long)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(UpdateStatus())
    val status: StateFlow<UpdateStatus> = mutable.asStateFlow()

    // Client a parte: verso GitHub non deve partire nulla della sessione con il server.
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build()

    /** Numero di versione dal nome della pubblicazione, per esempio "app-120". */
    fun versionOf(tag: String): Long? =
        if (tag.startsWith(TAG_PREFIX)) tag.removePrefix(TAG_PREFIX).toLongOrNull() else null

    fun installedName(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    /** Cerca, scarica e installa. */
    fun update(context: Context) {
        val app = context.applicationContext
        if (mutable.value.busy) return
        if (!app.packageManager.canRequestPackageInstalls()) {
            finish("Consenti a VDrive di installare app, poi torna qui e premi di nuovo")
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")),
            )
            return
        }
        progress("Cerco una nuova versione…")
        scope.launch {
            try {
                run(app)
            } catch (error: IOException) {
                AppStore.log(app, "Aggiornamento: ${error.javaClass.simpleName} ${error.message.orEmpty()}")
                finish("Aggiornamento non riuscito: controlla la connessione e riprova")
            } catch (error: JSONException) {
                finish("GitHub ha dato una risposta non valida: riprova più tardi")
            }
        }
    }

    private fun run(context: Context) {
        val release = latest()
        val installed = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        when {
            release == null -> finish("Nessuna versione pubblicata")
            release.version <= installed -> finish("Hai già l'ultima versione")
            recording() -> finish(TRIP_RUNNING)
            else -> install(context, release)
        }
    }

    private fun recording() = LiveState.data.value.state != RecorderState.Idle

    private fun latest(): Release? {
        val request = Request.Builder().url(LATEST)
            .header("User-Agent", "VDrive-Android")
            .header("Accept", "application/vnd.github+json")
            .build()
        http.newCall(request).execute().use { response ->
            if (response.code == 404) return null
            if (!response.isSuccessful) throw IOException("GitHub: ${response.code}")
            val body = JSONObject(response.body.string())
            val version = versionOf(body.getString("tag_name")) ?: return null
            val assets = body.getJSONArray("assets")
            val apk = (0 until assets.length()).map(assets::getJSONObject)
                .firstOrNull { it.getString("name").endsWith(".apk") } ?: return null
            return Release(version, apk.getString("browser_download_url"), apk.getLong("size"))
        }
    }

    private fun install(context: Context, release: Release) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(release.size)
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        var committed = false
        try {
            installer.openSession(id).use { session ->
                download(release, session)
                // Lo scaricamento può durare: nel frattempo può essere iniziato un viaggio.
                if (recording()) {
                    finish(TRIP_RUNNING)
                    return
                }
                progress("Installazione in corso: alla fine VDrive si chiude, poi riaprila")
                val result = PendingIntent.getBroadcast(
                    context,
                    id,
                    Intent(context, InstallResultReceiver::class.java),
                    // Android aggiunge l'esito all'intent, che quindi deve essere modificabile.
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                session.commit(result.intentSender)
                committed = true
            }
        } finally {
            if (!committed) runCatching { installer.abandonSession(id) }
        }
    }

    private fun download(release: Release, session: PackageInstaller.Session) {
        http.newCall(Request.Builder().url(release.url).header("User-Agent", "VDrive-Android").build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Download: ${response.code}")
            session.openWrite("VDrive.apk", 0, release.size).use { output ->
                val input = response.body.byteStream()
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                var shown = -1L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    done += count
                    val percent = done * 100 / release.size.coerceAtLeast(1)
                    if (percent != shown) {
                        shown = percent
                        progress("Scarico la nuova versione: $percent%")
                    }
                }
                if (done != release.size) throw IOException("Download incompleto")
                session.fsync(output)
            }
        }
    }

    private fun progress(message: String) {
        mutable.value = UpdateStatus(message, busy = true)
    }

    internal fun finish(message: String) {
        mutable.value = UpdateStatus(message)
    }
}

/** Esito dell'installazione. Se Android vuole una conferma, la mostra. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                AppUpdater.finish("Conferma l'installazione")
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    ?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> AppUpdater.finish("Aggiornamento installato")
            PackageInstaller.STATUS_FAILURE_ABORTED -> AppUpdater.finish("Installazione annullata")
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                AppUpdater.finish("Android ha rifiutato l'aggiornamento: l'app installata ha una firma diversa")
            else -> {
                AppStore.log(context, "Installazione: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()}")
                AppUpdater.finish("Installazione non riuscita")
            }
        }
    }
}
