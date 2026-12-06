package com.mastersoft.velocast.host.ui.screens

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.designsystem.components.StepIndicator
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.ui.viewmodel.FirstRunEvent
import com.mastersoft.velocast.host.ui.viewmodel.FirstRunUiState
import com.mastersoft.velocast.host.ui.viewmodel.FirstRunViewModel

private val FirstRunIconCircleSize = 72.dp
private val FirstRunIconSize = 36.dp
private val FirstRunMaxWidth = 560.dp

private data class FirstRunCardData(
    @DrawableRes val iconRes: Int,
    @StringRes val titleRes: Int,
    @StringRes val bodyRes: Int
)

private val FirstRunCards = listOf(
    FirstRunCardData(
        iconRes = VeloCastIcons.PhoneRescue,
        titleRes = R.string.first_run_card1_title,
        bodyRes = R.string.first_run_card1_body
    ),
    FirstRunCardData(
        iconRes = VeloCastIcons.Sync,
        titleRes = R.string.first_run_card2_title,
        bodyRes = R.string.first_run_card2_body
    ),
    FirstRunCardData(
        iconRes = VeloCastIcons.CheckCircle,
        titleRes = R.string.first_run_card3_title,
        bodyRes = R.string.first_run_card3_body
    )
)

/** Stateful First run destination collecting [FirstRunViewModel]. */
@Composable
fun FirstRunScreen(
    viewModel: FirstRunViewModel,
    onNavigateToPrepare: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                FirstRunEvent.NavigateToPrepare -> onNavigateToPrepare()
            }
        }
    }
    FirstRunContent(
        state = state,
        onPageChanged = viewModel::selectPage,
        onNext = viewModel::next,
        onSkip = viewModel::skip,
        onStart = viewModel::start,
        modifier = modifier
    )
}

/** Stateless First run UI rendered across 3 skippable cards and a prominent Prepare warning. */
@Composable
fun FirstRunContent(
    state: FirstRunUiState,
    onPageChanged: (Int) -> Unit,
    onNext: () -> Unit,
    onSkip: () -> Unit,
    onStart: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pagerState = rememberPagerState(
        initialPage = state.currentPage,
        pageCount = { state.totalPages }
    )
    FirstRunPagerSync(
        pagerState = pagerState,
        currentPage = state.currentPage,
        onPageChanged = onPageChanged
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = Spacing.md, vertical = Spacing.md),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = FirstRunMaxWidth)
                .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            FirstRunHeaderRow(
                currentPage = state.currentPage,
                totalPages = state.totalPages,
                onSkip = onSkip
            )
            Text(
                text = stringResource(R.string.first_run_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() }
            )
            FirstRunWarningBanner()
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) { page ->
                FirstRunCard(card = FirstRunCards[page])
            }
            Button(
                onClick = if (state.isLastPage) onStart else onNext,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = Spacing.minTouchTarget)
            ) {
                Text(
                    text = stringResource(
                        if (state.isLastPage) R.string.first_run_start else R.string.first_run_next
                    )
                )
            }
        }
    }
}

@Composable
private fun FirstRunPagerSync(
    pagerState: androidx.compose.foundation.pager.PagerState,
    currentPage: Int,
    onPageChanged: (Int) -> Unit
) {
    LaunchedEffect(currentPage) {
        if (pagerState.currentPage != currentPage) {
            pagerState.animateScrollToPage(currentPage)
        }
    }
    LaunchedEffect(pagerState.currentPage) {
        if (pagerState.currentPage != currentPage) {
            onPageChanged(pagerState.currentPage)
        }
    }
}

@Composable
private fun FirstRunHeaderRow(currentPage: Int, totalPages: Int, onSkip: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        StepIndicator(
            currentStep = currentPage + 1,
            totalSteps = totalPages
        )
        TextButton(
            onClick = onSkip,
            modifier = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
        ) {
            Text(text = stringResource(R.string.first_run_skip))
        }
    }
}

@Composable
private fun FirstRunWarningBanner() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = VeloCastTheme.colors.warningContainer,
        contentColor = VeloCastTheme.colors.onWarningContainer
    ) {
        Row(
            modifier = Modifier.padding(Spacing.md),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(VeloCastIcons.Warning),
                contentDescription = null,
                modifier = Modifier.size(Spacing.lg)
            )
            Text(
                text = stringResource(R.string.first_run_warning),
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun FirstRunCard(card: FirstRunCardData) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        ElevatedCard(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(Spacing.lg),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.md)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(FirstRunIconCircleSize)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(card.iconRes),
                            contentDescription = null,
                            modifier = Modifier.size(FirstRunIconSize)
                        )
                    }
                }
                Text(
                    text = stringResource(card.titleRes),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = stringResource(card.bodyRes),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
