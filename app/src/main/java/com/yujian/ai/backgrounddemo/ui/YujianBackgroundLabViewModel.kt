package com.yujian.ai.backgrounddemo.ui

import androidx.lifecycle.ViewModel
import com.yujian.ai.backgrounddemo.model.PerformanceSnapshot
import com.yujian.ai.backgrounddemo.model.SeedMode
import com.yujian.ai.backgrounddemo.model.Tab03Version
import com.yujian.ai.backgrounddemo.model.Water3DDebugMode
import com.yujian.ai.backgrounddemo.model.WaterRenderParameters
import com.yujian.ai.backgrounddemo.scene3d.WaterSceneParams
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
    // V2.0 3D additions (Tab03 only)
    val tab03Version: Tab03Version = Tab03Version.V1,
    val v2DebugMode: Water3DDebugMode = Water3DDebugMode.NEUTRAL,
    val v2DriftEnabled: Boolean = true,
    val v2Ready: Boolean = false,
    val v2CpuSubmitMs: Float = 0f,
    val v2FirstFrameDrawn: Boolean = false,
    val v2SceneParams: WaterSceneParams = WaterSceneParams(),
) {
    val activeParameters: WaterRenderParameters
        get() = parametersByTab[activeTab] ?: WaterRenderParameters.defaultsFor(activeTab)
}

class YujianBackgroundLabViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(WaterLabUiState())
    val uiState: StateFlow<WaterLabUiState> = _uiState.asStateFlow()

    fun selectTab(tab: WaterTabId) {
        _uiState.update { state ->
            state.copy(activeTab = tab)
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

    fun resetActiveTab() {
        _uiState.update { state ->
            val defaults = WaterRenderParameters.defaultsFor(state.activeTab)
            state.copy(
                parametersByTab = state.parametersByTab + (state.activeTab to defaults),
                compareOriginalMaster = false,
                resetEpoch = state.resetEpoch + 1,
            )
        }
    }

    fun toggleSeedMode() {
        _uiState.update { state ->
            val next = if (state.seedMode == SeedMode.DETERMINISTIC) {
                SeedMode.NORMAL
            } else {
                SeedMode.DETERMINISTIC
            }
            state.copy(
                seedMode = next,
                resetEpoch = state.resetEpoch + 1,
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
        _uiState.update { it.copy(tab03Version = version) }
    }

    fun setV2DebugMode(mode: Water3DDebugMode) {
        _uiState.update { it.copy(v2DebugMode = mode) }
    }

    fun setV2DriftEnabled(enabled: Boolean) {
        _uiState.update { it.copy(v2DriftEnabled = enabled) }
    }

    fun onV2Ready(ready: Boolean, detail: String) {
        _uiState.update { it.copy(v2Ready = ready) }
    }

    fun onV2FrameStats(cpuSubmitMs: Float, firstFrame: Boolean) {
        _uiState.update {
            it.copy(v2CpuSubmitMs = cpuSubmitMs, v2FirstFrameDrawn = firstFrame)
        }
    }

    fun updateV2SceneParams(transform: (WaterSceneParams) -> WaterSceneParams) {
        _uiState.update { it.copy(v2SceneParams = transform(it.v2SceneParams)) }
    }

    fun resetV2SceneParams() {
        _uiState.update { it.copy(v2SceneParams = WaterSceneParams(), v2DebugMode = Water3DDebugMode.NEUTRAL) }
    }
}
