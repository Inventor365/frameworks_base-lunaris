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

import android.os.SystemClock
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal object TidalSearch {
    data class Track(
        val title: String,
        val artists: List<String>,
        val albumTitle: String,
        val cover: String?,
        val videoCover: String?,
    )

    private const val ENDPOINT = "https://api.tidal.com/v1/search"
    private const val TOKEN = "vNVdglQOjFJJGG2U"
    private const val RETRY_DELAY_MS = 30L * 60 * 1000

    private val COVER_ID = Regex("[0-9a-fA-F]+(?:-[0-9a-fA-F]+){4}")

    private val lock = Mutex()
    private var retryTime = 0L
    private var lastUrl: String? = null
    private var lastTracks: List<Track> = emptyList()

    suspend fun find(
        artist: String,
        title: String,
        fetch: suspend (String, Map<String, String>) -> String,
    ): List<Track> =
        lock.withLock {
            val country = Locale.getDefault().country.uppercase(Locale.ROOT).ifEmpty { "US" }
            val query = URLEncoder.encode("$artist $title", "UTF-8")
            val url = "$ENDPOINT?query=$query&limit=10&types=TRACKS&countryCode=$country"
            if (url == lastUrl) return@withLock lastTracks

            val now = SystemClock.elapsedRealtime()
            if (now < retryTime) return@withLock emptyList()
            val response =
                try {
                    fetch(url, mapOf("X-Tidal-Token" to TOKEN))
                } catch (e: IOException) {
                    retryTime = now + RETRY_DELAY_MS
                    throw e
                }
            parse(response).also {
                lastUrl = url
                lastTracks = it
            }
        }

    private fun parse(response: String): List<Track> {
        val items =
            JSONObject(response).optJSONObject("tracks")?.optJSONArray("items")
                ?: return emptyList()
        return (0 until items.length()).mapNotNull { i ->
            val track = items.optJSONObject(i) ?: return@mapNotNull null
            val album = track.optJSONObject("album") ?: return@mapNotNull null
            val credits = track.optJSONArray("artists")
            Track(
                title = track.optString("title"),
                artists =
                    (0 until (credits?.length() ?: 0)).mapNotNull {
                        credits?.optJSONObject(it)?.optString("name")
                    },
                albumTitle = album.optString("title"),
                cover = album.optString("cover").takeIf(COVER_ID::matches),
                videoCover = album.optString("videoCover").takeIf(COVER_ID::matches),
            )
        }
    }
}
