/*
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

package com.android.systemui.statusbar.featurepods.popups.ui.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.android.systemui.screenrecord.ScreenRecordCameraFrame
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun ScreenRecordCameraPreview(
    frames: StateFlow<ScreenRecordCameraFrame?>?,
    shape: Shape,
    modifier: Modifier = Modifier,
) {
    val latestFrame = frames?.collectAsState()
    Canvas(modifier.clip(shape).background(iosNeutralContainer())) {
        val frame = latestFrame?.value ?: return@Canvas
        val image = frame.bitmap.asImageBitmap()
        val isSideways = frame.rotationDegrees % 180 != 0f
        val width = if (isSideways) size.height else size.width
        val height = if (isSideways) size.width else size.height
        val scale = max(width / image.width, height / image.height)
        val source =
            IntSize(
                (width / scale).roundToInt().coerceIn(1, image.width),
                (height / scale).roundToInt().coerceIn(1, image.height),
            )
        rotate(frame.rotationDegrees) {
            drawImage(
                image = image,
                srcOffset =
                    IntOffset((image.width - source.width) / 2, (image.height - source.height) / 2),
                srcSize = source,
                dstOffset =
                    IntOffset(
                        ((size.width - width) / 2).roundToInt(),
                        ((size.height - height) / 2).roundToInt(),
                    ),
                dstSize = IntSize(width.roundToInt(), height.roundToInt()),
            )
        }
    }
}
