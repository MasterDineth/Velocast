package com.mastersoft.velocast.designsystem.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity

private const val CONSUMED_RESET_THRESHOLD_PX = 0.5f
private const val AVAILABLE_EDGE_THRESHOLD_PX = 1.5f
private const val FLING_EDGE_THRESHOLD_PX_PER_SEC = 50f

/**
 * Attaches a [NestedScrollConnection] that fires a single crisp [VeloCastHaptics.tick] at the exact
 * moment vertical scrolling or flinging impacts the top or bottom boundary, without re-triggering
 * when pulling while already parked at the edge.
 *
 * Place this modifier **before** `verticalScroll(...)` on scrollable containers, or directly on
 * `LazyColumn` / `LazyVerticalGrid`.
 */
@Composable
fun Modifier.scrollBoundaryHaptics(haptics: VeloCastHaptics): Modifier {
    val connection = remember(haptics) {
        ScrollBoundaryHapticsConnection(onBoundaryHit = haptics::tick)
    }
    return nestedScroll(connection)
}

internal class ScrollBoundaryHapticsConnection(private val onBoundaryHit: () -> Unit) :
    NestedScrollConnection {
    private var hasScrolledFromTop = false
    private var hasScrolledFromBottom = true

    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource
    ): Offset {
        if (consumed.y < -CONSUMED_RESET_THRESHOLD_PX) {
            hasScrolledFromTop = true
        }
        if (consumed.y > CONSUMED_RESET_THRESHOLD_PX) {
            hasScrolledFromBottom = true
        }
        if (available.y > AVAILABLE_EDGE_THRESHOLD_PX && hasScrolledFromTop) {
            hasScrolledFromTop = false
            onBoundaryHit()
        }
        if (available.y < -AVAILABLE_EDGE_THRESHOLD_PX && hasScrolledFromBottom) {
            hasScrolledFromBottom = false
            onBoundaryHit()
        }
        return Offset.Zero
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        if (available.y > FLING_EDGE_THRESHOLD_PX_PER_SEC && hasScrolledFromTop) {
            hasScrolledFromTop = false
            onBoundaryHit()
        }
        if (available.y < -FLING_EDGE_THRESHOLD_PX_PER_SEC && hasScrolledFromBottom) {
            hasScrolledFromBottom = false
            onBoundaryHit()
        }
        return Velocity.Zero
    }
}
