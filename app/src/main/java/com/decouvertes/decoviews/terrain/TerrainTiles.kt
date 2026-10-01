package com.decouvertes.decoviews.terrain

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/**
 * Ground elevation (metres above mean sea level) from the public AWS Terrain Tiles
 * dataset (Mapzen/Tilezen "terrarium" PNG tiles: SRTM ~30 m worldwide, NED ~10 m in the
 * US, plus other sources). No API key; attribution in [TERRAIN_ATTRIBUTION].
 *
 * Tiles are cached in memory and on disk (app cache dir), so a mission that was viewed
 * once also works offline in the field. Lookups use bilinear interpolation.
 */
@Singleton
class TerrainTiles @Inject constructor(@ApplicationContext context: Context) {

    private val diskDir = File(context.cacheDir, "terrain/$ZOOM").apply { mkdirs() }

    // 256x256 floats = 256 KB per tile; 48 tiles ≈ 12 MB covers a ~10 km mission comfortably
    private val memory = LruCache<Long, FloatArray>(48)
    private val tileLocks = HashMap<Long, Mutex>()
    private val downloads = Semaphore(4)

    /** Elevations for many points at once (tiles are fetched in parallel). Null = unavailable. */
    suspend fun elevations(points: List<Pair<Double, Double>>): List<Double?> = withContext(Dispatchers.IO) {
        // Load every tile the points (and their interpolation neighbours) touch
        val keys = points.flatMap { (lat, lon) ->
            val (gx, gy) = globalPixel(lat, lon)
            listOf(
                tileKey(floor(gx / TILE).toInt(), floor(gy / TILE).toInt()),
                tileKey(floor((gx + 1) / TILE).toInt(), floor((gy + 1) / TILE).toInt())
            )
        }.distinct()
        coroutineScope { keys.map { async { tile(it) } }.awaitAll() }
        points.map { (lat, lon) -> elevationCached(lat, lon) }
    }

    private fun elevationCached(lat: Double, lon: Double): Double? {
        val (gx, gy) = globalPixel(lat, lon)
        // Bilinear interpolation between the four surrounding pixels (pixel centres at .5)
        val x0 = floor(gx - 0.5).toLong()
        val y0 = floor(gy - 0.5).toLong()
        val fx = (gx - 0.5) - x0
        val fy = (gy - 0.5) - y0
        val e00 = pixel(x0, y0) ?: return null
        val e10 = pixel(x0 + 1, y0) ?: e00
        val e01 = pixel(x0, y0 + 1) ?: e00
        val e11 = pixel(x0 + 1, y0 + 1) ?: e00
        val top = e00 + (e10 - e00) * fx
        val bottom = e01 + (e11 - e01) * fx
        return top + (bottom - top) * fy
    }

    private fun pixel(px: Long, py: Long): Double? {
        val tx = Math.floorDiv(px, TILE.toLong()).toInt()
        val ty = Math.floorDiv(py, TILE.toLong()).toInt()
        val data = memory.get(tileKey(tx, ty)) ?: return null
        val ix = Math.floorMod(px, TILE.toLong()).toInt()
        val iy = Math.floorMod(py, TILE.toLong()).toInt()
        return data[iy * TILE + ix].toDouble()
    }

    private suspend fun tile(key: Long): FloatArray? {
        memory.get(key)?.let { return it }
        val lock = synchronized(tileLocks) { tileLocks.getOrPut(key) { Mutex() } }
        return lock.withLock {
            memory.get(key) ?: loadTile(key)?.also { memory.put(key, it) }
        }
    }

    private suspend fun loadTile(key: Long): FloatArray? {
        val x = (key shr 32).toInt()
        val y = key.toInt()
        val n = 1 shl ZOOM
        if (y !in 0 until n) return null
        val wrappedX = Math.floorMod(x, n)
        val file = File(diskDir, "${wrappedX}_$y.png")

        if (!file.exists()) {
            try {
                downloads.withPermit { download("$BASE_URL/$ZOOM/$wrappedX/$y.png", file) }
            } catch (e: IOException) {
                Timber.w("Terrain tile $ZOOM/$wrappedX/$y unavailable: ${e.message}")
                return null
            }
        }
        return decode(file) ?: run {
            file.delete() // corrupt download: fetch again next time
            null
        }
    }

    private fun download(url: String, target: File) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", "DecoViews/1.0 (Android)")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP ${connection.responseCode}")
            }
            val tmp = File(target.parentFile, target.name + ".part")
            connection.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            if (!tmp.renameTo(target)) throw IOException("Can't save tile")
        } finally {
            connection.disconnect()
        }
    }

    /** Terrarium encoding: elevation = (R * 256 + G + B / 256) - 32768 metres. */
    private fun decode(file: File): FloatArray? {
        val bitmap = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inPremultiplied = false }) ?: return null
        if (bitmap.width != TILE || bitmap.height != TILE) {
            bitmap.recycle()
            return null
        }
        val argb = IntArray(TILE * TILE)
        bitmap.getPixels(argb, 0, TILE, 0, 0, TILE, TILE)
        bitmap.recycle()
        return FloatArray(TILE * TILE) { i ->
            val c = argb[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            (r * 256f + g + b / 256f) - 32768f
        }
    }

    private companion object {
        const val BASE_URL = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium"
        /** ~9.5 m per pixel at the equator: finer than the underlying 30 m SRTM data. */
        const val ZOOM = 14
        const val TILE = 256

        fun tileKey(x: Int, y: Int): Long = (x.toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)

        /** Web-Mercator position in global pixels at [ZOOM]. */
        fun globalPixel(lat: Double, lon: Double): Pair<Double, Double> {
            val n = (1 shl ZOOM) * TILE.toDouble()
            val clampedLat = lat.coerceIn(-85.0511, 85.0511)
            val latRad = Math.toRadians(clampedLat)
            val x = (lon + 180.0) / 360.0 * n
            val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n
            return x to y
        }
    }
}

/** Credit required by the terrain data providers. */
const val TERRAIN_ATTRIBUTION = "Terrain: AWS Terrain Tiles (Mapzen, SRTM, NED, others)"
