package com.oledtv.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.core.content.ContextCompat
import androidx.tvprovider.media.tv.TvContractCompat
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

object WatchNextRepository {

    const val PERMISSION_READ_EPG_DATA = "com.android.providers.tv.permission.READ_EPG_DATA"
    private const val MAX_ITEMS = 12
    private const val TARGET_THUMB_W = 356
    private const val TARGET_THUMB_H = 200

    data class WatchNextItem(
        val id: Long,
        val title: String,
        val thumbnailUri: String?,
        val intentUri: String,
        val progressPercent: Int // 0..100, ou -1 si inconnu
    )

    // Petit cache mémoire borné (~2.5 Mo max en RGB_565) pour ne jamais saturer la RAM TV
    private val thumbCache = object : LruCache<String, Bitmap>(12) {
        override fun sizeOf(key: String, value: Bitmap): Int = 1
    }

    fun hasReadEpgPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(context, PERMISSION_READ_EPG_DATA) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun loadWatchNextPrograms(context: Context): List<WatchNextItem> {
        if (!hasReadEpgPermission(context)) return emptyList()

        val projection = arrayOf(
            TvContractCompat.WatchNextPrograms._ID,
            TvContractCompat.WatchNextPrograms.COLUMN_TITLE,
            TvContractCompat.WatchNextPrograms.COLUMN_EPISODE_TITLE,
            TvContractCompat.WatchNextPrograms.COLUMN_POSTER_ART_URI,
            TvContractCompat.WatchNextPrograms.COLUMN_THUMBNAIL_URI,
            TvContractCompat.WatchNextPrograms.COLUMN_INTENT_URI,
            TvContractCompat.WatchNextPrograms.COLUMN_DURATION_MILLIS,
            TvContractCompat.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS,
            TvContractCompat.WatchNextPrograms.COLUMN_BROWSABLE
        )

        val sortOrder = "${TvContractCompat.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS} DESC"
        val items = ArrayList<WatchNextItem>(MAX_ITEMS)

        return runCatching {
            context.contentResolver.query(
                TvContractCompat.WatchNextPrograms.CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                val idxId = cursor.getColumnIndex(TvContractCompat.WatchNextPrograms._ID)
                val idxTitle = cursor.getColumnIndex(TvContractCompat.WatchNextPrograms.COLUMN_TITLE)
                val idxEpTitle = cursor.getColumnIndex(TvContractCompat.WatchNextPrograms.COLUMN_EPISODE_TITLE)
                val idxPoster = cursor.getColumnIndex(TvContractCompat.WatchNextPrograms.COLUMN_POSTER_ART_URI)
                val idxThumb = cursor.getColumnIndex(TvContractCompat.WatchNextPrograms.COLUMN_THUMBNAIL_URI)
                val idxIntent = cursor.getColumnIndex(TvContractCompat.WatchNextPrograms.COLUMN_INTENT_URI)
                val idxDuration = cursor.getColumnIndex(TvContractCompat.WatchNextPrograms.COLUMN_DURATION_MILLIS)
                val idxPosition = cursor.getColumnIndex(TvContractCompat.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS)
                val idxBrowsable = cursor.getColumnIndex(TvContractCompat.WatchNextPrograms.COLUMN_BROWSABLE)

                while (cursor.moveToNext() && items.size < MAX_ITEMS) {
                    if (idxBrowsable >= 0 && !cursor.isNull(idxBrowsable) && cursor.getInt(idxBrowsable) == 0) {
                        continue
                    }
                    val intentUri = if (idxIntent >= 0) cursor.getString(idxIntent)?.trim() else null
                    if (intentUri.isNullOrEmpty()) continue

                    val mainTitle = if (idxTitle >= 0) cursor.getString(idxTitle)?.trim() else null
                    val epTitle = if (idxEpTitle >= 0) cursor.getString(idxEpTitle)?.trim() else null
                    val displayTitle = when {
                        !mainTitle.isNullOrEmpty() -> mainTitle
                        !epTitle.isNullOrEmpty() -> epTitle
                        else -> continue
                    }

                    val thumbUri = (if (idxThumb >= 0) cursor.getString(idxThumb)?.trim() else null)
                        ?.takeIf { it.isNotEmpty() }
                        ?: (if (idxPoster >= 0) cursor.getString(idxPoster)?.trim() else null)
                            ?.takeIf { it.isNotEmpty() }

                    val duration = if (idxDuration >= 0 && !cursor.isNull(idxDuration)) cursor.getLong(idxDuration) else 0L
                    val position = if (idxPosition >= 0 && !cursor.isNull(idxPosition)) cursor.getLong(idxPosition) else 0L
                    val progress = if (duration > 0L && position > 0L) {
                        ((position * 100L) / duration).toInt().coerceIn(1, 100)
                    } else {
                        -1
                    }

                    val id = if (idxId >= 0) cursor.getLong(idxId) else items.size.toLong()
                    items.add(
                        WatchNextItem(
                            id = id,
                            title = displayTitle,
                            thumbnailUri = thumbUri,
                            intentUri = intentUri,
                            progressPercent = progress
                        )
                    )
                }
            }
            items
        }.getOrDefault(emptyList())
    }

    fun launchItem(context: Context, item: WatchNextItem): Boolean {
        return runCatching {
            val intent = Intent.parseUri(item.intentUri, Intent.URI_INTENT_SCHEME).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun loadThumbnail(context: Context, uriString: String?): Bitmap? {
        if (uriString.isNullOrBlank()) return null
        thumbCache.get(uriString)?.let { cached ->
            if (!cached.isRecycled) return cached
        }

        val bytes = runCatching {
            if (uriString.startsWith("http://", ignoreCase = true) ||
                uriString.startsWith("https://", ignoreCase = true)
            ) {
                fetchUrlBytes(uriString)
            } else {
                context.contentResolver.openInputStream(Uri.parse(uriString))?.use { it.readBytes() }
            }
        }.getOrNull() ?: return null

        val bmp = decodeSampledBitmap(bytes, TARGET_THUMB_W, TARGET_THUMB_H) ?: return null
        thumbCache.put(uriString, bmp)
        return bmp
    }

    private fun fetchUrlBytes(urlStr: String): ByteArray? {
        val conn = (URL(urlStr).openConnection() as? HttpURLConnection) ?: return null
        return try {
            conn.connectTimeout = 4000
            conn.readTimeout = 4000
            conn.instanceFollowRedirects = true
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > 2 * 1024 * 1024) return null // Sécurité mémoire 2 Mo max
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun decodeSampledBitmap(data: ByteArray, reqW: Int, reqH: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while ((bounds.outWidth / (sampleSize * 2)) >= reqW &&
            (bounds.outHeight / (sampleSize * 2)) >= reqH
        ) {
            sampleSize *= 2
        }

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeByteArray(data, 0, data.size, opts)
    }
}
