# V2.0 生产迁移接口合同（Yujian_App_Aistudio）

- 本轮**不实施**生产迁移；本文只定义接口，供后续把 Water World 3D 背景接入 `pan277942135/Yujian_App_Aistudio`。
- 迁移原则：三维 Renderer 不依赖 Demo 的 ViewModel/ControlPanel；模块可独立拷贝。

## 1. 可独立迁移模块（scene3d 包）

| 模块 | 接口职责 | 依赖 |
| --- | --- | --- |
| `WaterScene3D` | 场景聚合根：统一坐标/时钟/光源/介质/相机/网格/气泡 | 纯 Kotlin + `geometry`/`mesh` |
| `WaterCamera3D` / `Math3D` | 透视相机、矩阵、投影/反投影、深度重建 | 纯 Kotlin |
| `WaterSceneClock` | 统一时钟（pause/resume/reset/freeze） | 包装 `AmbientWaterClock`（可替换为生产时钟） |
| `WaterOpticalMedium` / `WaterOpticsMath` | Beer-Lambert、Fresnel、Snell/TIR | 纯 Kotlin |
| `mesh/*` | 水面/水底真实网格与统计 | 纯 Kotlin |
| `bubbles/WaterBubble3DSystem` | 世界坐标气泡 | 纯 Kotlin |
| `gl/GLShaderSource` | GLSL ES 3.00 源码常量 | 无资产路径耦合 |
| `gl/WaterGpuResourceManager` | VAO/VBO/IBO/FBO/生命周期 | Android GLES30 |
| `gl/WaterScene3DRenderer` | Pass Graph 执行 | GLES30 + 上述纯 Kotlin 模块 |
| `gl/WaterBackground3DHost` | GLSurfaceView + Compose 宿主 | AndroidView（可替换为生产 SurfaceView） |
| `quality/WaterQualityController` | Q0-Q7 滞回降级 | 纯 Kotlin |
| `telemetry/*` | Profiler / FBO 合同 / Evidence | 纯 Kotlin + 少量 Android |

## 2. 接入接口

```kotlin
// 1) 构造场景（无 ViewModel 依赖）
val scene = WaterScene3D(seed = STABLE_SEED)
// 2) 每帧由生产时钟驱动
scene.updateScene(elapsedSeconds, aspect = width / height)
// 3) 应用生产参数（光学/质量/体积光/气泡）
WaterSceneParams(fovDegrees=55f, clarity=1.0f, ...).applyTo(scene)
// 4) 渲染（绑定生产 EGL Context，专用渲染线程）
renderer.init(width, height)
renderer.render(elapsedSeconds, width, height)
// 5) 生命周期：surfaceCreated/Changed/Destroyed、pause/resume -> renderer.init/resize/release
// 6) READY 判据：EGL 有效 + shader 链接 + mesh 上传 + FBO 完整 + 首帧已呈现（renderer.ready && firstValidFrameDrawn）
```

生产 App 若已有全局 EGL/RenderThread，可复用 `WaterScene3DRenderer`（它只要求调用时 GLES3 Context current），不必使用 `GLSurfaceView` 宿主。

## 3. 资源包

- 母版/CleanPlate/掩码：保持冻结 SHA（`96fc7337...`），仅用于 V1 对比与色彩标定；V2 三维主背景**不贴母版**。
- GLSL：以 Kotlin 常量随代码打包（无 assets 运行时路径依赖）；如需外置，可迁移为 assets 文件并在 `GLShaderSource` 改为读取。
- 新增派生资源（如焦散 LUT/法线纹理）：必须登记来源/用途/生成方式/尺寸/色彩空间/哈希/许可（见 `V2_MASTER_REGION_ANALYSIS.json` 的测量方法与 `assets manifest` 约定）。

## 4. 生命周期与内存预算

- Surface 创建：init 全部 GPU 对象；销毁：releaseAll（对象计数可断言无泄漏）。
- Context Loss：重建时重新 init（幂等，ready 复位）。
- 前后台/Tab 切换：ON_PAUSE 停渲染，ON_RESUME 恢复；后台不绘制。
- 增量资源内存目标 ≤64MiB（水面 64² + 地面 48² 网格 + 全屏/FBO/气泡实例缓冲，详见 `mesh_statistics.json`）。

## 5. UI 合成要求

- 3D 背景作为最底层全屏 Surface；生产 UI 以透明布局叠加，中央 ~60% 安全区域保持干净。
- 亮色 HUD 文本需保证与青蓝背景对比度；全屏预览时隐藏所有 HUD/面板/调试文字。
- 不支持 reduced-motion 需求时关闭 `driftEnabled` 与气泡运动（`WaterSceneClock.pause`）。

## 6. 未迁移项 / 后续
- 真实 GPU 深度纹理采样（当前 scene-depth 用 color FBO 代理）。
- GPU Timer Query 真机落地（当前 `GPU_TIMING_UNAVAILABLE`）。
- 真机性能调参（目标 HUAWEI CMS-AL20 / API36）。
