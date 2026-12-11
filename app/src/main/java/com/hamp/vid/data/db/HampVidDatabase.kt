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
    version = 2,
    exportSchema = false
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

        @Volatile
        private var instance: HampVidDatabase? = null

        fun getInstance(context: Context): HampVidDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    HampVidDatabase::class.java,
                    "hampvid_local.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                    .build()
                    .also { instance = it }
            }
    }
}
