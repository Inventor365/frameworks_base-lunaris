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

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Person
import android.net.Uri
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.text.TextUtils

class EssentialNotification {

    companion object {
        private val NEED_CREATE_CONVERSATION_CHANNEL_PACKAGES = setOf(
            "com.snapchat.android",
            "com.whatsapp",
            "com.whatsapp.w4b",
            "com.skype.raider",
            "jp.naver.line.android",
            "com.kakao.talk"
        )

        private const val EXTRA_TITLE = "android.title"
        private const val EXTRA_TEXT = "android.text"
        private const val EXTRA_SUB_TEXT = "android.subText"
        private const val EXTRA_BIG_TEXT = "android.bigText"
        private const val EXTRA_CONVERSATION_TITLE = "android.conversationTitle"
        private const val EXTRA_MESSAGES = "android.messages"
        private const val EXTRA_TEXT_LINES = "android.textLines"

        private val CALL_CATEGORIES = setOf(
            Notification.CATEGORY_CALL,
            Notification.CATEGORY_MISSED_CALL,
            Notification.CATEGORY_VOICEMAIL
        )
        private val CALL_CHANNEL_HINTS = listOf("call", "voicemail")
        private val CALL_PACKAGE_HINTS = listOf("dialer", "telecom", "incallui")
        private val CALL_DETAIL_DELIMITERS = charArrayOf('·', '•', '\n')

        @JvmStatic
        fun isNeedCreateConversationChannel(packageName: String): Boolean {
            return packageName in NEED_CREATE_CONVERSATION_CHANNEL_PACKAGES
        }
    }

    var sbn: StatusBarNotification? = null
        private set
    var notificationChannel: NotificationChannel? = null
        private set
    var ranking: NotificationListenerService.Ranking? = null
        private set
    var key: String? = null
        private set
    var packageName: String? = null
        private set
    var channelId: String? = null
        private set
    var ringtone: String? = null
        private set
    var userId: Int = 0
        private set
    var isGroupSummaryNotification: Boolean = false
        private set
    var isGroupConversation: Boolean = false
        private set
    var conversationTitle: String? = null
        private set
    val contents: MutableList<String> = mutableListOf()
    val senderInfos: MutableList<String> = mutableListOf()
    val personUris: MutableSet<String> = mutableSetOf()
    val messageSenderNames: MutableSet<String> = mutableSetOf()
    val messageSenderUris: MutableSet<String> = mutableSetOf()

    constructor(sbn: StatusBarNotification, ranking: NotificationListenerService.Ranking?) {
        this.sbn = sbn
        this.ranking = ranking
        userId = sbn.user.identifier
        packageName = sbn.packageName
        key = sbn.key
        updateNotificationChannel(ranking?.channel)
        fillContentsAndSender(sbn.notification)
        ranking?.conversationShortcutInfo?.let { shortcut ->
            fillSender(shortcut.label)
            shortcut.persons?.forEach { fillPerson(it) }
        }
    }

    constructor(key: String?) {
        this.key = key
    }

    private fun fillContentsAndSender(notification: Notification) {
        val bundle = notification.extras ?: return
        fillContentAndSender(bundle.getCharSequence(EXTRA_TITLE, null))
        fillContent(bundle.getCharSequence(EXTRA_TEXT, null))
        fillContent(bundle.getCharSequence(EXTRA_SUB_TEXT, null))
        fillContent(bundle.getCharSequence(EXTRA_BIG_TEXT, null))

        if (isCallNotification(notification, bundle)) {
            for (extra in listOf(EXTRA_TITLE, EXTRA_TEXT, EXTRA_SUB_TEXT, EXTRA_BIG_TEXT)) {
                fillCallSender(bundle.getCharSequence(extra, null))
            }
        }

        fillPerson(bundle.getParcelable(Notification.EXTRA_CALL_PERSON, Person::class.java))
        bundle.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST, Person::class.java)
            ?.forEach { fillPerson(it) }
        @Suppress("DEPRECATION")
        bundle.getStringArray(Notification.EXTRA_PEOPLE)?.forEach { uri ->
            uri?.let { personUris.add(it) }
        }

        @Suppress("DEPRECATION")
        (bundle.get(EXTRA_MESSAGES) as? Array<*>)?.forEach { msg ->
            (msg as? Bundle)?.let { msgBundle ->
                val person = msgBundle.getParcelable("sender_person", Person::class.java)
                val name = sanitizeText(person?.name ?: msgBundle.getCharSequence("sender"))
                if (name.isNotEmpty()) {
                    senderInfos.add(name)
                    messageSenderNames.add(name)
                }
                person?.uri?.let {
                    personUris.add(it)
                    messageSenderUris.add(it)
                }
                fillContent(msgBundle.getCharSequence("text"))
            }
        }

        val title = sanitizeText(bundle.getCharSequence(EXTRA_CONVERSATION_TITLE, null))
            .takeIf { it.isNotEmpty() }
        conversationTitle = title
        isGroupConversation =
            if (bundle.containsKey(Notification.EXTRA_IS_GROUP_CONVERSATION)) {
                bundle.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
            } else {
                title != null && messageSenderNames.any { !it.equals(title, ignoreCase = true) }
            }
        if (!isGroupConversation) fillSender(title)
    }

    private fun isCallNotification(notification: Notification, extras: Bundle): Boolean {
        return notification.category in CALL_CATEGORIES ||
            extras.containsKey(Notification.EXTRA_CALL_PERSON) ||
            extras.containsKey(Notification.EXTRA_CALL_TYPE) ||
            CALL_CHANNEL_HINTS.any { channelId?.contains(it, ignoreCase = true) == true } ||
            CALL_PACKAGE_HINTS.any { packageName?.contains(it, ignoreCase = true) == true }
    }

    private fun fillCallSender(charSequence: CharSequence?) {
        charSequence?.split(*CALL_DETAIL_DELIMITERS)?.forEach { fillSender(it) }
    }

    private fun fillPerson(person: Person?) {
        fillSender(person?.name)
        person?.uri?.let { personUris.add(it) }
    }

    private fun fillSender(charSequence: CharSequence?) {
        sanitizeText(charSequence).takeIf { it.isNotEmpty() }?.let { senderInfos.add(it) }
    }

    private fun fillContent(charSequence: CharSequence?) {
        sanitizeText(charSequence).takeIf { it.isNotEmpty() }?.let { contents.add(it) }
    }

    private fun fillContentAndSender(charSequence: CharSequence?) {
        fillContent(charSequence)
        fillSender(charSequence)
    }

    fun hasSenderMetadata(): Boolean = senderInfos.isNotEmpty() || personUris.isNotEmpty()

    private fun updateNotificationChannel(channel: NotificationChannel?) {
        notificationChannel = channel
        channel?.let {
            channelId = it.id
            ringtone = when {
                it.sound != null && it.sound != Uri.EMPTY -> it.sound.toString()
                it.sound == null -> "null"
                else -> null
            }
        } ?: run {
            channelId = null
        }
    }

    fun canBeEssentialNotification(): Boolean {
        return isImportantNotification() && ringtone != null && hasNotificationContent()
    }

    fun hasNotificationContent(): Boolean {
        if (!isGroupSummaryNotification) return true
        return sbn?.notification?.extras?.containsKey(EXTRA_TEXT_LINES) == true
    }

    fun isBubbleNotification(): Boolean {
        return sbn?.notification?.let { (it.flags and Notification.FLAG_BUBBLE) != 0 } ?: false
    }

    fun isImportantNotification(): Boolean {
        return notificationChannel?.importance?.let { it >= NotificationManager.IMPORTANCE_DEFAULT } ?: false
    }

    fun getName(): CharSequence {
        ranking?.conversationShortcutInfo?.label?.let { return it }
        sbn?.notification?.extras?.let { extras ->
            var name = extras.getCharSequence(EXTRA_CONVERSATION_TITLE)
            if (TextUtils.isEmpty(name)) {
                name = extras.getCharSequence(EXTRA_TITLE)
            }
            if (!TextUtils.isEmpty(name)) return name!!
        }
        return "fallback"
    }
}
