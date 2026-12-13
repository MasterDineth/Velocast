package com.mastersoft.velocast.designsystem.components

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

private const val HALF_DIVISOR = 2

internal fun toolboxDragModifier(
    onOffsetChange: ((IntOffset) -> Unit)?,
    dragBounds: IntSize?,
    sheetSize: IntSize,
    expanded: Boolean,
    endAlignedBounds: Boolean,
    currentOffset: () -> IntOffset,
    onOffsetUpdated: (IntOffset) -> Unit
): Modifier = if (onOffsetChange != null) {
    Modifier.pointerInput(onOffsetChange, dragBounds, sheetSize, expanded, endAlignedBounds) {
        detectDragGestures(
            onDragEnd = {
                val clamped = clampToolboxOffset(
                    raw = currentOffset(),
                    dragBounds = dragBounds,
                    sheetSize = sheetSize,
                    endAlignedBounds = endAlignedBounds
                )
                val finalOffset = if (!expanded && endAlignedBounds) {
                    snapToHorizontalEdge(clamped, dragBounds, sheetSize)
                } else {
                    clamped
                }
                onOffsetUpdated(finalOffset)
                onOffsetChange(finalOffset)
            }
        ) { change, dragAmount ->
            change.consume()
            val raw = currentOffset() + IntOffset(
                dragAmount.x.roundToInt(),
                dragAmount.y.roundToInt()
            )
            onOffsetUpdated(clampToolboxOffset(raw, dragBounds, sheetSize, endAlignedBounds))
        }
    }
} else {
    Modifier
}

internal fun clampToolboxOffset(
    raw: IntOffset,
    dragBounds: IntSize?,
    sheetSize: IntSize,
    endAlignedBounds: Boolean
): IntOffset {
    if (dragBounds == null || sheetSize == IntSize.Zero) return raw
    return if (endAlignedBounds) {
        val minX = -(dragBounds.width - sheetSize.width).coerceAtLeast(0)
        val halfY = ((dragBounds.height - sheetSize.height) / HALF_DIVISOR).coerceAtLeast(0)
        IntOffset(raw.x.coerceIn(minX, 0), raw.y.coerceIn(-halfY, halfY))
    } else {
        val maxX = (dragBounds.width - sheetSize.width).coerceAtLeast(0)
        val maxY = (dragBounds.height - sheetSize.height).coerceAtLeast(0)
        IntOffset(raw.x.coerceIn(-maxX, maxX), raw.y.coerceIn(-maxY, maxY))
    }
}

internal fun snapToHorizontalEdge(
    clamped: IntOffset,
    dragBounds: IntSize?,
    sheetSize: IntSize
): IntOffset {
    if (dragBounds == null || sheetSize == IntSize.Zero) return clamped
    val minX = -(dragBounds.width - sheetSize.width).coerceAtLeast(0)
    val snappedX = if (clamped.x < minX / HALF_DIVISOR) minX else 0
    return IntOffset(snappedX, clamped.y)
}
