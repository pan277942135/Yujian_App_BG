# Round02 阶段报告 — 曲面水面光学 × 世界空间焦散 × 水体深度散射

- 分支: `codex/global-water-background-3d-v2`
- Round01 commit: `8909fb73cae783e5b90bd401e00ee4e0978f1f66`
- 目标 Gate: `G02_WORLD_SPACE_OPTICS_PASS`

## 1. 真实实现（全部接入渲染调用链）

| 机制 | 实现 | 代码 |
| --- | --- | --- |
| 大尺度几何 | Gerstner 顶点位移（R01 已建，R02 复用同源） | `WaterSurfaceMesh` / `GLShaderSource.gerstnerDisplace` |
| 小尺度光学法线 | shader 生成细节法线扰动，与几何法线混合 | `SURFACE_OPTICS_FRAGMENT.detailNormal` |
| Fresnel | Schlick，水下观察 water→air，F0≈0.0204 | `fresnel` + `WaterOpticsMath.fresnelSchlick` |
| 折射 | GLSL refract，eta=1.333/1.0，`k<0` 时 reflect 回退处理全反射 | `refractGLSL` + `WaterOpticsMath.refract` |
| 全反射 | 临界角 48.6°，超角检测返回 null/反射，避免无效向量与跳变 | `WaterOpticsMath.isTotalInternalReflection` |
| 高光 | 统一主光方向 pow96 定向高光 + 解析环境辐射（无固定白纹） | `uLightDir/uLightColor/uSpecularStrength` |
| 世界空间焦散 | 世界 XZ 坐标（`vWorldPos.xz`）3 组域扭曲波场 Jacobian 近似，dot 地面法线，`exp(-z*0.012)` 远端消融 | `WORLD_CAUSTICS_FRAGMENT` |
| 水体介质 | `T(d)=exp(-sigma_t*d)`，RGB 独立 sigma，`C=surface*T+inScattering` | `WaterOpticalMedium` + `transmittance()` |
| 色彩合同 | sRGB 解码→线性光照计算→单次输出；clearColor/色调锚定母版青蓝 | `WaterScene3D.waterTint` + shader |

焦散**不使用屏幕 UV**（`contractReport.world_caustics.noScreenUV=true` 断言），因此相机移动时附着于水底；世界坐标 + 地面法线 + 距离衰减共同产生近大远小。

## 2. 共享参数（消除各自为政）
`WaterScene3D` 统一持有 medium/light/camera/clock/waves；`WaterSceneParams` 把 UI 每个滑杆映射到真实 uniform（FOV/细节法线/Fresnel/折射/高光/焦散/清澈度/光强/体积光/气泡），`applyTo()` 全部落到场景。新增 debug 模式 `CAUSTICS_ONLY(4)`/`OPTICS_ONLY(5)` 支持独立 Pass 预览。

## 3. 验收证据
- 光学参数与实测表：`docs/scene3d/round02_evidence/optical_parameters.json`
  - F0=0.02037、临界角 48.607°、T(6)=[0.6005,0.7061,0.71035]（红吸收最多→保青蓝）
- 母版中央锚点：`V2_MASTER_REGION_ANALYSIS.json` C 区 `#97ECFA`、对比度 0.0467、线性亮度 0.737；清澈度默认 1.0 保证 6 单位后蓝通道仍 >0.7，不退化为深蓝/灰雾。
- 单测：`OpticsMathTest`(9) 覆盖 Fresnel 边界、临界角、TIR 检测、refract null/有效、Beer-Lambert 单调性、青蓝通道顺序、介质响应公式；新增调试模式码稳定。
- 固定 Seed：水面波场与地形派生自同一 `WaterScene3D.seed`，`MeshTopologyTest.deterministic` 已验证（R01）。

## 4. 测试结果
| 项 | 结果 |
| --- | --- |
| `testDebugUnitTest` | **40 tests, 0 failures, 0 errors**（R01 31 + R02 9） |
| `lintDebug` | 0 errors |
| `assembleDebug` | BUILD SUCCESSFUL |
| APK SHA-256 | `6bc9829f47a1b4cf0ab4c6dad4d08bc3d3b5198b1cf485a3dd7d0790069fe434` |

## 5. 环境限制（同 R01，诚实标注）
无 Emulator/KVM，无法 GPU 实拍。GLSL 光学正确性以源码合同 + 纯 Kotlin 同源数学单测 + 运行时 uniform 接线验证；真实 GPU 截图/SSIM/焦散锚定视觉证据标记 `DEVICE_DIAGNOSTIC_CANDIDATE_GPU_RUNTIME_PENDING`。**未用软件参考图伪造 GPU 输出，未用降低 V2 贡献或恢复母版底图提高相似度。**

## 6. Gate 判定
`G02_WORLD_SPACE_OPTICS_PASS`（软件候选）：水面 Fresnel/折射/TIR、世界空间焦散、Beer-Lambert 深度散射、共享参数与母版色彩锚定均成立并可执行。GPU 实拍留待有 GPU 环境。外部审核 `EXTERNAL_REVIEW_PENDING`（CodeX 自审完成）。

进入 Round03（体积光 × 三维气泡 × 动态视差）。
