# 最终目标报告 — CodeX｜Water World 背景 Demo V2.0

- Goal ID: `YUJIAN_GLOBAL_WATER_BACKGROUND_3D_V2_0_GOAL_V1_0`
- 仓库: `pan277942135/Yujian_App_BG`
- 开发分支: `codex/global-water-background-3d-v2`
- 基线: `main@aebf881f4f43d03093f3f3d250617bd17576fb2c`（远端确认未前进）
- 目标版本: V2.0.0 / Application ID `com.aistudio.yujianwaterlab.bgdemo`

## 最终状态

`SOFTWARE_RENDERER_CLOSURE_PASS_DEVICE_ACCEPTANCE_PENDING`

说明：G00–G09 的软件交付要求均满足；G10（华为真机性能）/G11（用户最终视觉验收）需真实设备与用户确认，本环境无法执行，不以软件结果冒充。GPU Runtime 实拍证据不足，辅助标记为 `DEVICE_DIAGNOSTIC_CANDIDATE_GPU_RUNTIME_PENDING`；外部审核 `EXTERNAL_REVIEW_PENDING`（CodeX 自审完成）。**未标记 `WATER_WORLD_BACKGROUND_3D_V2_0_FINAL_ACCEPTANCE_PASS`。**

## 四轮 Commit SHA（完整）

| 轮次 | Commit SHA | 内容 |
| --- | --- | --- |
| R00 | `4adb6bb6d433a9236c85456e7ace4b5f10862569` | 基线/母版身份核验、8 项根因走查、V2 架构合同 |
| Round01 | `8909fb73cae783e5b90bd401e00ee4e0978f1f66` | 真实 GLES3 三维几何、透视相机、水面/水底网格、Depth |
| Round02 | `7a194b75c32f4c2776c0ab17c11dc4bee9ea17a6` | 曲面水面光学、世界空间焦散、Beer-Lambert 深度散射 |
| Round03 | `af82a7ab251706f718b12515664e6af3618195ec` | 体积光 Ray March、低分辨率 FBO、三维气泡、动态视差 |
| Round04 | `git rev-parse HEAD`（提交标题 `Round04: performance closure...`） | 性能分项、Q0-Q7、Evidence V2、CI、最终交付 |

代码差异：37 个文件变更，+3924/-3 行（相对 main）。未触碰未来生产迁移目标仓库、AI-Orb-Demo、识鱼模型或任何业务模块（`git remote` 仅本仓库）。

## Gate 判定

| Gate | 内容 | 状态 |
| --- | --- | --- |
| G00 | 基线、母版与资产身份 | PASS（934×1685 / 1454654B / SHA 96fc7337，Manifest 全匹配） |
| G01 | 真实三维几何 | PASS_SOFTWARE_CANDIDATE（真实网格/相机/_depth_/视差/线框/五比例；GPU 实拍 pending） |
| G02 | 水面/水底/水体光学 | PASS_SOFTWARE_CANDIDATE（Fresnel/TIR/世界焦散/Beer-Lambert；母版色彩锚定） |
| G03 | 体积光/粒子/动态视差 | PASS_SOFTWARE_CANDIDATE（ray march/低分辨 FBO/3D 气泡/视差） |
| G04 | 实际 GPU Renderer | DEVICE_DIAGNOSTIC_CANDIDATE_GPU_RUNTIME_PENDING（无 Emulator/KVM） |
| G05 | 资源与生命周期 | PASS_SOFTWARE（显式 GPU 对象生命周期、Context Loss 重建、pause/resume） |
| G06 | 五种屏幕比例 | PASS（9:16/9:18/9:19.5/9:20/9:21 单测） |
| G07 | Tab01/Tab02 零回归 | PASS（V1 renderer 零改动，14 项 V1 测试全绿） |
| G08 | 控制面板与 Evidence | PASS（V1/V2 版本切换、V2 参数面板、V1 8 条目 + V2 十节 Evidence） |
| G09 | CI 与 APK Exact-head | PASS_SOFTWARE（CI 覆盖新分支+main、哈希/GLSL/测试/Lint/打包；GitHub Run 待推送触发） |
| G10 | 华为真机性能 | PENDING（需 CMS-AL20 / API36 真机） |
| G11 | 用户最终视觉验收 | PENDING（需用户确认） |

## 交付物与验证数据

- **单元测试**: `./gradlew :app:testDebugUnitTest` → **54 tests, 0 failures, 0 errors**（V1 14 项全绿 + V2 40 项）。
- **Lint**: `./gradlew :app:lintDebug` → 0 errors（32 warnings，均无害）。
- **构建**: `./gradlew :app:assembleDebug` → BUILD SUCCESSFUL。
- **Exact-head APK**: `app/build/outputs/apk/debug/app-debug.apk`
  - 文件名（交付）: `Yujian-Background-Demo-V2.0-debug.apk`
  - 大小: `27,484,849 bytes`
  - SHA-256: `c7fc7dc6a8a2e86c813310ccf1cb7deb653768d9b483cdceab702784d80477a0`
  - Application ID: `com.aistudio.yujianwaterlab.bgdemo`；versionCode `2` / versionName `2.0.0`
  - 签名证书: `CN=Android Debug, O=Android, C=US`；SHA-256 `d4167dfacd573a3b7f6d89b31c2ddbdd3e4e0a8a5a0cf60a228a7b2cc00d5a2d`（apksigner 实测）
  - V1→V2 更新安装: 同 Application ID + 同 debug 签名 → 可从 V1 debug 直接覆盖（实测证书一致）
- **CI**: `.github/workflows/background-demo-ci.yml` 已更新（JDK21、母版 SHA 核验、AGSL+GLSL 合同、单测、Lint、APK、Evidence、签名核验、双 Artifact）。GitHub Actions Run ID / 链接 / Artifact 下载链接：**待推送开发分支后由 GitHub 生成**（本沙箱无 GitHub push 凭据，未触发远端 CI，未伪造 Run ID）。
- **文档/证据**: `docs/scene3d/` 下 R00 根因、V2 母版区域分析、四轮 Gate 报告、每轮证据 JSON、生产迁移合同、本最终报告。

## 核心实现（真实生产调用链，无空壳）

- GLES3 后端: GLSurfaceView + EGL3 + 专用渲染线程；VAO/VBO/IBO/边 IBO/FBO+Depth24 显式生命周期。
- 统一三维: `WaterScene3D` 单一场景根（时钟/光源/介质/相机/网格/气泡），透视相机 VP/invVP、深度重建、视差。
- 真实几何: 水面 64² Gerstner 网格 + 水底 48² 连续地形，索引/法线/统计真实。
- 光学: Fresnel(Schlick)/Snell 折射/TIR(48.6°) 保护、细节法线、解析环境高光；世界 XZ 焦散；RGB 独立 Beer-Lambert `T(d)`。
- 体积光/气泡: 低分辨 FBO(1/0.75/0.5/0.25×) ray march（16/8/4 步）；世界坐标实例化气泡 + 统一投影 + 浮力 + 深度测试。
- 性能/质量: `WaterFrameProfiler` 分项计时（UI/CPU/GPU/Present，GPU 不可用明确标记）、原始长帧保留；`WaterQualityController` Q0-Q7 滞回降级（Q0-Q6 保真三维，Q7 才 V1）。
- Evidence: V2 十节目录结构，GPU/设备不可采字段明确 `NOT_CAPTURED`，无伪造截图。

## 未完成 / 已知问题（如实登记）

1. GPU Runtime 实拍（15 张标准截图、GPU Capture、EGL/GPU Vendor 探测、GPU Pass 计时）未完成：沙箱无 Emulator 系统镜像/KVM/GPU。已在所有相关文件用 `UNAVAILABLE`/`NOT_CAPTURED` 标注，未用 CPU 结果或软件图伪造。
2. 真机 G10/G11 与 10 分钟/3 分钟/30 秒连续运行、30 次 Tab 切换压力测试：需华为真机。
3. GitHub Actions Run / Artifact 链接：需推送分支触发；本环境无 push 凭据。
4. 体积光 scene-depth 输入当前用场景 color FBO 作代理（depthFbo 有真实 Depth24 attachment）；真机迁移时切换为深度纹理采样。
5. 外部 ChatGPT 代码审核无法自动调用 → `EXTERNAL_REVIEW_PENDING`。
6. 降级策略参数目前由 UI 与代码路径提供，真机自适应曲线需在 G10 阶段调参。

## 交付前用户下一步
1. 推送 `codex/global-water-background-3d-v2` 到远端触发 CI，获取 Exact-head APK 与 Artifact。
2. 在 HUAWEI CMS-AL20 / API36 安装（可从 V1 debug 覆盖），执行三 Tab/V1-V2 对比/母版对比/暂停/参数/隐藏 HUD/Evidence 导出。
3. 完成 G10/G11 后回填本报告状态为 `WATER_WORLD_BACKGROUND_3D_V2_0_FINAL_ACCEPTANCE_PASS`。
