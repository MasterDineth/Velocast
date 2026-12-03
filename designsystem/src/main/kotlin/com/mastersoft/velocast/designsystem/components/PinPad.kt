package com.mastersoft.velocast.designsystem.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.designsystem.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons

private val PinDotSize = 14.dp
private val PinDotBorder = 1.5.dp
private val PinKeyHeight = 56.dp

private val PinKeypadRows: List<List<Int>> = listOf(
    listOf(1, 2, 3),
    listOf(4, 5, 6),
    listOf(7, 8, 9)
)

internal fun findActivity(context: Context): Activity? {
    var current: Context? = context
    while (current is ContextWrapper) {
        if (current is Activity) {
            return current
        }
        current = current.baseContext
    }
    return null
}

internal fun applySecureWindowFlag(window: Window?): Boolean {
    if (window == null) return false
    val wasSecure = (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
    if (!wasSecure) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    return wasSecure
}

internal fun restoreSecureWindowFlag(window: Window?, wasSecure: Boolean) {
    if (window != null && !wasSecure) {
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

/**
 * Secure PIN entry pad for optional Unlock helper setup.
 * Never displays or logs digits and applies `FLAG_SECURE` to the host window while composed.
 */
@Composable
fun PinPad(
    enteredLength: Int,
    maxLength: Int,
    onDigitClick: (Int) -> Unit,
    onBackspaceClick: () -> Unit,
    onConfirmClick: () -> Unit,
    modifier: Modifier = Modifier,
    minLength: Int = 4,
    secureWindow: Boolean = true
) {
    val view = LocalView.current
    if (secureWindow) {
        DisposableEffect(view) {
            val window = findActivity(view.context)?.window
            val wasSecure = applySecureWindowFlag(window)
            onDispose {
                restoreSecureWindowFlag(window, wasSecure)
            }
        }
    }

    val safeMax = maxLength.coerceAtLeast(1)
    val safeEntered = enteredLength.coerceIn(0, safeMax)
    val canConfirm = safeEntered >= minLength.coerceIn(1, safeMax)

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        PinDotIndicator(enteredLength = safeEntered, maxLength = safeMax)
        PinKeypadRows.forEach { rowDigits ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                rowDigits.forEach { digit ->
                    PinDigitButton(
                        digit = digit,
                        enabled = safeEntered < safeMax,
                        onClick = { onDigitClick(digit) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        PinBottomRow(
            canBackspace = safeEntered > 0,
            canConfirm = canConfirm,
            onBackspaceClick = onBackspaceClick,
            onZeroClick = { onDigitClick(0) },
            canAddDigit = safeEntered < safeMax,
            onConfirmClick = onConfirmClick
        )
    }
}

@Composable
private fun PinDotIndicator(enteredLength: Int, maxLength: Int) {
    val indicatorDescription = stringResource(
        R.string.vc_pin_entered_count,
        enteredLength,
        maxLength
    )
    Row(
        modifier = Modifier
            .padding(vertical = Spacing.xs)
            .semantics(mergeDescendants = true) {
                contentDescription = indicatorDescription
            },
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(maxLength) { index ->
            val filled = index < enteredLength
            val dotModifier = if (filled) {
                Modifier
                    .size(PinDotSize)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
            } else {
                Modifier
                    .size(PinDotSize)
                    .clip(CircleShape)
                    .border(
                        width = PinDotBorder,
                        color = MaterialTheme.colorScheme.outline,
                        shape = CircleShape
                    )
            }
            Box(modifier = dotModifier)
        }
    }
}

@Composable
private fun PinDigitButton(
    digit: Int,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val digitLabel = stringResource(R.string.vc_pin_digit, digit)
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = PinKeyHeight
            )
            .semantics { contentDescription = digitLabel }
    ) {
        Text(
            text = digit.toString(),
            style = MaterialTheme.typography.titleLarge
        )
    }
}

@Composable
private fun PinBottomRow(
    canBackspace: Boolean,
    canConfirm: Boolean,
    canAddDigit: Boolean,
    onBackspaceClick: () -> Unit,
    onZeroClick: () -> Unit,
    onConfirmClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        OutlinedIconButton(
            onClick = onBackspaceClick,
            enabled = canBackspace,
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = PinKeyHeight
                )
        ) {
            Icon(
                painter = painterResource(VeloCastIcons.Backspace),
                contentDescription = stringResource(R.string.vc_pin_backspace)
            )
        }
        PinDigitButton(
            digit = 0,
            enabled = canAddDigit,
            onClick = onZeroClick,
            modifier = Modifier.weight(1f)
        )
        FilledTonalButton(
            onClick = onConfirmClick,
            enabled = canConfirm,
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = PinKeyHeight
                )
        ) {
            Icon(
                painter = painterResource(VeloCastIcons.Check),
                contentDescription = stringResource(R.string.vc_pin_confirm)
            )
        }
    }
}
