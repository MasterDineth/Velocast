package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.designsystem.components.StatusChip
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.launcher.adb.AdbUsbAuthStage
import com.mastersoft.velocast.launcher.adb.AdbUsbState

private val ProgressTrackHeight = 8.dp
private const val USB_ILLUSTRATION_ASPECT_RATIO = 16f / 9f

@Composable
internal fun AddDeviceExpressiveCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        content = content
    )
}

@Composable
internal fun UsbPairingSection(
    usbState: AdbUsbState,
    isBusy: Boolean,
    onRequestPermission: () -> Unit,
    onConnectUsb: () -> Unit
) {
    AddDeviceExpressiveCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            when (usbState) {
                is AdbUsbState.Disconnected -> UsbDisconnectedContent(usbState)

                is AdbUsbState.CableDetected -> UsbCableDetectedContent(
                    usbState = usbState,
                    isBusy = isBusy,
                    onRequestPermission = onRequestPermission,
                    onConnectUsb = onConnectUsb
                )

                is AdbUsbState.Authorising -> UsbAuthorisingContent(usbState)

                is AdbUsbState.Ready -> UsbReadyContent(
                    usbState = usbState,
                    isBusy = isBusy,
                    onConnectUsb = onConnectUsb
                )
            }
        }
    }
}

@Composable
private fun UsbCableIllustration() {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(USB_ILLUSTRATION_ASPECT_RATIO)
            .clip(MaterialTheme.shapes.large)
            .clearAndSetSemantics {},
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Image(
                painter = painterResource(id = R.drawable.rescue_guide_step4_swap_usb),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun UsbDisconnectedContent(usbState: AdbUsbState.Disconnected) {
    StatusChip(status = DeviceStatus.Offline)
    UsbCableIllustration()
    val messageRes = when {
        usbState.awaitingRebootReconnect -> R.string.add_device_usb_rebooting
        usbState.nonAdbUsbAttached -> R.string.add_device_usb_no_debugging
        else -> R.string.add_device_usb_disconnected
    }
    Text(
        text = stringResource(messageRes),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
private fun UsbCableDetectedContent(
    usbState: AdbUsbState.CableDetected,
    isBusy: Boolean,
    onRequestPermission: () -> Unit,
    onConnectUsb: () -> Unit
) {
    val label = usbState.device.productName
        ?: usbState.device.manufacturerName
        ?: usbState.device.deviceName
    StatusChip(status = DeviceStatus.NeedsAttention)
    UsbCableIllustration()
    Text(
        text = stringResource(R.string.add_device_usb_cable_detected, label),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold
    )
    val haptics = rememberVeloCastHaptics()
    Button(
        onClick = {
            haptics.confirm()
            if (usbState.permissionGranted) onConnectUsb() else onRequestPermission()
        },
        enabled = !isBusy,
        shape = CircleShape,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
    ) {
        Text(
            text = stringResource(
                if (usbState.permissionGranted) {
                    R.string.add_device_usb_connect_button
                } else {
                    R.string.add_device_usb_allow_button
                }
            )
        )
    }
}

@Composable
private fun UsbAuthorisingContent(usbState: AdbUsbState.Authorising) {
    StatusChip(status = DeviceStatus.Connecting)
    LinearProgressIndicator(
        modifier = Modifier
            .fillMaxWidth()
            .height(ProgressTrackHeight)
            .clip(CircleShape)
    )
    val messageRes = when (usbState.stage) {
        AdbUsbAuthStage.VIEWER_USB_PERMISSION -> R.string.add_device_usb_viewer_permission
        AdbUsbAuthStage.DEVICE_ADB_APPROVAL -> R.string.add_device_usb_device_approval
    }
    Text(
        text = stringResource(messageRes),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
private fun UsbReadyContent(
    usbState: AdbUsbState.Ready,
    isBusy: Boolean,
    onConnectUsb: () -> Unit
) {
    val label = usbState.connectedDevice.model
        ?: usbState.connectedDevice.productName
        ?: usbState.device.deviceName
    StatusChip(status = DeviceStatus.Ready)
    Text(
        text = stringResource(R.string.add_device_usb_ready, label),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold
    )
    val haptics = rememberVeloCastHaptics()
    Button(
        onClick = {
            haptics.confirm()
            onConnectUsb()
        },
        enabled = !isBusy,
        shape = CircleShape,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
    ) {
        Text(text = stringResource(R.string.prepare_continue))
    }
}
