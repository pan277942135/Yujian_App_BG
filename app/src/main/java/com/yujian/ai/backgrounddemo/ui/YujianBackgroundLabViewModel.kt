package com.yujian.ai.backgrounddemo.ui

import androidx.lifecycle.ViewModel
import com.yujian.ai.backgrounddemo.model.EffectiveRenderer
import com.yujian.ai.backgrounddemo.model.PerformanceSnapshot
import com.yujian.ai.backgrounddemo.model.SeedMode
import com.yujian.ai.backgrounddemo.model.StaticBackgroundMode
import com.yujian.ai.backgrounddemo.model.StaticBackgroundParticipation
import com.yujian.ai.backgrounddemo.model.Tab03Version
import com.yujian.ai.backgrounddemo.model.Water3DDebugMode
import com.yujian.ai.backgrounddemo.model.WaterRenderParameters
import com.yujian.ai.backgrounddemo.model.WaterTabId
import com.yujian.ai.backgrounddemo.scene3d.WaterSceneParams
import com.yujian.ai.backgrounddemo.scene3d.gl.V2FirstFrameState
import com.yujian.ai.backgrounddemo.scene3d.gl.V2LifecycleEvent
import com.yujian.ai.backgrounddemo.scene3d.gl.V2ReadyEvent
import com.yujian.ai.backgrounddemo.telemetry.EvidenceExportResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SavedLabCaptureState(
    val activeTab: WaterTabId,
    val tab03Version: Tab03Version,
    val parametersByTab: Map<WaterTabId, WaterRenderParameters>,
    val seedMode: SeedMode,
    val compareOriginalMaster: Boolean,
    val v2DebugMode: Water3DDebugMode,
    val v2DriftEnabled: Boolean,
    val v2SceneParams: WaterSceneParams,
    val staticBackgroundMode: StaticBackgroundMode,
)

data class WaterLabUiState(
    val activeTab: WaterTabId = WaterTabId.TAB02,
    val parametersByTab: Map<WaterTabId, WaterRenderParameters> = mapOf(
        WaterTabId.TAB01 to WaterRenderParameters.defaultsFor(WaterTabId.TAB01),
        WaterTabId.TAB02 to WaterRenderParameters.defaultsFor(WaterTabId.TAB02),
        WaterTabId.TAB03 to WaterRenderParameters.defaultsFor(WaterTabId.TAB03),
    ),
    val seedMode: SeedMode = SeedMode.DETERMINISTIC,
    val compareOriginalMaster: Boolean = false,
    val controlsExpanded: Boolean = true,
    val showDiagnosticsPanel: Boolean = false,
    val showTelemetryChip: Boolean = true,
    val resetEpoch: Int = 0,
    val telemetry: PerformanceSnapshot = PerformanceSnapshot(),
    val lastExportResult: EvidenceExportResult? = null,
    val exportMessage: String? = null,
    val evidenceCaptureInProgress: Boolean = false,
    // V2.0 3D additions (Tab03 only) — B12: default to the V2 production path.
    val tab03Version: Tab03Version = Tab03Version.V2,
    val v2DebugMode: Water3DDebugMode = Water3DDebugMode.NEUTRAL,
    val v2DriftEnabled: Boolean = true,
    val v2Ready: Boolean = false,
    val v2CpuSubmitMs: Float = 0f,
    val v2FirstFrameDrawn: Boolean = false,
    val v2SceneParams: WaterSceneParams = WaterSceneParams(),
    // B07: selected vs actual renderer; quality is the truly effective tier.
    val selectedRenderer: EffectiveRenderer = EffectiveRenderer.TAB02_V1_AGSL,
    val actualRenderer: EffectiveRenderer = EffectiveRenderer.TAB02_V1_AGSL,
    val fallbackReason: String? = null,
    val actualQualityLevel: String = "Q0",
    /** Seed epoch: increments whenever the seed actually changes, forcing V2 scene/wave/bubble reseed. */
    val v2SeedEpoch: Int = 0,
    /** R06-A/F: last accepted lifecycle event identity (rejects stale/destroyed host callbacks). */
    val v2HostInstanceId: Long = -1L,
    val v2ContextGeneration: Int = -1,
    val v2LifecycleStage: String = "NONE",
    val v2FirstFrameState: V2FirstFrameState = V2FirstFrameState.NONE,
    val retiredV2HostIds: Set<Long> = emptySet(),
    val v2SurfaceWidth: Int = 0,
    val v2SurfaceHeight: Int = 0,
    val v2StallReason: String? = null,
    /** R06-A/F: true ONLY after a real PixelCopy surface-output verification succeeds. */
    val v2OutputVerified: Boolean = false,
    val v2RetryToken: Int = 0,
    /** R06-E: static-background policy. AUTO = V1 only for startup/fallback/master-compare. */
    val staticBackgroundMode: StaticBackgroundMode = StaticBackgroundMode.AUTO,
) {
    val activeParameters: WaterRenderParameters
        get() = parametersByTab[activeTab] ?: WaterRenderParameters.defaultsFor(activeTab)

    /** R06-F (F05): original-master compare is disallowed while STATIC_BACKGROUND_DISABLED is active. */
    val compareMasterAllowed: Boolean
        get() = !(activeTab == WaterTabId.TAB03 &&
            tab03Version == Tab03Version.V2 &&
            staticBackgroundMode == StaticBackgroundMode.STATIC_BACKGROUND_DISABLED)

    /**
     * R06-E/F (§01-§03, F05): STATIC_BACKGROUND_DISABLED takes absolute precedence in Tab03-V2;
     * compareOriginalMaster can NEVER bypass STATIC_BACKGROUND_DISABLED to mount V1.
     */
    val v1HostAllowed: Boolean
        get() {
            // V1-primary tabs have no V2 path at all — V1 IS the renderer; diagnostics don't apply.
            if (activeTab != WaterTabId.TAB03 || tab03Version == Tab03Version.V1) return true
            // Tab03 V2 diagnostic mode removes V1 in every state — even if compareOriginalMaster was set.
            if (staticBackgroundMode == StaticBackgroundMode.STATIC_BACKGROUND_DISABLED) return false
            // Explicit original-master comparison is a contractual V1 role in AUTO mode.
            if (compareOriginalMaster) return true
            // AUTO: startup guard (not verified) or compat fallback only — never while V2 owns screen.
            return !v2OutputVerified || actualRenderer == EffectiveRenderer.TAB03_V2_FALLBACK
        }

    /** R06-E/F: honest label of the static-background participation state for evidence/UI. */
    val staticBackgroundParticipation: StaticBackgroundParticipation
        get() = when {
            activeTab != WaterTabId.TAB03 || tab03Version == Tab03Version.V1 ->
                StaticBackgroundParticipation.V1_PRIMARY_TAB
            staticBackgroundMode == StaticBackgroundMode.STATIC_BACKGROUND_DISABLED ->
                StaticBackgroundParticipation.DISABLED_DIAGNOSTIC
            compareOriginalMaster -> StaticBackgroundParticipation.MASTER_COMPARE
            actualRenderer == EffectiveRenderer.TAB03_V2_FALLBACK ->
                StaticBackgroundParticipation.COMPAT_FALLBACK_V1
            !v2OutputVerified -> StaticBackgroundParticipation.STARTUP_PROTECTION_V1
            else -> StaticBackgroundParticipation.NONE_V2_EXCLUSIVE
        }
}

class YujianBackgroundLabViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(WaterLabUiState())
    val uiState: StateFlow<WaterLabUiState> = _uiState.asStateFlow()

    private fun WaterLabUiState.withRetiredCurrentV2Host(): WaterLabUiState {
        val nextRetired = if (v2HostInstanceId != -1L) retiredV2HostIds + v2HostInstanceId else retiredV2HostIds
        return copy(
            retiredV2HostIds = nextRetired,
            v2HostInstanceId = -1L,
            v2ContextGeneration = -1,
            v2Ready = false,
            v2OutputVerified = false,
            v2FirstFrameDrawn = false,
            v2LifecycleStage = "NONE",
            v2FirstFrameState = V2FirstFrameState.NONE,
            v2StallReason = null,
        )
    }

    fun selectTab(tab: WaterTabId) {
        _uiState.update { state ->
            val selected = when (tab) {
                WaterTabId.TAB01 -> EffectiveRenderer.TAB01_V1_CANVAS
                WaterTabId.TAB02 -> EffectiveRenderer.TAB02_V1_AGSL
                WaterTabId.TAB03 -> if (state.tab03Version == Tab03Version.V2)
                    EffectiveRenderer.TAB03_V2_INITIALIZING else EffectiveRenderer.TAB03_V1_AGSL
            }
            val cleared = if (state.activeTab != tab) state.withRetiredCurrentV2Host() else state
            cleared.copy(
                activeTab = tab,
                selectedRenderer = selected,
                // Actual renderer follows selection only for V1 paths; V2 stays INITIALIZING until
                // SURFACE_OUTPUT_VERIFIED arrives, never inferred from selection.
                actualRenderer = if (selected == EffectiveRenderer.TAB03_V2_INITIALIZING)
                    EffectiveRenderer.TAB03_V2_INITIALIZING else selected,
                fallbackReason = if (state.activeTab != tab) null else cleared.fallbackReason,
            )
        }
    }

    fun updateActiveParameters(transform: (WaterRenderParameters) -> WaterRenderParameters) {
        _uiState.update { state ->
            val current = state.activeParameters
            val updated = transform(current).bounded()
            state.copy(
                parametersByTab = state.parametersByTab + (state.activeTab to updated),
            )
        }
    }

    fun togglePlayPause() {
        updateActiveParameters { it.copy(motionEnabled = !it.motionEnabled) }
    }

    /**
     * B12 Reset contract: reset clock (via resetEpoch -> host clock.reset), camera debug pose,
     * wave/optics/bubble params, debug mode, user params, quality tier and seed epoch — all to the
     * frozen V2 high-fidelity defaults, not just a partial parameter update.
     */
    fun resetActiveTab() {
        _uiState.update { state ->
            val defaults = WaterRenderParameters.defaultsFor(state.activeTab)
            val selected = when (state.activeTab) {
                WaterTabId.TAB01 -> EffectiveRenderer.TAB01_V1_CANVAS
                WaterTabId.TAB02 -> EffectiveRenderer.TAB02_V1_AGSL
                WaterTabId.TAB03 -> if (state.tab03Version == Tab03Version.V2)
                    EffectiveRenderer.TAB03_V2_INITIALIZING else EffectiveRenderer.TAB03_V1_AGSL
            }
            state.copy(
                parametersByTab = state.parametersByTab + (state.activeTab to defaults),
                compareOriginalMaster = false,
                resetEpoch = state.resetEpoch + 1,
                v2SceneParams = WaterSceneParams(),
                v2DebugMode = Water3DDebugMode.NEUTRAL,
                staticBackgroundMode = StaticBackgroundMode.AUTO,
                v2DriftEnabled = true,
                v2Ready = false,
                v2OutputVerified = false,
                v2FirstFrameDrawn = false,
                v2StallReason = null,
                v2LifecycleStage = "NONE",
                v2FirstFrameState = V2FirstFrameState.NONE,
                v2HostInstanceId = -1L,
                v2ContextGeneration = -1,
                actualQualityLevel = "Q0",
                selectedRenderer = selected,
                actualRenderer = selected,
                fallbackReason = null,
            )
        }
    }

    fun toggleSeedMode() {
        _uiState.update { state ->
            val next = if (state.seedMode == SeedMode.DETERMINISTIC) SeedMode.NORMAL else SeedMode.DETERMINISTIC
            state.copy(
                seedMode = next,
                resetEpoch = state.resetEpoch + 1,
                v2SeedEpoch = state.v2SeedEpoch + 1,
            )
        }
    }

    fun toggleCompareOriginalMaster() {
        _uiState.update { state ->
            if (!state.compareMasterAllowed) {
                // F05: STATIC_BACKGROUND_DISABLED prohibits enabling compareOriginalMaster.
                return@update if (state.compareOriginalMaster) state.copy(compareOriginalMaster = false) else state
            }
            val nextCompare = !state.compareOriginalMaster
            if (state.activeTab == WaterTabId.TAB03 && state.tab03Version == Tab03Version.V2) {
                state.withRetiredCurrentV2Host().copy(
                    compareOriginalMaster = nextCompare,
                    selectedRenderer = EffectiveRenderer.TAB03_V2_INITIALIZING,
                    actualRenderer = if (nextCompare) EffectiveRenderer.MASTER_STATIC else EffectiveRenderer.TAB03_V2_INITIALIZING,
                    fallbackReason = null,
                )
            } else {
                state.copy(compareOriginalMaster = nextCompare)
            }
        }
    }

    fun toggleControlsExpanded() {
        _uiState.update { it.copy(controlsExpanded = !it.controlsExpanded) }
    }

    fun setShowDiagnosticsPanel(show: Boolean) {
        _uiState.update { it.copy(showDiagnosticsPanel = show) }
    }

    fun toggleTelemetryChip() {
        _uiState.update { it.copy(showTelemetryChip = !it.showTelemetryChip) }
    }

    fun onTelemetryUpdated(snapshot: PerformanceSnapshot) {
        _uiState.update { it.copy(telemetry = snapshot) }
    }

    fun setEvidenceCaptureInProgress(inProgress: Boolean, statusMessage: String? = null) {
        _uiState.update {
            it.copy(
                evidenceCaptureInProgress = inProgress,
                exportMessage = statusMessage ?: it.exportMessage,
            )
        }
    }

    fun onEvidenceExported(result: EvidenceExportResult?, message: String) {
        _uiState.update {
            it.copy(
                lastExportResult = result,
                exportMessage = message,
                evidenceCaptureInProgress = false,
            )
        }
    }

    fun dismissExportMessage() {
        _uiState.update { it.copy(exportMessage = null) }
    }

    fun setTab03Version(version: Tab03Version) {
        _uiState.update { state ->
            if (state.tab03Version == version) return@update state
            val selected = if (version == Tab03Version.V2)
                EffectiveRenderer.TAB03_V2_INITIALIZING else EffectiveRenderer.TAB03_V1_AGSL
            state.withRetiredCurrentV2Host().copy(
                tab03Version = version,
                selectedRenderer = selected,
                actualRenderer = selected,
                fallbackReason = null,
            )
        }
    }

    fun setV2DebugMode(mode: Water3DDebugMode) {
        _uiState.update { it.copy(v2DebugMode = mode) }
    }

    /**
     * R06-E/F (§05, F05): switch static-background diagnostic policy. Entering DISABLED forces
     * compareOriginalMaster = false and keeps V1 unmounted in every V2 state.
     */
    fun setStaticBackgroundMode(mode: StaticBackgroundMode) {
        _uiState.update { state ->
            if (mode == StaticBackgroundMode.STATIC_BACKGROUND_DISABLED && state.compareOriginalMaster) {
                val base = if (state.activeTab == WaterTabId.TAB03 && state.tab03Version == Tab03Version.V2) {
                    state.withRetiredCurrentV2Host().copy(
                        selectedRenderer = EffectiveRenderer.TAB03_V2_INITIALIZING,
                        actualRenderer = EffectiveRenderer.TAB03_V2_INITIALIZING,
                    )
                } else state
                base.copy(staticBackgroundMode = mode, compareOriginalMaster = false)
            } else {
                state.copy(staticBackgroundMode = mode)
            }
        }
    }

    fun setV2DriftEnabled(enabled: Boolean) {
        _uiState.update { it.copy(v2DriftEnabled = enabled) }
    }

    // ---- F04 Capture state save/apply/restore ----

    fun snapshotUserStateForCapture(): SavedLabCaptureState = _uiState.value.let { s ->
        SavedLabCaptureState(
            activeTab = s.activeTab,
            tab03Version = s.tab03Version,
            parametersByTab = s.parametersByTab,
            seedMode = s.seedMode,
            compareOriginalMaster = s.compareOriginalMaster,
            v2DebugMode = s.v2DebugMode,
            v2DriftEnabled = s.v2DriftEnabled,
            v2SceneParams = s.v2SceneParams,
            staticBackgroundMode = s.staticBackgroundMode,
        )
    }

    fun applyV1CaptureMode(shotName: String) {
        _uiState.update { state ->
            val cleared = state.withRetiredCurrentV2Host()
            when (shotName) {
                "01_ORIGINAL_MASTER" -> cleared.copy(
                    activeTab = WaterTabId.TAB01,
                    staticBackgroundMode = StaticBackgroundMode.AUTO,
                    compareOriginalMaster = true,
                    selectedRenderer = EffectiveRenderer.MASTER_STATIC,
                    actualRenderer = EffectiveRenderer.MASTER_STATIC,
                )
                "02_TAB01_V1" -> cleared.copy(
                    activeTab = WaterTabId.TAB01,
                    compareOriginalMaster = false,
                    selectedRenderer = EffectiveRenderer.TAB01_V1_CANVAS,
                    actualRenderer = EffectiveRenderer.TAB01_V1_CANVAS,
                )
                "03_TAB02_V1" -> cleared.copy(
                    activeTab = WaterTabId.TAB02,
                    compareOriginalMaster = false,
                    selectedRenderer = EffectiveRenderer.TAB02_V1_AGSL,
                    actualRenderer = EffectiveRenderer.TAB02_V1_AGSL,
                )
                "04_TAB03_V1" -> cleared.copy(
                    activeTab = WaterTabId.TAB03,
                    tab03Version = Tab03Version.V1,
                    compareOriginalMaster = false,
                    selectedRenderer = EffectiveRenderer.TAB03_V1_AGSL,
                    actualRenderer = EffectiveRenderer.TAB03_V1_AGSL,
                )
                else -> cleared
            }
        }
    }

    fun switchToTab03V2ForCapture(preserveDiagnosticMode: StaticBackgroundMode) {
        _uiState.update { state ->
            val alreadyV2 = state.activeTab == WaterTabId.TAB03 &&
                state.tab03Version == Tab03Version.V2 &&
                !state.compareOriginalMaster
            if (alreadyV2) return@update state
            state.withRetiredCurrentV2Host().copy(
                activeTab = WaterTabId.TAB03,
                tab03Version = Tab03Version.V2,
                compareOriginalMaster = false,
                staticBackgroundMode = preserveDiagnosticMode,
                selectedRenderer = EffectiveRenderer.TAB03_V2_INITIALIZING,
                actualRenderer = EffectiveRenderer.TAB03_V2_INITIALIZING,
                fallbackReason = null,
            )
        }
    }

    fun restoreUserStateAfterCapture(saved: SavedLabCaptureState) {
        _uiState.update { state ->
            val sameTab = state.activeTab == saved.activeTab &&
                state.tab03Version == saved.tab03Version &&
                state.compareOriginalMaster == saved.compareOriginalMaster
            val base = if (sameTab) state else state.withRetiredCurrentV2Host()
            val selected = when (saved.activeTab) {
                WaterTabId.TAB01 -> EffectiveRenderer.TAB01_V1_CANVAS
                WaterTabId.TAB02 -> EffectiveRenderer.TAB02_V1_AGSL
                WaterTabId.TAB03 -> if (saved.tab03Version == Tab03Version.V2)
                    EffectiveRenderer.TAB03_V2_INITIALIZING else EffectiveRenderer.TAB03_V1_AGSL
            }
            val actual = if (sameTab && saved.activeTab == WaterTabId.TAB03 && saved.tab03Version == Tab03Version.V2) {
                state.actualRenderer
            } else if (saved.compareOriginalMaster) {
                EffectiveRenderer.MASTER_STATIC
            } else {
                selected
            }
            base.copy(
                activeTab = saved.activeTab,
                tab03Version = saved.tab03Version,
                parametersByTab = saved.parametersByTab,
                seedMode = saved.seedMode,
                compareOriginalMaster = saved.compareOriginalMaster,
                v2DebugMode = saved.v2DebugMode,
                v2DriftEnabled = saved.v2DriftEnabled,
                v2SceneParams = saved.v2SceneParams,
                staticBackgroundMode = saved.staticBackgroundMode,
                selectedRenderer = selected,
                actualRenderer = actual,
            )
        }
    }

    /**
     * R06-A/F (F01/F03): typed lifecycle event.
     * - Rejects retired/destroyed host callbacks
     * - Rejects callbacks from non-active host IDs
     * - Rejects stale EGL context generations
     * - NEVER sets v2OutputVerified = true or TAB03_V2_ACTIVE before OUTPUT_VERIFIED / SURFACE_OUTPUT_VERIFIED.
     */
    fun onV2LifecycleEvent(event: V2ReadyEvent) {
        _uiState.update { state ->
            if (event.hostInstanceId in state.retiredV2HostIds) {
                return@update state // destroyed/retired host callback — ignore
            }
            if (state.v2HostInstanceId != -1L && event.hostInstanceId != state.v2HostInstanceId) {
                return@update state // callback from a different host — ignore
            }
            if (state.v2HostInstanceId == event.hostInstanceId &&
                state.v2ContextGeneration > event.contextGeneration
            ) {
                return@update state // stale generation — ignore
            }
            when (event.event) {
                V2LifecycleEvent.INITIALIZING -> state.copy(
                    v2HostInstanceId = event.hostInstanceId,
                    v2ContextGeneration = event.contextGeneration,
                    v2LifecycleStage = event.firstFrameState.name,
                    v2FirstFrameState = V2FirstFrameState.RESOURCES_INITIALIZING,
                    v2OutputVerified = false,
                    v2Ready = false,
                    v2StallReason = null,
                    actualRenderer = if (state.activeTab == WaterTabId.TAB03 && state.tab03Version == Tab03Version.V2 && !state.compareOriginalMaster)
                        EffectiveRenderer.TAB03_V2_INITIALIZING else state.actualRenderer,
                )
                V2LifecycleEvent.RESOURCES_READY -> state.copy(
                    v2HostInstanceId = event.hostInstanceId,
                    v2ContextGeneration = event.contextGeneration,
                    v2LifecycleStage = event.firstFrameState.name,
                    v2FirstFrameState = V2FirstFrameState.RESOURCES_READY,
                    v2OutputVerified = false,
                    v2Ready = false,
                    v2StallReason = null,
                )
                V2LifecycleEvent.FIRST_FRAME_SUBMITTED -> {
                    val stageState = if (event.firstFrameState == V2FirstFrameState.SURFACE_OUTPUT_VERIFYING) {
                        V2FirstFrameState.SURFACE_OUTPUT_VERIFYING
                    } else {
                        V2FirstFrameState.FIRST_FRAME_SUBMITTED
                    }
                    state.copy(
                        v2HostInstanceId = event.hostInstanceId,
                        v2ContextGeneration = event.contextGeneration,
                        v2LifecycleStage = stageState.name,
                        v2FirstFrameState = stageState,
                        v2FirstFrameDrawn = true,
                        // CRITICAL (F01): submit/verifying NEVER promotes V2 or unmounts V1.
                        v2OutputVerified = false,
                        v2Ready = false,
                        actualRenderer = if (state.activeTab == WaterTabId.TAB03 && state.tab03Version == Tab03Version.V2 && !state.compareOriginalMaster)
                            EffectiveRenderer.TAB03_V2_INITIALIZING else state.actualRenderer,
                    )
                }
                V2LifecycleEvent.OUTPUT_VERIFIED -> state.copy(
                    v2HostInstanceId = event.hostInstanceId,
                    v2ContextGeneration = event.contextGeneration,
                    v2LifecycleStage = V2FirstFrameState.SURFACE_OUTPUT_VERIFIED.name,
                    v2FirstFrameState = V2FirstFrameState.SURFACE_OUTPUT_VERIFIED,
                    v2Ready = true,
                    v2OutputVerified = true,
                    v2StallReason = null,
                    actualRenderer = EffectiveRenderer.TAB03_V2_ACTIVE,
                    fallbackReason = null,
                )
                V2LifecycleEvent.FAILED -> state.copy(
                    v2HostInstanceId = event.hostInstanceId,
                    v2ContextGeneration = event.contextGeneration,
                    v2LifecycleStage = V2FirstFrameState.FAILED.name,
                    v2FirstFrameState = V2FirstFrameState.FAILED,
                    v2Ready = false,
                    v2OutputVerified = false,
                    actualRenderer = if (state.selectedRenderer == EffectiveRenderer.TAB03_V2_INITIALIZING ||
                        state.actualRenderer == EffectiveRenderer.TAB03_V2_ACTIVE
                    ) EffectiveRenderer.TAB03_V2_FALLBACK else state.actualRenderer,
                    fallbackReason = event.reason.ifEmpty { "V2 初始化失败，已回退到兼容背景" },
                    v2StallReason = event.reason,
                )
                V2LifecycleEvent.RELEASED -> state.copy(
                    retiredV2HostIds = if (event.hostInstanceId > 0L)
                        state.retiredV2HostIds + event.hostInstanceId else state.retiredV2HostIds,
                    v2HostInstanceId = -1L,
                    v2ContextGeneration = -1,
                    v2LifecycleStage = V2FirstFrameState.RELEASED.name,
                    v2FirstFrameState = V2FirstFrameState.RELEASED,
                    v2Ready = false,
                    v2OutputVerified = false,
                    v2FirstFrameDrawn = false,
                )
            }
        }
    }

    /** B07 legacy bridge; only invoked at SURFACE_OUTPUT_VERIFIED or FAILED. */
    fun onV2Ready(ready: Boolean, detail: String) {
        _uiState.update { state ->
            val actual = when {
                ready -> EffectiveRenderer.TAB03_V2_ACTIVE
                state.selectedRenderer == EffectiveRenderer.TAB03_V2_INITIALIZING ->
                    EffectiveRenderer.TAB03_V2_FALLBACK
                else -> state.actualRenderer
            }
            state.copy(
                v2Ready = ready,
                v2OutputVerified = ready,
                v2FirstFrameState = if (ready) V2FirstFrameState.SURFACE_OUTPUT_VERIFIED else V2FirstFrameState.FAILED,
                v2LifecycleStage = if (ready) V2FirstFrameState.SURFACE_OUTPUT_VERIFIED.name else V2FirstFrameState.FAILED.name,
                actualRenderer = actual,
                fallbackReason = if (ready) null else detail.ifEmpty { "V2 init failed; compatible fallback" },
                v2StallReason = if (ready) null else detail,
            )
        }
    }

    /** R06-A/F §06: explicit user retry — retires old host and increments retry token cleanly. */
    fun retryV2() {
        _uiState.update { state ->
            state.withRetiredCurrentV2Host().copy(
                v2RetryToken = state.v2RetryToken + 1,
                selectedRenderer = EffectiveRenderer.TAB03_V2_INITIALIZING,
                actualRenderer = EffectiveRenderer.TAB03_V2_INITIALIZING,
                fallbackReason = null,
            )
        }
    }

    fun onV2FrameStats(cpuSubmitMs: Float, firstFrame: Boolean) {
        _uiState.update {
            it.copy(v2CpuSubmitMs = cpuSubmitMs, v2FirstFrameDrawn = firstFrame)
        }
    }

    /** B08: quality tier reported by the actual renderer, not the UI. */
    fun onV2Quality(level: String) {
        _uiState.update { it.copy(actualQualityLevel = level) }
    }

    fun updateV2SceneParams(transform: (WaterSceneParams) -> WaterSceneParams) {
        _uiState.update { it.copy(v2SceneParams = transform(it.v2SceneParams)) }
    }

    fun resetV2SceneParams() {
        resetActiveTab()
    }
}
