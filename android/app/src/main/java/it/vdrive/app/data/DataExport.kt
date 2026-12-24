package it.vdrive.app.data

import android.content.Context
import android.net.Uri
import android.util.JsonWriter
import java.io.OutputStreamWriter

/** Scrive tutti i dati nel file scelto dall'utente, senza passare da Internet. */
object DataExport {
    private const val PAGE_SIZE = 2_000

    fun write(context: Context, destination: Uri) {
        val database = VDriveDatabase.get(context)
        val stream = context.contentResolver.openOutputStream(destination) ?: error("File non disponibile")
        JsonWriter(OutputStreamWriter(stream)).use { writer ->
            writer.beginObject()
            writer.name("samples").beginArray()
            var offset = 0
            while (true) {
                val page = database.trips().samplesPage(PAGE_SIZE, offset)
                if (page.isEmpty()) break
                page.forEach { writer.sample(it) }
                offset += page.size
            }
            writer.endArray()
            writer.name("faults").beginArray()
            database.records().faults().forEach {
                writer.beginObject()
                writer.name("code").value(it.code)
                writer.name("state").value(it.state)
                writer.name("observedAt").value(it.observedAt)
                writer.name("tripId").value(it.tripId)
                writer.endObject()
            }
            writer.endArray()
            writer.name("fuel").beginArray()
            database.records().fuel().forEach {
                writer.beginObject()
                writer.name("filledAt").value(it.filledAt)
                writer.name("liters").value(it.liters)
                writer.name("priceEurL").value(it.priceEurL)
                writer.name("totalEur").value(it.totalEur)
                writer.name("odometerKm").value(it.odometerKm)
                writer.name("fullTank").value(it.fullTank)
                writer.endObject()
            }
            writer.endArray()
            writer.endObject()
        }
    }

    private fun JsonWriter.sample(sample: SampleEntity) {
        beginObject()
        name("tripId").value(sample.tripId)
        name("seq").value(sample.seq.toLong())
        name("timeMs").value(sample.timeMs)
        name("lat").value(sample.lat)
        name("lon").value(sample.lon)
        name("gpsSpeedKmh").value(sample.gpsSpeedKmh)
        name("obdSpeedKmh").value(sample.obdSpeedKmh)
        name("rpm").value(sample.rpm)
        name("coolantC").value(sample.coolantC)
        name("fuelLph").value(sample.fuelLph)
        name("voltageV").value(sample.voltageV)
        endObject()
    }
}
