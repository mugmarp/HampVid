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
        VideoCatalogEntity::class,
        OfflineVideoExtrasEntity::class,
        DislikedVideoEntity::class,
        PendingSyncMutationEntity::class
    ],
    version = 6,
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

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `offline_video_extras` (
                        `videoId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `channel` TEXT NOT NULL,
                        `channelId` TEXT NOT NULL,
                        `thumbnail` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `publishedAt` TEXT NOT NULL,
                        `views` TEXT NOT NULL,
                        `likes` TEXT NOT NULL,
                        `duration` TEXT,
                        `durationSeconds` INTEGER NOT NULL,
                        `commentsJson` TEXT NOT NULL,
                        `commentCount` INTEGER,
                        `commentsDisabled` INTEGER NOT NULL,
                        `captionsJson` TEXT NOT NULL,
                        `captionsLang` TEXT,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`videoId`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `dislikes` (
                        `videoId` TEXT NOT NULL,
                        `dislikedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`videoId`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pending_sync_mutations` (
                        `key` TEXT NOT NULL,
                        `type` TEXT NOT NULL,
                        `targetId` TEXT NOT NULL,
                        `secondaryId` TEXT,
                        `payload` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `channel` TEXT NOT NULL,
                        `thumbnail` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `attempts` INTEGER NOT NULL,
                        PRIMARY KEY(`key`)
                    )
                    """.trimIndent()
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
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6
                    )
                    .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                    .build()
                    .also { instance = it }
            }
    }
}
