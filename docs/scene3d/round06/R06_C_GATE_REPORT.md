# R06-C Gate 报告：真实性能、质量控制与生命周期（C04/C05/C06/C09）

Gate ID: `R06_C_RUNTIME_TRUTH_AND_LIFECYCLE`

## 结论

- **CODE_TEST_PASS**：145 项单元测试通过（原 132 + R06-C 新增 13），lint 0 Error。
- **GPU_TIMING_UNAVAILABLE**：诚实标记，不以 CPU 时间代替。
- **GPU_RUNTIME_VERIFICATION_PENDING**：真实性能/Jank/连续运行需设备验证。

## C04：删除虚假 GPU 耗时

- 删除 `val gpuStart = System.nanoTime(); onGpuPass(now - gpuStart)`（CPU 提交时间冒充 GPU）。
- 新增 `GpuTimer`：真实 EXT_disjoint_timer_query 异步 query（begin/end 包围真实 draw、非阻塞结果回收、disjoint 失效、context generation 守卫、query 释放、ns→ms）。
- **诚实性**：Android 公共 Java GLES30 仅有 32 位 `glGetQueryObjectuiv`，而 query 结果是 64 位 ns；读低 32 位不安全 → 除非反射到 64 位 reader，否则 GpuTimer 自禁用，profiler 报 `GPU_TIMING_UNAVAILABLE`。绝不估算。

## C05：Profiler 统计语义纠偏

独立统计：ui_frame_interval / renderer_loop_interval / cpu_scene_update / cpu_submission_pass / cpu_submission_frame / gpu_execution / swap_output / display_present。

- 空样本：`status=NOT_CAPTURED, sample_count=0, p95_ms=null`（不再 0ms）。
- Host 的 `(now-lastPresentNanos)` 不再命名为 present timing，改记为 renderer_loop_interval；display_present 无真实信号保持 NOT_CAPTURED。
- 冷启动/预热/稳态通过 snapshot(phase) 区分；Reset 清空窗口。

## C06：Q0～Q7 真实质量闭环

- 保留 WaterQualityController。
- `effective = min(user_request, tier_cap)`：Q0（含 auto 关闭）完全尊重用户的 volumetricSteps/detailNormal/bubbleCount，消除"关闭自动画质仍覆盖用户值"。
- 无有效样本不自动降级也不视为"性能优秀"（喂 budget 并 auto=false 强制 Q0）。
- 控制信号明确为 renderer_loop_interval（不伪装成 Display Present）。
- Q7：真实安全降级，通过 typed 事件上报告 UI，停止无效 V2 帧。

## C09：真实 Seed 与 Reset

- `WaterScene3D.sceneSeed/waveSeedPhase` 为真实可变状态；xorshift 混合保证相邻 epoch 相位不碰撞。
- `WaterBubble3DSystem.reseed` 用 seed 派生 RNG 真实重分布气泡。
- 固定 Seed 同参可复现；随机 Seed 真实改变波形/气泡。
- `applyReset()` 覆盖 clock/camera/wave/optics/bubbles/debug/quality/perf 窗口，**不重建 EGL Context**。
- 暂停期间场景时间不推进；Reset 不清空上下文 generation。

## 生命周期/Context Generation

- init 每次递增 generation；旧 context 的 GPU 句柄/query 失效，不在新 context 中删除旧 ID。
- release 通过 queueEvent 在 GL 线程执行；host destroyed 拒绝回调。

## 回归测试（RuntimeTruthAndLifecycleTest，13 项）

无 CPU→GPU 记录、GpuTimer 64 位守卫/disjoint/非阻塞、GPU 不可用诚实上报、空样本 null、阶段分离、per-pass/frame 分离、用户参数尊重、Q7 fallback、固定/随机 Seed、Reset 全覆盖无 EGL 重建。

## 剩余风险

- 真机 EXT_disjoint_timer_query 是否可通过任何 JNI 路径可靠读取 64 位结果 → 若可，后续可启用真实 GPU 计时；当前诚实 UNAVAILABLE。
- 实际 Jank/长帧/连续 10 分钟/30 次 Tab 切换需设备验证。
