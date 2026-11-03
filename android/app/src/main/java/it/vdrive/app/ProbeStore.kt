package it.vdrive.app

import android.content.Context
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Salva configurazione e log sul telefono. Nessun dato esce dall'app, salvo condivisione manuale. */
object ProbeStore {
    private const val PREFS = "probe"
    private const val KEY_ADAPTER_ADDRESS = "adapter_address"
    private const val KEY_ADAPTER_NAME = "adapter_name"
    private const val KEY_CAR_NAME = "car_name"
    private const val LOG_FILE = "probe-log.txt"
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
