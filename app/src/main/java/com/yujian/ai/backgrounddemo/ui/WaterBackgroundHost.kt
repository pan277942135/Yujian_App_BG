package com.yujian.ai.backgrounddemo.ui

import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.yujian.ai.backgrounddemo.assets.GlobalWaterAssetRepository
import com.yujian.ai.backgrounddemo.assets.GlobalWaterSceneAssets
import com.yujian.ai.backgrounddemo.assets.GlobalWaterSceneManifest
import com.yujian.ai.backgrounddemo.clock.AmbientWaterClock
import com.yujian.ai.backgrounddemo.geometry.GlobalWaterViewportTransform
import com.yujian.ai.backgrounddemo.model.DegradationLevel
import com.yujian.ai.backgrounddemo.model.PerformanceSnapshot
import com.yujian.ai.backgrounddemo.model.SeedMode
import com.yujian.ai.backgrounddemo.model.WaterRenderParameters
import com.yujian.ai.backgrounddemo.model.WaterTabId
import com.yujian.ai.backgrounddemo.physics.WaterBubble
import com.yujian.ai.backgrounddemo.physics.WaterBubblePool
import com.yujian.ai.backgrounddemo.renderer.AdvancedRealtimeOpticsRenderer
import com.yujian.ai.backgrounddemo.renderer.GlobalWaterAgslProgram
import com.yujian.ai.backgrounddemo.renderer.GlobalWaterShaderAssets
import com.yujian.ai.backgrounddemo.renderer.LightweightAmbientRenderer
import com.yujian.ai.backgrounddemo.renderer.OpticalWater25DRenderer
import com.yujian.ai.backgrounddemo.renderer.WaterBitmapBlitter.drawWaterBitmap
import com.yujian.ai.backgrounddemo.renderer.WaterRenderer
import com.yujian.ai.backgrounddemo.telemetry.WaterLabTelemetryRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

@Composable
fun WaterBackgroundHost(
    activeTab: WaterTabId,
    parameters: WaterRenderParameters,
    seedMode: SeedMode,
    compareOriginalMaster: Boolean,
    resetEpoch: Int,
    telemetryRecorder: WaterLabTelemetryRecorder,
    /** B07: when the V2 GLES renderer is active, suspend V1 animation/shader/bubble/telemetry work. */
    suspended: Boolean = false,
    onAssetsReady: (GlobalWaterSceneAssets) -> Unit,
    onTelemetrySnapshot: (PerformanceSnapshot) -> Unit,
    onViewportChanged: (widthPx: Int, heightPx: Int, density: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current.applicationContext
    val density = LocalDensity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestTelemetryCallback by rememberUpdatedState(onTelemetrySnapshot)
    val latestAssetsCallback by rememberUpdatedState(onAssetsReady)
    val latestViewportCallback by rememberUpdatedState(onViewportChanged)

    val clock = remember { AmbientWaterClock() }
    val bubblePool = remember { WaterBubblePool(maxCapacity = 40) }
    var frameTick by remember { mutableIntStateOf(0) }

    // Pre-allocated native Rects to avoid any per-frame DrawScope heap allocations
    val srcTop = remember { Rect() }
    val srcMid = remember { Rect() }
    val srcBot = remember { Rect() }
    val srcFull = remember { Rect() }
    val dstTop = remember { RectF() }
    val dstMid = remember { RectF() }
    val dstBot = remember { RectF() }
    val dstFull = remember { RectF() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF7ADCF2)),
    ) {
        val viewportSize = with(density) {
            IntSize(
                width = maxWidth.roundToPx().coerceAtLeast(1),
                height = maxHeight.roundToPx().coerceAtLeast(1),
            )
        }
        val viewport = remember(viewportSize) {
            GlobalWaterViewportTransform.resolve(
                widthPx = viewportSize.width.toFloat(),
                heightPx = viewportSize.height.toFloat(),
            )
        }

        LaunchedEffect(viewportSize, density.density) {
            latestViewportCallback(viewportSize.width, viewportSize.height, density.density)
        }

        val apiLevel = Build.VERSION.SDK_INT
        val needsMasks = apiLevel >= Build.VERSION_CODES.TIRAMISU
        var assets by remember {
            mutableStateOf(
                GlobalWaterAssetRepository.peek(
                    includeMasks = needsMasks,
                    includeMasterCompare = compareOriginalMaster,
                ),
            )
        }
        var tab02Program by remember { mutableStateOf<GlobalWaterAgslProgram?>(null) }
        var tab03Program by remember { mutableStateOf<GlobalWaterAgslProgram?>(null) }

        LaunchedEffect(context, viewportSize, needsMasks, compareOriginalMaster) {
            val loaded = runCatching {
                GlobalWaterAssetRepository.load(
                    context = context,
                    viewportWidthPx = viewportSize.width,
                    viewportHeightPx = viewportSize.height,
                    includeMasks = needsMasks,
                    includeMasterCompare = compareOriginalMaster,
                )
            }.onFailure { err ->
                telemetryRecorder.recordError("Asset load failed: ${err.message}")
            }.getOrNull()

            if (loaded != null) {
                assets = loaded
                latestAssetsCallback(loaded)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    loaded.sunlightMaskBitmap != null &&
                    loaded.causticsMaskBitmap != null
                ) {
                    if (tab02Program == null) {
                        tab02Program = runCatching {
                            withContext(Dispatchers.Default) {
                                GlobalWaterAgslProgram.create(
                                    context = context,
                                    shaderAssetPath = GlobalWaterShaderAssets.TAB02_SHADER_ASSET,
                                    assets = loaded,
                                    supportsHeroBubbles = false,
                                )
                            }
                        }.onFailure { err ->
                            telemetryRecorder.recordError("Tab02 AGSL compile failed: ${err.message}")
                        }.getOrNull()
                    }
                    if (tab03Program == null) {
                        tab03Program = runCatching {
                            withContext(Dispatchers.Default) {
                                GlobalWaterAgslProgram.create(
                                    context = context,
                                    shaderAssetPath = GlobalWaterShaderAssets.TAB03_SHADER_ASSET,
                                    assets = loaded,
                                    supportsHeroBubbles = true,
                                )
                            }
                        }.onFailure { err ->
                            telemetryRecorder.recordError("Tab03 AGSL compile failed: ${err.message}")
                        }.getOrNull()
                    }
                }
            }
        }

        val renderer: WaterRenderer = remember(activeTab, tab02Program, tab03Program) {
            when (activeTab) {
                WaterTabId.TAB01 -> LightweightAmbientRenderer()
                WaterTabId.TAB02 -> OpticalWater25DRenderer(tab02Program)
                WaterTabId.TAB03 -> AdvancedRealtimeOpticsRenderer(tab03Program)
            }
        }

        // Reset bubble pool & clock on explicit reset or seed mode switch
        LaunchedEffect(resetEpoch, seedMode) {
            clock.reset()
            telemetryRecorder.resetDegradation()
            telemetryRecorder.resetFrameWindow()
            bubblePool.reset(
                seedMode = seedMode,
                targetCount = parameters.resolvedBubbleCount(activeTab),
                viewport = viewport,
            )
            frameTick++
        }

        // Adjust initial bubbles when switching tabs without re-decoding assets
        LaunchedEffect(activeTab) {
            telemetryRecorder.resetFrameWindow()
            if (bubblePool.activeCount() == 0) {
                bubblePool.reset(
                    seedMode = seedMode,
                    targetCount = parameters.resolvedBubbleCount(activeTab),
                    viewport = viewport,
                )
            }
            frameTick++
        }

        DisposableEffect(lifecycleOwner.lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_STOP -> clock.pause(System.nanoTime())
                    Lifecycle.Event.ON_START -> clock.resume(System.nanoTime())
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                clock.resume(System.nanoTime())
            }
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }

        val shaderReady = when (activeTab) {
            WaterTabId.TAB01 -> false
            WaterTabId.TAB02 -> tab02Program != null
            WaterTabId.TAB03 -> tab03Program != null
        }

        // Animation & telemetry loop (stops completely when motionEnabled == false to save power)
        LaunchedEffect(
            lifecycleOwner.lifecycle,
            activeTab,
            parameters,
            compareOriginalMaster,
            shaderReady,
            viewport,
            suspended,
        ) {
            // B07: no dual-renderer execution. While V2 owns the screen, V1 stops its frame loop,
            // bubble simulation, shader/telemetry updates entirely (static plate remains as backdrop).
            if (suspended) return@LaunchedEffect
            if (!parameters.motionEnabled || compareOriginalMaster) {
                val degradeLevel = telemetryRecorder.currentDegradationLevel()
                val requestedCount = parameters.resolvedBubbleCount(activeTab)
                val targetBubbles = if (compareOriginalMaster || !parameters.bubblesEnabled) 0 else telemetryRecorder.effectiveBubbleCount(requestedCount)
                bubblePool.update(
                    elapsedSeconds = clock.elapsedSeconds(System.nanoTime(), false),
                    targetCount = targetBubbles,
                    speedMultiplier = 0f,
                    viewport = viewport,
                )
                val renderPath = renderer.resolveRenderPath(
                    apiLevel = apiLevel,
                    shaderReady = shaderReady,
                    compareMasterOnly = compareOriginalMaster,
                    degradationLevel = degradeLevel,
                )
                latestTelemetryCallback(
                    PerformanceSnapshot(
                        fps = 0f,
                        p50FrameTimeMs = 0f,
                        p95FrameTimeMs = 0f,
                        jankCount = 0,
                        totalFrames = 0L,
                        degradationLevel = degradeLevel,
                        activeBubbleCount = targetBubbles,
                        renderPath = renderPath,
                        shaderVariant = if (compareOriginalMaster) "NONE_ORIGINAL_MASTER" else "PAUSED",
                    ),
                )
                frameTick++
                return@LaunchedEffect
            }

            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var lastRenderedFrameNanos = 0L
                while (isActive) {
                    withFrameNanos { frameNanos ->
                        val degradeLevel = telemetryRecorder.currentDegradationLevel()
                        val effectiveCap = if (degradeLevel.level >= DegradationLevel.CAP_30_FPS.level ||
                            parameters.targetFpsCap <= 30
                        ) {
                            30
                        } else {
                            60
                        }
                        if (effectiveCap == 30 && lastRenderedFrameNanos != 0L &&
                            (frameNanos - lastRenderedFrameNanos) < 30_000_000L
                        ) {
                            return@withFrameNanos
                        }
                        lastRenderedFrameNanos = frameNanos

                        val elapsed = clock.elapsedSeconds(frameNanos, parameters.motionEnabled)
                        val requestedCount = parameters.resolvedBubbleCount(activeTab)
                        val targetBubbles = telemetryRecorder.effectiveBubbleCount(requestedCount)

                        if (degradeLevel != DegradationLevel.STATIC_FALLBACK && parameters.bubblesEnabled) {
                            bubblePool.update(
                                elapsedSeconds = elapsed,
                                targetCount = targetBubbles,
                                speedMultiplier = parameters.bubbleSpeed,
                                viewport = viewport,
                            )
                        } else {
                            bubblePool.update(
                                elapsedSeconds = elapsed,
                                targetCount = 0,
                                speedMultiplier = parameters.bubbleSpeed,
                                viewport = viewport,
                            )
                        }

                        val renderPath = renderer.resolveRenderPath(
                            apiLevel = apiLevel,
                            shaderReady = shaderReady,
                            compareMasterOnly = compareOriginalMaster,
                            degradationLevel = degradeLevel,
                        )
                        val shaderVariant = when {
                            activeTab == WaterTabId.TAB01 -> "CANVAS_ONLY"
                            activeTab == WaterTabId.TAB02 && tab02Program != null -> "AGSL_TAB02_2_5D"
                            activeTab == WaterTabId.TAB03 && tab03Program != null -> "AGSL_TAB03_FULL"
                            else -> "API24_32_CANVAS_FALLBACK"
                        }
                        val snap = telemetryRecorder.onFrame(
                            frameTimeNanos = frameNanos,
                            context = context,
                            tabId = activeTab,
                            renderPath = renderPath,
                            shaderVariant = shaderVariant,
                            parameters = parameters,
                            activeBubbleCount = bubblePool.activeCount(),
                            viewportWidth = viewportSize.width,
                            viewportHeight = viewportSize.height,
                            density = density.density,
                            assetSha256 = assets?.manifest?.masterAsset?.sha256
                                ?: GlobalWaterSceneManifest.EXPECTED_MASTER_SHA256,
                        )
                        if (snap != null) {
                            latestTelemetryCallback(snap)
                        }
                        frameTick++
                    }
                }
            }
        }

        val loadedAssets = assets
        if (loadedAssets != null) {
            val activeBitmap = if (compareOriginalMaster && loadedAssets.masterCompareBitmap != null) {
                loadedAssets.masterCompareBitmap
            } else {
                loadedAssets.cleanPlateBitmap
            }
            val degradation = telemetryRecorder.currentDegradationLevel()
            val supportsAgslEffect = !suspended && !compareOriginalMaster &&
                degradation != DegradationLevel.STATIC_FALLBACK &&
                apiLevel >= Build.VERSION_CODES.TIRAMISU &&
                ((activeTab == WaterTabId.TAB02 && tab02Program != null &&
                    (parameters.sunlightEnabled || parameters.causticsEnabled || parameters.refractionEnabled)) ||
                    (activeTab == WaterTabId.TAB03 && tab03Program != null &&
                        (parameters.sunlightEnabled || parameters.causticsEnabled || parameters.refractionEnabled || parameters.bubblesEnabled)))

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .testTag("water_canvas_host"),
            ) {
                // Layer 1: Frozen Clean Plate (or Original Master) + optional AGSL optical RenderEffect
                // Reading frameTick inside graphicsLayer/Canvas keeps composition at 0Hz during animation!
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (supportsAgslEffect) {
                                Modifier.graphicsLayer {
                                    frameTick
                                    val elapsedNow = clock.elapsedSeconds(System.nanoTime(), parameters.motionEnabled)
                                    val snapshot = bubblePool.activeBubblesSnapshot()
                                    val heroes = if (activeTab == WaterTabId.TAB03) {
                                        snapshot.sortedByDescending { it.depth }.take(8)
                                    } else {
                                        emptyList()
                                    }
                                    renderEffect = renderer.buildRenderEffect(
                                        apiLevel = apiLevel,
                                        viewport = viewport,
                                        parameters = parameters,
                                        elapsedSeconds = elapsedNow,
                                        heroBubbles = heroes,
                                        degradationLevel = telemetryRecorder.currentDegradationLevel(),
                                        compareMasterOnly = compareOriginalMaster,
                                    )
                                }
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    frameTick
                    drawWaterBitmap(
                        bitmap = activeBitmap,
                        viewport = viewport,
                        srcRectTop = srcTop,
                        srcRectMid = srcMid,
                        srcRectBot = srcBot,
                        srcRectFull = srcFull,
                        dstRectTop = dstTop,
                        dstRectMid = dstMid,
                        dstRectBot = dstBot,
                        dstRectFull = dstFull,
                    )
                }

                // Layer 2: Dynamic Canvas bubbles & API 24-32 optical fallback overlay
                Canvas(modifier = Modifier.fillMaxSize()) {
                    frameTick
                    val currentBubbles = if (suspended) emptyList() else bubblePool.activeBubblesSnapshot()
                    with(renderer) {
                        drawOverlay(
                            viewport = viewport,
                            parameters = parameters,
                            bubbles = currentBubbles,
                            degradationLevel = telemetryRecorder.currentDegradationLevel(),
                            compareMasterOnly = compareOriginalMaster,
                            agslActive = supportsAgslEffect,
                        )
                    }
                }
            }
        }
    }
}
