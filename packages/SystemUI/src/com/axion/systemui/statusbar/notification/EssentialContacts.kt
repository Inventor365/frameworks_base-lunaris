/*
 * Copyright (C) 2025-2026 AxionOS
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
package com.axion.systemui.statusbar.notification

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Contacts
import android.telephony.PhoneNumberUtils
import org.json.JSONArray
import org.json.JSONException

internal fun sanitizeText(input: CharSequence?): String {
    if (input.isNullOrEmpty()) return ""
    val raw = input.toString()
    val sb = StringBuilder(raw.length)
    var i = 0
    while (i < raw.length) {
        val cp = raw.codePointAt(i)
        i += Character.charCount(cp)
        if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
            if (sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
            continue
        }
        val type = Character.getType(cp)
        if (type != Character.FORMAT.toInt() && type != Character.CONTROL.toInt()) {
            sb.appendCodePoint(cp)
        }
    }
    return sb.trimEnd().toString()
}

data class EssentialContact(
    val lookupKey: String,
    val displayName: String,
    val phones: List<String>,
    val emails: List<String>,
) {
    companion object {
        @Throws(JSONException::class)
        fun parseList(json: String?): List<EssentialContact> {
            if (json.isNullOrBlank()) return emptyList()
            val array = JSONArray(json)
            return (0 until array.length()).map {
                val contact = array.getJSONObject(it)
                EssentialContact(
                    lookupKey = contact.optString("k"),
                    displayName = contact.optString("n"),
                    phones = contact.optJSONArray("p").toStringList(),
                    emails = contact.optJSONArray("e").toStringList(),
                )
            }
        }

        private fun JSONArray?.toStringList(): List<String> =
            (0 until (this?.length() ?: 0)).map { this!!.getString(it) }
    }
}

data class ContactMatchIndex(
    private val lookupKeys: Set<String>,
    private val contactIds: Set<Long>,
    private val names: Set<String>,
    private val emails: Set<String>,
    private val phones: Set<String>,
) {
    val isEmpty: Boolean
        get() =
            lookupKeys.isEmpty() &&
                contactIds.isEmpty() &&
                names.isEmpty() &&
                emails.isEmpty() &&
                phones.isEmpty()

    fun matchesUri(uriString: String, sameUser: Boolean): Boolean {
        val uri = Uri.parse(uriString)
        return when (uri.scheme?.lowercase()) {
            "tel" -> matchesPhone(sanitizeText(uri.schemeSpecificPart))
            "mailto" -> sanitizeText(uri.schemeSpecificPart).lowercase() in emails
            "content" -> matchesContactUri(uri, sameUser)
            else -> false
        }
    }

    private fun matchesContactUri(uri: Uri, sameUser: Boolean): Boolean {
        if (uri.authority != ContactsContract.AUTHORITY && uri.authority != "contacts") return false
        val segments = uri.pathSegments

        val lookupKey = segments.getOrNull(segments.indexOf("lookup") + 1)
        if ("lookup" in segments && lookupKey != null) {
            if (lookupKey in lookupKeys) return true
            if (lookupKeySegments(lookupKey).any { it in lookupKeys }) return true
        }
        if ("phone_lookup" in segments) {
            val phone = segments.getOrNull(segments.indexOf("phone_lookup") + 1)
            return matchesPhone(sanitizeText(phone))
        }
        return sameUser &&
            "contacts" in segments &&
            segments.last().toLongOrNull()?.let { it in contactIds } == true
    }

    fun matchesSender(sender: String): Boolean {
        val lower = sender.lowercase()
        if (lower in names || lower in emails) return true

        if (sender.endsWith(')')) {
            if (sender.replace(TRAILING_COUNT_REGEX, "").lowercase() in names) return true
        }
        ANGLE_EMAIL_REGEX.matchEntire(lower)?.let {
            val (name, email) = it.destructured
            if (name in names || email in emails) return true
        }
        if (phones.isEmpty()) return false
        if (sender.none { it.isLetter() } && matchesPhone(sender)) return true
        return EMBEDDED_PHONE_REGEX.findAll(sender).any { matchesPhone(it.value) }
    }

    private fun matchesPhone(candidate: String): Boolean =
        candidate.count { it.isDigit() } >= MIN_PHONE_DIGITS &&
            phones.any { phoneNumbersMatch(it, candidate) }

    private class Builder {
        val lookupKeys = mutableSetOf<String>()
        val contactIds = mutableSetOf<Long>()
        val names = mutableSetOf<String>()
        val emails = mutableSetOf<String>()
        val phones = mutableSetOf<String>()

        fun addLookupKey(key: String?) {
            if (key.isNullOrEmpty()) return
            val decoded = Uri.decode(key)
            lookupKeys.add(decoded)
            lookupKeys.addAll(lookupKeySegments(decoded))
        }

        fun addName(name: String?) = names.addIfNotEmpty(sanitizeText(name).lowercase())

        fun addEmail(email: String?) = emails.addIfNotEmpty(sanitizeText(email).lowercase())

        fun addPhone(phone: String?) = phones.addIfNotEmpty(sanitizeText(phone))

        fun addSaved(contact: EssentialContact) {
            addLookupKey(contact.lookupKey)
            addName(contact.displayName)
            contact.phones.forEach { addPhone(it) }
            contact.emails.forEach { addEmail(it) }
        }

        fun addLive(cursor: Cursor) {
            contactIds.add(cursor.getLong(0))
            addLookupKey(cursor.getString(1))
            addName(cursor.getString(2))
            addName(cursor.getString(3))
        }

        fun build() = ContactMatchIndex(lookupKeys, contactIds, names, emails, phones)

        private fun MutableSet<String>.addIfNotEmpty(value: String) {
            if (value.isNotEmpty()) add(value)
        }
    }

    companion object {
        private const val MIN_PHONE_DIGITS = 6
        private const val SQL_IN_BATCH_SIZE = 500
        private val EMBEDDED_PHONE_REGEX = Regex("""\+?\d[\d ()\-./]{4,}\d""")
        private val ANGLE_EMAIL_REGEX = Regex("""(.+?)\s*<([^<>@\s]+@[^<>@\s]+)>""")
        private val TRAILING_COUNT_REGEX = Regex("""\s*\(\d+\)$""")

        private val CONTACT_PROJECTION =
            arrayOf(
                Contacts._ID,
                Contacts.LOOKUP_KEY,
                Contacts.DISPLAY_NAME_PRIMARY,
                Contacts.DISPLAY_NAME_ALTERNATIVE,
            )

        val EMPTY = Builder().build()

        fun fromSaved(contacts: List<EssentialContact>): ContactMatchIndex {
            if (contacts.isEmpty()) return EMPTY
            val builder = Builder()
            contacts.forEach { builder.addSaved(it) }
            return builder.build()
        }

        fun fromProvider(
            resolver: ContentResolver,
            contacts: List<EssentialContact>,
        ): ContactMatchIndex? {
            val builder = Builder()
            val keys = contacts.map { it.lookupKey }.filter { it.isNotEmpty() }.toSet()
            val resolvedKeys = mutableSetOf<String>()

            for (batch in keys.chunked(SQL_IN_BATCH_SIZE)) {
                val cursor =
                    resolver.query(
                        Contacts.CONTENT_URI,
                        CONTACT_PROJECTION,
                        inSelection(Contacts.LOOKUP_KEY, batch.size),
                        batch.toTypedArray(),
                        null,
                    ) ?: return null
                cursor.use {
                    while (it.moveToNext()) {
                        builder.addLive(it)
                        resolvedKeys.add(it.getString(1))
                    }
                }
            }

            for (key in keys - resolvedKeys) {
                val uri = Uri.withAppendedPath(Contacts.CONTENT_LOOKUP_URI, key)
                val cursor =
                    resolver.query(uri, CONTACT_PROJECTION, null, null, null) ?: return null
                cursor.use {
                    if (it.moveToFirst()) {
                        builder.addLive(it)
                        builder.addLookupKey(key)
                        resolvedKeys.add(key)
                    }
                }
            }

            contacts.forEach { if (it.lookupKey !in resolvedKeys) builder.addSaved(it) }

            for (batch in builder.contactIds.chunked(SQL_IN_BATCH_SIZE)) {
                val args = batch.map { it.toString() }.toTypedArray()
                val phoneCursor =
                    resolver.query(
                        Phone.CONTENT_URI,
                        arrayOf(Phone.NUMBER, Phone.NORMALIZED_NUMBER),
                        inSelection(Phone.CONTACT_ID, batch.size),
                        args,
                        null,
                    ) ?: return null
                phoneCursor.use {
                    while (it.moveToNext()) {
                        builder.addPhone(it.getString(0))
                        builder.addPhone(it.getString(1))
                    }
                }
                val emailCursor =
                    resolver.query(
                        Email.CONTENT_URI,
                        arrayOf(Email.ADDRESS),
                        inSelection(Email.CONTACT_ID, batch.size),
                        args,
                        null,
                    ) ?: return null
                emailCursor.use {
                    while (it.moveToNext()) builder.addEmail(it.getString(0))
                }
            }
            return builder.build()
        }

        private fun inSelection(column: String, count: Int): String =
            List(count) { "?" }.joinToString(",", prefix = "$column IN (", postfix = ")")

        private fun lookupKeySegments(key: String): List<String> =
            key.split('.').filter { it.isNotEmpty() }

        private fun phoneNumbersMatch(a: String, b: String): Boolean {
            if (PhoneNumberUtils.compare(a, b)) return true
            val digitsA = a.filter { it.isDigit() }
            val digitsB = b.filter { it.isDigit() }
            if (digitsA.length < MIN_PHONE_DIGITS || digitsB.length < MIN_PHONE_DIGITS) return false
            if (digitsA == digitsB) return true
            if (
                digitsA.length >= 10 &&
                    digitsB.length >= 10 &&
                    digitsA.takeLast(10) == digitsB.takeLast(10)
            ) {
                return true
            }

            val strippedA = digitsA.trimStart('0')
            val strippedB = digitsB.trimStart('0')
            val length = minOf(strippedA.length, strippedB.length)
            if (length >= 7 && strippedA == strippedB) return true
            return length in 8..10 &&
                (digitsA[0] == '0' || digitsB[0] == '0' || a[0] == '+' || b[0] == '+') &&
                strippedA.takeLast(length) == strippedB.takeLast(length)
        }
    }
}
