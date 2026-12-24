package it.vdrive.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "trips", indices = [Index("startedAt")])
data class TripEntity(
    @PrimaryKey val id: String,
    val startedAt: Long,
    val endedAt: Long? = null,
    val distanceKm: Double = 0.0,
    val durationSeconds: Long = 0,
    val averageKmh: Double = 0.0,
    val maxKmh: Double = 0.0,
    val idlePercent: Double = 0.0,
    val fuelLiters: Double? = null,
    val fuelEstimated: Boolean = false,
    val uploadedSeq: Int = -1,
    val synced: Boolean = false,
)

@Entity(
    tableName = "samples",
    primaryKeys = ["tripId", "seq"],
    foreignKeys = [
        ForeignKey(TripEntity::class, ["id"], ["tripId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class SampleEntity(
    val tripId: String,
    val seq: Int,
    val timeMs: Long,
    val lat: Double? = null,
    val lon: Double? = null,
    val accuracyM: Double? = null,
    val altitudeM: Double? = null,
    val gpsSpeedKmh: Double? = null,
    val obdSpeedKmh: Double? = null,
    val rpm: Double? = null,
    val coolantC: Double? = null,
    val loadPercent: Double? = null,
    val mafGs: Double? = null,
    val mapKpa: Double? = null,
    val fuelLph: Double? = null,
    val voltageV: Double? = null,
)

/** Un punto del percorso. */
data class Position(val lat: Double, val lon: Double)

@Entity(tableName = "faults", indices = [Index("observedAt")])
data class FaultEntity(
    @PrimaryKey val id: String,
    val code: String,
    val state: String,
    val observedAt: Long,
    val tripId: String?,
    val synced: Boolean = false,
)

@Entity(tableName = "fuel", indices = [Index("filledAt")])
data class FuelEntity(
    @PrimaryKey val id: String,
    val filledAt: Long,
    val liters: Double?,
    val priceEurL: Double?,
    val totalEur: Double?,
    val odometerKm: Int?,
    val fullTank: Boolean,
    val synced: Boolean = false,
    val deleted: Boolean = false,
)

@Entity(tableName = "zones")
data class ZoneEntity(
    @PrimaryKey val id: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val radiusM: Double,
)

/** Risultato di una scansione delle centraline: l'elenco è salvato come JSON, come lo riceve il server. */
@Entity(tableName = "diagnostic_scans", indices = [Index("startedAt")])
data class DiagnosticScanEntity(
    @PrimaryKey val id: String,
    val startedAt: Long,
    val finishedAt: Long,
    val voltageV: Double?,
    val ecusJson: String,
    val synced: Boolean = false,
)

/** Ogni tentativo di cancellazione resta registrato, riuscito o no. */
@Entity(tableName = "clear_events", indices = [Index("at")])
data class ClearEventEntity(
    @PrimaryKey val id: String,
    val at: Long,
    val ecuAddress: Int,
    val ecuName: String,
    val protocol: String?,
    val success: Boolean,
    val message: String,
    val beforeJson: String,
    val afterJson: String?,
    val synced: Boolean = false,
)

/** Esplorazione dei dati raggiungibili: rapida (tutte le centraline) o completa (una centralina). */
@Entity(tableName = "explorations", indices = [Index("startedAt")])
data class ExplorationEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val ecuAddress: Int?,
    val startedAt: Long,
    val finishedAt: Long?,
    val nextIdentifier: Int?,
    val voltageV: Double?,
    val message: String?,
    val synced: Boolean = false,
)

@Entity(tableName = "exploration_entries", primaryKeys = ["explorationId", "ecuAddress", "service", "identifier"])
data class ExplorationEntryEntity(
    val explorationId: String,
    val ecuAddress: Int,
    val service: Int,
    val identifier: Int,
    val raw: String,
    val decoded: String?,
    val synced: Boolean = false,
)

@Dao
interface TripDao {
    @Query("SELECT * FROM trips WHERE endedAt IS NOT NULL ORDER BY startedAt DESC")
    fun observeFinished(): Flow<List<TripEntity>>

    @Query("SELECT * FROM trips WHERE id = :id")
    fun observe(id: String): Flow<TripEntity?>

    @Query("SELECT * FROM trips WHERE id = :id")
    fun find(id: String): TripEntity?

    @Query("SELECT * FROM trips WHERE endedAt IS NULL")
    fun findOpen(): List<TripEntity>

    @Query("SELECT * FROM trips WHERE endedAt IS NOT NULL AND synced = 0 ORDER BY startedAt")
    fun findUnsynced(): List<TripEntity>

    @Query("SELECT COUNT(*) FROM trips WHERE endedAt IS NOT NULL AND synced = 0")
    fun observeUnsyncedCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM trips WHERE synced = 0")
    fun unsyncedCount(): Int

    @Insert
    fun insert(trip: TripEntity)

    @Upsert
    fun save(trip: TripEntity)

    @Query("UPDATE trips SET uploadedSeq = :seq WHERE id = :id")
    fun setUploadedSeq(id: String, seq: Int)

    @Query("UPDATE trips SET synced = 1 WHERE id = :id")
    fun markSynced(id: String)

    @Query("DELETE FROM trips")
    fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertSample(sample: SampleEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertTripIfMissing(trip: TripEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertSamples(samples: List<SampleEntity>)

    /** Viaggio e campioni insieme: un ripristino interrotto non lascia viaggi a metà. */
    @Transaction
    fun restoreTrip(trip: TripEntity, samples: List<SampleEntity>) {
        insertTripIfMissing(trip)
        insertSamples(samples)
    }

    @Query("SELECT COUNT(*) FROM trips")
    fun count(): Int

    @Query("SELECT * FROM samples WHERE tripId = :tripId ORDER BY seq")
    fun samples(tripId: String): List<SampleEntity>

    @Query("SELECT lat, lon FROM samples WHERE tripId = :tripId AND lat IS NOT NULL AND lon IS NOT NULL ORDER BY seq LIMIT 1")
    fun firstPosition(tripId: String): Position?

    @Query("SELECT lat, lon FROM samples WHERE tripId = :tripId AND lat IS NOT NULL AND lon IS NOT NULL ORDER BY seq DESC LIMIT 1")
    fun lastPosition(tripId: String): Position?

    @Query("SELECT * FROM samples WHERE tripId = :tripId AND seq > :afterSeq ORDER BY seq LIMIT :limit")
    fun samplesAfter(tripId: String, afterSeq: Int, limit: Int): List<SampleEntity>

    @Query("SELECT COALESCE(MAX(seq), -1) FROM samples WHERE tripId = :tripId")
    fun lastSeq(tripId: String): Int

    @Query("SELECT * FROM samples ORDER BY tripId, seq LIMIT :limit OFFSET :offset")
    fun samplesPage(limit: Int, offset: Int): List<SampleEntity>
}

@Dao
interface RecordsDao {
    @Query("SELECT * FROM faults ORDER BY observedAt DESC")
    fun observeFaults(): Flow<List<FaultEntity>>

    @Query("SELECT * FROM faults ORDER BY observedAt DESC")
    fun faults(): List<FaultEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertFault(fault: FaultEntity)

    @Query(
        "SELECT * FROM faults WHERE synced = 0 AND " +
            "(tripId IS NULL OR tripId IN (SELECT id FROM trips WHERE synced = 1))",
    )
    fun unsyncedFaults(): List<FaultEntity>

    @Query("UPDATE faults SET synced = 1 WHERE id = :id")
    fun markFaultSynced(id: String)

    @Query("SELECT * FROM fuel WHERE deleted = 0 ORDER BY filledAt DESC")
    fun observeFuel(): Flow<List<FuelEntity>>

    @Query("SELECT * FROM fuel WHERE deleted = 0 ORDER BY filledAt DESC")
    fun fuel(): List<FuelEntity>

    @Upsert
    fun saveFuel(entry: FuelEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertFuelIfMissing(entry: FuelEntity)

    @Query("UPDATE fuel SET deleted = 1, synced = 0 WHERE id = :id")
    fun markFuelDeleted(id: String)

    @Query("SELECT * FROM fuel WHERE synced = 0")
    fun unsyncedFuel(): List<FuelEntity>

    /** Se viene eliminato durante l'invio, l'eliminazione resta da inviare. */
    @Query("UPDATE fuel SET synced = 1 WHERE id = :id AND deleted = 0")
    fun markFuelSynced(id: String)

    @Query("DELETE FROM fuel WHERE id = :id")
    fun removeFuel(id: String)

    @Query("DELETE FROM fuel WHERE synced = 1 AND filledAt >= :since AND id NOT IN (:ids)")
    fun removeSyncedFuelExcept(ids: List<String>, since: Long)

    /**
     * Allinea i rifornimenti a quelli del server, dove si completano, correggono ed eliminano anche
     * dal sito. Quelli ancora da inviare non si toccano; [since] è il più vecchio che il server ha elencato.
     */
    @Transaction
    fun alignFuel(entries: List<FuelEntity>, since: Long) {
        val pending = unsyncedFuel().map { it.id }.toSet()
        removeSyncedFuelExcept(entries.map { it.id }, since)
        entries.filter { it.id !in pending }.forEach { saveFuel(it) }
    }

    @Query("SELECT * FROM zones ORDER BY name")
    fun observeZones(): Flow<List<ZoneEntity>>

    @Query("SELECT * FROM zones")
    fun zones(): List<ZoneEntity>

    @Upsert
    fun saveZone(zone: ZoneEntity)

    @Query("DELETE FROM zones WHERE id = :id")
    fun deleteZone(id: String)

    @Query("DELETE FROM faults")
    fun deleteFaults()

    @Query("DELETE FROM fuel")
    fun deleteFuel()

    @Transaction
    fun deleteDriveData() {
        deleteFaults()
        deleteFuel()
    }
}

@Dao
interface DiagnosticsDao {
    @Query("SELECT * FROM diagnostic_scans ORDER BY startedAt DESC LIMIT 1")
    fun observeLatestScan(): Flow<DiagnosticScanEntity?>

    @Query("SELECT * FROM diagnostic_scans ORDER BY startedAt DESC LIMIT 20")
    fun observeScans(): Flow<List<DiagnosticScanEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertScan(scan: DiagnosticScanEntity)

    @Query("SELECT * FROM diagnostic_scans WHERE synced = 0 ORDER BY startedAt")
    fun unsyncedScans(): List<DiagnosticScanEntity>

    @Query("UPDATE diagnostic_scans SET synced = 1 WHERE id = :id")
    fun markScanSynced(id: String)

    @Query("SELECT * FROM clear_events ORDER BY at DESC LIMIT 50")
    fun observeClears(): Flow<List<ClearEventEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertClear(event: ClearEventEntity)

    @Query("SELECT * FROM clear_events WHERE synced = 0 ORDER BY at")
    fun unsyncedClears(): List<ClearEventEntity>

    @Query("UPDATE clear_events SET synced = 1 WHERE id = :id")
    fun markClearSynced(id: String)
}

@Dao
interface ExplorationDao {
    @Query("SELECT * FROM explorations ORDER BY startedAt DESC LIMIT 30")
    fun observeExplorations(): Flow<List<ExplorationEntity>>

    @Query("SELECT * FROM explorations WHERE id = :id")
    fun find(id: String): ExplorationEntity?

    @Upsert
    fun save(exploration: ExplorationEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertEntries(entries: List<ExplorationEntryEntity>)

    @Query("SELECT * FROM exploration_entries WHERE explorationId = :id ORDER BY ecuAddress, service, identifier")
    fun entries(id: String): List<ExplorationEntryEntity>

    @Query("SELECT * FROM exploration_entries WHERE explorationId = :id ORDER BY ecuAddress, service, identifier")
    fun observeEntries(id: String): Flow<List<ExplorationEntryEntity>>

    @Query(
        "SELECT * FROM explorations WHERE synced = 0 OR id IN " +
            "(SELECT DISTINCT explorationId FROM exploration_entries WHERE synced = 0) ORDER BY startedAt",
    )
    fun needingSync(): List<ExplorationEntity>

    /** Solo se la riga è ancora quella inviata: un aggiornamento nel frattempo resta da inviare. */
    @Query(
        "UPDATE explorations SET synced = 1 WHERE id = :id AND synced = 0 AND finishedAt IS :finishedAt " +
            "AND nextIdentifier IS :nextIdentifier AND message IS :message",
    )
    fun markSynced(id: String, finishedAt: Long?, nextIdentifier: Int?, message: String?)

    @Query("SELECT * FROM exploration_entries WHERE explorationId = :id AND synced = 0 LIMIT :limit")
    fun unsyncedEntries(id: String, limit: Int): List<ExplorationEntryEntity>

    @Upsert
    fun saveEntries(entries: List<ExplorationEntryEntity>)
}

@Database(
    entities = [
        TripEntity::class, SampleEntity::class, FaultEntity::class, FuelEntity::class, ZoneEntity::class,
        DiagnosticScanEntity::class, ClearEventEntity::class, ExplorationEntity::class, ExplorationEntryEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class VDriveDatabase : RoomDatabase() {
    abstract fun trips(): TripDao
    abstract fun records(): RecordsDao
    abstract fun diagnostics(): DiagnosticsDao
    abstract fun explorations(): ExplorationDao

    companion object {
        @Volatile private var instance: VDriveDatabase? = null

        fun get(context: Context): VDriveDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, VDriveDatabase::class.java, "vdrive.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()
                .also { instance = it }
        }
    }
}

/** Versione 2: scansioni delle centraline e cancellazioni. Le tabelle esistenti non cambiano. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `diagnostic_scans` (`id` TEXT NOT NULL, `startedAt` INTEGER NOT NULL, " +
                "`finishedAt` INTEGER NOT NULL, `voltageV` REAL, `ecusJson` TEXT NOT NULL, " +
                "`synced` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_diagnostic_scans_startedAt` ON `diagnostic_scans` (`startedAt`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `clear_events` (`id` TEXT NOT NULL, `at` INTEGER NOT NULL, " +
                "`ecuAddress` INTEGER NOT NULL, `ecuName` TEXT NOT NULL, `protocol` TEXT, `success` INTEGER NOT NULL, " +
                "`message` TEXT NOT NULL, `beforeJson` TEXT NOT NULL, `afterJson` TEXT, " +
                "`synced` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_clear_events_at` ON `clear_events` (`at`)")
    }
}

/** Versione 3: esplorazioni dei dati raggiungibili via OBD. */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `explorations` (`id` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                "`ecuAddress` INTEGER, `startedAt` INTEGER NOT NULL, `finishedAt` INTEGER, `nextIdentifier` INTEGER, " +
                "`voltageV` REAL, `message` TEXT, `synced` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_explorations_startedAt` ON `explorations` (`startedAt`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `exploration_entries` (`explorationId` TEXT NOT NULL, " +
                "`ecuAddress` INTEGER NOT NULL, `service` INTEGER NOT NULL, `identifier` INTEGER NOT NULL, " +
                "`raw` TEXT NOT NULL, `decoded` TEXT, `synced` INTEGER NOT NULL, " +
                "PRIMARY KEY(`explorationId`, `ecuAddress`, `service`, `identifier`))",
        )
    }
}

/** Versione 4: dettagli dei rifornimenti facoltativi e prezzo al litro. SQLite richiede di ricreare la tabella. */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE `fuel_new` (`id` TEXT NOT NULL, `filledAt` INTEGER NOT NULL, `liters` REAL, " +
                "`priceEurL` REAL, `totalEur` REAL, `odometerKm` INTEGER, `fullTank` INTEGER NOT NULL, " +
                "`synced` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "INSERT INTO `fuel_new` SELECT `id`, `filledAt`, `liters`, " +
                "CASE WHEN `totalEur` > 0 AND `liters` > 0 THEN ROUND(`totalEur` / `liters`, 3) END, " +
                "`totalEur`, `odometerKm`, `fullTank`, `synced`, `deleted` FROM `fuel`",
        )
        db.execSQL("DROP TABLE `fuel`")
        db.execSQL("ALTER TABLE `fuel_new` RENAME TO `fuel`")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_fuel_filledAt` ON `fuel` (`filledAt`)")
    }
}
