package com.naryzach.skilog.data.io

import android.content.Context
import androidx.room.withTransaction
import com.naryzach.skilog.core.Gpx
import com.naryzach.skilog.core.GpxException
import com.naryzach.skilog.core.SegmentType
import com.naryzach.skilog.core.Skiz
import com.naryzach.skilog.core.SkizException
import com.naryzach.skilog.core.SegmenterConfig
import com.naryzach.skilog.core.TrackCodec
import com.naryzach.skilog.core.UnitSystem
import com.naryzach.skilog.core.Units
import com.naryzach.skilog.data.db.AppDatabase
import com.naryzach.skilog.data.db.LapEntity
import com.naryzach.skilog.data.db.PhotoEntity
import com.naryzach.skilog.data.db.SegmentEntity
import com.naryzach.skilog.data.db.SessionEntity
import com.naryzach.skilog.data.db.TrackBlobEntity
import com.naryzach.skilog.data.db.UserMountainEntity
import com.naryzach.skilog.data.repo.MountainRepository
import com.naryzach.skilog.data.repo.SessionRepository
import com.naryzach.skilog.data.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

enum class ImportMode { MERGE, REPLACE }

class ImportException(message: String) : Exception(message)

data class ImportReport(val added: Int, val skipped: Int, val warnings: List<String> = emptyList(), val lastId: String? = null) {
    val summary: String
        get() = when {
            added == 0 && skipped == 0 -> "Nothing was imported."
            else -> "${if (added == 1) "1 day" else "$added days"} added" +
                (if (skipped > 0) ", $skipped already here" else "") + "."
        }
}

@Serializable
internal data class BackupManifest(
    val app: String = "skilog",
    val formatVersion: Int = 1,
    val createdAt: Long = 0,
    val appVersion: String = "",
    val sessions: Int = 0,
)

@Serializable
internal data class BackupData(
    val sessions: List<SessionEntity> = emptyList(),
    val segments: List<SegmentEntity> = emptyList(),
    val mountains: List<UserMountainEntity> = emptyList(),
    val laps: List<LapEntity> = emptyList(),
    val photos: List<PhotoEntity> = emptyList(),
    val settings: Map<String, String> = emptyMap(),
)

/** Everything that moves data in and out: full backups, GPX, CSV. */
class DataManager(
    private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val sessions: SessionRepository,
    private val mountains: MountainRepository,
    private val appVersion: String,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }

    // ---- full backup ---------------------------------------------------------------------------------

    /** Writes every finished day (with its GPS points), your mountains and settings as one zip. */
    suspend fun writeBackupZip(out: OutputStream) = withContext(Dispatchers.IO) {
        val finished = db.sessionDao().all().filter { it.isFinished }
        val ids = finished.map { it.id }.toSet()
        val data = BackupData(
            sessions = finished,
            segments = db.segmentDao().all().filter { it.sessionId in ids }.map { it.copy(id = 0) },
            mountains = db.mountainDao().all(),
            laps = db.lapDao().all().filter { it.sessionId in ids }.map { it.copy(id = 0) },
            photos = db.photoDao().all().filter { it.sessionId in ids }.map { it.copy(id = 0) },
            settings = settings.snapshot(),
        )
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(json.encodeToString(BackupManifest.serializer(), BackupManifest(createdAt = System.currentTimeMillis(), appVersion = appVersion, sessions = finished.size)).toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("data.json"))
            zip.write(json.encodeToString(BackupData.serializer(), data).toByteArray())
            zip.closeEntry()
            for (id in ids) {
                val bytes = db.trackDao().blob(id) ?: continue
                zip.putNextEntry(ZipEntry("tracks/$id.skt"))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    /** A zip made by [writeBackupZip]. In [ImportMode.REPLACE] everything here is deleted first. */
    suspend fun importBackupZip(source: File, mode: ImportMode): ImportReport = withContext(Dispatchers.IO) {
        val zip = try { ZipFile(source) } catch (e: Exception) { throw ImportException("That isn't a valid backup file.") }
        zip.use {
            val manifestEntry = zip.getEntry("manifest.json") ?: throw ImportException("That zip isn't a SkiLog backup.")
            val manifest = try {
                json.decodeFromString(BackupManifest.serializer(), zip.getInputStream(manifestEntry).bufferedReader().readText())
            } catch (e: Exception) { throw ImportException("The backup's manifest couldn't be read.") }
            if (manifest.app != "skilog") throw ImportException("That zip isn't a SkiLog backup.")
            if (manifest.formatVersion > 1) throw ImportException("That backup was made by a newer version of SkiLog. Update the app first.")
            val dataEntry = zip.getEntry("data.json") ?: throw ImportException("The backup has no data in it.")
            val data = try {
                json.decodeFromString(BackupData.serializer(), zip.getInputStream(dataEntry).bufferedReader().readText())
            } catch (e: Exception) { throw ImportException("The backup's data couldn't be read: ${e.message?.take(80)}") }

            var added = 0
            var skipped = 0
            val warnings = ArrayList<String>()
            db.withTransaction {
                if (mode == ImportMode.REPLACE) {
                    db.sessionDao().deleteAll()
                    db.mountainDao().deleteAll()
                }
                val existing = db.sessionDao().ids().toSet()
                val segmentsBySession = data.segments.groupBy { it.sessionId }
                val lapsBySession = data.laps.groupBy { it.sessionId }
                val photosBySession = data.photos.groupBy { it.sessionId }
                for (s in data.sessions) {
                    if (s.id in existing) { skipped++; continue }
                    val entry = zip.getEntry("tracks/${s.id}.skt")
                    val bytes = entry?.let { e -> if (e.size in 0..MAX_TRACK_BYTES) zip.getInputStream(e).readBytes() else null }
                    if (bytes == null || !TrackCodec.isTrack(bytes)) { warnings += "${s.displayTitle} (${s.date}) has no GPS points in the backup and was skipped."; skipped++; continue }
                    sessions.save(s)
                    db.trackDao().putBlob(TrackBlobEntity(s.id, bytes))
                    db.segmentDao().insertAll(segmentsBySession[s.id].orEmpty().map { it.copy(id = 0) })
                    db.lapDao().insertAll(lapsBySession[s.id].orEmpty().map { it.copy(id = 0) })
                    db.photoDao().insertAll(photosBySession[s.id].orEmpty().map { it.copy(id = 0) })
                    added++
                }
                for (m in data.mountains) db.mountainDao().upsert(m)
            }
            if (mode == ImportMode.REPLACE && data.settings.isNotEmpty()) settings.restoreSnapshot(data.settings)
            ImportReport(added, skipped, warnings)
        }
    }

    // ---- sniffing ----------------------------------------------------------------------------------------

    /** Imports whatever the file is: a SkiLog backup zip, a zip of GPX files, or a single GPX file. */
    suspend fun importAny(open: () -> InputStream, mode: ImportMode, cfg: SegmenterConfig, fileName: String = ""): ImportReport = withContext(Dispatchers.IO) {
        val head = ByteArray(4)
        val n = BufferedInputStream(open()).use { it.read(head) }
        val isZip = n >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()
        if (isZip) {
            val temp = File.createTempFile("skilog-import", ".zip", context.cacheDir)
            try {
                open().use { src -> temp.outputStream().use { src.copyTo(it) } }
                val names = runCatching { ZipFile(temp).use { z -> z.entries().asSequence().map { it.name }.toList() } }.getOrDefault(emptyList())
                when {
                    "manifest.json" in names -> importBackupZip(temp, mode)
                    Skiz.looksLikeSkiz(names) -> temp.inputStream().use { importSkiz(it, fileName, cfg) }
                    else -> importArchive(temp, cfg)
                }
            } finally {
                temp.delete()
            }
        } else {
            open().use { importGpx(it, fileName, cfg) }
        }
    }

    // ---- GPX -----------------------------------------------------------------------------------------------

    suspend fun importGpx(input: InputStream, fileName: String, cfg: SegmenterConfig): ImportReport = withContext(Dispatchers.IO) {
        val tracks = try { Gpx.read(input) } catch (e: GpxException) { throw ImportException(e.message ?: "Couldn't read that GPX file.") }
        val catalog = mountains.catalog()
        var added = 0
        var skipped = 0
        var lastId: String? = null
        val warnings = ArrayList<String>()
        for (gpxTrack in tracks) for (day in Gpx.splitOnGaps(gpxTrack.track)) {
            val mountain = catalog.detect(day)
            // a mountain name says more than the exporting app's track name, so only fall back to that
            val title = if (mountain == null && !gpxTrack.name.equals("untitled", ignoreCase = true)) gpxTrack.name else ""
            when (val r = sessions.importTrack(day, mountain, cfg, SessionRepository.ImportDetails(title = title))) {
                is SessionRepository.ImportResult.Added -> {
                    added++; lastId = r.id
                    if (!r.analysis.hasAltitude) warnings += "That file has no elevation data, so runs and lifts can't be told apart."
                    else if (r.analysis.stats.runCount == 0) warnings += "No runs were found in ${Instant.ofEpochMilli(day.startTime).atZone(ZoneId.systemDefault()).toLocalDate()}. If it was a ski day, try a more sensitive detection setting."
                }
                SessionRepository.ImportResult.Duplicate -> skipped++
                SessionRepository.ImportResult.TooShort -> warnings += "A very short track was ignored."
            }
        }
        ImportReport(added, skipped, warnings.distinct(), lastId)
    }

    /** A Ski Tracks `.skiz` day. */
    suspend fun importSkiz(input: InputStream, fileName: String, cfg: SegmenterConfig): ImportReport = withContext(Dispatchers.IO) {
        val label = fileName.ifBlank { "That file" }
        val day = try { Skiz.read(input) } catch (e: SkizException) { throw ImportException(e.message ?: "Couldn't read that Ski Tracks file.") }
        if (!day.isSnowSport) throw ImportException("$label is a ${day.activity.lowercase()} track, not a ski day, so it was skipped.")
        val mountain = mountains.catalog().detect(day.track)
        // the name the person gave the day is kept in the notes; the title stays the mountain unless none was recognized
        val title = if (mountain == null) day.description.ifBlank { day.name } else ""
        val details = SessionRepository.ImportDetails(
            title = title,
            notes = if (day.name.isBlank()) "" else "Imported from Ski Tracks: ${day.name}",
            rating = day.rating,
            conditions = SKI_CONDITIONS.firstOrNull { it.equals(day.conditions, ignoreCase = true) } ?: "",
            sport = if (day.isSnowboard) "SNOWBOARD" else "SKI",
            zone = day.zone ?: ZoneId.systemDefault(),
        )
        when (val r = sessions.importTrack(day.track, mountain, cfg, details)) {
            is SessionRepository.ImportResult.Added -> {
                val warn = when {
                    !r.analysis.hasAltitude -> listOf("$label has no elevation data, so runs and lifts can't be told apart.")
                    r.analysis.stats.runCount == 0 -> listOf("No runs were found in $label. If it was a ski day, try a more sensitive detection setting.")
                    else -> emptyList()
                }
                ImportReport(1, 0, warn, r.id)
            }
            SessionRepository.ImportResult.Duplicate -> ImportReport(0, 1)
            SessionRepository.ImportResult.TooShort -> ImportReport(0, 0, listOf("$label is too short to be a ski day and was ignored."))
        }
    }

    /** A zip of GPX, `.skiz` or further zip files. */
    private suspend fun importArchive(source: File, cfg: SegmenterConfig, depth: Int = 0): ImportReport {
        var added = 0
        var skipped = 0
        val warnings = ArrayList<String>()
        var lastId: String? = null
        val entries = ZipFile(source).use { zip ->
            zip.entries().asSequence()
                .filter { !it.isDirectory && !it.name.contains("..") && it.size in 0..MAX_TRACK_BYTES * 8 }
                .map { it.name }
                .filter { n -> n.endsWith(".gpx", true) || n.endsWith(".skiz", true) || (depth < 1 && n.endsWith(".zip", true)) }
                .toList()
        }
        if (entries.isEmpty()) throw ImportException("That zip has no SkiLog backup, GPX or Ski Tracks files in it.")
        for (name in entries) {
            try {
                val short = name.substringAfterLast('/')
                val r = ZipFile(source).use { zip ->
                    val entry = zip.getEntry(name)
                    when {
                        name.endsWith(".skiz", true) -> zip.getInputStream(entry).use { importSkiz(it, short, cfg) }
                        name.endsWith(".zip", true) -> importNestedZip(zip, entry, short, cfg, depth)
                        else -> zip.getInputStream(entry).use { importGpx(it, short, cfg) }
                    }
                }
                added += r.added; skipped += r.skipped; warnings += r.warnings; r.lastId?.let { lastId = it }
            } catch (e: ImportException) {
                warnings += "${name.substringAfterLast('/')}: ${e.message}"
            }
        }
        return ImportReport(added, skipped, warnings.distinct(), lastId)
    }

    private suspend fun importNestedZip(outer: ZipFile, entry: ZipEntry, name: String, cfg: SegmenterConfig, depth: Int): ImportReport {
        val inner = File.createTempFile("skilog-inner", ".zip", context.cacheDir)
        try {
            outer.getInputStream(entry).use { src -> inner.outputStream().use { src.copyTo(it) } }
            val names = runCatching { ZipFile(inner).use { z -> z.entries().asSequence().map { it.name }.toList() } }.getOrDefault(emptyList())
            return if (Skiz.looksLikeSkiz(names)) inner.inputStream().use { importSkiz(it, name, cfg) } else importArchive(inner, cfg, depth + 1)
        } finally {
            inner.delete()
        }
    }

    // ---- batches -----------------------------------------------------------------------------------------------

    /** One file to import: where to read it and what to call it in messages. */
    class ImportSource(val name: String, val open: () -> InputStream)

    class BatchReport(val files: Int, val added: Int, val skipped: Int, val failed: Int, val notes: List<String>) {
        val summary: String
            get() = buildString {
                append(if (added == 1) "1 day added" else "$added days added")
                if (skipped > 0) append(", $skipped already here")
                if (failed > 0) append(", $failed file${if (failed == 1) "" else "s"} couldn't be read")
                append(".")
            }
    }

    /**
     * Imports many files one after another (any mix of SkiLog backups, GPX files, Ski Tracks `.skiz` files and zips of those),
     * carrying on past files that fail. [onProgress] is told how many are done and which one is next.
     */
    suspend fun importBatch(
        sources: List<ImportSource>, mode: ImportMode, cfg: SegmenterConfig,
        onProgress: (done: Int, total: Int, current: String) -> Unit = { _, _, _ -> },
    ): BatchReport {
        var added = 0
        var skipped = 0
        var failed = 0
        val notes = ArrayList<String>()
        for ((i, src) in sources.withIndex()) {
            onProgress(i, sources.size, src.name)
            try {
                // "replace" only makes sense for the first file, or it would wipe what the earlier files just added
                val r = importAny(src.open, if (i == 0) mode else ImportMode.MERGE, cfg, src.name)
                added += r.added; skipped += r.skipped
                notes += r.warnings.map { if (sources.size > 1 && !it.contains(src.name)) "${src.name}: $it" else it }
            } catch (e: ImportException) {
                failed++; notes += "${src.name}: ${e.message}"
            } catch (e: Exception) {
                failed++; notes += "${src.name}: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        onProgress(sources.size, sources.size, "")
        return BatchReport(sources.size, added, skipped, failed, notes.distinct())
    }

    suspend fun writeSessionGpx(sessionId: String, out: OutputStream) = withContext(Dispatchers.IO) {
        val s = sessions.get(sessionId) ?: throw ImportException("That day no longer exists.")
        val track = sessions.loadTrack(sessionId) ?: throw ImportException("This day has no GPS points to export.")
        Gpx.write(track, "${s.displayTitle} ${s.date}", out)
    }

    /** Just the stretch of the track for one fast lap (with everything recorded for it: direction, G-force, satellites). */
    suspend fun writeLapGpx(lapId: Long, out: OutputStream) = withContext(Dispatchers.IO) {
        val lap = db.lapDao().get(lapId) ?: throw ImportException("That lap no longer exists.")
        val day = sessions.get(lap.sessionId) ?: throw ImportException("That lap's day no longer exists.")
        val track = sessions.loadAnyTrack(lap.sessionId) ?: throw ImportException("This day has no GPS points to export.")
        Gpx.write(track.trimmedTo(lap.startTime, lap.endTime), "${lap.name.ifBlank { "Fast lap ${lap.idx + 1}" }} ${day.date}", out)
    }

    /** One GPX per day, in a zip. */
    suspend fun writeAllGpxZip(out: OutputStream) = withContext(Dispatchers.IO) {
        val all = db.sessionDao().all().filter { it.isFinished }
        ZipOutputStream(out.buffered()).use { zip ->
            val used = HashSet<String>()
            for (s in all) {
                val track = sessions.loadTrack(s.id) ?: continue
                var name = "${s.date}-${s.displayTitle.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().replace(' ', '-').ifBlank { "ski-day" }}"
                var unique = name
                var n = 2
                while (!used.add(unique)) unique = "$name-${n++}"
                name = unique
                zip.putNextEntry(ZipEntry("$name.gpx"))
                Gpx.write(track, "${s.displayTitle} ${s.date}", zip.nonClosing())
                zip.closeEntry()
            }
        }
    }

    // ---- CSV -------------------------------------------------------------------------------------------------

    suspend fun writeDaysCsv(out: OutputStream, u: UnitSystem) = withContext(Dispatchers.IO) {
        val w = out.bufferedWriter(Charsets.UTF_8)
        val speed = Units.speedLabel(u); val dist = Units.distanceLabel(u); val h = Units.heightLabel(u)
        w.write(row("Date", "Mountain", "Title", "Start", "End", "Duration (min)", "Runs", "Lifts", "Ski distance ($dist)", "Vertical ($h)", "Lift vertical ($h)",
            "Top speed ($speed)", "Average run speed ($speed)", "Max altitude ($h)", "Min altitude ($h)", "Longest run ($dist)", "Biggest drop ($h)",
            "Steepest pitch (deg)", "Time skiing (min)", "Time on lifts (min)", "Rating", "Conditions", "Notes", "Source"))
        for (s in db.sessionDao().all().filter { it.isFinished }.sortedBy { it.startTime }) {
            w.write(row(
                s.date, s.mountainName, s.title, iso(s.startTime), s.endTime?.let { iso(it) }.orEmpty(), (s.elapsedMs / 60000.0).f(1), s.runCount, s.liftCount,
                Units.distanceValue(s.distanceM, u).f(2), Units.heightValue(s.verticalM, u).f(0), Units.heightValue(s.liftVerticalM, u).f(0),
                Units.speedValue(s.topSpeed, u).f(1), Units.speedValue(s.avgSpeed, u).f(1), Units.heightValue(s.maxAlt, u).f(0), Units.heightValue(s.minAlt, u).f(0),
                Units.distanceValue(s.longestRunM, u).f(2), Units.heightValue(s.biggestDropM, u).f(0), s.steepestDeg.f(0),
                (s.runMs / 60000.0).f(1), (s.liftMs / 60000.0).f(1), s.rating, s.conditions, s.notes, s.source,
            ))
        }
        w.flush()
    }

    suspend fun writeRunsCsv(out: OutputStream, u: UnitSystem) = withContext(Dispatchers.IO) {
        val w = out.bufferedWriter(Charsets.UTF_8)
        val speed = Units.speedLabel(u); val dist = Units.distanceLabel(u); val h = Units.heightLabel(u)
        w.write(row("Date", "Mountain", "Number", "Type", "Start", "Duration (s)", "Distance ($dist)", "Vertical ($h)", "Average speed ($speed)", "Top speed ($speed)", "Average slope (deg)", "Steepest pitch (deg)"))
        for (s in db.sessionDao().all().filter { it.isFinished }.sortedBy { it.startTime }) {
            var number = 0
            for (g in db.segmentDao().listFor(s.id)) {
                if (g.segmentType == SegmentType.REST) continue
                number++
                w.write(row(
                    s.date, s.mountainName, number, g.segmentType.label, iso(g.startTime), g.durationMs / 1000, Units.distanceValue(g.distanceM, u).f(3), Units.heightValue(g.verticalM, u).f(0),
                    Units.speedValue(g.avgSpeed, u).f(1), Units.speedValue(g.maxSpeed, u).f(1), g.avgSlopeDeg.f(1), g.maxSlopeDeg.f(1),
                ))
            }
        }
        w.flush()
    }

    suspend fun writeLapsCsv(out: OutputStream, u: UnitSystem) = withContext(Dispatchers.IO) {
        val w = out.bufferedWriter(Charsets.UTF_8)
        val speed = Units.speedLabel(u); val dist = Units.distanceLabel(u); val h = Units.heightLabel(u)
        w.write(row("Date", "Mountain", "Lap", "Name", "Start", "Time (s)", "Distance ($dist)", "Vertical ($h)", "Average speed ($speed)", "Top speed ($speed)",
            "Average slope (deg)", "Steepest pitch (deg)", "Peak G", "GPS fixes per second", "Fewest satellites", "25% (s)", "50% (s)", "75% (s)"))
        val byId = db.sessionDao().all().associateBy { it.id }
        for (lap in db.lapDao().all().sortedBy { it.startTime }) {
            val day = byId[lap.sessionId] ?: continue
            val sp = lap.splitsMs
            w.write(row(
                day.date, day.mountainName, lap.idx + 1, lap.name, iso(lap.startTime), (lap.durationMs / 1000.0).f(2), Units.distanceValue(lap.distanceM, u).f(3),
                Units.heightValue(lap.verticalM, u).f(0), Units.speedValue(lap.avgSpeed, u).f(1), Units.speedValue(lap.topSpeed, u).f(1), lap.avgSlopeDeg.f(1),
                lap.maxSlopeDeg.f(1), lap.maxG?.f(2).orEmpty(), lap.fixHz.f(1), if (lap.minSats > 0) lap.minSats else "",
                sp.getOrNull(0)?.let { (it / 1000.0).f(2) }.orEmpty(), sp.getOrNull(1)?.let { (it / 1000.0).f(2) }.orEmpty(), sp.getOrNull(2)?.let { (it / 1000.0).f(2) }.orEmpty(),
            ))
        }
        w.flush()
    }

    suspend fun eraseAll() = withContext(Dispatchers.IO) {
        db.withTransaction {
            db.sessionDao().deleteAll()
            db.mountainDao().deleteAll()
        }
    }

    // ---- helpers -----------------------------------------------------------------------------------------------

    private fun Double.f(decimals: Int): String = "%.${decimals}f".format(Locale.US, this)

    private fun iso(ms: Long): String = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

    private fun row(vararg cells: Any?): String = cells.joinToString(",") { csv(it?.toString().orEmpty()) } + "\r\n"

    private fun csv(s: String): String = if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    /** Lets a writer finish without closing the zip it is writing into. */
    private fun ZipOutputStream.nonClosing(): OutputStream {
        val zip = this
        return object : OutputStream() {
            override fun write(b: Int) = zip.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = zip.write(b, off, len)
            override fun close() {}
        }
    }

    companion object {
        private const val MAX_TRACK_BYTES = 64L * 1024 * 1024

        /** The condition tags the day editor offers; a Ski Tracks "conditions" value is kept only if it matches one. */
        private val SKI_CONDITIONS = listOf("Powder", "Packed powder", "Groomed", "Corduroy", "Spring snow", "Slush", "Icy", "Crud", "Wind", "Fog", "Bluebird", "Snowing", "Crowded", "Empty")
    }
}
