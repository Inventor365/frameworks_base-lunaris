package com.android.systemui.statusbar.featurepods.popups.ui.compose

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.android.systemui.common.shared.model.Icon as IconModel
import com.android.systemui.res.R
import com.android.systemui.statusbar.featurepods.popups.ui.model.PopupContentModel
import com.android.systemui.statusbar.featurepods.popups.ui.model.RecentAppModel

private const val APPS_PER_ROW = 4
private val AppIconSize = 46.dp

@Composable
internal fun IosRecentAppsPopup(
    model: PopupContentModel.SystemEvent,
    compact: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val apps = if (compact) model.recentApps.take(APPS_PER_ROW) else model.recentApps
    val chipIcon = (model.icon as? IconModel.Loaded)?.drawable
    Column(
        modifier =
            modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .padding(
                    horizontal = if (compact) 16.dp else 20.dp,
                    vertical = if (compact) 16.dp else 18.dp,
                ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = model.title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = iosPrimaryText(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = model.recentApps.size.toString(),
                modifier =
                    Modifier.lunarisBarMorphTarget(LunarisBarMorphSlot.Trailing).semantics {
                        contentDescription = model.text
                    },
                style = MaterialTheme.typography.labelLarge,
                color = iosSecondaryText(),
                maxLines = 1,
            )
        }
        apps.chunked(APPS_PER_ROW).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                row.forEach { app ->
                    RecentAppTile(
                        app = app,
                        isChipIcon = chipIcon != null && app.icon === chipIcon,
                        onOpen = {
                            onDismiss()
                            app.onOpen()
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(APPS_PER_ROW - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun RecentAppTile(
    app: RecentAppModel,
    isChipIcon: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val iconPx = with(LocalDensity.current) { AppIconSize.roundToPx() }
    val icon = remember(app.icon, iconPx) { app.icon?.toBitmap(iconPx, iconPx)?.asImageBitmap() }
    Box(modifier) {
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .height(72.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(iosElevatedContainer())
                    .clickable(role = Role.Button, onClick = onOpen),
            contentAlignment = Alignment.Center,
        ) {
            if (icon != null) {
                Image(
                    bitmap = icon,
                    contentDescription = app.label,
                    modifier =
                        (if (isChipIcon) Modifier.lunarisBarMorphTarget(LunarisBarMorphSlot.Leading)
                            else Modifier)
                            .size(AppIconSize)
                            .clip(CircleShape),
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.Apps,
                    contentDescription = app.label,
                    tint = iosSecondaryText(),
                    modifier = Modifier.size(AppIconSize),
                )
            }
        }
        Box(
            modifier =
                Modifier.align(Alignment.TopEnd)
                    .offset(x = 6.dp, y = (-6).dp)
                    .size(22.dp)
                    .background(LocalLunarisBarColors.current.surface.copy(alpha = 1f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            IosCircleButton(
                icon = Icons.Filled.Close,
                contentDescription =
                    stringResource(R.string.dynamic_island_recent_apps_close, app.label),
                containerColor = IosColors.Red,
                contentColor = Color.White,
                size = 18.dp,
                iconSize = 12.dp,
                onClick = app.onClose,
            )
        }
    }
}
