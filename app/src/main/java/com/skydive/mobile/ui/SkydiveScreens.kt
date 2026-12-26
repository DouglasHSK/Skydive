package com.skydive.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skydive.mobile.agent.AgentUiState
import com.skydive.mobile.data.ActionSpeed
import com.skydive.mobile.data.ApiProtocol
import com.skydive.mobile.data.ModelPricingCatalog
import com.skydive.mobile.data.OperatingMode
import com.skydive.mobile.data.PerceptionMode
import com.skydive.mobile.data.ProviderPreset
import com.skydive.mobile.data.SafetyPolicy
import com.skydive.mobile.data.SettingsStore
import com.skydive.mobile.data.SkydiveSettings
import com.skydive.mobile.data.UsageSummary
import com.skydive.mobile.data.UsageTracker
import com.skydive.mobile.llm.LlmClient
import kotlinx.coroutines.launch

@Composable
fun HomeTab(
    settings: SkydiveSettings,
    agentState: AgentUiState,
    usageSummary: UsageSummary,
    accessibilityReady: Boolean,
    overlayPermissionReady: Boolean,
    micPermissionReady: Boolean,
    overlayRunning: Boolean,
    onRequestAccessibility: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onToggleOverlay: () -> Unit,
    onLaunchQuickGoal: (String) -> Unit,
    onStopAgent: () -> Unit,
    onSwitchToProviderTab: () -> Unit,
    onSwitchToControlsTab: () -> Unit
) {
    var quickPrompt by remember { mutableStateOf("") }
    val scroll = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Hero Banner
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent),
            border = BorderStroke(1.dp, SkyCyan.copy(alpha = 0.35f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            colors = listOf(Color(0xFF0E1D3B), Color(0xFF102A43), Color(0xFF1A173B))
                        )
                    )
                    .padding(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = SkyCyan,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Skydive Mobile",
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Bold,
                                color = SkyTextPrimary
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (settings.operatingMode == OperatingMode.GUIDE)
                                        SkyPurple.copy(alpha = 0.22f)
                                    else SkyCyan.copy(alpha = 0.22f)
                                )
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "${settings.operatingMode.label} · ${settings.operatingMode.zhLabel}",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (settings.operatingMode == OperatingMode.GUIDE) SkyPurple else SkyCyan
                            )
                        }
                    }

                    Text(
                        text = "語音或文字即時操控 Android 畫面，支援畫面引導標註與多 AI Provider。",
                        fontSize = 13.sp,
                        color = SkyTextMuted
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0x660A0E1A))
                            .clickable { onSwitchToProviderTab() }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Column {
                            Text(
                                text = "${settings.provider.displayName} · ${settings.model}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = SkyTextPrimary
                            )
                            Text(
                                text = if (settings.apiKey.isBlank() && settings.provider != ProviderPreset.CUSTOM)
                                    "⚠ 尚未設定 API Key（點擊設定）"
                                else "API 已設定 · ${settings.perceptionMode.zhLabel}",
                                fontSize = 11.5.sp,
                                color = if (settings.apiKey.isBlank() && settings.provider != ProviderPreset.CUSTOM)
                                    SkyAmber else SkyGreen
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.Cloud,
                            contentDescription = null,
                            tint = SkyCyan
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onToggleOverlay,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (overlayRunning) SkySurfaceVariant else SkyCyan,
                                contentColor = if (overlayRunning) SkyTextPrimary else Color(0xFF041421)
                            )
                        ) {
                            Icon(
                                imageVector = if (overlayRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (overlayRunning) "關閉懸浮列" else "啟動 Skydive 懸浮列",
                                fontWeight = FontWeight.Bold
                            )
                        }

                        if (agentState.isRunning) {
                            Button(
                                onClick = onStopAgent,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = SkyRed)
                            ) {
                                Text("STOP", fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                    }
                }
            }
        }

        // AI Token & Cost Summary Card
        SectionCard(
            title = "AI 用量與費用 (Token & Cost)",
            trailing = {
                Text(
                    text = "明細 →",
                    fontSize = 12.sp,
                    color = SkyCyan,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { onSwitchToControlsTab() }
                )
            }
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                UsageMetricTile(
                    modifier = Modifier.weight(1f),
                    title = "今次任務",
                    tokens = usageSummary.sessionTotalTokens,
                    costUsd = usageSummary.sessionCostUsd,
                    calls = usageSummary.sessionCalls,
                    accent = SkyCyan
                )
                UsageMetricTile(
                    modifier = Modifier.weight(1f),
                    title = "今日用量",
                    tokens = usageSummary.todayTotalTokens,
                    costUsd = usageSummary.todayCostUsd,
                    calls = usageSummary.todayCalls,
                    accent = SkyGreen
                )
                UsageMetricTile(
                    modifier = Modifier.weight(1f),
                    title = "累計總計",
                    tokens = usageSummary.lifetimeTotalTokens,
                    costUsd = usageSummary.totalCostUsd,
                    calls = usageSummary.totalCalls,
                    accent = SkyPurple
                )
            }
            if (usageSummary.totalCachedTokens > 0L) {
                Text(
                    text = "Cache Hit 命中：${ModelPricingCatalog.formatTokens(usageSummary.totalCachedTokens)} tokens（已按快取優惠價計算）",
                    fontSize = 11.5.sp,
                    color = SkyGreen
                )
            }
        }

        // Permissions Checklist
        SectionCard(title = "權限設定 (Setup Checklist)") {
            PermissionRow(
                title = "1. 無障礙服務 (Accessibility)",
                subtitle = "讀取螢幕畫面、執行點擊/輸入/滑動手勢",
                granted = accessibilityReady,
                actionText = "開啟",
                onClick = onRequestAccessibility
            )
            if (!accessibilityReady) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(SkyAmber.copy(alpha = 0.12f))
                        .clickable { onOpenAppInfo() }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "若顯示「受限制設定」灰色無法開啟，請先點此進 App 資訊 → 右上角 ⋮ → 允許受限制設定",
                        fontSize = 11.5.sp,
                        color = SkyAmber,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("前往 →", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = SkyAmber)
                }
            }
            PermissionRow(
                title = "2. 懸浮視窗權限 (Overlay)",
                subtitle = "顯示頂部 Skydive 控制列、游標動畫及引導標註",
                granted = overlayPermissionReady,
                actionText = "授權",
                onClick = onRequestOverlayPermission
            )
            PermissionRow(
                title = "3. 麥克風權限 (Voice · 可選)",
                subtitle = "支援廣東話 / 普通話 / 英文語音操控",
                granted = micPermissionReady,
                actionText = "授權",
                onClick = onRequestMicPermission
            )
        }

        // Quick Task Launcher
        SectionCard(title = "快速指令 (Quick Launch)") {
            OutlinedTextField(
                value = quickPrompt,
                onValueChange = { quickPrompt = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("例如：打開設定並開啟深色模式", color = SkyTextMuted, fontSize = 13.sp) },
                singleLine = false,
                maxLines = 3,
                shape = RoundedCornerShape(14.dp),
                colors = skydiveFieldColors()
            )

            val examples = listOf(
                "打開設定並查看電量",
                "打開 YouTube 搜尋 Lo-fi 音樂",
                "圈出畫面上最重要的按鈕並解釋"
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                examples.forEach { sample ->
                    FilterChip(
                        selected = false,
                        onClick = { quickPrompt = sample },
                        label = { Text(sample, fontSize = 11.5.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = SkySurfaceVariant,
                            labelColor = SkyTextPrimary
                        )
                    )
                }
            }

            Button(
                onClick = {
                    if (quickPrompt.isNotBlank()) {
                        onLaunchQuickGoal(quickPrompt.trim())
                    }
                },
                enabled = quickPrompt.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SkyCyan, contentColor = Color(0xFF041421))
            ) {
                Text("交給 Skydive 執行", fontWeight = FontWeight.Bold)
            }

            Text(
                text = "狀態：${agentState.statusLine}",
                fontSize = 12.sp,
                color = SkyTextMuted
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProviderTab(
    settings: SkydiveSettings,
    settingsStore: SettingsStore,
    usageTracker: UsageTracker,
    llmClient: LlmClient
) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var showKey by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<LlmClient.ConnectionTestResult?>(null) }
    var lastTestCostUsd by remember { mutableStateOf(0.0) }

    var customInText by remember(settings.provider, settings.model) {
        mutableStateOf(settings.customInputPricePerMillion?.toString() ?: "")
    }
    var customOutText by remember(settings.provider, settings.model) {
        mutableStateOf(settings.customOutputPricePerMillion?.toString() ?: "")
    }

    val activePricing = remember(
        settings.provider,
        settings.model,
        settings.customInputPricePerMillion,
        settings.customOutputPricePerMillion
    ) {
        ModelPricingCatalog.resolvePricing(
            provider = settings.provider,
            model = settings.model,
            customInputPerMillion = settings.customInputPricePerMillion,
            customOutputPerMillion = settings.customOutputPricePerMillion
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SectionCard(title = "選擇 AI Provider (預設 DeepSeek)") {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ProviderPreset.entries.forEach { preset ->
                    val selected = settings.provider == preset
                    FilterChip(
                        selected = selected,
                        onClick = {
                            settingsStore.selectProviderPreset(preset)
                            testResult = null
                        },
                        label = {
                            Text(
                                preset.displayName,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = SkyCyan.copy(alpha = 0.25f),
                            selectedLabelColor = SkyCyan,
                            containerColor = SkySurfaceVariant,
                            labelColor = SkyTextPrimary
                        )
                    )
                }
            }

            Text(
                text = "DeepSeek 預設使用 deepseek-flash（DeepSeek V4.1 Flash 原生多模態視覺模型），亦支援 OpenRouter、OpenAI、Anthropic Claude、Google Gemini、SiliconFlow 或自訂 Ollama / vLLM。",
                fontSize = 12.sp,
                color = SkyTextMuted
            )
        }

        SectionCard(title = "API 連線設定") {
            OutlinedTextField(
                value = settings.apiKey,
                onValueChange = { v -> settingsStore.update { it.copy(apiKey = v) } },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("API Key") },
                placeholder = { Text(settings.provider.apiKeyHint, fontSize = 12.sp) },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(
                            imageVector = if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = "Toggle key visibility",
                            tint = SkyTextMuted
                        )
                    }
                },
                shape = RoundedCornerShape(14.dp),
                colors = skydiveFieldColors()
            )

            OutlinedTextField(
                value = settings.baseUrl,
                onValueChange = { v -> settingsStore.update { it.copy(baseUrl = v) } },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Base URL") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = skydiveFieldColors()
            )

            OutlinedTextField(
                value = settings.model,
                onValueChange = { v -> settingsStore.update { it.copy(model = v) } },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Model ID") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = skydiveFieldColors()
            )

            if (settings.provider.suggestedModels.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    settings.provider.suggestedModels.forEach { m ->
                        FilterChip(
                            selected = settings.model == m,
                            onClick = { settingsStore.update { it.copy(model = m) } },
                            label = { Text(m, fontSize = 11.5.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = SkyCyan.copy(alpha = 0.22f),
                                selectedLabelColor = SkyCyan,
                                containerColor = SkySurfaceVariant,
                                labelColor = SkyTextMuted
                            )
                        )
                    }
                }
            }

            // Active Pricing Preview Box
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(SkySurfaceVariant)
                    .padding(12.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "計費單價 · ${activePricing.note}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SkyCyan
                    )
                    Text(
                        text = "Input \$${activePricing.inputPerMillionUsd}/1M (Cache \$${activePricing.cachedInputPerMillionUsd}) · Output \$${activePricing.outputPerMillionUsd}/1M",
                        fontSize = 11.5.sp,
                        color = SkyTextMuted
                    )
                }
            }

            // Optional custom USD/1M rate override
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = customInText,
                    onValueChange = { v ->
                        customInText = v
                        settingsStore.update { it.copy(customInputPricePerMillion = v.toDoubleOrNull()) }
                    },
                    modifier = Modifier.weight(1f),
                    label = { Text("自訂 Input \$/1M", fontSize = 11.sp) },
                    placeholder = { Text("留空用預設", fontSize = 11.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(12.dp),
                    colors = skydiveFieldColors()
                )
                OutlinedTextField(
                    value = customOutText,
                    onValueChange = { v ->
                        customOutText = v
                        settingsStore.update { it.copy(customOutputPricePerMillion = v.toDoubleOrNull()) }
                    },
                    modifier = Modifier.weight(1f),
                    label = { Text("自訂 Output \$/1M", fontSize = 11.sp) },
                    placeholder = { Text("留空用預設", fontSize = 11.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(12.dp),
                    colors = skydiveFieldColors()
                )
            }

            // Protocol & Perception Mode
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ApiProtocol.entries.forEach { proto ->
                    FilterChip(
                        selected = settings.protocol == proto,
                        onClick = { settingsStore.update { it.copy(protocol = proto) } },
                        label = {
                            Text(
                                if (proto == ApiProtocol.OPENAI_COMPAT) "OpenAI-Compat" else "Anthropic API",
                                fontSize = 12.sp
                            )
                        }
                    )
                }
            }

            Text("螢幕感知模式 (Perception)", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = SkyTextPrimary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PerceptionMode.entries.forEach { pm ->
                    FilterChip(
                        selected = settings.perceptionMode == pm,
                        onClick = { settingsStore.update { it.copy(perceptionMode = pm) } },
                        label = { Text(pm.zhLabel, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = SkyCyan.copy(alpha = 0.25f),
                            selectedLabelColor = SkyCyan,
                            containerColor = SkySurfaceVariant,
                            labelColor = SkyTextPrimary
                        )
                    )
                }
            }

            Button(
                onClick = {
                    testing = true
                    testResult = null
                    scope.launch {
                        val currentSettings = settingsStore.settings.value
                        val res = llmClient.testConnection(currentSettings)
                        if (res.success && res.usage.totalTokens > 0L) {
                            lastTestCostUsd = usageTracker.recordCall(currentSettings, res.usage)
                        } else {
                            lastTestCostUsd = 0.0
                        }
                        testResult = res
                        testing = false
                    }
                },
                enabled = !testing,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SkyCyan, contentColor = Color(0xFF041421))
            ) {
                if (testing) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color(0xFF041421))
                    Spacer(Modifier.width(8.dp))
                    Text("測試連線中…", fontWeight = FontWeight.Bold)
                } else {
                    Text("測試 API 連線 (Test Connection)", fontWeight = FontWeight.Bold)
                }
            }

            testResult?.let { res ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (res.success) SkyGreen.copy(alpha = 0.16f) else SkyRed.copy(alpha = 0.16f))
                        .padding(12.dp)
                ) {
                    val tokenSuffix = if (res.success && res.usage.totalTokens > 0L) {
                        "\n用量：${res.usage.inputTokens} in + ${res.usage.outputTokens} out = ${res.usage.totalTokens} tok (${ModelPricingCatalog.formatUsd(lastTestCostUsd)})"
                    } else {
                        ""
                    }
                    Text(
                        text = if (res.success) "✓ 連線成功 (${res.latencyMs}ms): ${res.detail}$tokenSuffix"
                        else "✕ 連線失敗 (${res.latencyMs}ms): ${res.detail}",
                        fontSize = 12.sp,
                        color = if (res.success) SkyGreen else SkyRed
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControlsTab(
    settings: SkydiveSettings,
    settingsStore: SettingsStore,
    agentState: AgentUiState,
    usageSummary: UsageSummary,
    onResetUsage: () -> Unit
) {
    val scroll = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Per-Model Usage Breakdown
        SectionCard(
            title = "AI 模型用量與費用明細 (Usage & Cost)",
            trailing = {
                if (usageSummary.totalCalls > 0) {
                    TextButton(onClick = onResetUsage) {
                        Text("重設統計", fontSize = 12.sp, color = SkyRed)
                    }
                }
            }
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                UsageMetricTile(
                    modifier = Modifier.weight(1f),
                    title = "今次任務",
                    tokens = usageSummary.sessionTotalTokens,
                    costUsd = usageSummary.sessionCostUsd,
                    calls = usageSummary.sessionCalls,
                    accent = SkyCyan
                )
                UsageMetricTile(
                    modifier = Modifier.weight(1f),
                    title = "今日總計",
                    tokens = usageSummary.todayTotalTokens,
                    costUsd = usageSummary.todayCostUsd,
                    calls = usageSummary.todayCalls,
                    accent = SkyGreen
                )
                UsageMetricTile(
                    modifier = Modifier.weight(1f),
                    title = "歷史累計",
                    tokens = usageSummary.lifetimeTotalTokens,
                    costUsd = usageSummary.totalCostUsd,
                    calls = usageSummary.totalCalls,
                    accent = SkyPurple
                )
            }

            if (usageSummary.perModel.isEmpty()) {
                Text(
                    text = "尚未有 API 呼叫紀錄。執行任務或按「測試 API 連線」後即會自動統計 Token 與費用。",
                    fontSize = 12.sp,
                    color = SkyTextMuted
                )
            } else {
                usageSummary.perModel.forEach { rec ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(SkySurfaceVariant)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${rec.providerName} · ${rec.modelName}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = SkyTextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${ModelPricingCatalog.formatUsd(rec.costUsd)} (${ModelPricingCatalog.formatHkd(rec.costUsd)})",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = SkyGreen
                            )
                        }
                        val cacheNote = if (rec.cachedInputTokens > 0L) {
                            " (含 Cache ${ModelPricingCatalog.formatTokens(rec.cachedInputTokens)})"
                        } else {
                            ""
                        }
                        Text(
                            text = "${rec.calls} 次呼叫 · Input ${ModelPricingCatalog.formatTokens(rec.inputTokens)}$cacheNote · Output ${ModelPricingCatalog.formatTokens(rec.outputTokens)} · 合計 ${ModelPricingCatalog.formatTokens(rec.totalTokens)} tok",
                            fontSize = 11.5.sp,
                            color = SkyTextMuted
                        )
                    }
                }
            }
        }

        SectionCard(title = "操作模式與速度 (Skydive Controls)") {
            Text("模式 (Operating Mode)", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OperatingMode.entries.forEach { m ->
                    FilterChip(
                        selected = settings.operatingMode == m,
                        onClick = { settingsStore.update { it.copy(operatingMode = m) } },
                        label = { Text("${m.label} · ${m.zhLabel}", fontSize = 12.sp) }
                    )
                }
            }

            Text("動作速度 (Action Speed)", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionSpeed.entries.forEach { sp ->
                    FilterChip(
                        selected = settings.actionSpeed == sp,
                        onClick = { settingsStore.update { it.copy(actionSpeed = sp) } },
                        label = { Text(sp.zhLabel, fontSize = 12.sp) }
                    )
                }
            }

            Text("安全審核 (Safety Guard)", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SafetyPolicy.entries.forEach { pol ->
                    FilterChip(
                        selected = settings.safetyPolicy == pol,
                        onClick = { settingsStore.update { it.copy(safetyPolicy = pol) } },
                        label = { Text(pol.zhLabel, fontSize = 12.sp) }
                    )
                }
            }

            Text("單次任務最大步數: ${settings.maxSteps}", fontSize = 12.5.sp, color = SkyTextMuted)
            Slider(
                value = settings.maxSteps.toFloat(),
                onValueChange = { v -> settingsStore.update { it.copy(maxSteps = v.toInt()) } },
                valueRange = 5f..40f
            )
        }

        SectionCard(title = "語音與緊急停止 (Voice & Takeover)") {
            val languages = listOf(
                "zh-HK" to "廣東話 (HK)",
                "zh-TW" to "繁體中文 (TW)",
                "zh-CN" to "普通話 (CN)",
                "en-US" to "English"
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                languages.forEach { (code, label) ->
                    FilterChip(
                        selected = settings.voiceLanguage == code,
                        onClick = { settingsStore.update { it.copy(voiceLanguage = code) } },
                        label = { Text(label, fontSize = 12.sp) }
                    )
                }
            }

            val timeoutLabel = if (settings.micIdleTimeoutSeconds == 0) {
                "手動關閉（永不自動關閉）"
            } else {
                "執行完成後 ${settings.micIdleTimeoutSeconds} 秒無語音輸入自動關閉"
            }
            Text(
                text = "麥克風持續待機時間：$timeoutLabel",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = SkyTextPrimary
            )
            Text(
                text = "開啟 🎤 後不會講完一次就關閉，會保持待機方便連續發令或中途叫停。",
                fontSize = 11.5.sp,
                color = SkyTextMuted
            )
            val presets = listOf(5 to "5秒", 10 to "10秒", 15 to "15秒", 30 to "30秒", 60 to "60秒", 0 to "手動關閉")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEach { (sec, label) ->
                    FilterChip(
                        selected = settings.micIdleTimeoutSeconds == sec,
                        onClick = { settingsStore.update { it.copy(micIdleTimeoutSeconds = sec) } },
                        label = { Text(label, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = SkyCyan.copy(alpha = 0.25f),
                            selectedLabelColor = SkyCyan,
                            containerColor = SkySurfaceVariant,
                            labelColor = SkyTextPrimary
                        )
                    )
                }
            }
            if (settings.micIdleTimeoutSeconds > 0) {
                Slider(
                    value = settings.micIdleTimeoutSeconds.toFloat(),
                    onValueChange = { v ->
                        settingsStore.update { it.copy(micIdleTimeoutSeconds = v.toInt().coerceIn(5, 120)) }
                    },
                    valueRange = 5f..120f
                )
            }

            ToggleRow(
                title = "語音播報回覆 (TTS)",
                subtitle = "完成步驟或引導時讀出簡短語音提示",
                checked = settings.speakReplies,
                onCheckedChange = { c -> settingsStore.update { it.copy(speakReplies = c) } }
            )
            ToggleRow(
                title = "音量減鍵即時急停 (Kill Switch)",
                subtitle = "執行時按一下音量減鍵立刻接管控制權",
                checked = settings.volumeDownKillSwitch,
                onCheckedChange = { c -> settingsStore.update { it.copy(volumeDownKillSwitch = c) } }
            )
        }

        SectionCard(title = "自訂指令 (Custom Instructions)") {
            OutlinedTextField(
                value = settings.customInstructions,
                onValueChange = { v -> settingsStore.update { it.copy(customInstructions = v) } },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("例如：永遠用繁體中文回覆；WhatsApp 傳訊息前先確認。", fontSize = 12.sp, color = SkyTextMuted) },
                minLines = 2,
                maxLines = 5,
                shape = RoundedCornerShape(14.dp),
                colors = skydiveFieldColors()
            )
        }

        SectionCard(title = "最近執行紀錄 (Session Activity)") {
            if (agentState.logs.isEmpty()) {
                Text("尚未有執行紀錄。", fontSize = 12.5.sp, color = SkyTextMuted)
            } else {
                agentState.logs.reversed().take(15).forEach { entry ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(SkySurfaceVariant)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Step ${entry.stepNumber} · ${entry.actionSummary}",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (entry.success) SkyCyan else SkyRed,
                                modifier = Modifier.weight(1f)
                            )
                            if (entry.inputTokens > 0L || entry.outputTokens > 0L) {
                                Text(
                                    text = "${ModelPricingCatalog.formatTokens(entry.inputTokens + entry.outputTokens)}t · ${ModelPricingCatalog.formatUsd(entry.costUsd)}",
                                    fontSize = 11.sp,
                                    color = SkyGreen,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                        if (entry.message.isNotBlank()) {
                            Text(entry.message, fontSize = 12.sp, color = SkyTextPrimary)
                        }
                        if (entry.thought.isNotBlank()) {
                            Text(entry.thought, fontSize = 11.sp, color = SkyTextMuted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UsageMetricTile(
    modifier: Modifier = Modifier,
    title: String,
    tokens: Long,
    costUsd: Double,
    calls: Int,
    accent: Color
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(SkySurfaceVariant)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(title, fontSize = 11.sp, color = SkyTextMuted)
        Text(
            text = ModelPricingCatalog.formatUsd(costUsd),
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Bold,
            color = accent
        )
        Text(
            text = ModelPricingCatalog.formatHkd(costUsd),
            fontSize = 11.sp,
            color = SkyTextPrimary
        )
        Text(
            text = "${ModelPricingCatalog.formatTokens(tokens)} tok · ${calls}次",
            fontSize = 10.5.sp,
            color = SkyTextMuted
        )
    }
}

@Composable
private fun SectionCard(
    title: String,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = SkySurface),
        border = BorderStroke(1.dp, Color(0xFF1E293B))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = SkyTextPrimary
                )
                trailing?.invoke()
            }
            content()
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    actionText: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SkySurfaceVariant)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (granted) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = null,
            tint = if (granted) SkyGreen else SkyAmber,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = SkyTextPrimary)
            Text(subtitle, fontSize = 11.5.sp, color = SkyTextMuted)
        }
        if (!granted) {
            Spacer(Modifier.width(8.dp))
            OutlinedButton(
                onClick = onClick,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, SkyCyan)
            ) {
                Text(actionText, fontSize = 12.sp, color = SkyCyan)
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = SkyTextPrimary)
            Text(subtitle, fontSize = 11.5.sp, color = SkyTextMuted)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun skydiveFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = SkyCyan,
    unfocusedBorderColor = Color(0xFF334155),
    focusedTextColor = SkyTextPrimary,
    unfocusedTextColor = SkyTextPrimary,
    focusedLabelColor = SkyCyan,
    unfocusedLabelColor = SkyTextMuted
)
