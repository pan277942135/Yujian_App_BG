# Yujian Background Demo V1.0 — Final Handover Report

**Task ID:** `YUJIAN_GLOBAL_WATER_BACKGROUND_DEMO_V1_0`  
**Target Repo / Branch:** `pan277942135/Yujian_App_Aistudio` · `codex/global-water-background-demo-v1`  
**Upstream `origin/main` Baseline Audited:** `88ee37aa44b57b8346393bc77a21617392e7514a`  
**Application ID:** `com.aistudio.yujianwaterlab.bgdemo` (`versionName = "1.0.0"`)

---

## 1. Current Governance Status

- `CODE_IMPLEMENTATION_COMPLETE`
- `UNIT_TEST_PASS` (14/14 unit & Robolectric API 36 + API 28 tests passed locally via `./gradlew :app:testDebugUnitTest`)
- `LINT_AND_AGSL_CHECK_PASS` (`./gradlew :app:lintDebug` passed with 0 errors; AGSL static shader validation passed)
- `LOCAL_DEBUG_APK_BUILT` (`app/build/outputs/apk/debug/app-debug.apk`, `27,397,029 bytes`, SHA-256: `634f39daf462d656ecae75bb1f456126bbc1400c7e8a6339f5eea6b6820cb10b`)
- `CI_PENDING` (`.github/workflows/background-demo-ci.yml` ready; container has no `.git` repo or GitHub push credentials / `gh` CLI to push branch `codex/global-water-background-demo-v1` and trigger remote CI run)
- `DEVICE_NOT_RUN` (awaiting user Huawei device install, testing, logs, and screen recording)
- `VISUAL_ACCEPTANCE_PENDING`
- `PERFORMANCE_ACCEPTANCE_PENDING`
- `CHATGPT_REVIEW_PENDING`
- `MERGE_AUTHORIZATION_PENDING`

---

## 2. Frozen Master Verification & Derived Assets (R02 / R03)

The frozen master asset was verified from `pan277942135/Yujian_App_Aistudio` `origin/main` (`design/visual-system/backgrounds/global_water_background_v2_1_master.png`) against all Section 2.3 identity invariants:
- **Dimensions:** `934 x 1685 px`
- **Size:** `1,454,654 bytes`
- **SHA-256:** `96fc73374a5cb0f4a704631e381d6bc1e4f443c4d4257b67c46c4f0083f53bea` (exact match)
- **Clean Plate (`global_water_bubble_clean_plate.png`):** SHA-256 `bc97dc6b63928bd69ce403a3e335cfe7ee0c96c1fded99a3f55f3476cd25ad13` — harmonic Laplace inpainting strictly inside left/right fixed bubble circles (`13,711 / 1,573,790` pixels changed = `0.871%`; `0` pixels altered outside bubble zones; top ripples, upper-right sunbeams, central clean space, and bottom caustics preserved bit-for-bit).
- **Pixel Diff Map (`global_water_bubble_diff.png`):** SHA-256 `9467c47b412f52247f3c799371b05871d86aa89b167048c471d4b2f4287b046d`
- **Sunlight Mask (`global_water_sunlight_mask.png`, `234x421`):** SHA-256 `cf7a7155525d9acff71a4241c1a0deedd5179cf7ec3a76934f635029ad188d34`
- **Caustics Mask (`global_water_caustics_mask.png`, `234x421`):** SHA-256 `18f5af77ab94d67bd1787e0caaee1d9cc57c5845190452c103e001c0fb6359fe`

---

## 3. Implemented Three Renderers & Lab Features

1. **Tab 01 (`01 轻量自然微动` — `LightweightAmbientRenderer`):** Clean Plate + single-layer Canvas bubbles (`8–12` default `10`), zero AGSL, zero offscreen buffers, 60 FPS target across API 24–36.
2. **Tab 02 (`02 2.5D通透水境` — `OpticalWater25DRenderer`):** Primary production candidate. Clean Plate + localized API 33+ AGSL (`global_water_tab02.agsl`) for upper-right sunbeam breathing, non-tiling bottom caustics, and low-amplitude localized refraction + 3-depth-layer Canvas bubbles (`12–18` default `15`) with sunbeam reflection coupling, plus API 24–32 Canvas fallback.
3. **Tab 03 (`03 高保真实时光学` — `AdvancedRealtimeOpticsRenderer`):** Visual ceiling lab. API 33+ AGSL (`global_water_tab03.agsl`) with continuous dual-field refraction, surface + bottom caustics, volumetric sun scatter, dynamic resolution scale (`1.0x / 0.75x / 0.5x`), up to 8 GPU SDF refractive hero bubbles (Prismal dome + Clearwater Schlick Fresnel + directional specular), and Canvas depth bubbles (`16–24` default `20`).
4. **Lab Controls & Evidence Export:** Unified 3-band 9-slice `GlobalWaterViewportTransform`, `WaterBubblePool` (deterministic + random seed, central 60% safe corridor protected), `PerformanceDegradationPolicy` (7-stage ladder), live FPS/P50/P95/Jank/PSS/Temperature telemetry, `Compare Original Master`, clean-preview HUD collapse, and `EXPORT DIAGNOSTIC EVIDENCE` ZIP packager (`Yujian_Background_Demo_V1.0_V1_0_DEMO_Evidence.zip`).

---

## 4. Blockers & Next Steps for User / ChatGPT

- **GitHub Push / CI Run Blocker:** This AI Studio container has no GitHub push token or `gh` CLI authenticated (`NO_GH`), so pushing to `pan277942135/Yujian_App_Aistudio` branch `codex/global-water-background-demo-v1` and running `.github/workflows/background-demo-ci.yml` must be triggered after exporting/pushing the workspace via AI Studio's GitHub integration.
- **Next Steps for User:**
  1. Push the exported project to branch `codex/global-water-background-demo-v1` on GitHub to trigger `background-demo-ci.yml` and download `Yujian-Background-Demo-V1.0-debug.apk` (or install the local `app-debug.apk` built below).
  2. Install on Huawei real device, test all 3 Tabs, toggle `固定 Seed` & `原始母版对比`, record screen video with HUD collapsed, and tap `EXPORT DIAGNOSTIC EVIDENCE` to export the ZIP.
  3. Submit device video + exported Evidence ZIP to ChatGPT for technical/visual review before any production selection or Main merge.
