# R06 Evidence 采集闭环报告（C10/C11）

## C10：跨线程接口彻底移除

**旧生产路径（已删除）**：Screen 直接读 `host.sceneSnapshot()/renderer3d/profiler/quality` 传给 exporter——UI 线程持有可变对象，导出时各文件可能来自矛盾的渲染状态。

**新生产路径**：
```
UI Export Request
  → host.captureEvidenceAsync(callback)        // queueEvent 到 GL 线程
  → GL 线程 captureEvidenceSnapshot()           // 单一状态 + 深拷贝所有 map/array/PNG
  → ImmutableRuntimeSnapshot                    // 含 contextGeneration/surfaceGeneration/frameId/
    |                                           //   timestamp/actualRenderer/effectiveParams/seed
  → callback → Dispatchers.IO                   // 后台 PNG/ZIP IO，不在 UI 主线程
  → EvidenceZipExporterV2.exportImmutable()
  → withContext(Main) → UI Share/Save
```

- `EvidenceRuntimeSnapshot` 每个数组/Map/粒子/统计缓冲都明确深拷贝所有权。
- 所有证据文件共享同一 generation/frame/seed/timestamp，杜绝互相矛盾。
- `sceneSnapshot()` 访问器已删除；Screen 源码无 `host.renderer3d/profiler/quality/sceneSnapshot()`。

## C11：15 张标准截图真实采集链

`EvidenceCaptureController` 实现完整状态机：
```
CAPTURE_REQUESTED → SAVE_USER_STATE → APPLY_CAPTURE_MODE → WAIT_VALID_FRAME
→ CAPTURE_OUTPUT → VALIDATE_IMAGE → NEXT_CAPTURE → … → RESTORE_USER_STATE → ENCODE_AND_EXPORT
```

- **每次模式切换等待该模式的真实有效帧**（`WAIT_VALID_FRAME` + `onValidFrameWait` 回调），不使用固定延时抓取上一帧。
- 采集方式注入 `FrameCapturer`：生产用 PixelCopy/GPU readback（真实 GPU 输出），非 CPU Preview。
- Context 丢失/模式切换/超时：安全 abort 并恢复用户状态。
- 每张图记录 name/renderer/debugMode/frameId/seed/时间/宽高/相机/质量/捕获方式/PNG SHA-256。
- PNG 校验：magic + SHA-256；真伪由 `validatePngs()` 判定，扩展名不可信。
- 缺失图 `.missing.json`，禁止文本冒充 PNG。

### 15 张清单（冻结合同）

01_ORIGINAL_MASTER（标注母版资产来源）、02~04 TAB01/02/03 V1、05~15 TAB03 V2 各调试/相机模式。

### 两种导出

- **即时故障 Evidence**：V2 未 Ready/FAILED 也导出——当前实际状态、最后阶段、GPU 能力、已执行 Pass、失败原因、Render Graph、线程生命周期、原始性能样本；截图缺失诚实标记。
- **完整视觉 Evidence**：一次点击驱动 15 张采集；完整视觉 Gate 按实际采集结果判定。

## 本沙箱状态（诚实）

- 无 GPU / Emulator / adb：无法取得真实 PixelCopy/GPU readback 帧。
- 因此完整视觉采集在本沙箱 **NOT_CAPTURED**；状态机与 PNG 验证逻辑由 JVM 测试覆盖。
- 华为真机 `Yujian_Background_Demo_V2.0_Evidence_20261215_075219.zip` 为 0/15 截图（真机首帧阻断；本轮修复待真机复验）。

## 身份与统计修复

- Renderer.log 不再用旧 Main SHA：build identity 全部来自真实 BuildConfig（git/CI 注入）。
- V2 帧时间来自真实 Profiler（renderer loop / cpu submission / real GPU query），不再混用 V1 Recorder。
- GPU 耗时：无真实 64 位 query 时 GPU_TIMING_UNAVAILABLE，不估算。
- error.log：V2 生命周期失败时写 `V2_LIFECYCLE_FAILED`，不再恒为 NO_RUNTIME_ERRORS。
- APK 自身 SHA 不硬编码（自引用哈希），由 CI Manifest 外部计算。
