package com.seoul.aiwelfare.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase

// ---------- Session log (persisted conversation turns) ----------

@Entity(tableName = "session_log")
data class SessionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val subjectId: String? = null,
    val role: String,           // "user" | "ai"
    val content: String,
    val ts: Long = System.currentTimeMillis()
)

@Dao
interface SessionLogDao {
    @Insert suspend fun insert(entity: SessionLogEntity)

    @Query("SELECT * FROM session_log WHERE sessionId = :sessionId ORDER BY ts ASC")
    suspend fun bySession(sessionId: String): List<SessionLogEntity>

    /** Recent turns for a subject across sessions — for local context window injection. */
    @Query("SELECT * FROM session_log WHERE subjectId = :subjectId ORDER BY ts DESC LIMIT :limit")
    suspend fun recentForSubject(subjectId: String, limit: Int): List<SessionLogEntity>

    @Query("DELETE FROM session_log WHERE ts < :olderThan")
    suspend fun prune(olderThan: Long)

    /** User-initiated clear of all local conversation history for one subject. */
    @Query("DELETE FROM session_log WHERE subjectId = :subjectId")
    suspend fun deleteForSubject(subjectId: String)

    @Query("DELETE FROM session_log")
    suspend fun deleteAll()
}

// ---------- Cached subject profile ----------

@Entity(tableName = "subject_cache")
data class SubjectCacheEntity(
    @PrimaryKey val subjectId: String,
    val name: String,
    val age: Int? = null,
    val gender: String? = null,
    val healthNotes: String? = null,
    val personalityNotes: String? = null,
    val emergencyContact: String? = null,
    @ColumnInfo(name = "cached_at") val cachedAt: Long = System.currentTimeMillis()
)

@Dao
interface SubjectCacheDao {
    @Query("SELECT * FROM subject_cache WHERE subjectId = :id LIMIT 1")
    suspend fun get(id: String): SubjectCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SubjectCacheEntity)
}

// ---------- Cached TTS audio files (hash-keyed so repeated sentences are not rewritten) ----------

@Entity(tableName = "tts_audio_cache")
data class TtsAudioCacheEntity(
    @PrimaryKey val hash: String,     // sha256 of (text or audioUrl)
    val localPath: String,
    val byteSize: Long,
    val lastUsed: Long = System.currentTimeMillis()
)

@Dao
interface TtsAudioCacheDao {
    @Query("SELECT * FROM tts_audio_cache WHERE hash = :h LIMIT 1")
    suspend fun get(h: String): TtsAudioCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: TtsAudioCacheEntity)

    @Query("UPDATE tts_audio_cache SET lastUsed = :ts WHERE hash = :h")
    suspend fun touch(h: String, ts: Long = System.currentTimeMillis())

    @Query("SELECT SUM(byteSize) FROM tts_audio_cache")
    suspend fun totalBytes(): Long?

    @Query("SELECT * FROM tts_audio_cache ORDER BY lastUsed ASC LIMIT :limit")
    suspend fun oldest(limit: Int): List<TtsAudioCacheEntity>

    @Query("DELETE FROM tts_audio_cache WHERE hash = :h")
    suspend fun delete(h: String)
}

// ---------- Legacy: backend filler cache (kept so old migrations succeed) ----------

@Entity(tableName = "filler_cache")
data class FillerEntity(
    @PrimaryKey val type: String,
    val text: String,
    val localPath: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Dao
interface FillerCacheDao {
    @Query("SELECT * FROM filler_cache") suspend fun all(): List<FillerEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(entity: FillerEntity)
    @Query("DELETE FROM filler_cache") suspend fun clear()
}

@Database(
    entities = [
        FillerEntity::class,
        SessionLogEntity::class,
        SubjectCacheEntity::class,
        TtsAudioCacheEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun fillerCacheDao(): FillerCacheDao
    abstract fun sessionLogDao(): SessionLogDao
    abstract fun subjectCacheDao(): SubjectCacheDao
    abstract fun ttsAudioCacheDao(): TtsAudioCacheDao
}
