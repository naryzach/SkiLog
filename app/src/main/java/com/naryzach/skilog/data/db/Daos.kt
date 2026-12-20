package com.naryzach.skilog.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions WHERE endTime IS NOT NULL ORDER BY startTime DESC")
    fun observeFinished(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM sessions ORDER BY startTime DESC")
    suspend fun all(): List<SessionEntity>

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun get(id: String): SessionEntity?

    @Query("SELECT * FROM sessions WHERE id = :id")
    fun observe(id: String): Flow<SessionEntity?>

    @Query("SELECT * FROM sessions WHERE endTime IS NULL ORDER BY startTime DESC LIMIT 1")
    suspend fun unfinished(): SessionEntity?

    @Query("SELECT id FROM sessions")
    suspend fun ids(): List<String>

    @Query("SELECT COUNT(*) FROM sessions WHERE startTime BETWEEN :from AND :to AND endTime IS NOT NULL")
    suspend fun countStartingBetween(from: Long, to: Long): Int

    /**
     * Adds the day, or does nothing (-1) when it already exists. Not REPLACE: that deletes the old row first, and deleting a day
     * deletes its laps, segments and points with it.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(session: SessionEntity): Long

    @Update
    suspend fun update(session: SessionEntity)

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM sessions")
    suspend fun deleteAll()
}

@Dao
interface SegmentDao {
    @Query("SELECT * FROM segments WHERE sessionId = :sessionId ORDER BY idx")
    fun observeFor(sessionId: String): Flow<List<SegmentEntity>>

    @Query("SELECT * FROM segments WHERE sessionId = :sessionId ORDER BY idx")
    suspend fun listFor(sessionId: String): List<SegmentEntity>

    @Query("SELECT * FROM segments WHERE type = 'RUN'")
    fun observeAllRuns(): Flow<List<SegmentEntity>>

    @Query("SELECT * FROM segments")
    suspend fun all(): List<SegmentEntity>

    @Query("SELECT * FROM segments WHERE id = :id")
    suspend fun get(id: Long): SegmentEntity?

    @Insert
    suspend fun insertAll(list: List<SegmentEntity>)

    @Update
    suspend fun update(segment: SegmentEntity)

    @Query("DELETE FROM segments WHERE sessionId = :sessionId")
    suspend fun deleteFor(sessionId: String)
}

@Dao
interface TrackDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putBlob(blob: TrackBlobEntity)

    @Query("SELECT data FROM track_blobs WHERE sessionId = :sessionId")
    suspend fun blob(sessionId: String): ByteArray?

    @Query("SELECT sessionId FROM track_blobs")
    suspend fun blobIds(): List<String>

    @Insert
    suspend fun addLive(points: List<LivePointEntity>)

    @Query("SELECT * FROM live_points WHERE sessionId = :sessionId ORDER BY t")
    suspend fun live(sessionId: String): List<LivePointEntity>

    @Query("DELETE FROM live_points WHERE sessionId = :sessionId")
    suspend fun clearLive(sessionId: String)
}

@Dao
interface MountainDao {
    @Query("SELECT * FROM user_mountains ORDER BY name")
    fun observeAll(): Flow<List<UserMountainEntity>>

    @Query("SELECT * FROM user_mountains")
    suspend fun all(): List<UserMountainEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(m: UserMountainEntity)

    @Query("DELETE FROM user_mountains WHERE `key` = :key")
    suspend fun delete(key: String)

    @Query("DELETE FROM user_mountains")
    suspend fun deleteAll()
}

@Dao
interface LapDao {
    @Query("SELECT * FROM laps ORDER BY startTime DESC")
    fun observeAll(): Flow<List<LapEntity>>

    @Query("SELECT * FROM laps WHERE sessionId = :sessionId ORDER BY idx")
    suspend fun listFor(sessionId: String): List<LapEntity>

    @Query("SELECT * FROM laps")
    suspend fun all(): List<LapEntity>

    @Query("SELECT * FROM laps WHERE id = :id")
    suspend fun get(id: Long): LapEntity?

    @Query("SELECT COUNT(*) FROM laps WHERE sessionId = :sessionId")
    suspend fun countFor(sessionId: String): Int

    @Insert
    suspend fun insert(lap: LapEntity): Long

    @Insert
    suspend fun insertAll(laps: List<LapEntity>)

    @Query("UPDATE laps SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("UPDATE laps SET sessionId = :sessionId, idx = :idx WHERE id = :id")
    suspend fun moveToSession(id: Long, sessionId: String, idx: Int)

    @Query("DELETE FROM laps WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface PhotoDao {
    @Query("SELECT * FROM photos WHERE sessionId = :sessionId ORDER BY takenAt")
    fun observeFor(sessionId: String): Flow<List<PhotoEntity>>

    @Query("SELECT * FROM photos WHERE sessionId = :sessionId ORDER BY takenAt")
    suspend fun listFor(sessionId: String): List<PhotoEntity>

    @Query("SELECT * FROM photos")
    suspend fun all(): List<PhotoEntity>

    @Insert
    suspend fun insert(photo: PhotoEntity): Long

    @Insert
    suspend fun insertAll(photos: List<PhotoEntity>)

    @Query("UPDATE photos SET caption = :caption WHERE id = :id")
    suspend fun updateCaption(id: Long, caption: String)

    @Query("UPDATE photos SET sessionId = :sessionId WHERE id = :id")
    suspend fun moveToSession(id: Long, sessionId: String)

    @Query("DELETE FROM photos WHERE id = :id")
    suspend fun delete(id: Long)
}
