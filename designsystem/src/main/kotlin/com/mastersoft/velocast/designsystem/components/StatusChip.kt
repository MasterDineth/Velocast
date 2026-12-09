package com.mastersoft.velocast.designsystem.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.designsystem.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme

private val StatusIconSize = 16.dp

/**
 * High-level readiness states shown on cards and headers.
 */
enum class DeviceStatus {
    Ready,
    NeedsAttention,
    Offline,
    Connecting
}

@Immutable
internal data class StatusVisuals(
    val containerColor: Color,
    val contentColor: Color,
    @DrawableRes val iconRes: Int,
    @StringRes val labelRes: Int
)

@Composable
internal fun statusVisualsFor(status: DeviceStatus): StatusVisuals = when (status) {
    DeviceStatus.Ready -> StatusVisuals(
        containerColor = VeloCastTheme.colors.successContainer,
        contentColor = VeloCastTheme.colors.onSuccessContainer,
        iconRes = VeloCastIcons.CheckCircle,
        labelRes = R.string.vc_status_ready
    )

    DeviceStatus.NeedsAttention -> StatusVisuals(
        containerColor = VeloCastTheme.colors.warningContainer,
        contentColor = VeloCastTheme.colors.onWarningContainer,
        iconRes = VeloCastIcons.Warning,
        labelRes = R.string.vc_status_needs_attention
    )

    DeviceStatus.Offline -> StatusVisuals(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        iconRes = VeloCastIcons.CloudOff,
        labelRes = R.string.vc_status_offline
    )

    DeviceStatus.Connecting -> StatusVisuals(
        containerColor = VeloCastTheme.colors.infoContainer,
        contentColor = VeloCastTheme.colors.onInfoContainer,
        iconRes = VeloCastIcons.Sync,
        labelRes = R.string.vc_status_connecting
    )
}

/**
 * Compact chip conveying [DeviceStatus] with icon + text + semantic colour.
 */
@Composable
fun StatusChip(status: DeviceStatus, modifier: Modifier = Modifier) {
    val visuals = statusVisualsFor(status)
    val label = stringResource(visuals.labelRes)
    Surface(
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = label
        },
        shape = CircleShape,
        color = visuals.containerColor,
        contentColor = visuals.contentColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.xs, vertical = Spacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            Icon(
                painter = painterResource(visuals.iconRes),
                contentDescription = null,
                modifier = Modifier.size(StatusIconSize)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}
