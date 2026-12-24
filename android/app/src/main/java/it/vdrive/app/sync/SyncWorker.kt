package it.vdrive.app.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import it.vdrive.app.AppStore
import it.vdrive.app.data.VDriveDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

object SyncScheduler {
    private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun syncNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(constraints).build()
        // Una richiesta durante un invio in corso viene accodata, non scartata.
        WorkManager.getInstance(context).enqueueUniqueWork("sync-now", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS).setConstraints(constraints).build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork("sync-periodic", ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

/** Invia a blocchi e ricorda il punto raggiunto, così riprende senza duplicare. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!TokenVault(applicationContext).isConnected) return@withContext Result.success()
        try {
            upload()
            AppStore.setLastSync(applicationContext, System.currentTimeMillis(), null)
            Result.success()
        } catch (error: SessionExpiredException) {
            AppStore.setLastSync(applicationContext, null, "Accedi di nuovo con nome utente e password")
            Result.failure()
        } catch (error: IOException) {
            AppStore.setLastSync(applicationContext, null, "Server non raggiungibile")
            Result.retry()
        }
    }

    private fun upload() {
        val database = VDriveDatabase.get(applicationContext)
        val trips = database.trips()
        val records = database.records()
        val api = ApiClient(applicationContext)

        for (trip in trips.findUnsynced()) {
            api.uploadTripStart(trip)
            var uploaded = trip.uploadedSeq
            while (true) {
                val batch = trips.samplesAfter(trip.id, uploaded, BATCH_SIZE)
                if (batch.isEmpty()) break
                api.uploadSamples(trip.id, batch)
                uploaded = batch.last().seq
                trips.setUploadedSeq(trip.id, uploaded)
            }
            api.uploadTripEnd(trip)
            trips.markSynced(trip.id)
        }
        for (fault in records.unsyncedFaults()) {
            api.uploadFault(fault)
            records.markFaultSynced(fault.id)
        }
        for (entry in records.unsyncedFuel()) {
            if (entry.deleted) {
                api.deleteFuel(entry.id)
                records.removeFuel(entry.id)
            } else {
                api.uploadFuel(entry)
                records.markFuelSynced(entry.id)
            }
        }
        // Per ultima: un server non ancora aggiornato risponde 404 e non deve bloccare il resto.
        val diagnostics = database.diagnostics()
        for (scan in diagnostics.unsyncedScans()) {
            api.uploadScan(scan)
            diagnostics.markScanSynced(scan.id)
        }
        for (event in diagnostics.unsyncedClears()) {
            api.uploadClear(event)
            diagnostics.markClearSynced(event.id)
        }
        val explorations = database.explorations()
        for (exploration in explorations.needingSync()) {
            api.uploadExploration(exploration)
            explorations.markSynced(exploration.id, exploration.finishedAt, exploration.nextIdentifier, exploration.message)
            while (true) {
                val batch = explorations.unsyncedEntries(exploration.id, BATCH_SIZE)
                if (batch.isEmpty()) break
                api.uploadExplorationEntries(exploration.id, batch)
                explorations.saveEntries(batch.map { it.copy(synced = true) })
            }
        }
    }

    private companion object {
        const val BATCH_SIZE = 500
    }
}
