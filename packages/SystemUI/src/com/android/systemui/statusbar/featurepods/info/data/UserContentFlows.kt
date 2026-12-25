/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.featurepods.info.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.Uri
import android.os.UserHandle
import android.util.Log
import com.android.systemui.broadcast.BroadcastDispatcher
import com.android.systemui.settings.UserTracker
import com.android.systemui.utils.coroutines.flow.conflatedCallbackFlow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow

private const val TAG = "UserContentFlows"

/** Emits when the content behind [uris] may have changed, including for a new or unlocked user. */
internal fun userContentChanges(
    context: Context,
    broadcastDispatcher: BroadcastDispatcher,
    userTracker: UserTracker,
    vararg uris: Uri,
): Flow<Unit> = conflatedCallbackFlow {
    val resolver = context.contentResolver
    val observer =
        object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }

    // Throws while the provider is not available, which it may not be before the user is unlocked
    fun observe() {
        resolver.unregisterContentObserver(observer)
        try {
            for (uri in uris) {
                resolver.registerContentObserver(uri, true, observer, UserHandle.USER_ALL)
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Provider is not available", e)
        }
    }

    val userCallback =
        object : UserTracker.Callback {
            override fun onUserChanged(newUser: Int, userContext: Context) {
                observe()
                trySend(Unit)
            }
        }
    val unlockReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                observe()
                trySend(Unit)
            }
        }

    observe()
    userTracker.addCallback(userCallback, context.mainExecutor)
    broadcastDispatcher.registerReceiver(
        unlockReceiver,
        IntentFilter(Intent.ACTION_USER_UNLOCKED),
        context.mainExecutor,
        UserHandle.ALL,
    )
    trySend(Unit)
    awaitClose {
        broadcastDispatcher.unregisterReceiver(unlockReceiver)
        userTracker.removeCallback(userCallback)
        resolver.unregisterContentObserver(observer)
    }
}

/** Emits every minute while the device is awake, and when the clock is changed. */
internal fun minuteTicks(broadcastDispatcher: BroadcastDispatcher): Flow<Unit> =
    broadcastDispatcher.broadcastFlow(
        IntentFilter(Intent.ACTION_TIME_TICK).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
    )
