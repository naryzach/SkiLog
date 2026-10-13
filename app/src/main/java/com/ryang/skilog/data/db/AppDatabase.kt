package com.ryang.skilog.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        SessionEntity::class,
        SegmentEntity::class,
        TrackBlobEntity::class,
        LivePointEntity::class,
        UserMountainEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao
    abstract fun segmentDao(): SegmentDao
    abstract fun trackDao(): TrackDao
    abstract fun mountainDao(): MountainDao

    companion object {
        const val FILE_NAME = "skilog.db"

        fun build(context: Context): AppDatabase = Room.databaseBuilder(context, AppDatabase::class.java, FILE_NAME).build()
    }
}
