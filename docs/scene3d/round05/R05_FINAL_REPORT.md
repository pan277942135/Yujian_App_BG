# CodeX Water World 背景 Demo V2.0 — Round05 收口总报告

- **任务 ID**: `WATER_WORLD_BACKGROUND_3D_V2_ROUND05_AUDIT_CLOSURE`
- **Goal**: `YUJIAN_GLOBAL_WATER_BACKGROUND_3D_V2_0_GOAL_V1_0`（保持 ACTIVE，未新建 Goal）
- **仓库/分支**: `pan277942135/Yujian_App_BG` / `codex/global-water-background-3d-v2`
- **合同 Exact-head 基线**: `84a363b`（+3 CI 修复 commits 后真实基线 `dc42b49`，按 R05-00「以新真实 HEAD 为基线」）
- **Main 基线**: `aebf881f4f43d03093f3f3d250617bd17576fb2c`
- **日期**: 2026-12-14

## 一、任务定位

本轮不是新增技术模块，而是把已实现但错误/未接线的模块**修复、连接、验证、交付**。14 项冻结缺陷
B01–B14 全部为本轮必做，已在现有开发分支内完成，未 force push、未改 Main、未触碰其他仓库。

## 二、基线核验（R05-00）

- 核验远端真实 HEAD：合同 `84a363b` 已由 3 个 CI 修复 commit 前进到 `dc42b49`
  （977b5ad numpy 依赖 → e1fe02e keystore+签名 → dc42b49 cert 常量）。按合同复用这些正确修复。
- 确认 R00–R04 五轮提交齐全；走查 14 项缺陷对应真实源码，逐项建立
  `docs/scene3d/round05/R05_DEFECT_REGISTER.json`（含 root_cause/impact/fix/regression/evidence/commit/status）。

## 三、四阶段成果

### R05-A 真实三维几何与 GL 合同（B01/B02/B10）— `b789866`
- B01：水底 `uDeform=0` + 真实 `uModel` 保留地形高度；水面 `uDeform=1`；去除硬编码 4.0 基础高度，
  波形参数统一来自 WaterScene3D。
- B02：全部 `glUniform*fv` 改为 count=1 / `glUniformNf`；Uniform 绑定校验与 shader 编译/链接错误不再被吞。
- B10：独立 Triangle VAO 与 Wireframe VAO，切换无 IBO 状态污染。
- 同时奠定 B03/B04/B05/B06/B08/B09 的渲染器与 shader 基础。

### R05-B 真实深度与统一光学因果（B03/B04/B05/B06/B11）— `be740db`
- B03：真实 `DEPTH_COMPONENT24` 可采样深度纹理 FBO；世界坐标重建 + `rayDistance`，移除颜色代理。
- B04：单次散射距离积分（stepLen×sigmaS×phase×transmittance），单一 strength，深度感知上采样 + blit present，消除重复绘制。
- B05：统一 WaterWaveField 驱动水面/焦散/体积光；焦散锚定水底世界空间、用真实传播距离。
- B06：水下朝向的 Fresnel/Snell/TIR，R+T=1 能量守恒，水→气/气→水分离折射率路径。
- B11：气泡距离衰减进入 GPU instance data，高光由统一主光源驱动。
- 新增纯 Kotlin `WaterOpticalCausality` 参考模型 + 22 项测试。

### R05-C 生产接线与生命周期（B07/B08/B09/B12）— `f44de67`
- B07：`EffectiveRenderer` 状态机；selected/actual 分离；只有真实首帧信号才 promote；
  V2 激活时 V1 帧循环/Shader/气泡/遥测全停（无双 Renderer）。
- B08：Profiler 从真实 GL 路径采样；Quality 由真实 present P95 驱动并改变渲染参数；onQuality 上报真实档位。
- B09：`queueEvent` 线程安全释放；context generation 全量重建；分阶段 READY（提交≠呈现）；不可变 HostSnapshot。
- B12：Tab03 默认 V2 + 显式 V1 降级；Seed 真实重播种；Reset 全量恢复 V2 高保真默认。

### R05-D Evidence 真实性与 Exact-head（B13/B14）— 本轮提交
- B13：移除全部占位（固定 SHA/固定 PASS/假 PNG/GPU 固定描述/依选中推断 renderer）；
  build.gradle 注入真实 git/CI 身份；GPU 能力 glGetString 真实采集；15 张标准图 capture_manifest；
  Gate 依证据派生。
- B14：复用 CI 修复链；锁定 `tools/requirements.txt`；APK 内嵌 Actions SHA；Manifest 新增 Exact-head 校验；
  新增强制 CI 步骤校验 Final Commit = Remote HEAD = Actions SHA = Manifest SHA = APK embedded SHA。

## 四、验证汇总

| 项 | 结果 |
| --- | --- |
| 单元测试 | **111 项 PASS / 0 failure / 0 error** |
| lintDebug | 0 Error |
| assembleDebug | PASS（APK SHA256 `39db7554...`） |
| BuildConfig 身份 | 实测真实 git SHA/branch/upstream |
| 前次 CI `49300324462`(dc42b49) | **success**，Artifact 产出 |
| 新 Exact-head CI | 本次推送后触发，待核对 Manifest |

## 五、诚实标注：未完成项

本沙箱无 Emulator/KVM/GPU，以下为 `GPU_RUNTIME_PENDING` / `DEVICE_ACCEPTANCE_PENDING`，未宣称通过：

1. 真实 GLES Shader 编译/FBO/Depth/Wireframe/体积光运行时验证（代码与 JVM 契约完成，GPU 待设备）。
2. 15 张真实设备截图（当前全部 NOT_CAPTURED + `.missing.json`，绝无假 PNG）。
3. GPU Timer Query 真实异步回收、GPU Vendor/Renderer 实际值。
4. Tab/V1V2/前后台/Surface/EGL 重建 30 次生命周期压力测试。
5. HUAWEI CMS-AL20 覆盖安装、性能预算、视觉纵深、G10/G11 验收。

按合同 §19，完成全部可执行源码修复、针对性测试、CI 构建、诊断候选 APK 交付，并如实记录缺失证据；
**不宣布软件 Renderer 最终闭环通过**。物理设备验收由用户负责。

## 六、Gate 判定

```
R05_A_GEOMETRY_AND_GL_CONTRACT        = CODE_TEST_PASS + GPU_RUNTIME_PENDING
R05_B_DEPTH_OPTICS_CAUSALITY          = CODE_TEST_PASS + GPU_RUNTIME_PENDING
R05_C_PRODUCTION_WIRING_AND_LIFECYCLE = CODE_TEST_PASS + GPU_RUNTIME_PENDING
R05_D_EVIDENCE_AND_EXACT_HEAD_DELIVERY= CODE_TEST_PASS + GPU_RUNTIME_PENDING + DEVICE_ACCEPTANCE_PENDING
```
