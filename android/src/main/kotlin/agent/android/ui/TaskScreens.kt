package agent.android.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import agent.android.AgentViewModel
import agent.android.data.ScheduledTask
import agent.android.data.TaskRun
import agent.tools.BackgroundJob
import agent.tools.Jobs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun JobsScreen(vm: AgentViewModel, onClose: () -> Unit) {
    BackHandler { onClose() }
    val jobs by Jobs.jobs.collectAsState()
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    var expanded by remember { mutableStateOf<String?>(null) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = {
                    Column {
                        Text("后台任务", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("${jobs.count { it.status == "running" }} 个运行中 · ${jobs.size} 个任务", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Filled.ArrowBack, contentDescription = "返回") } },
                actions = { TextButton(onClick = { Jobs.clearFinished() }) { Text("清除已结束") } },
            )
        },
    ) { padding ->
        if (jobs.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(padding).padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("没有后台任务", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Agent 用 job_start 启动的后台命令会出现在这里，可查看输出或停止。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize().padding(padding)) {
                items(jobs, key = { it.id }) { job -> JobCard(job, expanded == job.id, fmt) { expanded = if (expanded == job.id) null else job.id } }
            }
        }
    }
}

@Composable
private fun JobCard(job: BackgroundJob, open: Boolean, fmt: SimpleDateFormat, onToggle: () -> Unit) {
    Surface(onClick = onToggle, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (job.status == "running") CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
                else Text(
                    when (job.status) { "done" -> "✓"; "failed" -> "✗"; "cancelled" -> "■"; else -> "•" },
                    color = when (job.status) { "failed" -> MaterialTheme.colorScheme.error; "done" -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.onSurfaceVariant },
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.width(6.dp))
                Text("${job.id} · ${job.status}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Text(fmt.format(Date(job.startedAt)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                if (job.status == "running") {
                    TextButton(onClick = { Jobs.kill(job.id) }) { Text("停止", color = MaterialTheme.colorScheme.error) }
                }
            }
            Text(job.command, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (open || job.status == "running") {
                val out = job.output.let { if (it.length > 4000) it.takeLast(4000) else it }
                Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        out.ifBlank { "(no output yet)" },
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(8.dp),
                    )
                }
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AutomationScreen(vm: AgentViewModel, onClose: () -> Unit) {
    BackHandler { onClose() }
    val tasks by vm.scheduledTasks.collectAsState()
    val context = LocalContext.current
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    var create by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<ScheduledTask?>(null) }
    if (create) {
        var name by remember { mutableStateOf("每日简报") }
        var prompt by remember { mutableStateOf("") }
        var minutes by remember { mutableStateOf("60") }
        AlertDialog(
            onDismissRequest = { create = false },
            title = { Text("新建自动化任务") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("提示词（每次运行新建一个对话执行）") }, modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp, max = 160.dp))
                    OutlinedTextField(value = minutes, onValueChange = { minutes = it.filter { c -> c.isDigit() } }, label = { Text("间隔分钟（≥ 1）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("任务在 App 进程运行期间按间隔自动执行；可在设置/抽屉里随时手动「立即运行」。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Button(enabled = prompt.isNotBlank() && (minutes.toIntOrNull() ?: 0) > 0, onClick = {
                    vm.createScheduledTask(name, prompt, minutes.toIntOrNull() ?: 60)
                    create = false
                }) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { create = false }) { Text("取消") } },
        )
    }
    detail?.let { task ->
        var runs by remember(task.id) { mutableStateOf(listOf<TaskRun>()) }
        LaunchedEffect(task.id, tasks.size) { runs = withContext(Dispatchers.IO) { vm.taskRuns(task.id) } }
        AlertDialog(
            onDismissRequest = { detail = null },
            title = { Text(task.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text(task.prompt, style = MaterialTheme.typography.bodySmall)
                    Text("每 ${task.intervalMinutes} 分钟 · 上次 ${task.lastRun?.let { fmt.format(Date(it)) } ?: "从未"} · 下次 ${task.nextRun?.let { fmt.format(Date(it)) } ?: "-"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    vm.scheduledSessionId(task.id)?.let { sid ->
                        TextButton(onClick = { vm.openChat(sid); detail = null; onClose() }) { Text("打开最近一次运行的对话") }
                    }
                    Text("运行记录", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    if (runs.isEmpty()) Text("暂无运行记录", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    runs.forEach { r ->
                        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(8.dp)) {
                                Text("${fmt.format(Date(r.startedAt))} · ${r.status}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                                Text(r.result.ifBlank { "(无输出)" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { detail = null }) { Text("关闭") } },
        )
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = {
                    Column {
                        Text("自动化任务", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("${tasks.count { it.enabled }} 个已开启 · ${tasks.size} 个任务", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Filled.ArrowBack, contentDescription = "返回") } },
                actions = { IconButton(onClick = { create = true }) { Icon(Icons.Filled.Add, contentDescription = "新建任务") } },
            )
        },
    ) { padding ->
        if (tasks.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(padding).padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("还没有自动化任务", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("点右上角 + 新建：按固定间隔自动新建对话并运行提示词（例如每日简报、定时检查）。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize().padding(padding)) {
                items(tasks, key = { it.id }) { t ->
                    Surface(onClick = { detail = t }, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(t.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                Text(if (t.enabled) "已开启" else "已暂停", style = MaterialTheme.typography.labelSmall, color = if (t.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(t.prompt, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("每 ${t.intervalMinutes} 分钟 · 下次 ${t.nextRun?.let { fmt.format(Date(it)) } ?: "-"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { vm.runScheduledTaskNow(t.id) ; Toast.makeText(context, "已开始运行：${t.name}", Toast.LENGTH_SHORT).show() }) { Text("立即运行") }
                                TextButton(onClick = { vm.setTaskEnabled(t.id, !t.enabled) }) { Text(if (t.enabled) "暂停" else "启用") }
                                TextButton(onClick = { vm.deleteScheduledTask(t.id) }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
    }
}
