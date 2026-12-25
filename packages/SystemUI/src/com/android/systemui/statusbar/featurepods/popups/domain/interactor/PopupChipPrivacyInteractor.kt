/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.featurepods.popups.domain.interactor

import android.app.Notification
import android.os.UserHandle
import com.android.systemui.dagger.qualifiers.Main
import com.android.systemui.statusbar.NotificationLockscreenUserManager
import com.android.systemui.statusbar.NotificationLockscreenUserManager.NotificationStateChangedListener
import com.android.systemui.statusbar.NotificationLockscreenUserManager.REDACTION_TYPE_NONE
import com.android.systemui.statusbar.featurepods.popups.ui.model.PopupChipModel
import com.android.systemui.statusbar.featurepods.popups.ui.model.PopupContentModel
import com.android.systemui.statusbar.featurepods.popups.ui.model.SystemEventKind
import com.android.systemui.statusbar.notification.collection.NotificationEntry
import com.android.systemui.statusbar.notification.collection.notifcollection.CommonNotifCollection
import com.android.systemui.statusbar.notification.collection.notifcollection.NotifCollectionListener
import com.android.systemui.statusbar.policy.KeyguardStateController
import com.android.systemui.statusbar.policy.SensitiveNotificationProtectionController
import com.axion.applocker.AxAppLockerHelper
import java.util.concurrent.Executor
import javax.inject.Inject
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

enum class PopupChipVisibility {
    Full,
    Redacted,
    IconOnly,
    Hidden,
}

class PopupChipPrivacyInteractor
@Inject
constructor(
    private val appLocker: AxAppLockerHelper,
    private val sensitiveProtection: SensitiveNotificationProtectionController,
    private val lockscreenUserManager: NotificationLockscreenUserManager,
    private val keyguardStateController: KeyguardStateController,
    private val notifCollection: CommonNotifCollection,
    @Main private val mainExecutor: Executor,
) {
    val isKeyguardShowing: Boolean
        get() = keyguardStateController.isShowing && !keyguardStateController.isKeyguardGoingAway

    val changes: Flow<Unit> =
        callbackFlow {
                val appLockListener = Runnable { trySend(Unit) }
                val sensitiveListener = Runnable { mainExecutor.execute { trySend(Unit) } }
                val notificationStateListener = NotificationStateChangedListener { trySend(Unit) }
                val keyguardCallback =
                    object : KeyguardStateController.Callback {
                        override fun onKeyguardShowingChanged() {
                            trySend(Unit)
                        }

                        override fun onKeyguardGoingAwayChanged() {
                            trySend(Unit)
                        }
                    }
                val collectionListener =
                    object : NotifCollectionListener {
                        override fun onEntryAdded(entry: NotificationEntry) {
                            trySend(Unit)
                        }

                        override fun onEntryUpdated(entry: NotificationEntry) {
                            trySend(Unit)
                        }
                    }
                appLocker.addRefreshListener(appLockListener)
                sensitiveProtection.registerSensitiveStateListener(sensitiveListener)
                lockscreenUserManager.addNotificationStateChangedListener(notificationStateListener)
                keyguardStateController.addCallback(keyguardCallback)
                notifCollection.addCollectionListener(collectionListener)
                trySend(Unit)
                awaitClose {
                    appLocker.removeRefreshListener(appLockListener)
                    sensitiveProtection.unregisterSensitiveStateListener(sensitiveListener)
                    lockscreenUserManager.removeNotificationStateChangedListener(
                        notificationStateListener
                    )
                    keyguardStateController.removeCallback(keyguardCallback)
                    notifCollection.removeCollectionListener(collectionListener)
                }
            }
            .conflate()

    fun visibilityOf(
        chip: PopupChipModel.Shown,
        isLocked: Boolean,
        hideContentWhenLocked: Boolean,
    ): PopupChipVisibility {
        val key = chip.sourceNotificationKey
        val kind = (chip.popupContent as? PopupContentModel.SystemEvent)?.kind
        val isAlarmNotification =
            (chip.popupContent as? PopupContentModel.Alarm)?.model?.triggerTimeMs == 0L
        if (
            key == null &&
                !isAlarmNotification &&
                kind != SystemEventKind.Timer &&
                kind != SystemEventKind.Recording
        ) {
            return PopupChipVisibility.Full
        }

        val userId =
            chip.sourceUserId?.takeUnless { it == UserHandle.USER_ALL }
                ?: lockscreenUserManager.currentUserId
        val entry = key?.let(notifCollection::getEntry)
        val isPublic = lockscreenUserManager.isLockscreenPublicMode(userId)

        if (isLocked && kind != SystemEventKind.Call) {
            if (isPublic && entry?.isSecret == true) return PopupChipVisibility.Hidden
            if (hideContentWhenLocked) {
                if (key != null) return PopupChipVisibility.IconOnly
                if (isAlarmNotification) return PopupChipVisibility.Redacted
            }
            if (
                key != null &&
                    isPublic &&
                    (entry == null ||
                        lockscreenUserManager.getRedactionType(entry) != REDACTION_TYPE_NONE)
            ) {
                return PopupChipVisibility.Redacted
            }
        }

        val isRedacted =
            (isPublic && lockscreenUserManager.needsSeparateWorkChallenge(userId)) ||
                chip.sourcePackageName?.let { appLocker.needsAuth(it, userId) } == true ||
                isHiddenFromScreenShare(key, entry, isAlarmNotification)
        return if (isRedacted) PopupChipVisibility.Redacted else PopupChipVisibility.Full
    }

    private fun isHiddenFromScreenShare(
        key: String?,
        entry: NotificationEntry?,
        isAlarmNotification: Boolean,
    ): Boolean {
        if (!sensitiveProtection.isSensitiveStateActive) return false
        if (key == null) return isAlarmNotification
        return entry == null || sensitiveProtection.shouldProtectNotification(entry)
    }

    private val NotificationEntry.isSecret: Boolean
        get() =
            sbn.notification.visibility == Notification.VISIBILITY_SECRET ||
                ranking.lockscreenVisibilityOverride == Notification.VISIBILITY_SECRET
}
