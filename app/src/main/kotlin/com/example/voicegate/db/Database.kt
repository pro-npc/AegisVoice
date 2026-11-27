package com.example.voicegate.db

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "speakers")
data class SpeakerEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "is_owner") val isOwner: Boolean,
    @ColumnInfo(name = "priority") val priority: Int = 1,
    @ColumnInfo(name = "can_unlock") val canUnlock: Boolean = true,
    @ColumnInfo(name = "can_open_apps") val canOpenApps: Boolean = true,
    @ColumnInfo(name = "can_call") val canCall: Boolean = true,
    @ColumnInfo(name = "can_control_device") val canControlDevice: Boolean = true,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "embeddings",
    indices = [Index(value = ["speaker_id"])],
    foreignKeys = [ForeignKey(
        entity = SpeakerEntity::class,
        parentColumns = ["id"],
        childColumns = ["speaker_id"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class EmbeddingEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    @ColumnInfo(name = "speaker_id") val speakerId: Int,
    @ColumnInfo(name = "vector", typeAffinity = ColumnInfo.BLOB) val vector: ByteArray,
    @ColumnInfo(name = "source_label") val sourceLabel: String = "enroll",
    @ColumnInfo(name = "speech_seconds") val speechSeconds: Float = 3.0f,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "profile_centroids")
data class CentroidEntity(
    @PrimaryKey @ColumnInfo(name = "speaker_id") val speakerId: Int,
    @ColumnInfo(name = "centroid", typeAffinity = ColumnInfo.BLOB) val centroid: ByteArray,
    @ColumnInfo(name = "frozen_centroid", typeAffinity = ColumnInfo.BLOB) val frozenCentroid: ByteArray = centroid,
    @ColumnInfo(name = "n_embeddings") val nEmbeddings: Int,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "command_aliases")
data class CommandAliasEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    @ColumnInfo(name = "trigger_phrase") val triggerPhrase: String,
    @ColumnInfo(name = "action_type") val actionType: String,
    @ColumnInfo(name = "action_payload") val actionPayload: String = "",
    @ColumnInfo(name = "enabled") val enabled: Boolean = true
)

@Entity(tableName = "audit_logs")
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    @ColumnInfo(name = "timestamp") val timestamp: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "wake_phrase") val wakePhrase: String,
    @ColumnInfo(name = "transcript") val transcript: String,
    @ColumnInfo(name = "speaker") val speaker: String,
    @ColumnInfo(name = "decision") val decision: String,
    @ColumnInfo(name = "score") val score: Float,
    @ColumnInfo(name = "action_executed") val actionExecuted: String,
    @ColumnInfo(name = "latency_ms") val latencyMs: Long
)

@Dao
interface SpeakerDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(speaker: SpeakerEntity): Long

    @Query("SELECT * FROM speakers ORDER BY priority ASC, id ASC")
    suspend fun getAll(): List<SpeakerEntity>

    @Query("SELECT * FROM speakers ORDER BY priority ASC, id ASC")
    fun observeAll(): Flow<List<SpeakerEntity>>

    @Query("SELECT * FROM speakers WHERE name = :name LIMIT 1")
    suspend fun getByName(name: String): SpeakerEntity?

    @Query("DELETE FROM speakers WHERE name = :name")
    suspend fun deleteByName(name: String)

    @Query("UPDATE speakers SET is_owner = :isOwner WHERE id = :speakerId")
    suspend fun updateOwner(speakerId: Int, isOwner: Boolean)

    @Query("UPDATE speakers SET priority = :priority WHERE id = :speakerId")
    suspend fun updatePriority(speakerId: Int, priority: Int)

    @Query("UPDATE speakers SET can_unlock = :canUnlock, can_open_apps = :canOpenApps, can_call = :canCall, can_control_device = :canControlDevice WHERE id = :speakerId")
    suspend fun updatePermissions(
        speakerId: Int,
        canUnlock: Boolean,
        canOpenApps: Boolean,
        canCall: Boolean,
        canControlDevice: Boolean
    )

    @Query("SELECT COALESCE(MAX(priority), 0) FROM speakers")
    suspend fun getMaxPriority(): Int

    @Query("SELECT COUNT(*) FROM speakers")
    suspend fun count(): Int
}

@Dao
interface EmbeddingDao {
    @Insert
    suspend fun insert(embedding: EmbeddingEntity): Long

    @Query("SELECT * FROM embeddings WHERE speaker_id = :speakerId")
    suspend fun getBySpeaker(speakerId: Int): List<EmbeddingEntity>

    @Query("SELECT COUNT(*) FROM embeddings WHERE speaker_id = :speakerId")
    suspend fun countBySpeaker(speakerId: Int): Int
}

@Dao
interface CentroidDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(centroid: CentroidEntity)

    @Query("SELECT * FROM profile_centroids")
    suspend fun getAll(): List<CentroidEntity>

    @Query("SELECT * FROM profile_centroids")
    fun observeAll(): Flow<List<CentroidEntity>>

    @Query("SELECT * FROM profile_centroids WHERE speaker_id = :speakerId")
    suspend fun getBySpeaker(speakerId: Int): CentroidEntity?
}

@Dao
interface CommandAliasDao {
    @Query("SELECT * FROM command_aliases ORDER BY id DESC")
    fun observeAll(): Flow<List<CommandAliasEntity>>

    @Query("SELECT * FROM command_aliases WHERE enabled = 1")
    suspend fun getEnabled(): List<CommandAliasEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(alias: CommandAliasEntity): Long

    @Query("UPDATE command_aliases SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Int, enabled: Boolean)

    @Query("DELETE FROM command_aliases WHERE id = :id")
    suspend fun delete(id: Int)
}

@Dao
interface AuditLogDao {
    @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC LIMIT 50")
    fun observeRecent(): Flow<List<AuditLogEntity>>

    @Insert
    suspend fun insert(log: AuditLogEntity)

    @Query("DELETE FROM audit_logs")
    suspend fun clear()
}

@Database(
    entities = [
        SpeakerEntity::class,
        EmbeddingEntity::class,
        CentroidEntity::class,
        CommandAliasEntity::class,
        AuditLogEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class VoiceGateDatabase : RoomDatabase() {
    abstract fun speakerDao(): SpeakerDao
    abstract fun embeddingDao(): EmbeddingDao
    abstract fun centroidDao(): CentroidDao
    abstract fun commandAliasDao(): CommandAliasDao
    abstract fun auditLogDao(): AuditLogDao

    companion object {
        @Volatile
        private var INSTANCE: VoiceGateDatabase? = null

        fun getInstance(context: Context): VoiceGateDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    VoiceGateDatabase::class.java,
                    "voicegate.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
