/*
 * SPDX-FileCopyrightText: 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.axion.systemui.statusbar.notification

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class EssentialRules(
    val people: List<String> = emptyList(),
    val keywords: List<String> = emptyList(),
    val excludedKeywords: List<String> = emptyList(),
    val channels: Set<Pair<String, String>> = emptySet(),
    val priorityConversations: Boolean = false,
    val skipOrganized: Boolean = true,
) {
    val canMatch: Boolean
        get() =
            people.isNotEmpty() ||
                keywords.isNotEmpty() ||
                channels.isNotEmpty() ||
                priorityConversations

    fun matchesPerson(names: List<String>): Boolean =
        people.any { person -> names.any { it.equals(person, ignoreCase = true) } }

    fun matchesKeyword(texts: List<String>): Boolean = containsAny(texts, keywords)

    fun matchesExcludedKeyword(texts: List<String>): Boolean = containsAny(texts, excludedKeywords)

    companion object {
        private const val FIRST_UNSPACED_CHAR = '\u0E00'

        @Throws(JSONException::class)
        fun parse(json: String?): EssentialRules {
            if (json.isNullOrBlank()) return EssentialRules()
            val root = JSONObject(json)
            return EssentialRules(
                people = root.optJSONArray("people").toStringList(),
                keywords = root.optJSONArray("keywords").toStringList(),
                excludedKeywords = root.optJSONArray("excluded_keywords").toStringList(),
                channels =
                    root.optJSONArray("channels").let { array ->
                        (0 until (array?.length() ?: 0))
                            .map { array!!.getJSONObject(it) }
                            .map { it.getString("pkg") to it.getString("id") }
                            .toSet()
                    },
                priorityConversations = root.optBoolean("priority_conversations", false),
                skipOrganized = root.optBoolean("skip_organized", true),
            )
        }

        private fun JSONArray?.toStringList(): List<String> =
            (0 until (this?.length() ?: 0))
                .map { sanitizeText(this!!.getString(it)) }
                .filter { it.isNotEmpty() }

        private fun containsAny(texts: List<String>, words: List<String>): Boolean =
            words.any { word -> texts.any { containsWord(it, word) } }

        private fun containsWord(text: String, word: String): Boolean {
            var start = text.indexOf(word, ignoreCase = true)
            while (start >= 0) {
                val end = start + word.length
                if (isBoundary(text, start) && isBoundary(text, end)) return true
                start = text.indexOf(word, start + 1, ignoreCase = true)
            }
            return false
        }

        private fun isBoundary(text: String, index: Int): Boolean =
            index == 0 ||
                index == text.length ||
                !(isSpacedWordChar(text[index - 1]) && isSpacedWordChar(text[index]))

        private fun isSpacedWordChar(c: Char): Boolean =
            c < FIRST_UNSPACED_CHAR && c.isLetterOrDigit()
    }
}
