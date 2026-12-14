package com.mastersoft.velocast.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.ErrorPanel
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.error.ViewerErrorUiModel
import java.text.DateFormat
import java.util.Date

private const val QR_MATRIX_SIZE_PX = 384
private val QrDisplaySize = 200.dp

/** Renders a [ViewerErrorUiModel] using `:designsystem`'s [ErrorPanel], always offering Rescue guide. */
@Composable
fun ViewerErrorPanel(
    error: ViewerErrorUiModel,
    onFixAction: (ErrorFixAction) -> Unit,
    onCopyDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasRescueButton = error.fixAction == ErrorFixAction.OpenRescueGuide ||
        error.companionAction == ErrorFixAction.OpenRescueGuide ||
        error.secondaryAction == ErrorFixAction.OpenRescueGuide
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        ErrorPanel(
            causeMessage = stringResource(error.causeMessageRes),
            fixLabel = stringResource(error.fixLabelRes),
            onFixClick = { onFixAction(error.fixAction) },
            onCopyDiagnostics = onCopyDiagnostics,
            details = error.details,
            companionActionLabel = error.companionLabelRes?.let { stringResource(it) },
            onCompanionAction = error.companionAction?.let { action -> { onFixAction(action) } },
            secondaryActionLabel = error.secondaryLabelRes?.let { stringResource(it) },
            onSecondaryAction = error.secondaryAction?.let { action -> { onFixAction(action) } }
        )
        if (!hasRescueButton) {
            TextButton(
                onClick = { onFixAction(ErrorFixAction.OpenRescueGuide) },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(
                        minWidth = Spacing.minTouchTarget,
                        minHeight = Spacing.minTouchTarget
                    )
            ) {
                Text(text = stringResource(R.string.error_open_rescue_guide))
            }
        }
    }
}

/** Applies `WindowManager.LayoutParams.FLAG_SECURE` while sensitive pairing code input is active. */
@Composable
fun SecureWindowEffect(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        val window = view.context.findActivity()?.window
        val hadFlag = window != null &&
            (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        if (enabled && window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            if (enabled && window != null && !hadFlag) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Encodes [payload] as a high-contrast QR [ImageBitmap] using theme colours. */
@Composable
fun rememberQrImageBitmap(
    payload: String,
    foreground: Color = MaterialTheme.colorScheme.onSurface,
    background: Color = MaterialTheme.colorScheme.surface
): ImageBitmap? {
    val fgArgb = foreground.toArgb()
    val bgArgb = background.toArgb()
    return remember(payload, fgArgb, bgArgb) {
        encodeQrBitmap(payload, fgArgb, bgArgb)
    }
}

internal fun encodeQrBitmap(payload: String, fgArgb: Int, bgArgb: Int): ImageBitmap? = runCatching {
    val hints = mapOf(EncodeHintType.MARGIN to 1)
    val matrix = QRCodeWriter().encode(
        payload,
        BarcodeFormat.QR_CODE,
        QR_MATRIX_SIZE_PX,
        QR_MATRIX_SIZE_PX,
        hints
    )
    val width = matrix.width
    val height = matrix.height
    val pixels = IntArray(width * height) { index ->
        val x = index % width
        val y = index / width
        if (matrix[x, y]) fgArgb else bgArgb
    }
    Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
}.getOrNull()

/** Displays a scannable pairing QR code inside a high-contrast card. */
@Composable
fun QrCodeSurface(payload: String, modifier: Modifier = Modifier) {
    val qrBitmap = rememberQrImageBitmap(payload = payload)
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = Spacing.xxs
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            if (qrBitmap != null) {
                Image(
                    bitmap = qrBitmap,
                    contentDescription = stringResource(R.string.add_device_qr_content_description),
                    modifier = Modifier.size(QrDisplaySize)
                )
            }
        }
    }
}

/** Confirmation dialog to rename a saved old phone. */
@Composable
fun RenameDeviceDialog(initialName: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.dialog_rename_title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(text = stringResource(R.string.dialog_rename_field_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name) },
                enabled = name.trim().isNotEmpty(),
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.action_cancel))
            }
        }
    )
}

/** Plain-language destructive confirmation dialog before forgetting a saved old phone. */
@Composable
fun ForgetDeviceDialog(deviceName: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.dialog_forget_title, deviceName)) },
        text = { Text(text = stringResource(R.string.dialog_forget_body)) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.action_forget_device))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
fun formatLastSeenText(lastSeenMs: Long): String = if (lastSeenMs <= 0L) {
    stringResource(R.string.devices_last_seen_never)
} else {
    val formatted = remember(lastSeenMs) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(lastSeenMs))
    }
    stringResource(R.string.devices_last_seen_at, formatted)
}
