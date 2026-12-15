# R06-E — V2.0 独立三维背景零静态底图依赖（补充冻结合同）

Goal: `YUJIAN_GLOBAL_WATER_BACKGROUND_3D_V2_0_GOAL_V1_0`（保持 ACTIVE，未新建 Goal）
Task: `WATER_WORLD_BACKGROUND_3D_V2_ROUND06_FINAL_CLOSURE` 补充条款
前置 HEAD: `30032b6cfc7e34ca52f16f9c67100db050b0e7cb`（Round06 Exact-head Final）

## 被修复的违约（失败复现基准）

修复前 `YujianBackgroundLabScreen` 无条件挂载 V1 `WaterBackgroundHost`，其 `suspended` 仅停止动画循环，
Canvas 仍持续把 Clean Plate / 母版静态图作为背景绘制。于是即使 V2 已验证并拥有屏幕，静态底图仍参与最终合成，
违反补充合同 §01/§02/§03；也没有诊断模式能证明 V2 可脱离静态底图独立绘制（§05），Evidence 缺少静态背景参与状态、
纹理来源与独立三维输出截图记录（§06）。

## 实现映射（§01–§07）

| 条款 | 实现 | 代码位置 |
| --- | --- | --- |
| §01 V2 运行时禁止静态底图参与合成 | `v1HostAllowed=false` 时 V1 Host 被**卸载**（非仅 suspend）；Screen 用 `if (state.v1HostAllowed)` 控制挂载 | `ui/YujianBackgroundLabViewModel.kt`, `ui/YujianBackgroundLabScreen.kt` |
| §02 V1 仅用于启动保护/兼容降级/母版对比 | `v1HostAllowed` 仅在 V1 主 Tab、母版对比、V2 未验证（启动保护）、`TAB03_V2_FALLBACK`（兼容降级）为真 | `WaterLabUiState.v1HostAllowed` |
| §03 首帧验证后停止 V1 全部持续绘制并释放资源 | V2 verified → `LaunchedEffect` 置空 `loadedAssets` 并 `GlobalWaterAssetRepository.release()`，V1 Host 连同其 remember 的 AGSL Program/Bitmap 一起卸载 | `YujianBackgroundLabScreen.kt` |
| §04 允许材质/法线纹理与光学 LUT，但必须真实作用于三维几何 | `textureSourceReport()` 声明材质为 Gerstner 解析、法线为几何导数 `uDetailNormal`、Fresnel/Snell/TIR 解析无 LUT 贴图、深度为真实 DEPTH_COMPONENT24 render target；`acts_on_3d_geometry=true` | `WaterScene3DRenderer.kt`, `GLShaderSource.kt`（既有） |
| §05 STATIC_BACKGROUND_DISABLED 诊断模式 | 新增 `StaticBackgroundMode` + `setStaticBackgroundMode` + 控制面板 FilterChip；该模式下 `v1HostAllowed=false` 覆盖所有 V2 状态，V2 必须独立绘制全部层 | `model/WaterLabModels.kt`, `ViewModel`, `LabControlSheet.kt` |
| §06 Evidence 记录 | immutable snapshot 新增 `staticBackgroundMode/Participation/v1HostMounted/independentLayerReport/textureSourceReport/independentCaptureShot`；ZIP 新增 `static_background_independence.json`、capture manifest 标记纯三维输出、G12 独立 Gate | `EvidenceRuntimeSnapshot.kt`, `EvidenceZipExporterV2.kt`, `WaterBackground3DHost.kt` |
| §07 禁止静态底图填补几何/构图/光学缺陷 | `independentLayerReport()` 仅从真实 `passOrder` 派生六层执行状态；`static_plate_sampled=false`；静态底图从不计入任何三维层 | `WaterScene3DRenderer.kt`, Gate `G12` |

## 诚实性约束

- 层覆盖报告 100% 来自 GL 线程 `passOrder.toList()`；无 GPU 会话下六层全 false，G12 为 `NOT_RUN`。
- `independent_3d_output_is_pure_3d` 仅在 `NONE_V2_EXCLUSIVE` 或 `DISABLED_DIAGNOSTIC` 且 V1 未挂载时为真。
- 未虚报 PASS；静态图计数为 0；ROUND_ID 仍为 ROUND06（冻结测试兼容）。

## Gate

```
ROUNDED_STAGE: R06-E
G12_STATIC_BACKGROUND_INDEPENDENCE: CODE_TEST_PASS_GPU_RUNTIME_PENDING
STATE: DEVICE_DIAGNOSTIC_CANDIDATE_GPU_RUNTIME_PENDING（不变，仍待华为真机）
```

## 验证

- `:app:testDebugUnitTest`: **164 tests PASS**（153 冻结 + 11 条 R06-E 失败复现测试）。
- `:app:lintDebug`: 0 Error。
- `:app:assembleDebug`: PASS。
- Exact-head: Final Commit = Remote HEAD = Actions Head SHA = CI Manifest SHA = APK Embedded SHA（由 CI 校验）。
