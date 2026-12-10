package com.mastersoft.velocast.host.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.unit.IntOffset
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute

private const val TRANSITION_DURATION_MS = 260
private const val SLIDE_OFFSET_DIVISOR = 3

internal fun hostTopLevelTabIndex(destination: NavDestination?): Int? = when {
    destination == null -> null
    destination.hasRoute<StatusRoute>() -> HostTopLevelTab.Status.ordinal
    destination.hasRoute<PrepareRoute>() -> HostTopLevelTab.Prepare.ordinal
    destination.hasRoute<AdvancedRoute>() -> HostTopLevelTab.Advanced.ordinal
    else -> null
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.hostEnterTransition(
    reduceMotion: Boolean
): EnterTransition = when {
    reduceMotion -> EnterTransition.None

    else -> {
        val initialTab = hostTopLevelTabIndex(initialState.destination)
        val targetTab = hostTopLevelTabIndex(targetState.destination)
        if (initialTab != null && targetTab != null) {
            val forward = targetTab >= initialTab
            val tabSpec = spring<IntOffset>(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
            slideInHorizontally(tabSpec) { width -> if (forward) width else -width }
        } else {
            val spec = tween<IntOffset>(
                durationMillis = TRANSITION_DURATION_MS,
                easing = FastOutSlowInEasing
            )
            val fadeSpec = tween<Float>(
                durationMillis = TRANSITION_DURATION_MS,
                easing = FastOutSlowInEasing
            )
            slideInHorizontally(spec) { width -> width / SLIDE_OFFSET_DIVISOR } + fadeIn(fadeSpec)
        }
    }
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.hostExitTransition(
    reduceMotion: Boolean
): ExitTransition = when {
    reduceMotion -> ExitTransition.None

    else -> {
        val initialTab = hostTopLevelTabIndex(initialState.destination)
        val targetTab = hostTopLevelTabIndex(targetState.destination)
        if (initialTab != null && targetTab != null) {
            val forward = targetTab >= initialTab
            val tabSpec = spring<IntOffset>(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
            slideOutHorizontally(tabSpec) { width -> if (forward) -width else width }
        } else {
            val spec = tween<IntOffset>(
                durationMillis = TRANSITION_DURATION_MS,
                easing = FastOutSlowInEasing
            )
            val fadeSpec = tween<Float>(
                durationMillis = TRANSITION_DURATION_MS,
                easing = FastOutSlowInEasing
            )
            slideOutHorizontally(spec) { width -> -width / SLIDE_OFFSET_DIVISOR } +
                fadeOut(fadeSpec)
        }
    }
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.hostPopEnterTransition(
    reduceMotion: Boolean
): EnterTransition = when {
    reduceMotion -> EnterTransition.None

    else -> {
        val initialTab = hostTopLevelTabIndex(initialState.destination)
        val targetTab = hostTopLevelTabIndex(targetState.destination)
        if (initialTab != null && targetTab != null) {
            val forward = targetTab >= initialTab
            val tabSpec = spring<IntOffset>(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
            slideInHorizontally(tabSpec) { width -> if (forward) width else -width }
        } else {
            val spec = tween<IntOffset>(
                durationMillis = TRANSITION_DURATION_MS,
                easing = FastOutSlowInEasing
            )
            val fadeSpec = tween<Float>(
                durationMillis = TRANSITION_DURATION_MS,
                easing = FastOutSlowInEasing
            )
            slideInHorizontally(spec) { width -> -width / SLIDE_OFFSET_DIVISOR } + fadeIn(fadeSpec)
        }
    }
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.hostPopExitTransition(
    reduceMotion: Boolean
): ExitTransition = when {
    reduceMotion -> ExitTransition.None

    else -> {
        val initialTab = hostTopLevelTabIndex(initialState.destination)
        val targetTab = hostTopLevelTabIndex(targetState.destination)
        if (initialTab != null && targetTab != null) {
            val forward = targetTab >= initialTab
            val tabSpec = spring<IntOffset>(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
            slideOutHorizontally(tabSpec) { width -> if (forward) -width else width }
        } else {
            val spec = tween<IntOffset>(
                durationMillis = TRANSITION_DURATION_MS,
                easing = FastOutSlowInEasing
            )
            val fadeSpec = tween<Float>(
                durationMillis = TRANSITION_DURATION_MS,
                easing = FastOutSlowInEasing
            )
            slideOutHorizontally(spec) { width -> width / SLIDE_OFFSET_DIVISOR } + fadeOut(fadeSpec)
        }
    }
}
