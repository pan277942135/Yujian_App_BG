# R00 — V1.0 架构根因确认与 V2.0 处置合同

- Goal ID: `YUJIAN_GLOBAL_WATER_BACKGROUND_3D_V2_0_GOAL_V1_0`
- 仓库: `pan277942135/Yujian_App_BG`
- 基线 HEAD: `aebf881f4f43d03093f3f3d250617bd17576fb2c`（远端 `origin/main` 确认未前进）
- 开发分支: `codex/global-water-background-3d-v2`
- 目标版本: V2.0.0 / Application ID `com.aistudio.yujianwaterlab.bgdemo`
- 状态: `R00_COMPLETE`

---

## 0. 启动核验（任务 00）

| 项 | 结果 |
| --- | --- |
| 远端实际 HEAD | `git ls-remote --heads origin` → `main=aebf881f4f43d03093f3f3d250617bd17576fb2c`，与已审计 SHA 一致，无前进 |
| 仓库治理合同 | `.github/workflows/background-demo-ci.yml` 存在；`metadata.json` 存在；无自定义控制面目录，未清空/重建任何治理结构 |
| 工作树状态 | 仅两个未跟踪本地环境辅助文件（`DEV_ENV.md`、`dev-build.sh`，上一轮搭建环境产生），不进入生产提交 |
| 历史任务状态 | V1.0 handover: `CODE_IMPLEMENTATION_COMPLETE / UNIT_TEST_PASS(14/14) / DEVICE_NOT_RUN`；远端另有历史分支 `codex/global-water-background-demo-v1` = `712c81a...`，本轮不改动 |
| 开发基线选择 | 基于 `main@aebf881` 建立 `codex/global-water-background-3d-v2`，未回退到任何历史基线 |

---

## 1. 母版与资产身份（G00）

对冻结母版做字节级 + Manifest 一致性核验（`tools/master_region_analysis.py` 复用同一 SHA 断言）：

| 属性 | 期望 | 实测 | 结论 |
| --- | --- | --- | --- |
| 尺寸 | 934×1685 | 934×1685 | PASS |
| 字节 | 1,454,654 | 1,454,654 | PASS |
| SHA-256 | `96fc7337...53bea` | `96fc7337...53bea` | PASS |
| Manifest 派生资产 | 6 项 sha256 | 全部逐项匹配 | PASS |

母版字节只读，未修改。区域量化结果见 `docs/scene3d/V2_MASTER_REGION_ANALYSIS.json`（真实图像统计，非手写）。

---

## 2. V1.0 源码逐文件走查与八项根因确认

源码根 `app/src/main/java/com/yujian/ai/backgrounddemo/`。以下结论均来自逐行代码走查，引用文件:行号。

### 2.1 已知八项根因 — 代码级证据

| # | 任务书根因 | 代码证据 | 判定 |
| --- | --- | --- | --- |
| 1 | 主画面依赖二维 Bitmap 与三段切片 | `ui/WaterBackgroundHost.kt:371-415` 单层 `Canvas` + `WaterBitmapBlitter.drawWaterBitmap`；`renderer/WaterRenderer.kt:48-101` 用 `srcRectTop/Mid/Bot` 三段 `drawBitmap`；`geometry/GlobalWaterViewportTransform.kt:14-64` 为 y=500/1150 三段映射 | **确认** |
| 2 | Tab03 仍用 DrawScope/RenderEffect 二维接口 | `renderer/AdvancedRealtimeOpticsRenderer.kt:7-9` import `RenderEffect/DrawScope`；`:42-65 buildRenderEffect`；`:67-123 drawOverlay` 全为 `drawCircle`；宿主 `:373/418` 两层 Compose `Canvas` | **确认** |
| 3 | 折射基于屏幕坐标与二维 UV 扰动 | `renderer/GlobalWaterAgslProgram.kt:55-76` 全部 uniform 为 `surfaceSize/maskSize/cropOffset/useThreeSlice/band*` 屏幕空间量；shader `global_water_tab03.agsl` 以 `fragCoord/surfaceSize` 取归一化 UV | **确认** |
| 4 | 水底焦散缺真实三维接收几何 | 全文无 depth buffer / FBO / mesh；焦散为 `causticsMask` 采样叠加（`GlobalWaterAgslProgram.kt:73-74,130-133`），无世界坐标接收面 | **确认** |
| 5 | 体积光依赖归一化坐标二维 Mask | `sunlightExposureAt(normX,normY)`（`GlobalWaterViewportTransform.kt:78-87`）用归一化 X/Y 计算；`sunlightMask` 234×421 AGSL 输入，无空间传播距离积分 | **确认** |
| 6 | 气泡深度未进入统一三维相机投影 | `physics/WaterBubblePool.kt:12-39` 气泡字段 `normalizedX/normalizedY/depth(0..1)`；`:91-92` 用 `viewport.normalizedMasterToViewport` 得屏幕像素；`AdvancedRealtimeOpticsRenderer.kt:91,94` 再转屏幕半径。无任何世界坐标/相机矩阵 | **确认** |
| 7 | resolutionScale 无低分辨率 Render Target 合同 | `GlobalWaterAgslProgram.kt:38-41,82` 仅 `shader.setFloatUniform("resolutionScale", ...)`；AGSL 内量化采样坐标；无 FBO 尺寸变化、无 attachment、无显存记录 | **确认** |
| 8 | Frame callback 统计冒充 GPU Pass / 呈现帧证据 | `telemetry/WaterLabTelemetry.kt:124-223` 仅用 `withFrameNanos` 帧间隔；`:143` `dtMs.coerceIn(0.5f,250f)` **截断原始长帧**；无 GPU Pass / CPU 提交 / EGL Swap 分项；`:65 graphics_memory_kb=NULL` | **确认** |

**全项目检索佐证**: `grep -rnE 'GLES20|GLES30|GLSurfaceView|EGL|glFinish|drawElements|VertexBuffer'` 在 `app/src/main/java` 命中 **0** 处。V1.0 无任何真实 GPU 管线。

### 2.2 逐文件审计结论

| 文件 | 行数 | 结论 | V2 处置 |
| --- | --- | --- | --- |
| `ui/WaterBackgroundHost.kt` | 435 | 双层 Canvas 宿主 + 三段 Bitmap + withFrameNanos 循环；生命周期仅 clock.pause/resume | **隔离为 V1 legacy host**；Tab01/02 继续消费，Tab03 V2 走新 3D host |
| `ui/YujianBackgroundLabScreen.kt` | 335 | 三 Tab 切换/母版对比/HUD 折叠/Evidence 分享 | **复用**：UI 外壳、testTag、Evidence 分享链路保持 |
| `ui/YujianBackgroundLabViewModel.kt` | 111 | Tab/参数/Seed/对比/诊断状态 | **复用并扩展**：新增 V2 调试参数（相机/水面/介质/体积光/debug 模式），不破坏原字段 |
| `ui/LabControlSheet.kt` | 424 | 参数与诊断面板、所有 testTag | **复用并扩展**：Tab03 增版本对比与高级 3D 调试面板；保留全部现有 testTag（回归测试依赖） |
| `renderer/WaterRenderer.kt` | 102 | V1 渲染抽象 + Bitmap blitter | **保留为 V1 降级接口**；V2 不实现此接口，独立 3D 管线 |
| `renderer/AdvancedRealtimeOpticsRenderer.kt` | 124 | Tab03 V1 AGSL + Canvas 气泡 | **保留为 V1.0 兼容降级路径**（Q7），并在版本对比中作为 V1 参照 |
| `renderer/GlobalWaterAgslProgram.kt` | 151 | RuntimeShader 宿主 | **冻结**：仅 Tab02 继续用；Tab03 V1 降级用 |
| `renderer/LightweightAmbientRenderer.kt` | 90 | Tab01 零 AGSL | **完整保留，零改动** |
| `renderer/OpticalWater25DRenderer.kt` | 178 | Tab02 AGSL + Canvas 回退 | **完整保留，冻结视觉** |
| `geometry/GlobalWaterViewportTransform.kt` | 146 | 三段 9-slice 屏幕映射 + 光源归一化 | **保留**：仅服务 Tab01/02 与母版对比；V2 用独立 `WaterCamera3D` |
| `assets/GlobalWaterAssetRepository.kt` | 172 | 进程级缓存、SHA 校验、sampleSize | **复用**：母版/掩码仍校验；V2 追加 GLES 纹理上传封装 |
| `assets/GlobalWaterSceneManifest.kt` | 56 | Manifest 解析 + 常量 | **复用**：身份常量不动 |
| `physics/WaterBubblePool.kt` | 226 | 二维归一化气泡池 + 固定 Seed | **保留二维池供 V1**；V2 新建世界坐标气泡系统，沿用同一固定 Seed 语义 |
| `clock/AmbientWaterClock.kt` | 44 | 单调时钟、pause/resume/reset | **复用为统一场景时钟** `WaterSceneClock` 的基础 |
| `model/WaterLabModels.kt` | 152 | Tab/路径/降级/参数/Snapshot | **扩展**：新增 V2 参数与 render path，不改既有枚举 ordinal（测试依赖） |
| `telemetry/WaterLabTelemetry.kt` | 257 | 帧统计、PSS/温度、错误日志 | **重构**：拆分 UI Frame / CPU / GPU / Present 分项，保留原始长帧 Evidence |
| `telemetry/PerformanceDegradationPolicy.kt` | 80 | 7 级降级 + 滞回 | **扩展为 Q0-Q7**：Q0-Q6 保持真实三维，Q7 才回 V1 |
| `telemetry/EvidenceZipExporter.kt` | 199 | 8 条目 Evidence ZIP | **升级为 V2.0 目录结构**，保持 V1 8 条目兼容防回归 |
| shader `global_water_tab03.agsl` | 267 | 二维 AGSL 光学 | **冻结为 V1 视觉参照**；V2 用 GLSL ES 3.00 shaders |

---

## 3. V2.0 架构决策（模块建议采纳情况）

采纳任务书 05.3 建议命名，并落到真实调用链（无空壳类）：

```
scene3d/
  WaterScene3D.kt            场景聚合根：统一坐标/时钟/光源/介质/相机/网格/气泡
  WaterCamera3D.kt           XYZ 世界、透视相机、View/Proj/ViewProj、unproject、深度重建
  WaterSceneClock.kt         统一场景时钟（包装 AmbientWaterClock）
  WaterOpticalMedium.kt      RGB 独立 sigma_a/sigma_s，Beer-Lambert T(d)=exp(-sigma_t*d)
  mesh/WaterSurfaceMesh.kt   32/64/128 规则网格 + 索引拓扑 + Gerstner 位移 + 连续法线（CPU 可测）
  mesh/WaterFloorMesh.kt     大尺度起伏地形 + 连续法线 + 远端消融
  geometry/Math3D.kt         Vec3/Mat4 纯 Kotlin（可单测：投影/反投影/深度重建）
  gl/GLES3Host.kt            GLSurfaceView.Renderer 适配：EGL 上下文、独立 GPU 线程、生命周期
  gl/WaterGpuResourceManager.kt  Program/VBO/IBO/VAO/FBO/Depth 显式创建与释放
  gl/WaterScene3DRenderer.kt  真实 Pass Graph：几何→Depth→水面光学→焦散→介质→体积光(FBO)→气泡→合成
  gl/GLShaderSource.kt       GLSL ES 3.00 顶点/片元源码（真实字符串，编译链接）
  bubbles/WaterBubble3D.kt    worldPosition/worldVelocity/worldRadius/age/lifetime/seed/optical
  telemetry/WaterFrameProfiler.kt UI frame / CPU update / CPU submit / GPU Pass / present 分项 + GPU timer query 异步回收
  quality/WaterQualityController.kt Q0-Q7 滞回降级
```

**宿主选型**: `GLSurfaceView`（通过 Compose `AndroidView` 嵌入）。理由——(1) 自带 EGL Context 管理与专用渲染线程，满足独立 GPU 线程；(2) `setRenderMode` 支持连续/按需帧同步；(3) `surfaceCreated/Destroyed` + `onPause/Resume` 生命周期完备，便于 Context Loss 处理；(4) 作为背景层置于 Compose 树最底、UI 用 `graphicsLayer`/Box 叠层，合成兼容性好；(5) 无第三方游戏引擎依赖；(6) 渲染核心不依赖 ViewModel，可独立迁移到 Yujian_App_Aistudio。内存开销主要是 FBO/网格，纳入 64MiB 预算。

**坐标系**: 右手系，Y 向上，水面 y≈+4，水底 y≈-4，相机位于水体内部 y≈-1 朝 +Z 略俯仰；场景宽 ~20、纵深 ~40、水体高 ~8；FOV 55°、near 0.1、far 60（R01 起始搜索值，非冻结常量）。水面/水底/气泡/焦散/体积光全部消费同一 `WaterScene3D` 时钟、光源、介质参数与固定 Seed。

---

## 4. 复用 / 隔离 / 重构 / 降级 — 四分类总表

- **复用（零回归）**: Tab01 `LightweightAmbientRenderer`、Tab02 `OpticalWater25DRenderer` + 其 AGSL shader、三段切片几何、母版/Clean Plate/掩码资产与 SHA 校验、UI 三 Tab 外壳与全部 testTag、Evidence 8 条目兼容层、固定 Seed 语义、Application ID 与 debug 签名。
- **隔离（不删除，供 V1 与对比）**: `AdvancedRealtimeOpticsRenderer`、`GlobalWaterAgslProgram`(tab03)、`global_water_tab03.agsl`、`WaterBackgroundHost` V1 渲染循环、`WaterBubblePool` 二维池。
- **重构**: `WaterLabTelemetry`（分项计时）、`PerformanceDegradationPolicy`（Q0-Q7）、`EvidenceZipExporter`（V2 目录结构）、`WaterLabModels`（V2 参数/路径）、`YujianBackgroundLabViewModel`/`LabControlSheet`（V2 高级面板）。
- **新增（真实三维）**: `scene3d/` 全部模块 + GLSL ES 3.00 shaders + GLES3 host。
- **降级路径**: Q7 = V1.0 AGSL/Canvas 路径或静态母版；API24-32 无 GLES3 时走 V1 安全路径（不崩溃）；Q0-Q6 始终保持真实三维。

---

## 5. 签名与安装兼容

- Application ID 不变: `com.aistudio.yujianwaterlab.bgdemo`；版本 V2.0.0 / versionCode 2。
- debug 构建签名沿用 `debug.keystore`（alias `androiddebugkey` / store&key password `android`）。V1 handover APK 为 debug 签名；V2 debug APK 使用同一仓库 debug keystore，**签名证书一致，可从 V1 debug 直接覆盖安装**。release 签名仍依赖外部 `KEYSTORE_PATH`，本轮不交付 release。该结论在 Round04 用 `apksigner verify --print-certs` 实测复核。

---

## 6. 未完成 / 环境限制（如实登记）

- 沙箱无 Android Emulator 系统镜像与 KVM，无法做真实 GPU Runtime / GPU Capture；Robolectric 仅验证架构与单测。标记 `GPU_TIMING_UNAVAILABLE` 与 `DEVICE_DIAGNOSTIC_CANDIDATE_GPU_RUNTIME_PENDING`，在 G04 处以替代验证（shader 静态合同 + GLSL 编译契约 + 纯 Kotlin 数学单测）说明，绝不伪造 GPU 截图。
- 华为 CMS-AL20 / API36 真机 G10/G11 由用户最终验收，本轮不冒充。
- 外部 ChatGPT 审核不可自动调用 → `EXTERNAL_REVIEW_PENDING`，本轮执行 CodeX 自审。

---

## 7. 进入 Round01

R00 完成后按任务书 17 直接进入 Round01（三维场景、透视相机、水面与水底几何），不等待再次授权。
