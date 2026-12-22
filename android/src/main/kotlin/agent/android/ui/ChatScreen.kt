package agent.android.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import agent.android.QueuedMessage
import agent.android.UsageInfo
import agent.android.WorkspaceFile
import agent.prompt.SkillInfo
import agent.android.SharedPayload
import agent.android.data.StoredFolder
import java.io.File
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import agent.android.AgentViewModel
import agent.android.ApprovalRequest
import agent.android.ChatItem
import agent.android.PendingUpload
import agent.android.data.StoredSession
import agent.android.data.StoredWorkspace
import agent.android.data.TodoEntry
import agent.android.TraceCodec
import agent.android.TraceStep
import agent.android.decodeAttachment
import agent.prompt.AgentMode
import agent.tools.ApprovalDecision
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val SUGGESTIONS = listOf(
    Triple("写一份实验报告", "生成带标题与章节的 Word 文档 .docx", "帮我写一份关于光合作用的实验报告，保存为 lab_report.docx，要有标题、目的、方法、结果和结论。"),
    Triple("用 Python 算一算", "Ubuntu 里的 python3，可直接生成文档和表格", "用 run_python 计算 1 到 100 的和，并打印结果。"),
    Triple("做一张成绩表", "Excel .xlsx，数字保持数值单元格", "建一个成绩表 scores.xlsx，包含 姓名 / 科目 / 分数 三列和三条数据。"),
    Triple("试试虚拟 Ubuntu", "apt-get 装 Linux 工具，工作区共享 /workspace", "用 linux_bash 看看 Ubuntu 版本，并安装 python3-minimal。"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    vm: AgentViewModel = viewModel(),
    shared: SharedPayload? = null,
    onSharedConsumed: () -> Unit = {},
    openSessionId: String? = null,
    onOpenSessionConsumed: () -> Unit = {},
) {
    val items by vm.items.collectAsState()
    val busy by vm.busy.collectAsState()
    val status by vm.status.collectAsState()
    val approval by vm.approval.collectAsState()
    val attaching by vm.attaching.collectAsState()
    val liveSteps by vm.liveSteps.collectAsState()
    val streamText by vm.streamText.collectAsState()
    val queued by vm.queuedMessages.collectAsState()
    val question by vm.question.collectAsState()
    val usage by vm.usage.collectAsState()
    val reasoningEffort by vm.reasoningEffort.collectAsState()
    val skills by vm.skills.collectAsState()
    val folders by vm.folders.collectAsState()
    val event by vm.event.collectAsState()
    val sessions by vm.sessionList.collectAsState()
    val workspaces by vm.workspaces.collectAsState()
    val currentWorkspaceId by vm.currentWorkspaceId.collectAsState()
    val mentionFiles by produceState<List<WorkspaceFile>>(initialValue = emptyList(), currentWorkspaceId, items.size) {
        value = withContext(Dispatchers.IO) { vm.workspaceFiles() }
    }
    val todos by vm.todos.collectAsState()
    val mode by vm.mode.collectAsState()
    val modelList by vm.models.collectAsState()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentWorkspaceName = workspaces.firstOrNull { it.id == currentWorkspaceId }?.name ?: "默认工作区"

    var input by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf(listOf<PendingUpload>()) }
    var previewImage by remember { mutableStateOf<String?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var showWorkspace by remember { mutableStateOf(false) }
    var showAttachMenu by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<StoredSession?>(null) }
    var deleteTarget by remember { mutableStateOf<StoredSession?>(null) }
    var renameWsTarget by remember { mutableStateOf<StoredWorkspace?>(null) }
    var deleteWsTarget by remember { mutableStateOf<StoredWorkspace?>(null) }
    var showNewWorkspace by remember { mutableStateOf(false) }
    var quote by remember { mutableStateOf<String?>(null) }
    var editTarget by remember { mutableStateOf<ChatItem?>(null) }
    var showTerminal by remember { mutableStateOf(false) }
    var showDetail by remember { mutableStateOf(false) }
    var showJobs by remember { mutableStateOf(false) }
    var showAutomation by remember { mutableStateOf(false) }
    var showUsageDialog by remember { mutableStateOf(false) }
    var showPermDialog by remember { mutableStateOf(false) }
    var showModelDialog by remember { mutableStateOf(false) }
    var showReasoningDialog by remember { mutableStateOf(false) }
    var showHelpDialog by remember { mutableStateOf(false) }
    var showGoalDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showSendMenu by remember { mutableStateOf(false) }
    var artifactPath by remember { mutableStateOf<String?>(null) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val listState = rememberLazyListState()

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, e ->
            vm.setForeground(e == Lifecycle.Event.ON_START || e == Lifecycle.Event.ON_RESUME)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(event) {
        event?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            vm.consumeEvent()
        }
    }
    BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }

    val pickImages = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        uris.forEach { uri ->
            vm.loadBytes(uri, vm.queryDisplayName(uri)) { p -> if (p != null) pending = pending + p }
        }
    }
    val pickFile = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            vm.loadBytes(uri, vm.queryDisplayName(uri)) { p -> if (p != null) pending = pending + p }
        }
    }
    val takePicture = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { ok ->
        val uri = cameraUri
        if (ok && uri != null) {
            val name = "photo_${System.currentTimeMillis()}.jpg"
            vm.loadBytes(uri, name) { p -> if (p != null) pending = pending + p }
        }
    }
    fun launchCamera() {
        try {
            val dir = File(context.cacheDir, "camera").apply { mkdirs() }
            val f = File(dir, "photo_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, context.packageName + ".files", f)
            cameraUri = uri
            takePicture.launch(uri)
        } catch (e: Exception) {
            Toast.makeText(context, "无法打开相机：${e.message ?: e}", Toast.LENGTH_SHORT).show()
        }
    }

    // Native share target: text / images / files shared from another app open a fresh chat.
    LaunchedEffect(shared?.id) {
        val payload = shared ?: return@LaunchedEffect
        showSettings = false
        showWorkspace = false
        showTerminal = false
        showDetail = false
        if (!busy) {
            vm.newChat()
            input = ""
            pending = emptyList()
        }
        if (!payload.text.isNullOrBlank()) {
            input = if (busy && input.isNotBlank()) payload.text + "\n\n" + input else payload.text
        }
        payload.uris.forEach { uri ->
            vm.loadBytes(uri, vm.queryDisplayName(uri)) { p -> if (p != null) pending = pending + p }
        }
        onSharedConsumed()
        Toast.makeText(
            context,
            if (payload.uris.isEmpty()) "已接收分享的文本" else "已接收分享内容（${payload.uris.size} 个附件）",
            Toast.LENGTH_SHORT,
        ).show()
    }

    // Notification / shortcut / tile deep link: open a session or start a new chat.
    LaunchedEffect(openSessionId) {
        val id = openSessionId ?: return@LaunchedEffect
        showSettings = false
        showWorkspace = false
        showTerminal = false
        showDetail = false
        if (!busy) {
            if (id == "__new__") vm.newChat() else vm.openChat(id)
            input = ""
            pending = emptyList()
        }
        onOpenSessionConsumed()
    }

    if (showSettings) {
        SettingsScreen(onClose = { showSettings = false }, vm = vm)
        return
    }
    if (showWorkspace) {
        WorkspaceScreen(onClose = { showWorkspace = false }, vm = vm, workspaceName = currentWorkspaceName)
        return
    }
    if (showTerminal) {
        TerminalScreen(vm = vm, onClose = { showTerminal = false })
        return
    }
    if (showJobs) {
        JobsScreen(vm = vm, onClose = { showJobs = false })
        return
    }
    if (showAutomation) {
        AutomationScreen(vm = vm, onClose = { showAutomation = false })
        return
    }
    if (showDetail) {
        ChatScreenSessionDetail(vm = vm, onClose = { showDetail = false })
        return
    }

    approval?.let { req -> ApprovalDialog(req, vm) }
    question?.let { req -> QuestionCardDialog(req, vm) }
    if (showUsageDialog) UsageDialog(usage) { showUsageDialog = false }
    if (showPermDialog) PermissionPresetDialog(
        current = vm.currentSession?.permMode ?: "ask",
        onPick = { vm.setPermMode(it); showPermDialog = false },
        onDismiss = { showPermDialog = false },
    )
    if (showModelDialog) ModelPickerDialog(
        models = modelList,
        current = vm.modelId,
        onPick = { vm.selectModel(it) },
        onDismiss = { showModelDialog = false },
    )
    if (showReasoningDialog) {
        val options = listOf(
            "auto" to "Auto（跟随模型默认）",
            "off" to "Off（关闭思考）",
            "low" to "Low（低）",
            "high" to "High（高，默认）",
            "max" to "Max（最大）",
        )
        AlertDialog(
            onDismissRequest = { showReasoningDialog = false },
            title = { Text("推理强度") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("DeepSeek 官方 API 使用该设置切换思考模式与推理强度（low / high / max / off）；其他兼容接口忽略。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    options.forEach { (v, label) ->
                        Surface(
                            onClick = { vm.setReasoningEffort(v); showReasoningDialog = false },
                            shape = RoundedCornerShape(10.dp),
                            color = if (reasoningEffort == v) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(label, modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp), style = MaterialTheme.typography.bodySmall) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showReasoningDialog = false }) { Text("关闭") } },
        )
    }
    if (showHelpDialog) HelpDialog { showHelpDialog = false }
    if (showGoalDialog) GoalDialog(
        initial = vm.currentSession?.goal.orEmpty(),
        onSave = { vm.setGoal(it) },
        onDismiss = { showGoalDialog = false },
    )
    if (showExportDialog) ExportChoiceDialog(
        onSave = { vm.exportSession(share = false) },
        onShare = { vm.exportSession(share = true) },
        onDismiss = { showExportDialog = false },
    )
    if (showSendMenu) SendModeDialog(
        hasUploads = pending.isNotEmpty(),
        onSteer = {
            val t = input; val ups = pending
            if (t.isNotBlank() || ups.isNotEmpty()) {
                input = ""; pending = emptyList()
                vm.send(t, ups, "steer")
            }
        },
        onQueue = {
            val t = input; val ups = pending
            if (t.isNotBlank() || ups.isNotEmpty()) {
                input = ""; pending = emptyList()
                vm.send(t, ups, "queue")
            }
        },
        onStopAndSend = {
            val t = input; val ups = pending
            if (t.isNotBlank() || ups.isNotEmpty()) {
                input = ""; pending = emptyList()
                vm.stopAndSend(t, ups)
            } else vm.stop()
        },
        onDismiss = { showSendMenu = false },
    )
    artifactPath?.let { path -> ArtifactDialog(vm, path) { artifactPath = null } }
    editTarget?.let { item ->
        var newText by remember(item.id) { mutableStateOf(item.text) }
        AlertDialog(
            onDismissRequest = { editTarget = null },
            title = { Text("编辑并重发") },
            text = {
                OutlinedTextField(
                    value = newText,
                    onValueChange = { newText = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 260.dp),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val id = item.id
                    editTarget = null
                    if (newText.isNotBlank()) vm.editAndResend(id, newText)
                }) { Text("发送") }
            },
            dismissButton = { TextButton(onClick = { editTarget = null }) { Text("取消") } },
        )
    }
    previewImage?.let { path ->
        ImagePreviewDialog(path, onSave = { vm.saveImagePathToGallery(path) }) { previewImage = null }
    }

    LaunchedEffect(items.size, status, liveSteps.size, liveSteps.lastOrNull()?.status, streamText.length, queued.size, todos.size, busy) {
        val total = listState.layoutInfo.totalItemsCount
        if (total > 0) listState.animateScrollToItem(total - 1)
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            SessionDrawer(
                vm = vm,
                currentSessionId = vm.currentSession?.id,
                workspaces = workspaces,
                sessions = sessions,
                folders = folders,
                currentWorkspaceId = currentWorkspaceId,
                onNewChat = {
                    vm.newChat()
                    input = ""
                    pending = emptyList()
                    quote = null
                    scope.launch { drawerState.close() }
                },
                onNewWorkspace = { showNewWorkspace = true },
                onOpenWorkspace = { id ->
                    if (!busy) {
                        vm.openWorkspace(id)
                        input = ""
                        pending = emptyList()
                        quote = null
                    }
                    scope.launch { drawerState.close() }
                },
                onOpen = { id ->
                    if (!busy) {
                        vm.openChat(id)
                        input = ""
                        pending = emptyList()
                        quote = null
                    }
                    scope.launch { drawerState.close() }
                },
                onRenameWorkspace = { renameWsTarget = it },
                onDeleteWorkspace = { deleteWsTarget = it },
                onRename = { renameTarget = it },
                onDelete = { deleteTarget = it },
                onWorkspaceFiles = { showWorkspace = true; scope.launch { drawerState.close() } },
                onJobs = { showJobs = true; scope.launch { drawerState.close() } },
                onAutomation = { showAutomation = true; scope.launch { drawerState.close() } },
                onTerminal = { showTerminal = true; scope.launch { drawerState.close() } },
                onSettings = { showSettings = true; scope.launch { drawerState.close() } },
            )
        },
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                    title = {
                        Column(modifier = Modifier.clickable { showDetail = true }) {
                            Text(
                                vm.currentSession?.title ?: "KotHarness",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "$currentWorkspaceName · ${vm.providerId} · ${vm.modelId.ifBlank { "未选模型" }}" +
                                    (if (mode == AgentMode.PLAN && vm.currentSession?.permMode != "plan") " · Plan" else "") +
                                    (vm.currentSession?.permMode?.takeIf { it != "ask" }?.let { if (it == "auto") " · 完全权限" else " · 只读" } ?: ""),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Filled.Menu, contentDescription = "工作区与对话")
                        }
                    },
                    actions = {
                        // Context usage moved out of the input bar: compact ring in the top bar.
                        ContextRing(usage) { showUsageDialog = true }
                        IconButton(onClick = { showWorkspace = true }) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = "工作区文件")
                        }
                        IconButton(onClick = {
                            try {
                                val title = vm.currentSession?.title?.takeIf { it.isNotBlank() } ?: "KotHarness"
                                val transcript = vm.shareTranscript()
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, title)
                                    putExtra(Intent.EXTRA_TITLE, title)
                                    putExtra(Intent.EXTRA_TEXT, transcript)
                                    clipData = ClipData.newPlainText(title, transcript)
                                }
                                context.startActivity(Intent.createChooser(send, "分享对话"))
                            } catch (e: Exception) {
                                Toast.makeText(context, "分享失败：${e.message ?: e}", Toast.LENGTH_SHORT).show()
                            }
                        }) { Icon(Icons.Filled.Share, contentDescription = "分享对话") }
                    },
                )
            },
            bottomBar = {
                Composer(
                    input = input,
                    onInput = { input = it },
                    pending = pending,
                    onRemovePending = { p -> pending = pending - p },
                    onPreviewImage = { previewImage = it },
                    busy = busy,
                    attaching = attaching > 0,
                    status = status,
                    onAttach = { showAttachMenu = true },
                    onSend = {
                        val text = input
                        val ups = pending
                        if (text.isNotBlank() || ups.isNotEmpty()) {
                            val q = quote
                            val finalPrompt = if (q.isNullOrBlank()) text else "> " + q.replace("\n", "\n> ") + "\n\n" + text
                            input = ""
                            pending = emptyList()
                            quote = null
                            vm.send(finalPrompt, ups)
                        }
                    },
                    onSendLongPress = { if (busy) showSendMenu = true else {
                        val text = input; val ups = pending
                        if (text.isNotBlank() || ups.isNotEmpty()) {
                            val q = quote
                            val finalPrompt = if (q.isNullOrBlank()) text else "> " + q.replace("\n", "\n> ") + "\n\n" + text
                            input = ""; pending = emptyList(); quote = null; vm.send(finalPrompt, ups)
                        }
                    } },
                    onStop = { vm.stop() },
                    queued = queued,
                    onWithdrawQueued = { id -> vm.withdrawQueued(id)?.let { input = it } },
                    onPromoteQueued = { id -> vm.promoteQueued(id) },
                    todos = todos,
                    goal = vm.currentSession?.goal,
                    goalPaused = vm.currentSession?.goalPaused == true,
                    onEditGoal = { showGoalDialog = true },
                    onToggleGoalPause = { vm.setGoalPaused(!(vm.currentSession?.goalPaused ?: false)) },
                    onClearGoal = { vm.setGoal(null) },
                    skills = skills,
                    onCommand = { cmd ->
                        when (cmd) {
                            "new" -> { vm.newChat(); input = ""; pending = emptyList(); quote = null }
                            "plan" -> { vm.setMode(if (mode == AgentMode.PLAN) AgentMode.BUILD else AgentMode.PLAN); input = "" }
                            "model" -> { showModelDialog = true; input = "" }
                            "compress" -> { vm.compressNow(); input = "" }
                            "permissions" -> { showPermDialog = true; input = "" }
                            "export" -> { showExportDialog = true; input = "" }
                            "file" -> { pickFile.launch("*/*"); input = "" }
                            "help" -> { showHelpDialog = true; input = "" }
                        }
                    },
                    sessions = sessions.filter { it.parentId == null && !it.archived },
                    files = mentionFiles,
                    onPickSessionMention = { s ->
                        val ref = vm.sessionReference(s.id) ?: "引用对话「${s.title}」"
                        input = input.replace(Regex("(?:^|\\s)@[^\\s@]*$"), "").trimEnd() + "\n" + ref
                    },
                    quote = quote,
                    onClearQuote = { quote = null },
                    providerLabel = vm.providerNames[vm.providerId] ?: vm.providerId,
                    modelLabel = vm.modelId.ifBlank { "未选择模型" },
                    reasoningEffort = reasoningEffort,
                    onModelClick = { showModelDialog = true },
                    onReasoningClick = { showReasoningDialog = true },
                )
            },
        ) { padding ->
            if (items.isEmpty()) {
                WelcomePane(
                    modifier = Modifier.padding(padding),
                    busy = busy,
                    onPick = { input = it },
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(items, key = { "${it.role}-${it.id}" }) { item ->
                        ChatMessageRow(
                            item = item,
                            vm = vm,
                            onPreviewImage = { previewImage = it },
                            onQuote = { q -> quote = q },
                            onEdit = { editTarget = it },
                            onArtifact = { artifactPath = it },
                            isLast = item === items.lastOrNull(),
                        )
                    }
                    if (busy) {
                        item("live") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (liveSteps.isNotEmpty()) LiveProcessCard(liveSteps, status, vm)
                                else LiveStatusRow(status)
                                if (streamText.isNotEmpty()) StreamingBubble(streamText)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAttachMenu) {
        AlertDialog(
            onDismissRequest = { showAttachMenu = false },
            title = { Text("添加附件") },
            text = { Text("图片可多选，选完显示缩略图，点开可看大图。文件：PDF、Word .docx、Excel .xlsx/.xls、PPT .pptx 和文本/代码/数据（txt、md、sql、csv、json、xml、html、日志等，UTF-8/GBK/UTF-16）会直接提取内容；其余二进制的存到工作区 uploads/，由 Agent 用 Ubuntu 里的 Python 或命令行工具继续解析。选完不解析，点发送后才开始解析。") },
            confirmButton = {
                Row {
                    IconButton(onClick = { showAttachMenu = false; launchCamera() }) {
                        Icon(Icons.Filled.PhotoCamera, contentDescription = "拍照")
                    }
                    TextButton(onClick = {
                        showAttachMenu = false
                        pickImages.launch("image/*")
                    }) { Text("选图片") }
                    TextButton(onClick = {
                        showAttachMenu = false
                        pickFile.launch("*/*")
                    }) { Text("选文件") }
                }
            },
            dismissButton = { TextButton(onClick = { showAttachMenu = false }) { Text("取消") } },
        )
    }

    renameTarget?.let { s ->
        var newTitle by remember(s.id) { mutableStateOf(s.title) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("重命名对话") },
            text = {
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.renameChat(s.id, newTitle)
                    renameTarget = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("取消") } },
        )
    }

    deleteTarget?.let { s ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除对话？") },
            text = { Text("会删除「${s.title}」的全部消息与待办，无法恢复。") },
            confirmButton = {
                TextButton(
                    onClick = { vm.deleteChat(s.id); deleteTarget = null },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
        )
    }

    if (showNewWorkspace) {
        var wsName by remember { mutableStateOf("工作区 ${workspaces.size + 1}") }
        AlertDialog(
            onDismissRequest = { showNewWorkspace = false },
            title = { Text("新建工作区") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = wsName,
                        onValueChange = { wsName = it },
                        singleLine = true,
                        label = { Text("工作区名称") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "每个工作区有独立的文件目录（/workspace）和自己的对话列表，名称之后也能改。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.createWorkspace(wsName.ifBlank { "新工作区" })
                    showNewWorkspace = false
                    input = ""
                    pending = emptyList()
                    scope.launch { drawerState.close() }
                }) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { showNewWorkspace = false }) { Text("取消") } },
        )
    }

    renameWsTarget?.let { w ->
        var wsName by remember(w.id) { mutableStateOf(w.name) }
        AlertDialog(
            onDismissRequest = { renameWsTarget = null },
            title = { Text("重命名工作区") },
            text = {
                OutlinedTextField(
                    value = wsName,
                    onValueChange = { wsName = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.renameWorkspace(w.id, wsName)
                    renameWsTarget = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renameWsTarget = null }) { Text("取消") } },
        )
    }

    deleteWsTarget?.let { w ->
        AlertDialog(
            onDismissRequest = { deleteWsTarget = null },
            title = { Text("删除工作区？") },
            text = { Text("会删除工作区「${w.name}」里的全部对话和文件（工作区目录整体删除），无法恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.deleteWorkspace(w.id)
                        deleteWsTarget = null
                        input = ""
                        pending = emptyList()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { deleteWsTarget = null }) { Text("取消") } },
        )
    }
}

// ---------------------------------------------------------------------------
// Approval card (OpenCode-style allow / deny, plus remember for this tool)
// ---------------------------------------------------------------------------

@Composable
private fun ApprovalDialog(req: ApprovalRequest, vm: AgentViewModel) {
    AlertDialog(
        onDismissRequest = { vm.answerApproval(ApprovalDecision.DENY) },
        icon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null) },
        title = { Text(req.tool, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("允许执行吗？", style = MaterialTheme.typography.bodyMedium)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SelectionContainer {
                        Text(
                            text = req.detail,
                            modifier = Modifier
                                .heightIn(max = 220.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { vm.answerApproval(ApprovalDecision.ALLOW_ONCE) }) { Text("允许") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { vm.answerApproval(ApprovalDecision.DENY) }) { Text("拒绝") }
                TextButton(onClick = { vm.answerApproval(ApprovalDecision.ALLOW_ALWAYS) }) { Text("始终允许") }
            }
        },
    )
}

// ---------------------------------------------------------------------------
// Drawer: workspaces -> conversations (Codex-style hierarchy)
// ---------------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionDrawer(
    vm: AgentViewModel,
    currentSessionId: String?,
    workspaces: List<StoredWorkspace>,
    sessions: List<StoredSession>,
    folders: List<StoredFolder>,
    currentWorkspaceId: String,
    onNewChat: () -> Unit,
    onNewWorkspace: () -> Unit,
    onOpenWorkspace: (String) -> Unit,
    onOpen: (String) -> Unit,
    onRenameWorkspace: (StoredWorkspace) -> Unit,
    onDeleteWorkspace: (StoredWorkspace) -> Unit,
    onRename: (StoredSession) -> Unit,
    onDelete: (StoredSession) -> Unit,
    onWorkspaceFiles: () -> Unit,
    onJobs: () -> Unit,
    onAutomation: () -> Unit,
    onTerminal: () -> Unit,
    onSettings: () -> Unit,
) {
    val dateFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var showFolderDialog by remember { mutableStateOf(false) }
    var moveTarget by remember { mutableStateOf<StoredSession?>(null) }
    var moveSelection by remember { mutableStateOf(false) }
    val searchResults by produceState<List<StoredSession>>(initialValue = sessions, sessions, query) {
        value = if (query.isBlank()) sessions else withContext(Dispatchers.IO) { vm.searchSessions(query) }
    }
    val shownSessions = searchResults.filter { s ->
        s.parentId == null && when (filter) {
            "archived" -> s.archived
            "unread" -> !s.archived && s.unread
            "pending" -> !s.archived && s.pendingKind != null
            else -> !s.archived
        }
    }
    if (showFolderDialog) {
        var name by remember { mutableStateOf("新文件夹") }
        var emoji by remember { mutableStateOf("📁") }
        AlertDialog(
            onDismissRequest = { showFolderDialog = false },
            title = { Text("新建文件夹") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        listOf("📁", "📚", "💼", "🧪", "💡", "⭐", "🎯", "🛠", "📝").forEach { e ->
                            FilterChip(selected = emoji == e, onClick = { emoji = e }, label = { Text(e, fontSize = 16.sp) })
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = { vm.createFolder(name, emoji, ""); showFolderDialog = false }) { Text("创建") } },
            dismissButton = { TextButton(onClick = { showFolderDialog = false }) { Text("取消") } },
        )
    }
    if (moveTarget != null || moveSelection) {
        AlertDialog(
            onDismissRequest = { moveTarget = null; moveSelection = false },
            title = { Text(if (moveSelection) "移动 ${selected.size} 个对话" else "移动到文件夹") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Surface(
                        onClick = {
                            val ids = if (moveSelection) selected else setOfNotNull(moveTarget?.id)
                            vm.batchMove(ids, null); selected = emptySet(); moveTarget = null; moveSelection = false
                        },
                        shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth(),
                    ) { Text("无文件夹", modifier = Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall) }
                    folders.forEach { f ->
                        Surface(
                            onClick = {
                                val ids = if (moveSelection) selected else setOfNotNull(moveTarget?.id)
                                vm.batchMove(ids, f.id); selected = emptySet(); moveTarget = null; moveSelection = false
                            },
                            shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth(),
                        ) { Text("${f.emoji} ${f.name}".trim(), modifier = Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall) }
                    }
                    if (folders.isEmpty()) Text("还没有文件夹；点当前工作区右侧的 📁+ 新建。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton(onClick = { moveTarget = null; moveSelection = false }) { Text("取消") } },
        )
    }
    ModalDrawerSheet(
        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.widthIn(max = 336.dp).fillMaxWidth(0.88f),
    ) {
        Column(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                Surface(color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(14.dp), modifier = Modifier.size(42.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(22.dp)) }
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("KotHarness", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("工作区 → 对话 · 本机 Agent", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onNewChat, modifier = Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(15.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("新对话", maxLines = 1)
                }
                OutlinedButton(onClick = onNewWorkspace, modifier = Modifier.height(44.dp), shape = RoundedCornerShape(15.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Icon(Icons.Filled.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("工作区", maxLines = 1)
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜索对话（标题和内容）") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, contentDescription = "清空搜索", modifier = Modifier.size(16.dp)) }
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
                listOf("all" to "全部", "unread" to "未读", "pending" to "待确认", "archived" to "归档").forEach { (v, label) ->
                    FilterChip(selected = filter == v, onClick = { filter = v }, label = { Text(label, style = MaterialTheme.typography.labelSmall) })
                }
            }
            if (selected.isNotEmpty()) {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("已选 ${selected.size}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { vm.batchArchive(selected, true); selected = emptySet() }) { Text("归档") }
                        TextButton(onClick = { moveSelection = true }) { Text("移动") }
                        TextButton(onClick = { vm.batchDelete(selected); selected = emptySet() }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                        IconButton(onClick = { selected = emptySet() }, modifier = Modifier.size(28.dp)) { Icon(Icons.Filled.Close, contentDescription = "取消多选", modifier = Modifier.size(15.dp)) }
                    }
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                workspaces.forEach { ws ->
                    val wsSelected = ws.id == currentWorkspaceId
                    val wsSessions = shownSessions.filter { it.workspaceId == ws.id }
                    val wsFolders = folders.filter { it.workspaceId == ws.id }
                    Surface(
                        onClick = { onOpenWorkspace(ws.id) },
                        shape = RoundedCornerShape(16.dp),
                        color = if (wsSelected) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp, end = 0.dp, top = 3.dp, bottom = 3.dp)) {
                            Icon(if (wsSelected) Icons.Filled.FolderOpen else Icons.Filled.Folder, contentDescription = null, tint = if (wsSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(ws.name, style = MaterialTheme.typography.titleSmall, fontWeight = if (wsSelected) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(wsSessions.size.toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (wsSelected) {
                                IconButton(onClick = { showFolderDialog = true }, modifier = Modifier.size(34.dp)) { Icon(Icons.Filled.CreateNewFolder, contentDescription = "新建文件夹", modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                            IconButton(onClick = { onRenameWorkspace(ws) }, modifier = Modifier.size(34.dp)) { Icon(Icons.Filled.Edit, contentDescription = "重命名工作区", modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                            IconButton(onClick = { onDeleteWorkspace(ws) }, enabled = workspaces.size > 1, modifier = Modifier.size(34.dp)) { Icon(Icons.Filled.Delete, contentDescription = "删除工作区", modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                    @Composable
                    fun sessionRow(s: StoredSession) {
                        val isSel = s.id in selected
                        val checked = selected.isNotEmpty()
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (s.id == currentSessionId) MaterialTheme.colorScheme.primaryContainer else if (isSel) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, top = 2.dp, bottom = 2.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 12.dp, top = 3.dp, bottom = 3.dp, end = 4.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f).combinedClickable(
                                        onClick = {
                                            if (checked) selected = if (isSel) selected - s.id else selected + s.id
                                            else onOpen(s.id)
                                        },
                                        onLongClick = { selected = if (isSel) selected - s.id else selected + s.id },
                                    ),
                                ) {
                                    if (checked) {
                                        Icon(if (isSel) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, contentDescription = "选择", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (s.pinned) { Icon(Icons.Filled.PushPin, contentDescription = "置顶", modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.primary) ; Spacer(Modifier.width(3.dp)) }
                                            if (s.id == currentSessionId) { Text(s.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)) }
                                            else Text(s.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                            if (s.unread) { Box(Modifier.padding(start = 4.dp).size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error)) }
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text("${dateFmt.format(Date(s.updatedAt))} · ${s.messageCount} 条" + (if (s.mode == "plan") " · Plan" else "") + (if (s.permMode == "auto") " · 完全权限" else ""), style = MaterialTheme.typography.labelSmall, color = if (s.id == currentSessionId) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f) else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            s.pendingKind?.let { pk ->
                                                Spacer(Modifier.width(5.dp))
                                                Text(if (pk == "question") "待回答" else "待确认", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                }
                                if (!checked) {
                                    var menuOpen by remember(s.id) { mutableStateOf(false) }
                                    Box {
                                        DotsMenuButton(contentDescription = "对话操作", onClick = { menuOpen = true })
                                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                            val close = { menuOpen = false }
                                            DropdownMenuItem(text = { Text(if (s.pinned) "取消置顶" else "置顶") }, onClick = { close(); vm.setPinned(s.id, !s.pinned) })
                                            DropdownMenuItem(text = { Text(if (s.archived) "取消归档" else "归档") }, onClick = { close(); vm.setArchived(s.id, !s.archived) })
                                            DropdownMenuItem(text = { Text("移动到文件夹…") }, onClick = { close(); moveTarget = s })
                                            DropdownMenuItem(text = { Text("重命名") }, onClick = { close(); onRename(s) })
                                            if (s.unread) DropdownMenuItem(text = { Text("标为已读") }, onClick = { close(); vm.setUnread(s.id, false) })
                                            DropdownMenuItem(text = { Text("删除") }, onClick = { close(); onDelete(s) })
                                        }
                                    }
                                }
                            }
                        }
                    }
                    wsFolders.forEach { folder ->
                        val fSessions = wsSessions.filter { it.folderId == folder.id }
                        if (fSessions.isNotEmpty() || wsSelected) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 30.dp, top = 4.dp, bottom = 1.dp, end = 4.dp)) {
                                Text("${folder.emoji} ${folder.name}".trim(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                                Text("${fSessions.size}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                IconButton(onClick = { vm.deleteFolder(folder.id) }, modifier = Modifier.size(28.dp)) { Icon(Icons.Filled.Close, contentDescription = "删除文件夹", modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                            fSessions.forEach { sessionRow(it) }
                        }
                    }
                    val ungrouped = wsSessions.filter { s -> s.folderId == null || wsFolders.none { it.id == s.folderId } }
                    if (ungrouped.isEmpty() && wsSessions.isEmpty() && wsFolders.isEmpty()) {
                        Text("暂无对话", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 40.dp, top = 2.dp, bottom = 6.dp))
                    }
                    ungrouped.forEach { sessionRow(it) }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            Column {
                DrawerEntry(Icons.Filled.FolderOpen, "工作区文件", onWorkspaceFiles)
                DrawerEntry(Icons.Filled.Autorenew, "后台任务", onJobs)
                DrawerEntry(Icons.Filled.Schedule, "自动化任务", onAutomation)
                DrawerEntry(Icons.Filled.Terminal, "终端", onTerminal)
                DrawerEntry(Icons.Filled.Settings, "设置", onSettings)
            }
        }
    }
}

@Composable
private fun DrawerEntry(icon: ImageVector, label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = Color.Transparent,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Text(label, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

// ---------------------------------------------------------------------------
// Messages
// ---------------------------------------------------------------------------

@Composable
private fun ChatMessageRow(
    item: ChatItem,
    vm: AgentViewModel,
    onPreviewImage: (String) -> Unit,
    onQuote: (String) -> Unit,
    onEdit: (ChatItem) -> Unit,
    onArtifact: (String) -> Unit,
    isLast: Boolean,
) {
    when (item.role) {
        "user" -> UserBubble(item, vm, onPreviewImage, onQuote, onEdit, onArtifact)
        "error" -> ErrorBubble(item)
        else -> AssistantMessage(item, vm, onQuote, onArtifact, isLast)
    }
}

private fun shareMessageText(context: Context, title: String, text: String) {
    try {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
            clipData = ClipData.newPlainText(title, text)
        }
        context.startActivity(Intent.createChooser(send, "分享消息"))
    } catch (e: Exception) {
        Toast.makeText(context, "分享失败：${e.message ?: e}", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun UserBubble(
    item: ChatItem,
    vm: AgentViewModel,
    onPreviewImage: (String) -> Unit,
    onQuote: (String) -> Unit,
    onEdit: (ChatItem) -> Unit,
    @Suppress("UNUSED_PARAMETER") onArtifact: (String) -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val refs = item.attachments.map { decodeAttachment(it) }
    val images = refs.filter { it.path != null && isImagePath(it.path) }
    val files = refs.filter { it.path == null || !isImagePath(it.path) }
    val hasSecret = SecretMask.hasSecret(item.text)
    var reveal by remember(item.id) { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.Top) {
            Surface(
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.widthIn(max = 286.dp),
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (images.isNotEmpty()) {
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            images.forEach { ref ->
                                val path = ref.path!!
                                val bitmap = rememberImage(path, maxDim = 360)
                                Box(
                                    modifier = Modifier.size(132.dp).clip(RoundedCornerShape(12.dp)).clickable { onPreviewImage(path) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (bitmap != null) {
                                        Image(bitmap = bitmap, contentDescription = ref.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    } else {
                                        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                                            Box(contentAlignment = Alignment.Center) { Text("🖼 " + ref.name.take(12), style = MaterialTheme.typography.labelSmall) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (files.isNotEmpty()) {
                        Text(
                            "📎 " + files.joinToString(" · ") { it.name.take(24) },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                        )
                    }
                    if (item.text.isNotBlank()) {
                        val shown = if (hasSecret && !reveal) SecretMask.mask(item.text) else item.text
                        Row(verticalAlignment = Alignment.Top) {
                            SelectionContainer(modifier = Modifier.weight(1f, fill = false)) {
                                Text(shown, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                            if (hasSecret) {
                                IconButton(onClick = { reveal = !reveal }, modifier = Modifier.size(24.dp)) {
                                    Icon(if (reveal) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = if (reveal) "隐藏凭据" else "显示原文", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.width(2.dp))
            MessageMenu(
                isUser = true,
                onCopy = { clipboard.setText(AnnotatedString(item.text)); Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show() },
                onShare = { shareMessageText(context, "用户消息", item.text) },
                onQuote = { onQuote(item.text.take(1500)) },
                onRegenerate = null,
                onEdit = { onEdit(item) },
                onFork = { vm.forkFromMessage(item.id) },
                onSaveImage = images.firstOrNull()?.path?.let { p -> { vm.saveImagePathToGallery(p) } },
            )
        }
    }
}

@Composable
private fun ErrorBubble(item: ChatItem) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.widthIn(max = 340.dp)) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(item.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}

private fun usageFooter(trace: List<String>): String {
    val steps = TraceCodec.decodeAll(trace)
    if (steps.isEmpty()) return ""
    val toolCount = steps.count { it.kind == "tool" }
    val totalMs = steps.sumOf { it.durationMs }
    var input = 0L; var output = 0L
    for (s in steps) if (s.kind == "think") {
        Regex("输入 (\\d+) tokens").find(s.result)?.groupValues?.get(1)?.toLongOrNull()?.let { input += it }
        Regex("输出 (\\d+) tokens").find(s.result)?.groupValues?.get(1)?.toLongOrNull()?.let { output += it }
    }
    return buildList {
        if (toolCount > 0) add("$toolCount 次工具")
        if (totalMs > 0) add(String.format(Locale.ROOT, "%.1fs", totalMs / 1000.0))
        if (input > 0 || output > 0) add("输入 $input / 输出 $output tokens")
    }.joinToString(" · ")
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AssistantMessage(
    item: ChatItem,
    vm: AgentViewModel,
    onQuote: (String) -> Unit,
    onArtifact: (String) -> Unit,
    isLast: Boolean,
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val hasSecret = SecretMask.hasSecret(item.text)
    var reveal by remember(item.id) { mutableStateOf(false) }
    val footer = remember(item.id, item.trace) { usageFooter(item.trace) }
    val paths = remember(item.id, item.trace) { artifactPaths(item.trace) }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(28.dp).padding(top = 2.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(15.dp))
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f).widthIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            if (item.trace.isNotEmpty()) TraceBlock(item, vm)
            ArtifactChipRow(vm, paths, onOpen = onArtifact)
            Surface(
                shape = RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.combinedClickable(
                    onClick = {},
                    onLongClick = {
                        clipboard.setText(AnnotatedString(item.text))
                        Toast.makeText(context, "已复制回复", Toast.LENGTH_SHORT).show()
                    },
                ),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    MarkdownText(
                        text = if (hasSecret && !reveal) SecretMask.mask(item.text) else item.text,
                        modifier = Modifier.weight(1f, fill = false).padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                    if (hasSecret) {
                        IconButton(onClick = { reveal = !reveal }, modifier = Modifier.size(30.dp)) {
                            Icon(if (reveal) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = if (reveal) "隐藏凭据" else "显示原文", modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (footer.isNotBlank()) {
                    Text(
                        footer,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else Spacer(Modifier.weight(1f))
                MessageMenu(
                    isUser = false,
                    onCopy = { clipboard.setText(AnnotatedString(item.text)); Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show() },
                    onShare = { shareMessageText(context, "助手回复", item.text) },
                    onQuote = { onQuote(item.text.take(1500)) },
                    onRegenerate = if (isLast) ({ vm.regenerateLast() }) else null,
                    onEdit = null,
                    onFork = { vm.forkFromMessage(item.id) },
                )
            }
        }
    }
}

@Composable
private fun TraceBlock(item: ChatItem, vm: AgentViewModel) {
    val steps = remember(item.id, item.trace) { TraceCodec.decodeAll(item.trace) }
    var expanded by remember(item.id) { mutableStateOf(false) }
    if (steps.isEmpty()) return
    val toolNames = steps.filter { it.kind == "tool" }.map { it.name }.distinct()
    val failedCount = steps.count { it.isFailed }
    val summaryLine = buildString {
        if (toolNames.isNotEmpty()) append(toolNames.joinToString(" → "))
        if (failedCount > 0) {
            if (isNotEmpty()) append(" · ")
            append("$failedCount 失败")
        }
        if (isEmpty()) append("思考 ${steps.count { it.kind == "think" }} 轮")
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        onClick = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Terminal, contentDescription = null,
                    tint = if (failedCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "过程 · ${steps.size} 步",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    summaryLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (expanded) {
                Spacer(Modifier.height(6.dp))
                steps.forEachIndexed { index, step ->
                    TraceStepRow(index, step, live = false, onTranslate = { text, cb -> vm.translateText(text, cb) })
                }
            }
        }
    }
}

/** Live, auto-expanded process card shown in the chat while the agent turn is running. */
@Composable
private fun LiveProcessCard(steps: List<TraceStep>, status: String, vm: AgentViewModel? = null) {
    val running = steps.lastOrNull { it.isRunning }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "运行过程 · ${steps.size} 步",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                val heading = when {
                    running != null -> stepRunningLabel(running)
                    status.isNotBlank() -> status
                    else -> "运行中…"
                }
                Text(
                    heading,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            steps.forEachIndexed { index, step ->
                TraceStepRow(index, step, live = true, onTranslate = vm?.let { v -> { text: String, cb: (String?) -> Unit -> v.translateText(text, cb) } })
            }
        }
    }
}

private fun stepTitle(step: TraceStep): String = when (step.kind) {
    "tool" -> step.name
    "think" -> if (step.isRunning) "思考中" else "思考"
    "attach" -> step.name.ifBlank { "解析附件" }
    else -> step.name.ifBlank { if (step.kind == "note") "过程" else step.kind }
}

private fun stepRunningLabel(step: TraceStep): String = when (step.kind) {
    "tool" -> "调用 ${step.name}…"
    "think" -> "思考中…"
    "attach" -> "解析附件…"
    else -> "运行中…"
}

private fun formatDuration(ms: Long): String = when {
    ms < 1000 -> "${ms}ms"
    ms < 60_000 -> String.format(Locale.ROOT, "%.1fs", ms / 1000.0)
    else -> "${ms / 60_000}m ${(ms % 60_000) / 1000}s"
}

/** One trace step: icon + title + duration/usage/result previews (args for tools, reasoning for thinking). */
@Composable
private fun TraceStepRow(
    index: Int,
    step: TraceStep,
    live: Boolean,
    onTranslate: ((String, (String?) -> Unit) -> Unit)? = null,
) {
    var translation by remember(step.ts, step.detail) { mutableStateOf<String?>(null) }
    var translating by remember(step.ts) { mutableStateOf(false) }
    val accent = when {
        step.isFailed -> MaterialTheme.colorScheme.error
        step.isRunning -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val kindIcon: ImageVector = when (step.kind) {
        "tool" -> Icons.Filled.Terminal
        "think" -> Icons.Filled.Lightbulb
        "attach" -> Icons.Filled.AttachFile
        else -> Icons.Filled.AutoAwesome
    }
    val mono = step.kind == "tool" || step.kind == "think"
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${index + 1}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(20.dp),
            )
            if (step.isRunning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(13.dp),
                    strokeWidth = 2.dp,
                    color = accent,
                )
            } else {
                Icon(kindIcon, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
            }
            Spacer(Modifier.width(6.dp))
            Text(
                stepTitle(step),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = if (step.kind == "tool") FontFamily.Monospace else FontFamily.Default,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = if (step.kind == "tool") accent else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val meta = buildList {
                if (step.isFailed) add("失败")
                if (step.durationMs > 0) add(formatDuration(step.durationMs))
            }.joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(meta, style = MaterialTheme.typography.labelSmall, color = accent, maxLines = 1)
            }
        }
        if (step.detail.isNotBlank()) {
            Text(
                step.detail,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (live) 3 else 5,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 26.dp),
            )
        }
        if (step.result.isNotBlank()) {
            Text(
                if (step.kind == "tool") "→ ${step.result}" else step.result,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
                ),
                color = if (step.isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (live) 4 else 8,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 26.dp),
            )
        }
        if (step.kind == "think" && !step.isRunning && step.detail.isNotBlank() && onTranslate != null) {
            TextButton(
                onClick = {
                    if (!translating) {
                        translating = true
                        onTranslate(step.detail) { r -> translating = false; translation = r ?: "翻译失败" }
                    }
                },
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                modifier = Modifier.padding(start = 26.dp).height(24.dp),
            ) {
                Text(if (translating) "翻译中…" else "翻译思考", style = MaterialTheme.typography.labelSmall)
            }
            translation?.let { t ->
                SelectionContainer {
                    Text(
                        "译：$t",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 26.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveStatusRow(status: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 36.dp, top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(14.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            status.ifBlank { "运行中…" },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PlanCard(todos: List<TodoEntry>) {
    val done = todos.count { it.status == TodoEntry.COMPLETED }
    val active = todos.firstOrNull { it.status == TodoEntry.IN_PROGRESS }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Lightbulb, contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "计划 · $done/${todos.size}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (active != null) {
                    Text("进行中", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
            LinearProgressIndicator(
                progress = { if (todos.isEmpty()) 0f else done.toFloat() / todos.size },
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            )
            todos.forEach { t ->
                Row(verticalAlignment = Alignment.Top) {
                    val (icon, tint) = when (t.status) {
                        TodoEntry.COMPLETED -> Icons.Filled.CheckCircle to MaterialTheme.colorScheme.primary
                        TodoEntry.IN_PROGRESS -> Icons.Filled.Autorenew to MaterialTheme.colorScheme.tertiary
                        TodoEntry.CANCELLED -> Icons.Filled.Cancel to MaterialTheme.colorScheme.onSurfaceVariant
                        else -> Icons.Filled.RadioButtonUnchecked to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Icon(icon, contentDescription = t.status, tint = tint, modifier = Modifier.size(17.dp).padding(top = 1.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        t.content,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (t.status == TodoEntry.COMPLETED || t.status == TodoEntry.CANCELLED)
                            MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        textDecoration = if (t.status == TodoEntry.COMPLETED || t.status == TodoEntry.CANCELLED)
                            androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Composer
// ---------------------------------------------------------------------------

@Composable
private fun reasoningLabel(value: String): String = when (value.lowercase()) {
    "auto" -> "Auto"
    "off", "none", "disabled" -> "Off"
    "low" -> "Low"
    "max" -> "Max"
    else -> "High"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Composer(
    input: String,
    onInput: (String) -> Unit,
    pending: List<PendingUpload>,
    onRemovePending: (PendingUpload) -> Unit,
    onPreviewImage: (String) -> Unit,
    busy: Boolean,
    attaching: Boolean,
    status: String,
    onAttach: () -> Unit,
    onSend: () -> Unit,
    onSendLongPress: () -> Unit,
    onStop: () -> Unit,
    queued: List<QueuedMessage>,
    onWithdrawQueued: (Long) -> Unit,
    onPromoteQueued: (Long) -> Unit,
    todos: List<TodoEntry>,
    goal: String?,
    goalPaused: Boolean,
    onEditGoal: () -> Unit,
    onToggleGoalPause: () -> Unit,
    onClearGoal: () -> Unit,
    skills: List<SkillInfo>,
    onCommand: (String) -> Unit,
    sessions: List<StoredSession>,
    files: List<WorkspaceFile>,
    onPickSessionMention: (StoredSession) -> Unit,
    quote: String?,
    onClearQuote: () -> Unit,
    providerLabel: String,
    modelLabel: String,
    reasoningEffort: String,
    onModelClick: () -> Unit,
    onReasoningClick: () -> Unit,
) {
    val commandDefs = remember {
        listOf(
            Triple("new", "新建对话", "/new"),
            Triple("plan", "切换 Build / Plan 只读模式", "/plan"),
            Triple("model", "切换当前模型", "/model"),
            Triple("compress", "立即压缩较早上下文", "/compress"),
            Triple("permissions", "选择本对话权限预设", "/permissions"),
            Triple("export", "导出会话日志 ZIP", "/export"),
            Triple("file", "添加文件附件", "/file"),
            Triple("help", "查看全部快捷命令", "/help"),
        )
    }
    val trimmed = input.trimStart()
    val slashQuery: String? = if (trimmed.startsWith("/") && !trimmed.contains('\n') && !trimmed.contains(' ')) trimmed.substring(1) else null
    val mentionMatch = remember(input) { Regex("(?:^|\\s)@([^\\s@]*)$").find(input) }
    val mentionQuery = mentionMatch?.groupValues?.getOrNull(1)
    val canSend = !attaching && (input.isNotBlank() || pending.isNotEmpty())

    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.navigationBarsPadding().imePadding().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!goal.isNullOrBlank()) {
                GoalBar(goal, goalPaused, onEditGoal, onToggleGoalPause, onClearGoal)
            }
            TodoDock(todos)
            if (queued.isNotEmpty()) {
                queued.forEach { q ->
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 10.dp, end = 2.dp)) {
                            Icon(Icons.Filled.Terminal, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "排队：" + (q.uploads.joinToString("、") { it.name } + " " + q.text).trim().take(80),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (q.uploads.isEmpty()) TextButton(onClick = { onPromoteQueued(q.id) }) { Text("插话", style = MaterialTheme.typography.labelSmall) }
                            TextButton(onClick = { onWithdrawQueued(q.id) }) { Text("撤回", style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                }
            }
            if (quote != null) {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp)) {
                        Text(
                            "引用：" + quote.replace('\n', ' ').take(120),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = onClearQuote, modifier = Modifier.size(28.dp)) { Icon(Icons.Filled.Close, contentDescription = "取消引用", modifier = Modifier.size(15.dp)) }
                    }
                }
            }
            if (pending.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(pending) { p ->
                        val path = p.localPath
                        if (path != null && isImagePath(path)) {
                            val bitmap = rememberImage(path, maxDim = 260)
                            Box(modifier = Modifier.size(68.dp).clip(RoundedCornerShape(14.dp)).clickable { onPreviewImage(path) }) {
                                if (bitmap != null) {
                                    Image(bitmap = bitmap, contentDescription = p.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                } else {
                                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                                        Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.Image, contentDescription = p.name, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    }
                                }
                                Text(
                                    p.name.take(10),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 4.dp, vertical = 1.dp),
                                )
                                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.align(Alignment.TopEnd).padding(3.dp).size(22.dp)) {
                                    Icon(
                                        Icons.Filled.Close, contentDescription = "移除附件", tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(4.dp).clickable { onRemovePending(p) },
                                    )
                                }
                            }
                        } else {
                            InputChip(
                                selected = false,
                                onClick = { onRemovePending(p) },
                                label = { Text(p.name.take(20), maxLines = 1) },
                                trailingIcon = { Icon(Icons.Filled.Close, contentDescription = "移除附件", modifier = Modifier.size(16.dp)) },
                            )
                        }
                    }
                }
            }
            // Slash command / skill panel
            if (slashQuery != null) {
                val cmds = commandDefs.filter { it.first.startsWith(slashQuery, ignoreCase = true) || slashQuery.isEmpty() }
                val skillMatches = skills.filter { it.name.startsWith(slashQuery, ignoreCase = true) || slashQuery.isEmpty() }
                if (cmds.isNotEmpty() || skillMatches.isNotEmpty()) {
                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp)) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(4.dp)) {
                            cmds.forEach { (value, desc, label) ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().clickable { onCommand(value) }.padding(horizontal = 10.dp, vertical = 7.dp),
                                ) {
                                    Text(label, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(10.dp))
                                    Text(desc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            skillMatches.take(12).forEach { sk ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().clickable { onInput("/${sk.name} ") }.padding(horizontal = 10.dp, vertical = 7.dp),
                                ) {
                                    Text("/${sk.name}", style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.tertiary)
                                    Spacer(Modifier.width(10.dp))
                                    Text(sk.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
            // @ mention panel (workspace files + conversations)
            if (mentionQuery != null) {
                val fileMatches = files.filter { it.path.contains(mentionQuery, ignoreCase = true) }.take(8)
                val sessionMatches = sessions.filter { it.title.contains(mentionQuery, ignoreCase = true) }.take(5)
                if (fileMatches.isNotEmpty() || sessionMatches.isNotEmpty()) {
                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp)) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(4.dp)) {
                            fileMatches.forEach { f ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        onInput(input.replace(Regex("(?:^|\\s)@[^\\s@]*$"), " @${f.path} ").trimStart())
                                    }.padding(horizontal = 10.dp, vertical = 7.dp),
                                ) {
                                    Text("@${f.path}", style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Text("引用文件", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            sessionMatches.forEach { s ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        val cleaned = input.replace(Regex("(?:^|\\s)@[^\\s@]*$"), "").trimEnd()
                                        onInput(cleaned)
                                        onPickSessionMention(s)
                                    }.padding(horizontal = 10.dp, vertical = 7.dp),
                                ) {
                                    Text("💬 ${s.title}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Text("引用对话", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
            if (busy || attaching) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 6.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (attaching) "正在读取附件…" else status.ifBlank { "运行中…" },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            // One rounded composer card like the reference: input on top, toolbar row below
            // [+   Provider / model ⌄   High ⌄            ↑]
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
                    TextField(
                        value = input,
                        onValueChange = onInput,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        placeholder = { Text("问点什么…（/ 命令，@ 引用）", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        maxLines = 6,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent,
                        ),
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onAttach, enabled = !attaching, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Filled.Add, contentDescription = "附件", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                        }
                        Spacer(Modifier.width(2.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { onModelClick() }.padding(horizontal = 4.dp, vertical = 6.dp),
                        ) {
                            Text(
                                "$providerLabel / $modelLabel",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Icon(Icons.Filled.ExpandMore, contentDescription = "切换模型", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(17.dp))
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { onReasoningClick() }.padding(horizontal = 4.dp, vertical = 6.dp),
                        ) {
                            Text(reasoningLabel(reasoningEffort), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            Icon(Icons.Filled.ExpandMore, contentDescription = "推理强度", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(17.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        if (busy) {
                            Box(
                                modifier = Modifier.size(36.dp).clip(RoundedCornerShape(11.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer)
                                    .clickable { onStop() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Stop, contentDescription = "停止", tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                        }
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(
                                    if (canSend) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerHighest
                                )
                                .pointerInput(canSend, busy) {
                                    detectTapGestures(
                                        onTap = { if (canSend) onSend() },
                                        onLongPress = { onSendLongPress() },
                                    )
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Filled.ArrowUpward,
                                contentDescription = if (busy) "插话 / 长按选排队" else "发送",
                                tint = if (canSend) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Empty state
// ---------------------------------------------------------------------------

@Composable
private fun WelcomePane(modifier: Modifier = Modifier, busy: Boolean, onPick: (String) -> Unit) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(56.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Filled.AutoAwesome, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(28.dp),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("今天想做点什么？", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            "手机上的本机 Agent：写 Word / Excel、跑 Python、在虚拟 Ubuntu 里装工具。每个工作区有独立文件和对话；先去设置页填 Provider、模型和 API Key 就能开始。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        SUGGESTIONS.forEach { (title, subtitle, prompt) ->
            Surface(
                onClick = { if (!busy) onPick(prompt) },
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(14.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(
                        Icons.Filled.Send, contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
