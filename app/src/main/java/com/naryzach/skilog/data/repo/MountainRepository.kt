package com.naryzach.skilog.data.repo

import android.content.Context
import com.naryzach.skilog.core.Mountain
import com.naryzach.skilog.core.MountainCatalog
import com.naryzach.skilog.data.db.MountainDao
import com.naryzach.skilog.data.db.UserMountainEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.UUID

/** The built-in list of ski areas plus the ones the person added or that were looked up online. */
class MountainRepository(private val context: Context, private val dao: MountainDao) {

    private val bundled: List<Mountain> by lazy {
        runCatching {
            context.assets.open("resorts.tsv").bufferedReader(Charsets.UTF_8).use { MountainCatalog.parseTsv(it.readText()) }
        }.getOrDefault(emptyList())
    }

    val userMountains: Flow<List<UserMountainEntity>> = dao.observeAll()

    suspend fun catalog(): MountainCatalog = withContext(Dispatchers.IO) {
        MountainCatalog(bundled + dao.all().map { it.toMountain() })
    }

    /** Looks a mountain up by its stable key (to show its name or place on a map). */
    suspend fun byKey(key: String): Mountain? = catalog().all.firstOrNull { it.key == key }

    suspend fun addCustom(name: String, lat: Double, lon: Double, radiusM: Double = Mountain.DEFAULT_RADIUS_M): Mountain {
        val m = UserMountainEntity("my:" + UUID.randomUUID().toString().take(8), name.trim(), lat, lon, radiusM, source = "MANUAL")
        dao.upsert(m)
        return m.toMountain()
    }

    /** Remembers a mountain found online so it works offline next time. */
    suspend fun remember(m: Mountain) {
        dao.upsert(UserMountainEntity(m.key, m.name, m.lat, m.lon, m.radiusM, m.country, m.region, source = "OSM"))
    }

    suspend fun remove(key: String) = dao.delete(key)

    val bundledCount: Int get() = bundled.size
}
