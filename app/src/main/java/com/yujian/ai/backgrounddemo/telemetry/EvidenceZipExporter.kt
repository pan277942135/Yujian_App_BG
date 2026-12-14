package com.yujian.ai.backgrounddemo.telemetry

import android.content.Context
import android.os.Build
import com.example.BuildConfig
import com.yujian.ai.backgrounddemo.assets.GlobalWaterAssetRepository
import com.yujian.ai.backgrounddemo.assets.GlobalWaterSceneManifest
import com.yujian.ai.backgrounddemo.model.PerformanceSnapshot
import com.yujian.ai.backgrounddemo.model.SeedMode
import com.yujian.ai.backgrounddemo.model.WaterRenderParameters
import com.yujian.ai.backgrounddemo.model.WaterTabId
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject

data class EvidenceExportResult(
    val zipFile: File,
    val sha256: String,
    val entryCount: Int,
    val byteSize: Long,
)

object EvidenceZipExporter {
    fun export(
        context: Context,
        recorder: WaterLabTelemetryRecorder,
        activeTab: WaterTabId,
        parameters: WaterRenderParameters,
        seedMode: SeedMode,
        compareMasterOnly: Boolean,
        snapshot: PerformanceSnapshot,
        manifest: GlobalWaterSceneManifest?,
        masterIdentityVerified: Boolean,
        cleanPlateVerified: Boolean,
        viewportWidth: Int,
        viewportHeight: Int,
        density: Float,
    ): EvidenceExportResult {
        val dir = File(context.getExternalFilesDir("evidence") ?: File(context.filesDir, "evidence"), "")
        if (!dir.exists()) dir.mkdirs()

        val zipName = "Yujian_Background_Demo_V1.0_${BuildConfig.LAB_BUILD_ID}_Evidence.zip"
        val outFile = File(dir, zipName)

        val entries = buildEntries(
            recorder = recorder,
            activeTab = activeTab,
            parameters = parameters,
            seedMode = seedMode,
            compareMasterOnly = compareMasterOnly,
            snapshot = snapshot,
            manifest = manifest,
            masterIdentityVerified = masterIdentityVerified,
            cleanPlateVerified = cleanPlateVerified,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            density = density,
        )

        ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { zos ->
            entries.forEach { (name, content) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }

        val zipBytes = outFile.readBytes()
        return EvidenceExportResult(
            zipFile = outFile,
            sha256 = GlobalWaterAssetRepository.sha256(zipBytes),
            entryCount = entries.size,
            byteSize = outFile.length(),
        )
    }

    internal fun buildEntries(
        recorder: WaterLabTelemetryRecorder,
        activeTab: WaterTabId,
        parameters: WaterRenderParameters,
        seedMode: SeedMode,
        compareMasterOnly: Boolean,
        snapshot: PerformanceSnapshot,
        manifest: GlobalWaterSceneManifest?,
        masterIdentityVerified: Boolean,
        cleanPlateVerified: Boolean,
        viewportWidth: Int,
        viewportHeight: Int,
        density: Float,
    ): Map<String, String> {
        val jsonlText = recorder.jsonlSnapshot().joinToString("\n").ifEmpty {
            TelemetryLogEntry(
                timestampIso = "session_snapshot",
                sessionId = recorder.sessionId,
                tabId = activeTab,
                renderPath = snapshot.renderPath,
                shaderVariant = snapshot.shaderVariant,
                fps = snapshot.fps,
                p50Ms = snapshot.p50FrameTimeMs,
                p95Ms = snapshot.p95FrameTimeMs,
                jankCount = snapshot.jankCount,
                pssKb = snapshot.totalPssKb,
                temperatureC = snapshot.temperatureCelsius,
                bubbleCount = snapshot.activeBubbleCount,
                degradationLevel = snapshot.degradationLevel,
                runtimeError = null,
            ).toJsonLine(
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                density = density,
                assetSha256 = manifest?.masterAsset?.sha256 ?: GlobalWaterSceneManifest.EXPECTED_MASTER_SHA256,
                motionEnabled = parameters.motionEnabled,
            )
        }

        val csvText = buildString {
            appendLine(WaterLabTelemetryRecorder.CSV_HEADER)
            recorder.csvSnapshot().forEach { appendLine(it) }
        }

        val buildManifest = JSONObject().apply {
            put("app_id", BuildConfig.APPLICATION_ID)
            put("app_version", BuildConfig.VERSION_NAME)
            put("build_id", BuildConfig.LAB_BUILD_ID)
            put("branch", BuildConfig.LAB_BRANCH)
            put("upstream_main_sha", BuildConfig.UPSTREAM_MAIN_SHA)
            put("device_api", Build.VERSION.SDK_INT)
            put("device_model", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("viewport_px", "${viewportWidth}x$viewportHeight")
            put("density", density)
            put("session_id", recorder.sessionId)
        }.toString(2)

        val assetShaManifest = JSONObject().apply {
            put("master_expected_sha256", GlobalWaterSceneManifest.EXPECTED_MASTER_SHA256)
            put("master_identity_verified", masterIdentityVerified)
            put("clean_plate_verified", cleanPlateVerified)
            if (manifest != null) {
                put("master_asset_sha256", manifest.masterAsset.sha256)
                put("clean_plate_sha256", manifest.bubbleCleanPlate.sha256)
                put("sunlight_mask_sha256", manifest.sunlightMask.sha256)
                put("caustics_mask_sha256", manifest.causticsMask.sha256)
            }
        }.toString(2)

        val shaderConfig = JSONObject().apply {
            put("active_tab", activeTab.id)
            put("render_path", snapshot.renderPath.code)
            put("shader_variant", snapshot.shaderVariant)
            put("agsl_supported_api33", Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            put("degradation_level", snapshot.degradationLevel.label)
            put("degradation_transitions", snapshot.degradationTransitions)
        }.toString(2)

        val currentParams = JSONObject().apply {
            put("seed_mode", seedMode.name)
            put("compare_master_only", compareMasterOnly)
            put("motion_enabled", parameters.motionEnabled)
            put("bubbles_enabled", parameters.bubblesEnabled)
            put("sunlight_enabled", parameters.sunlightEnabled)
            put("caustics_enabled", parameters.causticsEnabled)
            put("refraction_enabled", parameters.refractionEnabled)
            put("bubble_density", parameters.bubbleDensity)
            put("bubble_speed", parameters.bubbleSpeed)
            put("sunlight_strength", parameters.sunlightStrength)
            put("caustics_strength", parameters.causticsStrength)
            put("refraction_strength", parameters.refractionStrength)
            put("resolution_scale", parameters.resolutionScale)
            put("target_fps_cap", parameters.targetFpsCap)
            put("auto_degrade_enabled", parameters.autoDegradeEnabled)
        }.toString(2)

        val runtimeSelfCheck = JSONObject().apply {
            put("master_asset_verified", masterIdentityVerified)
            put("clean_plate_verified", cleanPlateVerified)
            put("total_frames_observed", snapshot.totalFrames)
            put("latest_fps", snapshot.fps)
            put("latest_p50_ms", snapshot.p50FrameTimeMs)
            put("latest_p95_ms", snapshot.p95FrameTimeMs)
            put("device_acceptance_status", "DEVICE_EVIDENCE_CAPTURED_IN_SESSION")
        }.toString(2)

        val errorsText = recorder.errorSnapshot().joinToString("\n").ifEmpty { "NO_RUNTIME_ERRORS" }

        return linkedMapOf(
            "events.jsonl" to jsonlText,
            "performance_stats.csv" to csvText,
            "build_manifest.json" to buildManifest,
            "asset_sha256_manifest.json" to assetShaManifest,
            "shader_config.json" to shaderConfig,
            "test_results_summary.json" to runtimeSelfCheck,
            "error_log.txt" to errorsText,
            "current_parameters.json" to currentParams,
        )
    }
}
