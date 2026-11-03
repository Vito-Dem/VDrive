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
    val liters: Double,
    val totalEur: Double?,
    val odometerKm: Int,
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

    @Query("SELECT * FROM samples WHERE tripId = :tripId ORDER BY seq")
    fun samples(tripId: String): List<SampleEntity>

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

    @Query("SELECT * FROM fuel WHERE deleted = 0 ORDER BY odometerKm DESC")
    fun observeFuel(): Flow<List<FuelEntity>>

    @Query("SELECT * FROM fuel WHERE deleted = 0 ORDER BY odometerKm DESC")
    fun fuel(): List<FuelEntity>

    @Upsert
    fun saveFuel(entry: FuelEntity)

    @Query("UPDATE fuel SET deleted = 1, synced = 0 WHERE id = :id")
    fun markFuelDeleted(id: String)

    @Query("SELECT * FROM fuel WHERE synced = 0")
    fun unsyncedFuel(): List<FuelEntity>

    @Query("UPDATE fuel SET synced = 1 WHERE id = :id")
    fun markFuelSynced(id: String)

    @Query("DELETE FROM fuel WHERE id = :id")
    fun removeFuel(id: String)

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

@Database(
    entities = [TripEntity::class, SampleEntity::class, FaultEntity::class, FuelEntity::class, ZoneEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class VDriveDatabase : RoomDatabase() {
    abstract fun trips(): TripDao
    abstract fun records(): RecordsDao

    companion object {
        @Volatile private var instance: VDriveDatabase? = null

        fun get(context: Context): VDriveDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, VDriveDatabase::class.java, "vdrive.db")
                .build()
                .also { instance = it }
        }
    }
}
