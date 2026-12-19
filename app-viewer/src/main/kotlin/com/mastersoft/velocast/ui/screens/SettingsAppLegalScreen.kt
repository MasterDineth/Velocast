package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.scrollBoundaryHaptics
import com.mastersoft.velocast.ui.navigation.LocalViewerBottomOverlayPadding
import com.mastersoft.velocast.ui.viewmodel.SettingsEvent
import com.mastersoft.velocast.ui.viewmodel.SettingsViewModel

/** Stateful App & Legal settings screen (`S18C`). */
@Composable
fun SettingsAppLegalScreen(
    viewModel: SettingsViewModel,
    onReopenOnboarding: () -> Unit,
    onOpenPrivacyAndLicences: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                SettingsEvent.NavigateToOnboarding -> onReopenOnboarding()
                SettingsEvent.NavigateToPrivacyAndLicences -> onOpenPrivacyAndLicences()
                SettingsEvent.NavigateToDiagnostics -> Unit
            }
        }
    }

    SettingsAppLegalContent(
        appVersion = state.appVersion,
        onReopenOnboarding = viewModel::onOpenOnboarding,
        onOpenPrivacyAndLicences = viewModel::onOpenPrivacyAndLicences,
        modifier = modifier
    )
}

/** Stateless App & Legal settings screen showing introduction replay and live version/licences. */
@Composable
fun SettingsAppLegalContent(
    appVersion: String,
    onReopenOnboarding: () -> Unit,
    onOpenPrivacyAndLicences: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bottomOverlayPadding = LocalViewerBottomOverlayPadding.current
    val haptics = rememberVeloCastHaptics()

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .scrollBoundaryHaptics(haptics),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.md,
            bottom = Spacing.xxl + bottomOverlayPadding
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        item(key = "introduction_card") {
            IntroductionCard(onReopenOnboarding = onReopenOnboarding)
        }
        item(key = "about_licences_card") {
            AboutAndLicencesCard(
                appVersion = appVersion,
                onOpenPrivacyAndLicences = onOpenPrivacyAndLicences
            )
        }
    }
}

@Composable
private fun IntroductionCard(onReopenOnboarding: () -> Unit) {
    SettingsExpressiveCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                Text(
                    text = stringResource(R.string.settings_intro_section),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = stringResource(R.string.settings_intro_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            SettingsPillActionButton(
                label = stringResource(R.string.settings_reopen_onboarding),
                onClick = onReopenOnboarding
            )
        }
    }
}

@Composable
private fun AboutAndLicencesCard(appVersion: String, onOpenPrivacyAndLicences: () -> Unit) {
    SettingsExpressiveCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                Text(
                    text = stringResource(R.string.settings_about_section),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = stringResource(R.string.settings_about_version, appVersion),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = FontFamily.Monospace
                    ),
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = stringResource(R.string.settings_about_licence_summary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            SettingsPillActionButton(
                label = stringResource(R.string.settings_about_open_licences),
                onClick = onOpenPrivacyAndLicences
            )
        }
    }
}
