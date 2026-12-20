package agent.android.ui

import android.content.ClipData
import android.content.Intent
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import agent.android.AgentViewModel
import agent.android.WorkspaceFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun mimeOf(path: String): String {
    val ext = path.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "doc" -> "application/msword"
        "xls" -> "application/vnd.ms-excel"
        "ppt" -> "application/vnd.ms-powerpoint"
        "pdf" -> "application/pdf"
        "txt", "md", "markdown", "log" -> "text/plain"
        "csv" -> "text/csv"
        "html", "htm" -> "text/html"
        "xml" -> "text/xml"
        "json" -> "application/json"
        "py" -> "text/x-python"
        "kt", "kts" -> "text/x-kotlin"
        "js" -> "text/javascript"
        "css" -> "text/css"
        "sh" -> "application/x-sh"
        "zip" -> "application/zip"
        "rtf" -> "application/rtf"
        "epub" -> "application/epub+zip"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
}

private fun iconFor(path: String): ImageVector = when (path.substringAfterLast('.', "").lowercase()) {
    "docx", "doc", "pdf", "md", "txt", "log" -> Icons.Filled.Description
    "xlsx", "xls", "csv" -> Icons.Filled.TableChart
    "png", "jpg", "jpeg", "webp", "gif" -> Icons.Filled.Image
    "py", "kt", "js", "ts", "sh", "json", "xml", "html", "css" -> Icons.Filled.Code
    else -> Icons.Filled.InsertDriveFile
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(onClose: () -> Unit, vm: AgentViewModel = viewModel(), workspaceName: String = "工作区") {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf<List<WorkspaceFile>>(emptyList()) }
    var selected by remember { mutableStateOf<WorkspaceFile?>(null) }
    var preview by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<WorkspaceFile?>(null) }
    BackHandler { if (selected != null) selected = null else onClose() }
    val dateFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    fun reload() {
        scope.launch {
            loading = true
            files = withContext(Dispatchers.IO) { vm.workspaceFiles() }
            loading = false
        }
    }

    /** FileProvider URI under files/ (the provider paths cover the whole app files dir). */
    fun fileUri(f: WorkspaceFile): android.net.Uri =
        FileProvider.getUriForFile(context, context.packageName + ".files", vm.resolveWorkspaceFile(f.path))

    fun share(f: WorkspaceFile) {
        try {
            val uri = fileUri(f)
            val mime = mimeOf(f.path)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newUri(context.contentResolver, f.path, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (mime.startsWith("text/")) {
                    runCatching { vm.resolveWorkspaceFile(f.path).readText().take(50_000) }
                        .getOrNull()?.let { putExtra(Intent.EXTRA_TEXT, it) }
                }
            }
            val chooser = Intent.createChooser(intent, "分享文件").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(context, "分享失败：${e.message ?: e}", Toast.LENGTH_SHORT).show()
        }
    }

    /** Native "Open with": hand the workspace file to another installed app via ACTION_VIEW. */
    fun openWith(f: WorkspaceFile) {
        try {
            val uri = fileUri(f)
            val mime = mimeOf(f.path)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                clipData = ClipData.newUri(context.contentResolver, f.path, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(intent, "用其他应用打开").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(context, "打开失败：${e.message ?: e}", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(Unit) { reload() }

    deleteTarget?.let { f ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除文件？") },
            text = { Text("会从工作区删除「${f.path}」，无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteWorkspaceFile(f.path)
                    if (selected?.path == f.path) selected = null
                    deleteTarget = null
                    reload()
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
        )
    }

    val current = selected
    if (current != null) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                    title = {
                        Column {
                            Text(current.path.substringAfterLast('/'), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${vm.humanSize(current.size)} · ${dateFmt.format(Date(current.modified))}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { selected = null }) { Icon(Icons.Filled.ArrowBack, contentDescription = "返回") }
                    },
                    actions = {
                        IconButton(onClick = { openWith(current) }) { Icon(Icons.Filled.OpenInNew, contentDescription = "用其他应用打开") }
                        IconButton(onClick = { share(current) }) { Icon(Icons.Filled.Share, contentDescription = "分享") }
                        IconButton(onClick = { deleteTarget = current }) { Icon(Icons.Filled.Delete, contentDescription = "删除") }
                    },
                )
            },
        ) { padding ->
            val localFile = remember(current.path) { runCatching { vm.resolveWorkspaceFile(current.path) }.getOrNull() }
            if (isImagePath(current.path) && localFile?.isFile == true) {
                val bitmap = rememberImage(localFile.absolutePath, maxDim = 1600)
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxSize().padding(padding).padding(12.dp),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap,
                                contentDescription = current.path,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize().padding(8.dp),
                            )
                        } else {
                            CircularProgressIndicator()
                        }
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxSize().padding(padding).padding(12.dp),
                ) {
                    SelectionContainer {
                        Text(
                            preview,
                            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = if (current.path.substringAfterLast('.', "").lowercase() in setOf("txt", "md", "py", "json", "log", "kt", "sh")) FontFamily.Monospace else FontFamily.Default,
                                lineHeight = MaterialTheme.typography.bodySmall.lineHeight,
                            ),
                        )
                    }
                }
            }
        }
        return
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = {
                    Column {
                        Text("工作区文件", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "$workspaceName · ${files.size} 个文件",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.ArrowBack, contentDescription = "返回") }
                },
                actions = {
                    if (loading) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                    } else {
                        IconButton(onClick = { reload() }) { Icon(Icons.Filled.Refresh, contentDescription = "刷新") }
                    }
                },
            )
        },
    ) { padding ->
        if (files.isEmpty() && !loading) {
            Box(Modifier.fillMaxSize().padding(padding).padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.size(56.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text("「$workspaceName」还是空的", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "让 Agent 建一个文件（比如“写一个作业.docx”），它会出现在这里，可预览、用其他应用打开、分享或删除。切换工作区后看到的是各自目录里的文件。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(files) { f ->
                    Surface(
                        onClick = {
                            scope.launch {
                                preview = withContext(Dispatchers.IO) { vm.previewWorkspaceFile(f.path) }
                                selected = f
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 2.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                modifier = Modifier.size(38.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(iconFor(f.path), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    f.path,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${vm.humanSize(f.size)} · ${dateFmt.format(Date(f.modified))}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { openWith(f) }) {
                                Icon(Icons.Filled.OpenInNew, contentDescription = "用其他应用打开", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { share(f) }) {
                                Icon(Icons.Filled.Share, contentDescription = "分享", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { deleteTarget = f }) {
                                Icon(Icons.Filled.Delete, contentDescription = "删除", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}
