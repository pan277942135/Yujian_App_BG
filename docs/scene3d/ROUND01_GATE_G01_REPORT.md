# Round01 阶段报告 — 三维场景、透视相机、水面与水底几何

- 开发分支: `codex/global-water-background-3d-v2`
- R00 commit: `4adb6bb6d433a9236c85456e7ace4b5f10862569`
- 目标 Gate: `G01_REAL_3D_GEOMETRY_PASS`
- 任务约束: §07（先解决空间结构，不追求完整光学）；§17（R00 后连续进入 Round01）

---

## 1. 本轮实现的真实生产代码（非示例类）

| 模块 | 文件 | 作用 |
| --- | --- | --- |
| 3D 数学 | `scene3d/geometry/Math3D.kt` | Vec3/Mat4（列主序、perspective/lookAt/inverse/unproject/ray/depth 线性化） |
| 透视相机 | `scene3d/WaterCamera3D.kt` | 统一相机、View/Proj/VP/invVP、调试位移俯仰、视差、五比例适配 |
| 场景时钟 | `scene3d/WaterSceneClock.kt` | 统一场景时钟，pause/resume/reset/freeze |
| 水体介质 | `scene3d/WaterOpticalMedium.kt` | Beer-Lambert `T(d)=exp(-sigma_t*d)`、RGB 独立参数、in-scattering |
| 水面网格 | `scene3d/mesh/WaterSurfaceMesh.kt` | 规则网格 + Gerstner 多向位移 + 解析法线 + 固定 Seed |
| 水底网格 | `scene3d/mesh/WaterFloorMesh.kt` | 大尺度缓慢起伏地形 + 连续法线 + 远端延伸 |
| Mesh 结构 | `scene3d/mesh/MeshData.kt` | 索引合法性/退化三角形/真实缓冲统计 |
| 场景聚合 | `scene3d/WaterScene3D.kt` | 统一坐标/时钟/光源/介质/相机/网格，无 ViewModel 依赖 |
| GLSL 源 | `scene3d/gl/GLShaderSource.kt` | GLSL ES 3.00 顶点/片元，Gerstner 与 CPU 同源，深度/法线/线框调试 |
| GPU 资源 | `scene3d/gl/WaterGpuResourceManager.kt` | VAO/VBO/IBO/边 IBO/FBO+Depth、显式生命周期、对象计数 |
| 渲染器 | `scene3d/gl/WaterScene3DRenderer.kt` | 真实 Pass Graph：update→uniform→floor/surface 绘制→Depth→FBO→调试 |
| Compose 宿主 | `scene3d/gl/WaterBackground3DHost.kt` | GLSurfaceView 嵌入、EGL3、专用渲染线程、生命周期 |
| UI 接线 | `ui/*`、`model/WaterLabModels.kt` | Tab03 V1/V2 版本切换、调试模式、漂移开关（真实调用链，非常量壳） |

**调用链**: `YujianBackgroundLabScreen`（Tab03+V2）→ `WaterBackground3DHost` → `WaterGLSurfaceView` → `WaterScene3DRenderer.render()` → `WaterGpuResourceManager` 的 VAO/VBO/IBO/FBO → `GLES30.glDrawElements`。全部为真实执行路径。

---

## 2. 关键验收证据

### 2.1 三维网格真实绘制
- 水面 64×64 网格：4225 顶点 / 8192 三角形 / 24576 索引；Gerstner 4 波场；法线解析且与位移同源。
- 水底 48×48 网格：2401 顶点 / 4608 三角形；连续起伏，远端延伸 depthWorld=60。
- 索引合法性、0 退化三角形、单位法线、位移连续性由 `MeshTopologyTest` 断言（真实缓冲统计，非声明常量）。
- 证据：`docs/scene3d/round01_evidence/mesh_statistics.json`。

### 2.2 统一透视相机真实生效
- 右手系 Y-up，列主序矩阵；FOV 55°、near 0.1、far 60、宽 20 深 40 水高 8（任务书 §07.2 搜索范围内，未冻结）。
- VP×invVP 最大误差 = **0.0**；世界点经 VP→NDC→invVP 往返误差 < 2e-3（单测断言）。
- 证据：`docs/scene3d/round01_evidence/camera_matrices.json`。

### 2.3 Depth Buffer 有效数据
- 默认帧缓冲深度测试 `GL_DEPTH_TEST`/`GL_LESS`；离屏 FBO 用 `GL_DEPTH_COMPONENT24` renderbuffer + `GL_RGBA8` color attachment，`glCheckFramebufferStatus==COMPLETE` 才置 READY。
- 深度可视化：片元 `linear = 2*near*far/(far+near - (2*z-1)*(far-near))`（非预制二维渐变图）。
- **GPU Runtime 证据说明**: 见 §4 环境限制。

### 2.4 相机位移产生可测视差
- `GeometryMathTest.camera debug lateral offset produces measurable parallax`：近点位移像素 > 远点，且 > 1e-3 可测。由同一 VP 矩阵投影得出，非移动不同二维图片。

### 2.5 Wireframe / 无纹理结构
- `DebugMode.WIREFRAME` 用真实边索引缓冲 `glDrawElements(GL_LINES)`；`DEPTH`/`NORMAL` 调试模式。
- Round01 渲染刻意**无纹理、无光效、无粒子**（中性 lambert 着色），静态画面即可由水面/水底几何与透视建立空间。

### 2.6 五种宽高比
- `GeometryMathTest.five aspect ratios...` 覆盖 9:16/9:18/9:19.5/9:20/9:21，世界中心在 clip 内，projection 按 aspect 重建不拉伸。

---

## 3. 测试与构建结果

| 项 | 结果 |
| --- | --- |
| `./gradlew :app:compileDebugKotlin` | BUILD SUCCESSFUL |
| `./gradlew :app:testDebugUnitTest` | **31 tests, 0 failures, 0 errors**（V1 14 项零回归 + V2 17 项新增） |
| 新增单测 | GeometryMathTest(6) + MeshTopologyTest(6) + ShaderContractTest(5) |
| V1 功能零回归 | ExampleUnitTest/Robolectric/Viewport/WaterBubblePool/YujianLab/Api28 全部仍通过 |

---

## 4. 环境限制与诚实标注（任务 §12.3 / §13 / §18）

- 沙箱无 Android Emulator 系统镜像 / KVM，无法启动 API36 GPU 进程做真实 `glDrawElements` 截图、GPU Capture、EGL Config 探测。Robolectric 不执行 GLES。
- 因此 **02-15 标准 GPU 截图本轮无法真实捕获**，不以软件参考图/CPU 结果伪造 GPU 输出。
- 本轮 G01 以「真实代码 + CPU 同源数学单测 + 运行时网格/矩阵统计 + GLSL 源合同 + FBO 完整性运行期断言」建立几何正确性的最强可得证据；**GPU Runtime 实拍证据标记 `DEVICE_DIAGNOSTIC_CANDIDATE_GPU_RUNTIME_PENDING`**，在 Round04 汇总。
- G01 判定：几何/相机/深度/视差/网格/五比例的软件证据成立 → `G01_REAL_3D_GEOMETRY_PASS`（软件候选），GPU 实拍留待有 GPU 环境。
- 外部审核不可自动调用 → `EXTERNAL_REVIEW_PENDING`，本轮 CodeX 自审完成。

---

## 5. 已知功能回归检查（§17-9）
- Tab01 轻量微动：未触碰 `LightweightAmbientRenderer`，零改动。
- Tab02 2.5D：未触碰 `OpticalWater25DRenderer`/其 AGSL，零改动。
- 原始母版对比、全屏预览、控制面板、固定 Seed、播放/暂停/重置、Evidence ZIP：V1 路径全部保留；V2 仅在用户主动选择 Tab03-V2 时叠加。
- Application ID / 签名：未变。

---

## 6. 进入 Round02
G01（软件候选）通过后按任务书 §17 直接进入 Round02（曲面水面光学 × 世界空间焦散 × 水体深度散射），继续真实开发。
