# R06 FINAL HANDOVER — Water World 背景 Demo V2.0 Round06 (含 R06-F 本地源码收口)

## 当前状态（Round06-F）

```
WATER_WORLD_BACKGROUND_3D_V2_ROUND06_F_LOCAL_CLOSURE
最终状态：ROUND06_F_LOCAL_CODE_READY_FOR_USER_SUBMISSION
CI_STATUS：PENDING_USER_SUBMISSION
APK_STATUS：PENDING_USER_CI_ARTIFACT
TARGET_REPO：pan277942135/Yujian_App_BG (Main)
BASE_MAIN_SHA_AT_AUDIT：bf62f18909f05e5740a6896438f1edae2d92584f
```

说明：
- 本沙箱中执行了 Round06-F 六项源码缺陷修复（F01–F06）与 20 项新增测试（总计 **184** 项本地单元测试），未执行 `git commit` / `git push` / CI 触发 / APK 发布 / 真机验收。
- 所有 GitHub 提交、推送、CI 构建、APK 提取及 HUAWEI CMS-AL20 真机验收均由用户在同步源码到 `pan277942135/Yujian_App_BG` `Main` 后完成。
- 下方保留的 `30032b6` / `49428674772` / `153 tests` 属于 **历史 Round06-D 阶段审计记录**，不代表 Round06-F 当前已存在 CI Run 或已生成新 APK。

原 Goal `YUJIAN_GLOBAL_WATER_BACKGROUND_3D_V2_0_GOAL_V1_0` 保持 ACTIVE，直到最终用户真机视觉与性能验收。

---

## Round06-F 六项收口（当前本地源码变更）

1. **F01｜首帧 8 状态机与 V1/V2 接管修复**：严格区分 `NONE → RESOURCES_INITIALIZING → RESOURCES_READY → FIRST_FRAME_SUBMITTED → SURFACE_OUTPUT_VERIFYING → SURFACE_OUTPUT_VERIFIED → FAILED / RELEASED`；`FIRST_FRAME_SUBMITTED` 与 `SURFACE_OUTPUT_VERIFYING` 不再触发 `onReady(true)`、不再设置 `v2OutputVerified = true`、不促进 `TAB03_V2_ACTIVE`、不卸载 V1；同时 `WaterBackground3DHost` 置于 V1 Compose 图层下方并保持 `View.VISIBLE`，确保 `SurfaceHolder` 与 PixelCopy 可在 `STARTUP_PROTECTION_V1` 期间真实完成渲染与输出验证，验证通过后再卸载 V1 并释放缓存母版资源；失败/超时进入 `FAILED` + `TAB03_V2_FALLBACK`。
2. **F02｜真实首帧像素验证器 `SurfaceOutputImageValidator`**：替代伪占位 `(c and 0x00FFFFFF) != 0`；在独立 `HandlerThread("YujianPixelCopy")` 执行 PixelCopy（API 26+）及像素检验，拒绝全黑、全透明、纯单色、仅清屏青蓝 `RGB(87,212,240)` 及无空间对比度图像，并绑定实时 `hostInstanceId`、`contextGeneration`、`surfaceGeneration`、`frameId`、`executedPasses`，支持有限次重试与 `VERIFY_TIMEOUT_MS = 1800L` 超时。
3. **F03｜Host 生命周期闭环与防陈旧过滤**：修复 `releaseResources()` 先置 `destroyed = true` 导致 `V2LifecycleEvent.RELEASED` 永远被吞掉的问题，确保幂等且严格触发一次 `RELEASED`；退出/切换/重试/compare 时立即退休旧 `hostInstanceId`（加入 `retiredV2HostIds`）并清零当前 `v2HostInstanceId`；`Screen` 使用 `key(state.v2RetryToken)` + `onHostDisposed` 保证显式重试重建全新 Host；ViewModel 严格拒绝已退休 Host、非活跃 Host、过期 `contextGeneration` 回调。
4. **F04｜`EvidenceCaptureController` 15 张截图生产接线**：`YujianBackgroundLabScreen` `EXPORT V2.0 EVIDENCE` 在 `Dispatchers.Default` 上驱动完整 15 项 `STANDARD_SHOTS` 采集，含 V1/母版 Window PixelCopy（`01`..`04`）与 V2 `captureModeShotAsync`（`05`..`15`，含 `CAMERA_LEFT`/`RIGHT` 与 `VOLUME_LIGHT_ONLY`），每项等待 Mode 生效后真实帧并使用 `SurfaceOutputImageValidator` 校验与读取真实 IHDR 宽高，无 GPU 时诚实输出 `NOT_CAPTURED` 与 `.missing.json`，`finally` 保证还原用户状态且无 `Thread.sleep` 与 UI 阻塞。
5. **F05｜真实 6 Pass 隔离 + `STATIC_BACKGROUND_DISABLED` 锁 + 严格 G12**：渲染器严格记录并分离 `SURFACE_GEOMETRY`、`FLOOR_GEOMETRY`、`CAUSTICS`、`BUBBLES_3D`、`VOLUMETRIC_LIGHT`、`DEPTH_AWARE_COMPOSITE` 6 个真实 Pass，`neutralProgram` 不得记入 `CAUSTICS`，`PRESENT_BLIT` 不得记入几何层或 `water_body_scene_fbo`；`STATIC_BACKGROUND_DISABLED` 优先级高于 `compareOriginalMaster` 并锁定切换按钮；`G12_STATIC_BACKGROUND_INDEPENDENCE` 支持 `NOT_RUN` / `PENDING_REVIEW` / `FAILED` / `PASS` 四态，仅当非清屏真 3D 截图、6 层齐全、`!v1HostMounted`、无静态底图采样、身份一致且用户完成真机视觉确认时才允许 `PASS`。
6. **F06｜交付文档真实对齐**：同步更新 `R06_FINAL_HANDOVER.md`、`R06_FINAL_GATE_RESULTS.json` 并新增 `R06_F_LOCAL_HANDOVER.md`，保留历史阶段记录，当前 CI 与 APK 明确标注 `PENDING_USER_SUBMISSION` 与 `PENDING_USER_CI_ARTIFACT`。

详细说明见 `docs/scene3d/round06/R06_F_LOCAL_HANDOVER.md`。

---

## 本地验证结果（Round06-F）

- `./gradlew :app:testDebugUnitTest`：**184 tests PASS**（原有 164 + Round06-F 新增 20）。
- `./gradlew :app:lintDebug`：**0 Error**。
- `./gradlew :app:compileDebugAndroidTestKotlin`：**PASS**。
- `CI_STATUS`：`PENDING_USER_SUBMISSION`（未提交/未触发远程构建）。
- `APK_STATUS`：`PENDING_USER_CI_ARTIFACT`（未在本轮生成或下载新 APK）。

---

## 历史记录归档（Round06-A ~ Round06-E）

以下为早期 Round06-D / Round06-E 阶段的历史参考记录（已由本轮 Round06-F 源码更新取代，不可当作当前 Round06-F 的 CI / APK 结果）：

| 历史阶段 | 历史 Reference / SHA | 当时状态说明 |
| --- | --- | --- |
| 冻结基线 | `780f3a5ecbd3492ff912cecc1852e23b3fd5ced6` | 历史 Round06 起始基线 |
| R06-A | `c5be1181676c91e9252c9ab4ff96b16376cf1005` | 历史 首帧机制阶段提交 |
| R06-B | `49b8bc2d4e576ccf646977a266c6bb41b8fb825d` | 历史 几何/深度/光学阶段提交 |
| R06-C | `5806c04c6ae21977cbf4b70843d0451b2a5f2760` | 历史 真实计时/质量/重置阶段提交 |
| R06-D (历史 CI Run `49428674772`) | `30032b6cfc7e34ca52f16f9c67100db050b0e7cb` | 历史 APK/CI 记录（当时 153 tests；非本轮 Round06-F 产物） |
| R06-E (Main 审计基线) | `bf62f18909f05e5740a6896438f1edae2d92584f` | `pan277942135/Yujian_App_BG` `Main` 审计基线（164 tests） |

## 未决 / 需用户提交后在真机完成

1. 由用户将当前本地 Round06-F 变更同步并提交至 `pan277942135/Yujian_App_BG` `Main`，运行 CI 获取新 Exact-head APK。
2. 在 **HUAWEI CMS-AL20** 真机安装新 APK，执行 V2 独立渲染、`EXPORT V2.0 EVIDENCE` 15 张截图采集与 `G10`/`G11`/`G12` 视觉与性能验收。
3. 物理机验收前不得在文档或交付报告中声明真机 PASS。

## 冻结成果保留确认

GLES3 Renderer、WaterScene3D/相机、64×64 水面/48×48 水底网格、真实 Depth Texture、独立 Wireframe VAO、vec3 count=1、距离散射积分、Tab01/02/03 V1 对比、原有 164 项测试、Python/签名/CI/Exact-head 机制、母版字节（`96fc73374a5cb0f4a704631e381d6bc1e4f443c4d4257b67c46c4f0083f53bea`）——全部保留。

