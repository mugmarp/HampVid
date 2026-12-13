package com.hamp.vid.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        HistoryEntity::class,
        LikedVideoEntity::class,
        SavedVideoEntity::class,
        PlaylistEntity::class,
        PlaylistItemEntity::class,
        SubscriptionEntity::class,
        VideoCatalogEntity::class
    ],
    version = 3,
    exportSchema = true
)
abstract class HampVidDatabase : RoomDatabase() {
    abstract fun hampVidDao(): HampVidDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE playlists ADD COLUMN source TEXT NOT NULL DEFAULT 'local'")
                db.execSQL("ALTER TABLE playlists ADD COLUMN remoteId TEXT")
                db.execSQL("ALTER TABLE playlists ADD COLUMN syncedAt INTEGER")
                db.execSQL("ALTER TABLE playlist_items ADD COLUMN remoteItemId TEXT")
                db.execSQL("ALTER TABLE subscriptions ADD COLUMN source TEXT NOT NULL DEFAULT 'local'")
                db.execSQL("ALTER TABLE subscriptions ADD COLUMN remoteSubscriptionId TEXT")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE subscriptions ADD COLUMN isLocal INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE subscriptions ADD COLUMN isRemote INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "UPDATE subscriptions SET isLocal = CASE WHEN source = 'local' THEN 1 ELSE 0 END, isRemote = CASE WHEN source = 'youtube' THEN 1 ELSE 0 END"
                )
            }
        }

        @Volatile
        private var instance: HampVidDatabase? = null

        fun getInstance(context: Context): HampVidDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    HampVidDatabase::class.java,
                    "hampvid_local.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                    .build()
                    .also { instance = it }
            }
    }
}
