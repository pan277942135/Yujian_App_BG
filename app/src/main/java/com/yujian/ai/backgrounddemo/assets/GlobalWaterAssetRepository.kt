package com.yujian.ai.backgrounddemo.assets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class GlobalWaterSceneAssets(
    val manifest: GlobalWaterSceneManifest,
    val cleanPlateBitmap: Bitmap,
    val masterCompareBitmap: Bitmap?,
    val sunlightMaskBitmap: Bitmap?,
    val causticsMaskBitmap: Bitmap?,
    val masterIdentityVerified: Boolean,
    val cleanPlateVerified: Boolean,
    val decodeElapsedMs: Long,
    val cacheKey: String,
)

/**
 * Single process-wide asset cache for Yujian Background Lab.
 * - Never decodes all 5 aspect-ratio variants unnecessarily.
 * - Decodes Clean Plate once and shares it across all 3 Tabs.
 * - Decodes low-res (234x421) optical masks only when AGSL is needed.
 * - Decodes raw Master only when "Compare Original Master" is requested.
 */
object GlobalWaterAssetRepository {
    private const val TAG = "GlobalWaterAssets"
    private val mutex = Mutex()

    @Volatile
    private var cached: GlobalWaterSceneAssets? = null

    fun peek(
        includeMasks: Boolean,
        includeMasterCompare: Boolean,
    ): GlobalWaterSceneAssets? = cached?.takeIf { current ->
        (!includeMasks || (current.sunlightMaskBitmap != null && current.causticsMaskBitmap != null)) &&
            (!includeMasterCompare || current.masterCompareBitmap != null)
    }

    suspend fun load(
        context: Context,
        viewportWidthPx: Int,
        viewportHeightPx: Int,
        includeMasks: Boolean,
        includeMasterCompare: Boolean,
    ): GlobalWaterSceneAssets = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        mutex.withLock {
            val current = cached
            val ready = current != null &&
                (!includeMasks || (current.sunlightMaskBitmap != null && current.causticsMaskBitmap != null)) &&
                (!includeMasterCompare || current.masterCompareBitmap != null)
            if (ready) return@withLock requireNotNull(current)

            val startedAt = SystemClock.elapsedRealtime()
            val manifest = current?.manifest ?: run {
                val text = appContext.assets.open(GlobalWaterSceneManifest.ASSET_PATH)
                    .bufferedReader(Charsets.UTF_8).use { it.readText() }
                GlobalWaterSceneManifest.parse(text)
            }

            val sampleSize = computeSampleSize(
                sourceWidth = manifest.bubbleCleanPlate.widthPx,
                sourceHeight = manifest.bubbleCleanPlate.heightPx,
                targetWidth = viewportWidthPx.coerceAtLeast(1),
                targetHeight = viewportHeightPx.coerceAtLeast(1),
            )

            val (cleanBitmap, cleanVerified) = if (current != null) {
                current.cleanPlateBitmap to current.cleanPlateVerified
            } else {
                decodeVerifiedBitmap(appContext, manifest.bubbleCleanPlate, sampleSize)
                    ?: error("Clean plate asset failed decode/verification")
            }

            val masterIdentityOk = current?.masterIdentityVerified ?: verifyMasterBytes(appContext, manifest.masterAsset)

            val masterBitmap = current?.masterCompareBitmap ?: if (includeMasterCompare) {
                decodeVerifiedBitmap(appContext, manifest.masterAsset, sampleSize)?.first
            } else null

            val sunMask = current?.sunlightMaskBitmap ?: if (includeMasks) {
                decodeVerifiedBitmap(appContext, manifest.sunlightMask, sampleSize = 1)?.first
            } else null

            val causticsMask = current?.causticsMaskBitmap ?: if (includeMasks) {
                decodeVerifiedBitmap(appContext, manifest.causticsMask, sampleSize = 1)?.first
            } else null

            val elapsed = SystemClock.elapsedRealtime() - startedAt
            val assets = GlobalWaterSceneAssets(
                manifest = manifest,
                cleanPlateBitmap = cleanBitmap,
                masterCompareBitmap = masterBitmap,
                sunlightMaskBitmap = sunMask,
                causticsMaskBitmap = causticsMask,
                masterIdentityVerified = masterIdentityOk,
                cleanPlateVerified = cleanVerified,
                decodeElapsedMs = elapsed,
                cacheKey = "${cleanBitmap.width}x${cleanBitmap.height}:${manifest.bubbleCleanPlate.sha256.take(12)}",
            )
            cached = assets
            Log.i(
                TAG,
                "Loaded GlobalWater assets in ${elapsed}ms: clean=${cleanBitmap.width}x${cleanBitmap.height} " +
                    "(${cleanBitmap.allocationByteCount / 1024}KiB), masterOk=$masterIdentityOk, masks=${sunMask != null && causticsMask != null}",
            )
            assets
        }
    }

    fun release() {
        cached = null
    }

    private fun verifyMasterBytes(context: Context, spec: WaterAssetSpec): Boolean = runCatching {
        val bytes = context.assets.open(spec.assetPath).use { it.readBytes() }
        val actualSha = sha256(bytes)
        bytes.size.toLong() == GlobalWaterSceneManifest.EXPECTED_MASTER_BYTES &&
            actualSha == GlobalWaterSceneManifest.EXPECTED_MASTER_SHA256 &&
            actualSha == spec.sha256
    }.getOrDefault(false)

    private fun decodeVerifiedBitmap(
        context: Context,
        spec: WaterAssetSpec,
        sampleSize: Int,
    ): Pair<Bitmap, Boolean>? = runCatching {
        val bytes = context.assets.open(spec.assetPath).use { it.readBytes() }
        val verified = sha256(bytes) == spec.sha256
        if (!verified) {
            Log.w(TAG, "SHA-256 mismatch for ${spec.assetPath}")
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inScaled = false
            inDither = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)) {
            "Failed to decode ${spec.assetPath}"
        }
        bitmap to verified
    }.onFailure { e ->
        Log.e(TAG, "Failed loading ${spec.assetPath}", e)
    }.getOrNull()

    fun computeSampleSize(
        sourceWidth: Int,
        sourceHeight: Int,
        targetWidth: Int,
        targetHeight: Int,
    ): Int {
        var sample = 1
        while (sourceWidth / (sample * 2) >= targetWidth && sourceHeight / (sample * 2) >= targetHeight) {
            sample *= 2
        }
        return sample
    }

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }
}
