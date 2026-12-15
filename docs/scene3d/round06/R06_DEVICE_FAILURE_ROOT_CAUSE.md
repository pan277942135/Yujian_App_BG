# R06 真机首帧阻断根因确认（冻结证据基线）

## 证据来源与限制

本分析基于任务 §01 提供的华为真机冻结证据摘要。原始附件
`Yujian_Background_Demo_V2.0_Evidence_20261215_075219.zip` 与截图 `327974.jpg`
**未在本沙箱收到**，未对原始字节做本地重新核验。冻结摘要中的关键实测字段逐项采信。

## 实测状态链

| 环节 | 实测值 | 判定 |
| --- | --- | --- |
| 设备 / GPU | HUAWEI CMS-AL20 / Maleoon 935 | GLES3 能力**已确认**，无需重查 |
| GLES / GLSL | OpenGL ES 3.2 / ES 3.20 | 支持 GLES3 全部所需特性 |
| Source SHA | 780f3a5ecbd... | 与 R05 Exact-head 基线一致 |
| Context Generation | 2 | EGL 已成功创建（至少一次重建） |
| Shader Program | 7 | 与代码 `init()` 中编译的 7 个 program 一一对应 |
| 水面顶点 | 4225 | 64×64 网格 = 65×65 = 4225 ✓ |
| 水底顶点 | 2401 | 48×48 网格 = 49×49 = 2401 ✓ |
| Scene FBO | 1280×2832 | **真实尺寸**，非 1×1 |
| Scene Depth | DEPTH_COMPONENT24 | 真实深度纹理附件 |
| FBO 状态 | Complete | 帧缓冲完整 |
| 资源初始化 | 114ms | 仅资源初始化，**不是有效首帧** |
| Ready Stage | FRAMEBUFFERS_READY | 关键：卡在此阶段 |
| Executed Passes | `[]` | **首帧 render 从未进入** |
| First Valid Frame | false | 首帧未提交 |
| V2 性能样本 | 0 | Profiler 无真实样本 |
| 标准截图 | 0/15 | 无 GPU 输出捕获 |
| UI | 背景全黑，一直初始化中 | 用户可见故障 |

## 唯一根因：READY 循环依赖（C01）

生产代码调用链（`780f3a5` 冻结源）：

```
WaterBackground3DHost.glRenderer.onSurfaceCreated()
    → renderer3d.init(w,h)  → readyStage = FRAMEBUFFERS_READY
    → onReady(renderer3d.ready=?, detail)   // C05: 中间态被当作失败上报

WaterBackground3DHost.glRenderer.onDrawFrame()
    → if (!renderer3d.ready) return          // ← 循环依赖入口
    → renderer3d.render(...)                  // 永远到不了

WaterScene3DRenderer.ready:
    ready = (readyStage == RENDERER_READY)
         || (readyStage == FIRST_FRAME_PRESENTED)
         || (readyStage == FIRST_VALID_FRAME_SUBMITTED)

WaterScene3DRenderer.render():
    只有进入 render() 后才会置 readyStage = FIRST_VALID_FRAME_SUBMITTED
```

**死锁闭环**：`ready` 需要 `FIRST_VALID_FRAME_SUBMITTED`；而 `FIRST_VALID_FRAME_SUBMITTED`
只有在 `render()` 执行后才置位；而 `render()` 又被 `if (!ready) return` 拦截。
`init()` 结束后 `readyStage` 停在 `FRAMEBUFFERS_READY`，该值**不在** `ready` 的三个取值内。
因此每帧 `onDrawFrame` 都在第一行返回，`executed_passes=[]`，首帧永不发生，
V2 保持 `INITIALIZING`，屏幕无有效 GL 输出 → 全黑。

这与真机证据完全吻合：7 个 program、4225/2401 顶点、1280×2832 FBO Complete、114ms 初始化
说明**资源初始化全部成功**；唯独 `executed_passes=[]`、`first_valid_frame=false` 说明
**绘制入口被逻辑门禁拦截**，而非 GLES 能力、FBO 尺寸或 shader 编译问题。

## 次要放大因素

1. **C05 错误 READY 上报**：`onSurfaceCreated` 立即调用 `onReady(renderer3d.ready, detail)`，
   此时 `ready=false`（正常初始化中间态），ViewModel 把 V2 判为 `FALLBACK`，
   而 Screen 又用“被选中即 `suspended=true`”停掉 V1 —— V1 退出、V2 无输出，黑屏被放大。
2. **Surface 尺寸时序**：`onSurfaceCreated` 用默认 1×1 调 `init()`；
   `onSurfaceChanged` 仅在 `renderer3d.ready` 时才 `resize()`，而 ready 永远为 false。
   真机 FBO 最终为 1280×2832，说明尺寸本身已被修正；但这条路径是**后续生命周期回归隐患**，
   本轮修复时序因果，不把本次故障归因于 1×1 FBO。
3. **Uniform 未绑定（C02）**：`uWaveMeta`（vec4）在 vertex shader 被消费，但 Kotlin 仅上传
   `uWaveSpeedScale/uWaveSeedPhase/uWaveBaseY` 三个标量，从未上传 `uWaveMeta`；
   `bindCausticsUniforms` 未上传 `uModel`。即便首帧恢复，水底/波形光学仍不正确。

## 修复方向（对应任务 §04）

- 分离 `canRender` 与 `ready`：`canRender` 由 EGL/Generation/Program/Mesh/Surface 尺寸/FBO 完整性/
  无阻断错误的**实际条件**决定；`ready` 仅代表首帧输出后的终态。
- `onDrawFrame` 改为 `if (!renderer.canRender) return`，恢复真实 render 调用。
- 首帧输出验证分级：`DRAW_SUBMITTED` / `GPU_OUTPUT_VERIFIED` / `SURFACE_OUTPUT_VERIFIED` /
  `DISPLAY_PRESENT_VERIFIED`，FBO readback 与 eglSwapBuffers 成功均**不**冒充显示呈现。
- 启动看门狗（初始 2s 诊断值）：超时记录最后阶段/Generation/Program/FBO/尝试次数/已执行 Pass/
  真实 GL 错误，进入安全降级，不再无限“初始化中”。
- 带类型的状态事件（INITIALIZING/RESOURCES_READY/FIRST_FRAME_SUBMITTED/OUTPUT_VERIFIED/FAILED/
  RELEASED），含 hostInstanceId/contextGeneration/surfaceGeneration/序号/时间戳/错误原因，
  ViewModel 拒绝已销毁 Host 与过期 Generation 的回调。
- 黑屏保护：V2 只有 `OUTPUT_VERIFIED` 后才 `V1_SUSPENDED`；失败走 `V1_VISIBLE_FALLBACK`，
  不透明无效 GL Surface 不覆盖背景，用户可见失败原因并可显式重试（禁止无限自动重试）。
