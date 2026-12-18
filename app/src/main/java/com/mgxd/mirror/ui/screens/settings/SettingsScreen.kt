package com.mgxd.mirror.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import android.widget.Toast
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mgxd.mirror.ui.MainViewModel

/**
 * 设置界面：AI 服务配置（API 地址、Key、模型、参数）。
 * API Key 将加密存储于 Keystore。
 */
@Composable
fun SettingsScreen(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    val config by viewModel.apiConfigState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val profile by viewModel.profile.collectAsStateWithLifecycle()

    // 局域网共享记录（全屏子页）
    var showGuestChat by remember { mutableStateOf(false) }
    // 「另一个我」昵称草稿
    var mirrorNameDraft by remember { mutableStateOf("") }
    androidx.compose.runtime.LaunchedEffect(profile?.mirrorName) {
        mirrorNameDraft = profile?.mirrorName.orEmpty().ifBlank { "另一个我" }
    }

    if (showGuestChat) {
        GuestChatScreen(viewModel = viewModel, modifier = modifier, onBack = { showGuestChat = false })
        return
    }

    var baseUrl by remember { mutableStateOf(config.baseUrl) }
    var apiKey by remember { mutableStateOf("") }
    var model by remember { mutableStateOf(config.model) }
    var visionModel by remember { mutableStateOf(config.visionModel) }
    var maxTokens by remember { mutableStateOf(config.maxTokens.toString()) }
    var temperature by remember { mutableStateOf(config.temperature.toString()) }
    var enableFallback by remember { mutableStateOf(config.enableFallback) }
    // ---- v2.1 新增草稿 ----
    var thinkingEnabled by remember { mutableStateOf(config.thinkingEnabled) }
    var webSearchEnabled by remember { mutableStateOf(config.webSearchEnabled) }
    var contextBudget by remember { mutableStateOf(config.contextBudget.toString()) }
    var priceHit by remember { mutableStateOf(if (config.priceHit > 0f) config.priceHit.toString() else "") }
    var priceMiss by remember { mutableStateOf(if (config.priceMiss > 0f) config.priceMiss.toString() else "") }
    var priceOut by remember { mutableStateOf(if (config.priceOut > 0f) config.priceOut.toString() else "") }

    // 配置加载后同步到表单
    androidx.compose.runtime.LaunchedEffect(config) {
        baseUrl = config.baseUrl
        model = config.model
        visionModel = config.visionModel
        maxTokens = config.maxTokens.toString()
        temperature = config.temperature.toString()
        enableFallback = config.enableFallback
        thinkingEnabled = config.thinkingEnabled
        webSearchEnabled = config.webSearchEnabled
        contextBudget = config.contextBudget.toString()
        priceHit = if (config.priceHit > 0f) config.priceHit.toString() else ""
        priceMiss = if (config.priceMiss > 0f) config.priceMiss.toString() else ""
        priceOut = if (config.priceOut > 0f) config.priceOut.toString() else ""
    }

    // v2.1：用量统计（进入设置页时刷新）
    androidx.compose.runtime.LaunchedEffect(Unit) { viewModel.loadUsageStats() }
    val usageToday by viewModel.usageToday.collectAsStateWithLifecycle()
    val usageWeek by viewModel.usageWeek.collectAsStateWithLifecycle()
    val usageAll by viewModel.usageAll.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            text = "AI 服务配置",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = "默认内置 DeepSeek（deepseek-chat），可自由切换任意 OpenAI 兼容接口",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 4.dp)
        )

        Spacer(Modifier.height(16.dp))

        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = { Text("API 地址 (Base URL)") },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            label = { Text("API Key") },
            placeholder = { Text("已加密保存，留空则保持不变") },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = model,
            onValueChange = { model = it },
            label = { Text("模型名称") },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = visionModel,
            onValueChange = { visionModel = it },
            label = { Text("视觉模型（发送图片时使用）") },
            placeholder = { Text("deepseek-flash") },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(12.dp))

        // v2.1：上下文 token 预算
        OutlinedTextField(
            value = contextBudget,
            onValueChange = { contextBudget = it.filter { c -> c.isDigit() }.take(7) },
            label = { Text("上下文预算（tokens，默认 32000）") },
            placeholder = { Text("32000") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = "一次请求最多带多少上下文。系统会自动分配：画像 > 摘要 > 记忆 > 近期对话；超出时丢弃最早的消息并滚动摘要",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = maxTokens,
                onValueChange = { maxTokens = it },
                label = { Text("最大 Token") },
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(12.dp))
            OutlinedTextField(
                value = temperature,
                onValueChange = { temperature = it },
                label = { Text("温度") },
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(12.dp))

        // 说明：v2.0 起移除本地兜底回复（无网时统一提示，不伪造回复）
        Column {
            Text(
                "无网时不再伪造回复",
                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
            )
            Text(
                "接口不通时输入框提示「另一个我当前不在线哦~」，你发的那条会标红，可一键重发",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(16.dp))

        // ---- v2.1：思考模式 ----
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "思考模式",
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
                )
                Text(
                    "开启后模型先思考再回答（reasoning_content）。仅 DeepSeek 模型生效，耗 token 更多",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = thinkingEnabled,
                onCheckedChange = { thinkingEnabled = it }
            )
        }

        Spacer(Modifier.height(12.dp))

        // ---- v2.1：联网搜索（DeepSeek 服务端工具） ----
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "联网搜索（DeepSeek 服务端）",
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
                )
                Text(
                    "声明 deepseek_web_search：思考开=深度思考搜索，思考关=普通联网搜索；是否搜由模型判断。需模型为 deepseek-flash。工具本身不计费，只算 token",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = webSearchEnabled,
                onCheckedChange = { webSearchEnabled = it }
            )
        }

        Spacer(Modifier.height(16.dp))

        // ---- v2.1：自定义计价 ----
        Text(
            text = "自定义计价（元 / 百万 tokens，留空＝DeepSeek 官方价）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = priceHit,
                onValueChange = { priceHit = it.filter { c -> c.isDigit() || c == '.' }.take(6) },
                label = { Text("缓存命中") },
                placeholder = { Text("官方") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = priceMiss,
                onValueChange = { priceMiss = it.filter { c -> c.isDigit() || c == '.' }.take(6) },
                label = { Text("未命中") },
                placeholder = { Text("官方") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = priceOut,
                onValueChange = { priceOut = it.filter { c -> c.isDigit() || c == '.' }.take(6) },
                label = { Text("输出") },
                placeholder = { Text("官方") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(24.dp))

        Button(
            onClick = {
                viewModel.saveApiConfig(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    model = model,
                    maxTokens = maxTokens.toIntOrNull() ?: 1024,
                    temperature = temperature.toFloatOrNull() ?: 0.8f,
                    enableFallback = enableFallback,
                    visionModel = visionModel,
                    thinkingEnabled = thinkingEnabled,
                    webSearchEnabled = webSearchEnabled,
                    contextBudget = contextBudget.toIntOrNull() ?: 32000,
                    priceHit = priceHit.toFloatOrNull() ?: 0f,
                    priceMiss = priceMiss.toFloatOrNull() ?: 0f,
                    priceOut = priceOut.toFloatOrNull() ?: 0f
                )
                Toast.makeText(
                    context,
                    "配置已保存（API Key 已加密存储）",
                    Toast.LENGTH_SHORT
                ).show()
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("保存配置")
        }

        Spacer(Modifier.height(24.dp))

        // ---- v2.1：用量统计（缓存命中率 / 消费） ----
        Text(
            text = "用量统计（DeepSeek）",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "按每次请求返回的 usage 统计；费用按 DeepSeek 官方价（高峰/空闲自动区分）估算",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            UsageStatCard("今日", usageToday, Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            UsageStatCard("近 7 天", usageWeek, Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            UsageStatCard("累计", usageAll, Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { viewModel.loadUsageStats() },
                modifier = Modifier.weight(1f)
            ) { Text("刷新统计") }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { viewModel.clearUsageStats() },
                modifier = Modifier.weight(1f)
            ) { Text("清空统计") }
        }

        Spacer(Modifier.height(24.dp))

        // ---- 主动消息程度 ----
        val profile by viewModel.profile.collectAsStateWithLifecycle()
        Text(
            text = "主动社交",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "「另一个我」主动找你聊天的频率（每天 1-3 条，深夜不打扰）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        val level = profile?.activeLevel ?: 2
        listOf(
            0 to "关闭",
            1 to "低调（每天约1条）",
            2 to "适中（每天约2条）",
            3 to "热情（每天约3条）"
        ).forEach { (v, label) ->
            Button(
                onClick = { viewModel.setActiveLevel(v) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                enabled = level != v
            ) {
                Text(label)
            }
        }

        Spacer(Modifier.height(20.dp))

        // ---- 主动追问开关 ----
        Text(
            text = "主动追问",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "听到陌生细节时主动追问",
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
                )
                Text(
                    "如「学校在哪」「你朋友是谁」——先回复再追问，答案会记住",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = profile?.askEnabled ?: true,
                onCheckedChange = { viewModel.setAskEnabled(it) }
            )
        }

        Spacer(Modifier.height(20.dp))

        // ---- 细节记忆管理 ----
        Text(
            text = "细节记忆",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "「另一个我」会记住你提过的小事并在聊天中自然提及。全部仅存本地。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                viewModel.clearFacts()
                Toast.makeText(context, "已清空所有记忆", Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("清空记忆库（不可恢复）")
        }

        Spacer(Modifier.height(16.dp))

        // ---- 数据管理 / 隐私（条目 3、15、17） ----
        Text(
            text = "数据与隐私",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(8.dp))

        Button(
            onClick = { viewModel.exportChats() },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("导出聊天记录到 Download")
        }

        Spacer(Modifier.height(6.dp))

        val importLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                try {
                    val text = context.contentResolver.openInputStream(uri)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (text.isBlank()) {
                        Toast.makeText(context, "文件是空的", Toast.LENGTH_SHORT).show()
                    } else {
                        viewModel.importChats(text)
                    }
                } catch (e: Exception) {
                    Toast.makeText(context, "读取失败：${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
        Button(
            onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("从文件导入聊天记录")
        }

        Spacer(Modifier.height(12.dp))

        // ---- 全量备份 / 恢复（含画像、聊天、记忆库、日程、日记、API 配置） ----
        Button(
            onClick = { viewModel.backupAllData() },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("备份全部数据到 Download")
        }
        Text(
            text = "生成 自己-备份-时间.db，内含画像、聊天记录、记忆库、日程、日记和 API 配置",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = 6.dp)
        )

        val restoreLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                try {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    if (bytes == null || bytes.isEmpty()) {
                        Toast.makeText(context, "文件读取失败或为空", Toast.LENGTH_SHORT).show()
                    } else {
                        viewModel.restoreFromBackup(bytes)
                    }
                } catch (e: Exception) {
                    Toast.makeText(context, "读取失败：${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
        Button(
            onClick = { restoreLauncher.launch(arrayOf("*/*")) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("从备份文件恢复数据")
        }
        Text(
            text = "会用备份覆盖当前数据（当前库会自动留一份 .before-restore 备份），恢复后需重启应用",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )

        Spacer(Modifier.height(12.dp))

        // ---- 局域网共享 ----
        Spacer(Modifier.height(16.dp))
        Text(
            text = "局域网共享",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(8.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = mirrorNameDraft,
                onValueChange = { if (it.length <= 12) mirrorNameDraft = it },
                label = { Text("「另一个我」的昵称") },
                placeholder = { Text("另一个我") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { viewModel.setMirrorName(mirrorNameDraft) },
                enabled = mirrorNameDraft.isNotBlank()
            ) {
                Text("保存")
            }
        }
        Text(
            text = "访客打开网页时，聊天标题和对方气泡上显示的就是这个名字",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = 8.dp)
        )

        // 局域网共享（N2）
        val lanRunning by viewModel.lanRunning.collectAsStateWithLifecycle()
        androidx.compose.runtime.LaunchedEffect(Unit) { viewModel.refreshLanState() }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "局域网共享聊天",
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
                )
                Text(
                    text = "同一 Wi-Fi 下，其他设备用浏览器打开地址就能和「另一个我」聊天（首次需填昵称）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = lanRunning,
                onCheckedChange = { viewModel.toggleLanShare(it) }
            )
        }
        if (lanRunning) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "访问地址：" + viewModel.lanAddress(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        Spacer(Modifier.height(8.dp))

        // 查看访客聊天记录
        Button(
            onClick = { showGuestChat = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("查看局域网共享聊天记录")
        }
        Text(
            text = "访客对话不进你的主聊天列表，只在这里单独留档（仅存本地）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )

        Spacer(Modifier.height(12.dp))

        // 人格锁定
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "人格锁定",
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
                )
                Text(
                    text = "学习进度 ≥ 80% 可开启。开启后不再学习、不写记忆库、不更新画像",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = profile?.personaLocked ?: false,
                onCheckedChange = { viewModel.setPersonaLocked(it) }
            )
        }

        Spacer(Modifier.height(12.dp))

        // 隐私锁 PIN
        var pinDraft by remember { mutableStateOf("") }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = pinDraft,
                onValueChange = { pinDraft = it.filter { c -> c.isDigit() }.take(4) },
                label = { Text(if (profile?.lockPin.isNullOrBlank()) "隐私锁 PIN（4 位，可选）" else "已设置 PIN，留空可清除") },
                modifier = Modifier.weight(1f),
                singleLine = true
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = {
                viewModel.setLockPin(pinDraft)
                pinDraft = ""
            }) {
                Text("保存")
            }
        }

        viewModel.dataMessage.collectAsStateWithLifecycle().value?.let { msg ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        Spacer(Modifier.height(16.dp))

        // ---- 连接自检 ----
        val testResult by viewModel.testResult.collectAsStateWithLifecycle()
        Button(
            onClick = { viewModel.testConnection() },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("测试连接")
        }
        if (testResult != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = testResult.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = if (testResult?.startsWith("✅") == true)
                    MaterialTheme.colorScheme.primary
                else
                    MaterialTheme.colorScheme.error
            )
        }

        Spacer(Modifier.height(16.dp))

        Text(
            text = "🔒 安全说明：API Key 使用 Android Keystore 加密存储，聊天记录仅保存在本地。发送给 AI 的内容会先经过脱敏处理。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** v2.1：用量统计卡片 */
@Composable
private fun UsageStatCard(
    title: String,
    totals: com.mgxd.mirror.data.db.dao.UsageTotals,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.padding(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = fmtCost(totals.cost),
            style = MaterialTheme.typography.titleSmall
        )
        Text(
            text = "命中率 ${"%.0f".format(totals.hitRate * 100)}%",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "入 ${fmtTokens(totals.promptTokens)} / 出 ${fmtTokens(totals.outTokens)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = if (totals.searchCount > 0) "${totals.calls} 次 · 搜 ${totals.searchCount}" else "${totals.calls} 次调用",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun fmtTokens(n: Long): String = when {
    n >= 10_000 -> "%.1f万".format(n / 10000.0)
    n >= 1_000 -> "%.1fk".format(n / 1000.0)
    else -> n.toString()
}

private fun fmtCost(c: Double): String = when {
    c >= 1.0 -> "¥%.2f".format(c)
    c >= 0.01 -> "¥%.4f".format(c)
    else -> "¥%.5f".format(c)
}