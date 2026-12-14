# R00 Architecture & Open-Source Audit Report

**Task ID:** `YUJIAN_GLOBAL_WATER_BACKGROUND_DEMO_V1_0`  
**Upstream Repo:** `pan277942135/Yujian_App_Aistudio`  
**Audited `origin/main` HEAD:** `88ee37aa44b57b8346393bc77a21617392e7514a` ("chore(control-plane): sync Round 02 fix exact source")  
**Target Development Branch:** `codex/global-water-background-demo-v1`

---

## 1. Upstream Repository Audit (`pan277942135/Yujian_App_Aistudio`)

### 1.1 Existing Frozen Global Water Assets Found on `origin/main`
In `design/visual-system/backgrounds/`, `origin/main` already contains the exact frozen master asset matching Section 2.3:
- `global_water_background_v2_1_master.png`: `934 x 1685 px`, `1,454,654 bytes`, SHA-256 `96fc73374a5cb0f4a704631e381d6bc1e4f443c4d4257b67c46c4f0083f53bea` (exact match to `00 渔获APP背景.png` reference identity in `background_slices.json`).
- Five official aspect-ratio variants (`9x16`, `9x18`, `9x19.5`, `9x20`, `9x21`) generated via width-uniform scaling + vertical 3-slice (`source_y_boundaries_px = [0, 500, 1150, 1685]`).
- `Kf00Kf01FrozenGlobalBackground.kt` currently selects among the 5 static PNG drawables via log-aspect distance + `ContentScale.Crop` (`TopCenter` when wider, `Center` otherwise).

### 1.2 LakeGlass V2 Architecture Audit (`recognition-ui` + `app/src/main/assets/lake_glass_v2/`)
Audited files:
- `AmbientController.kt`: Monotonic nanosecond clock supporting `pause(frameTimeNanos)` and `resume(frameTimeNanos)` with accumulated pause duration and zero coupling to recognition/WaterLight threads. **Reused pattern** -> `AmbientWaterClock.kt`.
- `LakeGlassViewportTransform.kt`: Single CenterCrop matrix (`1440x3120`) separating Master and Viewport spaces. **Not mixed** with Global Water V2.1 (`934x1685`); instead implemented independent `GlobalWaterViewportTransform.kt` using `934x1685` + `background_slices.json` 3-band 9-slice math.
- `LakeGlassBackgroundHost.kt` & `LakeGlassAgslProgram.kt` & `LakeGlassAssetRepository.kt`: Process-scoped Mutex bitmap cache with SHA-256 verification, `Dispatchers.IO` off-UI decoding, `repeatOnLifecycle(STARTED)` frame loop, and API 33+ `RuntimeShader` + `RenderEffect` attached via `graphicsLayer`, falling back gracefully on API 24–32. **Reused pattern** -> `GlobalWaterAssetRepository.kt`, `GlobalWaterAgslProgram.kt`, `WaterBackgroundHost.kt`.
- `lake_glass_v2.agsl`: Already proves Mali/Adreno/SwiftShader compatibility using `rotateField()` (avoiding `mat2`), Ashima `simplexNoise`, EthanFox `causticOctave`/`causticField`, and Prismal-style SDF bounds. **Kept strictly isolated** from LakeGlass V2 `1440x3120` assets and masks.

---

## 2. Open-Source Candidate Audit

| Project | Exact Commit SHA | License | Audited Findings & Reuse Decision |
|---|---|---|---|
| `AndreFrelicot/paper-shaders-android` | `fc2d75d4dad54b63bbb07df16d8a2d9a2cc467f3` | Apache-2.0 (`LICENSE` + `NOTICE`) | Inspected `WaterAgsl.kt` & `GodRaysAgsl.kt`. Extracted lightweight angular ray modulation (`atan` + radial decay) and gentle surface distortion concept; avoided importing full library or extra offscreen noise texture dependency. |
| `ethanfox/water-caustics` | `de856eec62819b7c4176366db73b8fd37a1b1455` | MIT (`LICENSE`) | Inspected `src/caustic-field.ts`. Verified non-tiling rotated domain-warped ridge caustic algorithm (`octave` + golden-ratio octaves). Adapted into `global_water_tab02.agsl` (2 octaves) & `global_water_tab03.agsl` (3 octaves), bounded strictly inside `caustics_mask`. |
| `Aureliengmz/clearwater` | `4bc826134321043a25df3c2b6fed16fb7b9241e8` | MIT (`LICENSE`) | Inspected `index.html`. Rejected WebGL2 FFT ocean spectrum and multi-pass floating-point render targets as unsuitable for Android Compose production runtime; extracted lightweight `schlickFresnel` water-film reflection equation for Tab 03 bubbles. |
| `styropyr0/PrismalAGSL` | `a5d466c64b8b3195b083b6ef5630a27dcf9b3794` | MIT (`LICENSE`) / Apache-2.0 (`PrismalAgslShaders.kt`) | Inspected `droplet_magnify.agsl`, `default_specular.agsl`, `rounded_rect_sdf.agsl`, `PrismalShaderCache.kt`. Adapted dome magnification (`sqrt(1 - r*r)`) and directional dot-product specular (`pow(max(0, dot(n, lightDir)), k)`) for Tab 03 SDF hero bubbles; did NOT apply glass blur/refraction over the clean background. |
| `AndroidPoet/mirage` | `9da9b00f678d57ce989838ac513ffa88a11b038` | Apache-2.0 (`LICENSE` + `NOTICE`) | Inspected `Agsl.kt` & demo shaders. Confirmed Ashima 2D `simplexNoise` + `permute3` compatible with Android AGSL. |

No CC BY-NC-SA or non-commercial restricted shader files were included.

---

## 3. Environment & Module Boundary Notes

- This workspace is an isolated Android Application project (`:app`, `applicationId = "com.aistudio.yujianwaterlab.bgdemo"`), keeping all demo code under `com.yujian.ai.backgrounddemo.*` so it does not touch YuJian production pages or business logic and remains ready for integration or standalone APK delivery.
- The local AI Studio container does not contain `.git` push credentials or `gh` CLI; pushing branch `codex/global-water-background-demo-v1` and triggering `.github/workflows/background-demo-ci.yml` on GitHub requires exporting/pushing from AI Studio or local git credentials.
