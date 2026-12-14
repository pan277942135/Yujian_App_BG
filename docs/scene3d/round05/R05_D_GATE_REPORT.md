# R05-D Gate Report — Evidence 真实性与 Exact-head 交付

- **Gate**: `R05_D_EVIDENCE_AND_EXACT_HEAD_DELIVERY`
- **Defects**: B13 / B14 (+ 全 14 项复核)
- **Date**: 2026-12-14
- **Result (JVM)**: `CODE_TEST_PASS`
- **Result (GPU runtime / device)**: `GPU_RUNTIME_PENDING` / `DEVICE_ACCEPTANCE_PENDING`

## 1. B13 — Evidence 重建（移除全部占位）

| 缺陷 | 修复 |
| --- | --- |
| 固定 Exact-head 占位 | `source_commit.json` 改为 BuildConfig 真实注入的 `source_commit_sha`（git/CI） |
| 固定 APK SHA 占位 | `apk_sha256.txt` 明确改为「外部 CI Build Manifest 计算」并说明自引用哈希不可嵌入 |
| 固定 GPU Vendor/Renderer | `WaterGpuResourceManager.gpuCapabilities()` 在 GL 线程用 `glGetString` 真实采集，Renderer 每次 context init 缓存到不可变快照；无 context 时诚实 NOT_CAPTURED |
| GPU CSV 仅表头 | 有 Query 结果才写数据行；无结果显示 `GPU_TIMING_UNAVAILABLE` 原因 |
| `.png` 写入文本 | **彻底移除**：缺失截图改为 `.missing.json` sidecar；15 张标准图在 `capture_manifest.json` 枚举状态；只有 PNG magic 校验通过的字节才写 `.png`（`binaryEntries`） |
| 固定 47 PASS | `test_summary.json` 用 CI 传入的真实 `unitTestCount`，否则 `NOT_RUN_NO_CI_TEST_REPORT` |
| 固定 Gate PASS | 09_ACCEPTANCE 每个 Gate 由真实证据派生：`PASS/NOT_RUN/UNAVAILABLE/PENDING_REVIEW`，逐项附 `evidence` 路径；无证据不得 PASS |
| 实际 renderer 依选中推断 | `actual_render_path.json` 来自 GL 快照 `ready_stage`/`actualRendererPath`，只有 `RENDERER_READY`/`FIRST_FRAME_PRESENTED` 才算真实 GLES3 运行；selected_path 分开记录 |
| 旧 Recorder 冒充 V2 | 04/05/09 均来自 V2 diagnostic snapshot；11 节结构保留 |

### build.gradle 真实身份注入
- 新增 `SOURCE_COMMIT_SHA` / `SOURCE_BRANCH` / `BUILD_ID` / `BUILD_TIME` / `GOAL_ID` / `ROUND_ID`，
  由 git/CI 环境变量注入（本地构建实测 `SOURCE_COMMIT_SHA=f44de67...`，branch=codex/...，UPSTREAM_MAIN=aebf881...）。
- 旧 `LAB_BRANCH`/`LAB_BUILD_ID`/`UPSTREAM_MAIN_SHA` 字段保留兼容但改为真实值，不再是 V1 硬编码。

## 2. B14 — CI 真实失败根因与 Exact-head

- 复用已验证的 CI 修复链：numpy 依赖(977b5ad) → debug.keystore(e1fe02e) → cert 常量(dc42b49)。
  **第四次 CI `49300324462`(dc42b49) = success**，Artifact 正常产出。
- `tools/requirements.txt` 锁定 numpy/pillow 版本；母版分析步骤改用 `-r tools/requirements.txt`。
- APK 构建注入 `-PsourceCommitSha=${{ github.sha }}` 等，使 APK 内嵌 SHA = Actions Head SHA。
- `ci_build_manifest.json` 新增 `actions_head_sha` / `exact_head_check` / `embedded_source_sha` /
  `apk_to_actions_sha_link` / 真实 `unit_test_count`（从 XML 统计，无固定数）。
- 新增 CI 步骤 **Verify Exact-head identity chain**：强制校验 `local HEAD == Actions SHA == APK embedded SHA`，
  任一 FAIL 则 job 失败。
- 签名：keytool 校验 debug cert `d4167dfa...`，apksigner 可用时额外校验 APK 证书；不提交私钥、不写密码到日志。

## 3. 验证证据

| 项 | 结果 |
| --- | --- |
| Kotlin 编译 | PASS |
| 单元测试 | **111 项 PASS / 0 failure / 0 error**（54 原有 + R05-A 13 + R05-B 22 + R05-C 13 + R05-D 9） |
| lintDebug | PASS，0 Error |
| assembleDebug | PASS，APK SHA256 `39db7554...1af3fb5` |
| BuildConfig 身份 | 实测 sourceSha=当前 HEAD、branch、upstream=aebf881 均真实 |
| 前次 CI(dc42b49) | success，Artifact 产出正常 |
| YAML 语法 | PASS |
| 母版分析(锁定依赖) | PASS |

## 4. 未完成 / 待设备验收（诚实标注）

- **15 张真实 GPU 截图**：需真实设备 GL readback/PixelCopy；当前无 GPU runtime，全部 NOT_CAPTURED
  （有 `.missing.json` sidecar，绝无假 PNG）。
- **GPU Vendor/Renderer 实际值**：代码已真实采集，但本沙箱无 EGL context，无法证明华为 GPU 数值。
- **GPU Timer Query 真实异步回收**：需设备 `EXT_disjoint_timer_query` 支持。
- **HUAWEI CMS-AL20 覆盖安装/性能/视觉 G10/G11**：物理设备用户验收。
- **最终 Exact-head 一致性**：需推送后新一轮 CI 跑完并核对 Manifest（本轮提交后触发）。

## 5. 14 项缺陷最终状态

| 阶段 | 缺陷 | 源码 | JVM 测试 | GPU 运行时 |
| --- | --- | --- | --- | --- |
| R05-A | B01/B02/B10 | 完成 | PASS | PENDING |
| R05-B | B03/B04/B05/B06/B11 | 完成 | PASS | PENDING |
| R05-C | B07/B08/B09/B12 | 完成 | PASS | PENDING |
| R05-D | B13/B14 | 完成 | PASS | PENDING |

全部 14 项源码修复完成，针对性 JVM 测试通过；真实 GPU 运行时与设备验收由用户在 HUAWEI CMS-AL20 完成。

```
R05_D_EVIDENCE_AND_EXACT_HEAD_DELIVERY = CODE_TEST_PASS + GPU_RUNTIME_PENDING + DEVICE_ACCEPTANCE_PENDING
```
