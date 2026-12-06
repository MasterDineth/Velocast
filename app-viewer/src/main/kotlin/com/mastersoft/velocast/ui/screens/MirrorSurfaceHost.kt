package com.mastersoft.velocast.ui.screens

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.TouchPipeline
import com.mastersoft.velocast.client.ViewportMapper

/**
 * Applies immersive full-screen system bar hiding, `FLAG_KEEP_SCREEN_ON`, and
 * `ON_START`/`ON_STOP` resume/pause callbacks while the Mirror viewer is visible (`S13B`).
 */
@Composable
fun MirrorWindowEffects(onHostStart: () -> Unit, onHostStop: () -> Unit) {
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentStart by rememberUpdatedState(onHostStart)
    val currentStop by rememberUpdatedState(onHostStop)

    DisposableEffect(view) {
        val window = view.context.findViewerActivity()?.window
        val hadKeepScreenOn = window != null &&
            (window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
        val prevCutoutMode = if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode
        } else {
            0
        }

        if (window != null) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        onDispose {
            if (window != null) {
                if (!hadKeepScreenOn) {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    window.attributes = window.attributes.apply {
                        layoutInDisplayCutoutMode = prevCutoutMode
                    }
                }
                WindowInsetsControllerCompat(window, window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> currentStart()
                Lifecycle.Event.ON_STOP -> currentStop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
}

/**
 * Hosts the mirror [SurfaceView] inside Compose via [AndroidView], applying `VIDEO_SIZE`
 * letterboxing and routing multi-touch events into [TouchPipeline].
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun MirrorSurfaceHost(
    deviceName: String,
    streamWidth: Int,
    streamHeight: Int,
    touchPipelineProvider: () -> TouchPipeline?,
    onSurfaceChanged: (Surface?) -> Unit,
    onSurfaceViewReady: (SurfaceView?) -> Unit,
    modifier: Modifier = Modifier,
    registerNextFrameCallback: ((() -> Unit) -> Unit)? = null
) {
    val fallbackMapper = remember { ViewportMapper() }
    val currentPipelineProvider by rememberUpdatedState(touchPipelineProvider)
    val currentSurfaceChanged by rememberUpdatedState(onSurfaceChanged)
    val currentViewReady by rememberUpdatedState(onSurfaceViewReady)
    val currentNextFrameCallback by rememberUpdatedState(registerNextFrameCallback)
    val currentStreamSize by rememberUpdatedState(streamWidth to streamHeight)
    val freezeController = remember { SurfaceFreezeOverlayController() }
    val description = stringResource(
        R.string.viewer_surface_content_description,
        deviceName.ifBlank { stringResource(R.string.devices_unknown_model) }
    )

    DisposableEffect(Unit) {
        onDispose {
            freezeController.clear()
            currentViewReady(null)
        }
    }

    AndroidView(
        modifier = modifier.semantics { contentDescription = description },
        factory = { context ->
            buildMirrorContainer(
                context = context,
                mapperProvider = { currentPipelineProvider()?.viewportMapper ?: fallbackMapper },
                pipelineProvider = { currentPipelineProvider() },
                streamSizeProvider = { currentStreamSize },
                freezeController = freezeController,
                onSurfaceChanged = { surface -> currentSurfaceChanged(surface) },
                onSurfaceViewReady = { view -> currentViewReady(view) }
            )
        },
        update = { container ->
            val surfaceView = container.getChildAt(0) as? SurfaceView ?: return@AndroidView
            val freezeView = container.getChildAt(1) as? ImageView
            freezeController.onStreamSizeObserved(
                surfaceView = surfaceView,
                freezeView = freezeView,
                streamWidth = streamWidth,
                streamHeight = streamHeight,
                registerNextFrameCallback = currentNextFrameCallback
            )
            layoutLetterboxedSurface(
                container = container,
                surfaceView = surfaceView,
                freezeView = freezeView,
                mapper = currentPipelineProvider()?.viewportMapper ?: fallbackMapper,
                streamWidth = streamWidth,
                streamHeight = streamHeight
            )
        }
    )
}

@SuppressLint("ClickableViewAccessibility")
private fun buildMirrorContainer(
    context: Context,
    mapperProvider: () -> ViewportMapper,
    pipelineProvider: () -> TouchPipeline?,
    streamSizeProvider: () -> Pair<Int, Int>,
    freezeController: SurfaceFreezeOverlayController,
    onSurfaceChanged: (Surface?) -> Unit,
    onSurfaceViewReady: (SurfaceView) -> Unit
): FrameLayout {
    val container = FrameLayout(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    }
    val surfaceView = SurfaceView(context).apply {
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.CENTER
        )
    }
    val freezeView = ImageView(context).apply {
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.CENTER
        )
        scaleType = ImageView.ScaleType.FIT_CENTER
        visibility = View.GONE
    }
    surfaceView.holder.addCallback(
        object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = onSurfaceChanged(holder.surface)

            override fun surfaceChanged(
                holder: SurfaceHolder,
                format: Int,
                width: Int,
                height: Int
            ) {
                val (w, h) = streamSizeProvider()
                layoutLetterboxedSurface(container, surfaceView, freezeView, mapperProvider(), w, h)
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                freezeController.clear()
                onSurfaceChanged(null)
            }
        }
    )
    container.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        val (w, h) = streamSizeProvider()
        layoutLetterboxedSurface(container, surfaceView, freezeView, mapperProvider(), w, h)
    }
    container.setOnTouchListener { _, event -> dispatchMirrorTouch(pipelineProvider(), event) }
    container.addView(surfaceView)
    container.addView(freezeView)
    onSurfaceViewReady(surfaceView)
    return container
}

private fun layoutLetterboxedSurface(
    container: FrameLayout,
    surfaceView: SurfaceView,
    freezeView: ImageView?,
    mapper: ViewportMapper,
    streamWidth: Int,
    streamHeight: Int
) {
    val containerW = container.width
    val containerH = container.height
    if (containerW <= 0 || containerH <= 0) return
    if (streamWidth > 0 && streamHeight > 0) {
        mapper.updateStreamDimensions(streamWidth, streamHeight)
    }
    val rect = mapper.updateContainerSize(containerW, containerH)
    val targetW = rect.width.toInt().coerceAtLeast(1)
    val targetH = rect.height.toInt().coerceAtLeast(1)
    applyLetterboxLayout(surfaceView, targetW, targetH)
    if (freezeView != null) {
        applyLetterboxLayout(freezeView, targetW, targetH)
    }
}

private fun applyLetterboxLayout(view: View, targetW: Int, targetH: Int) {
    val params = view.layoutParams as? FrameLayout.LayoutParams
        ?: FrameLayout.LayoutParams(targetW, targetH, Gravity.CENTER)
    if (params.width != targetW || params.height != targetH) {
        params.width = targetW
        params.height = targetH
        params.gravity = Gravity.CENTER
        view.layoutParams = params
    }
}

private class SurfaceFreezeOverlayController {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastWidth = 0
    private var lastHeight = 0
    private var cachedBitmap: Bitmap? = null
    private var activeFreezeView: ImageView? = null
    private val hideRunnable = Runnable { hideFreezeOverlay() }

    fun onStreamSizeObserved(
        surfaceView: SurfaceView,
        freezeView: ImageView?,
        streamWidth: Int,
        streamHeight: Int,
        registerNextFrameCallback: ((() -> Unit) -> Unit)?
    ) {
        if (streamWidth <= 0 || streamHeight <= 0) return
        val hadSize = lastWidth > 0 && lastHeight > 0
        val sizeChanged = streamWidth != lastWidth || streamHeight != lastHeight
        lastWidth = streamWidth
        lastHeight = streamHeight
        if (!hadSize || !sizeChanged || freezeView == null) return

        captureFreezeFrame(surfaceView, freezeView, registerNextFrameCallback)
    }

    fun clear() {
        mainHandler.removeCallbacks(hideRunnable)
        activeFreezeView?.setImageBitmap(null)
        activeFreezeView?.visibility = View.GONE
        activeFreezeView = null
        cachedBitmap?.recycle()
        cachedBitmap = null
    }

    private fun captureFreezeFrame(
        surfaceView: SurfaceView,
        freezeView: ImageView,
        registerNextFrameCallback: ((() -> Unit) -> Unit)?
    ) {
        val w = surfaceView.width
        val h = surfaceView.height
        val surface = surfaceView.holder.surface
        val hasSurface = surface != null && surface.isValid
        if (w <= 0 || h <= 0 || !hasSurface) return

        val bitmap = obtainBitmap(w, h)
        activeFreezeView = freezeView
        try {
            PixelCopy.request(
                surfaceView,
                bitmap,
                { copyResult ->
                    if (copyResult == PixelCopy.SUCCESS) {
                        freezeView.setImageBitmap(bitmap)
                        freezeView.visibility = View.VISIBLE
                        scheduleHide(registerNextFrameCallback)
                    }
                },
                mainHandler
            )
        } catch (_: IllegalArgumentException) {
            hideFreezeOverlay()
        }
    }

    private fun scheduleHide(registerNextFrameCallback: ((() -> Unit) -> Unit)?) {
        mainHandler.removeCallbacks(hideRunnable)
        mainHandler.postDelayed(hideRunnable, FREEZE_TIMEOUT_MS)
        registerNextFrameCallback?.invoke {
            mainHandler.post(hideRunnable)
        }
    }

    private fun hideFreezeOverlay() {
        mainHandler.removeCallbacks(hideRunnable)
        activeFreezeView?.visibility = View.GONE
        activeFreezeView?.setImageBitmap(null)
    }

    private fun obtainBitmap(width: Int, height: Int): Bitmap {
        val existing = cachedBitmap
        val reusable = existing != null && !existing.isRecycled
        if (reusable && existing.width == width && existing.height == height) {
            return existing
        }
        existing?.recycle()
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            cachedBitmap = it
        }
    }

    private companion object {
        const val FREEZE_TIMEOUT_MS = 500L
    }
}

private fun dispatchMirrorTouch(pipeline: TouchPipeline?, event: MotionEvent): Boolean {
    if (pipeline == null) return false
    var handled = true
    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            val index = event.actionIndex
            handled = pipeline.onRawDown(
                event.getPointerId(index),
                event.getX(index),
                event.getY(index)
            )
        }

        MotionEvent.ACTION_POINTER_DOWN -> {
            val index = event.actionIndex
            pipeline.onRawDown(
                event.getPointerId(index),
                event.getX(index),
                event.getY(index)
            )
        }

        MotionEvent.ACTION_MOVE -> {
            for (i in 0 until event.pointerCount) {
                pipeline.onRawMove(event.getPointerId(i), event.getX(i), event.getY(i))
            }
        }

        MotionEvent.ACTION_POINTER_UP,
        MotionEvent.ACTION_UP -> {
            val index = event.actionIndex
            pipeline.onRawUp(event.getPointerId(index), event.getX(index), event.getY(index))
        }

        MotionEvent.ACTION_CANCEL -> pipeline.cancelAllPointers()
    }
    return handled
}

private tailrec fun Context.findViewerActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findViewerActivity()
    else -> null
}
