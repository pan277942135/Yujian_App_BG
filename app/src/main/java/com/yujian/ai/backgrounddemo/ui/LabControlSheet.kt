package com.yujian.ai.backgrounddemo.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.yujian.ai.backgrounddemo.assets.GlobalWaterSceneAssets
import com.yujian.ai.backgrounddemo.model.Tab03Version
import com.yujian.ai.backgrounddemo.model.Water3DDebugMode
import com.yujian.ai.backgrounddemo.model.WaterTabId
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LabControlSheet(
    state: WaterLabUiState,
    assets: GlobalWaterSceneAssets?,
    onTogglePlayPause: () -> Unit,
    onReset: () -> Unit,
    onToggleSeedMode: () -> Unit,
    onToggleControlsPanel: (Boolean) -> Unit,
    onExportEvidence: () -> Unit,
    onUpdateParameters: ((com.yujian.ai.backgrounddemo.model.WaterRenderParameters) -> com.yujian.ai.backgrounddemo.model.WaterRenderParameters) -> Unit,
    onTab03VersionChange: (Tab03Version) -> Unit = {},
    onV2DebugModeChange: (Water3DDebugMode) -> Unit = {},
    onStaticBackgroundModeChange: (com.yujian.ai.backgrounddemo.model.StaticBackgroundMode) -> Unit = {},
    onV2DriftChange: (Boolean) -> Unit = {},
    onV2SceneParamChange: ((com.yujian.ai.backgrounddemo.scene3d.WaterSceneParams) -> com.yujian.ai.backgrounddemo.scene3d.WaterSceneParams) -> Unit = {},
    onV2ResetScene: () -> Unit = {},
    onExportV2Evidence: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val params = state.activeParameters
    val panelBg = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f)
    val panelBorder = Color.White.copy(alpha = 0.45f)

    Surface(
        modifier = modifier
            .widthIn(max = 600.dp)
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        shape = RoundedCornerShape(24.dp),
        color = panelBg,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
    ) {
        Column(
            modifier = Modifier
                .border(1.dp, panelBorder, RoundedCornerShape(24.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            // Transport & Quick Actions Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onTogglePlayPause,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("play_pause_button"),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(
                        imageVector = if (params.motionEnabled) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(R.string.cd_play_pause),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (params.motionEnabled) stringResource(R.string.action_pause) else stringResource(R.string.action_play),
                    )
                }

                OutlinedButton(
                    onClick = onReset,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("reset_button"),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.cd_reset_params),
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.action_reset))
                }

                Spacer(Modifier.weight(1f))

                FilterChip(
                    selected = !state.showDiagnosticsPanel,
                    onClick = { onToggleControlsPanel(false) },
                    label = { Text("参数") },
                    leadingIcon = { Icon(Icons.Rounded.Tune, null, Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("mode_params_chip"),
                )
                FilterChip(
                    selected = state.showDiagnosticsPanel,
                    onClick = { onToggleControlsPanel(true) },
                    label = { Text("诊断") },
                    leadingIcon = { Icon(Icons.Rounded.Analytics, null, Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("mode_diagnostics_chip"),
                )
            }

            Spacer(Modifier.height(8.dp))

            AnimatedVisibility(visible = !state.showDiagnosticsPanel) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FilterChip(
                            selected = state.seedMode == com.yujian.ai.backgrounddemo.model.SeedMode.DETERMINISTIC,
                            onClick = onToggleSeedMode,
                            label = { Text(state.seedMode.label) },
                            modifier = Modifier.testTag("seed_mode_toggle"),
                        )
                        if (state.activeTab == WaterTabId.TAB03) {
                            listOf(1.0f, 0.75f, 0.5f).forEach { scale ->
                                FilterChip(
                                    selected = kotlin.math.abs(params.resolutionScale - scale) < 0.05f,
                                    onClick = { onUpdateParameters { it.copy(resolutionScale = scale) } },
                                    label = { Text("Res ${scale}x") },
                                    modifier = Modifier.testTag("res_scale_${scale}"),
                                )
                            }
                        }
                        FilterChip(
                            selected = params.targetFpsCap == 30,
                            onClick = {
                                onUpdateParameters {
                                    it.copy(targetFpsCap = if (it.targetFpsCap == 30) 60 else 30)
                                }
                            },
                            label = { Text("${params.targetFpsCap} FPS") },
                            modifier = Modifier.testTag("fps_cap_toggle"),
                        )
                    }

                    // Tab03 V1/V2 version selector — real 3D renderer is selectable (no unwired code).
                    if (state.activeTab == WaterTabId.TAB03) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Tab03Version.entries.forEach { ver ->
                                FilterChip(
                                    selected = state.tab03Version == ver,
                                    onClick = { onTab03VersionChange(ver) },
                                    label = { Text(ver.label, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.testTag("tab03_ver_${ver.name}"),
                                )
                            }
                        }
                        if (state.tab03Version == Tab03Version.V2) {
                            Text(
                                text = when (state.v2FirstFrameState) {
                                    com.yujian.ai.backgrounddemo.scene3d.gl.V2FirstFrameState.SURFACE_OUTPUT_VERIFIED ->
                                        "GLES3 3D · VERIFIED · CPU ${String.format(Locale.US, "%.2f", state.v2CpuSubmitMs)}ms"
                                    com.yujian.ai.backgrounddemo.scene3d.gl.V2FirstFrameState.FAILED ->
                                        "GLES3 3D · FAILED (${state.v2StallReason ?: "已恢复兼容背景"})"
                                    else ->
                                        "GLES3 3D · ${state.v2FirstFrameState.name}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = when (state.v2FirstFrameState) {
                                    com.yujian.ai.backgrounddemo.scene3d.gl.V2FirstFrameState.SURFACE_OUTPUT_VERIFIED -> Color(0xFF00796B)
                                    com.yujian.ai.backgrounddemo.scene3d.gl.V2FirstFrameState.FAILED -> Color(0xFFB32626)
                                    else -> Color(0xFFB07119)
                                },
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Water3DDebugMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = state.v2DebugMode == mode,
                                        onClick = { onV2DebugModeChange(mode) },
                                        label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.testTag("v2_debug_${mode.name}"),
                                    )
                                }
                                FilterChip(
                                    selected = state.v2DriftEnabled,
                                    onClick = { onV2DriftChange(!state.v2DriftEnabled) },
                                    label = { Text("相机漂移", style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.testTag("v2_drift_toggle"),
                                )
                            }

                            // R06-E §05: independent-3D diagnostic — unmounts the V1 static host so
                            // V2 alone must render surface/floor/volume/caustics/bubbles.
                            Text(
                                text = "静态底图隔离（V2 独立三维诊断）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                com.yujian.ai.backgrounddemo.model.StaticBackgroundMode.entries.forEach { bgMode ->
                                    FilterChip(
                                        selected = state.staticBackgroundMode == bgMode,
                                        onClick = { onStaticBackgroundModeChange(bgMode) },
                                        label = { Text(bgMode.code, style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.testTag("static_bg_${bgMode.name}"),
                                    )
                                }
                            }

                            // Round02/03 optical sliders — each drives a real render uniform.
                            val sp = state.v2SceneParams
                            LabSliderRow("相机 FOV", sp.fovDegrees, 35f..85f,
                                "${sp.fovDegrees.toInt()}°", "v2_fov_slider") { v ->
                                onV2SceneParamChange { it.copy(fovDegrees = v) }
                            }
                            LabSliderRow("水面细节法线", sp.detailNormal, 0f..1f,
                                String.format(Locale.US, "%.2f", sp.detailNormal), "v2_detail_normal_slider") { v ->
                                onV2SceneParamChange { it.copy(detailNormal = v) }
                            }
                            LabSliderRow("Fresnel 强度", sp.fresnel, 0f..2f,
                                String.format(Locale.US, "%.2f", sp.fresnel), "v2_fresnel_slider") { v ->
                                onV2SceneParamChange { it.copy(fresnel = v) }
                            }
                            LabSliderRow("折射强度", sp.refraction, 0f..1f,
                                String.format(Locale.US, "%.2f", sp.refraction), "v2_refraction_slider") { v ->
                                onV2SceneParamChange { it.copy(refraction = v) }
                            }
                            LabSliderRow("高光", sp.specular, 0f..2f,
                                String.format(Locale.US, "%.2f", sp.specular), "v2_specular_slider") { v ->
                                onV2SceneParamChange { it.copy(specular = v) }
                            }
                            LabSliderRow("焦散强度", sp.causticsStrength, 0f..2f,
                                String.format(Locale.US, "%.2f", sp.causticsStrength), "v2_caustics_slider") { v ->
                                onV2SceneParamChange { it.copy(causticsStrength = v) }
                            }
                            LabSliderRow("水体清澈度", sp.clarity, 0.2f..3f,
                                String.format(Locale.US, "%.2f", sp.clarity), "v2_clarity_slider") { v ->
                                onV2SceneParamChange { it.copy(clarity = v) }
                            }
                            LabSliderRow("主光源强度", sp.lightIntensity, 0f..4f,
                                String.format(Locale.US, "%.2f", sp.lightIntensity), "v2_light_slider") { v ->
                                onV2SceneParamChange { it.copy(lightIntensity = v) }
                            }
                            LabSliderRow("体积光强度", sp.volumetricStrength, 0f..2f,
                                String.format(Locale.US, "%.2f", sp.volumetricStrength), "v2_volumetric_slider") { v ->
                                onV2SceneParamChange { it.copy(volumetricStrength = v) }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                listOf(1.0f, 0.75f, 0.5f, 0.25f).forEach { scale ->
                                    FilterChip(
                                        selected = kotlin.math.abs(sp.volumetricScale - scale) < 0.01f,
                                        onClick = { onV2SceneParamChange { it.copy(volumetricScale = scale) } },
                                        label = { Text("体积 ${scale}x", style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.testTag("v2_vol_scale_${scale}"),
                                    )
                                }
                            }
                            LabSliderRow("体积光采样步数", sp.volumetricSteps.toFloat(), 4f..16f,
                                "${sp.volumetricSteps} 步", "v2_vol_steps_slider") { v ->
                                onV2SceneParamChange { it.copy(volumetricSteps = v.toInt()) }
                            }
                            OutlinedButton(
                                onClick = onV2ResetScene,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 40.dp)
                                    .testTag("v2_reset_scene_button"),
                            ) { Text("恢复高保真默认参数") }
                            Button(
                                onClick = onExportV2Evidence,
                                enabled = !state.evidenceCaptureInProgress,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                                    .testTag("v2_export_evidence_button"),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Text(
                                    if (state.evidenceCaptureInProgress) "CAPTURING 15 SHOTS & EXPORTING…"
                                    else "EXPORT V2.0 EVIDENCE",
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    LabSwitchRow(
                        label = "动画时钟 (${if (params.motionEnabled) "运行" else "已暂停"})",
                        checked = params.motionEnabled,
                        testTag = "motion_switch",
                        onCheckedChange = { v -> onUpdateParameters { it.copy(motionEnabled = v) } },
                    )
                    LabSwitchRow(
                        label = "气泡生态 (活跃 ${state.telemetry.activeBubbleCount})",
                        checked = params.bubblesEnabled,
                        testTag = "bubbles_switch",
                        onCheckedChange = { v -> onUpdateParameters { it.copy(bubblesEnabled = v) } },
                    )
                    if (params.bubblesEnabled) {
                        LabSliderRow(
                            label = "气泡密度",
                            value = params.bubbleDensity,
                            range = 0f..1f,
                            display = "${params.resolvedBubbleCount(state.activeTab)} 颗",
                            testTag = "bubble_density_slider",
                            onValueChange = { v -> onUpdateParameters { it.copy(bubbleDensity = v) } },
                        )
                        LabSliderRow(
                            label = "气泡上浮速度",
                            value = params.bubbleSpeed,
                            range = 0.3f..2.0f,
                            display = String.format(Locale.US, "%.2fx", params.bubbleSpeed),
                            testTag = "bubble_speed_slider",
                            onValueChange = { v -> onUpdateParameters { it.copy(bubbleSpeed = v) } },
                        )
                    }

                    if (state.activeTab != WaterTabId.TAB01) {
                        LabSwitchRow(
                            label = "右上阳光动态调制",
                            checked = params.sunlightEnabled,
                            testTag = "sunlight_switch",
                            onCheckedChange = { v -> onUpdateParameters { it.copy(sunlightEnabled = v) } },
                        )
                        if (params.sunlightEnabled) {
                            LabSliderRow(
                                label = "阳光强度",
                                value = params.sunlightStrength,
                                range = 0f..1f,
                                display = String.format(Locale.US, "%.2f", params.sunlightStrength),
                                testTag = "sunlight_strength_slider",
                                onValueChange = { v -> onUpdateParameters { it.copy(sunlightStrength = v) } },
                            )
                        }

                        LabSwitchRow(
                            label = "底部动态焦散",
                            checked = params.causticsEnabled,
                            testTag = "caustics_switch",
                            onCheckedChange = { v -> onUpdateParameters { it.copy(causticsEnabled = v) } },
                        )
                        if (params.causticsEnabled) {
                            LabSliderRow(
                                label = "焦散强度",
                                value = params.causticsStrength,
                                range = 0f..1f,
                                display = String.format(Locale.US, "%.2f", params.causticsStrength),
                                testTag = "caustics_strength_slider",
                                onValueChange = { v -> onUpdateParameters { it.copy(causticsStrength = v) } },
                            )
                        }

                        LabSwitchRow(
                            label = "水体局部折射",
                            checked = params.refractionEnabled,
                            testTag = "refraction_switch",
                            onCheckedChange = { v -> onUpdateParameters { it.copy(refractionEnabled = v) } },
                        )
                        if (params.refractionEnabled) {
                            LabSliderRow(
                                label = "折射强度",
                                value = params.refractionStrength,
                                range = 0f..1f,
                                display = String.format(Locale.US, "%.2f", params.refractionStrength),
                                testTag = "refraction_strength_slider",
                                onValueChange = { v -> onUpdateParameters { it.copy(refractionStrength = v) } },
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = state.showDiagnosticsPanel) {
                DiagnosticsSubPanel(
                    state = state,
                    assets = assets,
                    onToggleAutoDegrade = { v -> onUpdateParameters { it.copy(autoDegradeEnabled = v) } },
                    onExportEvidence = onExportEvidence,
                )
            }
        }
    }
}

@Composable
private fun DiagnosticsSubPanel(
    state: WaterLabUiState,
    assets: GlobalWaterSceneAssets?,
    onToggleAutoDegrade: (Boolean) -> Unit,
    onExportEvidence: () -> Unit,
) {
    val t = state.telemetry
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 320.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = "渲染路径: ${t.renderPath.code}",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "Shader: ${t.shaderVariant} · 降级: ${t.degradationLevel.label} (${t.degradationTransitions}次)",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            text = String.format(
                Locale.US,
                "FPS: %.1f · P50: %.2f ms · P95: %.2f ms · Jank: %d",
                t.fps,
                t.p50FrameTimeMs,
                t.p95FrameTimeMs,
                t.jankCount,
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            text = "内存 PSS: ${t.totalPssKb / 1024} MiB · Heap: ${t.javaHeapKb / 1024} MiB · 温度: ${t.temperatureCelsius?.let { "${it}°C" } ?: "N/A"}",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            text = "母版校验: ${if (assets?.masterIdentityVerified == true) "SHA256 PASS (934x1685)" else "CHECKING"} · Clean Plate: ${if (assets?.cleanPlateVerified == true) "VERIFIED" else "CHECKING"}",
            style = MaterialTheme.typography.bodySmall,
        )

        Button(
            onClick = onExportEvidence,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("export_evidence_button"),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.secondary,
            ),
        ) {
            Icon(Icons.Rounded.Archive, contentDescription = stringResource(R.string.cd_export_evidence))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.action_export_evidence))
        }

        LabSwitchRow(
            label = "性能不足自动降级策略",
            checked = state.activeParameters.autoDegradeEnabled,
            testTag = "auto_degrade_switch",
            onCheckedChange = onToggleAutoDegrade,
        )

        state.exportMessage?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                    .padding(8.dp),
            )
        }
    }
}

@Composable
private fun LabSwitchRow(
    label: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun LabSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    display: String,
    testTag: String,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(display, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.testTag(testTag),
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
            ),
        )
    }
}
