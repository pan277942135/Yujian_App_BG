# R05-B Gate Report — `R05_B_DEPTH_OPTICS_CAUSALITY`

范围：B03 / B04 / B05 / B06 / B11
结论：`CODE_TEST_PASS` / `GPU_RUNTIME_PENDING`

## 修复与验证

### B03 真实 Scene Depth Texture
- `WaterGpuResourceManager.createDepthTextureFbo()`（R05-A 已建）分配 `DEPTH_COMPONENT24` 纹理、关闭 compare mode、校验 FBO complete；renderer 用 `depthFbo.depthTex`（真实深度）作为体积光输入，彻底移除 colorTex 代理。
- `VOLUMETRIC_FRAGMENT` 用 `reconstructWorld(uv, depth)` + `uInvViewProj` 做世界坐标重建，rayDistance = |world - camera|；背景像素用有限水体积分边界（30 单位），不再盲目用远平面。
- 纯 Kotlin `WaterOpticalCausality.reconstructWorldPosition/rayDistance` 复刻同一数学。
- 测试 `SceneDepthAndRayIntervalTest`（5 项）：FBO 契约（源码）、world 往返、同色不同深度给不同距离、距离随深度单调、近几何限制积分。

### B04 体积光积分与深度感知合成
- `integrateScattering`：单次散射 `Σ lightColor*ingress*phase*lightTrans*viewTrans*sigmaS*stepLen`，**stepLen 真正参与**、scatter coefficient 参与、确定性中心采样（无逐帧抖动闪烁）、强度只在 composite 乘一次。
- `COMPOSITE_FRAGMENT` 实现真实 depth-aware upsample（全分辨率场景深度差权重 `exp(-abs(d-dCenter)*40)` + 4 邻域），非普通采样。
- `glBlitFramebuffer` 替代第二次几何绘制（消除重复几何开销）。
- 测试 `OpticalCausalityTest`（11 项）：4/8/16 步收敛、零强度/零散射系数为 0、距离增长、无 NaN/Inf、能量守恒等。

### B05 统一波场因果
- 一套 `uWaveDir0..3/uWaveMeta` 同时驱动 Gerstner 位移、水面法线、caustics（`surfaceWaveField` 拉普拉斯聚焦）、volumetric ingress；caustics 用真实传播距离 `travelDist` + 介质 T，非独立 noise。
- 测试：`WaveField` 决定性、波参数改变引起场变化、Beer-Lambert 红吸收最多。

### B06 Fresnel/Snell/TIR
- 水下法线朝向观察者翻转；能量守恒 `R+T=1`；TIR 强制 R=1/T=0；real IOR 临界角；区分水→气（视图）与气→水（光入射）；specular 乘透射权重。
- 测试：`underwaterInterface` 全角度 R+T=1、临界角上下 TIR 判定、与 WaterOpticsMath F0 一致。

### B11 三维气泡材质
- `instanceData(camera)` 把距离衰减折入 GPU opacity；BUBBLE_FRAGMENT 用 `uLightDir` 投影 billboard 平面算高光（去掉固定光斑）；深度测试开启，中央安全区按世界坐标偏移保护。
- 测试 `BubbleCausalityTest`（6 项）：shader 光耦合、距离衰减、固定种子决定性、边缘分布、水体内不穿透。

## 测试汇总

| 项 | 结果 |
| --- | --- |
| 单元测试 | 89/89 通过（54 基线 + 13 R05-A + 22 R05-B） |
| 编译 | BUILD SUCCESSFUL |
| GPU shader 编译/FBO 采样/深度上采样/波形因果 GPU 截图 | `GPU_RUNTIME_PENDING`（无设备） |

## 诚实声明
- 满足 R05-B 的**源码修复 + CODE_TEST_PASS** 部分。
- 不标记真实 G02 PASS：真实 GPU 渲染证据缺失；合同要求"关闭气泡/体积光后水面水底仍有空间感"的真机主观验证属 G10/G11。
- 直接进入 R05-C。
