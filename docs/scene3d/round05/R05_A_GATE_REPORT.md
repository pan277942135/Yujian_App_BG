# R05-A Gate Report — `R05_A_GEOMETRY_AND_GL_CONTRACT`

任务：`WATER_WORLD_BACKGROUND_3D_V2_ROUND05_AUDIT_CLOSURE`
基线：`dc42b49`（R05-00 `997869b`，登记 14 项缺陷）
范围：B01 / B02 / B10（并前置修复 B05/B06/B11 的 shader 层、B04 的合成层、B08/B09 的渲染器接线基础）

## 结论

`CODE_TEST_PASS` / `GPU_RUNTIME_PENDING`

- 全部源码修复完成，编译通过，**67 项单元测试全通过**（原 54 + 新 13），lint 0 errors，assembleDebug 成功。
- 沙箱无 EGL/GPU/模拟器，**无法执行真实 GLES shader 编译、FBO complete、wireframe 30 次切换零 GL 错误的 GPU 验证**。按合同不得标记为真实 G01/GATE PASS，GPU 证据项一律 `GPU_RUNTIME_PENDING`。

## 修复明细

### B01 水面/水底几何分离（P0）
- `GLShaderSource.GERSTNER_GLSL`：删除硬编码基础高度 `4.0`；波场改为 uniform 驱动（`uWaveDir0..3`、`uWaveMeta`、`uWaveBaseY`），基础高度来自 `scene.waveBaseY`（= `surface.baseHeight`）。
- `SURFACE_VERTEX`：`uDeform==1` 走 Gerstner 水面位移 + 解析法线；`uDeform==0` 用 `uModel * aPosition` **保留水底 VBO 中真实地形高度**，法线用 `mat3(uModel)` 变换。新增 `vSurfaceFacing` 区分几何类型。
- `WaterScene3DRenderer`：`commonUniforms()` 不再无条件设 `uDeform=1`；`drawFloor` 设 `uDeform=0`、`drawSurface` optics/neutral 均设 `uDeform=1`；caustics program 在 floor 上显式 `uDeform=0`。
- 测试：`FloorSurfaceGeometrySeparationTest`（4 项）——水底高度时间不变、水面随时间变化、水面/水底始终保持 >1 单位间距、基础高度不再共用硬编码。

### B02 vecN Uniform 数量（P0）
- 新增统一辅助 `u3f`（glUniform3f）/`u3fv`（`glUniform3fv(l, 1, v, 0)`）/`uMat4`，替换全部 `glUniform3fv(loc, 3, array, 0)` 调用，覆盖 `uSigmaA/uSigmaS/uWaterTint/uLightColor/uLightDir/uCameraPos` 及体积光全部 vec3。
- `loc()` 对找不到的 uniform 记录区分信息（optional/optimized-out），`uniformBindingErrors` 汇入诊断快照；shader compile/link 失败不再吞掉（`res.shaderCompileLog` 保留）。
- 验证 GLSL `transmittance(vec3 d)` 签名一致（surface optics + volumetric）。
- 测试：`ShaderUniformBindingContractTest`（5 项）——源码级断言无 `count>1` 的 vecN 上传、关键 uniform 均绑定、transmittance 签名、缺失 uniform 分类、共享波场声明一致。

### B10 Wireframe VAO 状态污染（P1）
- `WaterGpuResourceManager.MeshGpu` 增加独立 `wireVao`；`uploadMesh` 一次生成 2 个 VAO（共享 VBO，各自 element buffer 分别绑定 triangle IBO / edge IBO）。
- `drawWireframe()` 改用 `m.wireVao`，不再在三角形 VAO 上直接绑定 `edgeIbo`；`releaseAll` 同时删除两个 VAO。
- 测试：`WireframeVaoIsolationTest`（4 项）——双 VAO 字段/生成/删除契约、renderer 用 wireVao 且 drawWireframe 无直接 edgeIbo 绑定、30 次切换 CPU 索引不变（真实 GL 错误检测待设备）。

### 前置联动修复（B03/B04/B05/B06/B11/B08/B09 基础）
- B03：新增真实 `DEPTH_COMPONENT24` 可采样深度纹理 FBO（`createDepthTextureFbo`），校验 completeness、NEAREST/clamp、关闭 compare mode；renderer 用 `depthFbo.depthTex` 作为体积光深度输入，移除 colorTex 代理；体积 shader 用 `reconstructWorld(uv, depth)` + `inverseViewProjection` 做世界坐标重建。
- B04：体积光改为单次散射距离积分（`sigmaS*phase*ingress*lightTrans*viewTrans*stepLen`，不再除以步数）；强度只在 composite 乘一次；新增 depth-aware upsample（`COMPOSITE_FRAGMENT` 用全分辨率深度差权重 `exp(-abs(d-dCenter)*40)`）；用 `glBlitFramebuffer` 替代第二次几何绘制。
- B05：统一波场——同一 `uWaveDir0..3/uWaveMeta` 驱动 surface 位移、caustics（`surfaceWaveField` 拉普拉斯聚焦近似）、volumetric ingress；caustics 用真实传播距离 `travelDist` + 介质 T。
- B06：水下观察时法线朝向观察者翻转；Schlick Fresnel 能量守恒 `reflectionWeight+transmissionWeight=1`；TIR 强制 R=1/T=0；区分 water→air（视图，eta=1.333）与 air→water（光入射）；specular 乘透射权重。
- B11：气泡 `instanceData(camera)` 把距离衰减折入 GPU opacity；BUBBLE_FRAGMENT 用 `uLightDir` 投影到 billboard 平面算高光（不再固定点）；保留近大远小。
- B08/B09 基础：renderer 持有 profiler/quality 并在真实渲染阶段采样；profiler 加 `currentPresentP95Ms`；quality `effectiveParams()` 真实驱动 volumetricSteps/detailNormal/bubbleCount；context generation + 分阶段 READY + `diagnosticSnapshot()` 不可变快照 + 资源管理器唯一所有权（`deleteFbo` 注销）。

## 测试汇总

| 项 | 结果 |
| --- | --- |
| 编译 | BUILD SUCCESSFUL |
| 单元测试 | 67/67 通过（原 54 零回归 + 新 13） |
| Android Lint | 0 errors |
| assembleDebug | 成功，SHA-256 `e42fe98c...` |
| GPU shader 编译/FBO/wireframe 30x | `GPU_RUNTIME_PENDING`（无设备） |

## 入口判据诚实声明

- 本阶段满足 `R05_A_GEOMETRY_AND_GL_CONTRACT` 的**源码修复 + CODE_TEST_PASS** 部分。
- 不标记真实 G01 PASS：缺 GPU 环境的 shader 编译、深度纹理采样、wireframe 实测、视差截图均未完成。
- 直接进入 R05-B（合同要求连续执行，不等设备）。
