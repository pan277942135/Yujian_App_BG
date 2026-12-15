# R06-B Gate 报告：几何绑定与深度光学（C02/C03/C07/C08）

Gate ID: `R06_B_GEOMETRY_DEPTH_OPTICS_CLOSURE`

## 结论

- **CODE_TEST_PASS**：132 项单元测试通过（原 121 + R06-B 新增 11），lint 0 Error。
- **GPU_RUNTIME_VERIFICATION_PENDING**：真实 GLES uniformlocation/深度遮挡/水底水面可见性需设备验证。

## C02：每个 Program 的完整 Uniform 绑定合同

| 缺陷 | 根因 | 修复 | 文件 |
| --- | --- | --- | --- |
| §07.1 水底 Model | `bindCausticsUniforms` 未上传 uModel；静态 VS 依赖 `uModel*vec4(aPosition,1)` → 水底塌陷为点 | caustics 路径绑定 `uModel=IDENTITY` | `WaterScene3DRenderer.kt` |
| §07.2 uWaveMeta | VS 的 Gerstner 读 `uWaveMeta`，Kotlin 仅上传三个标量 → uWaveMeta=(0,0,0,0)，水面塌陷/时间冻结 | `bindWaveField` 上传完整 `vec4(speed,time,seed,baseY)`，所有调用点传 time | 同上 |
| §07.3 强制验证 | location=-1 一律 optional | `UniformContract`（required/optional）+ `validateUniformContracts()` 在 GL 层逐个 `glGetUniformLocation`，required 缺失 → 阻断 init；保留 vec3 count=1 | 同上 |
| §07.4 Wireframe | 水面/水底统一 uDeform=0、无 uModel | 水面 uDeform=1（真实动态波形）、水底 uDeform=0（真实静态地形）、各自 uModel、独立 wireVao、共用 waveField | 同上 |

详见 `R06_UNIFORM_BINDING_MATRIX.json`。

## C03：Fresnel / TIR 方向一致性

统一方向定义 `V=surface→camera`, `I=-V`, `N` 朝向入射侧 ⇒ `dot(N,I)<=0`, `cosI=-dot(N,I)`。

- FIXED：shader 两处 `cosI=dot(N,I)` → `cosI=-dot(N,I)`（正入射 Fresnel 不再接近 100%）。
- `refractTIR` 采用 `eta*I+(eta*cosI-sqrt(k))*N` 并显式 `k<0` TIR。
- CPU `WaterOpticsMath` 已用 `-(n·i)`，修复后 CPU/GPU 符号一致。
- 测试覆盖：正入射≈2%、30°/40°/临界角附近/60°、法线翻转、R+T=1 能量守恒。临界角≈48.6°。

## C07：完整 Scene Depth 合成链

- FIXED：气泡从默认 framebuffer 改到 **Scene FBO**（携带真实 DEPTH_COMPONENT24）绘制，`GL_DEPTH_TEST=LESS` + `depthMask(false)` → 后方气泡被真实几何遮挡；透明气泡不写深度，不污染体积光深度。
- Render Graph 改为 P03/P03B(几何+深度) → P05(气泡用同深度) → P04(blit color) → P08(体积读深度) → P09(深度感知 additive) → P07。
- 不重绘场景、不引入 Color Proxy、不读当前写 attachment。详见 `R06_RENDER_GRAPH.json`。

## C08：统一波场与光学传递

- §10.1：`VOLUMETRIC_FRAGMENT` 用世界空间光线与水体 slab `[uFloorBaseY, uWaveBaseY]` 求交得到 `tEnter/tExit`，几何命中时 `tMax=min(tExit, rayDistance, 30)`，背景走 slab 出口；离轴透视光线正确。
- §10.2：统一 sigmaA/sigmaS/clarity，单次散射积分 `sigmaS*ingress*phase*lightTrans*viewTrans*stepLen`，uFloorBaseY 真实绑定。
- §10.3：`COMPOSITE_FRAGMENT` 用真实透视线性深度 `(2*n*f)/(f+n-z*(f-n))`，`uTexelSize` 拆为 vec2(x,y)，深度权重用世界单位差。

## 回归测试（GeometryDepthOpticsClosureTest，11 项）

uWaveMeta vec4 实际上传、caustics uModel、per-program 合同阻断、wireframe 真实几何；Fresnel 符号/正入射 2%/多角度一致性/能量守恒；气泡用 Scene FBO 深度；水体 slab 求交与单次散射；线性深度与独立 texel。

## 剩余风险

- 真实 FBO 深度遮挡、GLSL 编译后 uniform location 是否保留（尤其 uModel 在 Gerstner 分支）、uFloorBaseY/uTexelSize 实际效果需 GPU Smoke Test 与光学因果图验证。
- 沙箱判定 `GPU_RUNTIME_VERIFICATION_PENDING`。
