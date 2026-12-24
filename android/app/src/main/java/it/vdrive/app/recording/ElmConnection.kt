package it.vdrive.app.recording

import android.bluetooth.BluetoothSocket
import android.os.SystemClock
import it.vdrive.app.ClearPermit
import it.vdrive.app.DiagCodec
import it.vdrive.app.ExploreCodec
import it.vdrive.app.ObdCodec
import it.vdrive.app.ProbeCodec
import java.io.Closeable
import java.io.IOException

/**
 * Canale verso l'adattatore: un comando alla volta, solo dalla whitelist di lettura.
 * La cancellazione degli errori passa solo con un [ClearPermit] valido per la centralina indirizzata.
 */
class ElmConnection(private val socket: BluetoothSocket) : Closeable {
    private val input = socket.inputStream
    private val output = socket.outputStream
    private var target: Int? = null

    fun send(command: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS, permit: ClearPermit? = null): String {
        val now = System.currentTimeMillis()
        val allowed = ObdCodec.isAllowed(command) || ExploreCodec.isAllowed(command) ||
            ProbeCodec.isAllowed(command) || DiagCodec.isAllowed(command, permit, target, now)
        require(allowed) {
            "Comando non consentito: $command"
        }
        while (input.available() > 0) input.read()
        output.write("$command\r".toByteArray(Charsets.US_ASCII))
        output.flush()
        DiagCodec.targetOf(command)?.let { target = it }
        if (command.trim().uppercase() == "ATZ") target = null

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
        throw IOException("Nessuna risposta al comando $command")
    }

    /**
     * Ascolto: invia il comando di monitoraggio, raccoglie quello che arriva per [durationMs],
     * poi lo interrompe con un carattere qualsiasi e aspetta il prompt.
     */
    fun monitor(command: String, durationMs: Long): String {
        require(ProbeCodec.isAllowed(command)) { "Comando non consentito: $command" }
        while (input.available() > 0) input.read()
        output.write("$command\r".toByteArray(Charsets.US_ASCII))
        output.flush()
        val response = StringBuilder()
        val end = SystemClock.elapsedRealtime() + durationMs
        while (SystemClock.elapsedRealtime() < end && response.length < MAX_MONITOR_CHARS) {
            if (input.available() > 0) response.append(input.read().toChar()) else SystemClock.sleep(POLL_MS)
        }
        output.write("\r".toByteArray(Charsets.US_ASCII))
        output.flush()
        val deadline = SystemClock.elapsedRealtime() + DEFAULT_TIMEOUT_MS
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
        throw IOException("L'ascolto non si è fermato")
    }

    override fun close() {
        socket.close()
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 5_000L
        const val POLL_MS = 5L
        const val MAX_MONITOR_CHARS = 200_000
    }
}
