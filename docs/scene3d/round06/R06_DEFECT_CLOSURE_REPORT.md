# R06 缺陷关闭报告（C01～C12 逐项）

Task: `WATER_WORLD_BACKGROUND_3D_V2_ROUND06_FINAL_CLOSURE` · 分支 `codex/global-water-background-3d-v2`

> 状态口径：CODE_TEST_PASS = JVM 单测/源码合同通过；GPU_RUNTIME = 需真机；以下"关闭"指**已定位源码问题已修复并有可复核证据**，不表示 GPU Runtime 验收通过。

| ID | 原始根因 | 修复文件 / 关键符号 | 生产接线 | 修复 Commit | 回归测试 | GPU 运行证据 | 剩余风险 | 状态 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| C01 | ready 循环依赖：FRAMEBUFFERS_READY 不在 ready 取值内，onDrawFrame 拦截首帧 | `WaterScene3DRenderer.kt` canRender/ReadyStage/看门狗；`WaterBackground3DHost.kt` onDrawFrame 用 canRender、onSurfaceChanged 应用真实尺寸 | 首帧从生产 Host→render 真实调用链恢复 | R06-A `c5be118` | FirstFrameStateMachineTest（10） | PENDING | PixelCopy 真机有效性 | CODE_TEST_PASS / GPU_PENDING |
| C02 | uWaveMeta 未上传→水面塌陷；caustics 路径无 uModel→水底塌陷；location=-1 一律 optional；wireframe 假几何 | `WaterScene3DRenderer.kt` bindWaveField(uWaveMeta vec4)/bindCausticsUniforms(uModel)/UniformContract/drawWireframe；`GLShaderSource.kt` | 7 program 全部 required uniform 绑定校验 | R06-B `49b8bc2` | GeometryDepthOpticsClosureTest（4） | PENDING | 编译后 uModel 是否保留 | CODE_TEST_PASS / GPU_PENDING |
| C03 | Fresnel/TIR cosI 符号错误→正入射近 100% 反射 | `GLShaderSource.kt` SURFACE_OPTICS two `cosI=-dot(N,I)`；CPU `WaterOpticsMath` 已一致 | 水下观察路径统一方向定义 | R06-B `49b8bc2` | 多角度/能量守恒测试 | PENDING | 视觉验证 | CODE_TEST_PASS / GPU_PENDING |
| C04 | CPU 时间冒充 GPU 耗时 | `WaterScene3DRenderer.kt` 删虚假计时；`GpuTimer.kt` 真实 query + 64 位守卫；`WaterFrameProfiler.kt` onRealGpuPass | GPU_TIMING_UNAVAILABLE 诚实输出 | R06-C `5806c04` | RuntimeTruthAndLifecycleTest（3） | UNAVAILABLE | 真机是否有 JNI 64 位 reader | CLOSED_HONEST |
| C05 | Profiler 统计语义混乱、READY 时机错误 | `WaterFrameProfiler.kt` 八阶段分离/空样本 null；`YujianBackgroundLabViewModel.kt` typed 事件拒过期回调 | V2 未绘制显示 INITIALIZING | R06-A/B/C | FirstFrame + RuntimeTruth 测试 | PENDING | 真机刷新率口径 | CODE_TEST_PASS |
| C06 | 关闭自动画质仍覆盖用户值；Q0-Q7 无真实动作 | `WaterScene3DRenderer.kt` effective=min(user,tier)，无样本不降级，Q7 真实 fallback | 用户参数直通 Q0 | R06-C `5806c04` | RuntimeTruth（2） | PENDING | 真机质量手感 | CODE_TEST_PASS |
| C07 | Color-only blit 丢失 scene depth，气泡无遮挡 | `WaterScene3DRenderer.kt` 气泡绘入 Scene FBO 用真实 depth；`R06_RENDER_GRAPH.json` | P03/P03B→P05→P04→P08→P09 | R06-B `49b8bc2` | 深度链源码测试 | PENDING | 真实遮挡视觉 | CODE_TEST_PASS / GPU_PENDING |
| C08 | 波形/光学各用独立表达；tMax 两侧相同；linearZ 非线性；uTexel 仅宽度 | `GLShaderSource.kt` uWaveMeta 统一、水体 slab 求交、线性深度、uTexelSize vec2；`WaterScene3DRenderer.kt` uFloorBaseY | 单一 WaveField 驱动表面/焦散/体积光 | R06-B `49b8bc2` | 水体边界/上采样测试 | PENDING | 光学因果图需 GPU | CODE_TEST_PASS |
| C09 | seedEpoch 只 clock.reset() | `WaterScene3D.kt` reseed/resetToDefaults；`WaterBubble3DSystem.kt` reseed；`WaterScene3DRenderer.kt` applyReseed/applyReset；Host resetEpoch | 固定可复现/随机真实变化 | R06-C `5806c04` | Seed 复现/Reset 测试 | PENDING | 真机视觉复现 | CODE_TEST_PASS |
| C10 | 生产 Evidence 直读可变 scene/renderer/profiler/quality | `EvidenceRuntimeSnapshot.kt` 不可变深拷贝；Host captureEvidenceSnapshot/Async；`EvidenceZipExporterV2.kt` exportImmutable；Screen 改接线，删 sceneSnapshot | UI→GL线程快照→后台IO→ZIP | R06-D（本阶段） | EvidenceCaptureClosureTest + 更新既有 | PENDING | 无 | CLOSED_CODE |
| C11 | 15 张截图接口未接线 | `EvidenceCaptureController.kt` 完整状态机 + 真实 PixelCopy 注入点；exportImmutable 真 PNG/missing.json | 一点击采集链，非 GPU 诚实 NOT_CAPTURED | R06-D（本阶段） | 状态机/PNG 验证测试 | NOT_CAPTURED | 真机 15 张采集 | CLOSED_CODE / GPU_PENDING |
| C12 | 测试体系不能发现本轮错误 | 新增 FirstFrame/GeometryDepth/RuntimeTruth/EvidenceCapture 四组失败复现测试，保留原 111 项 | 153 项全绿 | R06-A~D | 153 tests PASS | PENDING | Instrumentation 需设备 | CLOSED_CODE |

## 关键纪律确认

- 无 force push、无改 Main、无新建 Goal、无改母版字节（SHA 仍 `96fc7337...`）。
- 无"报告字符串关闭缺陷"、无空样本 PASS、无 CPU 冒充 GPU/呈现。
- V2 初始化中间态不报失败；失败有明确原因 + 用户显式重试，无无限自动重试。
