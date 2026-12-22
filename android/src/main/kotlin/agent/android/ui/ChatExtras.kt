@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package agent.android.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import agent.android.AgentViewModel
import agent.android.QuestionRequest
import agent.android.Storage
import agent.android.TerminalTab
import agent.android.TraceCodec
import agent.android.UsageInfo
import agent.android.data.StoredPreset
import agent.android.data.TodoEntry
import agent.android.data.formatTodoLine
import agent.prompt.SkillInfo
import agent.providers.ModelEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun StreamingBubble(text: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(28.dp).padding(top = 2.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(15.dp))
            }
        }
        Spacer(Modifier.width(8.dp))
        Surface(
            shape = RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.weight(1f),
        ) {
            MarkdownText(
                text = if (text.isBlank()) "…" else text + " ▍",
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
fun QuestionCardDialog(req: QuestionRequest, vm: AgentViewModel) {
    var free by remember(req.id) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { vm.dismissQuestion() },
        icon = { Icon(Icons.Filled.Lightbulb, contentDescription = null) },
        title = { Text("Agent 想问你") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectionContainer { Text(req.question, style = MaterialTheme.typography.bodyMedium) }
                req.options.forEach { opt ->
                    OutlinedButton(onClick = { vm.answerQuestion(opt) }, modifier = Modifier.fillMaxWidth()) { Text(opt) }
                }
                OutlinedTextField(
                    value = free,
                    onValueChange = { free = it },
                    label = { Text("或输入自己的回答") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { vm.answerQuestion(free) }, enabled = free.isNotBlank()) { Text("回答") }
        },
        dismissButton = { TextButton(onClick = { vm.dismissQuestion() }) { Text("跳过") } },
    )
}

@Composable
fun UsageDialog(usage: UsageInfo, onDismiss: () -> Unit) {
    val frac = if (usage.contextLimit > 0) (usage.contextUsed.toFloat() / usage.contextLimit).coerceIn(0f, 1f) else 0f
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("上下文与用量") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LinearProgressIndicator(
                    progress = { frac },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                )
                Text("上下文估算：${usage.contextUsed} / ${usage.contextLimit} tokens（${(frac * 100).toInt()}%）", style = MaterialTheme.typography.bodySmall)
                Text("自动压缩阈值约 ${(usage.contextLimit * 0.85).toInt()} tokens（window − max(15%, 16k)）", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider()
                Text("本会话累计输入：${usage.inputTokens} tokens", style = MaterialTheme.typography.bodySmall)
                Text("本会话累计输出：${usage.outputTokens} tokens", style = MaterialTheme.typography.bodySmall)
                Text("消息数：${usage.messageCount}", style = MaterialTheme.typography.bodySmall)
                Text("费用/余额取决于模型提供商：本 App 不保存账号余额，请到提供商控制台查看。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
fun PermissionPresetDialog(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val options = listOf(
        "ask" to "每次询问（默认）" to "写文件、执行命令前弹审批卡；可设置始终允许某工具",
        "auto" to "完全权限 / 自动执行" to "本对话跳过审批卡；危险命令与越界路径仍永久拒绝",
        "plan" to "只读 / Plan" to "本对话只允许只读工具，不能修改文件或执行命令",
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("本对话权限预设") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                options.forEach { (pair, desc) ->
                    val (value, label) = pair
                    Surface(
                        onClick = { onPick(value) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (value == current) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text(desc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
fun GoalDialog(initial: String, onSave: (String?) -> Unit, onDismiss: () -> Unit) {
    var text by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("长期目标") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("目标内容（注入系统提示；留空则清除）") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("当前对话每轮都会记住这个目标，适合长任务；最新用户指令仍优先。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { Button(onClick = { onSave(text.trim().takeIf { it.isNotEmpty() }); onDismiss() }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
fun ModelPickerDialog(models: List<ModelEntry>, current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("切换模型") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (models.isEmpty()) Text("当前 provider 没有模型列表，请到设置里拉取。", style = MaterialTheme.typography.bodySmall)
                models.forEach { m ->
                    Surface(
                        onClick = { onPick(m.id); onDismiss() },
                        shape = RoundedCornerShape(10.dp),
                        color = if (m.id == current) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                            Text(m.id, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), fontWeight = FontWeight.Medium)
                            Text("上下文 ${m.contextLength}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
fun HelpDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("快捷命令") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val rows = listOf(
                    "/new" to "新建对话",
                    "/plan" to "切换 Build / Plan 只读模式",
                    "/model" to "切换当前模型",
                    "/compress" to "立即把较早对话压缩成 checkpoint",
                    "/permissions" to "选择本对话权限预设",
                    "/export" to "导出会话日志（ZIP 分享或存到下载）",
                    "/file" to "添加文件附件",
                    "/help" to "显示本帮助",
                    "/技能名" to "调用工作区 skills/<name>/SKILL.md",
                )
                rows.forEach { (cmd, desc) ->
                    Row { Text(cmd, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), fontWeight = FontWeight.SemiBold); Spacer(Modifier.width(10.dp)); Text(desc, style = MaterialTheme.typography.bodySmall) }
                }
                HorizontalDivider()
                Text("发送中：直接点发送 = 插话（下一步看到）；长按发送键可选排队 / 停止当前立即发送。输入 @ 可引用工作区文件或对话。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } },
    )
}

@Composable
fun ExportChoiceDialog(onSave: () -> Unit, onShare: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导出会话日志") },
        text = { Text("生成 ZIP（transcript.md + session.json + messages.json），可保存到“下载”或直接分享。") },
        confirmButton = { Button(onClick = { onSave(); onDismiss() }) { Text("保存到下载") } },
        dismissButton = { TextButton(onClick = { onShare(); onDismiss() }) { Text("分享 ZIP") } },
    )
}

@Composable
fun SendModeDialog(hasUploads: Boolean, onSteer: () -> Unit, onQueue: () -> Unit, onStopAndSend: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("当前任务运行中") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("这条消息怎么发送？", style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { onSteer(); onDismiss() }, enabled = !hasUploads, modifier = Modifier.fillMaxWidth()) {
                    Text(if (hasUploads) "插话（带附件请排队）" else "插话：下一步就看到")
                }
                OutlinedButton(onClick = { onQueue(); onDismiss() }, modifier = Modifier.fillMaxWidth()) { Text("排队：本轮结束后自动发送") }
                OutlinedButton(onClick = { onStopAndSend(); onDismiss() }, modifier = Modifier.fillMaxWidth()) { Text("停止当前任务并立即发送这条") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
fun GoalBar(goal: String, paused: Boolean, onEdit: () -> Unit, onTogglePause: () -> Unit, onClear: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 3.dp, bottom = 3.dp)) {
            Icon(Icons.Filled.Flag, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                (if (paused) "目标（已暂停）：" else "目标：") + goal,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).clickable { onEdit() },
            )
            IconButton(onClick = onTogglePause, modifier = Modifier.size(30.dp)) {
                Icon(if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, contentDescription = if (paused) "恢复目标" else "暂停目标", modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = onClear, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "清除目标", modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
fun TodoDock(todos: List<TodoEntry>) {
    if (todos.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    val done = todos.count { it.status == TodoEntry.COMPLETED }
    val active = todos.firstOrNull { it.status == TodoEntry.IN_PROGRESS }
        ?: todos.firstOrNull { it.status == TodoEntry.PENDING }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        onClick = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Lightbulb, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text("待办 · $done/${todos.size}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (active != null) "正在：${active.content}" else "全部完成",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = if (expanded) "收起" else "展开", modifier = Modifier.size(18.dp))
            }
            if (expanded) {
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(progress = { done.toFloat() / todos.size.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)))
                Spacer(Modifier.height(4.dp))
                todos.forEach { t ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 1.dp)) {
                        Icon(
                            if (t.status == TodoEntry.COMPLETED) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                            contentDescription = null,
                            tint = when (t.status) {
                                TodoEntry.COMPLETED -> MaterialTheme.colorScheme.primary
                                TodoEntry.IN_PROGRESS -> MaterialTheme.colorScheme.tertiary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            t.content,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ContextRing(usage: UsageInfo, onClick: () -> Unit) {
    val frac = if (usage.contextLimit > 0) (usage.contextUsed.toFloat() / usage.contextLimit).coerceIn(0f, 1f) else 0f
    Box(
        modifier = Modifier.size(34.dp).clip(CircleShape).clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            progress = { frac },
            modifier = Modifier.size(28.dp),
            strokeWidth = 2.5.dp,
            color = when {
                frac > 0.85f -> MaterialTheme.colorScheme.error
                frac > 0.6f -> MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.primary
            },
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        )
        Text("${(frac * 100).toInt()}", fontSize = 8.sp, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Extraction of `"path":"..."` from write/edit tool call arguments shown in the trace. */
fun artifactPaths(trace: List<String>): List<String> {
    val mutating = setOf("write", "edit", "applyPatch", "write_docx", "edit_docx", "write_xlsx", "append_xlsx_row")
    val out = mutableListOf<String>()
    for (step in TraceCodec.decodeAll(trace)) {
        if (step.kind != "tool" || step.name !in mutating) continue
        val m = Regex("\"path\"\\s*:\\s*\"([^\"]+)\"").find(step.detail) ?: continue
        val p = m.groupValues[1]
        if (p.isNotBlank() && p !in out) out += p
    }
    return out
}

@Composable
fun ArtifactChipRow(vm: AgentViewModel, paths: List<String>, onOpen: (String) -> Unit) {
    if (paths.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.fillMaxWidth()) {
        Text("本轮交付/改动 · ${paths.size} 个文件", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            paths.forEach { p ->
                Surface(
                    onClick = { onOpen(p) },
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        "📄 " + p.substringAfterLast('/'),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun ArtifactDialog(vm: AgentViewModel, path: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val preview by produceState("加载中…", path) {
        value = withContext(Dispatchers.IO) { runCatching { vm.previewWorkspaceFile(path) }.getOrElse { "预览失败：${it.message}" } }
    }
    val file = remember(path) { runCatching { vm.resolveWorkspaceFile(path) }.getOrNull() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(path.substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
                    SelectionContainer {
                        Text(
                            preview.take(4000),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(10.dp),
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = {
                        if (file != null) runCatching { Storage.openFile(context, file) }.onFailure { Toast.makeText(context, "打开失败：${it.message}", Toast.LENGTH_SHORT).show() }
                    }) { Text("用其他应用打开") }
                    TextButton(onClick = {
                        if (file != null) runCatching { Storage.shareFile(context, file) }.onFailure { Toast.makeText(context, "分享失败：${it.message}", Toast.LENGTH_SHORT).show() }
                    }) { Text("分享") }
                    TextButton(onClick = { vm.saveWorkspaceFileToDownloads(path) }) { Text("存到下载") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
fun ChatScreenSessionDetail(vm: AgentViewModel, onClose: () -> Unit) {
    BackHandler { onClose() }
    val items by vm.items.collectAsState()
    val todos by vm.todos.collectAsState()
    val usage by vm.usage.collectAsState()
    val session = vm.currentSession
    var tab by remember { mutableStateOf(0) }
    val tabs = listOf("轨迹", "文件", "进度", "上下文", "子代理")
    var files by remember { mutableStateOf<List<agent.android.WorkspaceFile>>(emptyList()) }
    var refreshKey by remember { mutableStateOf(0) }
    var openArtifact by remember { mutableStateOf<String?>(null) }
    var subagents by remember { mutableStateOf(listOf<agent.android.data.StoredSession>()) }
    LaunchedEffect(tab, refreshKey, items.size) {
        if (tab == 1) files = withContext(Dispatchers.IO) { vm.workspaceFiles() }
        if (tab == 4) subagents = session?.let { vm.subagentChildren(it.id) }.orEmpty()
    }
    openArtifact?.let { path -> ArtifactDialog(vm, path) { openArtifact = null } }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = {
                    Column {
                        Text("对话详情", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(session?.title ?: "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Filled.ArrowBack, contentDescription = "返回") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
                tabs.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t, style = MaterialTheme.typography.labelMedium) }) }
            }
            when (tab) {
                0 -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(items.size) { idx ->
                        val item = items[idx]
                        val who = when (item.role) { "user" -> "用户"; "assistant" -> "助手"; "error" -> "错误"; else -> item.role }
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("${idx + 1} · $who", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                                Text(item.text.take(600), style = MaterialTheme.typography.bodySmall)
                                val steps = TraceCodec.decodeAll(item.trace)
                                if (steps.isNotEmpty()) {
                                    Text(steps.joinToString(" → ") { s -> when (s.kind) { "tool" -> s.name; "think" -> "思考"; "attach" -> "解析附件"; else -> s.name.ifBlank { s.kind } } }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                1 -> Column(Modifier.fillMaxSize()) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("工作区文件 · ${files.size}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                        IconButton(onClick = { refreshKey++ }) { Icon(Icons.Filled.Refresh, contentDescription = "刷新") }
                    }
                    LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(files) { f ->
                            Surface(onClick = { openArtifact = f.path }, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(f.path, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(vm.humanSize(f.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                2 -> Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val goal = session?.goal
                    if (!goal.isNullOrBlank()) {
                        Text("长期目标" + if (session?.goalPaused == true) "（已暂停）" else "", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                            Text(goal, modifier = Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text("待办 · ${todos.count { it.status == TodoEntry.COMPLETED }}/${todos.size}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    if (todos.isEmpty()) Text("暂无待办", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(todos) { t ->
                            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                                Text(formatTodoLine(t), modifier = Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                3 -> Column(Modifier.fillMaxSize().padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val frac = if (usage.contextLimit > 0) (usage.contextUsed.toFloat() / usage.contextLimit).coerceIn(0f, 1f) else 0f
                    Text("上下文占用", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)))
                    Text("${usage.contextUsed} / ${usage.contextLimit} tokens（${(frac * 100).toInt()}%）", style = MaterialTheme.typography.bodySmall)
                    Text("会话累计：输入 ${usage.inputTokens} · 输出 ${usage.outputTokens} tokens；${usage.messageCount} 条消息", style = MaterialTheme.typography.bodySmall)
                    session?.summary?.takeIf { it.isNotBlank() }?.let { sum ->
                        HorizontalDivider()
                        Text("当前压缩 checkpoint（compacted_upto=${session.compactedUpto}）", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                            SelectionContainer { Text(sum, modifier = Modifier.padding(10.dp), style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)) }
                        }
                    }
                }
                4 -> Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("本对话的子代理 · ${subagents.size}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    if (subagents.isEmpty()) Text("还没有子代理。Agent 遇到可拆分的任务时会用 subagent 工具创建。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(subagents) { s ->
                            Surface(onClick = { vm.openChat(s.id); onClose() }, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(10.dp)) {
                                    Text(s.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                    Text("${s.messageCount} 条 · 点击查看/继续", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalScreen(vm: AgentViewModel, onClose: () -> Unit) {
    BackHandler { onClose() }
    val tabs by vm.terminals.collectAsState()
    var activeId by remember { mutableStateOf<String?>(null) }
    var command by remember { mutableStateOf("") }
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        if (tabs.isEmpty()) activeId = vm.openTerminalTab()
        else activeId = tabs.last().id
    }
    val active = tabs.firstOrNull { it.id == activeId } ?: tabs.lastOrNull()
    val listState = rememberLazyListState()
    LaunchedEffect(active?.lines?.size, active?.id) {
        val n = active?.lines?.size ?: 0
        if (n > 0) listState.animateScrollToItem(n - 1)
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = {
                    Column {
                        Text("终端", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("Ubuntu 24.04 · 工作区 /workspace", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Filled.ArrowBack, contentDescription = "返回") } },
                actions = {
                    IconButton(onClick = { activeId = vm.openTerminalTab() }) { Icon(Icons.Filled.Add, contentDescription = "新建终端") }
                    IconButton(onClick = { Toast.makeText(context, "离开此页终端命令仍在后台运行", Toast.LENGTH_SHORT).show() }) {
                        Icon(Icons.Filled.Terminal, contentDescription = "说明")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                tabs.forEach { t ->
                    val sel = t.id == active?.id
                    Surface(
                        onClick = { activeId = t.id },
                        shape = RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp),
                        color = if (sel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.padding(end = 4.dp),
                    ) {
                        Row(Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(t.title, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            if (t.running) {
                                Spacer(Modifier.width(4.dp))
                                CircularProgressIndicator(Modifier.size(10.dp), strokeWidth = 1.5.dp)
                            }
                            IconButton(onClick = {
                                vm.closeTerminalTab(t.id)
                                if (activeId == t.id) activeId = vm.terminals.value.lastOrNull()?.id
                            }, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Filled.Close, contentDescription = "关闭终端", modifier = Modifier.size(13.dp))
                            }
                        }
                    }
                }
            }
            Surface(
                color = Color(0xFF111418),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                if (active == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("新建一个终端", color = Color(0xFFCCCCCC)) }
                } else {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        items(active.lines) { line ->
                            SelectionContainer {
                                Text(
                                    line.text,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = when (line.kind) {
                                        "cmd" -> Color(0xFF7FD1FF)
                                        else -> Color(0xFFE6E6E6)
                                    },
                                )
                            }
                        }
                    }
                }
            }
            Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = command,
                    onValueChange = { command = it },
                    placeholder = { Text("输入命令…") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                if (active?.running == true) {
                    IconButton(onClick = { vm.stopTerminal(active.id) }) { Icon(Icons.Filled.Stop, contentDescription = "停止", tint = MaterialTheme.colorScheme.error) }
                } else {
                    IconButton(onClick = {
                        if (command.isNotBlank() && active != null) {
                            vm.runTerminalCommand(active.id, command)
                            command = ""
                        }
                    }) { Icon(Icons.Filled.Send, contentDescription = "运行") }
                }
                IconButton(onClick = { active?.let { vm.clearTerminal(it.id) } }) { Icon(Icons.Filled.Delete, contentDescription = "清空") }
            }
        }
    }
}

/** 48dp-touch, 32dp-circle three-dot trigger shared by message and conversation menus. */
@Composable
fun DotsMenuButton(contentDescription: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = contentDescription,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun MessageMenu(
    isUser: Boolean,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onQuote: () -> Unit,
    onRegenerate: (() -> Unit)?,
    onEdit: (() -> Unit)?,
    onFork: () -> Unit,
    onSaveImage: (() -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        DotsMenuButton(contentDescription = "消息操作", onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val close = { open = false }
            DropdownMenuItem(text = { Text("复制") }, onClick = { close(); onCopy() })
            DropdownMenuItem(text = { Text("引用追问") }, onClick = { close(); onQuote() })
            DropdownMenuItem(text = { Text("分享") }, onClick = { close(); onShare() })
            if (!isUser && onRegenerate != null) DropdownMenuItem(text = { Text("重新生成") }, onClick = { close(); onRegenerate() })
            if (isUser && onEdit != null) DropdownMenuItem(text = { Text("编辑并重发") }, onClick = { close(); onEdit() })
            DropdownMenuItem(text = { Text("从这里分叉") }, onClick = { close(); onFork() })
            if (onSaveImage != null) DropdownMenuItem(text = { Text("保存图片到相册") }, onClick = { close(); onSaveImage() })
        }
    }
}

@Composable
fun PresetsSettingsSection(vm: AgentViewModel) {
    val presets by vm.presets.collectAsState()
    val defaultId by vm.defaultPreset.collectAsState()
    var editing by remember { mutableStateOf<StoredPreset?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val (ok, msg) = withContext(Dispatchers.IO) {
                    runCatching {
                        val fileName = pickerDisplayName(context, uri)
                        val text = readPickerText(context, uri)
                        vm.importSillyTavernPreset(text, fileName)
                    }.getOrElse { e ->
                        false to ("导入失败：" + (e.message ?: "无法读取所选文件"))
                    }
                }
                Toast.makeText(context, msg, if (ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
            }
        }
    }
    val activeId by vm.activePresetId.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Agent 预设（新对话默认使用；可指定系统提示、模型、步数、权限）", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        presets.forEach { p ->
            val meta = listOfNotNull(
                p.modelId?.takeIf { it.isNotBlank() },
                p.temperature?.takeIf { it.isNotBlank() }?.let { "温度 $it" },
                p.sampling.summary().takeIf { it.isNotBlank() },
                when (p.permissions) { "auto" -> "完全权限"; "plan" -> "只读 Plan"; else -> "每次询问" },
                "${p.maxIterations ?: 100} 步",
            ).joinToString(" · ")
            val isActive = p.id == activeId
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 9.dp, bottom = 4.dp)) {
                    Column(Modifier.fillMaxWidth().clickable { editing = p }) {
                        Text(
                            p.name + listOfNotNull(
                                "默认".takeIf { p.id == defaultId },
                                "当前对话".takeIf { isActive },
                            ).joinToString("") { " · $it" },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (meta.isNotBlank()) {
                            Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            onClick = {
                                val ok = vm.applyPresetToCurrent(if (isActive) null else p.id)
                                Toast.makeText(
                                    context,
                                    when {
                                        !ok -> "没有打开的对话，可先设为默认"
                                        isActive -> "已取消当前对话预设"
                                        else -> "已应用到当前对话：${p.name}"
                                    },
                                    Toast.LENGTH_SHORT,
                                ).show()
                            },
                        ) { Text(if (isActive) "取消应用" else "应用") }
                        TextButton(
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            onClick = { vm.setDefaultPreset(if (p.id == defaultId) null else p.id) },
                        ) { Text(if (p.id == defaultId) "取消默认" else "设为默认") }
                        TextButton(
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            onClick = { editing = p },
                        ) { Text("编辑") }
                        TextButton(
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            onClick = { vm.deletePreset(p.id) },
                        ) { Text("删除", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            OutlinedButton(onClick = { editing = StoredPreset(name = "预设 ${presets.size + 1}") }) { Text("新建预设") }
            OutlinedButton(onClick = { importPicker.launch(arrayOf("*/*")) }) { Text("导入酒馆 JSON") }
            if (defaultId != null) TextButton(onClick = { vm.setDefaultPreset(null) }) { Text("清除默认") }
        }
        Text(
            "导入酒馆 Chat Completion 预设 JSON：启用中的 prompts 作为系统提示，temperature / top_p / max_tokens 等作为生成参数；角色卡、世界书、示例对话等 marker 不导入。App 不内置任何破限或越狱模板。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    editing?.let { orig ->
        var name by remember(orig.id) { mutableStateOf(orig.name) }
        var prompt by remember(orig.id) { mutableStateOf(orig.systemPrompt) }
        var model by remember(orig.id) { mutableStateOf(orig.modelId.orEmpty()) }
        var steps by remember(orig.id) { mutableStateOf((orig.maxIterations ?: 100).toString()) }
        var perms by remember(orig.id) { mutableStateOf(orig.permissions) }
        var temp by remember(orig.id) { mutableStateOf(orig.temperature.orEmpty()) }
        var topP by remember(orig.id) { mutableStateOf(orig.sampling.topP?.let { agent.prompt.formatPresetNumber(it) }.orEmpty()) }
        var maxTokens by remember(orig.id) { mutableStateOf(orig.sampling.maxTokens?.toString().orEmpty()) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (presets.any { it.id == orig.id }) "编辑预设" else "新建预设") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("模型 id（空=当前设置）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("系统提示（空=默认）") }, modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp, max = 180.dp))
                    OutlinedTextField(value = steps, onValueChange = { steps = it.filter { c -> c.isDigit() } }, label = { Text("最大步数") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(value = temp, onValueChange = { temp = it }, label = { Text("温度（可空）") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = topP, onValueChange = { topP = it }, label = { Text("top_p（可空）") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(value = maxTokens, onValueChange = { maxTokens = it.filter { c -> c.isDigit() } }, label = { Text("max_tokens（可空）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("ask" to "询问", "auto" to "自动", "plan" to "只读").forEach { (v, label) ->
                            FilterChip(selected = perms == v, onClick = { perms = v }, label = { Text(label) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val cleanTemp = temp.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
                    val cleanTopP = topP.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 && it <= 1.0 }
                    val cleanMaxTokens = maxTokens.trim().toIntOrNull()?.takeIf { it > 0 }
                    vm.savePreset(
                        orig.copy(
                            name = name.trim().ifBlank { "预设" },
                            systemPrompt = prompt,
                            modelId = model.trim().takeIf { it.isNotEmpty() },
                            maxIterations = steps.toIntOrNull()?.coerceIn(1, 200),
                            permissions = perms,
                            temperature = cleanTemp?.let { agent.prompt.formatPresetNumber(it) },
                            sampling = orig.sampling.copy(topP = cleanTopP, maxTokens = cleanMaxTokens),
                        )
                    )
                    editing = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("取消") } },
        )
    }
}

private fun pickerDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull() ?: uri.lastPathSegment

/** Reads up to 4 MB of UTF-8 text (covers BOM); larger files are rejected before parsing. */
private fun readPickerText(context: Context, uri: Uri, maxBytes: Int = 4 * 1024 * 1024): String {
    val input = context.contentResolver.openInputStream(uri) ?: error("无法读取所选文件")
    input.use { stream ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) error("JSON 文件过大（上限 4 MB）")
            out.write(buf, 0, n)
        }
        return out.toString("UTF-8")
    }
}
