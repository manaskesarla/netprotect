package com.netprotect.app.clips

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/** A person event whose footage isn't all cut yet. Recordings it needs are kept. */
@Entity(tableName = "wants")
data class WantRow(@PrimaryKey val eventId: String, val fromMs: Long, val toMs: Long?, val part: Int)

/** A clip on this phone and how far its upload has got. */
@Entity(tableName = "clips")
data class ClipRow(
    @PrimaryKey val clipId: String,
    val eventId: String,
    val startedAtMs: Long,
    val durationMs: Long,
    val sizeBytes: Long,
    val thumbBytes: Long,
    /** waiting, uploading, uploaded, failed, or gone once the owner deleted it. */
    val status: String = "waiting",
    val attempts: Int = 0,
)

@Dao
interface ClipDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun start(want: WantRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun put(want: WantRow)

    @Query("UPDATE wants SET toMs = :toMs WHERE eventId = :eventId")
    fun end(eventId: String, toMs: Long)

    @Query("SELECT * FROM wants ORDER BY fromMs")
    fun wants(): List<WantRow>

    @Query("DELETE FROM wants WHERE eventId = :eventId")
    fun done(eventId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun add(clip: ClipRow)

    @Query("SELECT * FROM clips WHERE clipId = :clipId")
    fun clip(clipId: String): ClipRow?

    @Query("SELECT * FROM clips ORDER BY startedAtMs")
    fun clips(): List<ClipRow>

    @Query("SELECT COUNT(*) FROM clips WHERE status IN ('waiting', 'uploading')")
    fun waitingCount(): kotlinx.coroutines.flow.Flow<Int>

    @Query("UPDATE clips SET status = :status WHERE clipId = :clipId")
    fun setStatus(clipId: String, status: String)

    @Query("UPDATE clips SET attempts = attempts + 1 WHERE clipId = :clipId")
    fun tried(clipId: String)

    @Query("DELETE FROM clips WHERE clipId = :clipId")
    fun delete(clipId: String)
}
