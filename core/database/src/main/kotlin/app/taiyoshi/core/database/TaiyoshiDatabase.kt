package app.taiyoshi.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Taiyoshi's Room database. Version history:
 *  1 — repositories + cached index (last-known-good catalog).
 *  2 — repository format/fingerprint columns + richer extension
 *      metadata (description, icon, download URL, extension lib,
 *      content warning) + source mirrors/messages.
 *  3 — persistent download queue + auditable update history.
 *
 * Migrations are mandatory (never `fallbackToDestructiveMigration`):
 * the cached index is last-known-good state that must survive upgrades.
 */
@Database(
    entities = [
        RepositoryEntity::class,
        CachedExtensionEntity::class,
        CachedSourceEntity::class,
        DownloadQueueEntity::class,
        UpdateHistoryEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class TaiyoshiDatabase : RoomDatabase() {
    abstract fun repositoryDao(): RepositoryDao
    abstract fun cachedExtensionDao(): CachedExtensionDao
    abstract fun downloadQueueDao(): DownloadQueueDao
    abstract fun updateHistoryDao(): UpdateHistoryDao

    companion object {
        @Volatile
        private var instance: TaiyoshiDatabase? = null

        fun get(context: Context): TaiyoshiDatabase =
            instance ?: synchronized(this) {
                instance ?: build(context.applicationContext).also { instance = it }
            }

        /**
         * v1 → v2: additive columns only. Existing last-known-good rows
         * are preserved untouched (nullable columns default to NULL).
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE repositories ADD COLUMN lastIndexFormat TEXT")
                db.execSQL("ALTER TABLE repositories ADD COLUMN signingKeyFingerprint TEXT")
                db.execSQL("ALTER TABLE cached_extensions ADD COLUMN description TEXT")
                db.execSQL("ALTER TABLE cached_extensions ADD COLUMN iconUrl TEXT")
                db.execSQL("ALTER TABLE cached_extensions ADD COLUMN apkUrl TEXT")
                db.execSQL("ALTER TABLE cached_extensions ADD COLUMN extensionLib TEXT")
                db.execSQL("ALTER TABLE cached_extensions ADD COLUMN contentWarning TEXT")
                db.execSQL("ALTER TABLE cached_extensions ADD COLUMN signingKeyFingerprint TEXT")
                db.execSQL("ALTER TABLE cached_sources ADD COLUMN mirrors TEXT")
                db.execSQL("ALTER TABLE cached_sources ADD COLUMN message TEXT")
            }
        }

        /** v2 → v3: new tables only; existing data untouched. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `download_queue` (" +
                        "`packageName` TEXT NOT NULL, " +
                        "`url` TEXT NOT NULL, " +
                        "`state` TEXT NOT NULL, " +
                        "`bytesDownloaded` INTEGER NOT NULL, " +
                        "`totalBytes` INTEGER NOT NULL, " +
                        "`attempts` INTEGER NOT NULL, " +
                        "`nextAttemptAt` INTEGER NOT NULL, " +
                        "`lastError` TEXT, " +
                        "`updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`packageName`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `update_history` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`packageName` TEXT NOT NULL, " +
                        "`kind` TEXT NOT NULL, " +
                        "`detail` TEXT NOT NULL, " +
                        "`at` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_update_history_at` " +
                        "ON `update_history` (`at`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_update_history_packageName` " +
                        "ON `update_history` (`packageName`)",
                )
            }
        }

        private fun build(context: Context): TaiyoshiDatabase =
            Room.databaseBuilder(context, TaiyoshiDatabase::class.java, "taiyoshi.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()

        /** Test hook: closes and drops the singleton. */
        fun resetForTesting() {
            synchronized(this) {
                instance?.close()
                instance = null
            }
        }
    }
}
