package com.mastersoft.velocast.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute

private const val TRANSITION_DURATION_MS = 260
private const val SLIDE_OFFSET_DIVISOR = 3
private const val SUBTLE_FADE_ALPHA = 0.6f

internal fun topLevelTabIndex(destination: NavDestination?): Int? = when {
    destination == null -> null
    destination.hasRoute<DevicesRoute>() -> TopLevelTab.Devices.ordinal
    destination.hasRoute<FileRecoveryRoute>() -> TopLevelTab.Files.ordinal
    destination.hasRoute<RescueGuideRoute>() -> TopLevelTab.Guide.ordinal
    destination.hasRoute<SettingsRoute>() -> TopLevelTab.Settings.ordinal
    else -> null
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.viewerEnterTransition(
    reduceMotion: Boolean
): EnterTransition = when {
    reduceMotion -> EnterTransition.None

    else -> {
        val initialTab = topLevelTabIndex(initialState.destination)
        val targetTab = topLevelTabIndex(targetState.destination)
        val spec = tween<androidx.compose.ui.unit.IntOffset>(
            durationMillis = TRANSITION_DURATION_MS,
            easing = FastOutSlowInEasing
        )
        val fadeSpec = tween<Float>(
            durationMillis = TRANSITION_DURATION_MS,
            easing = FastOutSlowInEasing
        )
        if (initialTab != null && targetTab != null) {
            val forward = targetTab >= initialTab
            slideInHorizontally(spec) { width ->
                if (forward) width / SLIDE_OFFSET_DIVISOR else -width / SLIDE_OFFSET_DIVISOR
            } + fadeIn(fadeSpec, initialAlpha = SUBTLE_FADE_ALPHA)
        } else {
            slideInHorizontally(spec) { width -> width / SLIDE_OFFSET_DIVISOR } + fadeIn(fadeSpec)
        }
    }
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.viewerExitTransition(
    reduceMotion: Boolean
): ExitTransition = when {
    reduceMotion -> ExitTransition.None

    else -> {
        val initialTab = topLevelTabIndex(initialState.destination)
        val targetTab = topLevelTabIndex(targetState.destination)
        val spec = tween<androidx.compose.ui.unit.IntOffset>(
            durationMillis = TRANSITION_DURATION_MS,
            easing = FastOutSlowInEasing
        )
        val fadeSpec = tween<Float>(
            durationMillis = TRANSITION_DURATION_MS,
            easing = FastOutSlowInEasing
        )
        if (initialTab != null && targetTab != null) {
            val forward = targetTab >= initialTab
            slideOutHorizontally(spec) { width ->
                if (forward) -width / SLIDE_OFFSET_DIVISOR else width / SLIDE_OFFSET_DIVISOR
            } + fadeOut(fadeSpec)
        } else {
            slideOutHorizontally(spec) { width -> -width / SLIDE_OFFSET_DIVISOR } +
                fadeOut(fadeSpec)
        }
    }
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.viewerPopEnterTransition(
    reduceMotion: Boolean
): EnterTransition {
    if (reduceMotion) return EnterTransition.None
    val spec = tween<androidx.compose.ui.unit.IntOffset>(
        durationMillis = TRANSITION_DURATION_MS,
        easing = FastOutSlowInEasing
    )
    val fadeSpec = tween<Float>(
        durationMillis = TRANSITION_DURATION_MS,
        easing = FastOutSlowInEasing
    )
    return slideInHorizontally(spec) { width -> -width / SLIDE_OFFSET_DIVISOR } + fadeIn(fadeSpec)
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.viewerPopExitTransition(
    reduceMotion: Boolean
): ExitTransition {
    if (reduceMotion) return ExitTransition.None
    val spec = tween<androidx.compose.ui.unit.IntOffset>(
        durationMillis = TRANSITION_DURATION_MS,
        easing = FastOutSlowInEasing
    )
    val fadeSpec = tween<Float>(
        durationMillis = TRANSITION_DURATION_MS,
        easing = FastOutSlowInEasing
    )
    return slideOutHorizontally(spec) { width -> width / SLIDE_OFFSET_DIVISOR } + fadeOut(fadeSpec)
}
