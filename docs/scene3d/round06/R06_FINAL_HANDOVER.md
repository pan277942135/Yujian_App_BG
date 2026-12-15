# R06 FINAL HANDOVER — Water World 背景 Demo V2.0 Round06 FINAL CLOSURE

## 状态

```
WATER_WORLD_BACKGROUND_3D_V2_ROUND06_FINAL_CLOSURE
最终状态：DEVICE_DIAGNOSTIC_CANDIDATE_GPU_RUNTIME_PENDING
```

含义：所有已定位的源码缺陷（C01～C12）已修复并有 CODE_TEST 证据；CI 成功、APK 可下载；
但本沙箱无 GPU / Emulator / KVM / adb，真实 Android GPU 运行与华为真机性能/视觉验收仍待物理设备。

原 Goal `YUJIAN_GLOBAL_WATER_BACKGROUND_3D_V2_0_GOAL_V1_0` 保持 ACTIVE，直到最终用户验收。

## 交付链（Exact-head）

| 项 | 值 |
| --- | --- |
| 冻结基线 | `780f3a5ecbd3492ff912cecc1852e23b3fd5ced6` |
| 分支 | `codex/global-water-background-3d-v2` |
| R06-A | `c5be1181676c91e9252c9ab4ff96b16376cf1005` |
| R06-B | `49b8bc2d4e576ccf646977a266c6bb41b8fb825d` |
| R06-C | `5806c04c6ae21977cbf4b70843d0451b2a5f2760` |
| R06-D（Final HEAD） | `30032b6cfc7e34ca52f16f9c67100db050b0e7cb` |
| 本地 HEAD = 远端 HEAD | ✓（push `780f3a5..30032b6`） |
| CI Run | `49428674772`（conclusion=`success`） |
| CI Check | `Verify identity, compile, test, lint & package V2.0 APK` — completed / success |
| APK | `Yujian-Background-Demo-V2.0-Round06-debug.apk` |

Exact-head 恒等式：Final Commit = Remote Branch HEAD = Actions Head SHA = CI Manifest SHA = APK Embedded SOURCE_COMMIT_SHA。CI workflow 的 Exact-head 强制校验步骤保证该链；未为写 Run ID 循环改 HEAD。

### 最终 Artifact 身份（已下载并本地独立核验）

| 项 | 值 |
| --- | --- |
| APK SHA-256 | `17af827144fca1f3d48745fdf6a44349aa93f6ab9d7452b5e3a7484faf7b2b3e` |
| APK 字节数 | `27499131` |
| Application ID | `com.aistudio.yujianwaterlab.bgdemo` |
| Version | `2.0.0` (code `2`) |
| 签名证书 DN | `CN=Android Debug, O=Android, C=US` |
| 签名证书 SHA-256 | `d4167dfacd573a3b7f6d89b31c2ddbdd3e4e0a8a5a0cf60a228a7b2cc00d5a2d` |
| CI `exact_head_check` | `PASS` |
| CI `apk_to_actions_sha_link` | `PASS` |
| CI Manifest / Actions / Embedded SHA | `30032b6cfc7e34ca52f16f9c67100db050b0e7cb`（三者一致，APK dex 独立确认） |
| CI 测试数（XML 汇总） | `153` tests / `0` failures / `0` errors / `0` skipped |
| 母版 SHA-256 | `96fc73374a5cb0f4a704631e381d6bc1e4f443c4d4257b67c46c4f0083f53bea` |

CI artifact（`Yujian-Background-Demo-V2.0-debug.apk` + `Yujian-Background-Demo-V2.0-CI-Evidence.zip`）均 `expired=false`，`workflow_run.head_sha=30032b6...`。APK 已从 CI 原样复制到工作区交付文件名，SHA 与 Manifest 一致。

## 本轮做了什么

1. **R06-00**：核验本地/远端 HEAD=`780f3a5` 无新提交；母版 SHA `96fc7337...` 未改；原始真机附件未在本地收到，使用冻结证据摘要并明确记录。
2. **R06-A（C01/C05）**：打破 READY 循环依赖——Host 用 `canRender`（真实条件）而非终态 `ready` 门禁首帧；`FRAMEBUFFERS_READY→FIRST_VALID_FRAME_SUBMITTED→OUTPUT_VERIFIED→RENDERER_READY` 分离；真实 Surface 尺寸（拒绝 1×1）；PixelCopy 输出验证；2s 看门狗；带类型生命周期事件（拒过期 Host/Generation）；V1/V2 安全切换与黑屏保护、显式重试。
3. **R06-B（C02/C03/C07/C08）**：上传完整 `uWaveMeta` vec4、caustics 路径 `uModel`、per-program Uniform 合同（required 缺失阻断）、wireframe 真实几何；修正 Fresnel/TIR `cosI` 符号；气泡改入 Scene FBO 用真实深度遮挡；水体 slab 求交 + 线性深度深度感知上采样 + 独立 texelXY。
4. **R06-C（C04/C05/C06/C09）**：删除 CPU 冒充 GPU 计时，新增诚实 GpuTimer（64 位 reader 守卫，否则 GPU_TIMING_UNAVAILABLE）；Profiler 八阶段分离 + 空样本 null；质量 `min(user,tier)` + Q7 真实 fallback；Seed/Reset 真实所有权（xorshift 相位、气泡重分布、全量 Reset 无 EGL 重建）。
5. **R06-D（C10/C11/C12）**：不可变 `EvidenceRuntimeSnapshot`（深拷贝、单一身份）+ `captureEvidenceAsync` + `exportImmutable`，删除跨线程可变依赖；15 张截图完整状态机 + PNG 校验 + missing.json；G00～G11 独立 Gate；全套失败复现测试。

## 验证矩阵

- `./gradlew :app:testDebugUnitTest`：**153 tests PASS**（原 111 + R06 新增 42）。
- `./gradlew :app:lintDebug`：**0 Error**。
- `./gradlew :app:assembleDebug`：**PASS**。
- CI Exact-head 校验、签名证书、母版 SHA、AGSL/GLSL 静态合同：见 CI run `49428674772`。

## R06-E 补充冻结：V2.0 独立三维背景零静态底图依赖

在 Round06 Exact-head Final 之上追加补充合同，修复「V2 已验证仍让 V1 静态底图参与合成」：

- `StaticBackgroundMode` / `StaticBackgroundParticipation` 模型 + ViewModel `v1HostAllowed` / participation 派生状态。
- Screen 在 V2 拥有屏幕时**卸载** V1 Host（非仅 suspend），并 `GlobalWaterAssetRepository.release()` 释放缓存 Bitmap/AGSL；仅启动保护、兼容降级、母版对比、V1 主 Tab 允许挂载 V1。
- 新增 `STATIC_BACKGROUND_DISABLED` 诊断模式（控制面板 FilterChip）：覆盖所有 V2 状态强制卸载 V1，V2 必须独立绘制水面/水底/水体/焦散/体积光/三维气泡。
- 渲染器 `independentLayerReport()`（仅从真实 `passOrder` 派生六层状态，静态底图从不计入）+ `textureSourceReport()`（解析材质/导数法线/无 LUT/真实深度 render target）。
- Evidence 新增 `static_background_independence.json`、capture manifest 纯三维标记、G12 独立 Gate；11 条失败复现测试。
- 详见 `docs/scene3d/round06/R06_E_STATIC_BACKGROUND_INDEPENDENCE.md`。

## 未决 / 需用户在真机完成

1. **GPU Smoke Test**（任务 §21）：进 Tab03 V2 → 确认 render 被调用、真实宽高、shader link、FBO complete、至少一个三维场景输出、真实 depth、无阻断 GL Error、真实截图。本沙箱无法执行。
2. **C11 完整 15 张截图**：需真机 PixelCopy/GPU readback；本沙箱输出 NOT_CAPTURED。
3. **G10 华为性能**：60FPS/P95≤16.67/P99≤25/Jank≤1%/GPU P95≤5ms/CPU≤2ms/连续10分钟/30次切换——需 CMS-AL20 实测。114ms 仅为资源初始化，不是有效首帧耗时。
4. **G11 用户视觉验收**：清澈青蓝、真实曲面/透视、距离散射、世界焦散、中央安全区干净——需用户确认。
5. **原附件复核**：`Yujian_Background_Demo_V2.0_Evidence_20261215_075219.zip` 与 `327974.jpg` 未在本沙箱收到；如用户希望逐字节复核，请重新上传。

## 冻结成果保留确认

GLES3 Renderer、WaterScene3D/相机、64×64 水面/48×48 水底网格、真实 Depth Texture、独立 Wireframe VAO、vec3 count=1、距离散射积分、Tab01/02/03 V1 对比、111 项原测试、Python/签名/CI/Exact-head 机制、母版字节——全部保留。

未 force push、未改 Main、未新建 Goal、未改其他仓库、未用字符串"关闭"缺陷、未虚报 PASS。
