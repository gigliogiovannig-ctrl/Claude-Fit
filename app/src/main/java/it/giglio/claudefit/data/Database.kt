package it.giglio.claudefit.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import it.giglio.claudefit.domain.DaySummary
import it.giglio.claudefit.domain.HealthKind
import it.giglio.claudefit.domain.HeartSample
import it.giglio.claudefit.domain.Measurement
import it.giglio.claudefit.domain.SleepNight
import it.giglio.claudefit.domain.SleepStage
import it.giglio.claudefit.protocol.SleepRecord
import it.giglio.claudefit.protocol.Contact
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.time.ZoneId

/** [endedAt] è null finché la sessione è in corso o se il processo è stato interrotto. */
@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    val endedAt: Long? = null,
    val minBpm: Int? = null,
    val avgBpm: Int? = null,
    val maxBpm: Int? = null,
)

@Entity(
    tableName = "samples",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("sessionId")],
)
data class SampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val timeMillis: Long,
    val bpm: Int,
    val contact: Contact,
) {
    fun toDomain() = HeartSample(timeMillis, bpm, contact)
}

@Dao
interface SessionDao {
    @Insert
    suspend fun insertSession(session: SessionEntity): Long

    @Insert
    suspend fun insertSample(sample: SampleEntity)

    @Query("UPDATE sessions SET endedAt = :endedAt, minBpm = :min, avgBpm = :avg, maxBpm = :max WHERE id = :id")
    suspend fun finish(id: Long, endedAt: Long, min: Int?, avg: Int?, max: Int?)

    @Query("SELECT * FROM sessions WHERE endedAt IS NOT NULL ORDER BY startedAt DESC")
    fun observeFinished(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM sessions WHERE endedAt IS NULL")
    suspend fun unfinished(): List<SessionEntity>

    @Query("SELECT * FROM samples WHERE sessionId = :id ORDER BY timeMillis, id")
    suspend fun samples(id: Long): List<SampleEntity>

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun delete(id: Long)
}

/** Misura letta dallo storico dell'orologio. [day] è la data locale come giorni dal 1970. */
@Entity(tableName = "measurements", primaryKeys = ["kind", "timeMillis"], indices = [Index("kind", "day")])
data class MeasurementEntity(val kind: HealthKind, val timeMillis: Long, val day: Long, val value: Int) {
    fun toDomain() = Measurement(kind, timeMillis, LocalDate.ofEpochDay(day), value)

    companion object {
        fun of(m: Measurement) = MeasurementEntity(m.kind, m.timeMillis, m.date.toEpochDay(), m.value)
    }
}

data class DayRow(val day: Long, val min: Int, val average: Double, val max: Int, val count: Int) {
    fun toDomain() = DaySummary(LocalDate.ofEpochDay(day), min, Math.round(average).toInt(), max, count)
}

@Dao
interface MeasurementDao {
    /** Rileggere gli stessi intervalli aggiorna i valori senza creare doppioni. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(values: List<MeasurementEntity>)

    /** Misure con lo stesso valore entro [range] millisecondi da [time], esclusa quella esattamente a [time]. */
    @Query(
        "SELECT COUNT(*) FROM measurements WHERE kind = :kind AND value = :value " +
            "AND timeMillis BETWEEN :time - :range AND :time + :range AND timeMillis != :time",
    )
    suspend fun countNear(kind: HealthKind, value: Int, time: Long, range: Long): Int

    @Query(
        "SELECT day, MIN(value) AS min, AVG(value) AS average, MAX(value) AS max, COUNT(*) AS count " +
            "FROM measurements WHERE kind = :kind GROUP BY day ORDER BY day DESC",
    )
    fun observeDays(kind: HealthKind): Flow<List<DayRow>>

    @Query("SELECT * FROM measurements WHERE kind = :kind AND day = :day ORDER BY timeMillis")
    fun observeDay(kind: HealthKind, day: Long): Flow<List<MeasurementEntity>>
}

/** Inizio di una fase di sonno. [night] è il giorno del risveglio, come giorni dal 1970. */
@Entity(tableName = "sleep_stages", primaryKeys = ["night", "startMillis"])
data class SleepStageEntity(val night: Long, val startMillis: Long, val stage: SleepStage)

fun List<SleepStageEntity>.toNights(): List<SleepNight> = groupBy { it.night }
    .mapNotNull { (night, rows) -> SleepNight.of(LocalDate.ofEpochDay(night), rows.map { it.startMillis to it.stage }) }
    .sortedByDescending { it.date }

@Dao
interface SleepDao {
    @Query("SELECT * FROM sleep_stages ORDER BY night DESC, startMillis")
    fun observeAll(): Flow<List<SleepStageEntity>>

    @Query("DELETE FROM sleep_stages WHERE night = :night")
    suspend fun deleteNight(night: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(stages: List<SleepStageEntity>)

    /** L'orologio può ricalcolare una notte: la lettura nuova sostituisce tutta quella vecchia. */
    @Transaction
    suspend fun replace(night: LocalDate, records: List<SleepRecord>) {
        deleteNight(night.toEpochDay())
        val zone = ZoneId.systemDefault()
        insert(records.map { SleepStageEntity(night.toEpochDay(), it.time.atZone(zone).toInstant().toEpochMilli(), it.stage) })
    }
}

@Database(
    entities = [SessionEntity::class, SampleEntity::class, MeasurementEntity::class, SleepStageEntity::class],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessions(): SessionDao
    abstract fun measurements(): MeasurementDao
    abstract fun sleep(): SleepDao

    companion object {
        /** Aggiunge le misure: le sessioni salvate restano intatte. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `measurements` (`kind` TEXT NOT NULL, `timeMillis` INTEGER NOT NULL, " +
                        "`day` INTEGER NOT NULL, `value` INTEGER NOT NULL, PRIMARY KEY(`kind`, `timeMillis`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_measurements_kind_day` ON `measurements` (`kind`, `day`)")
            }
        }

        /** Aggiunge le fasi del sonno. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) = db.execSQL(
                "CREATE TABLE IF NOT EXISTS `sleep_stages` (`night` INTEGER NOT NULL, `startMillis` INTEGER NOT NULL, " +
                    "`stage` TEXT NOT NULL, PRIMARY KEY(`night`, `startMillis`))",
            )
        }
    }
}
