# R05-C Gate Report — 生产 Renderer 接线与生命周期闭环

- **Gate**: `R05_C_PRODUCTION_WIRING_AND_LIFECYCLE`
- **Defects**: B07 / B08 / B09 / B12
- **Baseline exact-head**: `be740db` (R05-B)
- **Date**: 2026-12-14
- **Result (JVM)**: `CODE_TEST_PASS`
- **Result (GPU runtime)**: `GPU_RUNTIME_PENDING` — 无 Emulator/KVM/GPU，未宣称真实首帧呈现与 GPU 资源生命周期通过

## 1. 修复内容（真实源码）

### B07 — 单一有效 Renderer 与遥测来源
- 新增 `EffectiveRenderer` 状态机枚举（MASTER_STATIC / TAB01_V1_CANVAS / TAB02_V1_AGSL /
  TAB03_V1_AGSL / TAB03_V2_INITIALIZING / TAB03_V2_ACTIVE / TAB03_V2_FALLBACK / RENDERER_ERROR）。
- ViewModel 区分 `selectedRenderer`（用户选择）与 `actualRenderer`（实际运行路径）：选中 Tab03 V2 只进入
  `TAB03_V2_INITIALIZING`，**只有 `onV2Ready(true)`（真实首帧信号）才提升为 `TAB03_V2_ACTIVE`**；失败进入
  `TAB03_V2_FALLBACK` 并记录 `fallbackReason`（含 shader/glError 详情）。
- V1 `WaterBackgroundHost` 新增 `suspended` 开关：V2 拥有屏幕时，V1 帧循环整体停止
  （`if (suspended) return@LaunchedEffect`）、AGSL Shader 更新停止、气泡模拟停止、遥测采样停止；
  仅保留静态 clean plate 作为底图（GLSurfaceView 不透明覆盖）。**杜绝双 Renderer 长期并行**。
- HUD/Evidence 遥测合同：`selected/actual/quality/fallback_reason/renderer_ready` 全部来自当前实际路径。

### B08 — Profiler 与 Q0~Q7 画质策略生产接线
- Renderer 内 `profiler` / `quality` 由真实 GL render 路径拥有并采样：
  `profiler.onUiFrame` / `onCpuUpdate` / `onCpuSubmit` / `onPresentComplete`；
  `quality.evaluate(profiler.currentPresentP95Ms(), budget, ...)` 由真实窗口 P95 驱动。
- `effectiveParams()` 真实改变渲染参数：`qp.volumetricSteps` / `qp.detailNormal` / `qp.bubbleCount`，
  用户请求值（scene 字段）与生效值（qp）分离，避免自动降级与手动参数反复覆盖。
- Host 暴露 `onQuality` 回调，ViewModel `onV2Quality(level)` 记录**渲染器实际上报**的档位，不从 UI 推断。

### B09 — GPU 生命周期、线程所有权与 Context Generation
- `releaseResources()` 改为 `queueEvent { renderer3d.release() }`，禁止 UI 线程直接 GL 删除；
  Surface 销毁时若事件未执行，靠下一次 `onSurfaceCreated` 的 `contextGeneration++` 全量重建兜底。
- Renderer `init()` 每次 context 创建都 `contextGeneration++` + `res.releaseAll()` + `locCache.clear()` +
  分阶段 READY 复位；不使用 `if (ready) return` 跳过新 context 初始化。
- 分阶段 READY：`NONE → CONTEXT → SHADERS → GEOMETRY → FRAMEBUFFERS → FIRST_VALID_FRAME_SUBMITTED →
  FIRST_FRAME_PRESENTED → RENDERER_READY`；`markPresented()` 区分「CPU 提交完成」与「首帧呈现」，
  不把二者等同。
- UI 侧提供不可变 `HostSnapshot`（sceneConfig/opticalConfig/camera 矩阵/diagnostic），`captureSnapshot()`
  在 GL 线程生成；旧的 `sceneSnapshot()` 标为 `@Deprecated` 过渡访问器，R05-D(B13) 用不可变快照彻底替换。

### B12 — 控制台与 Seed / Reset 合同
- Tab03 默认 `Tab03Version.V2`（正式路径优先），V1 保留为显式对比选项；GLES3 失败进入可见的
  `FALLBACK` 并记录原因，不永久默认 V1。
- Seed：`toggleSeedMode()` 递增 `v2SeedEpoch`，经 Host 传 GL 线程，在 `onDrawFrame` 中真实触发
  `scene3d.clock.reset()` 重播种。**不是只切 UI mode**。
- Reset：`resetActiveTab()` 统一重置场景时钟（resetEpoch）、相机调试、波形/光学/气泡参数、
  调试模式、用户参数、质量档位、renderer 状态、seedEpoch，恢复冻结的 V2 高保真默认配置。

## 2. 验证证据

| 项 | 结果 |
| --- | --- |
| Kotlin 编译 | PASS（仅过渡方法 deprecated 警告） |
| 单元测试 | **102 项 PASS / 0 failure / 0 error**（54 原有 + R05-A 13 + R05-B 22 + R05-C 13） |
| lintDebug | PASS，0 Error |
| assembleDebug | PASS，APK SHA256 `a3a6d2a8...860197` |
| 既有测试回归 | Tab03 默认 V2 使 `bubbles_switch` 落入滚动区，测试改为显式切 V1 走共有控件链（保留 V1 对比路径，未弱化断言） |

## 3. 未完成 / 待 GPU 运行时验证（诚实标注）

- **B09 GPU 资源生命周期**：Tab/V1V2 切换 30 次、前后台、Surface/EGL Context 重建、连续 FBO 档位变化 —
  需真实设备/模拟器，JVM 无法证明。
- **B09 首帧呈现证据**：`FIRST_FRAME_PRESENTED` 只能由真实 GLES 呈现证明，JVM 仅验证状态机代码路径。
- **B07 单一 Renderer 的运行时并行性**：源码级证明 V1 suspended，运行时无双绘制需 GPU trace。
- **B12 Seed 确定性画面一致性**：CPU 状态可验证，GPU 波形/粒子复现需设备抓图对比。
- **B08 GPU Timer Query**：`detectGpuTiming()` 已接入，真实 Query 异步回收需设备 API 支持验证。

以上统一记为 `GPU_RUNTIME_PENDING`，由用户在华为 CMS-AL20 物理设备完成验收。

## 4. Gate 判定

```
R05_C_PRODUCTION_WIRING_AND_LIFECYCLE = CODE_TEST_PASS + GPU_RUNTIME_PENDING
```

B07/B08/B09/B12 源码修复与针对性 JVM 测试完成；不宣布真实 GPU 生命周期闭环通过。
