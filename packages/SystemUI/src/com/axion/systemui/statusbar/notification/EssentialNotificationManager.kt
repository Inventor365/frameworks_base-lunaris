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

import android.app.NotificationChannel
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.ContactsContract
import android.provider.Settings
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import android.util.Log
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.dagger.qualifiers.Background
import com.android.systemui.statusbar.NotificationLockscreenUserManager
import com.android.systemui.statusbar.policy.KeyguardStateController
import java.util.WeakHashMap
import java.util.concurrent.Executor
import javax.inject.Inject
import org.json.JSONException

enum class EssentialMatch {
    NONE,
    CONTACT,
    RULE,
}

@SysUISingleton
class EssentialNotificationManager @Inject constructor(
    @Application private val context: Context,
    private val lockscreenUserManager: NotificationLockscreenUserManager,
    private val keyguardStateController: KeyguardStateController,
    @Background private val backgroundExecutor: Executor,
) {
    companion object {
        private const val TAG = "EssentialNotificationManager"
        private const val KEY_ESSENTIAL_PACKAGES = "essential_app_list"
        private const val KEY_ESSENTIAL_RULES = "essential_rules"
        private const val KEY_ESSENTIAL_CONTACTS = Settings.Secure.ESSENTIAL_CONTACT_LIST
        private const val KEY_CONTACTS_INCLUDE_GROUPS = "essential_contacts_include_groups"
        private const val CONTACTS_REFRESH_DEBOUNCE_MS = 500L
    }

    fun interface OnEssentialPackagesChangedListener {
        fun onEssentialPackagesChanged()
    }

    private class CachedMatch(val ranking: Ranking?, val match: EssentialMatch)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val essentialContactsUri = Settings.Secure.getUriFor(KEY_ESSENTIAL_CONTACTS)
    private val refreshContactsRunnable = Runnable { refreshContacts() }
    private val inheritPackages = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b",
        "com.google.android.apps.messaging",
        "org.telegram.messenger",
        "com.facebook.orca"
    )
    private val listeners = mutableSetOf<OnEssentialPackagesChangedListener>()

    private val matchCache = WeakHashMap<StatusBarNotification, CachedMatch>()

    private val inheritableNotifications = mutableMapOf<String, EssentialNotification>()

    private var essentialPackages: Set<String> = emptySet()
    private var rules = EssentialRules()
    private var contacts: List<EssentialContact> = emptyList()
    private var contactIndex = ContactMatchIndex.EMPTY
    private var contactsResolved = false
    private var includeGroupConversations = false

    private var currentUserId = lockscreenUserManager.currentUserId

    private val hasCriteria: Boolean
        get() = essentialPackages.isNotEmpty() || rules.canMatch || !contactIndex.isEmpty

    init {
        lockscreenUserManager.addUserChangedListener(
            object : NotificationLockscreenUserManager.UserChangedListener {
                override fun onUserChanged(userId: Int) = setCurrentUserId(userId)
            }
        )
        keyguardStateController.addCallback(object : KeyguardStateController.Callback {
            override fun onKeyguardShowingChanged() {
                if (!keyguardStateController.isShowing && !contactsResolved) {
                    scheduleContactsRefresh()
                }
            }
        })
        val settingsObserver = SettingsObserver()
        for (key in listOf(
            KEY_ESSENTIAL_PACKAGES,
            KEY_ESSENTIAL_RULES,
            KEY_ESSENTIAL_CONTACTS,
            KEY_CONTACTS_INCLUDE_GROUPS,
        )) {
            context.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(key),
                false,
                settingsObserver,
                UserHandle.USER_ALL
            )
        }
        try {
            context.contentResolver.registerContentObserver(
                ContactsContract.Contacts.CONTENT_URI,
                true,
                ContactsObserver(),
                UserHandle.USER_ALL
            )
        } catch (e: SecurityException) {
            Log.w(TAG, "No contacts provider to observe", e)
        }
        loadRules()
        loadContacts()
        Log.d(TAG, "Initialized with userId: $currentUserId")
    }

    private fun getSecureString(key: String): String? =
        Settings.Secure.getStringForUser(context.contentResolver, key, currentUserId)

    private fun loadRules() {
        essentialPackages = getSecureString(KEY_ESSENTIAL_PACKAGES)
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            ?: emptySet()
        rules = try {
            EssentialRules.parse(getSecureString(KEY_ESSENTIAL_RULES))
        } catch (e: JSONException) {
            Log.e(TAG, "Invalid essential rules", e)
            EssentialRules()
        }
        includeGroupConversations = Settings.Secure.getIntForUser(
            context.contentResolver,
            KEY_CONTACTS_INCLUDE_GROUPS,
            0,
            currentUserId
        ) == 1
    }

    private fun loadContacts() {
        contacts = try {
            EssentialContact.parseList(getSecureString(KEY_ESSENTIAL_CONTACTS))
        } catch (e: JSONException) {
            Log.e(TAG, "Invalid essential contacts", e)
            emptyList()
        }
        contactIndex = ContactMatchIndex.fromSaved(contacts)
        contactsResolved = false
        scheduleContactsRefresh()
    }

    private fun scheduleContactsRefresh() {
        mainHandler.removeCallbacks(refreshContactsRunnable)
        if (contacts.isNotEmpty()) {
            mainHandler.postDelayed(refreshContactsRunnable, CONTACTS_REFRESH_DEBOUNCE_MS)
        }
    }

    private fun refreshContacts() {
        val savedContacts = contacts
        val userId = currentUserId
        backgroundExecutor.execute {
            val index = try {
                val userContext = context.createContextAsUser(UserHandle.of(userId), 0)
                ContactMatchIndex.fromProvider(userContext.contentResolver, savedContacts)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Unable to read essential contacts", e)
                null
            } ?: return@execute
            mainHandler.post {
                if (contacts !== savedContacts || currentUserId != userId) return@post
                contactsResolved = true
                if (index != contactIndex) {
                    contactIndex = index
                    onCriteriaChanged()
                }
            }
        }
    }

    private fun onCriteriaChanged() {
        matchCache.clear()
        listeners.forEach { it.onEssentialPackagesChanged() }
    }

    fun addOnEssentialPackagesChangedListener(listener: OnEssentialPackagesChangedListener) {
        listeners.add(listener)
    }

    fun getMatch(sbn: StatusBarNotification, ranking: Ranking?): EssentialMatch {
        if (!hasCriteria) return EssentialMatch.NONE
        matchCache[sbn]?.let { if (it.ranking === ranking) return it.match }
        val match = computeMatch(EssentialNotification(sbn, ranking))
        matchCache[sbn] = CachedMatch(ranking, match)
        return match
    }

    private fun computeMatch(notification: EssentialNotification): EssentialMatch {
        if (notification.isBubbleNotification()) return EssentialMatch.NONE
        val key = notification.key
        if (key == null || notification.packageName !in inheritPackages) {
            return calculateMatch(notification, inheritFrom = null)
        }
        if (!notification.hasSenderMetadata()) {
            return calculateMatch(notification, inheritFrom = inheritableNotifications[key])
        }
        val match = calculateMatch(notification, inheritFrom = null)
        if (match == EssentialMatch.NONE) {
            inheritableNotifications.remove(key)
        } else {
            inheritableNotifications[key] = notification
        }
        return match
    }

    private fun calculateMatch(
        notification: EssentialNotification,
        inheritFrom: EssentialNotification?,
    ): EssentialMatch {
        if (!notification.hasNotificationContent()) return EssentialMatch.NONE
        if (rules.matchesExcludedKeyword(notification.contents)) return EssentialMatch.NONE
        if (matchesRule(notification)) return EssentialMatch.RULE
        val isOrganized = rules.skipOrganized &&
            notification.channelId in NotificationChannel.SYSTEM_RESERVED_IDS
        if (!isOrganized && notification.packageName in essentialPackages) {
            return EssentialMatch.RULE
        }
        if (matchesContact(notification)) return EssentialMatch.CONTACT
        if (!isOrganized && inheritFrom != null) {
            return calculateMatch(inheritFrom, inheritFrom = null)
        }
        return EssentialMatch.NONE
    }

    private fun matchesRule(notification: EssentialNotification): Boolean {
        val pkg = notification.packageName ?: return false
        val originalChannelId = notification.sbn?.notification?.channelId
        return (originalChannelId != null && (pkg to originalChannelId) in rules.channels) ||
            (rules.priorityConversations &&
                notification.notificationChannel?.isImportantConversation == true) ||
            rules.matchesPerson(notification.senderInfos) ||
            rules.matchesPerson(listOfNotNull(notification.conversationTitle)) ||
            rules.matchesKeyword(notification.contents)
    }

    private fun matchesContact(notification: EssentialNotification): Boolean {
        if (contactIndex.isEmpty) return false
        if (notification.sbn?.notification?.isGroupSummary == true) return false
        if (notification.isGroupConversation && !includeGroupConversations) return false

        val useMessageSenders = notification.isGroupConversation &&
            (notification.messageSenderUris.isNotEmpty() ||
                notification.messageSenderNames.isNotEmpty())
        val uris =
            if (useMessageSenders) notification.messageSenderUris else notification.personUris
        val names =
            if (useMessageSenders) notification.messageSenderNames else notification.senderInfos
        val sameUser = notification.userId == currentUserId
        return uris.any { contactIndex.matchesUri(it, sameUser) } ||
            names.any { contactIndex.matchesSender(it) }
    }

    fun onNotificationRemoved(key: String) {
        inheritableNotifications.remove(key)
    }

    private fun setCurrentUserId(userId: Int) {
        if (currentUserId == userId) return
        currentUserId = userId
        inheritableNotifications.clear()
        loadRules()
        loadContacts()
        onCriteriaChanged()
    }

    private inner class SettingsObserver : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            if (uri == essentialContactsUri) loadContacts() else loadRules()
            onCriteriaChanged()
        }
    }

    private inner class ContactsObserver : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            scheduleContactsRefresh()
        }
    }
}
