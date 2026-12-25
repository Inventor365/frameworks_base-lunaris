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

import org.json.JSONObject

/** One entry held in the File Dock: either a text snippet or a copied file. */
data class FileDockItem(
    val id: String,
    val kind: Kind,
    /** Snippet body for [Kind.TEXT]. */
    val text: String? = null,
    /** File name inside the item's directory for [Kind.IMAGE] and [Kind.FILE]. */
    val fileName: String? = null,
    val mimeType: String,
    val size: Long = 0L,
    val createdAt: Long,
) {
    enum class Kind { TEXT, IMAGE, FILE }

    val isFile: Boolean
        get() = kind != Kind.TEXT

    fun toJson(): JSONObject =
        JSONObject().apply {
            put("id", id)
            put("kind", kind.name)
            text?.let { put("text", it) }
            fileName?.let { put("fileName", it) }
            put("mimeType", mimeType)
            put("size", size)
            put("createdAt", createdAt)
        }

    companion object {
        fun fromJson(json: JSONObject): FileDockItem =
            FileDockItem(
                id = json.getString("id"),
                kind = Kind.valueOf(json.getString("kind")),
                text = json.optString("text").takeIf { json.has("text") },
                fileName = json.optString("fileName").takeIf { json.has("fileName") },
                mimeType = json.getString("mimeType"),
                size = json.optLong("size"),
                createdAt = json.getLong("createdAt"),
            )
    }
}
