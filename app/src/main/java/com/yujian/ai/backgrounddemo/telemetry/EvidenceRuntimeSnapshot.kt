package com.yujian.ai.backgrounddemo.telemetry

import com.yujian.ai.backgrounddemo.scene3d.gl.WaterScene3DRenderer

/**
 * R06-D (C10): immutable evidence snapshot with clear ownership. Created ON THE GL THREAD from a
 * single coherent render state, then crosses to background IO. Every array/map is deep-copied; no
 * mutable scene/renderer/profiler/quality object is ever handed to the UI or export thread.
 *
 * All fields share the same generation/frame/seed/timestamp so exported files cannot disagree about
 * which renderer state they describe.
 */
data class EvidenceRuntimeSnapshot(
    val contextGeneration: Int,
    val surfaceGeneration: Int,
    val frameId: Long,
    val timestampNanos: Long,
    val actualRenderer: String,
    val readyStage: String,
    val outputEvidenceLevel: String,
    val effectiveParameters: Map<String, Any>,
    val seed: Long,
    val waveSeedPhase: Float,
    val sceneConfig: Map<String, Any>,
    val opticalConfig: Map<String, Any>,
    val cameraMatrices: Map<String, Any>,
    val diagnostic: WaterScene3DRenderer.DiagnosticSnapshot,
    val profilerSnapshot: Map<String, Any>,
    val qualityLabel: String,
    val qualityTransitions: List<String>,
    val gpuCapabilities: Map<String, Any>,
    val capturedPngs: Map<String, ByteArray>, // deep-copied real GPU/PixelCopy captures (may be empty)
    val captureManifest: Map<String, Any>,
    // R06-E (static-background independence). Defaults keep the frozen B09/C10 constructors valid.
    val staticBackgroundMode: String = "STATIC_BACKGROUND_AUTO",
    val staticBackgroundParticipation: String = "UNKNOWN",
    val v1HostMounted: Boolean = true,
    val independentLayerReport: Map<String, Any> = emptyMap(),
    val textureSourceReport: Map<String, Any> = emptyMap(),
    val independentCaptureShot: String = "05_TAB03_V2_DEFAULT",
    val hostInstanceId: Long = -1L,
) {
    /** Validate all captured PNGs are real PNG bytes (magic). Never trust extension alone. */
    fun validatePngs(): Map<String, Boolean> = capturedPngs.mapValues { (_, bytes) ->
        bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte() && bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
    }
}
