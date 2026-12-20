package com.naryzach.skilog.data.media

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

/**
 * Photos live in the phone's own picture library (`Pictures/SkiLog`), where the Photos app finds them like any other picture.
 * SkiLog keeps only a reference and a position for each one, so the app and its backups stay small however many pictures are taken.
 * Thumbnails are made by the system on demand and held in memory only for a moment.
 */
object PhotoStore {
    private const val ALBUM = "SkiLog"

    /** Thumbnails kept in memory (bytes), most recently used first. Nothing is written to disk. */
    private val thumbCache = object : LruCache<String, ImageBitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }
    private val exifTimeFormat = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.US)

    /**
     * A new empty picture in the library for the camera app to write into. On Android 10 and later this is a normal entry in
     * `Pictures/SkiLog` that needs no storage permission; before that it is a file in the app's own picture folder (made
     * visible to the gallery after the shot, see [afterCapture]).
     */
    fun createCameraUri(context: Context): Uri? {
        val name = "SkiLog_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.jpg"
        return if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$ALBUM")
            }
            runCatching { context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull()
        } else {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)?.apply { mkdirs() } ?: return null
            runCatching { FileProvider.getUriForFile(context, "${context.packageName}.files", File(dir, name)) }.getOrNull()
        }
    }

    /** Removes the empty entry made for the camera when the person backed out of it (or the camera wrote nothing). */
    fun discard(context: Context, uri: Uri) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) context.contentResolver.delete(uri, null, null) else legacyFile(context, uri)?.delete()
        }
    }

    /**
     * If Android closed the app while the camera was open, the empty entry made for the shot is still in the library, and Photos shows it
     * as a broken picture. Clears away SkiLog's own empty entries that are more than a quarter of an hour old (a camera is not open that long).
     */
    fun removeEmptyLeftovers(context: Context) {
        if (Build.VERSION.SDK_INT < 29) return
        runCatching {
            val cutoffSeconds = System.currentTimeMillis() / 1000L - 15 * 60
            context.contentResolver.delete(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                "${MediaStore.Images.Media.RELATIVE_PATH} = ? AND (${MediaStore.Images.Media.SIZE} IS NULL OR ${MediaStore.Images.Media.SIZE} = 0) AND ${MediaStore.Images.Media.DATE_ADDED} < ?",
                arrayOf("${Environment.DIRECTORY_PICTURES}/$ALBUM/", cutoffSeconds.toString()),
            )
        }
    }

    /** True if the camera wrote something to [uri]. */
    fun hasContent(context: Context, uri: Uri): Boolean = runCatching {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length != 0L } ?: false
    }.getOrDefault(false)

    /** Android 8 and 9 keep the picture in the app's folder, so the gallery has to be told it is there. */
    fun afterCapture(context: Context, uri: Uri) {
        if (Build.VERSION.SDK_INT >= 29) return
        val file = legacyFile(context, uri) ?: return
        runCatching { MediaScannerConnection.scanFile(context, arrayOf(file.path), arrayOf("image/jpeg"), null) }
    }

    private fun legacyFile(context: Context, uri: Uri): File? {
        val name = uri.lastPathSegment ?: return null
        return context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)?.let { File(it, name) }
    }

    /** What the picture says about itself (time the shutter was pressed, GPS stamp) and when its file was last written. Never throws. */
    suspend fun readExif(context: Context, uri: Uri): PhotoExif = withContext(Dispatchers.IO) {
        var location: PhotoLocation? = null
        var takenAt: Long? = null
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                val ll = FloatArray(2)
                if (exif.getLatLong(ll)) {
                    val alt = exif.getAltitude(Double.NaN).takeUnless { it.isNaN() }
                    location = PhotoLocation(ll[0].toDouble(), ll[1].toDouble(), alt)
                }
                val stamp = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                if (!stamp.isNullOrBlank()) {
                    val whole = runCatching {
                        LocalDateTime.parse(stamp.trim(), exifTimeFormat).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    }.getOrNull()
                    // the stamp is whole seconds, rounded down; the fraction (when the camera writes it) or half a second puts it in the middle
                    val fraction = exif.getAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL) ?: exif.getAttribute(ExifInterface.TAG_SUBSEC_TIME)
                    takenAt = whole?.plus(PhotoGeo.subSecondMs(fraction))
                }
            }
        }
        var modifiedAt: Long? = null
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                context.contentResolver.query(uri, arrayOf(MediaStore.Images.Media.DATE_MODIFIED), null, null, null)?.use { c ->
                    if (c.moveToFirst()) modifiedAt = c.getLong(0).takeIf { it > 0L }?.times(1000L)
                }
            } else {
                modifiedAt = legacyFile(context, uri)?.lastModified()?.takeIf { it > 0L }
            }
        }
        PhotoExif(takenAt, modifiedAt, location)
    }

    /** A small picture for map pins and strips, cached in memory only. Null if the picture is gone. */
    suspend fun loadThumbnail(context: Context, uriString: String, sizePx: Int = 220): ImageBitmap? {
        val key = "$uriString#$sizePx"
        thumbCache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            val uri = runCatching { uriString.toUri() }.getOrNull() ?: return@withContext null
            val bmp = if (Build.VERSION.SDK_INT >= 29) {
                runCatching { context.contentResolver.loadThumbnail(uri, Size(sizePx, sizePx), null) }.getOrNull() ?: decodeDownsampled(context, uri, sizePx)
            } else {
                decodeDownsampled(context, uri, sizePx)
            }
            bmp?.asImageBitmap()?.also { thumbCache.put(key, it) }
        }
    }

    /** A screen-sized copy, turned the right way up, for the viewer. Null if the picture is gone. */
    suspend fun loadViewerBitmap(context: Context, uriString: String, maxPx: Int = 1600): ImageBitmap? = withContext(Dispatchers.IO) {
        val uri = runCatching { uriString.toUri() }.getOrNull() ?: return@withContext null
        decodeDownsampled(context, uri, maxPx)?.asImageBitmap()
    }

    /** Opens the full-size original in the phone's Photos or Gallery app. Returns false when nothing could show it. */
    fun openInPhotos(context: Context, uriString: String): Boolean {
        val uri = runCatching { uriString.toUri() }.getOrNull() ?: return false
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "image/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    private fun decodeDownsampled(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) return null
            var sample = 1
            while (w / sample > maxDim * 2 || h / sample > maxDim * 2) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
            val orientation = runCatching {
                context.contentResolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
            }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
            applyOrientation(raw, orientation)
        } catch (_: Throwable) {
            null
        }
    }

    private fun applyOrientation(src: Bitmap, orientation: Int): Bitmap {
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return src
        }
        return runCatching {
            val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            if (rotated !== src) src.recycle()
            rotated
        }.getOrDefault(src)
    }
}
