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
 *
 * Migrations are mandatory (never `fallbackToDestructiveMigration`):
 * the cached index is last-known-good state that must survive upgrades.
 */
@Database(
    entities = [
        RepositoryEntity::class,
        CachedExtensionEntity::class,
        CachedSourceEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class TaiyoshiDatabase : RoomDatabase() {
    abstract fun repositoryDao(): RepositoryDao
    abstract fun cachedExtensionDao(): CachedExtensionDao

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

        private fun build(context: Context): TaiyoshiDatabase =
            Room.databaseBuilder(context, TaiyoshiDatabase::class.java, "taiyoshi.db")
                .addMigrations(MIGRATION_1_2)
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
