package com.mastersoft.velocast.debug.bench

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.mastersoft.velocast.client.bench.BenchmarkCellConfig
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme

/** Debug-only in-app benchmark activity supporting manual and `adb am start` execution (`S15`). */
class BenchmarkActivity : ComponentActivity() {
    private val viewModel: BenchmarkViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }

        handleLaunchIntent(intent)
        setContent {
            val state by viewModel.uiState.collectAsState()
            VeloCastTheme {
                BenchmarkScreen(
                    uiState = state,
                    onHostChanged = viewModel::updateHost,
                    onPortChanged = viewModel::updatePort,
                    onDurationChanged = viewModel::updateDuration,
                    onSecretChanged = viewModel::updateSecretHex,
                    onStart = viewModel::startInteractiveStandardMatrix,
                    onStop = viewModel::stopBenchmark,
                    onSurfaceChanged = viewModel::onSurfaceAvailable
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent?) {
        intent ?: return
        viewModel.startAutomatedIfNeeded(
            autoStart = intent.getBooleanExtra(EXTRA_AUTO_START, false),
            host = intent.getStringExtra(EXTRA_HOST),
            port = intent.getIntExtra(EXTRA_PORT, DEFAULT_PORT),
            runId = intent.getStringExtra(EXTRA_RUN_ID),
            durationSec = intent.getIntExtra(
                EXTRA_DURATION_SEC,
                BenchmarkCellConfig.DEFAULT_DURATION_SEC
            ),
            cellsSpec = intent.getStringExtra(EXTRA_CELLS_SPEC)
        )
    }

    private companion object {
        const val EXTRA_AUTO_START = "auto_start"
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
        const val EXTRA_RUN_ID = "run_id"
        const val EXTRA_DURATION_SEC = "duration_sec"
        const val EXTRA_CELLS_SPEC = "cells_spec"
        const val DEFAULT_PORT = 27183
    }
}
