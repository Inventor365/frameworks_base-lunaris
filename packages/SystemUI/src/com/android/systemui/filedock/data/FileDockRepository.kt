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

package com.android.systemui.filedock.data

import android.content.ClipData
import android.content.ClipDescription
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Process
import android.provider.OpenableColumns
import android.util.Log
import android.view.DragAndDropPermissions
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.dagger.qualifiers.Main
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import javax.inject.Inject
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/**
 * Stores File Dock items for the current user under `files/file_dock/<userId>/`.
 *
 * Dropped files are copied into the dock while the drag permission is still held, so they stay
 * usable after the source app revokes access. All disk work runs on a dedicated thread.
 */
@SysUISingleton
class FileDockRepository @Inject constructor(
    @Application private val context: Context,
    @Main private val mainExecutor: Executor,
) {
    companion object {
        private const val TAG = "FileDockRepository"
        private const val FILE_PROVIDER_AUTHORITY = "com.android.systemui.fileprovider"
        private const val ROOT_DIR = "file_dock"
        private const val INDEX_FILE = "index.json"

        const val MAX_ITEMS = 30
        const val MAX_FILE_BYTES = 100L * 1024 * 1024
        private const val MAX_NAME_LENGTH = 96
    }

    /** Outcome of an add request, delivered on the main thread. */
    data class AddResult(val added: Int, val failed: Int)

    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "FileDock")
    }

    private val _items = MutableStateFlow<List<FileDockItem>>(emptyList())
    val items: StateFlow<List<FileDockItem>> = _items.asStateFlow()

    // Only touched on ioExecutor.
    private var userId = -1
    private var userDir: File? = null
    private var current: List<FileDockItem> = emptyList()

    /** Loads the dock contents of [newUserId]. */
    fun loadForUser(newUserId: Int) {
        ioExecutor.execute {
            if (newUserId == userId) return@execute
            userId = newUserId
            val dir = File(File(context.filesDir, ROOT_DIR), newUserId.toString())
            dir.mkdirs()
            userDir = dir
            current = readIndex(dir)
            publish()
        }
    }

    /**
     * Adds every item of [clip]. If the clip came from a drag, [permissions] must already be
     * taken; they are released once the content has been copied.
     */
    fun addClip(
        clip: ClipData,
        permissions: DragAndDropPermissions?,
        canReadUris: Boolean,
        onDone: (AddResult) -> Unit,
    ) {
        ioExecutor.execute {
            var added = 0
            var failed = 0
            try {
                val dir = userDir ?: return@execute
                val description = clip.description
                for (i in 0 until clip.itemCount) {
                    val newItem = createItem(dir, clip.getItemAt(i), description, canReadUris)
                    if (newItem == null) {
                        failed++
                    } else if (newItem.kind == FileDockItem.Kind.TEXT &&
                        current.firstOrNull()?.text == newItem.text) {
                        // Ignore the same snippet dropped twice in a row.
                        continue
                    } else {
                        current = listOf(newItem) + current
                        added++
                    }
                }
                trimToLimit(dir)
                writeIndex(dir)
                publish()
            } finally {
                try {
                    permissions?.release()
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Failed to release drag permissions", e)
                }
                val result = AddResult(added, failed)
                mainExecutor.execute { onDone(result) }
            }
        }
    }

    fun remove(id: String) {
        ioExecutor.execute {
            val dir = userDir ?: return@execute
            val item = current.firstOrNull { it.id == id } ?: return@execute
            current = current - item
            File(dir, item.id).deleteRecursively()
            writeIndex(dir)
            publish()
        }
    }

    fun clear() {
        ioExecutor.execute {
            val dir = userDir ?: return@execute
            current.forEach { File(dir, it.id).deleteRecursively() }
            current = emptyList()
            writeIndex(dir)
            publish()
        }
    }

    /** Returns the on-disk file backing [item], or null for text items. */
    fun fileFor(item: FileDockItem): File? {
        val dir = userDir ?: return null
        val name = item.fileName ?: return null
        return File(File(dir, item.id), name)
    }

    /** Builds the [ClipData] used when copying or dragging [item] out of the dock. */
    fun toClipData(item: FileDockItem): ClipData? {
        if (item.kind == FileDockItem.Kind.TEXT) {
            return ClipData.newPlainText(null, item.text)
        }
        val file = fileFor(item)?.takeIf { it.exists() } ?: return null
        val uri = try {
            FileProvider.getUriForFile(context, FILE_PROVIDER_AUTHORITY, file)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Unable to share ${file.name}", e)
            return null
        }
        return ClipData(file.name, arrayOf(item.mimeType), ClipData.Item(uri))
    }

    fun loadThumbnail(item: FileDockItem, minSize: Int, onLoaded: (Bitmap?) -> Unit) {
        ioExecutor.execute {
            val bitmap = fileFor(item)?.let { decodeThumbnail(it, minSize) }
            mainExecutor.execute { onLoaded(bitmap) }
        }
    }

    private fun decodeThumbnail(file: File, minSize: Int): Bitmap? =
        try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val scale = minSize.toFloat() / min(info.size.width, info.size.height)
                if (scale < 1f) {
                    decoder.setTargetSize(
                        max(1, (info.size.width * scale).toInt()),
                        max(1, (info.size.height * scale).toInt()),
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to decode thumbnail for ${file.name}", e)
            null
        }

    private fun createItem(
        dir: File,
        clipItem: ClipData.Item,
        description: ClipDescription,
        canReadUris: Boolean,
    ): FileDockItem? {
        val uri = clipItem.uri
        if (uri == null || !canReadUris || uri.scheme != ContentResolver.SCHEME_CONTENT) {
            val text = clipItem.text?.toString() ?: clipItem.htmlText
                ?: uri?.takeIf { it.scheme == "http" || it.scheme == "https" }?.toString()
            if (text.isNullOrBlank()) return null
            return FileDockItem(
                id = UUID.randomUUID().toString(),
                kind = FileDockItem.Kind.TEXT,
                text = text,
                mimeType = ClipDescription.MIMETYPE_TEXT_PLAIN,
                createdAt = System.currentTimeMillis(),
            )
        }
        return copyUri(dir, uri, description)
    }

    private fun copyUri(dir: File, uri: Uri, description: ClipDescription): FileDockItem? {
        val resolver = context.contentResolver
        val mimeType = resolver.getType(uri)
            ?: description.takeIf { it.mimeTypeCount > 0 }?.getMimeType(0)
                ?.takeUnless { it.isEmpty() || it.endsWith("/*") }
            ?: "application/octet-stream"

        var displayName: String? = null
        var declaredSize = -1L
        try {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null, null, null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIndex >= 0) displayName = cursor.getString(nameIndex)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        declaredSize = cursor.getLong(sizeIndex)
                    }
                }
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Unable to query $uri", e)
        }
        if (declaredSize > MAX_FILE_BYTES) {
            Log.w(TAG, "Skipping $uri: $declaredSize bytes is over the limit")
            return null
        }

        val id = UUID.randomUUID().toString()
        val itemDir = File(dir, id)
        val fileName = sanitizeName(displayName, mimeType)
        val target = File(itemDir, fileName)
        try {
            itemDir.mkdirs()
            val input = resolver.openInputStream(uri) ?: throw IOException("No stream for $uri")
            var copied = 0L
            input.use { src ->
                target.outputStream().use { dst ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = src.read(buffer)
                        if (read < 0) break
                        copied += read
                        if (copied > MAX_FILE_BYTES) throw IOException("$uri is over the limit")
                        dst.write(buffer, 0, read)
                    }
                }
            }
            return FileDockItem(
                id = id,
                kind = if (mimeType.startsWith("image/")) FileDockItem.Kind.IMAGE
                    else FileDockItem.Kind.FILE,
                fileName = fileName,
                mimeType = mimeType,
                size = copied,
                createdAt = System.currentTimeMillis(),
            )
        } catch (e: Exception) {
            Log.w(TAG, "Unable to copy $uri", e)
            itemDir.deleteRecursively()
            return null
        }
    }

    private fun sanitizeName(displayName: String?, mimeType: String): String {
        val cleaned = displayName
            ?.replace(Regex("[/\\\\:*?\"<>|\\x00-\\x1f]"), "_")
            ?.trim()
            ?.trimStart('.')
            ?.take(MAX_NAME_LENGTH)
        if (!cleaned.isNullOrEmpty()) return cleaned
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
        return if (extension != null) "file.$extension" else "file"
    }

    private fun trimToLimit(dir: File) {
        if (current.size <= MAX_ITEMS) return
        current.drop(MAX_ITEMS).forEach { File(dir, it.id).deleteRecursively() }
        current = current.take(MAX_ITEMS)
    }

    private fun readIndex(dir: File): List<FileDockItem> {
        val index = File(dir, INDEX_FILE)
        if (!index.exists()) return emptyList()
        return try {
            val array = JSONArray(index.readText())
            (0 until array.length())
                .map { FileDockItem.fromJson(array.getJSONObject(it)) }
                .filter { !it.isFile || File(File(dir, it.id), it.fileName ?: "").exists() }
        } catch (e: Exception) {
            Log.w(TAG, "Corrupt File Dock index, starting empty", e)
            emptyList()
        }
    }

    private fun writeIndex(dir: File) {
        val array = JSONArray()
        current.forEach { array.put(it.toJson()) }
        val tmp = File(dir, "$INDEX_FILE.tmp")
        try {
            tmp.writeText(array.toString())
            if (!tmp.renameTo(File(dir, INDEX_FILE))) throw IOException("rename failed")
        } catch (e: IOException) {
            Log.w(TAG, "Unable to save File Dock index", e)
        }
    }

    private fun publish() {
        _items.value = current
    }
}
