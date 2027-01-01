package dev.nullsect0r.logbook.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface RefDao {
    @Query("SELECT * FROM vehicles ORDER BY sortOrder, name") fun vehicles(): Flow<List<Vehicle>>
    @Query("SELECT * FROM vehicles ORDER BY sortOrder, name") suspend fun vehicleList(): List<Vehicle>
    @Query("SELECT * FROM vehicles WHERE id = :id") suspend fun vehicle(id: String): Vehicle?
    @Query("SELECT * FROM categories ORDER BY sortOrder, name") fun categories(): Flow<List<Category>>
    @Query("SELECT * FROM categories ORDER BY sortOrder, name") suspend fun categoryList(): List<Category>
    @Query("DELETE FROM vehicles") suspend fun clearVehicles()
    @Query("DELETE FROM categories") suspend fun clearCategories()
    @Upsert suspend fun upsertVehicles(v: List<Vehicle>)
    @Upsert suspend fun upsertCategories(c: List<Category>)

    @Query("SELECT * FROM car_bindings") fun bindings(): Flow<List<CarBinding>>
    @Query("SELECT * FROM car_bindings") suspend fun bindingList(): List<CarBinding>
    @Query("SELECT * FROM car_bindings WHERE vehicleId = :vehicleId") suspend fun binding(vehicleId: String): CarBinding?
    @Query("SELECT * FROM car_bindings WHERE btAddress = :address COLLATE NOCASE") suspend fun bindingByAddress(address: String): CarBinding?
    @Query("SELECT * FROM car_bindings WHERE cdmAssociationId = :id") suspend fun bindingByAssociation(id: Int): CarBinding?
    @Upsert suspend fun upsertBinding(b: CarBinding)
    @Query("DELETE FROM car_bindings WHERE vehicleId = :vehicleId") suspend fun deleteBinding(vehicleId: String)

    @Insert suspend fun addSpan(s: CalibrationSpan)
    @Query("SELECT * FROM calibration_spans WHERE vehicleId = :vehicleId ORDER BY at DESC LIMIT 10") suspend fun spans(vehicleId: String): List<CalibrationSpan>
}

@Dao
interface TripDao {
    @Query("SELECT * FROM trips WHERE state != 'DONE' ORDER BY startedAt DESC LIMIT 1") suspend fun active(): Trip?
    @Query("SELECT * FROM trips WHERE clientId = :id") suspend fun trip(id: String): Trip?
    @Upsert suspend fun upsert(t: Trip)
    @Query("DELETE FROM trips WHERE clientId = :id") suspend fun delete(id: String)
    @Insert suspend fun addPoint(p: TrackPoint)
    @Query("SELECT * FROM track_points WHERE tripId = :tripId AND time <= :until ORDER BY time") suspend fun points(tripId: String, until: Long = Long.MAX_VALUE): List<TrackPoint>
    @Query("DELETE FROM track_points WHERE tripId = :tripId") suspend fun deletePoints(tripId: String)
    @Query("DELETE FROM track_points WHERE time < :before") suspend fun prunePoints(before: Long)
}

@Dao
interface EntryDao {
    @Query("SELECT * FROM entries WHERE vehicleId = :vehicleId AND deletedAt IS NULL ORDER BY occurredOn DESC, COALESCE(readingTicks, 0) DESC, COALESCE(endedAt, '') DESC LIMIT 500")
    fun log(vehicleId: String): Flow<List<Entry>>
    @Query("SELECT * FROM entries WHERE clientId = :id") suspend fun entry(id: String): Entry?
    @Query("SELECT * FROM entries WHERE clientId = :id") fun watch(id: String): Flow<Entry?>
    @Upsert suspend fun upsert(e: Entry)
    @Upsert suspend fun upsertAll(e: List<Entry>)
    @Query("SELECT MAX(readingTicks) FROM entries WHERE vehicleId = :vehicleId AND deletedAt IS NULL AND odometerReset = 0") suspend fun maxReading(vehicleId: String): Long?
    /** The last reading that isn't an estimate: the base for proportional correction. */
    @Query("SELECT * FROM entries WHERE vehicleId = :vehicleId AND deletedAt IS NULL AND readingTicks IS NOT NULL AND readingEstimated = 0 AND readingTicks < :below ORDER BY readingTicks DESC LIMIT 1")
    suspend fun lastTrueBelow(vehicleId: String, below: Long): Entry?
    @Query("SELECT * FROM entries WHERE vehicleId = :vehicleId AND deletedAt IS NULL AND readingEstimated = 1 AND readingTicks IS NOT NULL AND readingTicks > :above ORDER BY readingTicks")
    suspend fun estimatedAbove(vehicleId: String, above: Long): List<Entry>

    @Insert suspend fun enqueue(o: Outbox)
    @Query("SELECT * FROM outbox ORDER BY id") suspend fun outbox(): List<Outbox>
    @Query("SELECT COUNT(*) FROM outbox") fun outboxCount(): Flow<Int>
    @Query("DELETE FROM outbox WHERE id = :id") suspend fun done(id: Long)
    @Query("UPDATE outbox SET attempts = attempts + 1 WHERE id = :id") suspend fun attempted(id: Long)
    @Query("DELETE FROM outbox") suspend fun clearOutbox()
    @Query("DELETE FROM entries") suspend fun clearEntries()
}

@Dao
interface PlaceDao {
    @Query("SELECT * FROM places WHERE deletedAt IS NULL ORDER BY name COLLATE NOCASE") fun live(): Flow<List<Place>>
    @Query("SELECT * FROM places WHERE deletedAt IS NULL ORDER BY name COLLATE NOCASE") suspend fun liveList(): List<Place>
    @Query("SELECT * FROM places WHERE id = :id") suspend fun place(id: String): Place?
    @Query("SELECT * FROM places WHERE id = :id") fun watch(id: String): Flow<Place?>
    @Upsert suspend fun upsert(p: Place)
    /** Trips whose text is still ours to re-match: not hand-edited and not yet on the server. */
    @Query("SELECT * FROM entries WHERE deletedAt IS NULL AND handEdited = 0 AND (dirty = 1 OR serverId IS NULL) AND (startLat IS NOT NULL OR endLat IS NOT NULL)")
    suspend fun rematchable(): List<Entry>
    @Query("DELETE FROM places") suspend fun clear()
}

class Converters {
    @TypeConverter fun runState(s: String): TripRunState = TripRunState.valueOf(s)
    @TypeConverter fun runState(s: TripRunState): String = s.name
}

@Database(
    entities = [Vehicle::class, Category::class, CarBinding::class, Trip::class, TrackPoint::class, Entry::class, Outbox::class, CalibrationSpan::class, Place::class],
    // 2: saved places (PLAN §8b).
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class LogbookDb : RoomDatabase() {
    abstract fun refs(): RefDao
    abstract fun trips(): TripDao
    abstract fun entries(): EntryDao
    abstract fun places(): PlaceDao

    companion object {
        fun open(ctx: Context) = Room.databaseBuilder(ctx, LogbookDb::class.java, "logbook.db").build()
    }
}
