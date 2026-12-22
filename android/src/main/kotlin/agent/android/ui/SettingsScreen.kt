package agent.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import agent.android.AgentViewModel
import agent.providers.ApiKeys

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onClose: () -> Unit, vm: AgentViewModel = viewModel()) {
    BackHandler { onClose() }
    val context = LocalContext.current
    var provider by remember { mutableStateOf(vm.providerId) }
    var model by remember { mutableStateOf(vm.modelId) }
    var ctxLen by remember { mutableStateOf(vm.contextLength) }
    var temperature by remember { mutableStateOf(vm.temperature) }
    var maxIter by remember { mutableStateOf(vm.maxIterations) }
    var systemPrompt by remember { mutableStateOf(vm.systemPrompt) }
    var memory by remember { mutableStateOf(vm.memoryText()) }
    var apiKey by remember { mutableStateOf("") }
    var showProviders by remember { mutableStateOf(false) }
    var showModels by remember { mutableStateOf(false) }
    var providerQuery by remember { mutableStateOf("") }
    var modelQuery by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(vm.loadApiKeyHint()) }
    var savedMsg by remember { mutableStateOf("") }
    var savedMsgError by remember { mutableStateOf(false) }
    var testMsg by remember { mutableStateOf("") }
    var testOk by remember { mutableStateOf(true) }
    var confirmClearChats by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<Uri?>(null) }
    val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pendingRestore = uri
    }
    var showAddRule by remember { mutableStateOf(false) }
    var defaultPerm by remember { mutableStateOf(vm.defaultPermMode()) }
    val models by vm.models.collectAsState()
    val refreshing by vm.refreshing.collectAsState()
    val rules by vm.alwaysAllowed.collectAsState()

    // Shared by the main button and the model sheet's "拉取模型列表":
    // sanitize the pasted key, validate it and always show a readable reason.
    fun runRefresh() {
        val cleaned = ApiKeys.normalize(apiKey)
        val notice = if (apiKey.isNotBlank() && cleaned != apiKey) "（已自动清理 Key 中的空格/换行/Bearer 前缀）" else ""
        val bad = if (cleaned.isBlank() && !saved) "请先填写 API Key" else ApiKeys.formatHint(cleaned)
        if (bad != null) {
            testOk = false
            testMsg = "✗ $bad$notice"
            return
        }
        testMsg = ""
        vm.refreshModels(provider, cleaned) { ok, msg ->
            testOk = ok
            testMsg = (if (ok) "✓ " else "✗ ") + msg + notice
        }
    }

    if (showProviders) {
        ModalBottomSheet(onDismissRequest = { showProviders = false }) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text("选择 Provider", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = providerQuery,
                    onValueChange = { providerQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("搜索名称或 id…") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true,
                )
                Spacer(Modifier.height(8.dp))
                val filtered = vm.providerIds.filter { id ->
                    val name = vm.providerNames[id].orEmpty()
                    providerQuery.isBlank() || id.contains(providerQuery, true) || name.contains(providerQuery, true)
                }
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
                    items(filtered) { id ->
                        val selected = id == provider
                        Surface(
                            onClick = {
                                if (provider != id) {
                                    provider = id
                                    model = ""
                                    testMsg = ""
                                    vm.loadModels(id)
                                }
                                showProviders = false
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        vm.providerNames[id] ?: id,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(id, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (selected) Icon(Icons.Filled.Check, contentDescription = "已选", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showModels) {
        ModalBottomSheet(onDismissRequest = { showModels = false }) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text("选择模型（${models.size}）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = modelQuery,
                    onValueChange = { modelQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("搜索模型 id…") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true,
                )
                Spacer(Modifier.height(8.dp))
                if (models.isEmpty()) {
                    Text(
                        "暂无模型：点下方「拉取模型列表」从服务端拉取，或直接在设置里手填模型 id。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    val filtered = models.filter {
                        modelQuery.isBlank() || it.id.contains(modelQuery, true)
                    }
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
                        items(filtered) { m ->
                            val selected = m.id == model
                            Surface(
                                onClick = {
                                    model = m.id
                                    m.contextLength?.let { ctxLen = it.toString() }
                                    showModels = false
                                },
                                shape = RoundedCornerShape(14.dp),
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            m.id,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        val meta = buildList {
                                            m.contextLength?.let { add("上下文 $it") }
                                            if (m.vision) add("图片")
                                            if (m.document) add("文档")
                                            if (m.reasoning) add("推理")
                                        }.joinToString(" · ")
                                        if (meta.isNotEmpty()) {
                                            Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    if (selected) Icon(Icons.Filled.Check, contentDescription = "已选", tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        testMsg = ""
                        runRefresh()
                    },
                    enabled = !refreshing,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (refreshing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text("拉取模型列表")
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showAddRule) {
        var act by remember { mutableStateOf("write") }
        var res by remember { mutableStateOf("reports/**") }
        var eff by remember { mutableStateOf("allow") }
        AlertDialog(
            onDismissRequest = { showAddRule = false },
            title = { Text("添加权限规则") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = act, onValueChange = { act = it }, label = { Text("Action（工具名或通配，如 write / bash / *)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = res, onValueChange = { res = it }, label = { Text("Resource（路径/命令通配，如 *.env、reports/**、*）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("allow" to "允许", "ask" to "询问", "deny" to "拒绝").forEach { (v, label) ->
                            FilterChip(selected = eff == v, onClick = { eff = v }, label = { Text(label) })
                        }
                    }
                    Text("规则作为 saved fallback 层：只在默认/预设层结果为「询问」时生效；危险命令无法放行。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { Button(onClick = { vm.addPermissionRule(act, res, eff); showAddRule = false }) { Text("添加") } },
            dismissButton = { TextButton(onClick = { showAddRule = false }) { Text("取消") } },
        )
    }

    if (confirmClearChats) {
        AlertDialog(
            onDismissRequest = { confirmClearChats = false },
            title = { Text("清空所有会话？") },
            text = { Text("会删除本机 SQLite 里的全部会话、消息、待办与压缩摘要，无法恢复。API Key 与权限规则不受影响。") },
            confirmButton = {
                TextButton(onClick = {
                    vm.clearAllChats()
                    confirmClearChats = false
                }) { Text("清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClearChats = false }) { Text("取消") } },
        )
    }

    pendingRestore?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text("恢复数据备份？") },
            text = {
                Text("将用备份覆盖当前 SQLite 数据库（会话、消息、步骤、待办、权限规则、自动化任务、记忆）、全部工作区文件与图片附件，无法撤销。API Key 与外观设置保持不变。恢复完成后应用会自动重新加载。")
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingRestore = null
                    vm.restoreBackup(uri) { ok, msg ->
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                }) { Text("覆盖并恢复", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingRestore = null }) { Text("取消") } },
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("设置", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.ArrowBack, contentDescription = "返回") }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SettingsSection("模型与供应商") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Provider", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                vm.providerNames[provider] ?: provider,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = { showProviders = true }) { Text("更换") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("模型", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                model.ifBlank { "未选择" },
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = { showModels = true }) { Text("选择") }
                    }
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it },
                        label = { Text("模型 id（也可手填）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (model.isBlank()) {
                        Text(
                            "未选择模型：请点上方「选择」或填写模型 id；未选择时无法发送消息。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text(if (saved) "API Key（已保存，留空不改）" else "API Key") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { testMsg = ""; runRefresh() },
                            enabled = !refreshing,
                        ) {
                            if (refreshing) {
                                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text("测试连接 / 拉取模型")
                        }
                    }
                    if (testMsg.isNotBlank()) {
                        Text(
                            testMsg,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (testOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        )
                    }
                    Text(
                        "只粘贴 Key 本身（如 sk-… / oc_sk_…，无需 Bearer）；空格、换行与误带的 Bearer 前缀会自动清理。Key 只存本机加密区，从不显示完整值；点最下方「保存设置」后生效。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                SettingsSection("生成参数") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = ctxLen,
                            onValueChange = { ctxLen = it.filter { c -> c.isDigit() } },
                            label = { Text("上下文长度") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = temperature,
                            onValueChange = { temperature = it },
                            label = { Text("温度（空=默认）") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    OutlinedTextField(
                        value = maxIter,
                        onValueChange = { maxIter = it.filter { c -> c.isDigit() } },
                        label = { Text("最大步数（默认 100）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "上下文接近上限时会自动把较早的轮次压缩成摘要（自动压缩）；超出部分的旧对话保留摘要而不是原文。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                SettingsSection("提示词与记忆") {
                    OutlinedTextField(
                        value = systemPrompt,
                        onValueChange = { systemPrompt = it },
                        label = { Text("系统提示词（留空=内置默认）") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = memory,
                        onValueChange = { memory = it },
                        label = { Text("长期记忆（跨会话注入，可留空）") },
                        minLines = 2,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "工作区根目录的 AGENTS.md 也会自动作为项目规范注入系统提示词。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = {
                            val cleanModel = model.trim()
                            if (cleanModel.isEmpty()) {
                                savedMsg = "未选择模型：请先点「选择」或填写模型 id"
                                savedMsgError = true
                            } else {
                                val cleanKey = ApiKeys.normalize(apiKey)
                                val keyProblem = cleanKey.takeIf { it.isNotEmpty() }?.let { ApiKeys.formatHint(it) }
                                if (keyProblem != null) {
                                    savedMsg = "API Key 无效：$keyProblem"
                                    savedMsgError = true
                                } else {
                                    val notice = ApiKeys.cleanupNotice(apiKey)?.let { " · $it" } ?: ""
                                    vm.saveSettings(
                                        provider,
                                        cleanModel,
                                        ctxLen.toLongOrNull() ?: 131072,
                                        systemPrompt,
                                        cleanKey,
                                        temperature,
                                        maxIter.ifBlank { "100" },
                                    )
                                    vm.saveMemory(memory)
                                    apiKey = ""
                                    saved = vm.loadApiKeyHint()
                                    savedMsg = "已保存$notice"
                                    savedMsgError = false
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) { Text("保存设置") }
                    if (savedMsg.isNotBlank()) {
                        Text(
                            savedMsg,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (savedMsgError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                }
            }

            item {
                SettingsSection("Agent 预设") {
                    PresetsSettingsSection(vm)
                }
            }

            item {
                SettingsSection("新对话默认权限") {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("ask" to "每次询问", "auto" to "完全权限", "plan" to "只读 / Plan").forEach { (v, label) ->
                            FilterChip(selected = defaultPerm == v, onClick = { defaultPerm = v; vm.setDefaultPermMode(v) }, label = { Text(label) })
                        }
                    }
                    Text(
                        "对之后新建的对话生效；当前对话可在输入框 /permissions 单独切换。完全权限会跳过审批卡，但危险命令与越界路径仍永久拒绝。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                SettingsSection("权限规则 · 始终允许") {
                    if (rules.isEmpty()) {
                        Text(
                            "还没有规则。审批卡上点「始终允许」后，该工具以后不再弹卡，规则会出现在这里。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            rules.forEach { rule ->
                                InputChip(
                                    selected = true,
                                    onClick = { vm.removeRule(rule.id) },
                                    label = { Text("${rule.action} ${rule.resource} → ${rule.effect}") },
                                    trailingIcon = {
                                        Icon(Icons.Filled.Close, contentDescription = "移除", modifier = Modifier.size(16.dp))
                                    },
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "点规则可移除；规则只在默认结果为「询问」时生效，危险命令与越界路径始终拦截。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { showAddRule = true }) { Text("添加规则…") }
                        if (rules.isNotEmpty()) TextButton(onClick = { vm.clearRules() }) { Text("清空") }
                    }
                }
            }

            item {
                SettingsSection("外观") {
                    Text("主题色", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        listOf("indigo" to "靛蓝", "blue" to "海蓝", "green" to "森林", "orange" to "暖橙").forEach { (k, label) ->
                            FilterChip(selected = UiConfig.colorKey == k, onClick = { UiConfig.setColor(context, k) }, label = { Text(label) })
                        }
                    }
                    Text("字号", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0.9f to "小", 1.0f to "标准", 1.15f to "大", 1.3f to "特大").forEach { (v, label) ->
                            FilterChip(
                                selected = kotlin.math.abs(UiConfig.fontScale - v) < 0.01f,
                                onClick = { UiConfig.setFontScale(context, v) },
                                label = { Text(label) },
                            )
                        }
                    }
                }
            }

            item {
                SettingsSection("数据") {
                    Text(
                        "会话、消息、工具轨迹、待办、压缩摘要、权限规则与长期记忆全部保存在本机 SQLite（agent.db）。旧版 JSON 会话首次启动时会自动导入。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        OutlinedButton(onClick = { vm.backupAndShare() }) { Text("备份数据 ZIP") }
                        OutlinedButton(onClick = { restorePicker.launch(arrayOf("*/*")) }) { Text("恢复数据 ZIP") }
                        OutlinedButton(onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("KotHarness 诊断", vm.diagnosticsText()))
                            Toast.makeText(context, "诊断信息已复制", Toast.LENGTH_SHORT).show()
                        }) { Text("复制诊断信息") }
                    }
                    Text(
                        "备份 ZIP 包含 agent.db、全部工作区文件与图片附件，可分享保存；点「恢复数据 ZIP」选择备份后会二次确认并覆盖恢复。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { confirmClearChats = true }) {
                        Text("清空所有会话", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp),
        )
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
        }
    }
}
