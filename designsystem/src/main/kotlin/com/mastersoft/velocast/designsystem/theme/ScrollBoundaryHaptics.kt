package com.mastersoft.velocast.designsystem.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs

private const val CONSUMED_RESET_THRESHOLD_PX = 0.5f
private const val AVAILABLE_EDGE_THRESHOLD_PX = 1.5f

/**
 * Attaches a [NestedScrollConnection] that fires a single crisp [VeloCastHaptics.tick] when
 * vertical scrolling reaches the top or bottom overscroll boundary without spamming while held.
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
    private var hitTop = false
    private var hitBottom = false

    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource
    ): Offset {
        if (abs(consumed.y) > CONSUMED_RESET_THRESHOLD_PX) {
            hitTop = false
            hitBottom = false
        } else if (abs(available.y) > AVAILABLE_EDGE_THRESHOLD_PX) {
            if (available.y > 0f && !hitTop) {
                hitTop = true
                onBoundaryHit()
            } else if (available.y < 0f && !hitBottom) {
                hitBottom = true
                onBoundaryHit()
            }
        }
        return Offset.Zero
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        hitTop = false
        hitBottom = false
        return Velocity.Zero
    }
}
