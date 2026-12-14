package com.yujian.ai.backgrounddemo.assets

import org.json.JSONObject

data class WaterAssetSpec(
    val assetPath: String,
    val widthPx: Int,
    val heightPx: Int,
    val bytes: Long,
    val sha256: String,
)

data class GlobalWaterSceneManifest(
    val manifestId: String,
    val version: String,
    val masterAsset: WaterAssetSpec,
    val bubbleCleanPlate: WaterAssetSpec,
    val sunlightMask: WaterAssetSpec,
    val causticsMask: WaterAssetSpec,
    val sourceSha256: String,
    val sliceBoundariesPx: List<Int>,
) {
    companion object {
        const val ASSET_PATH = "global_water_v1/global_water_scene_manifest_v1.json"
        const val EXPECTED_MASTER_SHA256 =
            "96fc73374a5cb0f4a704631e381d6bc1e4f443c4d4257b67c46c4f0083f53bea"
        const val EXPECTED_MASTER_WIDTH = 934
        const val EXPECTED_MASTER_HEIGHT = 1685
        const val EXPECTED_MASTER_BYTES = 1_454_654L

        fun parse(jsonText: String): GlobalWaterSceneManifest {
            val root = JSONObject(jsonText)
            val boundariesJson = root.getJSONObject("viewport_profiles")
                .getJSONArray("source_y_boundaries_px")
            val boundaries = List(boundariesJson.length()) { i -> boundariesJson.getInt(i) }
            return GlobalWaterSceneManifest(
                manifestId = root.getString("manifest_id"),
                version = root.getString("version"),
                masterAsset = parseSpec(root.getJSONObject("master_asset")),
                bubbleCleanPlate = parseSpec(root.getJSONObject("bubble_clean_plate")),
                sunlightMask = parseSpec(root.getJSONObject("sunlight_mask")),
                causticsMask = parseSpec(root.getJSONObject("caustics_mask")),
                sourceSha256 = root.getString("source_sha256"),
                sliceBoundariesPx = boundaries,
            )
        }

        private fun parseSpec(obj: JSONObject): WaterAssetSpec = WaterAssetSpec(
            assetPath = obj.getString("asset_path"),
            widthPx = obj.getInt("width_px"),
            heightPx = obj.getInt("height_px"),
            bytes = obj.getLong("bytes"),
            sha256 = obj.getString("sha256"),
        )
    }
}
