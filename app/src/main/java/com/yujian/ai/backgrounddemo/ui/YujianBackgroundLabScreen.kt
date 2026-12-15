package com.yujian.ai.backgrounddemo.ui

import android.content.Intent
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import com.example.BuildConfig
import com.example.R
import com.yujian.ai.backgrounddemo.assets.GlobalWaterAssetRepository
import com.yujian.ai.backgrounddemo.assets.GlobalWaterSceneAssets
import com.yujian.ai.backgrounddemo.model.EffectiveRenderer
import com.yujian.ai.backgrounddemo.model.Tab03Version
import com.yujian.ai.backgrounddemo.model.Water3DDebugMode
import com.yujian.ai.backgrounddemo.model.WaterTabId
import com.yujian.ai.backgrounddemo.scene3d.gl.SurfaceOutputImageValidator
import com.yujian.ai.backgrounddemo.scene3d.gl.WaterBackground3DHost
import com.yujian.ai.backgrounddemo.scene3d.gl.WaterGLSurfaceView
import com.yujian.ai.backgrounddemo.scene3d.gl.WaterScene3DRenderer.DebugMode
import com.yujian.ai.backgrounddemo.telemetry.EvidenceCaptureController
import com.yujian.ai.backgrounddemo.telemetry.EvidenceZipExporter
import com.yujian.ai.backgrounddemo.telemetry.EvidenceZipExporterV2
import com.yujian.ai.backgrounddemo.telemetry.V2EvidenceExportCoordinator
import com.yujian.ai.backgrounddemo.telemetry.WaterLabTelemetryRecorder
import java.util.Locale

@Composable
fun YujianBackgroundLabScreen(
    viewModel: YujianBackgroundLabViewModel = viewModel(),
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val rootView = LocalView.current
    val telemetryRecorder = remember { WaterLabTelemetryRecorder() }
    var loadedAssets by remember { mutableStateOf<GlobalWaterSceneAssets?>(null) }
    var viewportWidth by remember { mutableIntStateOf(1080) }
    var viewportHeight by remember { mutableIntStateOf(2400) }
    var viewportDensity by remember { mutableFloatStateOf(3f) }
    var v2Host by remember { mutableStateOf<WaterGLSurfaceView?>(null) }
    val exportScope = rememberCoroutineScope()

    LaunchedEffect(state.v1HostAllowed) {
        if (!state.v1HostAllowed) {
            loadedAssets = null
            GlobalWaterAssetRepository.release()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        // V2.0 real 3D water world (Tab03 only). Placed BEFORE V1 in Compose layer order so V1 covers
        // the window cleanly during STARTUP_PROTECTION_V1 while keeping GLSurfaceView VISIBLE so its
        // SurfaceHolder initializes and PixelCopy verifies the real output before V1 unmounts.
        val v2Failed = state.actualRenderer == EffectiveRenderer.TAB03_V2_FALLBACK &&
            state.v2LifecycleStage == "FAILED"
        if (state.activeTab == WaterTabId.TAB03 &&
            state.tab03Version == Tab03Version.V2 &&
            !state.compareOriginalMaster &&
            !v2Failed
        ) {
            key(state.v2RetryToken) {
                WaterBackground3DHost(
                    modifier = Modifier.fillMaxSize(),
                    outputVerified = state.v2OutputVerified,
                    debugMode = when (state.v2DebugMode) {
                        Water3DDebugMode.NEUTRAL -> DebugMode.NEUTRAL
                        Water3DDebugMode.DEPTH -> DebugMode.DEPTH
                        Water3DDebugMode.NORMAL -> DebugMode.NORMAL
                        Water3DDebugMode.WIREFRAME -> DebugMode.WIREFRAME
                        Water3DDebugMode.CAUSTICS_ONLY -> DebugMode.CAUSTICS_ONLY
                        Water3DDebugMode.OPTICS_ONLY -> DebugMode.OPTICS_ONLY
                        Water3DDebugMode.VOLUME_LIGHT_ONLY -> DebugMode.VOLUME_LIGHT_ONLY
                    },
                    params = state.v2SceneParams.copy(
                        driftEnabled = state.v2DriftEnabled,
                        volumetricEnabled = state.v2SceneParams.volumetricEnabled && state.activeParameters.sunlightEnabled,
                        bubblesEnabled = state.v2SceneParams.bubblesEnabled && state.activeParameters.bubblesEnabled,
                        bubbleDensity = state.activeParameters.bubbleDensity,
                    ),
                    paused = !state.activeParameters.motionEnabled,
                    seedEpoch = state.v2SeedEpoch,
                    resetEpoch = state.resetEpoch,
                    onReadyEvent = { event -> viewModel.onV2LifecycleEvent(event) },
                    onReady = { ready, detail -> viewModel.onV2Ready(ready, detail) },
                    onFrameStats = { cpu, first -> viewModel.onV2FrameStats(cpu, first) },
                    onQuality = { level -> viewModel.onV2Quality(level) },
                    viewRef = { v2Host = it },
                    onHostDisposed = { disposed -> if (v2Host === disposed) v2Host = null },
                    staticBackgroundMode = state.staticBackgroundMode.code,
                    staticBackgroundParticipation = state.staticBackgroundParticipation.code,
                    v1HostMounted = state.v1HostAllowed,
                )
            }
        }

        // Full-bleed water background renderer (V1 path: Tab01/Tab02/Tab03-V1/startup guard/fallback/master).
        // Unmounted completely once V2 SURFACE_OUTPUT_VERIFIED owns the screen or in STATIC_BACKGROUND_DISABLED.
        if (state.v1HostAllowed) {
            WaterBackgroundHost(
                activeTab = state.activeTab,
                parameters = state.activeParameters,
                seedMode = state.seedMode,
                compareOriginalMaster = state.compareOriginalMaster,
                resetEpoch = state.resetEpoch,
                telemetryRecorder = telemetryRecorder,
                onAssetsReady = { loadedAssets = it },
                onTelemetrySnapshot = { viewModel.onTelemetryUpdated(it) },
                onViewportChanged = { w, h, d ->
                    viewportWidth = w
                    viewportHeight = h
                    viewportDensity = d
                },
                suspended = state.activeTab == WaterTabId.TAB03 &&
                    state.tab03Version == Tab03Version.V2 &&
                    !state.compareOriginalMaster &&
                    state.v2OutputVerified &&
                    state.actualRenderer == EffectiveRenderer.TAB03_V2_ACTIVE,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // R06-A §06: user-visible failure + explicit retry (never an infinite automatic retry).
        if (v2Failed) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color(0xDDB32626),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp)
                    .clickable { viewModel.retryV2() }
                    .testTag("v2_failure_retry"),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "V2 三维背景初始化失败，已恢复兼容背景",
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(8.dp))
                    state.v2StallReason?.let { reason ->
                        Text(
                            text = reason,
                            color = Color(0xFFFFCDD2),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 3,
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    Text(
                        text = "点击重试 V2",
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        // Top floating tab selector + telemetry pill (leaves central ~60% clean!)
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .widthIn(max = 600.dp)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TopTabSwitcherBar(
                activeTab = state.activeTab,
                onSelectTab = { viewModel.selectTab(it) },
            )

            Spacer(Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.showTelemetryChip) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xCC062D3B),
                        modifier = Modifier
                            .clickable { viewModel.toggleTelemetryChip() }
                            .testTag("fps_telemetry_chip"),
                    ) {
                        val t = state.telemetry
                        Text(
                            text = String.format(
                                Locale.US,
                                "%.0f FPS · P95 %.1fms · %s",
                                t.fps,
                                t.p95FrameTimeMs,
                                if (state.compareOriginalMaster) "MASTER_RAW" else t.shaderVariant,
                            ),
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                } else {
                    Spacer(Modifier.width(1.dp))
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = state.compareOriginalMaster,
                        enabled = state.compareMasterAllowed,
                        onClick = { viewModel.toggleCompareOriginalMaster() },
                        label = {
                            Text(
                                text = stringResource(R.string.compare_original_master),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Compare,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = Color(0x99062D3B),
                            labelColor = Color.White,
                            iconColor = Color.White,
                            selectedContainerColor = Color(0xFFE0F7FA),
                            selectedLabelColor = Color(0xFF062D3B),
                            selectedLeadingIconColor = Color(0xFF062D3B),
                        ),
                        modifier = Modifier.testTag("compare_master_toggle"),
                    )

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0x99062D3B),
                    ) {
                        IconButton(
                            onClick = { viewModel.toggleControlsExpanded() },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("hud_visibility_toggle"),
                        ) {
                            Icon(
                                imageVector = if (state.controlsExpanded) {
                                    Icons.Rounded.VisibilityOff
                                } else {
                                    Icons.Rounded.Visibility
                                },
                                contentDescription = stringResource(R.string.cd_toggle_controls),
                                tint = Color.White,
                            )
                        }
                    }
                }
            }
        }

        // Bottom control & diagnostics sheet (collapsible for unobstructed screen recording)
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            AnimatedVisibility(visible = state.controlsExpanded) {
                LabControlSheet(
                    state = state,
                    assets = loadedAssets,
                    onTogglePlayPause = { viewModel.togglePlayPause() },
                    onReset = { viewModel.resetActiveTab() },
                    onToggleSeedMode = { viewModel.toggleSeedMode() },
                    onToggleControlsPanel = { showDiag -> viewModel.setShowDiagnosticsPanel(showDiag) },
                    onExportEvidence = {
                        runCatching {
                            val result = EvidenceZipExporter.export(
                                context = context,
                                recorder = telemetryRecorder,
                                activeTab = state.activeTab,
                                parameters = state.activeParameters,
                                seedMode = state.seedMode,
                                compareMasterOnly = state.compareOriginalMaster,
                                snapshot = state.telemetry,
                                manifest = loadedAssets?.manifest,
                                masterIdentityVerified = loadedAssets?.masterIdentityVerified == true,
                                cleanPlateVerified = loadedAssets?.cleanPlateVerified == true,
                                viewportWidth = viewportWidth,
                                viewportHeight = viewportHeight,
                                density = viewportDensity,
                            )
                            viewModel.onEvidenceExported(
                                result,
                                "已导出 ${result.zipFile.name} (${result.byteSize / 1024} KiB, SHA256: ${result.sha256.take(16)}...)",
                            )
                            val uri = FileProvider.getUriForFile(
                                context,
                                "${BuildConfig.APPLICATION_ID}.fileprovider",
                                result.zipFile,
                            )
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "application/zip"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(
                                Intent.createChooser(shareIntent, "分享诊断证据包")
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }.onFailure { err ->
                            telemetryRecorder.recordError("Evidence export failed: ${err.message}")
                            viewModel.onEvidenceExported(null, "导出失败: ${err.message}")
                        }
                    },
                    onUpdateParameters = { transform -> viewModel.updateActiveParameters(transform) },
                    onTab03VersionChange = { viewModel.setTab03Version(it) },
                    onV2DebugModeChange = { viewModel.setV2DebugMode(it) },
                    onStaticBackgroundModeChange = { viewModel.setStaticBackgroundMode(it) },
                    onV2DriftChange = { viewModel.setV2DriftEnabled(it) },
                    onV2SceneParamChange = { viewModel.updateV2SceneParams(it) },
                    onV2ResetScene = { viewModel.resetV2SceneParams() },
                    onExportV2Evidence = {
                        if (!state.evidenceCaptureInProgress) {
                            viewModel.setEvidenceCaptureInProgress(true)
                            exportScope.launch(Dispatchers.Default) {
                                try {
                                    val saved = viewModel.snapshotUserStateForCapture()
                                    val capturer = object : EvidenceCaptureController.FrameCapturer {
                                        override fun saveUserState() = Unit

                                        override fun applyMode(
                                            spec: EvidenceCaptureController.ShotSpec,
                                            onValidFrame: () -> Unit,
                                        ) {
                                            if (V2EvidenceExportCoordinator.isV1OrMasterShot(spec.name)) {
                                                viewModel.applyV1CaptureMode(spec.name)
                                                runBlocking { V2EvidenceExportCoordinator.awaitUiFrame() }
                                            } else {
                                                viewModel.switchToTab03V2ForCapture(saved.staticBackgroundMode)
                                                runBlocking { V2EvidenceExportCoordinator.awaitLiveGlHost { v2Host } }
                                            }
                                            onValidFrame()
                                        }

                                        override fun captureCurrentFrame(spec: EvidenceCaptureController.ShotSpec): ByteArray? =
                                            captureCurrentFrameWithMetadata(spec).png

                                        override fun captureCurrentFrameWithMetadata(
                                            spec: EvidenceCaptureController.ShotSpec,
                                        ): EvidenceCaptureController.CapturedFrame {
                                            return if (V2EvidenceExportCoordinator.isV1OrMasterShot(spec.name)) {
                                                V2EvidenceExportCoordinator.captureV1WindowFrame(rootView, spec)
                                            } else {
                                                V2EvidenceExportCoordinator.captureV2ModeShotBlocking(v2Host, spec)
                                            }
                                        }

                                        override fun restoreUserState() {
                                            runBlocking {
                                                V2EvidenceExportCoordinator.endHostCaptureSession(v2Host)
                                            }
                                            viewModel.restoreUserStateAfterCapture(saved)
                                        }

                                        override fun abort() {
                                            restoreUserState()
                                        }
                                    }

                                    val controller = EvidenceCaptureController(
                                        capturer = capturer,
                                        imageValidator = { spec, png, meta ->
                                            val renderMeta = meta?.takeIf { it.hostInstanceId > 0L }?.let {
                                                SurfaceOutputImageValidator.RenderMetadata(
                                                    hostInstanceId = it.hostInstanceId,
                                                    contextGeneration = it.contextGeneration,
                                                    surfaceGeneration = it.surfaceGeneration,
                                                    frameId = it.frameId,
                                                    executedPasses = it.executedPasses,
                                                )
                                            }
                                            SurfaceOutputImageValidator.validatePngBytes(
                                                pngBytes = png,
                                                metadata = renderMeta,
                                                profile = SurfaceOutputImageValidator.profileForShot(spec.name),
                                            )
                                        },
                                    )
                                    val shotResults = controller.runAll(
                                        onValidFrameWait = { spec, cb ->
                                            var ready = false
                                            capturer.applyMode(spec) {
                                                ready = if (V2EvidenceExportCoordinator.isV1OrMasterShot(spec.name)) {
                                                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && rootView.isAttachedToWindow
                                                } else {
                                                    v2Host?.hasLiveGlSurface() == true
                                                }
                                            }
                                            cb(ready)
                                        },
                                        onProgress = { _, _ -> },
                                    )
                                    val manifest = controller.toManifest(shotResults)
                                    val capturedPngs = controller.capturedBytes(shotResults)
                                    val snap = V2EvidenceExportCoordinator.captureRuntimeSnapshot(
                                        host = v2Host,
                                        uiState = viewModel.uiState.value,
                                        capturedPngs = capturedPngs,
                                        captureManifest = manifest,
                                    )
                                    val result = withContext(Dispatchers.IO) {
                                        EvidenceZipExporterV2.exportImmutable(
                                            context = context,
                                            recorder = telemetryRecorder,
                                            snapshot = snap,
                                        )
                                    }
                                    val capturedCount = shotResults.count { it.status == "CAPTURED" }
                                    withContext(Dispatchers.Main) {
                                        viewModel.onEvidenceExported(
                                            null,
                                            "已导出 V2 Evidence: ${result.zipFile.name} (截图 $capturedCount/${shotResults.size}, ${result.entryCount} 条目, ${result.byteSize / 1024} KiB)",
                                        )
                                        runCatching {
                                            val uri = FileProvider.getUriForFile(
                                                context, "${BuildConfig.APPLICATION_ID}.fileprovider", result.zipFile,
                                            )
                                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "application/zip"
                                                putExtra(Intent.EXTRA_STREAM, uri)
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            context.startActivity(
                                                Intent.createChooser(shareIntent, "分享 V2 诊断证据包")
                                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                            )
                                        }
                                    }
                                } catch (err: Throwable) {
                                    telemetryRecorder.recordError("V2 Evidence export failed: ${err.message}")
                                    withContext(Dispatchers.Main) {
                                        viewModel.onEvidenceExported(null, "V2 导出失败: ${err.message}")
                                    }
                                } finally {
                                    viewModel.setEvidenceCaptureInProgress(false)
                                }
                            }
                        }
                    },
                )
            }

            if (!state.controlsExpanded) {
                Surface(
                    onClick = { viewModel.toggleControlsExpanded() },
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xAA062D3B),
                    modifier = Modifier
                        .padding(bottom = 24.dp)
                        .heightIn(min = 48.dp)
                        .testTag("expand_hud_pill"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowUp,
                            contentDescription = stringResource(R.string.cd_toggle_controls),
                            tint = Color.White,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "${state.activeTab.title} · 展开控制栏",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TopTabSwitcherBar(
    activeTab: WaterTabId,
    onSelectTab: (WaterTabId) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(0xB8062D3B),
        tonalElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            WaterTabId.entries.forEach { tab ->
                val selected = tab == activeTab
                val tag = when (tab) {
                    WaterTabId.TAB01 -> "tab_01_button"
                    WaterTabId.TAB02 -> "tab_02_button"
                    WaterTabId.TAB03 -> "tab_03_button"
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (selected) Color(0xFFE5FAFF) else Color.Transparent,
                        )
                        .clickable { onSelectTab(tab) }
                        .padding(horizontal = 6.dp, vertical = 8.dp)
                        .testTag(tag),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = tab.title,
                        color = if (selected) Color(0xFF043242) else Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
