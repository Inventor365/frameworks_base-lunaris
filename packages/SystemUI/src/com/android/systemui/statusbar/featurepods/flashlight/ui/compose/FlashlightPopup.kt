/*
 * Copyright (C) 2026 The Android Open Source Project
 * Copyright (C) 2024-2026 Lunaris AOSP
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

package com.android.systemui.statusbar.featurepods.flashlight.ui.compose

import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.android.systemui.haptics.slider.compose.ui.SliderHapticsViewModel
import com.android.systemui.statusbar.featurepods.flashlight.shared.model.FlashlightPopupModel
import com.android.systemui.statusbar.featurepods.popups.ui.compose.LunarisBarFlashlightPopup
import com.android.systemui.statusbar.featurepods.popups.ui.compose.PopupSurface

private val PopupShape = RoundedCornerShape(38.dp)

@Composable
fun FlashlightPopup(
    model: FlashlightPopupModel,
    @Suppress("UNUSED_PARAMETER") hapticsViewModelFactory: SliderHapticsViewModel.Factory,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    PopupSurface(
        shape = PopupShape,
        modifier = modifier.widthIn(min = 260.dp, max = if (compact) 360.dp else 320.dp),
    ) {
        LunarisBarFlashlightPopup(model = model, compact = compact)
    }
}
