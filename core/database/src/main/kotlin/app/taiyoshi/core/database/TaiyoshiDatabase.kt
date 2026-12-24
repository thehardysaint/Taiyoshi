package app.taiyoshi.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Taiyoshi's Room database. Version history:
 *  1 — repositories + cached index (last-known-good catalog).
 *
 * Migrations must be added here (never `fallbackToDestructiveMigration`)
 * once version > 1 ships.
 */
@Database(
    entities = [
        RepositoryEntity::class,
        CachedExtensionEntity::class,
        CachedSourceEntity::class,
    ],
    version = 1,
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

        private fun build(context: Context): TaiyoshiDatabase =
            Room.databaseBuilder(context, TaiyoshiDatabase::class.java, "taiyoshi.db")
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
