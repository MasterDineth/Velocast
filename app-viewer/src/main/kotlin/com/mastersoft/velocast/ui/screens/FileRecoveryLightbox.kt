package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.LightboxPreviewUi
import com.mastersoft.velocast.ui.viewmodel.RecoverableMediaKind
import com.mastersoft.velocast.ui.viewmodel.formatByteSize
import com.mastersoft.velocast.ui.viewmodel.formatDurationSeconds
import com.mastersoft.velocast.ui.viewmodel.formatShortTimestamp

private const val MIN_ZOOM = 1f
private const val DOUBLE_TAP_ZOOM = 2.2f
private const val MAX_ZOOM = 4f
private const val LIGHTBOX_BTN_ALPHA = 0.16f
private const val LIGHTBOX_SCRIM_ALPHA = 0.96f
private val TopBtnSize = 40.dp
private val CloseIconSize = 18.dp
private val VideoPlayBadgeSize = 48.dp
private val VideoPlayIconSize = 24.dp

@Composable
internal fun GalleryLightboxOverlay(
    lightbox: LightboxPreviewUi,
    isSelected: Boolean,
    onToggleSelect: () -> Unit,
    onAction: (FileRecoveryAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val item = lightbox.item
    val haptics = rememberVeloCastHaptics()
    Dialog(
        onDismissRequest = { onAction(FileRecoveryAction.DismissLightbox) },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(VeloCastTheme.colors.hudScrim.copy(alpha = LIGHTBOX_SCRIM_ALPHA))
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                LightboxTopBar(
                    lightbox = lightbox,
                    isSelected = isSelected,
                    onClose = {
                        haptics.tick()
                        onAction(FileRecoveryAction.DismissLightbox)
                    },
                    onToggleSelect = {
                        haptics.tick()
                        onToggleSelect()
                    }
                )
                LightboxMediaCanvas(
                    lightbox = lightbox,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(Spacing.md)
                )
                LightboxBottomActions(
                    isSelected = isSelected,
                    onToggleSelect = {
                        haptics.tick()
                        onToggleSelect()
                    },
                    onSaveFile = {
                        haptics.confirm()
                        onAction(FileRecoveryAction.SaveSingleFile(item))
                    }
                )
            }
        }
    }
}

@Composable
private fun LightboxBottomActions(
    isSelected: Boolean,
    onToggleSelect: () -> Unit,
    onSaveFile: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md, vertical = Spacing.lg),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Surface(
            onClick = onToggleSelect,
            shape = CircleShape,
            color = Color.White.copy(alpha = LIGHTBOX_BTN_ALPHA),
            contentColor = Color.White,
            modifier = Modifier.weight(1f).defaultMinSize(minHeight = Spacing.minTouchTarget)
        ) {
            Box(contentAlignment = Alignment.Center) {
                val labelRes = if (isSelected) {
                    R.string.file_recovery_lightbox_selected
                } else {
                    R.string.file_recovery_lightbox_select
                }
                Text(
                    text = stringResource(labelRes),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Button(
            onClick = onSaveFile,
            shape = CircleShape,
            modifier = Modifier.weight(1f).defaultMinSize(minHeight = Spacing.minTouchTarget)
        ) {
            Text(
                text = stringResource(R.string.file_recovery_lightbox_save),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun LightboxTopBar(
    lightbox: LightboxPreviewUi,
    isSelected: Boolean,
    onClose: () -> Unit,
    onToggleSelect: () -> Unit
) {
    val item = lightbox.item
    val dateLabel = formatShortTimestamp(item.modifiedEpochSeconds)
    val subtitle = if (dateLabel.isNotEmpty()) {
        stringResource(
            R.string.file_recovery_item_meta_with_time,
            dateLabel,
            formatByteSize(item.sizeBytes)
        )
    } else {
        formatByteSize(item.sizeBytes)
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        LightboxCircleBtn(
            iconRes = VeloCastIcons.Close,
            contentDesc = stringResource(R.string.file_recovery_lightbox_close_cd),
            containerColor = Color.White.copy(alpha = LIGHTBOX_BTN_ALPHA),
            onClick = onClose
        )
        Column(
            modifier = Modifier.weight(1f).padding(horizontal = Spacing.sm),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.75f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        LightboxCircleBtn(
            iconRes = VeloCastIcons.Check,
            contentDesc = stringResource(R.string.file_recovery_lightbox_select),
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primary
            } else {
                Color.White.copy(alpha = LIGHTBOX_BTN_ALPHA)
            },
            onClick = onToggleSelect
        )
    }
}

@Composable
private fun LightboxCircleBtn(
    iconRes: Int,
    contentDesc: String,
    containerColor: Color,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        contentColor = Color.White,
        modifier = Modifier.size(TopBtnSize)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = contentDesc,
                modifier = Modifier.size(CloseIconSize)
            )
        }
    }
}

@Composable
private fun LightboxMediaCanvas(lightbox: LightboxPreviewUi, modifier: Modifier = Modifier) {
    val activeBitmap = rememberDecodedBitmap(lightbox.previewBytes ?: lightbox.fallbackThumbnail)
    var scale by remember(lightbox.item.remotePath) { mutableFloatStateOf(MIN_ZOOM) }
    var offset by remember(lightbox.item.remotePath) { mutableStateOf(Offset.Zero) }

    Box(
        modifier = modifier
            .clip(MaterialTheme.shapes.extraLarge)
            .pointerInput(lightbox.item.remotePath) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val nextScale = (scale * zoom).coerceIn(MIN_ZOOM, MAX_ZOOM)
                    scale = nextScale
                    offset = if (nextScale > MIN_ZOOM) offset + pan else Offset.Zero
                }
            }
            .pointerInput(lightbox.item.remotePath) {
                detectTapGestures(
                    onDoubleTap = {
                        scale = if (scale > MIN_ZOOM) MIN_ZOOM else DOUBLE_TAP_ZOOM
                        if (scale == MIN_ZOOM) offset = Offset.Zero
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        if (activeBitmap != null) {
            Image(
                bitmap = activeBitmap,
                contentDescription = lightbox.item.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
            )
        } else if (!lightbox.isLoading) {
            Text(
                text = stringResource(R.string.file_recovery_lightbox_unavailable),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.75f)
            )
        }
        if (lightbox.isLoading) {
            LightboxLoadingPill()
        } else if (lightbox.item.mediaKind == RecoverableMediaKind.VIDEO) {
            LightboxVideoOverlay(lightbox.item.durationSeconds)
        }
    }
}

@Composable
private fun LightboxLoadingPill() {
    Surface(
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.6f),
        contentColor = Color.White
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = 2.dp,
                modifier = Modifier.size(CloseIconSize)
            )
            Text(
                text = stringResource(R.string.file_recovery_lightbox_loading),
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

@Composable
private fun LightboxVideoOverlay(durationSeconds: Long?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            shape = CircleShape,
            color = Color.Black.copy(alpha = 0.55f),
            contentColor = Color.White,
            modifier = Modifier.size(VideoPlayBadgeSize)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(R.drawable.ic_play_arrow),
                    contentDescription = stringResource(R.string.file_recovery_video_badge),
                    modifier = Modifier.size(VideoPlayIconSize)
                )
            }
        }
        durationSeconds?.takeIf { it > 0L }?.let { dur ->
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.55f),
                contentColor = Color.White,
                modifier = Modifier.padding(top = Spacing.xs)
            ) {
                Text(
                    text = formatDurationSeconds(dur),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xxs)
                )
            }
        }
    }
}
