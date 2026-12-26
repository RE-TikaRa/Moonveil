package com.tikara.moonveil.core.config

import android.content.Context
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
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "config_documents")
data class ConfigDocumentEntity(
    @PrimaryKey val id: String,
    val schemaVersion: Int,
    val revision: Long,
    val name: String,
    val targetCore: String,
    val payloadJson: String,
    val updatedAt: Long,
)

@Entity(tableName = "config_revisions", primaryKeys = ["documentId", "revision"])
data class ConfigRevisionEntity(
    val documentId: String,
    val revision: Long,
    val payloadJson: String,
    val source: String,
    val createdAt: Long,
)

data class ConfigRevisionInfo(val revision: Long, val createdAt: Long)

@Entity(tableName = "raw_config_snapshots")
data class RawConfigSnapshotEntity(
    @PrimaryKey val id: String,
    val documentId: String,
    val coreType: String,
    val filePath: String,
    val sha256: String,
    val source: String,
    val createdAt: Long,
)

@Entity(tableName = "managed_resources")
data class ManagedResourceEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val name: String,
    val type: String,
    val url: String,
    val updateIntervalMinutes: Long,
    val headersJson: String,
    val localPath: String?,
    val etag: String?,
    val lastModified: String?,
    val version: String?,
    val sha256: String?,
    val lastSuccessAt: Long?,
    val lastFailure: String?,
    val updatedAt: Long,
)

@Entity(tableName = "managed_resource_revisions", primaryKeys = ["resourceId", "revision"])
data class ManagedResourceRevisionEntity(
    val resourceId: String,
    val revision: Long,
    val localPath: String?,
    val sha256: String?,
    val createdAt: Long,
    val error: String?,
)

@Dao
interface ConfigDocumentDao {
    @Query("SELECT * FROM config_documents ORDER BY updatedAt DESC")
    fun observeDocuments(): Flow<List<ConfigDocumentEntity>>

    @Query("SELECT * FROM config_documents WHERE id = :id LIMIT 1")
    suspend fun findDocument(id: String): ConfigDocumentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDocument(document: ConfigDocumentEntity)

    @Insert
    suspend fun insertRevision(revision: ConfigRevisionEntity)

    @Query("SELECT revision, createdAt FROM config_revisions WHERE documentId = :documentId ORDER BY revision DESC")
    fun observeRevisions(documentId: String): Flow<List<ConfigRevisionInfo>>

    @Query("DELETE FROM config_revisions WHERE documentId = :documentId")
    suspend fun deleteRevisions(documentId: String)

    @Query("DELETE FROM config_documents WHERE id = :id")
    suspend fun deleteDocument(id: String)

    @Insert
    suspend fun insertRawSnapshot(snapshot: RawConfigSnapshotEntity)

    @Query("SELECT * FROM raw_config_snapshots WHERE documentId = :documentId AND id = :id")
    suspend fun rawSnapshot(documentId: String, id: String): RawConfigSnapshotEntity?

    @Query("SELECT * FROM config_revisions WHERE documentId = :documentId AND revision = :revision")
    suspend fun findRevision(documentId: String, revision: Long): ConfigRevisionEntity?

    @Query("SELECT * FROM raw_config_snapshots WHERE documentId = :documentId ORDER BY createdAt DESC")
    fun observeRawSnapshots(documentId: String): Flow<List<RawConfigSnapshotEntity>>

    @Query("SELECT filePath FROM raw_config_snapshots WHERE documentId = :documentId")
    suspend fun snapshotPaths(documentId: String): List<String>

    @Query("DELETE FROM raw_config_snapshots WHERE documentId = :documentId")
    suspend fun deleteRawSnapshots(documentId: String)
}

@Dao
interface ManagedResourceDao {
    @Query("SELECT * FROM managed_resources ORDER BY updatedAt DESC")
    fun observeResources(): Flow<List<ManagedResourceEntity>>

    @Query("SELECT * FROM managed_resources WHERE id = :id LIMIT 1")
    suspend fun findResource(id: String): ManagedResourceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertResource(resource: ManagedResourceEntity)

    @Insert
    suspend fun insertRevision(revision: ManagedResourceRevisionEntity)

    @Query("SELECT * FROM managed_resource_revisions WHERE resourceId = :resourceId ORDER BY revision DESC")
    fun observeRevisions(resourceId: String): Flow<List<ManagedResourceRevisionEntity>>

    @Query("SELECT DISTINCT localPath FROM managed_resource_revisions WHERE resourceId = :id AND localPath IS NOT NULL")
    suspend fun revisionPaths(id: String): List<String>

    @Query("SELECT MAX(revision) FROM managed_resource_revisions WHERE resourceId = :resourceId")
    suspend fun latestRevision(resourceId: String): Long?

    @Query("DELETE FROM managed_resources WHERE id = :id")
    suspend fun deleteResource(id: String)

    @Query("DELETE FROM managed_resource_revisions WHERE resourceId = :id")
    suspend fun deleteRevisions(id: String)
}

@Entity(tableName = "pending_preferences")
data class PendingPreferences(@PrimaryKey val id: Int = 1, val payload: String)

@Dao
interface BackupDao {
    @Query("SELECT * FROM config_revisions ORDER BY documentId, revision")
    suspend fun revisions(): List<ConfigRevisionEntity>

    @Query("SELECT * FROM raw_config_snapshots")
    suspend fun snapshots(): List<RawConfigSnapshotEntity>

    @Query("SELECT * FROM managed_resources")
    suspend fun resources(): List<ManagedResourceEntity>

    @Query("SELECT * FROM managed_resource_revisions")
    suspend fun resourceRevisions(): List<ManagedResourceRevisionEntity>

    @Query("DELETE FROM config_documents")
    suspend fun clearDocuments()

    @Query("DELETE FROM config_revisions")
    suspend fun clearRevisions()

    @Query("DELETE FROM raw_config_snapshots")
    suspend fun clearSnapshots()

    @Query("DELETE FROM managed_resources")
    suspend fun clearResources()

    @Query("DELETE FROM managed_resource_revisions")
    suspend fun clearResourceRevisions()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun stagePreferences(value: PendingPreferences)

    @Query("SELECT * FROM pending_preferences WHERE id = 1")
    suspend fun pendingPreferences(): PendingPreferences?

    @Query("DELETE FROM pending_preferences")
    suspend fun finishRestore()
}

@Database(
    entities = [
        ConfigDocumentEntity::class,
        ConfigRevisionEntity::class,
        RawConfigSnapshotEntity::class,
        ManagedResourceEntity::class,
        ManagedResourceRevisionEntity::class,
        PendingPreferences::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class MoonveilDatabase : RoomDatabase() {
    abstract fun configDocumentDao(): ConfigDocumentDao

    abstract fun managedResourceDao(): ManagedResourceDao

    abstract fun backupDao(): BackupDao
}

object MoonveilDatabaseProvider {
    @Volatile
    private var instance: MoonveilDatabase? = null

    fun get(context: Context): MoonveilDatabase = instance ?: synchronized(this) {
        instance ?: open(context, "moonveil-config.db").also { instance = it }
    }

    internal fun open(context: Context, name: String): MoonveilDatabase =
        Room.databaseBuilder(context.applicationContext, MoonveilDatabase::class.java, name)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
            .build()

    private val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE pending_preferences (id INTEGER NOT NULL PRIMARY KEY, payload TEXT NOT NULL)")
        }
    }

    private val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS managed_resources (
                    id TEXT NOT NULL PRIMARY KEY,
                    kind TEXT NOT NULL,
                    name TEXT NOT NULL,
                    type TEXT NOT NULL,
                    url TEXT NOT NULL,
                    updateIntervalMinutes INTEGER NOT NULL,
                    headersJson TEXT NOT NULL,
                    localPath TEXT,
                    etag TEXT,
                    lastModified TEXT,
                    version TEXT,
                    sha256 TEXT,
                    lastSuccessAt INTEGER,
                    lastFailure TEXT,
                    updatedAt INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS raw_config_snapshots (
                    id TEXT NOT NULL PRIMARY KEY,
                    documentId TEXT NOT NULL,
                    coreType TEXT NOT NULL,
                    filePath TEXT NOT NULL,
                    sha256 TEXT NOT NULL,
                    source TEXT NOT NULL,
                    createdAt INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS managed_resource_revisions (
                    resourceId TEXT NOT NULL,
                    revision INTEGER NOT NULL,
                    localPath TEXT,
                    sha256 TEXT,
                    createdAt INTEGER NOT NULL,
                    error TEXT,
                    PRIMARY KEY(resourceId, revision)
                )
                """.trimIndent(),
            )
        }
    }

    private val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS raw_config_snapshots (
                    id TEXT NOT NULL PRIMARY KEY,
                    documentId TEXT NOT NULL,
                    coreType TEXT NOT NULL,
                    filePath TEXT NOT NULL,
                    sha256 TEXT NOT NULL,
                    source TEXT NOT NULL,
                    createdAt INTEGER NOT NULL
                )
                """.trimIndent(),
            )
        }
    }
}
