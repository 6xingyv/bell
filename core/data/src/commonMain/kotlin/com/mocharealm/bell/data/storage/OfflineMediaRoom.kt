// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import androidx.room.ConstructedBy
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.Transaction
import androidx.room.Upsert

/** Store supported offline documents only; never persist untyped authenticated responses. */
@Entity(tableName = "offline_document", primaryKeys = ["account", "kind", "item"])
internal data class OfflineDocumentRow(
    val account: String,
    val kind: String,
    val item: String,
    val document: String,
)

@Entity(tableName = "offline_account", indices = [Index(value = ["folder"], unique = true)])
internal data class OfflineAccountRow(@PrimaryKey val account: String, val folder: String)

@Entity(tableName = "offline_import_cleanup", primaryKeys = ["account", "relativePath"])
internal data class OfflineImportCleanupRow(
    val account: String,
    val relativePath: String,
    val sha256: String,
    val storedSha256: String,
    val modified: Long,
    val kind: String,
    val item: String,
    val verified: Boolean = false,
)

@Entity(
    tableName = "offline_legacy_purge",
    indices = [Index(value = ["quarantineFolder"], unique = true)],
)
internal data class OfflineLegacyPurgeRow(
    @PrimaryKey val legacyFolder: String,
    val quarantineFolder: String,
    val identity: String,
    val fingerprint: String,
    val completed: Boolean = false,
)

@Dao
internal abstract class OfflineMediaDao {
    @Query("SELECT * FROM offline_account WHERE account = :account")
    abstract suspend fun account(account: String): OfflineAccountRow?

    @Query("SELECT COUNT(*) FROM offline_account WHERE folder = :folder")
    abstract suspend fun folderReferences(folder: String): Int

    @Query("SELECT document FROM offline_document WHERE account = :account AND kind = :kind AND item = :item")
    abstract suspend fun read(account: String, kind: String, item: String): String?

    @Query("DELETE FROM offline_document WHERE account = :account AND kind = :kind AND item = :item")
    abstract suspend fun delete(account: String, kind: String, item: String)

    @Upsert abstract suspend fun put(row: OfflineDocumentRow)
    @Upsert abstract suspend fun upsertDocuments(rows: List<OfflineDocumentRow>)

    @Query("DELETE FROM offline_document WHERE account = :account AND item = :item AND kind IN ('analysis', 'analysisRefresh')")
    abstract suspend fun removeAnalysis(account: String, item: String)
    @Insert abstract suspend fun putDocuments(rows: List<OfflineDocumentRow>)
    @Insert abstract suspend fun putAccount(row: OfflineAccountRow)
    @Insert abstract suspend fun putCleanup(rows: List<OfflineImportCleanupRow>)

    @Query("SELECT * FROM offline_import_cleanup WHERE account = :account")
    abstract suspend fun pendingCleanup(account: String): List<OfflineImportCleanupRow>

    @Upsert abstract suspend fun putCleanup(row: OfflineImportCleanupRow)

    @Query("DELETE FROM offline_import_cleanup WHERE account = :account AND relativePath = :relativePath AND sha256 = :sha256")
    abstract suspend fun finishCleanup(account: String, relativePath: String, sha256: String)

    @Query("SELECT * FROM offline_legacy_purge WHERE legacyFolder = :folder")
    abstract suspend fun purge(folder: String): OfflineLegacyPurgeRow?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun putPurge(row: OfflineLegacyPurgeRow)

    @Query("UPDATE offline_legacy_purge SET completed = 1 WHERE legacyFolder = :folder AND identity = :identity")
    abstract suspend fun finishPurge(folder: String, identity: String)

    @Transaction
    open suspend fun initialize(
        row: OfflineAccountRow,
        documents: List<OfflineDocumentRow>,
        cleanup: List<OfflineImportCleanupRow>,
    ): OfflineAccountRow {
        account(row.account)?.let { return it }
        check(purge(row.folder) == null) { "Legacy media directory is already reserved for cleanup" }
        putAccount(row)
        putDocuments(documents)
        putCleanup(cleanup)
        return row
    }

    @Transaction
    open suspend fun authorizePurge(proposed: OfflineLegacyPurgeRow): OfflineLegacyPurgeRow? {
        if (folderReferences(proposed.legacyFolder) != 0) return null
        purge(proposed.legacyFolder)?.let { return it }
        putPurge(proposed)
        return purge(proposed.legacyFolder)
    }
}

@Database(
    entities = [OfflineDocumentRow::class, OfflineAccountRow::class, OfflineImportCleanupRow::class, OfflineLegacyPurgeRow::class],
    version = 1,
    exportSchema = true,
)
@ConstructedBy(OfflineMediaRoomConstructor::class)
abstract class OfflineMediaRoom : RoomDatabase() {
    internal abstract fun media(): OfflineMediaDao
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
internal expect object OfflineMediaRoomConstructor : RoomDatabaseConstructor<OfflineMediaRoom> {
    override fun initialize(): OfflineMediaRoom
}

internal expect fun defaultOfflineMediaRoom(path: String): OfflineMediaRoom
