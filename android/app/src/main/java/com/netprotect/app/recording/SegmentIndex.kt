package com.netprotect.app.recording

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase

/** One finished 10-second file. */
@Entity(tableName = "segments")
data class Segment(
    @PrimaryKey val fileName: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    /** Kept while a clip is being made from it (step 7). */
    @ColumnInfo(name = "protected") val isProtected: Boolean = false,
)

@Dao
interface SegmentDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun put(segment: Segment)

    @Query("SELECT * FROM segments ORDER BY startedAtMs")
    fun all(): List<Segment>

    @Query("SELECT * FROM segments WHERE protected = 0 ORDER BY startedAtMs LIMIT 1")
    fun oldestUnprotected(): Segment?

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM segments")
    fun totalBytes(): Long

    @Query("DELETE FROM segments WHERE fileName = :fileName")
    fun delete(fileName: String)
}

@Database(entities = [Segment::class], version = 1, exportSchema = false)
abstract class RecordingDatabase : RoomDatabase() {
    abstract fun segments(): SegmentDao

    companion object {
        private var instance: RecordingDatabase? = null

        @Synchronized
        fun get(context: Context) = instance
            ?: Room.databaseBuilder(context.applicationContext, RecordingDatabase::class.java, "recordings.db")
                .build()
                .also { instance = it }
    }
}
