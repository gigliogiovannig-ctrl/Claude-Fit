package it.giglio.claudefit.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import it.giglio.claudefit.domain.HeartSample
import it.giglio.claudefit.protocol.Contact
import kotlinx.coroutines.flow.Flow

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

@Database(entities = [SessionEntity::class, SampleEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessions(): SessionDao
}
