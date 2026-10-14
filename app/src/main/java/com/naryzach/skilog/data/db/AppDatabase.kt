package com.naryzach.skilog.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        SessionEntity::class,
        SegmentEntity::class,
        TrackBlobEntity::class,
        LivePointEntity::class,
        UserMountainEntity::class,
        LapEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao
    abstract fun segmentDao(): SegmentDao
    abstract fun trackDao(): TrackDao
    abstract fun mountainDao(): MountainDao
    abstract fun lapDao(): LapDao

    companion object {
        const val FILE_NAME = "skilog.db"

        /**
         * 2: fast laps. Adds the `laps` table, and rebuilds `live_points` so a fix with no speed or altitude can be saved
         * (the columns were NOT NULL, and SQLite stores a missing value as NULL) and so it can carry bearing, G-force and
         * satellites. Points of a day that is being recorded right now are copied across.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS `index_live_points_sessionId`")
                db.execSQL("ALTER TABLE `live_points` RENAME TO `live_points_old`")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `live_points` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `sessionId` TEXT NOT NULL, `t` INTEGER NOT NULL, " +
                        "`lat` REAL NOT NULL, `lon` REAL NOT NULL, `alt` REAL, `speed` REAL, `acc` REAL, `bearing` REAL, `gForce` REAL, `sats` INTEGER, " +
                        "FOREIGN KEY(`sessionId`) REFERENCES `sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL(
                    "INSERT INTO `live_points` (`id`, `sessionId`, `t`, `lat`, `lon`, `alt`, `speed`, `acc`) " +
                        "SELECT `id`, `sessionId`, `t`, `lat`, `lon`, `alt`, `speed`, `acc` FROM `live_points_old`",
                )
                db.execSQL("DROP TABLE `live_points_old`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_live_points_sessionId` ON `live_points` (`sessionId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `laps` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `sessionId` TEXT NOT NULL, `idx` INTEGER NOT NULL, " +
                        "`name` TEXT NOT NULL, `startTime` INTEGER NOT NULL, `endTime` INTEGER NOT NULL, `distanceM` REAL NOT NULL, `verticalM` REAL NOT NULL, " +
                        "`avgSpeed` REAL NOT NULL, `topSpeed` REAL NOT NULL, `avgSlopeDeg` REAL NOT NULL, `maxSlopeDeg` REAL NOT NULL, `maxG` REAL, " +
                        "`fixHz` REAL NOT NULL, `minSats` INTEGER NOT NULL, `startLat` REAL NOT NULL, `startLon` REAL NOT NULL, `endLat` REAL NOT NULL, " +
                        "`endLon` REAL NOT NULL, `startAlt` REAL NOT NULL, `endAlt` REAL NOT NULL, `splits` TEXT NOT NULL, " +
                        "FOREIGN KEY(`sessionId`) REFERENCES `sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_laps_sessionId` ON `laps` (`sessionId`)")
            }
        }

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, FILE_NAME).addMigrations(MIGRATION_1_2).build()
    }
}
