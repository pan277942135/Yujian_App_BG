# Round06-F 本地源码收口交接说明

- **状态：** `ROUND06_F_LOCAL_CODE_READY_FOR_USER_SUBMISSION`
- **CI 状态：** `PENDING_USER_SUBMISSION`
- **APK 状态：** `PENDING_USER_CI_ARTIFACT`
- **目标仓库与分支：** `pan277942135/Yujian_App_BG` / `Main`
- **本地开发对比基线 SHA：** `bf62f18909f05e5740a6896438f1edae2d92584f`（Round06-E 已审计基线）
- **本地单元测试总量：** `184`（原有 164 + Round06-F 新增 20 项）

## 本轮修复范围（F01–F06）

1. **F01 首帧状态机与 V1/V2 接管**
   - 文件：`WaterBackground3DHost.kt`、`WaterScene3DRenderer.kt`、`YujianBackgroundLabViewModel.kt`、`YujianBackgroundLabScreen.kt`、`LabControlSheet.kt`
   - 8 态首帧状态机：`NONE`、`RESOURCES_INITIALIZING`、`RESOURCES_READY`、`FIRST_FRAME_SUBMITTED`、`SURFACE_OUTPUT_VERIFYING`、`SURFACE_OUTPUT_VERIFIED`、`FAILED`、`RELEASED`。
   - `FIRST_FRAME_SUBMITTED` 与 `SURFACE_OUTPUT_VERIFYING` 严禁触发 `onReady(true)`、不得设置 `v2OutputVerified = true`、不得升级 `TAB03_V2_ACTIVE` 或卸载 V1。
   - Compose 中将 `WaterBackground3DHost` 放在 `WaterBackgroundHost` 之前并用 `key(state.v2RetryToken)` 包裹，在保持 `GLSurfaceView` `VISIBLE`（确保 `SurfaceHolder` 正常初始化并可执行 PixelCopy）的同时由 V1 遮盖启动阶段，直至 `SURFACE_OUTPUT_VERIFIED` 才卸载 V1。

2. **F02 真实首帧 PixelCopy + `SurfaceOutputImageValidator`**
   - 文件：`SurfaceOutputImageValidator.kt`、`WaterBackground3DHost.kt`
   - 使用后台 `HandlerThread("YujianPixelCopy")` 异步采集并校验证实图像，彻底删除 `(c and 0x00FFFFFF) != 0` 占位逻辑。
   - 拒绝全黑、全透明、纯单色、GL 清屏青蓝 `RGB(87,212,240)` 及低空间方差帧，并校验实时 `hostInstanceId`、`contextGeneration`、`surfaceGeneration`、`frameId`、`executedPasses`；支持有限次重试与超时失败退回。

3. **F03 Host 生命周期与防陈旧回调**
   - 文件：`WaterBackground3DHost.kt`、`YujianBackgroundLabViewModel.kt`、`YujianBackgroundLabScreen.kt`
   - 修复 `releaseResources()` 先置 `destroyed = true` 导致 `RELEASED` 被吞掉的缺陷；现幂等且严格发射一次 `RELEASED` 事件并退出后台线程、`queueEvent { renderer3d.release() }`。
   - 切换 Tab、V1/V2、Master 对比或重试时将旧 Host 写入 `retiredV2HostIds`，严格过滤过期 `hostInstanceId` 与历史 `contextGeneration` 回调。

4. **F04 `EvidenceCaptureController` 15 张截图生产接线**
   - 文件：`EvidenceCaptureController.kt`、`V2EvidenceExportCoordinator.kt`、`YujianBackgroundLabScreen.kt`、`WaterBackground3DHost.kt`、`WaterScene3D.kt`、`WaterLabModels.kt`
   - `EXPORT V2.0 EVIDENCE` 在 `Dispatchers.Default` 异步执行 15 项 `STANDARD_SHOTS` 状态机（含 V1/Master 与 V2 全部调试视角、`CAMERA_LEFT`/`RIGHT`、`VOLUME_LIGHT_ONLY`），等待真实新帧并经 `SurfaceOutputImageValidator` 解码/读取 IHDR 宽高，无 GPU 时诚实写 `NOT_CAPTURED` 与 `.missing.json`，`finally` 保证还原用户参数与状态。

5. **F05 真实 6 Pass 记录与 G12 独立性修复**
   - 文件：`WaterScene3DRenderer.kt`、`EvidenceZipExporterV2.kt`、`YujianBackgroundLabViewModel.kt`、`YujianBackgroundLabScreen.kt`
   - 严格区分并记录 `SURFACE_GEOMETRY`、`FLOOR_GEOMETRY`、`CAUSTICS`、`BUBBLES_3D`、`VOLUMETRIC_LIGHT`、`DEPTH_AWARE_COMPOSITE`，拒绝把 `neutralProgram` 计作 `CAUSTICS` 或把 `PRESENT_BLIT` 计作 `water_body_scene_fbo`。
   - `STATIC_BACKGROUND_DISABLED` 覆盖并禁用 `compareOriginalMaster`。
   - `G12_STATIC_BACKGROUND_INDEPENDENCE` 严格输出 `NOT_RUN` / `PENDING_REVIEW` / `FAILED` / `PASS`。

6. **F06 文档与验证**
   - 历史 `R06-A`～`R06-E` 提交链和 `30032b6` / `49428674772` 记录仅作为历史参考保留，明确当前 Round06-F 的 CI 与 APK 均为用户待提交与待构建状态。
