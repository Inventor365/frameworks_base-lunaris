/*
 * Copyright (C) 2026 Lunaris AOSP
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.systemui.media

import android.app.UriGrantsManager
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

internal object LockscreenHighResArtworkLoader {

    private const val TAG = "LockscreenHdArtwork"
    private const val CACHE_DIR_NAME = "lockscreen_hd_art"
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/138.0 Mobile Safari/537.36"

    private const val HIGH_RES_ENOUGH_PX = 800
    private const val MIN_UPGRADE_PX = 512
    private const val MIN_TARGET_PX = 1080
    private const val MAX_TARGET_PX = 1600

    private const val MAX_IMAGE_BYTES = 6L * 1024 * 1024
    private const val MAX_THUMB_BYTES = 512L * 1024
    private const val MAX_RESPONSE_BYTES = 2L * 1024 * 1024
    private const val MAX_CACHED_FILES = 60
    private const val MAX_CACHE_BYTES = 24L * 1024 * 1024
    private const val MAX_LOOKUPS = 256
    private const val MAX_CANDIDATES = 4
    private const val MISS_TTL_MS = 30L * 60 * 1000
    private const val STALE_PART_MS = 5L * 60 * 1000

    private const val SIGNATURE_GRID = 12
    private const val STRONG_MATCH_MAE = 18f
    private const val STRONG_MATCH_CORR = 0.88f
    private const val FLAT_MATCH_MAE = 24f
    private const val MATCH_MAX_MAE = 48f
    private const val MATCH_MIN_CORR = 0.72f

    private val ARTIST_SEPARATORS =
        Regex(
            "\\s*[,&]\\s*|\\s+(?:x|×|feat\\.?|ft\\.?|featuring|with)\\s+",
            RegexOption.IGNORE_CASE,
        )
    private val FEATURE_TAIL =
        Regex("\\s+(?:feat\\.?|ft\\.?|featuring)\\s.*$", RegexOption.IGNORE_CASE)
    private val VERSION_WORDS =
        Regex(
            "\\b(?:remix|acoustic|live|instrumental|karaoke|sped up|slowed|reverb|demo)\\b",
            RegexOption.IGNORE_CASE,
        )
    private val CHANNEL_SUFFIX = Regex("(?:\\s*-\\s*topic|vevo)$", RegexOption.IGNORE_CASE)
    private val MARKS = Regex("\\p{Mn}+")
    private val BRACKETS = Regex("\\(.*?\\)|\\[.*?]")
    private val SYMBOLS = Regex("[^\\p{L}\\p{N}]")
    private val ITUNES_SIZE_SEGMENT =
        Regex("/\\d+x\\d+[^/]*\\.(jpg|jpeg|png|webp)$", RegexOption.IGNORE_CASE)
    private val COMPILATION_MARKERS = listOf("playlist", "essentials", "dj mix", "mixed by")
    private val LOCAL_SCHEMES =
        setOf(
            ContentResolver.SCHEME_CONTENT,
            ContentResolver.SCHEME_ANDROID_RESOURCE,
            ContentResolver.SCHEME_FILE,
        )

    private data class BaselineInfo(
        val width: Int,
        val height: Int,
        val signature: FloatArray?,
    ) {
        val maxDim: Int
            get() = maxOf(width, height)

        val minDim: Int
            get() = minOf(width, height)
    }

    private data class Candidate(
        val thumbUrl: String,
        val highResUrl: String,
        val albumMatches: Boolean,
        val isCompilation: Boolean,
    )

    private data class SelectionResult(val file: File?, val networkFailed: Boolean)

    private val cacheLock = Mutex()
    private val missLookups = LinkedHashMap<String, Long>(MAX_LOOKUPS, 0.75f, true)

    suspend fun load(
        context: Context,
        source: MediaSessionManager.ArtworkSource,
        baselineDrawable: Drawable?,
        targetMaxDimension: Int,
        allowNetwork: Boolean,
    ): Bitmap? =
        withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            val maxDimension = targetMaxDimension.coerceIn(MIN_TARGET_PX, MAX_TARGET_PX)
            val baseline = extractBaseline(baselineDrawable)
            if (baseline != null && baseline.minDim >= HIGH_RES_ENOUGH_PX) {
                return@withContext null
            }
            val baselineMax = baseline?.maxDim ?: 0

            loadFromLocalUris(context, source, maxDimension, baselineMax)?.let {
                return@withContext it
            }

            currentCoroutineContext().ensureActive()
            val artist = source.artist.trim()
            val title = source.title.trim()
            if (
                artist.isEmpty() ||
                    title.isEmpty() ||
                    artist.equals("Unknown", ignoreCase = true) ||
                    title.equals("Unknown", ignoreCase = true)
            ) {
                return@withContext null
            }

            val normArtist = normalise(artist)
            val normTitle = normalise(title)
            if (normArtist.isEmpty() || normTitle.isEmpty()) return@withContext null
            val normAlbum = normalise(source.album)
            val lookupKey = "$normArtist\u0000$normTitle\u0000$normAlbum"
            val dir = File(context.createDeviceProtectedStorageContext().cacheDir, CACHE_DIR_NAME)
            val cachedFile = File(dir, "${sha256Hex(lookupKey)}.jpg")

            if (isValidCachedFile(cachedFile)) {
                val decoded = decodeBoundedFile(cachedFile, maxDimension)
                if (decoded != null) {
                    if (
                        isUpgrade(decoded, baselineMax) &&
                            matchesBaseline(decoded, baseline?.signature)
                    ) {
                        cachedFile.setLastModified(System.currentTimeMillis())
                        return@withContext decoded
                    }
                    decoded.recycle()
                }
            }

            if (!allowNetwork) return@withContext null

            val now = SystemClock.elapsedRealtime()
            val recentMiss =
                cacheLock.withLock {
                    val missTime = missLookups[lookupKey]
                    missTime != null && now - missTime < MISS_TTL_MS
                }
            if (recentMiss) return@withContext null

            val onlineResult =
                try {
                    resolveOnline(cachedFile, artist, title, source.album, baseline?.signature)
                } catch (e: IOException) {
                    Log.w(TAG, "HD artwork lookup failed", e)
                    SelectionResult(file = null, networkFailed = true)
                } catch (e: JSONException) {
                    Log.w(TAG, "Invalid HD artwork response", e)
                    SelectionResult(file = null, networkFailed = false)
                } catch (e: IllegalArgumentException) {
                    Log.w(TAG, "Invalid HD artwork URL", e)
                    SelectionResult(file = null, networkFailed = false)
                }

            currentCoroutineContext().ensureActive()
            val resolvedFile = onlineResult.file
            cacheLock.withLock {
                if (resolvedFile != null) {
                    missLookups.remove(lookupKey)
                    resolvedFile.setLastModified(System.currentTimeMillis())
                    trimLocked(dir)
                } else if (!onlineResult.networkFailed) {
                    rememberMissLocked(lookupKey, SystemClock.elapsedRealtime())
                }
            }

            if (resolvedFile == null) return@withContext null
            val decoded = decodeBoundedFile(resolvedFile, maxDimension) ?: return@withContext null
            if (isUpgrade(decoded, baselineMax)) {
                decoded
            } else {
                decoded.recycle()
                null
            }
        }

    private suspend fun loadFromLocalUris(
        context: Context,
        source: MediaSessionManager.ArtworkSource,
        maxDimension: Int,
        baselineMax: Int,
    ): Bitmap? {
        if (
            source.uris.isEmpty() ||
                source.userId < 0 ||
                source.appUid == Process.INVALID_UID ||
                source.packageName.isBlank()
        ) {
            return null
        }
        val ugm =
            try {
                UriGrantsManager.getService()
            } catch (e: Exception) {
                Log.w(TAG, "Cannot access UriGrantsManager", e)
                return null
            }

        for (uriString in source.uris) {
            currentCoroutineContext().ensureActive()
            val uri =
                try {
                    Uri.parse(uriString)
                } catch (_: Exception) {
                    continue
                }
            if (uri.scheme !in LOCAL_SCHEMES) continue

            val targetUserId = ContentProvider.getUserIdFromUri(uri, source.userId)
            val uriWithoutUser = ContentProvider.getUriWithoutUserId(uri)
            try {
                ugm.checkGrantUriPermission_ignoreNonSystem(
                    source.appUid,
                    source.packageName,
                    uriWithoutUser,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    targetUserId,
                )
            } catch (e: SecurityException) {
                Log.w(TAG, "No URI permission for lockscreen HD artwork: $uri")
                continue
            } catch (e: Exception) {
                Log.w(TAG, "URI permission check failed for $uri", e)
                continue
            }

            val bitmap = decodeLocalUri(context, uriWithoutUser, targetUserId, maxDimension)
            if (bitmap != null) {
                if (isUpgrade(bitmap, baselineMax)) {
                    return bitmap
                }
                bitmap.recycle()
            }
        }
        return null
    }

    private fun decodeLocalUri(
        context: Context,
        uri: Uri,
        userId: Int,
        maxDimension: Int,
    ): Bitmap? {
        return try {
            val userContext =
                if (userId >= 0 && userId != context.userId) {
                    context.createContextAsUser(UserHandle.of(userId), 0)
                } else {
                    context
                }
            val source = ImageDecoder.createSource(userContext.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                configureMaxDimension(decoder, info.size.width, info.size.height, maxDimension)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decode local HD artwork URI $uri", e)
            null
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "Out of memory decoding local HD artwork URI", e)
            null
        }
    }

    private fun decodeBoundedFile(file: File, maxDimension: Int): Bitmap? {
        return try {
            val source = ImageDecoder.createSource(file)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                configureMaxDimension(decoder, info.size.width, info.size.height, maxDimension)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decode cached HD artwork ${file.name}", e)
            null
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "Out of memory decoding cached HD artwork", e)
            null
        }
    }

    private fun configureMaxDimension(
        decoder: ImageDecoder,
        srcWidth: Int,
        srcHeight: Int,
        maxDimension: Int,
    ) {
        val maxSrc = maxOf(srcWidth, srcHeight)
        if (maxSrc > maxDimension && maxSrc > 0) {
            val scale = maxDimension.toFloat() / maxSrc.toFloat()
            decoder.setTargetSize(
                (srcWidth * scale).roundToInt().coerceAtLeast(1),
                (srcHeight * scale).roundToInt().coerceAtLeast(1),
            )
        }
    }

    private suspend fun resolveOnline(
        targetFile: File,
        artist: String,
        title: String,
        album: String,
        baselineSignature: FloatArray?,
    ): SelectionResult {
        var itunesNetworkFailed = false
        val itunesCandidates =
            try {
                searchItunes(artist, title, album)
            } catch (e: Exception) {
                if (!isLookupFailure(e)) throw e
                if (e is IOException) itunesNetworkFailed = true
                Log.w(TAG, "iTunes HD artwork search failed", e)
                emptyList()
            }
        val itunesResult = selectAndDownload(targetFile, itunesCandidates, baselineSignature)
        if (itunesResult.file != null) return itunesResult
        if (itunesResult.networkFailed) itunesNetworkFailed = true

        currentCoroutineContext().ensureActive()
        var tidalNetworkFailed = false
        val tidalCandidates =
            try {
                searchTidal(artist, title, album)
            } catch (e: Exception) {
                if (!isLookupFailure(e)) throw e
                if (e is IOException) tidalNetworkFailed = true
                Log.w(TAG, "Tidal HD artwork search failed", e)
                emptyList()
            }
        val tidalResult = selectAndDownload(targetFile, tidalCandidates, baselineSignature)
        if (tidalResult.file != null) return tidalResult
        if (tidalResult.networkFailed) tidalNetworkFailed = true

        return SelectionResult(
            file = null,
            networkFailed = itunesNetworkFailed && tidalNetworkFailed,
        )
    }

    private suspend fun searchItunes(
        artist: String,
        title: String,
        album: String,
    ): List<Candidate> {
        val country = Locale.getDefault().country.lowercase(Locale.ROOT).ifEmpty { "us" }
        val term = URLEncoder.encode("$artist $title", "UTF-8")
        val json =
            fetchString(
                "https://itunes.apple.com/search?term=$term&entity=song&limit=10&country=$country"
            )
        val results = JSONObject(json).optJSONArray("results") ?: return emptyList()
        val normAlbum = normalise(album)
        val seen = HashSet<String>()
        val candidates = ArrayList<Candidate>()

        for (i in 0 until results.length()) {
            val song = results.optJSONObject(i) ?: continue
            val credits = listOf(song.optString("artistName"))
            if (!matches(song.optString("trackName"), credits, artist, title)) continue

            val thumbUrl =
                song.optString("artworkUrl100").ifBlank { song.optString("artworkUrl60") }
            if (!thumbUrl.startsWith("https://")) continue
            val highResUrl = ITUNES_SIZE_SEGMENT.replace(thumbUrl, "/1200x1200bb.jpg")
            if (highResUrl == thumbUrl || !seen.add(thumbUrl)) continue

            val collectionName = song.optString("collectionName")
            val isCompilation =
                normalise(song.optString("collectionArtistName")) == "variousartists" ||
                    COMPILATION_MARKERS.any(collectionName.lowercase(Locale.ROOT)::contains)
            val albumMatches = normAlbum.isNotEmpty() && normalise(collectionName) == normAlbum

            candidates.add(Candidate(thumbUrl, highResUrl, albumMatches, isCompilation))
        }

        return candidates
            .sortedWith(
                compareByDescending<Candidate> { it.albumMatches }
                    .thenBy { it.isCompilation }
            )
            .take(MAX_CANDIDATES)
    }

    private suspend fun searchTidal(
        artist: String,
        title: String,
        album: String,
    ): List<Candidate> {
        val normAlbum = normalise(album)
        val seen = HashSet<String>()
        val candidates = ArrayList<Candidate>()

        for (track in TidalSearch.find(artist, title, ::fetchString)) {
            if (!matches(track.title, track.artists, artist, title)) continue
            val cover = track.cover ?: continue
            if (!seen.add(cover)) continue

            val path = cover.replace('-', '/')
            val thumbUrl = "https://resources.tidal.com/images/$path/160x160.jpg"
            val highResUrl = "https://resources.tidal.com/images/$path/1280x1280.jpg"
            val albumMatches = normAlbum.isNotEmpty() && normalise(track.albumTitle) == normAlbum
            val isCompilation =
                COMPILATION_MARKERS.any(track.albumTitle.lowercase(Locale.ROOT)::contains)

            candidates.add(Candidate(thumbUrl, highResUrl, albumMatches, isCompilation))
        }

        return candidates
            .sortedWith(
                compareByDescending<Candidate> { it.albumMatches }
                    .thenBy { it.isCompilation }
            )
            .take(MAX_CANDIDATES)
    }

    private suspend fun selectAndDownload(
        targetFile: File,
        candidates: List<Candidate>,
        baselineSignature: FloatArray?,
    ): SelectionResult {
        if (candidates.isEmpty()) return SelectionResult(file = null, networkFailed = false)

        var anyNetworkError = false
        val chosen =
            if (baselineSignature == null) {
                candidates.first()
            } else {
                var bestCandidate: Candidate? = null
                var bestScore = Float.MAX_VALUE
                for (candidate in candidates) {
                    currentCoroutineContext().ensureActive()
                    val score =
                        try {
                            evaluateCandidate(candidate, baselineSignature)
                        } catch (_: IOException) {
                            anyNetworkError = true
                            null
                        } ?: continue
                    if (score < bestScore) {
                        bestScore = score
                        bestCandidate = candidate
                        if (score <= STRONG_MATCH_MAE) break
                    }
                }
                bestCandidate
            } ?: return SelectionResult(file = null, networkFailed = anyNetworkError)

        val downloaded =
            try {
                downloadFile(chosen.highResUrl, targetFile)
            } catch (e: IOException) {
                Log.w(TAG, "HD artwork download failed", e)
                return SelectionResult(file = null, networkFailed = true)
            }
        return SelectionResult(
            file = targetFile.takeIf { downloaded },
            networkFailed = !downloaded,
        )
    }

    private suspend fun evaluateCandidate(
        candidate: Candidate,
        baselineSignature: FloatArray,
    ): Float? {
        val bytes = fetchBytes(candidate.thumbUrl, MAX_THUMB_BYTES)
        val thumb = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val thumbSig =
            try {
                computeSignature(thumb)
            } finally {
                thumb.recycle()
            } ?: return null

        val (mae, corr) = compareSignatures(baselineSignature, thumbSig)
        if (!isVisualMatch(mae, corr)) return null
        return if (mae <= STRONG_MATCH_MAE && corr >= STRONG_MATCH_CORR) {
            mae
        } else {
            mae + (1f - corr.coerceAtLeast(0f)) * 40f
        }
    }

    private fun extractBaseline(drawable: Drawable?): BaselineInfo? {
        if (drawable == null) return null
        if (drawable is BitmapDrawable) {
            val bmp = drawable.bitmap ?: return null
            if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return null
            return BaselineInfo(bmp.width, bmp.height, computeSignature(bmp))
        }
        val w = drawable.intrinsicWidth
        val h = drawable.intrinsicHeight
        if (w <= 0 || h <= 0) return null
        val source = drawable.constantState?.newDrawable()?.mutate() ?: return null
        val small = Bitmap.createBitmap(SIGNATURE_GRID, SIGNATURE_GRID, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(small)
            source.setBounds(0, 0, SIGNATURE_GRID, SIGNATURE_GRID)
            source.draw(canvas)
            BaselineInfo(w, h, readSignatureFromSmallBitmap(small))
        } catch (_: Exception) {
            null
        } finally {
            small.recycle()
        }
    }

    private fun computeSignature(bitmap: Bitmap): FloatArray? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val swBitmap =
            if (bitmap.config == Bitmap.Config.HARDWARE) {
                bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            } else {
                bitmap
            }
        val small = Bitmap.createBitmap(SIGNATURE_GRID, SIGNATURE_GRID, Bitmap.Config.ARGB_8888)
        return try {
            val side = minOf(swBitmap.width, swBitmap.height)
            val left = (swBitmap.width - side) / 2
            val top = (swBitmap.height - side) / 2
            val srcRect = Rect(left, top, left + side, top + side)
            val dstRect = Rect(0, 0, SIGNATURE_GRID, SIGNATURE_GRID)
            val canvas = Canvas(small)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(swBitmap, srcRect, dstRect, paint)
            readSignatureFromSmallBitmap(small)
        } catch (_: Exception) {
            null
        } finally {
            small.recycle()
            if (swBitmap !== bitmap && !swBitmap.isRecycled) {
                swBitmap.recycle()
            }
        }
    }

    private fun readSignatureFromSmallBitmap(small: Bitmap): FloatArray {
        val count = SIGNATURE_GRID * SIGNATURE_GRID
        val pixels = IntArray(count)
        small.getPixels(pixels, 0, SIGNATURE_GRID, 0, 0, SIGNATURE_GRID, SIGNATURE_GRID)
        val out = FloatArray(count * 3)
        for (i in 0 until count) {
            val px = pixels[i]
            val idx = i * 3
            out[idx] = Color.red(px).toFloat()
            out[idx + 1] = Color.green(px).toFloat()
            out[idx + 2] = Color.blue(px).toFloat()
        }
        return out
    }

    private fun matchesBaseline(candidate: Bitmap, baselineSignature: FloatArray?): Boolean {
        if (baselineSignature == null) return true
        val candidateSig = computeSignature(candidate) ?: return false
        val (mae, corr) = compareSignatures(baselineSignature, candidateSig)
        return isVisualMatch(mae, corr)
    }

    private fun compareSignatures(a: FloatArray, b: FloatArray): Pair<Float, Float> {
        val n = minOf(a.size, b.size)
        if (n == 0) return 255f to 0f
        var sumAbs = 0.0
        var sumA = 0.0
        var sumB = 0.0
        for (i in 0 until n) {
            val av = a[i].toDouble()
            val bv = b[i].toDouble()
            sumAbs += abs(av - bv)
            sumA += av
            sumB += bv
        }
        val mae = (sumAbs / n).toFloat()
        val meanA = sumA / n
        val meanB = sumB / n
        var cov = 0.0
        var varA = 0.0
        var varB = 0.0
        for (i in 0 until n) {
            val da = a[i].toDouble() - meanA
            val db = b[i].toDouble() - meanB
            cov += da * db
            varA += da * da
            varB += db * db
        }
        val denom = sqrt(varA * varB)
        val corr = if (denom > 1e-3) (cov / denom).toFloat().coerceIn(-1f, 1f) else 0f
        return mae to corr
    }

    private fun isVisualMatch(mae: Float, corr: Float): Boolean =
        mae <= FLAT_MATCH_MAE || (corr >= MATCH_MIN_CORR && mae <= MATCH_MAX_MAE)

    private fun isUpgrade(bitmap: Bitmap, baselineMax: Int): Boolean {
        val maxDim = maxOf(bitmap.width, bitmap.height)
        val minDim = minOf(bitmap.width, bitmap.height)
        return maxDim > baselineMax && minDim >= MIN_UPGRADE_PX
    }

    private fun matches(
        gotTitle: String,
        gotArtists: List<String>,
        artist: String,
        title: String,
    ): Boolean {
        val wantedTitle = titleKey(title)
        if (wantedTitle.isEmpty() || titleKey(gotTitle) != wantedTitle) return false
        if (!versions(title).containsAll(versions(gotTitle))) return false
        val primary = artists(artist).firstOrNull() ?: return false
        return gotArtists.any { primary in artists(it) }
    }

    private fun titleKey(text: String) =
        normalise(text.substringBefore(" - ").ifBlank { text }.replace(FEATURE_TAIL, ""))

    private fun versions(text: String) =
        VERSION_WORDS.findAll(text).map { it.value.lowercase(Locale.ROOT) }.toSet()

    private fun artists(text: String) =
        text
            .trim()
            .replace(CHANNEL_SUFFIX, "")
            .split(ARTIST_SEPARATORS)
            .map(::normalise)
            .filter(String::isNotEmpty)

    private fun normalise(text: String) =
        Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(MARKS, "")
            .lowercase(Locale.ROOT)
            .replace(BRACKETS, "")
            .replace(SYMBOLS, "")

    private fun isLookupFailure(e: Exception) =
        e is IOException || e is JSONException || e is IllegalArgumentException

    private fun isValidCachedFile(file: File): Boolean =
        file.isFile && file.length() in 1..MAX_IMAGE_BYTES

    private fun rememberMissLocked(key: String, time: Long) {
        missLookups[key] = time
        if (missLookups.size > MAX_LOOKUPS) {
            missLookups.remove(missLookups.keys.first())
        }
    }

    private fun trimLocked(dir: File) {
        val allFiles = dir.listFiles() ?: return
        val cutoff = System.currentTimeMillis() - STALE_PART_MS
        val images = ArrayList<File>(allFiles.size)
        for (file in allFiles) {
            when {
                file.name.endsWith(".jpg") -> images.add(file)
                file.name.endsWith(".part") && file.lastModified() < cutoff -> file.delete()
            }
        }
        var bytes = 0L
        images
            .sortedByDescending { it.lastModified() }
            .forEachIndexed { index, file ->
                bytes += file.length()
                if (index >= MAX_CACHED_FILES || bytes > MAX_CACHE_BYTES) {
                    file.delete()
                }
            }
    }

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(32)
        for (i in 0 until 16) {
            sb.append(String.format(Locale.US, "%02x", digest[i]))
        }
        return sb.toString()
    }

    private fun open(url: String, headers: Map<String, String> = emptyMap()): HttpURLConnection {
        val parsed = URL(url)
        if (parsed.protocol != "https") throw IOException("Unsupported artwork URL")
        return (parsed.openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("User-Agent", USER_AGENT)
            headers.forEach { (name, value) -> setRequestProperty(name, value) }
        }
    }

    private suspend fun fetchString(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): String = String(fetchBytes(url, MAX_RESPONSE_BYTES, headers), Charsets.UTF_8)

    private suspend fun fetchBytes(
        url: String,
        maxBytes: Long,
        headers: Map<String, String> = emptyMap(),
    ): ByteArray {
        val connection = open(url, headers)
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP ${connection.responseCode}")
            }
            if (connection.contentLengthLong > maxBytes) {
                throw IOException("Response exceeds limit")
            }
            return connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size().toLong() + count > maxBytes) {
                        throw IOException("Response exceeds limit")
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun downloadFile(url: String, target: File): Boolean {
        target.parentFile?.mkdirs()
        val partial = File("${target.path}.${UUID.randomUUID()}.part")
        try {
            val connection = open(url)
            try {
                if (
                    connection.responseCode != HttpURLConnection.HTTP_OK ||
                        connection.contentLengthLong > MAX_IMAGE_BYTES
                ) {
                    return false
                }
                connection.inputStream.use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var total = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > MAX_IMAGE_BYTES) {
                                throw IOException("HD artwork exceeds limit")
                            }
                            output.write(buffer, 0, count)
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
            currentCoroutineContext().ensureActive()
            if (partial.length() !in 1..MAX_IMAGE_BYTES) return false
            return partial.renameTo(target) || isValidCachedFile(target)
        } finally {
            partial.delete()
        }
    }
}
