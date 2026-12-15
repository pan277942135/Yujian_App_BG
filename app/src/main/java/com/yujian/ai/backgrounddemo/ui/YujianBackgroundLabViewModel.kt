package com.yujian.ai.backgrounddemo.ui

import androidx.lifecycle.ViewModel
import com.yujian.ai.backgrounddemo.model.PerformanceSnapshot
import com.yujian.ai.backgrounddemo.model.SeedMode
import com.yujian.ai.backgrounddemo.model.Tab03Version
import com.yujian.ai.backgrounddemo.model.Water3DDebugMode
import com.yujian.ai.backgrounddemo.model.StaticBackgroundMode
import com.yujian.ai.backgrounddemo.model.StaticBackgroundParticipation
import com.yujian.ai.backgrounddemo.model.EffectiveRenderer
import com.yujian.ai.backgrounddemo.model.WaterRenderParameters
import com.yujian.ai.backgrounddemo.scene3d.WaterSceneParams
import com.yujian.ai.backgrounddemo.scene3d.gl.V2LifecycleEvent
import com.yujian.ai.backgrounddemo.scene3d.gl.V2ReadyEvent
import com.yujian.ai.backgrounddemo.model.WaterTabId
import com.yujian.ai.backgrounddemo.telemetry.EvidenceExportResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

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
    /** R06-A: last accepted lifecycle event identity (rejects stale/destroyed host callbacks). */
    val v2HostInstanceId: Long = -1L,
    val v2ContextGeneration: Int = -1,
    val v2LifecycleStage: String = "NONE",
    val v2SurfaceWidth: Int = 0,
    val v2SurfaceHeight: Int = 0,
    val v2StallReason: String? = null,
    /** R06-A: true only after a real surface-output verification, drives V1 suspension/fallback. */
    val v2OutputVerified: Boolean = false,
    val v2RetryToken: Int = 0,
    /** R06-E: static-background policy. AUTO = V1 only for startup/fallback/master-compare. */
    val staticBackgroundMode: StaticBackgroundMode = StaticBackgroundMode.AUTO,
) {
    val activeParameters: WaterRenderParameters
        get() = parametersByTab[activeTab] ?: WaterRenderParameters.defaultsFor(activeTab)

    /**
     * R06-E §01/§02/§03: the ONLY situations in which the legacy V1 static host may be mounted.
     * On Tab01/Tab02 V1 is the primary renderer; on Tab03-V1 it is the selected renderer; master
     * comparison explicitly requests the plate. For Tab03-V2 the plate is allowed only as a
     * startup guard (not yet verified) or a compatibility fallback (FAILED) — and NEVER once V2
     * owns the screen. STATIC_BACKGROUND_DISABLED removes it from every path.
     */
    val v1HostAllowed: Boolean
        get() {
            // V1-primary tabs have no V2 path at all — V1 IS the renderer; diagnostics don't apply.
            if (activeTab != WaterTabId.TAB03 || tab03Version == Tab03Version.V1) return true
            // Explicit original-master comparison is a contractual V1 role (and V2 is unmounted then).
            if (compareOriginalMaster) return true
            // Tab03 V2 flow: the diagnostic mode removes V1 in every state, proving V2 is self-sufficient.
            if (staticBackgroundMode == StaticBackgroundMode.STATIC_BACKGROUND_DISABLED) return false
            // AUTO: startup guard (not verified) or compat fallback only — never while V2 owns screen.
            return !v2OutputVerified || actualRenderer == EffectiveRenderer.TAB03_V2_FALLBACK
        }

    /** R06-E §06: honest label of the static-background participation state for evidence/UI. */
    val staticBackgroundParticipation: StaticBackgroundParticipation
        get() = when {
            activeTab != WaterTabId.TAB03 || tab03Version == Tab03Version.V1 ->
                StaticBackgroundParticipation.V1_PRIMARY_TAB
            compareOriginalMaster -> StaticBackgroundParticipation.MASTER_COMPARE
            staticBackgroundMode == StaticBackgroundMode.STATIC_BACKGROUND_DISABLED ->
                StaticBackgroundParticipation.DISABLED_DIAGNOSTIC
            actualRenderer == EffectiveRenderer.TAB03_V2_FALLBACK ->
                StaticBackgroundParticipation.COMPAT_FALLBACK_V1
            !v2OutputVerified -> StaticBackgroundParticipation.STARTUP_PROTECTION_V1
            else -> StaticBackgroundParticipation.NONE_V2_EXCLUSIVE
        }
}

class YujianBackgroundLabViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(WaterLabUiState())
    val uiState: StateFlow<WaterLabUiState> = _uiState.asStateFlow()

    fun selectTab(tab: WaterTabId) {
        _uiState.update { state ->
            val selected = when (tab) {
                WaterTabId.TAB01 -> EffectiveRenderer.TAB01_V1_CANVAS
                WaterTabId.TAB02 -> EffectiveRenderer.TAB02_V1_AGSL
                WaterTabId.TAB03 -> if (state.tab03Version == Tab03Version.V2)
                    EffectiveRenderer.TAB03_V2_INITIALIZING else EffectiveRenderer.TAB03_V1_AGSL
            }
            state.copy(
                activeTab = tab,
                selectedRenderer = selected,
                // Actual renderer follows selection only for V1 paths; V2 stays INITIALIZING until
                // a real first frame is presented (onV2Ready), never inferred from selection.
                actualRenderer = if (selected == EffectiveRenderer.TAB03_V2_INITIALIZING)
                    EffectiveRenderer.TAB03_V2_INITIALIZING else selected,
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
                v2HostInstanceId = -1L,
                v2ContextGeneration = -1,
                actualQualityLevel = "Q0",
                selectedRenderer = selected,
                actualRenderer = selected,
            )
        }
    }

    fun toggleSeedMode() {
        _uiState.update { state ->
            val next = if (state.seedMode == SeedMode.DETERMINISTIC) SeedMode.NORMAL else SeedMode.DETERMINISTIC
            state.copy(
                seedMode = next,
                resetEpoch = state.resetEpoch + 1,
                // B12: seed change actually reseeds V2 scene/wave/bubbles via the host.
                v2SeedEpoch = state.v2SeedEpoch + 1,
            )
        }
    }

    fun toggleCompareOriginalMaster() {
        _uiState.update { it.copy(compareOriginalMaster = !it.compareOriginalMaster) }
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

    fun onEvidenceExported(result: EvidenceExportResult?, message: String) {
        _uiState.update { it.copy(lastExportResult = result, exportMessage = message) }
    }

    fun dismissExportMessage() {
        _uiState.update { it.copy(exportMessage = null) }
    }

    fun setTab03Version(version: Tab03Version) {
        _uiState.update { state ->
            val selected = if (version == Tab03Version.V2)
                EffectiveRenderer.TAB03_V2_INITIALIZING else EffectiveRenderer.TAB03_V1_AGSL
            state.copy(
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
     * R06-E §05: switch the static-background diagnostic policy. DISABLED unmounts the V1 host
     * (see [WaterLabUiState.v1HostAllowed]) so V2 alone must render every layer.
     */
    fun setStaticBackgroundMode(mode: StaticBackgroundMode) {
        _uiState.update { it.copy(staticBackgroundMode = mode) }
    }

    fun setV2DriftEnabled(enabled: Boolean) {
        _uiState.update { it.copy(v2DriftEnabled = enabled) }
    }

    /**
     * R06-A (C05): typed lifecycle event. Rejects callbacks from destroyed hosts (RELEASED received)
     * or stale EGL generations, so an old host can never overwrite the current Tab state.
     */
    fun onV2LifecycleEvent(event: V2ReadyEvent) {
        _uiState.update { state ->
            if (state.v2HostInstanceId != -1L && event.hostInstanceId != state.v2HostInstanceId) {
                return@update state // callback from a different/destroyed host — ignore
            }
            if (state.v2ContextGeneration > event.contextGeneration) {
                return@update state // stale generation — ignore
            }
            when (event.event) {
                V2LifecycleEvent.INITIALIZING -> state.copy(
                    v2HostInstanceId = event.hostInstanceId,
                    v2ContextGeneration = event.contextGeneration,
                    v2LifecycleStage = event.event.name,
                    v2OutputVerified = false,
                    v2Ready = false,
                    v2StallReason = null,
                )
                V2LifecycleEvent.RESOURCES_READY -> state.copy(
                    v2HostInstanceId = event.hostInstanceId,
                    v2ContextGeneration = event.contextGeneration,
                    v2LifecycleStage = event.event.name,
                    v2StallReason = null,
                )
                V2LifecycleEvent.FIRST_FRAME_SUBMITTED -> state.copy(
                    v2HostInstanceId = event.hostInstanceId,
                    v2ContextGeneration = event.contextGeneration,
                    v2LifecycleStage = event.event.name,
                    v2FirstFrameDrawn = true,
                )
                V2LifecycleEvent.OUTPUT_VERIFIED -> state.copy(
                    v2HostInstanceId = event.hostInstanceId,
                    v2ContextGeneration = event.contextGeneration,
                    v2LifecycleStage = event.event.name,
                    v2Ready = true,
                    v2OutputVerified = true,
                    v2StallReason = null,
                    actualRenderer = EffectiveRenderer.TAB03_V2_ACTIVE,
                    fallbackReason = null,
                )
                V2LifecycleEvent.FAILED -> state.copy(
                    v2HostInstanceId = event.hostInstanceId,
                    v2ContextGeneration = event.contextGeneration,
                    v2LifecycleStage = event.event.name,
                    v2Ready = false,
                    v2OutputVerified = false,
                    actualRenderer = if (state.selectedRenderer == EffectiveRenderer.TAB03_V2_INITIALIZING ||
                        state.actualRenderer == EffectiveRenderer.TAB03_V2_ACTIVE)
                        EffectiveRenderer.TAB03_V2_FALLBACK else state.actualRenderer,
                    fallbackReason = event.reason.ifEmpty { "V2 初始化失败，已回退到兼容背景" },
                    v2StallReason = event.reason,
                )
                V2LifecycleEvent.RELEASED -> state.copy(
                    v2HostInstanceId = -1L,
                    v2LifecycleStage = event.event.name,
                    v2Ready = false,
                    v2OutputVerified = false,
                )
            }
        }
    }

    /** B07 legacy bridge; only a real output/frame signal promotes V2 to ACTIVE. */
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
                actualRenderer = actual,
                fallbackReason = if (ready) null else detail.ifEmpty { "V2 init failed; compatible fallback" },
            )
        }
    }

    /** R06-A §06: explicit user retry — never an automatic infinite loop. */
    fun retryV2() {
        _uiState.update { state ->
            state.copy(
                v2RetryToken = state.v2RetryToken + 1,
                v2Ready = false,
                v2OutputVerified = false,
                v2StallReason = null,
                v2FirstFrameDrawn = false,
                v2HostInstanceId = -1L,
                v2ContextGeneration = -1,
                v2LifecycleStage = "NONE",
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
        // B12: delegate to the full reset so clock/camera/debug/quality are also restored.
        resetActiveTab()
    }
}
