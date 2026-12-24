package it.vdrive.app.diagnostics

import android.content.Context
import it.vdrive.app.CanBus
import it.vdrive.app.DiagProtocol
import it.vdrive.app.EcuFault
import it.vdrive.app.data.ClearEventEntity
import it.vdrive.app.data.DiagnosticScanEntity
import it.vdrive.app.data.VDriveDatabase
import it.vdrive.app.sync.SyncScheduler
import org.json.JSONArray
import org.json.JSONObject

/** Salva scansioni e cancellazioni sul telefono; la sincronizzazione le porta poi al server. */
object DiagnosticsStore {
    fun saveScan(context: Context, scan: ScanReport) {
        VDriveDatabase.get(context).diagnostics().insertScan(
            DiagnosticScanEntity(
                id = scan.id,
                startedAt = scan.startedAt,
                finishedAt = scan.finishedAt,
                voltageV = scan.voltageV,
                ecusJson = ecusToJson(scan.ecus).toString(),
            ),
        )
        SyncScheduler.syncNow(context)
    }

    fun saveClear(context: Context, result: ClearResult) {
        VDriveDatabase.get(context).diagnostics().insertClear(
            ClearEventEntity(
                id = result.id,
                at = result.at,
                ecuAddress = result.ecu.address,
                ecuName = result.ecu.name,
                protocol = result.ecu.protocol?.name,
                success = result.success,
                message = result.message,
                beforeJson = faultsToJson(result.before).toString(),
                afterJson = result.after?.let { faultsToJson(it).toString() },
            ),
        )
        SyncScheduler.syncNow(context)
    }

    fun ecusToJson(ecus: List<EcuReport>): JSONArray = JSONArray().apply {
        ecus.forEach { ecu ->
            put(
                JSONObject()
                    .put("address", ecu.address)
                    .put("name", ecu.name)
                    .put("protocol", ecu.protocol?.name ?: JSONObject.NULL)
                    .put("part_number", ecu.partNumber ?: JSONObject.NULL)
                    .put("software", ecu.software ?: JSONObject.NULL)
                    .put("error", ecu.error ?: JSONObject.NULL)
                    .put("bus", if (ecu.bus == CanBus.BODY) "body" else "main")
                    .put("faults", faultsToJson(ecu.faults)),
            )
        }
    }

    fun ecusFromJson(text: String): List<EcuReport> {
        val array = JSONArray(text)
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            EcuReport(
                address = item.getInt("address"),
                protocol = item.optStringOrNull("protocol")?.let { runCatching { DiagProtocol.valueOf(it) }.getOrNull() },
                partNumber = item.optStringOrNull("part_number"),
                software = item.optStringOrNull("software"),
                faults = faultsFromJson(item.optJSONArray("faults") ?: JSONArray()),
                error = item.optStringOrNull("error"),
                bus = if (item.optStringOrNull("bus") == "body") CanBus.BODY else CanBus.MAIN,
            )
        }
    }

    fun faultsToJson(faults: List<EcuFault>): JSONArray = JSONArray().apply {
        faults.forEach { fault ->
            put(
                JSONObject()
                    .put("code", fault.code)
                    .put("failure_type", fault.failureType ?: JSONObject.NULL)
                    .put("status", fault.status),
            )
        }
    }

    fun faultsFromJson(array: JSONArray): List<EcuFault> = (0 until array.length()).map { index ->
        val item = array.getJSONObject(index)
        EcuFault(
            code = item.getString("code"),
            failureType = if (item.isNull("failure_type")) null else item.getInt("failure_type"),
            status = item.getInt("status"),
        )
    }

    private fun JSONObject.optStringOrNull(name: String): String? = if (isNull(name)) null else optString(name)
}
