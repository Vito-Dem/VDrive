package it.vdrive.app

import android.content.Context
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Salva configurazione e log sul telefono. Nessun dato esce dall'app, salvo condivisione manuale. */
object AppStore {
    private const val PREFS = "vdrive"
    private const val KEY_ADAPTER_ADDRESS = "adapter_address"
    private const val KEY_ADAPTER_NAME = "adapter_name"
    private const val KEY_CAR_NAME = "car_name"
    private const val KEY_BODY_CAN = "include_body_can"
    private const val KEY_LAST_SYNC = "last_sync"
    private const val KEY_SYNC_ERROR = "sync_error"
    private const val LOG_FILE = "connection-log.txt"
    private val timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun saveAdapter(context: Context, address: String, name: String) {
        prefs(context).edit()
            .putString(KEY_ADAPTER_ADDRESS, address)
            .putString(KEY_ADAPTER_NAME, name)
            .apply()
    }

    fun adapterAddress(context: Context): String? =
        prefs(context).getString(KEY_ADAPTER_ADDRESS, null)

    fun adapterName(context: Context): String? =
        prefs(context).getString(KEY_ADAPTER_NAME, null)

    fun saveCarName(context: Context, name: String) {
        prefs(context).edit().putString(KEY_CAR_NAME, name).apply()
    }

    fun carName(context: Context): String? = prefs(context).getString(KEY_CAR_NAME, null)

    /** Diagnosi ed esplorazione anche sul CAN lento: spento finché non lo si sceglie. */
    fun includeBodyCan(context: Context): Boolean = prefs(context).getBoolean(KEY_BODY_CAN, false)

    fun setIncludeBodyCan(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_BODY_CAN, value).apply()
    }

    fun setLastSync(context: Context, timeMs: Long?, error: String?) {
        prefs(context).edit().apply {
            if (timeMs != null) putLong(KEY_LAST_SYNC, timeMs)
            putString(KEY_SYNC_ERROR, error)
        }.apply()
    }

    fun lastSync(context: Context): Long? =
        prefs(context).getLong(KEY_LAST_SYNC, 0).takeIf { it > 0 }

    fun syncError(context: Context): String? = prefs(context).getString(KEY_SYNC_ERROR, null)

    private fun logFile(context: Context) = File(context.filesDir, LOG_FILE)

    @Synchronized
    fun log(context: Context, message: String) {
        logFile(context).appendText("${LocalDateTime.now().format(timeFormat)}  $message\n")
    }

    @Synchronized
    fun readLog(context: Context): String {
        val file = logFile(context)
        return if (file.exists()) file.readText() else ""
    }

    @Synchronized
    fun clearLog(context: Context) {
        logFile(context).delete()
    }
}
