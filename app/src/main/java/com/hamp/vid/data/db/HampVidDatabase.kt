package com.hamp.vid.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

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
    version = 1,
    exportSchema = false
)
abstract class HampVidDatabase : RoomDatabase() {
    abstract fun hampVidDao(): HampVidDao

    companion object {
        @Volatile
        private var instance: HampVidDatabase? = null

        fun getInstance(context: Context): HampVidDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    HampVidDatabase::class.java,
                    "hampvid_local.db"
                )
                    .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                    .build()
                    .also { instance = it }
            }
    }
}
