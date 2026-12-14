package com.yujian.ai.backgrounddemo.telemetry

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import com.example.BuildConfig
import com.yujian.ai.backgrounddemo.model.DegradationLevel
import com.yujian.ai.backgrounddemo.model.PerformanceSnapshot
import com.yujian.ai.backgrounddemo.model.WaterRenderParameters
import com.yujian.ai.backgrounddemo.model.WaterRenderPath
import com.yujian.ai.backgrounddemo.model.WaterTabId
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import org.json.JSONObject

data class TelemetryLogEntry(
    val timestampIso: String,
    val sessionId: String,
    val tabId: WaterTabId,
    val renderPath: WaterRenderPath,
    val shaderVariant: String,
    val fps: Float,
    val p50Ms: Float,
    val p95Ms: Float,
    val jankCount: Int,
    val pssKb: Int,
    val temperatureC: Float?,
    val bubbleCount: Int,
    val degradationLevel: DegradationLevel,
    val runtimeError: String?,
) {
    fun toJsonLine(
        viewportWidth: Int,
        viewportHeight: Int,
        density: Float,
        assetSha256: String,
        motionEnabled: Boolean,
    ): String = JSONObject().apply {
        put("timestamp", timestampIso)
        put("session_id", sessionId)
        put("build_id", BuildConfig.LAB_BUILD_ID)
        put("git_sha", BuildConfig.UPSTREAM_MAIN_SHA)
        put("app_version", BuildConfig.VERSION_NAME)
        put("tab_id", tabId.id)
        put("renderer_profile", tabId.name)
        put("device_api", Build.VERSION.SDK_INT)
        put("viewport_width", viewportWidth)
        put("viewport_height", viewportHeight)
        put("density", density)
        put("asset_sha256", assetSha256)
        put("shader_variant", shaderVariant)
        put("animation_state", if (motionEnabled) "PLAYING" else "PAUSED")
        put("bubble_count", bubbleCount)
        put("fps", (fps * 10f).roundToInt() / 10f)
        put("frame_time_p50_ms", (p50Ms * 100f).roundToInt() / 100f)
        put("frame_time_p95_ms", (p95Ms * 100f).roundToInt() / 100f)
        put("jank", jankCount)
        put("pss_kb", pssKb)
        put("graphics_memory_kb", JSONObject.NULL)
        put("temperature_c", temperatureC ?: JSONObject.NULL)
        put("fallback_state", degradationLevel.label)
        put("render_path", renderPath.code)
        put("runtime_error", runtimeError ?: JSONObject.NULL)
    }.toString()

    fun toCsvRow(): String {
        val tempStr = temperatureC?.let { String.format(Locale.US, "%.1f", it) } ?: "N/A"
        return listOf(
            timestampIso,
            sessionId,
            tabId.id,
            renderPath.code,
            shaderVariant,
            String.format(Locale.US, "%.1f", fps),
            String.format(Locale.US, "%.2f", p50Ms),
            String.format(Locale.US, "%.2f", p95Ms),
            jankCount.toString(),
            pssKb.toString(),
            tempStr,
            bubbleCount.toString(),
            degradationLevel.label,
            runtimeError?.replace(",", ";") ?: "",
        ).joinToString(",")
    }
}

class WaterLabTelemetryRecorder {
    val sessionId: String = UUID.randomUUID().toString().take(12)
    private val frameDeltasMs = FloatArray(120)
    private var frameIndex = 0
    private var filledCount = 0
    private var lastFrameNanos = 0L
    private var totalFrames = 0L
    private var jankCount = 0
    private var lastSampledAtNanos = 0L

    private val jsonlHistory = ArrayDeque<String>(600)
    private val csvHistory = ArrayDeque<String>(600)
    private val errorLog = mutableListOf<String>()
    private val degradationPolicy = PerformanceDegradationPolicy()
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)

    fun resetFrameWindow() {
        lastFrameNanos = 0L
        frameIndex = 0
        filledCount = 0
    }

    fun recordError(message: String) {
        val ts = dateFmt.format(Date())
        synchronized(errorLog) {
            if (errorLog.size < 200) {
                errorLog.add("[$ts] $message")
            }
        }
    }

    fun onFrame(
        frameTimeNanos: Long,
        context: Context?,
        tabId: WaterTabId,
        renderPath: WaterRenderPath,
        shaderVariant: String,
        parameters: WaterRenderParameters,
        activeBubbleCount: Int,
        viewportWidth: Int,
        viewportHeight: Int,
        density: Float,
        assetSha256: String,
    ): PerformanceSnapshot? {
        if (lastFrameNanos == 0L) {
            lastFrameNanos = frameTimeNanos
            lastSampledAtNanos = frameTimeNanos
            return null
        }

        val dtMs = ((frameTimeNanos - lastFrameNanos) / 1_000_000f).coerceIn(0.5f, 250f)
        lastFrameNanos = frameTimeNanos
        totalFrames++

        val jankThreshold = if (parameters.targetFpsCap <= 30) 33.4f else 16.7f
        if (dtMs > jankThreshold) jankCount++

        frameDeltasMs[frameIndex] = dtMs
        frameIndex = (frameIndex + 1) % frameDeltasMs.size
        if (filledCount < frameDeltasMs.size) filledCount++

        // Emit snapshot + log once every ~500ms to keep UI & I/O overhead negligible
        if (frameTimeNanos - lastSampledAtNanos < 500_000_000L) return null
        lastSampledAtNanos = frameTimeNanos

        val sorted = FloatArray(filledCount)
        for (i in 0 until filledCount) sorted[i] = frameDeltasMs[i]
        sorted.sort()

        val p50 = percentile(sorted, 0.50f)
        val p95 = percentile(sorted, 0.95f)
        val avgMs = if (filledCount > 0) sorted.sum() / filledCount else 16.67f
        val fps = if (avgMs > 0f) (1000f / avgMs).coerceIn(1f, 120f) else 0f

        val newDegrade = degradationPolicy.evaluateWindow(
            p95FrameTimeMs = p95,
            targetFpsCap = parameters.targetFpsCap,
            autoDegradeEnabled = parameters.autoDegradeEnabled,
        )

        val pssKb = readTotalPssKb()
        val javaHeapKb = ((Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1024L).toInt()
        val tempC = context?.let { readBatteryTempCelsius(it) }

        val entry = TelemetryLogEntry(
            timestampIso = dateFmt.format(Date()),
            sessionId = sessionId,
            tabId = tabId,
            renderPath = renderPath,
            shaderVariant = shaderVariant,
            fps = fps,
            p50Ms = p50,
            p95Ms = p95,
            jankCount = jankCount,
            pssKb = pssKb,
            temperatureC = tempC,
            bubbleCount = activeBubbleCount,
            degradationLevel = newDegrade,
            runtimeError = null,
        )
        synchronized(jsonlHistory) {
            if (jsonlHistory.size >= 600) jsonlHistory.removeFirst()
            jsonlHistory.addLast(
                entry.toJsonLine(
                    viewportWidth = viewportWidth,
                    viewportHeight = viewportHeight,
                    density = density,
                    assetSha256 = assetSha256,
                    motionEnabled = parameters.motionEnabled,
                ),
            )
            if (csvHistory.size >= 600) csvHistory.removeFirst()
            csvHistory.addLast(entry.toCsvRow())
        }

        return PerformanceSnapshot(
            fps = fps,
            p50FrameTimeMs = p50,
            p95FrameTimeMs = p95,
            jankCount = jankCount,
            totalFrames = totalFrames,
            totalPssKb = pssKb,
            javaHeapKb = javaHeapKb,
            temperatureCelsius = tempC,
            degradationLevel = newDegrade,
            degradationTransitions = degradationPolicy.transitionCount,
            activeBubbleCount = activeBubbleCount,
            renderPath = renderPath,
            shaderVariant = shaderVariant,
        )
    }

    fun currentDegradationLevel(): DegradationLevel = degradationPolicy.currentLevel
    fun resetDegradation() = degradationPolicy.reset()
    fun effectiveBubbleCount(requested: Int): Int = degradationPolicy.effectiveBubbleCount(requested)

    fun jsonlSnapshot(): List<String> = synchronized(jsonlHistory) { jsonlHistory.toList() }
    fun csvSnapshot(): List<String> = synchronized(csvHistory) { csvHistory.toList() }
    fun errorSnapshot(): List<String> = synchronized(errorLog) { errorLog.toList() }

    private fun percentile(sorted: FloatArray, p: Float): Float {
        if (sorted.isEmpty()) return 0f
        val idx = ((sorted.size - 1) * p).roundToInt().coerceIn(0, sorted.size - 1)
        return sorted[idx]
    }

    private fun readTotalPssKb(): Int = runCatching {
        val memInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memInfo)
        memInfo.totalPss
    }.getOrDefault(0)

    private fun readBatteryTempCelsius(context: Context): Float? = runCatching {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        if (tenths != null && tenths != Int.MIN_VALUE && tenths > -400 && tenths < 1200) {
            tenths / 10f
        } else null
    }.getOrNull()

    companion object {
        const val CSV_HEADER =
            "timestamp,session_id,tab_id,render_path,shader_variant,fps,p50_ms,p95_ms,jank_count,pss_kb,temp_c,bubble_count,fallback_state,runtime_error"
    }
}
