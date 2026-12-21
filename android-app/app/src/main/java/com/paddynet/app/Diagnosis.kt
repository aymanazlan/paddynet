package com.paddynet.app

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.util.UUID

@Entity(tableName = "diagnoses")
data class Diagnosis(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val imagePath: String,
    val label: String,
    val confidence: Float,
    /** Comma-separated probabilities in PaddyClassifier.LABELS order. */
    val probabilities: String,
    val usedTta: Boolean,
    val inferenceMs: Long,
    val timestamp: Long = System.currentTimeMillis(),
    /** Only set when the user chose "Precise" for location in Profile. */
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** District and state, e.g. "Kuala Muda" and "Kedah". Set for "Area only" and "Precise". */
    val district: String? = null,
    val state: String? = null,
    /** Online sharing state: one of the SYNC_* values below. Scans stay on the phone either way. */
    @ColumnInfo(defaultValue = "0") val syncState: Int = SYNC_LOCAL,
    /** Random id used online, so an upload that is retried never makes a duplicate. */
    @ColumnInfo(defaultValue = "") val remoteId: String = UUID.randomUUID().toString(),
    /** The farmer's answer to "Was this result right?": FEEDBACK_CORRECT, FEEDBACK_WRONG or null (not answered). */
    val feedback: String? = null,
    /** When the answer is "wrong": the disease the farmer says it really is (a LABELS value), or null for "not sure". */
    val trueLabel: String? = null,
    val feedbackAt: Long? = null,
) {
    fun probabilityArray(): FloatArray =
        probabilities.split(",").map { it.toFloat() }.toFloatArray()

    companion object {
        const val SYNC_LOCAL = 0    // not shared (sharing was off)
        const val SYNC_PENDING = 1  // waiting for internet
        const val SYNC_SENT = 2
        const val SYNC_FAILED = 3   // the server refused it; "Send now" in Profile tries again

        const val FEEDBACK_CORRECT = "correct"
        const val FEEDBACK_WRONG = "wrong"
    }
}

// Kept outside the class so Room does not treat them as columns

/** "Kuala Muda, Kedah", or null when the scan has no place. */
val Diagnosis.areaName: String?
    get() = listOfNotNull(district, state).distinct().joinToString(", ").ifEmpty { null }

/** What the farmer chose when this scan was saved: "precise", "area" or "off". */
val Diagnosis.locationMode: String
    get() = when {
        latitude != null && longitude != null -> "precise"
        district != null -> "area"
        else -> "off"
    }

/** How many scans are in each sync state, for the Profile screen. */
data class SyncCount(val syncState: Int, val count: Int)

@Dao
interface DiagnosisDao {
    @Insert
    suspend fun insert(diagnosis: Diagnosis): Long

    @Query("SELECT * FROM diagnoses ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<Diagnosis>>

    @Query("SELECT * FROM diagnoses WHERE id = :id")
    suspend fun getById(id: Long): Diagnosis?

    @Query("SELECT * FROM diagnoses")
    suspend fun getAll(): List<Diagnosis>

    @Delete
    suspend fun delete(diagnosis: Diagnosis)

    @Query("DELETE FROM diagnoses")
    suspend fun deleteAll()

    @Query("SELECT * FROM diagnoses WHERE syncState = 1 ORDER BY timestamp LIMIT :limit")
    suspend fun pendingSync(limit: Int): List<Diagnosis>

    @Query("UPDATE diagnoses SET syncState = :state WHERE id IN (:ids)")
    suspend fun setSyncState(ids: List<Long>, state: Int)

    /** Moves every scan in [from] to [to], e.g. queue all unshared scans or retry failed ones. */
    @Query("UPDATE diagnoses SET syncState = :to WHERE syncState = :from")
    suspend fun moveSyncState(from: Int, to: Int)

    /**
     * Saves the farmer's answer. A scan that was already sent (or failed) goes back in the queue,
     * so the answer is sent too; a scan that is not shared stays on the phone only.
     */
    @Query(
        "UPDATE diagnoses SET feedback = :feedback, trueLabel = :trueLabel, feedbackAt = :at, " +
            "syncState = CASE WHEN syncState IN (2, 3) THEN 1 ELSE syncState END WHERE id = :id"
    )
    suspend fun setFeedback(id: Long, feedback: String?, trueLabel: String?, at: Long?)

    @Query("SELECT COUNT(*) FROM diagnoses WHERE syncState = 0")
    suspend fun countUnshared(): Int

    @Query("SELECT syncState, COUNT(*) AS count FROM diagnoses GROUP BY syncState")
    fun observeSyncCounts(): Flow<List<SyncCount>>
}

@Database(entities = [Diagnosis::class], version = 5, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun diagnosisDao(): DiagnosisDao

    companion object {
        /** v1 -> v2: optional scan location, existing history is kept. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE diagnoses ADD COLUMN latitude REAL")
                db.execSQL("ALTER TABLE diagnoses ADD COLUMN longitude REAL")
            }
        }

        /** v2 -> v3: online sharing state. Old scans count as not shared and get their own random id. */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE diagnoses ADD COLUMN syncState INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE diagnoses ADD COLUMN remoteId TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    "UPDATE diagnoses SET remoteId = lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-' " +
                        "|| hex(randomblob(2)) || '-' || hex(randomblob(2)) || '-' || hex(randomblob(6)))"
                )
            }
        }

        /** v3 -> v4: the farmer's "Was this result right?" answer. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE diagnoses ADD COLUMN feedback TEXT")
                db.execSQL("ALTER TABLE diagnoses ADD COLUMN trueLabel TEXT")
                db.execSQL("ALTER TABLE diagnoses ADD COLUMN feedbackAt INTEGER")
            }
        }

        /** v4 -> v5: district and state for the "Area only" location choice. */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE diagnoses ADD COLUMN district TEXT")
                db.execSQL("ALTER TABLE diagnoses ADD COLUMN state TEXT")
            }
        }

        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext, AppDatabase::class.java, "paddynet.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5).build().also { instance = it }
            }
    }
}
