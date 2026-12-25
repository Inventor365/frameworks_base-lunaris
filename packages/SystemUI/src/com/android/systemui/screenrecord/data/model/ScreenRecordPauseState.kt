package com.android.systemui.screenrecord.data.model

data class ScreenRecordPauseState
@JvmOverloads
constructor(
    val canPause: Boolean = false,
    val pausedAtMs: Long? = null,
    val totalPausedMs: Long = 0L,
) {
    val isPaused: Boolean
        get() = pausedAtMs != null

    fun pausedAt(nowMs: Long): ScreenRecordPauseState =
        if (isPaused) this else copy(pausedAtMs = nowMs)

    fun resumedAt(nowMs: Long): ScreenRecordPauseState =
        if (pausedAtMs == null) this
        else copy(pausedAtMs = null, totalPausedMs = totalPausedMs + nowMs - pausedAtMs)

    fun activeTimeAt(nowMs: Long): Long = (pausedAtMs ?: nowMs) - totalPausedMs
}
