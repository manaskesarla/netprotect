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
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.netprotect.app.clips.ClipDao
import com.netprotect.app.clips.ClipRow
import com.netprotect.app.clips.WantRow

/** Step 7 added clips. The recordings already listed stay. */
private object AddClips : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `wants` (`eventId` TEXT NOT NULL, `fromMs` INTEGER NOT NULL, " +
                "`toMs` INTEGER, `part` INTEGER NOT NULL, PRIMARY KEY(`eventId`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `clips` (`clipId` TEXT NOT NULL, `eventId` TEXT NOT NULL, " +
                "`startedAtMs` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, `sizeBytes` INTEGER NOT NULL, " +
                "`thumbBytes` INTEGER NOT NULL, `status` TEXT NOT NULL, `attempts` INTEGER NOT NULL, " +
                "PRIMARY KEY(`clipId`))",
        )
    }
}

/** One finished 10-second file. */
@Entity(tableName = "segments")
data class Segment(
    @PrimaryKey val fileName: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    /** Never deleted to make room. Footage a clip still needs is kept too: see [SegmentDao]. */
    @ColumnInfo(name = "protected") val isProtected: Boolean = false,
)

@Dao
interface SegmentDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun put(segment: Segment)

    @Query("SELECT * FROM segments ORDER BY startedAtMs")
    fun all(): List<Segment>

    /** Skips footage that a clip is still waiting to be cut from. */
    @Query(
        "SELECT * FROM segments WHERE protected = 0 AND NOT EXISTS (SELECT 1 FROM wants WHERE " +
            "segments.endedAtMs > wants.fromMs AND (wants.toMs IS NULL OR segments.startedAtMs < wants.toMs)) " +
            "ORDER BY startedAtMs LIMIT 1",
    )
    fun oldestUnprotected(): Segment?

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM segments")
    fun totalBytes(): Long

    @Query("DELETE FROM segments WHERE fileName = :fileName")
    fun delete(fileName: String)
}

@Database(entities = [Segment::class, WantRow::class, ClipRow::class], version = 2, exportSchema = false)
abstract class RecordingDatabase : RoomDatabase() {
    abstract fun segments(): SegmentDao
    abstract fun clips(): ClipDao

    companion object {
        private var instance: RecordingDatabase? = null

        @Synchronized
        fun get(context: Context) = instance
            ?: Room.databaseBuilder(context.applicationContext, RecordingDatabase::class.java, "recordings.db")
                .addMigrations(AddClips)
                .build()
                .also { instance = it }
    }
}
