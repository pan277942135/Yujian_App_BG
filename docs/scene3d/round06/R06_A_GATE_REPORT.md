# R06-A Gate 报告：首帧状态机与安全切换（C01 / C05）

Gate ID: `R06_A_FIRST_FRAME_EXECUTION_CLOSURE`

## 结论

- **CODE_TEST_PASS**：121 项单元测试通过（原 111 + 首帧状态机新增 10），lint 0 Error，Kotlin 编译通过。
- **GPU_RUNTIME_VERIFICATION_PENDING**：本沙箱无 GPU / Emulator / KVM / adb，无法验证真实首帧绘制与显示呈现。

## C01：消除 READY 循环依赖

冻结根因（真机证据 `executed_passes=[]`、`ready_stage=FRAMEBUFFERS_READY`）：

```
ready 需要 FIRST_VALID_FRAME_SUBMITTED
  ← 只有 render() 才置位
  ← render() 被 onDrawFrame 的 if(!ready) return 拦截
  → 死锁：首帧永不发生
```

修复（生产接线）：

| 项 | 实现 | 文件 |
| --- | --- | --- |
| 状态分离 | `canRender` / `firstFrameSubmitted` / `firstFrameOutputVerified` / `rendererReady` 四个独立语义 | `WaterScene3DRenderer.kt` |
| 阶段枚举 | 增 `WAITING_SURFACE_SIZE` / `FIRST_FRAME_OUTPUT_VERIFIED` / `FAILED` / `RELEASED` | 同上 |
| render 门禁 | `onDrawFrame` 改为 `if (!renderer3d.canRender) return` | `WaterBackground3DHost.kt` |
| canRender 条件 | EGL Generation>0、真实宽高>1、无阻断错误、7 Program 链接、Mesh/Bubble 有效、Scene FBO Complete | `WaterScene3DRenderer.kt` |
| 尺寸时序 | `onSurfaceCreated` 仅尺寸无关 init（拒绝 1×1）；`onSurfaceChanged` 应用真实尺寸、更新相机 aspect、重建 FBO | 两文件 |
| 输出验证分级 | `DRAW_SUBMITTED` / `GPU_OUTPUT_VERIFIED` / `SURFACE_OUTPUT_VERIFIED` / `DISPLAY_PRESENT_VERIFIED`；FBO readback/eglSwapBuffers 不冒充显示 | `WaterScene3DRenderer.kt` |
| PixelCopy 验证 | API26+ PixelCopy 读取当前 Surface，非黑样本≥25% 才 `SURFACE_OUTPUT_VERIFIED` | `WaterBackground3DHost.kt` |
| 首帧看门狗 | 2s 初始诊断预算，独立 Handler；超时记录 lastStage/Generation/Program/FBO/尝试次数/已执行 Pass/真实 GL Error，进入 FAILED 安全降级 | 两文件 |
| 真实 GL 采样 | init 结束与首帧结束各采样一次 `GLES30.glGetError()`，不再用历史缓存 | `WaterScene3DRenderer.kt` |

## C05：修复 READY 上报时机

- 中间态 `INITIALIZING` / `RESOURCES_READY` 不再被当作失败。
- 带类型事件 `V2ReadyEvent`：`hostInstanceId` / `contextGeneration` / `surfaceGeneration` / `sequence` / `timestampNanos` / `reason`。
- ViewModel `onV2LifecycleEvent` 拒绝已销毁 Host 与过期 Generation 回调；仅 `OUTPUT_VERIFIED` 提升 `TAB03_V2_ACTIVE`。

## V1/V2 安全切换与黑屏保护

- `suspended` 仅在 V2 `OUTPUT_VERIFIED` 且 `TAB03_V2_ACTIVE` 时为真——V2 未输出时 V1 不被停止。
- V2 GL Surface 在验证前 `INVISIBLE`（SurfaceView 独立合成层，alpha 不足），验证后才可见并接管屏幕。
- V2 `FAILED` 时卸载 V2 Host（避免不透明无效 Surface 覆盖 V1），显示失败原因卡片；用户点击显式重试（`retryV2`），无无限自动重试。

## 回归测试（`FirstFrameStateMachineTest`，10 项）

1. onDrawFrame 用 canRender 而非 ready（失败复现 + 修复验证）。
2. canRender 由真实条件推导且 FRAMEBUFFERS_READY 足够。
3. 四个状态语义分离。
4. 真实 Surface 尺寸、拒绝 1×1、resize 不受 ready 门禁。
5. 输出验证分级诚实性、render 内不 markPresented。
6. 看门狗记录全维度诊断。
7. 带类型事件含中间态。
8. ViewModel 拒绝过期 Generation / 已销毁 Host。
9. 仅 OUTPUT_VERIFIED 提升 ACTIVE。
10. V1 仅验证后挂起 + 显式重试无自动循环。

## 剩余风险 / 待 GPU Runtime 验证

- PixelCopy 是否在本设备返回有效非黑输出、相机角度是否取到水面/水底，需真机确认。
- 首帧真实绘制、Scene Depth 有效、无阻断 GL Error、真实截图需 GPU Smoke Test。
- 沙箱判定：`GPU_RUNTIME_VERIFICATION_PENDING`，不得标记 GPU_RUNTIME_PASS。
