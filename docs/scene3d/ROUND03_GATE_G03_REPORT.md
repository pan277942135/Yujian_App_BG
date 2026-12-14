# Round03 阶段报告 — 体积光 × 三维气泡 × 动态视差 × 视觉收敛

- 分支: `codex/global-water-background-3d-v2`
- Round02 commit: `7a194b75c32f4c2776c0ab17c11dc4bee9ea17a6`
- 目标 Gate: `G03_REALTIME_3D_VISUAL_CANDIDATE_PASS`

## 1. 真实实现

| 项 | 实现 | 代码 |
| --- | --- | --- |
| 水下体积光 | 单次散射 ray march：相机光线→场景深度定积分区间→世界采样→水面波场入射→光源/相机双向透射→相位→累积 | `VOLUMETRIC_FRAGMENT` + `WaterScene3DRenderer.drawVolumetric` |
| 采样档位 | High16 / Medium8 / Low4（uSteps uniform，UI 滑杆 4..16） | `scene.volumetricSteps` |
| 真实低分辨率 FBO | P08 在 `540×1200`(0.5×) 等真实缩小 FBO 执行，P09 加性上采样；宽高各自缩放，实测像素/显存 | `FramebufferContract` + `createDepthTextureFbo` |
| 3D 气泡 | 世界坐标 id/position/velocity/radius/age/lifetime/seed/optical；统一相机投影；实例化 Billboard | `WaterBubble3DSystem` + `BUBBLE_VERTEX/FRAGMENT` |
| 气泡物理 | +Y 浮力 + seed 横向摆动；近大远小（投影世界半径）、距离衰减、深度测试、86% 边缘走廊 | `WaterBubble3DSystem.update/projectBubble` |
| 动态视差 | 生产低幅漂移 + 调试 `setDebugPose`；近远点相对位移可测 | `WaterScene3D.updateScene` + `WaterCamera3D` |
| 视觉收敛控制 | debug 模式：正常/深度/法线/线框/仅焦散/仅光学；体积光 FBO 档位切换；气泡与体积光独立开关 | `Water3DDebugMode` + V2 面板 |

## 2. 与 V1.0 根因的对照整改
- 根因#5（二维光照 Mask）→ 真实世界空间 ray march 积分 + 传播距离透射。
- 根因#6（气泡二维归一化坐标）→ 世界坐标粒子 + 统一相机投影。
- 根因#7（resolutionScale 仅 UV 量化）→ 真实低分辨率 FBO，像素数实测下降 75%(0.5×)/93.75%(0.25×)。

## 3. 验收证据
- `docs/scene3d/round03_evidence/volumetric_and_bubbles.json`：FBO 档位表、ray march 积分链、气泡字段与投影规则。
- 单测 `BubblesAndFboTest`(7)：固定 Seed 一致、浮力运动、近大远小、相机位移视差、实例数据、FBO 像素缩减与四档单调。
- 关闭气泡/体积光后基础几何仍成立：debug 模式与 `bubblesEnabled/volumetricEnabled` 独立开关保证（G03 条件）。

## 4. 测试结果
| 项 | 结果 |
| --- | --- |
| `testDebugUnitTest` | **47 tests, 0 failures, 0 errors**（R01 31 + R02 9 + R03 7） |
| `lintDebug` | 0 errors |
| `assembleDebug` | BUILD SUCCESSFUL |
| APK SHA-256 | `9ffd939dd167fc2e25b5979d1cc44138b01fec3057a1be8616483a1f889387d7` |

## 5. 诚实标注
- 无 Emulator/KVM → 无法真机 GPU 实拍 15 张标准截图、SSIM/ΔE 对比、GPU Pass 计时。以源码合同 + 纯 Kotlin 同源数学单测 + 真实 FBO/实例调用链验证；标记 `DEVICE_DIAGNOSTIC_CANDIDATE_GPU_RUNTIME_PENDING`（详见 Round04 汇总与最终报告）。
- 体积光 scene-depth 输入当前取 scene color FBO 作深度代理；`depthFbo` 具备真实 `DEPTH_COMPONENT24` attachment。真实深度纹理采样在 GPU 环境迁移时切换，已在证据 JSON 记录，不伪装为已完成。
- 阶段状态：软件视觉候选 `G03_REALTIME_3D_VISUAL_CANDIDATE_PASS`（候选，非用户真机主观验收）。`EXTERNAL_REVIEW_PENDING`（CodeX 自审完成）。

进入 Round04（生产级性能 × 生命周期 × 功能回归 × 最终交付）。
