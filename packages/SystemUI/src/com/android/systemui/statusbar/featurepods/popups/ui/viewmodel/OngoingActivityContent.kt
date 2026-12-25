/* Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.systemui.statusbar.featurepods.popups.ui.viewmodel

internal data class OngoingActivityContent(
    val chipText: String?,
    val title: String,
    val text: String,
)

internal fun ongoingActivityContent(
    shortText: String,
    title: String,
    text: String,
    appName: String,
    progress: Float?,
    indeterminate: Boolean,
): OngoingActivityContent {
    val short = shortText.trim().takeIf { it.isNotEmpty() }
    val body = text.trim()
    val popupTitle = title.trim().ifBlank { body.ifBlank { appName } }
    return OngoingActivityContent(
        chipText =
            short
                ?: when {
                    indeterminate -> null
                    progress != null -> "${(progress.coerceIn(0f, 1f) * 100).toInt()}%"
                    else -> popupTitle
                },
        title = popupTitle,
        text = body.takeUnless { it == popupTitle }.orEmpty(),
    )
}
