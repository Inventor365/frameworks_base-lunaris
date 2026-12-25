package com.android.systemui.screenrecord.data.model

data class ScreenRecordControlState
@JvmOverloads
constructor(val isAudioMuted: Boolean? = null, val isCameraOn: Boolean? = null)
