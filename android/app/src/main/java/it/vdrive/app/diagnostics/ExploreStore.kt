package it.vdrive.app.diagnostics

import android.content.Context
import android.net.Uri
import android.util.JsonWriter
import it.vdrive.app.ExploreCodec
import it.vdrive.app.ExploreEntry
import it.vdrive.app.data.ExplorationEntity
import it.vdrive.app.data.ExplorationEntryEntity
import it.vdrive.app.data.VDriveDatabase
import it.vdrive.app.sync.SyncScheduler
import java.io.OutputStreamWriter
import java.time.Instant
import java.util.UUID

/** Esplorazioni salvate sul telefono a blocchi: un'interruzione non fa perdere quanto già letto. */
object ExploreStore {
    const val QUICK = "rapida"
    const val FULL = "completa"

    private fun dao(context: Context) = VDriveDatabase.get(context).explorations()

    fun start(context: Context, kind: String, ecu: Int?, voltage: Double?, next: Int?): ExplorationEntity =
        ExplorationEntity(
            id = UUID.randomUUID().toString(),
            kind = kind,
            ecuAddress = ecu,
            startedAt = System.currentTimeMillis(),
            finishedAt = null,
            nextIdentifier = next,
            voltageV = voltage,
            message = null,
        ).also { dao(context).save(it) }

    fun addEntries(context: Context, explorationId: String, entries: List<ExploreEntry>) {
        if (entries.isEmpty()) return
        dao(context).insertEntries(
            entries.map {
                ExplorationEntryEntity(explorationId, it.ecu, it.service, it.id, it.raw, it.decoded)
            },
        )
    }

    /** Aggiorna lo stato: un'esplorazione modificata va rimandata al server. */
    fun update(context: Context, exploration: ExplorationEntity) {
        dao(context).save(exploration.copy(synced = false))
        SyncScheduler.syncNow(context)
    }

    /** Scrive l'esplorazione in JSON nel file scelto, con nomi e valori decodificati. */
    fun export(context: Context, explorationId: String, destination: Uri) {
        val exploration = dao(context).find(explorationId) ?: error("Esplorazione non trovata")
        val stream = context.contentResolver.openOutputStream(destination) ?: error("File non disponibile")
        JsonWriter(OutputStreamWriter(stream)).use { writer ->
            writer.setIndent("  ")
            writer.beginObject()
            writer.name("id").value(exploration.id)
            writer.name("tipo").value(exploration.kind)
            writer.name("inizio").value(Instant.ofEpochMilli(exploration.startedAt).toString())
            writer.name("fine").value(exploration.finishedAt?.let { Instant.ofEpochMilli(it).toString() })
            writer.name("tensione_v").value(exploration.voltageV)
            writer.name("dati").beginArray()
            dao(context).entries(explorationId).forEach { entry ->
                writer.beginObject()
                writer.name("centralina").value("%02X".format(entry.ecuAddress))
                writer.name("servizio").value("%02X".format(entry.service))
                writer.name("identificativo").value(if (entry.service == 0x22) "%04X".format(entry.identifier) else "%02X".format(entry.identifier))
                writer.name("nome").value(ExploreCodec.name(entry.service, entry.identifier))
                writer.name("grezzo").value(entry.raw)
                writer.name("valore").value(entry.decoded)
                writer.endObject()
            }
            writer.endArray()
            writer.endObject()
        }
    }
}
