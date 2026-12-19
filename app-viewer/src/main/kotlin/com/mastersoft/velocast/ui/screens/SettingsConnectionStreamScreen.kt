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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.MirrorPreferences
import com.mastersoft.velocast.R
import com.mastersoft.velocast.StreamCodecPreference
import com.mastersoft.velocast.StreamQualityPreset
import com.mastersoft.velocast.designsystem.components.ChoiceOption
import com.mastersoft.velocast.designsystem.components.ChoiceRow
import com.mastersoft.velocast.designsystem.components.ToggleRow
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.scrollBoundaryHaptics
import com.mastersoft.velocast.ui.navigation.LocalViewerBottomOverlayPadding
import com.mastersoft.velocast.ui.viewmodel.SettingsPreferenceAction
import com.mastersoft.velocast.ui.viewmodel.SettingsUiState
import com.mastersoft.velocast.ui.viewmodel.SettingsViewModel
import kotlin.math.roundToInt

private const val PERCENT_MULTIPLIER = 100
private const val SCALE_NATIVE = 1.0f

/** Stateful Connection & Stream settings screen (`S18C`). */
@Composable
fun SettingsConnectionStreamScreen(viewModel: SettingsViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SettingsConnectionStreamContent(
        state = state,
        onPreferenceAction = viewModel::onPreferenceAction,
        modifier = modifier
    )
}

/** Stateless Connection & Stream settings screen covering toggles, quality preset, and S18C tuning. */
@Composable
fun SettingsConnectionStreamContent(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit,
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
        item(key = "connection_toggles") {
            ConnectionTogglesCard(state = state, onPreferenceAction = onPreferenceAction)
        }
        item(key = "stream_quality") {
            StreamQualityCard(
                selectedPreset = state.qualityPreset,
                onSelect = { onPreferenceAction(SettingsPreferenceAction.SetQualityPreset(it)) }
            )
        }
        item(key = "stream_tuning") {
            StreamTuningCard(state = state, onPreferenceAction = onPreferenceAction)
        }
    }
}

@Composable
private fun ConnectionTogglesCard(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit
) {
    SettingsExpressiveCard {
        Column(modifier = Modifier.fillMaxWidth()) {
            ToggleRow(
                title = stringResource(R.string.settings_auto_connect_title),
                supportingText = stringResource(R.string.settings_auto_connect_subtitle),
                checked = state.autoConnectEnabled,
                onCheckedChange = {
                    onPreferenceAction(SettingsPreferenceAction.SetAutoConnect(it))
                }
            )
            SettingsSubtleDivider()
            ToggleRow(
                title = stringResource(R.string.settings_keep_awake_title),
                supportingText = stringResource(R.string.settings_keep_awake_subtitle),
                checked = state.keepOldPhoneAwake,
                onCheckedChange = {
                    onPreferenceAction(SettingsPreferenceAction.SetKeepOldPhoneAwake(it))
                }
            )
            SettingsSubtleDivider()
            ToggleRow(
                title = stringResource(R.string.settings_audio_forwarding_title),
                supportingText = stringResource(R.string.settings_audio_forwarding_subtitle),
                checked = state.audioForwardingEnabled,
                onCheckedChange = {
                    onPreferenceAction(SettingsPreferenceAction.SetAudioForwardingEnabled(it))
                }
            )
        }
    }
}

@Composable
private fun StreamQualityCard(
    selectedPreset: StreamQualityPreset,
    onSelect: (StreamQualityPreset) -> Unit
) {
    val qualityOptions = listOf(
        ChoiceOption(
            value = StreamQualityPreset.AUTO,
            label = stringResource(R.string.settings_quality_auto_label),
            supportingText = stringResource(R.string.settings_quality_auto_desc)
        ),
        ChoiceOption(
            value = StreamQualityPreset.BALANCED,
            label = stringResource(R.string.settings_quality_balanced_label),
            supportingText = stringResource(R.string.settings_quality_balanced_desc)
        ),
        ChoiceOption(
            value = StreamQualityPreset.MAX,
            label = stringResource(R.string.settings_quality_max_label),
            supportingText = stringResource(R.string.settings_quality_max_desc)
        )
    )
    SettingsExpressiveCard {
        ChoiceRow(
            title = stringResource(R.string.settings_quality_title),
            supportingText = stringResource(R.string.settings_quality_subtitle),
            options = qualityOptions,
            selectedValue = selectedPreset,
            onSelect = onSelect,
            modifier = Modifier.padding(vertical = Spacing.xs)
        )
    }
}

@Composable
private fun StreamTuningCard(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit
) {
    SettingsExpressiveCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                Text(
                    text = stringResource(R.string.settings_stream_tuning_section),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = stringResource(R.string.settings_stream_tuning_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            SettingsChipGroup(
                label = stringResource(R.string.settings_codec_title),
                options = streamCodecChipOptions(),
                selectedValue = state.streamCodecPreference,
                onSelect = {
                    onPreferenceAction(SettingsPreferenceAction.SetStreamCodecPreference(it))
                }
            )
            SettingsChipGroup(
                label = stringResource(R.string.settings_scale_title),
                options = streamScaleChipOptions(),
                selectedValue = state.streamResolutionScale,
                onSelect = {
                    onPreferenceAction(SettingsPreferenceAction.SetStreamResolutionScale(it))
                }
            )
            SettingsChipGroup(
                label = stringResource(R.string.settings_bitrate_override_title),
                options = streamBitrateChipOptions(),
                selectedValue = state.customBitrateMbps,
                onSelect = { onPreferenceAction(SettingsPreferenceAction.SetCustomBitrateMbps(it)) }
            )
        }
    }
}

@Composable
private fun streamCodecChipOptions(): List<SettingsChipOption<StreamCodecPreference>> = listOf(
    SettingsChipOption(StreamCodecPreference.AUTO, stringResource(R.string.settings_codec_auto)),
    SettingsChipOption(StreamCodecPreference.H264, stringResource(R.string.settings_codec_h264)),
    SettingsChipOption(StreamCodecPreference.HEVC, stringResource(R.string.settings_codec_hevc))
)

@Composable
private fun streamScaleChipOptions(): List<SettingsChipOption<Float>> =
    MirrorPreferences.RESOLUTION_SCALE_OPTIONS.map { scale ->
        val label = if (scale == SCALE_NATIVE) {
            stringResource(R.string.settings_scale_native)
        } else {
            stringResource(
                R.string.settings_scale_percent,
                (scale * PERCENT_MULTIPLIER).roundToInt()
            )
        }
        SettingsChipOption(scale, label)
    }

@Composable
private fun streamBitrateChipOptions(): List<SettingsChipOption<Int?>> = buildList {
    add(SettingsChipOption(null, stringResource(R.string.settings_bitrate_preset)))
    MirrorPreferences.CUSTOM_BITRATE_OPTIONS_MBPS.forEach { mbps ->
        add(SettingsChipOption(mbps, stringResource(R.string.settings_bitrate_mbps_option, mbps)))
    }
}
