package com.mastersoft.velocast.ui.screens

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.StepIndicator
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.ui.viewmodel.OnboardingEvent
import com.mastersoft.velocast.ui.viewmodel.OnboardingUiState
import com.mastersoft.velocast.ui.viewmodel.OnboardingViewModel
import kotlinx.coroutines.launch

private val OnboardingIconCircleSize = 72.dp
private val OnboardingIconSize = 36.dp
private val OnboardingMaxWidth = 560.dp

private data class OnboardingCardData(
    @DrawableRes val iconRes: Int,
    @StringRes val titleRes: Int,
    @StringRes val bodyRes: Int,
    val showsNotificationAction: Boolean = false
)

private val OnboardingCards = listOf(
    OnboardingCardData(
        iconRes = VeloCastIcons.PhoneRescue,
        titleRes = R.string.onboarding_card1_title,
        bodyRes = R.string.onboarding_card1_body
    ),
    OnboardingCardData(
        iconRes = VeloCastIcons.CheckCircle,
        titleRes = R.string.onboarding_card2_title,
        bodyRes = R.string.onboarding_card2_body
    ),
    OnboardingCardData(
        iconRes = VeloCastIcons.Info,
        titleRes = R.string.onboarding_card3_title,
        bodyRes = R.string.onboarding_card3_body,
        showsNotificationAction = true
    )
)

/** Stateful Onboarding destination collecting [OnboardingViewModel]. */
@Composable
fun OnboardingScreen(
    viewModel: OnboardingViewModel,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                OnboardingEvent.NavigateToDevices -> onFinished()
            }
        }
    }
    OnboardingContent(
        state = state,
        onPageChanged = viewModel::onPageChanged,
        onNext = viewModel::onNext,
        onSkip = viewModel::onSkip,
        onGetStarted = viewModel::onGetStarted,
        onRequestNotifications = viewModel::onRequestNotifications,
        modifier = modifier
    )
}

/** Stateless 3-card onboarding layout usable directly in navigation and screenshot tests. */
@Composable
fun OnboardingContent(
    state: OnboardingUiState,
    onPageChanged: (Int) -> Unit,
    onNext: () -> Unit,
    onSkip: () -> Unit,
    onGetStarted: () -> Unit,
    onRequestNotifications: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pagerState = rememberPagerState(
        initialPage = state.currentPage.coerceIn(0, OnboardingCards.lastIndex),
        pageCount = { OnboardingCards.size }
    )
    val scope = rememberCoroutineScope()
    val haptics = rememberVeloCastHaptics()

    LaunchedEffect(pagerState.currentPage) {
        onPageChanged(pagerState.currentPage)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(Spacing.md),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = OnboardingMaxWidth)
                .fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            OnboardingHeader(onSkip = onSkip)

            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) { page ->
                OnboardingCard(
                    card = OnboardingCards[page],
                    notificationRequested = state.notificationPermissionRequested,
                    onRequestNotifications = onRequestNotifications
                )
            }

            OnboardingFooter(
                currentPage = pagerState.currentPage,
                totalPages = OnboardingCards.size,
                onPrimaryClick = {
                    if (pagerState.currentPage >= OnboardingCards.lastIndex) {
                        haptics.confirm()
                        onGetStarted()
                    } else {
                        haptics.tick()
                        val target = pagerState.currentPage + 1
                        onNext()
                        scope.launch { pagerState.animateScrollToPage(target) }
                    }
                }
            )
        }
    }
}

@Composable
private fun OnboardingHeader(onSkip: () -> Unit) {
    val haptics = rememberVeloCastHaptics()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        TextButton(
            onClick = {
                haptics.tick()
                onSkip()
            },
            modifier = Modifier.defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
        ) {
            Text(text = stringResource(R.string.onboarding_skip))
        }
    }
}

@Composable
private fun OnboardingFooter(currentPage: Int, totalPages: Int, onPrimaryClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        StepIndicator(
            currentStep = currentPage + 1,
            totalSteps = totalPages
        )
        Button(
            onClick = onPrimaryClick,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
        ) {
            Text(
                text = stringResource(
                    if (currentPage >= totalPages - 1) {
                        R.string.onboarding_get_started
                    } else {
                        R.string.onboarding_next
                    }
                )
            )
        }
    }
}

@Composable
private fun OnboardingCard(
    card: OnboardingCardData,
    notificationRequested: Boolean,
    onRequestNotifications: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = Spacing.md),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Spacing.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.md)
            ) {
                Surface(
                    modifier = Modifier.size(OnboardingIconCircleSize),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(card.iconRes),
                            contentDescription = null,
                            modifier = Modifier.size(OnboardingIconSize)
                        )
                    }
                }
                Text(
                    text = stringResource(card.titleRes),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = stringResource(card.bodyRes),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                if (card.showsNotificationAction) {
                    OnboardingNotificationAction(
                        notificationRequested = notificationRequested,
                        onRequestNotifications = onRequestNotifications
                    )
                }
            }
        }
    }
}

@Composable
private fun OnboardingNotificationAction(
    notificationRequested: Boolean,
    onRequestNotifications: () -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    Spacer(modifier = Modifier.size(Spacing.xxs))
    OutlinedButton(
        onClick = {
            haptics.confirm()
            onRequestNotifications()
        },
        enabled = !notificationRequested,
        modifier = Modifier.defaultMinSize(
            minWidth = Spacing.minTouchTarget,
            minHeight = Spacing.minTouchTarget
        )
    ) {
        Text(
            text = stringResource(
                if (notificationRequested) {
                    R.string.onboarding_notifications_enabled
                } else {
                    R.string.onboarding_allow_notifications
                }
            ),
            color = if (notificationRequested) {
                VeloCastTheme.colors.success
            } else {
                MaterialTheme.colorScheme.primary
            }
        )
    }
}
