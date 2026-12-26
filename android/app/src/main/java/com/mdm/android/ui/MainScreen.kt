package com.mdm.android.ui

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.content.ContextCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.rounded.Search
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.mdm.android.service.DownloadForegroundService
import com.mdm.android.service.DownloadTaskTiming
import com.mdm.android.service.YoutubeRuntime
import com.mdm.android.service.YoutubeMediaResolver
import com.mdm.android.service.YoutubeCookieStore
import uniffi.mdm_android.DownloadKind
import uniffi.mdm_android.DownloadState
import uniffi.mdm_android.DownloadTask
import uniffi.mdm_android.MagnetFileInfo
import java.io.File

/**
 * Prism 深色配色（照搬 AI Studio 网页版）：深藏青背景、深蓝灰卡片、亮蓝→青色强调。
 * 只在 MainScreen 里局部使用（见下面的 MainScreen 包裹），不改全局 MdmTheme。
 */
private val PrismDarkColors = darkColorScheme(
    primary = Color(0xFF38BDF8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF0E7490),
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = Color(0xFF22D3EE),
    onSecondary = Color(0xFF062A33),
    tertiary = Color(0xFFA78BFA),
    background = Color(0xFF0A0F1E),
    onBackground = Color(0xFFE6EDF7),
    surface = Color(0xFF141D2E),
    onSurface = Color(0xFFE6EDF7),
    surfaceVariant = Color(0xFF1D2A40),
    onSurfaceVariant = Color(0xFF93A5BD),
    outline = Color(0xFF2C3E5A),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    secondaryContainer = Color(0xFF164E63),
    onSecondaryContainer = Color(0xFFA5F3FC)
)

@Composable
fun MainScreen(viewModel: MainViewModel) {
    val gradientTheme = gradientThemeById(viewModel.themeStyle)
    if (gradientTheme != null) {
        // 渐变主题：局部 MaterialTheme，用渐变派生的配色（和标准深色一样只包这一屏）。
        MaterialTheme(colorScheme = gradientTheme.scheme) {
            MainScreenContent(viewModel)
        }
    } else if (viewModel.themeStyle == "light") {
        // 浅色走全局默认的浅色 Material 配色。
        MainScreenContent(viewModel)
    } else {
        // 深色方案只包 MainScreen 这一屏（局部 MaterialTheme），
        // 不动 MainActivity 的全局 MdmTheme，其他界面不受影响。
        MaterialTheme(colorScheme = PrismDarkColors) {
            MainScreenContent(viewModel)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun MainScreenContent(viewModel: MainViewModel) {
    val tasks by viewModel.tasks.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) }
    var browserUrl by remember { mutableStateOf("") }
    var showAddDialog by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showExitConfirm by remember { mutableStateOf(false) }
    var showStorageDialog by remember { mutableStateOf(false) }
    var pendingRemoveId by remember { mutableStateOf<String?>(null) }
    var selectedTaskId by remember { mutableStateOf<String?>(null) }
    var selectedTaskIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pendingBulkRemoveIds by remember { mutableStateOf<Set<String>?>(null) }
    var fileOpsTaskId by remember { mutableStateOf<String?>(null) }
    var propertiesTaskId by remember { mutableStateOf<String?>(null) }
    var retryOptionsTaskId by remember { mutableStateOf<String?>(null) }
    var pendingFileOperation by remember { mutableStateOf<String?>(null) }
    var renamingTaskId by remember { mutableStateOf<String?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var renameError by remember { mutableStateOf<String?>(null) }
    var updateLinkTaskId by remember { mutableStateOf<String?>(null) }
    var updateLinkValue by remember { mutableStateOf("") }
    var updateLinkError by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val youtubeResolveState = viewModel.youtubeResolveState
    val batchMessage = viewModel.batchMessage
    LaunchedEffect(batchMessage) {
        batchMessage?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            viewModel.consumeBatchMessage()
        }
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                intent?.getStringExtra(DownloadForegroundService.EXTRA_YTDLP_STATUS)
                    ?.let(viewModel::onYtDlpUpdateStatus)
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(DownloadForegroundService.ACTION_YTDLP_STATUS),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose { context.unregisterReceiver(receiver) }
    }
    val hasActiveDownload = tasks.any { it.state == DownloadState.DOWNLOADING }
    // 新建对话框勾了计划队列再选 .torrent 文件时，标记先存这里，选完文件带上。
    var pendingTorrentPlanned by remember { mutableStateOf(false) }
    val torrentFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.addTorrentFile(uri, pendingTorrentPlanned)
        pendingTorrentPlanned = false
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        val operation = pendingFileOperation
        val task = tasks.firstOrNull { it.id == fileOpsTaskId }
        if (treeUri != null && operation != null && task != null) {
            val permissionGranted = runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }.isSuccess
            if (!permissionGranted) {
                Toast.makeText(context, "所选文件提供方不支持保留访问权限，已取消文件操作", Toast.LENGTH_LONG).show()
                pendingFileOperation = null
                fileOpsTaskId = null
            } else {
                coroutineScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { copyTaskFileToTree(context, task, treeUri, operation == "move") }
                    }
                    result.onSuccess { (destinationUri, fileName) ->
                        if (operation == "move") {
                            viewModel.updateTaskLocation(task.id, destinationUri.toString(), fileName)
                        }
                        Toast.makeText(
                            context,
                            if (operation == "move") "已移动：$fileName" else "已复制：$fileName",
                            Toast.LENGTH_SHORT
                        ).show()
                    }.onFailure { error ->
                        Toast.makeText(context, "文件操作失败：${error.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
                    }
                    pendingFileOperation = null
                    fileOpsTaskId = null
                }
            }
        } else {
            pendingFileOperation = null
            fileOpsTaskId = null
        }
    }

    // 打开“所有文件访问权限”的系统设置页（特殊应用权限，不在应用详情的常规权限里）。
    val openAllFilesAccess = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent =
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:${context.packageName}")
                }
            context.startActivity(intent)
        }
    }

    // 没开“所有文件访问权限”时提示一次：不开的话下载只能存在应用私有目录，文件管理器看不到。
    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences("mdm_settings", Context.MODE_PRIVATE)
        if (!DownloadForegroundService.hasAllFilesAccess(context) &&
            !prefs.getBoolean("storage_prompt_dismissed", false)
        ) {
            showStorageDialog = true
        }
    }
    val doExit = {
        viewModel.exit()
        (context as? Activity)?.finish()
    }

    // 自动关闭（下完就关，等 5 秒）：只要有一个任务刚从“没下完”变成“已完成”，
    // 且此刻没有下载中/排队的任务，等 5 秒确认没新任务，再退出。
    // 打开应用时列表里本来就全是已完成的老任务，不会误触发；暂停/失败的任务不算“还有任务”，不挡退出。
    // 注意：不能用“见过下载中”来触发——下载太快、界面还没看到下载中就下完了，
    // 或者下完时应用不在前台，触发条件就丢了，而且再也不会补。
    // 用户活跃时不退（2026-12-22 反馈太激进）：正在浏览器页（selectedTab == 4）或有弹窗开着，
    // 说明人还在用，下完也不自动退出；前台服务空闲自停照常只停服务、不退界面。
    // 在浏览器页期间下完的任务，离开浏览器后不会补退，等下一个任务完成再触发。
    var previousTaskStates by remember { mutableStateOf<Map<String, DownloadState>>(emptyMap()) }
    var pendingAutoClose by remember { mutableStateOf(false) }
    val userActive = selectedTab == 4 || showAddDialog || showSettings ||
        showStorageDialog || showExitConfirm || selectedTaskId != null || pendingRemoveId != null
    LaunchedEffect(tasks) {
        val currentStates = tasks.associate { it.id to it.state }
        val justFinished = tasks.any {
            it.state == DownloadState.COMPLETED &&
                previousTaskStates[it.id] != null &&
                previousTaskStates[it.id] != DownloadState.COMPLETED
        }
        previousTaskStates = currentStates
        val hasPending = tasks.any {
            it.state == DownloadState.DOWNLOADING ||
                it.state == DownloadState.QUEUED
        }
        if (hasPending) {
            pendingAutoClose = false
        } else if (justFinished && !userActive) {
            pendingAutoClose = true
        }
    }
    // 已武装的 5 秒等待期间用户切到浏览器页/打开弹窗，取消这次自动退出。
    LaunchedEffect(userActive) {
        if (userActive) pendingAutoClose = false
    }
    LaunchedEffect(pendingAutoClose) {
        if (pendingAutoClose) {
            delay(5000)
            val current = viewModel.tasks.value
            val stillClear = current.none {
                it.state == DownloadState.DOWNLOADING ||
                    it.state == DownloadState.QUEUED
            }
            if (stillClear && !userActive) doExit()
            pendingAutoClose = false
        }
    }

    // 返回键退出（item 50）：没有下载中/排队的任务时，按返回彻底退出（停服务、不留后台）；
    // 有任务在下/排队时弹确认框，和顶栏退出按钮同一口径；多选时先清选择。
    // 浏览器标签自己的 BackHandler（WebView 后退）和各弹窗的返回处理后注册、优先，这里只接住剩下的返回。
    val hasPendingDownload = tasks.any {
        it.state == DownloadState.DOWNLOADING || it.state == DownloadState.QUEUED
    }
    BackHandler(enabled = !showAddDialog && !showSettings && !showStorageDialog && !showExitConfirm && selectedTaskId == null && pendingRemoveId == null) {
        if (selectedTaskIds.isNotEmpty()) {
            selectedTaskIds = emptySet()
        } else if (hasPendingDownload) {
            showExitConfirm = true
        } else {
            doExit()
        }
    }

    // 每日统计（从本版开始积累）：任务刚从“没下完”变成“已完成”时，
    // 把它的总字节数和完成数记到当天的累计里，供统计页的 7 天柱状图、热力图和 KPI 用。
    // 和自动关闭是两段独立的检测，各记各的状态，互不影响。
    var statsPrevStates by remember { mutableStateOf<Map<String, DownloadState>>(emptyMap()) }
    LaunchedEffect(tasks) {
        val prefs = context.getSharedPreferences("mdm_daily_stats", Context.MODE_PRIVATE)
        val counted = prefs.getStringSet("counted_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
        val today = dayKey(System.currentTimeMillis())
        var addBytes = 0L
        var addCount = 0
        tasks.forEach { task ->
            if (task.state == DownloadState.COMPLETED &&
                statsPrevStates[task.id] != null &&
                statsPrevStates[task.id] != DownloadState.COMPLETED &&
                task.id !in counted
            ) {
                addBytes += task.totalBytes.toLong()
                addCount++
                counted.add(task.id)
            }
        }
        if (addCount > 0) {
            prefs.edit()
                .putLong("bytes_$today", prefs.getLong("bytes_$today", 0L) + addBytes)
                .putInt("count_$today", prefs.getInt("count_$today", 0) + addCount)
                .putStringSet("counted_ids", counted)
                .apply()
        }
        statsPrevStates = tasks.associate { it.id to it.state }
    }

    // 添加链接的统一提交逻辑（添加对话框与解析页媒体流输入框共用）：
    // 单条 YouTube 走解析、单条 ppnix 剧集页走剧集解析、其余走批量添加；
    // 裸 info-hash 先补成 magnet:? 链接。
    val submitLink: (String, String?, Int?, Int?, String?, Boolean) -> Unit =
        { link, name, height, audio, referer, planned ->
        val lines = link.lines().map { normalizeMagnetHash(it.trim()) }.filter { it.isNotEmpty() }
        when {
            lines.size == 1 && isYouTubePageLink(lines[0]) -> {
                viewModel.addLink(lines[0], name, height, audio, referer = referer, planned = planned)
            }
            lines.size == 1 && isPpnixSeriesPage(lines[0]) -> {
                Toast.makeText(context, "正在读取剧集信息…", Toast.LENGTH_SHORT).show()
                viewModel.resolveSeriesPage(lines[0], planned)
            }
            else -> {
                val result = viewModel.addLinks(lines.joinToString("\n"), name, referer, planned)
                val skipped = result.skippedYoutube + result.skippedSeries
                if (result.added > 0 || skipped > 0) {
                    val message = buildString {
                        append("已添加 ${result.added} 个任务")
                        if (skipped > 0) append("，跳过 $skipped 条（YouTube 链接和剧集页请逐条添加）")
                    }
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    var downloadFilter by remember { mutableStateOf("all") }
    var typeFilter by remember { mutableStateOf("all") }
    var searchQuery by remember { mutableStateOf("") }
    val filteredTasks = remember(tasks, downloadFilter, typeFilter, searchQuery) {
        tasks.filter { task ->
            val statusOk = when (downloadFilter) {
                "downloading" -> task.state == DownloadState.DOWNLOADING
                "queued" -> task.state == DownloadState.QUEUED
                "paused" -> task.state == DownloadState.PAUSED
                "completed" -> task.state == DownloadState.COMPLETED
                else -> true
            }
            val typeOk = typeFilter == "all" || taskTypeCategory(task) == typeFilter
            val query = searchQuery.trim()
            val searchOk = query.isEmpty() ||
                task.title.contains(query, ignoreCase = true) ||
                task.sourceUrl.contains(query, ignoreCase = true)
            statusOk && typeOk && searchOk
        }
    }
    LaunchedEffect(tasks) {
        val existingIds = tasks.map { it.id }.toSet()
        selectedTaskIds = selectedTaskIds.intersect(existingIds)
    }
    val selectedTasks = remember(tasks, selectedTaskIds) { tasks.filter { it.id in selectedTaskIds } }
    val allVisibleSelected = filteredTasks.isNotEmpty() && filteredTasks.all { it.id in selectedTaskIds }
    val hasFinished = tasks.any {
        it.state == DownloadState.COMPLETED || it.state == DownloadState.FAILED
    }

    val totalSpeed = tasks.filter { it.state == DownloadState.DOWNLOADING }
        .sumOf { it.speedBytesPerSec.toLong() }
    Scaffold(
        topBar = {
            if (selectedTab != 4) {
                TopAppBar(
                    title = { Text(if (selectedTaskIds.isEmpty()) "MDM" else "已选 ${selectedTaskIds.size} 项") },
                    actions = {
                        if (selectedTaskIds.isNotEmpty()) {
                            TextButton(onClick = {
                                selectedTaskIds = if (allVisibleSelected) emptySet() else filteredTasks.map { it.id }.toSet()
                            }) { Text(if (allVisibleSelected) "取消全选" else "全选") }
                            if (selectedTasks.any { it.state == DownloadState.DOWNLOADING }) {
                                IconButton(onClick = {
                                    selectedTasks.filter { it.state == DownloadState.DOWNLOADING }
                                        .forEach { viewModel.pause(it.id) }
                                }) { Icon(Icons.Default.Pause, contentDescription = "暂停所选") }
                            }
                            if (selectedTasks.any {
                                    it.state == DownloadState.PAUSED || it.state == DownloadState.FAILED ||
                                        it.state == DownloadState.QUEUED
                                }) {
                                IconButton(onClick = {
                                    selectedTasks.filter {
                                        it.state == DownloadState.PAUSED || it.state == DownloadState.FAILED ||
                                            it.state == DownloadState.QUEUED
                                    }.forEach { viewModel.resume(it.id) }
                                }) { Icon(Icons.Default.PlayArrow, contentDescription = "继续所选") }
                            }
                            IconButton(onClick = {
                                pendingBulkRemoveIds = selectedTasks.map { it.id }.toSet()
                                selectedTaskIds = emptySet()
                            }) { Icon(Icons.Default.Delete, contentDescription = "移除所选") }
                            IconButton(onClick = { selectedTaskIds = emptySet() }) {
                                Icon(Icons.Default.Close, contentDescription = "退出多选")
                            }
                        } else {
                            Text(
                                text = formatSpeed(totalSpeed),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(end = 8.dp)
                            )
                            IconButton(onClick = {
                                viewModel.updateThemeStyle(
                                    when (viewModel.themeStyle) {
                                        "default" -> "light"
                                        else -> "default"
                                    }
                                )
                            }) {
                                Icon(
                                    if (viewModel.themeStyle == "default") Icons.Rounded.LightMode
                                    else Icons.Rounded.DarkMode,
                                    contentDescription = "切换主题"
                                )
                            }
                            if (hasFinished) {
                                IconButton(onClick = { viewModel.clearFinished() }) {
                                    Icon(Icons.Default.Clear, contentDescription = "清除已完成")
                                }
                            }
                            IconButton(onClick = { showSettings = true }) {
                                Icon(Icons.Default.Settings, contentDescription = "设置")
                            }
                            IconButton(onClick = {
                                if (hasActiveDownload) showExitConfirm = true else doExit()
                            }) {
                                Icon(Icons.Default.ExitToApp, contentDescription = "退出")
                            }
                        }
                    }
                )
            }
        },
        floatingActionButton = {
            if (selectedTab == 0) {
                ExtendedFloatingActionButton(
                    onClick = { showAddDialog = true },
                    icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                    text = { Text("新建下载") },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            }
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0; selectedTaskIds = emptySet() },
                    icon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                    label = { Text("下载") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1; selectedTaskIds = emptySet() },
                    icon = { Icon(Icons.Rounded.Layers, contentDescription = null) },
                    label = { Text("队列") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2; selectedTaskIds = emptySet() },
                    icon = { Icon(Icons.Rounded.Link, contentDescription = null) },
                    label = { Text("解析") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3; selectedTaskIds = emptySet() },
                    icon = { Icon(Icons.Rounded.BarChart, contentDescription = null) },
                    label = { Text("统计") }
                )
                NavigationBarItem(
                    selected = selectedTab == 4,
                    onClick = { selectedTab = 4; selectedTaskIds = emptySet() },
                    icon = { Icon(Icons.Rounded.Language, contentDescription = null) },
                    label = { Text("浏览器") }
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            when (selectedTab) {
                0 -> DownloadsTab(
                    viewModel = viewModel,
                    tasks = filteredTasks,
                    allTasks = tasks,
                    downloadFilter = downloadFilter,
                    onFilterChange = { downloadFilter = it },
                    typeFilter = typeFilter,
                    onTypeFilterChange = { typeFilter = it },
                    searchQuery = searchQuery,
                    onSearchChange = { searchQuery = it },
                    selectedTaskIds = selectedTaskIds,
                    onAddClick = { showAddDialog = true },
                    onTaskClick = { task ->
                        if (selectedTaskIds.isNotEmpty()) {
                            selectedTaskIds = if (task.id in selectedTaskIds) selectedTaskIds - task.id
                            else selectedTaskIds + task.id
                        } else selectedTaskId = task.id
                    },
                    onTaskLongClick = { task -> selectedTaskIds = selectedTaskIds + task.id },
                    onPause = { viewModel.pause(it) },
                    onResume = { viewModel.resume(it) }
                )
                1 -> QueuesTab(viewModel = viewModel)
                2 -> GrabberTab(
                    onPickTorrentFile = { torrentFilePicker.launch(arrayOf("application/x-bittorrent")) },
                    onSubmitMagnet = { magnet ->
                        viewModel.startMagnetPicker(normalizeMagnetHash(magnet))
                        selectedTab = 0
                    },
                    onSubmitMediaLink = { link -> submitLink(link, null, null, null, null, false) },
                    onOpenAddDialog = { showAddDialog = true }
                )
                3 -> StatsTab(viewModel = viewModel, tasks = tasks)
            }
            // 浏览器常驻（item 43 切标签修法）：切走时只隐藏、不 dispose，
            // 里面 remember 的 tabs/WebView 全留着，切回来只恢复显示，不重建、不重载。
            // 0 尺寸的 Box 不占位置、不截获触摸；其它四个标签的切换行为不动。
            Box(
                modifier = Modifier.then(
                    if (selectedTab == 4) Modifier.fillMaxSize() else Modifier.size(0.dp)
                )
            ) {
                BrowserTab(
                    lastUrl = browserUrl,
                    onUrlChange = { browserUrl = it },
                    onSubmitLink = { link, name -> submitLink(link, name, null, null, browserUrl, false) },
                    existingTaskUrls = remember(tasks) { tasks.map { it.sourceUrl }.toSet() },
                    visible = selectedTab == 4,
                    youtubeEnabled = YoutubeRuntime.youtubeEnabled
                )
            }
        }
    }

    if (showAddDialog) {
        AddLinkDialog(
            youtubeEnabled = YoutubeRuntime.youtubeEnabled,
            onDismiss = { showAddDialog = false },
            onPickTorrentFile = { planned ->
                showAddDialog = false
                pendingTorrentPlanned = planned
                torrentFilePicker.launch(arrayOf("application/x-bittorrent"))
            },
            onConfirm = { link, name, height, audio, planned ->
                submitLink(link, name, height, audio, null, planned)
                showAddDialog = false
            }
        )
    }

    when (val state = youtubeResolveState) {
        YoutubeResolveUiState.Idle -> Unit
        YoutubeResolveUiState.Loading -> AlertDialog(
            onDismissRequest = { viewModel.dismissYoutubePicker() },
            title = { Text("正在解析 YouTube") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("正在读取视频/播放列表信息，请稍候…")
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissYoutubePicker() }) { Text("取消") }
            }
        )
        is YoutubeResolveUiState.Failed -> AlertDialog(
            onDismissRequest = { viewModel.dismissYoutubePicker() },
            title = { Text("解析失败") },
            text = { Text(state.message) },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissYoutubePicker() }) { Text("关闭") }
            }
        )
        is YoutubeResolveUiState.Ready -> if (state.result.isPlaylist) {
            // 播放列表保留现有：勾选条目 + 统一清晰度。
            YoutubePickerDialog(
                result = state.result,
                ffmpegEnabled = YoutubeRuntime.ffmpegEnabled,
                initialTargetHeight = state.initialTargetHeight,
                initialAudioCeiling = state.initialAudioCeiling,
                onDismiss = { viewModel.dismissYoutubePicker() },
                onDownload = { viewModel.addYoutubeDownloads(it) }
            )
        } else {
            // 单视频走 Hazel 样式：底部弹出，精确选格式。
            HazelYoutubePickerSheet(
                result = state.result,
                ffmpegEnabled = YoutubeRuntime.ffmpegEnabled,
                downloadDir = viewModel.downloadDir,
                initialTargetHeight = state.initialTargetHeight,
                onDismiss = { viewModel.dismissYoutubePicker() },
                onDownload = { viewModel.addYoutubeDownloads(it) }
            )
        }
    }

    // 磁力文件选择：单文件不弹框（直接下），多文件才弹列表让用户勾选。
    when (val picker = viewModel.magnetPickerState) {
        null -> Unit
        MagnetPickerUiState.Loading -> AlertDialog(
            onDismissRequest = { viewModel.dismissMagnetPicker() },
            title = { Text("正在获取文件列表") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("正在读取种子文件列表，请稍候…")
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissMagnetPicker() }) { Text("取消") }
            }
        )
        is MagnetPickerUiState.Ready -> MagnetFilePickerDialog(
            title = picker.metadata.name,
            files = picker.metadata.files,
            onDismiss = { viewModel.dismissMagnetPicker() },
            onConfirm = {
                if (picker.isTorrentFile) viewModel.confirmTorrentDownload(picker.source, it, picker.planned)
                else viewModel.confirmMagnetDownload(picker.source, it, picker.planned)
            }
        )
    }

    // 已有磁力/种子任务改选文件（任务开始后也能改）。
    when (val state = viewModel.torrentFilesState) {
        null -> Unit
        MainViewModel.TorrentFilesUiState.Loading -> AlertDialog(
            onDismissRequest = { viewModel.dismissTorrentFiles() },
            title = { Text("正在获取文件列表") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("正在读取种子文件列表，请稍候…")
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissTorrentFiles() }) { Text("取消") }
            }
        )
        is MainViewModel.TorrentFilesUiState.Ready -> MagnetFilePickerDialog(
            title = state.metadata.name,
            files = state.metadata.files,
            onDismiss = { viewModel.dismissTorrentFiles() },
            onConfirm = { viewModel.confirmTorrentFiles(state.taskId, it) },
            initialSelected = state.initialSelected,
            confirmLabel = "保存选择"
        )
    }

    if (showSettings) {
        SettingsDialog(
            youtubeEnabled = YoutubeRuntime.youtubeEnabled,
            themeStyle = viewModel.themeStyle,
            retryEnabled = viewModel.retryEnabled,
            retryMaxAttempts = viewModel.retryMaxAttempts,
            retryDelaySecs = viewModel.retryDelaySecs,
            retryAlways = viewModel.retryAlways,
            removeAds = viewModel.removeAds,
            ytDlpUpdateStatus = viewModel.ytDlpUpdateStatus,
            checkingYtDlpUpdate = viewModel.checkingYtDlpUpdate,
            downloadDir = viewModel.downloadDir,
            downloadLocation = viewModel.downloadLocation,
            hasAllFilesAccess = DownloadForegroundService.hasAllFilesAccess(context),
            onThemeStyleChange = { viewModel.updateThemeStyle(it) },
            onRetryEnabledChange = { viewModel.updateRetryEnabled(it) },
            onRetryMaxAttemptsChange = { viewModel.updateRetryMaxAttempts(it) },
            onRetryDelaySecsChange = { viewModel.updateRetryDelaySecs(it) },
            onRetryAlwaysChange = { viewModel.updateRetryAlways(it) },
            onRemoveAdsChange = { viewModel.updateRemoveAds(it) },
            onDownloadLocationChange = { viewModel.updateDownloadLocation(it) },
            onOpenAllFilesAccess = openAllFilesAccess,
            onCheckYtDlpUpdates = { viewModel.checkYtDlpUpdates() },
            onDismiss = { showSettings = false }
        )
    }

    if (showStorageDialog) {
        AlertDialog(
            onDismissRequest = { showStorageDialog = false },
            title = { Text("下载的文件存在哪") },
            text = { Text("现在下载保存在应用私有目录，文件管理器看不到。建议去设置里开启“所有文件访问权限”，之后下载会保存到 Download/MDM，文件管理器里直接能找到。开启后重启应用生效。") },
            confirmButton = {
                TextButton(onClick = {
                    showStorageDialog = false
                    openAllFilesAccess()
                }) { Text("去开启") }
            },
            dismissButton = {
                TextButton(onClick = {
                    context.getSharedPreferences("mdm_settings", Context.MODE_PRIVATE)
                        .edit().putBoolean("storage_prompt_dismissed", true).apply()
                    showStorageDialog = false
                }) { Text("以后再说") }
            }
        )
    }

    if (showExitConfirm) {
        AlertDialog(
            onDismissRequest = { showExitConfirm = false },
            title = { Text("退出 MDM") },
            text = { Text("有下载正在进行，退出会停止这些下载，确定退出吗？") },
            confirmButton = {
                TextButton(onClick = {
                    showExitConfirm = false
                    doExit()
                }) { Text("退出") }
            },
            dismissButton = {
                TextButton(onClick = { showExitConfirm = false }) { Text("取消") }
            }
        )
    }

    if (pendingRemoveId != null) {
        AlertDialog(
            onDismissRequest = { pendingRemoveId = null },
            title = { Text("移除任务") },
            text = { Text("同时删掉磁盘上的文件吗？选“仅从列表删除”，文件还留在手机里。") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.remove(pendingRemoveId!!, true)
                    pendingRemoveId = null
                }) { Text("从存储删除") }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewModel.remove(pendingRemoveId!!, false)
                    pendingRemoveId = null
                }) { Text("仅从列表删除") }
            }
        )
    }

    pendingBulkRemoveIds?.let { ids ->
        AlertDialog(
            onDismissRequest = { pendingBulkRemoveIds = null },
            title = { Text("移除 ${ids.size} 个任务") },
            text = { Text("同时删掉磁盘上的文件吗？选“仅从列表删除”，文件还留在手机里。") },
            confirmButton = {
                TextButton(onClick = {
                    ids.forEach { viewModel.remove(it, true) }
                    pendingBulkRemoveIds = null
                }) { Text("从存储删除全部") }
            },
            dismissButton = {
                TextButton(onClick = {
                    ids.forEach { viewModel.remove(it, false) }
                    pendingBulkRemoveIds = null
                }) { Text("仅从列表删除") }
            }
        )
    }

    val selectedTask = tasks.firstOrNull { it.id == selectedTaskId }
    if (selectedTask != null) {
        AlertDialog(
            onDismissRequest = { selectedTaskId = null },
            title = { Text(selectedTask.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(modifier = Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
                    TextButton(
                        enabled = selectedTask.state == DownloadState.COMPLETED,
                        onClick = { selectedTaskId = null; openDownloadedFile(context, selectedTask) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("打开", modifier = Modifier.fillMaxWidth()) }
                    TextButton(
                        onClick = { selectedTaskId = null; shareTask(context, selectedTask) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("分享", modifier = Modifier.fillMaxWidth()) }
                    TextButton(
                        enabled = selectedTask.state == DownloadState.COMPLETED,
                        onClick = { selectedTaskId = null; openTaskFolder(context, selectedTask) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("打开文件夹", modifier = Modifier.fillMaxWidth()) }
                    TextButton(
                        onClick = { selectedTaskId = null; viewModel.redownload(selectedTask) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("重新下载", modifier = Modifier.fillMaxWidth()) }
                    if (selectedTask.kind == DownloadKind.TORRENT_MAGNET ||
                        selectedTask.kind == DownloadKind.TORRENT_FILE
                    ) {
                        TextButton(
                            onClick = {
                                val task = selectedTask
                                selectedTaskId = null
                                viewModel.openTorrentFiles(task)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("选择文件", modifier = Modifier.fillMaxWidth()) }
                    }
                    TextButton(
                        enabled = (selectedTask.kind == DownloadKind.HTTP || selectedTask.kind == DownloadKind.HLS) &&
                            (selectedTask.state == DownloadState.PAUSED || selectedTask.state == DownloadState.FAILED),
                        onClick = {
                            updateLinkTaskId = selectedTask.id
                            updateLinkValue = selectedTask.sourceUrl
                            updateLinkError = null
                            selectedTaskId = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("更新链接", modifier = Modifier.fillMaxWidth()) }
                    TextButton(
                        onClick = {
                            selectedTaskId = null
                            if (selectedTask.kind == DownloadKind.YOUTUBE) viewModel.retryOptions(selectedTask)
                            else retryOptionsTaskId = selectedTask.id
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("重下选项", modifier = Modifier.fillMaxWidth()) }
                    TextButton(
                        onClick = { pendingRemoveId = selectedTask.id; selectedTaskId = null },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) { Text("删除", modifier = Modifier.fillMaxWidth()) }
                    TextButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("download URL", selectedTask.sourceUrl))
                            Toast.makeText(context, "已复制下载链接", Toast.LENGTH_SHORT).show()
                            selectedTaskId = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("复制下载链接", modifier = Modifier.fillMaxWidth()) }
                    TextButton(
                        enabled = selectedTask.state == DownloadState.COMPLETED,
                        onClick = { fileOpsTaskId = selectedTask.id; selectedTaskId = null },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("复制/移动/重命名", modifier = Modifier.fillMaxWidth()) }
                    TextButton(
                        onClick = { propertiesTaskId = selectedTask.id; selectedTaskId = null },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("属性", modifier = Modifier.fillMaxWidth()) }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedTaskId = null }) { Text("关闭") }
            }
        )
    }
    val fileOpsTask = tasks.firstOrNull { it.id == fileOpsTaskId }
    if (fileOpsTask != null) {
        AlertDialog(
            onDismissRequest = { fileOpsTaskId = null },
            title = { Text("复制/移动/重命名") },
            text = {
                Column {
                    TextButton(
                        onClick = {
                            renameValue = fileOpsTask.title
                            renameError = null
                            renamingTaskId = fileOpsTask.id
                            fileOpsTaskId = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("重命名", modifier = Modifier.fillMaxWidth()) }
                    TextButton(
                        onClick = {
                            pendingFileOperation = "copy"
                            folderPicker.launch(null)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("复制到…", modifier = Modifier.fillMaxWidth()) }
                    TextButton(
                        onClick = {
                            pendingFileOperation = "move"
                            folderPicker.launch(null)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("移动到…", modifier = Modifier.fillMaxWidth()) }
                }
            },
            confirmButton = { TextButton(onClick = { fileOpsTaskId = null }) { Text("关闭") } }
        )
    }
    val retryTask = tasks.firstOrNull { it.id == retryOptionsTaskId }
    if (retryTask != null) {
        AlertDialog(
            onDismissRequest = { retryOptionsTaskId = null },
            title = { Text("重下选项") },
            text = { Text("此下载类型没有单独的画质或音频参数。将按原链接重新加入任务，并自动使用不冲突的文件名。") },
            confirmButton = {
                TextButton(onClick = { viewModel.redownload(retryTask); retryOptionsTaskId = null }) { Text("重新下载") }
            },
            dismissButton = { TextButton(onClick = { retryOptionsTaskId = null }) { Text("取消") } }
        )
    }
    val propertiesTask = tasks.firstOrNull { it.id == propertiesTaskId }
    if (propertiesTask != null) {
        AlertDialog(
            onDismissRequest = { propertiesTaskId = null },
            title = { Text("属性") },
            text = {
                Column(modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                    Text("名称：${propertiesTask.title}")
                    Text("类型：${when (propertiesTask.kind) {
                        DownloadKind.HTTP -> "HTTP/HTTPS"
                        DownloadKind.TORRENT_MAGNET -> "磁力链接"
                        DownloadKind.TORRENT_FILE -> "Torrent 文件"
                        DownloadKind.HLS -> "HLS 视频"
                        DownloadKind.YOUTUBE -> "YouTube"
                    }}")
                    Text("状态：${stateLabel(propertiesTask.state)}")
                    Text("大小：${formatSize(propertiesTask.downloadedBytes.toLong())}")
                    Text("路径：${propertiesTask.savePath}")
                    Text("来源：${propertiesTask.sourceUrl}")
                    val file = File(propertiesTask.savePath)
                    if (file.exists()) Text("修改时间：${java.text.DateFormat.getDateTimeInstance().format(file.lastModified())}")
                }
            },
            confirmButton = { TextButton(onClick = { propertiesTaskId = null }) { Text("关闭") } }
        )
    }

    val updateLinkTask = tasks.firstOrNull { it.id == updateLinkTaskId }
    if (updateLinkTask != null) {
        AlertDialog(
            onDismissRequest = { updateLinkTaskId = null },
            title = { Text("更新链接") },
            text = {
                Column {
                    OutlinedTextField(
                        value = updateLinkValue,
                        onValueChange = { updateLinkValue = it },
                        label = { Text("新的下载地址") },
                        singleLine = false,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "只换地址，不动已下文件。保存后任务回到“已暂停”，点“继续”按新地址接着下；" +
                            "HTTP 新链接的文件和原来不一致时会从头开始下载；HLS 换链接后从头下载。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (updateLinkError != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            updateLinkError!!,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val error = viewModel.updateTaskUrl(updateLinkTask.id, updateLinkValue)
                        .exceptionOrNull()?.message
                    if (error == null) {
                        updateLinkTaskId = null
                        Toast.makeText(context, "链接已更新，点“继续”接着下载", Toast.LENGTH_LONG).show()
                    } else {
                        updateLinkError = error
                    }
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { updateLinkTaskId = null }) { Text("取消") }
            }
        )
    }

    val renamingTask = tasks.firstOrNull { it.id == renamingTaskId }
    if (renamingTask != null) {
        AlertDialog(
            onDismissRequest = { renamingTaskId = null },
            title = { Text("重命名") },
            text = {
                Column {
                    OutlinedTextField(
                        value = renameValue,
                        onValueChange = { renameValue = it },
                        label = { Text("文件名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "仅支持已完成的文件；扩展名会保留。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (renameError != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            renameError!!,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val error = viewModel.rename(renamingTask.id, renameValue)
                        .exceptionOrNull()?.message
                    if (error == null) {
                        renamingTaskId = null
                    } else {
                        renameError = error
                    }
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { renamingTaskId = null }) { Text("取消") }
            }
        )
    }
}

/**
 * 下载标签（AI Studio 网页版 Prism 样式）：大标题 + 搜索框 + 状态 pill + 类型 chips + 圆角任务卡片。
 * 搜索与筛选只过滤显示，不改数据。任务卡片与详情对话框原样保留。
 */
@Composable
private fun DownloadsTab(
    viewModel: MainViewModel,
    tasks: List<DownloadTask>,
    allTasks: List<DownloadTask>,
    downloadFilter: String,
    onFilterChange: (String) -> Unit,
    typeFilter: String,
    onTypeFilterChange: (String) -> Unit,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    selectedTaskIds: Set<String>,
    onAddClick: () -> Unit,
    onTaskClick: (DownloadTask) -> Unit,
    onTaskLongClick: (DownloadTask) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, end = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("下载任务中心", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                text = "每任务 ${viewModel.maxConnections} 连接 · " +
                    if (viewModel.speedLimitBps == 0L) "全局不限速" else "全局限速 ${formatSpeed(viewModel.speedLimitBps)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, end = 16.dp),
            placeholder = { Text("搜索文件名或下载源地址…") },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchChange("") }) {
                        Icon(Icons.Default.Clear, contentDescription = "清除搜索")
                    }
                }
            },
            singleLine = true
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(
                listOf(
                    "all" to "全部",
                    "downloading" to "下载中",
                    "queued" to "排队",
                    "paused" to "已暂停",
                    "completed" to "已完成"
                )
            ) { (id, label) ->
                FilterChip(
                    selected = downloadFilter == id,
                    onClick = { onFilterChange(id) },
                    label = { Text(label) }
                )
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(
                listOf(
                    "all" to "全部类型",
                    "video" to "视频",
                    "installer" to "安装包/apk",
                    "archive" to "压缩包",
                    "audio" to "音频",
                    "doc" to "文档",
                    "torrent" to "种子",
                    "other" to "其他"
                )
            ) { (id, label) ->
                FilterChip(
                    selected = typeFilter == id,
                    onClick = { onTypeFilterChange(id) },
                    label = { Text(label) }
                )
            }
        }
        if (allTasks.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Download,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(48.dp)
                        )
                        Text("暂无下载任务", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "点击右下角新建下载，添加 HTTP、磁力或 m3u8 链接；支持断点续传",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Button(onClick = onAddClick) { Text("新建第一个下载") }
                    }
                }
            }
        } else if (tasks.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("当前筛选下没有任务", style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                itemsIndexed(tasks, key = { _, task -> task.id }) { index, task ->
                    DownloadTaskCard(
                        task = task,
                        position = index + 1,
                        taskCount = tasks.size,
                        gradientTheme = gradientThemeById(viewModel.themeStyle),
                        selected = task.id in selectedTaskIds,
                        selectionMode = selectedTaskIds.isNotEmpty(),
                        onClick = { onTaskClick(task) },
                        onLongClick = { onTaskLongClick(task) },
                        onPause = { onPause(task.id) },
                        onResume = { onResume(task.id) }
                    )
                }
            }
        }
    }
}

/**
 * 队列标签（AI Studio 网页版 Prism 样式）：两张策略卡 + 当前排队情况。
 * 网页版第二张卡是“限制队列”（固定队列容量），mdm 引擎没有队列容量这个设置，
 * 不编假开关：第二张卡改成 mdm 真实有的“连接与分片上限”。
 * “自动开始排队任务”开关也没有对应设置：FIFO 按添加顺序自动启动是引擎固定行为，
 * 写成说明文字，不做假开关。上一版的“定时调度”占位卡已删（由下面真实的排队情况卡代替）。
 */
@Composable
private fun QueuesTab(viewModel: MainViewModel) {
    val tasks by viewModel.tasks.collectAsState()
    val queuedCount = tasks.count { it.state == DownloadState.QUEUED }
    val activeCount = tasks.count { it.state == DownloadState.DOWNLOADING }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("顺序队列（FIFO）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "先到先得：任务按添加顺序自动启动，超过并行数的在后面排队等待。" +
                            "新建时勾“加入计划队列”的任务先扣在这里，点下面“开始队列”才放行。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "最大并行下载数：${viewModel.maxConcurrentTasks} 个任务",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Slider(
                        value = viewModel.maxConcurrentTasks.toFloat(),
                        onValueChange = { viewModel.updateMaxConcurrentTasks(it.toInt()) },
                        valueRange = 1f..8f,
                        steps = 6
                    )
                    Text(
                        "滑杆改动立即生效，新下载按新值执行",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("连接与分片上限", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "mdm 没有固定队列容量的设置，并发强度由下面两项控制。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "每任务连接数：${viewModel.maxConnections}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Slider(
                        value = viewModel.maxConnections.toFloat(),
                        onValueChange = { viewModel.updateMaxConnections(it.toInt()) },
                        valueRange = 1f..32f,
                        steps = 30
                    )
                    Text(
                        "m3u8 同时下载的分片数：${viewModel.hlsParallelSegments}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Slider(
                        value = viewModel.hlsParallelSegments.toFloat(),
                        onValueChange = { viewModel.updateHlsParallelSegments(it.toInt()) },
                        valueRange = 4f..16f,
                        steps = 11
                    )
                    Text(
                        "连接越多越快，但部分服务器会限制；新下载生效",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("当前排队情况", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "排队中 $queuedCount 个任务 / 活跃中 $activeCount 个任务",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "全局限速：" + if (viewModel.speedLimitBps == 0L) "不限速" else formatSpeed(viewModel.speedLimitBps),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (queuedCount == 0 && activeCount == 0) {
                        Text(
                            "当前无排队任务",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    // 计划队列：新建时勾“加入计划队列”的任务排在这里，不立即下载；
                    // 点“开始队列”全部放行，或点单个任务的播放只放行它一个。
                    // 放行后仍受最大并行下载数限制，超出的继续排队依次启动。
                    val queuedTasks = tasks.filter { it.state == DownloadState.QUEUED }
                    if (queuedTasks.isNotEmpty()) {
                        Button(
                            onClick = { viewModel.startPlannedQueue() },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("开始队列（${queuedTasks.size} 个排队任务）") }
                        queuedTasks.forEach { task ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    task.title,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { viewModel.resume(task.id) },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "开始这个任务")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 解析标签（AI Studio 网页版 Prism 样式）：两个子标签——媒体流链接解析 / 磁力与种子解析。
 * 媒体流输入框的“开始解析”是真干活：和添加对话框走同一份提交逻辑
 * （单条 YouTube 走 resolveYoutubeLink、ppnix 剧集页走 resolveSeriesPage、
 * 多行走 addLinks、直链/m3u8 走 addLink），不是只打开对话框。
 * 平台墙只列本机解析器真正支持的来源，不写 Bilibili/X/TikTok/抖音等解析不了的平台。
 * item 21 删掉的重复卡片没有加回来。
 */
@Composable
private fun GrabberTab(
    onPickTorrentFile: () -> Unit,
    onSubmitMagnet: (String) -> Unit,
    onSubmitMediaLink: (String) -> Unit,
    onOpenAddDialog: () -> Unit
) {
    var subTab by remember { mutableIntStateOf(0) }
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            "链接解析中心",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp)
        )
        Text(
            "粘贴一个视频或磁力链接，快速提取出可下载的文件",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 8.dp)
        )
        TabRow(selectedTabIndex = subTab) {
            Tab(selected = subTab == 0, onClick = { subTab = 0 }) {
                Text("媒体流链接解析", modifier = Modifier.padding(vertical = 12.dp))
            }
            Tab(selected = subTab == 1, onClick = { subTab = 1 }) {
                Text("磁力与种子解析", modifier = Modifier.padding(vertical = 12.dp))
            }
        }
        Box(modifier = Modifier.weight(1f)) {
            if (subTab == 0) {
                MediaGrabberContent(
                    onSubmitMediaLink = onSubmitMediaLink,
                    onOpenAddDialog = onOpenAddDialog
                )
            } else {
                MagnetGrabberContent(
                    onPickTorrentFile = onPickTorrentFile,
                    onSubmitMagnet = onSubmitMagnet
                )
            }
        }
    }
}

@Composable
private fun MediaGrabberContent(
    onSubmitMediaLink: (String) -> Unit,
    onOpenAddDialog: () -> Unit
) {
    var mediaInput by remember { mutableStateOf("") }
    val context = LocalContext.current
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("支持的平台", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "以下为本机解析器实际支持的来源（点一下打开添加对话框，可改文件名和清晰度）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PlatformChip("YouTube", Icons.Default.PlayArrow, Color(0xFFFF0000), onOpenAddDialog)
                        PlatformChip("HTTP 直链", Icons.Rounded.Link, Color(0xFF22D3EE), onOpenAddDialog)
                        PlatformChip("m3u8", Icons.Default.Movie, Color(0xFF34D399), onOpenAddDialog)
                        PlatformChip("磁力", Icons.Default.Share, Color(0xFFA78BFA), onOpenAddDialog)
                    }
                }
            }
        }
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("粘贴视频链接", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = mediaInput,
                        onValueChange = { mediaInput = it },
                        label = { Text("YouTube、直链、m3u8 或剧集页地址") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                if (mediaInput.isBlank()) {
                                    Toast.makeText(context, "请先粘贴链接", Toast.LENGTH_SHORT).show()
                                } else {
                                    onSubmitMediaLink(mediaInput)
                                    mediaInput = ""
                                }
                            },
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) { Text("开始解析") }
                        OutlinedButton(
                            onClick = {
                                val clipboard =
                                    context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val pasted = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                if (pasted.isNotBlank()) mediaInput = pasted
                                else Toast.makeText(context, "剪贴板里没有文字", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) { Text("粘贴") }
                    }
                    Text(
                        "单条 YouTube 链接会弹出清晰度选择；剧集页自动读出各集；多行粘贴一次加多个任务。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                StepCard("1", "粘贴链接", "把视频链接粘到上面", Modifier.weight(1f))
                StepCard("2", "解析提取", "读出可选的清晰度或剧集", Modifier.weight(1f))
                StepCard("3", "选择并下载", "确认后开始下载", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PlatformChip(
    label: String,
    icon: ImageVector,
    iconTint: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
            Text(label, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun StepCard(number: String, title: String, desc: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                number,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun MagnetGrabberContent(
    onPickTorrentFile: () -> Unit,
    onSubmitMagnet: (String) -> Unit
) {
    var magnetInput by remember { mutableStateOf("") }
    val context = LocalContext.current
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("粘贴磁力链接", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "粘贴 magnet:? 链接直接加入下载；也可以直接粘 40 位 info-hash，会自动补成磁力链接。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FormatChip("Magnet 链接")
                        FormatChip(".torrent 种子文件")
                        FormatChip("info-hash")
                    }
                    OutlinedTextField(
                        value = magnetInput,
                        onValueChange = { magnetInput = it },
                        label = { Text("magnet:?xt=urn:btih:... 或 40 位 info-hash") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3
                    )
                    Button(
                        onClick = {
                            if (magnetInput.isBlank()) {
                                Toast.makeText(context, "请先粘贴磁力链接", Toast.LENGTH_SHORT).show()
                            } else {
                                onSubmitMagnet(magnetInput)
                                magnetInput = ""
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) { Text("解析并添加任务") }
                    Text(
                        "磁力链接直接全下，不弹文件列表；多文件种子用下面的 .torrent 导入才弹列表勾选。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        item {
            Box(
                modifier = Modifier.fillMaxWidth()
                    .dashedBorder(
                        color = MaterialTheme.colorScheme.outline,
                        strokeWidth = 1.5.dp,
                        cornerRadius = 20.dp
                    )
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Rounded.Download,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(36.dp)
                    )
                    Text("上传种子文件", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    OutlinedButton(
                        onClick = onPickTorrentFile,
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) { Text("选择 .torrent 文件") }
                    Text(
                        "从手机里选一个 .torrent 文件；单文件直接下载，多文件会弹列表让您勾选。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                StepCard("1", "添加种子", "粘磁力链接或选文件", Modifier.weight(1f))
                StepCard("2", "解析文件列表", ".torrent 文件读出列表", Modifier.weight(1f))
                StepCard("3", "选择文件并开始", "勾选后开始下载", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun FormatChip(label: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

/**
 * 统计标签（AI Studio 网页版 Prism 样式）：KPI 卡 + 速度趋势折线 + 类型环形 +
 * 7 天柱状 + 协议分布 + 下载热力图 + 快捷限速。
 * 只画真实数据：KPI 来自任务列表与每日累计存储；速度趋势是 ViewModel 每 2 秒的
 * 常驻采样（切标签页不丢）；柱状图与热力图读 SharedPreferences 里的每日累计（从本版开始积累，
 * 一开始全是 0 就如实显示 0）；没有上周期数据，不写“较上一周期”对比；没有 FTP，不列 FTP。
 * 上一版的“分类流量”文字卡由下面的环形图与协议分布代替（同一份数据）。
 */
@Composable
private fun StatsTab(viewModel: MainViewModel, tasks: List<DownloadTask>) {
    val context = LocalContext.current
    var statsRange by remember { mutableIntStateOf(7) } // 7 / 30 / 0 = 全部
    val rangeDays = when (statsRange) {
        7 -> 7
        30 -> 30
        else -> 365
    }
    val snapshot = remember(tasks, statsRange) { readDailySnapshot(context, rangeDays) }
    val countedIds = snapshot.countedIds
    val totalSpeed = tasks.filter { it.state == DownloadState.DOWNLOADING }
        .sumOf { it.speedBytesPerSec.toLong() }
    // KPI：每日累计（范围内）+ 当前列表里还没记进每日累计的任务字节/个数，避免重复计算。
    val uncountedBytes = tasks.filter { it.id !in countedIds }.sumOf { it.downloadedBytes.toLong() }
    val kpiBytes = snapshot.days.sumOf { it.bytes } + uncountedBytes
    val kpiCompleted = snapshot.days.sumOf { it.count } +
        tasks.count { it.state == DownloadState.COMPLETED && it.id !in countedIds }
    val kpiFiles = snapshot.days.sumOf { it.count } +
        tasks.count { it.downloadedBytes > 0uL && it.id !in countedIds }
    val heatDays = remember(tasks) { readDailySnapshot(context, 49).days }
    // 速度趋势采样在 ViewModel 里常驻（切标签页不丢），本页只读。
    val speedSamples = viewModel.speedSamples
    val barDays = if (statsRange == 0) snapshot.days.takeLast(30) else snapshot.days
    val barTitle = when (statsRange) {
        7 -> "7 天下载趋势"
        30 -> "30 天下载趋势"
        else -> "下载趋势（最近 30 天）"
    }
    val speedOptions = listOf(
        0L to "不限速",
        512L * 1024 to "512 KB/s",
        1L * 1024 * 1024 to "1 MB/s",
        2L * 1024 * 1024 to "2 MB/s",
        5L * 1024 * 1024 to "5 MB/s",
        10L * 1024 * 1024 to "10 MB/s"
    )
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("下载统计", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "实时了解你的下载表现与文件构成",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(7 to "7天", 30 to "30天", 0 to "全部").forEach { (days, label) ->
                    FilterChip(
                        selected = statsRange == days,
                        onClick = { statsRange = days },
                        label = { Text(label) }
                    )
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    KpiCard("累计下载量", formatSize(kpiBytes), "所选时间范围内", Modifier.weight(1f))
                    KpiCard("已完成任务", "$kpiCompleted 个", "所选时间范围内", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    KpiCard("当前总速度", formatSpeed(totalSpeed), "实时", Modifier.weight(1f))
                    KpiCard("累计下载文件", "$kpiFiles 个", "所选时间范围内", Modifier.weight(1f))
                }
            }
        }
        item {
            StatsCard(title = "下载速度趋势", caption = "最近 2 分钟 · 每 2 秒采样") {
                SpeedTrendChart(samples = speedSamples.toList())
            }
        }
        item {
            StatsCard(title = "文件类型分布", caption = "按当前任务列表统计") {
                TypeDonutChart(tasks = tasks)
            }
        }
        item {
            StatsCard(title = barTitle, caption = "数据从本版开始积累") {
                DailyBarChart(days = barDays)
            }
        }
        item {
            StatsCard(title = "协议分布", caption = "按当前任务列表统计") {
                ProtocolDistribution(tasks = tasks)
            }
        }
        item {
            StatsCard(title = "下载热力图", caption = "近 7 周下载活跃度 · 数据从本版开始积累") {
                HeatmapGrid(days = heatDays)
            }
        }
        item {
            Text("快捷限速", style = MaterialTheme.typography.titleSmall)
            Text("全局速度上限", style = MaterialTheme.typography.bodySmall)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                items(speedOptions) { (bps, label) ->
                    FilterChip(
                        selected = viewModel.speedLimitBps == bps,
                        onClick = { viewModel.updateSpeedLimitBps(bps) },
                        label = { Text(label) }
                    )
                }
            }
            Text("上传限速（磁力做种）", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                items(speedOptions) { (bps, label) ->
                    FilterChip(
                        selected = viewModel.uploadLimitBps == bps,
                        onClick = { viewModel.updateUploadLimitBps(bps) },
                        label = { Text(label) }
                    )
                }
            }
        }
    }
}

@Composable
private fun KpiCard(label: String, value: String, caption: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StatsCard(title: String, caption: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable
private fun SpeedTrendChart(samples: List<Long>) {
    if (samples.none { it > 0L }) {
        Box(
            modifier = Modifier.fillMaxWidth().height(160.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "暂无数据（当前没有进行中的下载）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }
    val max = samples.maxOrNull() ?: 0L
    val lineColor = Color(0xFF38BDF8)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "最高 ${formatSpeed(max)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Canvas(modifier = Modifier.fillMaxWidth().height(140.dp)) {
            val maxV = max.coerceAtLeast(1L).toFloat()
            val w = size.width
            val h = size.height
            val stepX = if (samples.size > 1) w / (samples.size - 1) else w
            val path = Path()
            samples.forEachIndexed { i, v ->
                val x = i * stepX
                val y = h - (v.toFloat() / maxV) * (h * 0.8f) - h * 0.05f
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            val fillPath = Path().apply {
                addPath(path)
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }
            drawPath(
                fillPath,
                Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.25f), Color.Transparent))
            )
            drawPath(path, lineColor, style = Stroke(width = 2.dp.toPx()))
        }
    }
}

@Composable
private fun TypeDonutChart(tasks: List<DownloadTask>) {
    val groups = remember(tasks) {
        tasks.groupBy { taskTypeCategory(it) }
            .mapValues { it.value.size }
            .entries.sortedByDescending { it.value }
    }
    val total = groups.sumOf { it.value }
    if (total == 0) {
        Box(modifier = Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
            Text("暂无数据", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val colors = listOf(
        Color(0xFF38BDF8), Color(0xFF22D3EE), Color(0xFF34D399), Color(0xFFFBBF24),
        Color(0xFFA78BFA), Color(0xFFF472B6), Color(0xFFFB923C), Color(0xFF94A3B8),
        Color(0xFF2DD4BF)
    )
    val labels = mapOf(
        "video" to "视频", "installer" to "安装包/apk", "archive" to "压缩包",
        "audio" to "音频", "doc" to "文档", "torrent" to "种子", "other" to "其他"
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Box(modifier = Modifier.size(140.dp), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokePx = 26.dp.toPx()
                var startAngle = -90f
                groups.forEachIndexed { i, entry ->
                    val sweep = entry.value.toFloat() / total * 360f
                    drawArc(
                        color = colors[i % colors.size],
                        startAngle = startAngle,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = Offset(strokePx / 2, strokePx / 2),
                        size = Size(size.width - strokePx, size.height - strokePx),
                        style = Stroke(width = strokePx)
                    )
                    startAngle += sweep
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("$total", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("个任务", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
            groups.forEachIndexed { i, entry ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier.size(10.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(colors[i % colors.size])
                    )
                    Text(
                        labels[entry.key] ?: entry.key,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    Text("${entry.value} 个", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun DailyBarChart(days: List<DailyStat>) {
    val max = days.maxOfOrNull { it.bytes } ?: 0L
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(modifier = Modifier.fillMaxWidth().height(140.dp)) {
            if (days.isNotEmpty()) {
                val slotW = size.width / days.size
                val barW = slotW * 0.55f
                val radius = CornerRadius(4.dp.toPx())
                days.forEachIndexed { i, day ->
                    val h = if (max > 0L) (day.bytes.toFloat() / max) * size.height * 0.9f else 0f
                    val x = slotW * i + (slotW - barW) / 2
                    if (h > 0f) {
                        drawRoundRect(
                            color = Color(0xFF38BDF8),
                            topLeft = Offset(x, size.height - h),
                            size = Size(barW, h),
                            cornerRadius = radius
                        )
                    }
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(days.firstOrNull()?.date?.substring(5).orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(days.getOrNull(days.size / 2)?.date?.substring(5).orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(days.lastOrNull()?.date?.substring(5).orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (max == 0L) {
            Text("暂无下载记录", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(
                "最高 ${formatSize(max)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ProtocolDistribution(tasks: List<DownloadTask>) {
    val totalBytes = tasks.sumOf { it.downloadedBytes.toLong() }
    val rows = listOf(
        "HTTP/HTTPS" to tasks.filter { it.kind == DownloadKind.HTTP },
        "磁力链接" to tasks.filter { it.kind == DownloadKind.TORRENT_MAGNET },
        "Torrent 文件" to tasks.filter { it.kind == DownloadKind.TORRENT_FILE },
        "HLS" to tasks.filter { it.kind == DownloadKind.HLS },
        "YouTube" to tasks.filter { it.kind == DownloadKind.YOUTUBE }
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        rows.forEach { (label, group) ->
            val bytes = group.sumOf { it.downloadedBytes.toLong() }
            val fraction = if (totalBytes > 0L) bytes.toFloat() / totalBytes else 0f
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(label, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "${group.size} 个任务 · ${formatSize(bytes)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Box(
                    modifier = Modifier.fillMaxWidth().height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF38BDF8))
                    )
                }
            }
        }
        if (totalBytes == 0L) {
            Text("暂无数据", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HeatmapGrid(days: List<DailyStat>) {
    val max = days.maxOfOrNull { it.bytes } ?: 0L
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (week in 0 until 7) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (day in 0 until 7) {
                    val stat = days.getOrNull(week * 7 + day)
                    val ratio = if (max > 0L && stat != null) stat.bytes.toFloat() / max else 0f
                    val color = when {
                        ratio <= 0f -> Color(0xFF1D2A40)
                        ratio < 0.34f -> Color(0xFF0E7490)
                        ratio < 0.67f -> Color(0xFF0284C7)
                        else -> Color(0xFF38BDF8)
                    }
                    Box(
                        modifier = Modifier.size(18.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(color)
                    )
                }
            }
        }
        if (max == 0L) {
            Text(
                "暂无下载记录",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 每日累计：某天完成下载的总字节数与完成任务数（从本版开始积累）。 */
private data class DailyStat(val date: String, val bytes: Long, val count: Int)

private data class DailyStatsSnapshot(val days: List<DailyStat>, val countedIds: Set<String>)

private fun dayKey(millis: Long): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(millis))

private fun lastDayKeys(n: Int): List<String> {
    val out = ArrayList<String>(n)
    val cal = Calendar.getInstance()
    for (i in n - 1 downTo 0) {
        cal.timeInMillis = System.currentTimeMillis()
        cal.add(Calendar.DAY_OF_YEAR, -i)
        out.add(dayKey(cal.timeInMillis))
    }
    return out
}

private fun readDailySnapshot(context: Context, days: Int): DailyStatsSnapshot {
    val prefs = context.getSharedPreferences("mdm_daily_stats", Context.MODE_PRIVATE)
    val counted = prefs.getStringSet("counted_ids", emptySet())?.toSet() ?: emptySet()
    val list = lastDayKeys(days).map { date ->
        DailyStat(date, prefs.getLong("bytes_$date", 0L), prefs.getInt("count_$date", 0))
    }
    return DailyStatsSnapshot(list, counted)
}

/**
 * 任务进度条：渐变主题下用 4 色渐变填充（不确定进度时渐变段左右滑动），
 * 其他主题沿用原来的 LinearProgressIndicator。
 */
@Composable
private fun TaskProgressBar(
    gradient: GradientThemeDef?,
    progress: Float?,
    color: Color,
    trackColor: Color
) {
    val modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
    if (gradient == null) {
        if (progress != null) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = modifier,
                color = color,
                trackColor = trackColor
            )
        } else {
            LinearProgressIndicator(
                modifier = modifier,
                color = color,
                trackColor = trackColor
            )
        }
        return
    }
    val brush = Brush.horizontalGradient(gradient.stops)
    if (progress != null) {
        Box(modifier = modifier.background(trackColor)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .background(brush)
            )
        }
    } else {
        BoxWithConstraints(modifier = modifier.background(trackColor)) {
            val segmentWidth = maxWidth * 0.4f
            val infinite = rememberInfiniteTransition(label = "indeterminateGradient")
            val offset by infinite.animateFloat(
                initialValue = -0.4f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1200, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "indeterminateOffset"
            )
            Box(
                modifier = Modifier
                    .width(segmentWidth)
                    .fillMaxHeight()
                    .offset(x = maxWidth * offset)
                    .background(brush)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DownloadTaskCard(
    task: DownloadTask,
    position: Int,
    taskCount: Int,
    gradientTheme: GradientThemeDef?,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit
) {
    val progress = if (task.totalBytes > 0uL) {
        (task.downloadedBytes.toFloat() / task.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else 0f
    // 引擎每 0.5-1 秒上报一次；用略短于上报周期的线性动画平滑追赶，避免显示滞后。
    val animatedProgress by animateFloatAsState(
        targetValue = progress,
        animationSpec = tween(durationMillis = 420, easing = LinearEasing),
        label = "downloadProgress"
    )
    val animatedBytes = (animatedProgress * task.totalBytes.toFloat()).toLong()
    val context = LocalContext.current
    var startedAtMillis by rememberSaveable(task.id) {
        mutableLongStateOf(DownloadTaskTiming.startedAt(context, task.id))
    }
    var nowMillis by remember(task.id) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(task.id, task.state) {
        if (startedAtMillis == 0L) {
            val savedStart = DownloadTaskTiming.startedAt(context, task.id)
            if (savedStart > 0L) startedAtMillis = savedStart
        }
        if (task.state == DownloadState.DOWNLOADING && startedAtMillis == 0L) {
            startedAtMillis = DownloadTaskTiming.ensureStartedAt(context, task.id)
        }
        if (task.state == DownloadState.DOWNLOADING) {
            while (task.state == DownloadState.DOWNLOADING) {
                nowMillis = System.currentTimeMillis()
                delay(1000)
            }
        } else {
            nowMillis = DownloadTaskTiming.stoppedAt(context, task.id)
                .takeIf { it > 0L } ?: System.currentTimeMillis()
        }
    }
    val stoppedAtMillis = remember(task.id, task.state, task.downloadedBytes) {
        DownloadTaskTiming.stoppedAt(context, task.id)
    }
    val elapsedEndMillis = if (task.state == DownloadState.DOWNLOADING) nowMillis
    else stoppedAtMillis.takeIf { it > 0L } ?: nowMillis
    val elapsedSeconds = if (startedAtMillis > 0L) {
        ((elapsedEndMillis - startedAtMillis) / 1000L).coerceAtLeast(0L)
    } else 0L
    val totalBytes = task.totalBytes.toLong()
    val downloadedBytes = task.downloadedBytes.toLong()
    val remainingSeconds = if (totalBytes > downloadedBytes && task.speedBytesPerSec > 0uL) {
        (totalBytes - downloadedBytes) / task.speedBytesPerSec.toLong().coerceAtLeast(1L)
    } else null
    val progressColor = MaterialTheme.colorScheme.primary
    val rowBaseColor = if (selected) MaterialTheme.colorScheme.secondaryContainer
    else MaterialTheme.colorScheme.surface
    val (taskIcon, taskIconDescription) = taskFileIcon(task)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = rowBaseColor),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Box(
                    modifier = Modifier.size(38.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (selectionMode) {
                        Checkbox(checked = selected, onCheckedChange = { onClick() })
                    } else {
                        Icon(
                            imageVector = taskIcon,
                            contentDescription = taskIconDescription,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f).padding(vertical = 7.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = task.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = when (task.kind) {
                                DownloadKind.HTTP -> "HTTP"
                                DownloadKind.TORRENT_MAGNET -> "Magnet"
                                DownloadKind.TORRENT_FILE -> "视频"
                                DownloadKind.HLS -> "视频"
                                DownloadKind.YOUTUBE -> "YouTube"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1
                        )
                    }
                    val metadata = buildList {
                        if (task.totalBytes > 0uL) add("${(animatedProgress * 100).toInt()}% · ${formatSize(animatedBytes)}")
                        else if (downloadedBytes > 0L) add(formatSize(downloadedBytes))
                        else add(stateLabel(task.state))
                        if (elapsedSeconds > 0L) {
                            add(if (remainingSeconds != null) {
                                "${formatDuration(elapsedSeconds)}/${formatDuration(remainingSeconds)}"
                            } else formatDuration(elapsedSeconds))
                        }
                        // HLS 只显示分片数（0/372），不带“已拉取/分片”文字；HTTP 没有分片概念，这行不显示。
                        // 其它类型（磁力/YouTube）仍显示列表序号/总数。
                        when (task.kind) {
                            DownloadKind.HLS -> {
                                if (task.totalSegments > 0u) {
                                    add("${task.completedSegments}/${task.totalSegments}")
                                } else if (task.completedSegments > 0u) {
                                    add("${task.completedSegments}")
                                }
                            }
                            DownloadKind.HTTP -> Unit
                            DownloadKind.TORRENT_MAGNET -> Unit
                            DownloadKind.TORRENT_FILE -> Unit
                            else -> if (taskCount > 1) add("$position/$taskCount")
                        }
                        if (task.speedBytesPerSec > 0uL) add(formatSpeed(task.speedBytesPerSec.toLong()))
                    }.joinToString(" · ")
                    Text(
                        text = metadata,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (task.errorMessage != null) {
                        Text(
                            text = task.errorMessage!!,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (!selectionMode && task.state == DownloadState.DOWNLOADING) {
                    IconButton(onClick = onPause, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Pause, contentDescription = "暂停")
                    }
                } else if (!selectionMode && (task.state == DownloadState.PAUSED || task.state == DownloadState.FAILED)) {
                    IconButton(onClick = onResume, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.PlayArrow, contentDescription = "继续")
                    }
                }
                if (!selectionMode) {
                    IconButton(onClick = onClick, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.MoreVert, contentDescription = "任务操作")
                    }
                }
            }
            if (task.totalBytes > 0uL) {
                TaskProgressBar(
                    gradient = gradientTheme,
                    progress = animatedProgress,
                    color = progressColor,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            } else if (task.state == DownloadState.DOWNLOADING || task.state == DownloadState.QUEUED) {
                TaskProgressBar(
                    gradient = gradientTheme,
                    progress = null,
                    color = progressColor,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            } else {
                TaskProgressBar(
                    gradient = gradientTheme,
                    progress = if (task.state == DownloadState.COMPLETED) 1f else 0f,
                    color = progressColor,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }
        }
    }
}

private data class TaskFileIcon(val imageVector: ImageVector, val description: String)

private val VIDEO_EXTENSIONS = setOf(
    "mp4", "mkv", "mov", "avi", "wmv", "flv", "webm", "m4v", "ts", "mpeg", "mpg", "3gp", "ogv"
)
private val ARCHIVE_EXTENSIONS = setOf(
    "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "zst", "tgz", "tbz", "tbz2", "txz"
)
private val AUDIO_EXTENSIONS = setOf(
    "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma", "m4b", "aiff", "alac"
)
private val IMAGE_EXTENSIONS = setOf(
    "jpg", "jpeg", "png", "gif", "bmp", "webp", "heic", "heif", "avif", "svg"
)

private fun taskFileIcon(task: DownloadTask): TaskFileIcon {
    val titleName = task.title.substringAfterLast('/').substringAfterLast('\\')
    val sourceName = task.sourceUrl.substringBefore('?').substringBefore('#')
        .substringAfterLast('/').substringAfterLast('\\')
    val extension = titleName.substringAfterLast('.', "").lowercase()
        .ifBlank { sourceName.substringAfterLast('.', "").lowercase() }
    return when {
        task.kind == DownloadKind.TORRENT_MAGNET -> TaskFileIcon(Icons.Default.Share, "种子 / P2P 下载")
        extension == "torrent" -> TaskFileIcon(Icons.Default.Share, "Torrent 种子文件")
        extension in VIDEO_EXTENSIONS -> TaskFileIcon(Icons.Default.Movie, "视频文件")
        extension in ARCHIVE_EXTENSIONS -> TaskFileIcon(Icons.Default.FolderZip, "压缩包")
        extension in AUDIO_EXTENSIONS -> TaskFileIcon(Icons.Default.MusicNote, "音频文件")
        extension in IMAGE_EXTENSIONS -> TaskFileIcon(Icons.Default.Image, "图片文件")
        extension in setOf("apk", "aab", "apks", "xapk") -> TaskFileIcon(Icons.Default.Android, "Android 安装包")
        extension == "pdf" -> TaskFileIcon(Icons.Default.PictureAsPdf, "PDF 文件")
        task.kind == DownloadKind.TORRENT_FILE -> TaskFileIcon(Icons.Default.Share, "Torrent 下载")
        task.kind == DownloadKind.HLS || task.kind == DownloadKind.YOUTUBE ->
            TaskFileIcon(Icons.Default.Movie, "视频文件")
        else -> TaskFileIcon(Icons.Default.InsertDriveFile, "文件")
    }
}

private fun stateLabel(state: DownloadState): String = when (state) {
    DownloadState.QUEUED -> "排队中"
    DownloadState.DOWNLOADING -> "下载中"
    DownloadState.PAUSED -> "已暂停"
    DownloadState.COMPLETED -> "已完成"
    DownloadState.FAILED -> "失败"
}

private fun openDownloadedFile(context: Context, task: DownloadTask) {
    val taskPath = File(task.savePath)
    val file = if (task.savePath.startsWith("content://")) null
    else if (taskPath.isDirectory) {
        // 磁力/.torrent 任务的 savePath 不一定是真正的文件夹：
        // .torrent 文件任务的 savePath 就是下载目录本身，磁力任务的 savePath
        // 是按链接里的 dn= 拼的，和种子元数据里的实际文件夹名可能不一致。
        // 先按标题在目录里找同名/同前缀的子文件夹，找不到再在整个目录里找。
        val byTitle = taskPath.listFiles()?.firstOrNull {
            it.isDirectory && (it.name == task.title || it.name.startsWith(task.title) || task.title.startsWith(it.name))
        }
        if (byTitle != null) findPlayableFile(byTitle) else findPlayableFile(taskPath)
    } else if (taskPath.isFile) taskPath
    else {
        // savePath 不存在：磁力任务的文件夹名和 dn= 不一致时，
        // 按标题在父目录（下载目录）里找同名/同前缀的文件夹。
        val folder = taskPath.parentFile?.listFiles()?.firstOrNull {
            it.isDirectory && (it.name == task.title || it.name.startsWith(task.title) || task.title.startsWith(it.name))
        }
        if (folder != null) findPlayableFile(folder) else null
    }
    if (file?.exists() != true && !task.savePath.startsWith("content://")) {
        Toast.makeText(context, "暂未找到可打开的下载文件", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        val uri = if (task.savePath.startsWith("content://")) Uri.parse(task.savePath) else FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file!!
        )
        // 扩展名优先取真实文件：标题可能带版本号里的点（如 xxx.v1.2），
        // 按标题猜会把 apk 猜成别的类型，系统就不走安装器。
        val extension = file?.extension?.lowercase()?.ifBlank { null }
            ?: task.title.substringAfterLast('.', "").lowercase()
        if (extension == "apk" && !context.packageManager.canRequestPackageInstalls()) {
            // 没开“安装未知应用”时系统安装器直接退出、没有任何提示，
            // 看着就像点了没反应；先把用户送到开关页，开完回来再点一次即可。
            Toast.makeText(context, "请先允许 MDM 安装未知应用，再回来点打开", Toast.LENGTH_LONG).show()
            context.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                )
            )
            return
        }
        val mimeType = if (extension == "apk") "application/vnd.android.package-archive"
        else MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "*/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            // ClipData 一并带上：个别 ROM 的安装器只认 ClipData 里的读授权。
            clipData = ClipData.newUri(context.contentResolver, task.title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, "没有可打开此文件的应用", Toast.LENGTH_SHORT).show()
    }
}

private fun shareTask(context: Context, task: DownloadTask) {
    try {
        val uri = if (task.savePath.startsWith("content://")) Uri.parse(task.savePath) else {
            val file = File(task.savePath)
            if (!file.isFile) {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, task.sourceUrl)
                }
                context.startActivity(Intent.createChooser(intent, "分享下载链接"))
                return
            }
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }
        val extension = task.title.substringAfterLast('.', "").lowercase()
        val mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "*/*"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, task.title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "分享文件"))
    } catch (_: Exception) {
        Toast.makeText(context, "暂时无法分享此文件", Toast.LENGTH_SHORT).show()
    }
}

/**
 * 用查看意图打开文件夹。系统“文件”才认 content://.../document/... 这种文件夹地址；
 * 第三方文件管理器不认这个地址，只会打开到它上次停的位置。
 * 所以先指定系统文件（Pixel 系是 com.google.android.documentsui，AOSP 是 com.android.documentsui），
 * 两个都打不开再退回不指定包的通用方式（由系统按默认应用打开）。
 */
private fun openFolderUri(context: Context, folderUri: Uri, grantRead: Boolean = false) {
    val base = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(folderUri, DocumentsContract.Document.MIME_TYPE_DIR)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (grantRead) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    for (pkg in listOf("com.google.android.documentsui", "com.android.documentsui")) {
        val opened = runCatching {
            context.startActivity(Intent(base).setPackage(pkg))
            true
        }.getOrDefault(false)
        if (opened) return
    }
    context.startActivity(base)
}

private fun openTaskFolder(context: Context, task: DownloadTask) {
    if (task.savePath.startsWith("content://")) {
        runCatching {
            val documentUri = Uri.parse(task.savePath)
            val path = DocumentsContract.findDocumentPath(context.contentResolver, documentUri)?.path
                ?: error("无法定位文件路径")
            val parentId = path.dropLast(1).lastOrNull() ?: error("无法定位上级目录")
            val folderUri = if (DocumentsContract.isTreeUri(documentUri)) {
                DocumentsContract.buildDocumentUriUsingTree(documentUri, parentId)
            } else {
                DocumentsContract.buildDocumentUri(documentUri.authority ?: error("无法识别文件提供方"), parentId)
            }
            // 用查看意图打开文件夹：ACTION_OPEN_DOCUMENT_TREE 是选文件夹的界面，
            // 点“打开文件夹”会进到选择存储位置，不是要的效果。
            openFolderUri(context, folderUri, grantRead = true)
        }.onFailure {
            Toast.makeText(context, "无法打开此系统目录，请在文件管理器中查看", Toast.LENGTH_LONG).show()
        }
        return
    }
    val folder = File(task.savePath).parentFile
    if (folder == null || !folder.exists()) {
        Toast.makeText(context, "找不到下载文件夹", Toast.LENGTH_SHORT).show()
        return
    }
    val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    val folderPath = folder.absoluteFile.path
    val publicPath = publicDownloads.absoluteFile.path
    if (folderPath == publicPath || folderPath.startsWith("$publicPath${File.separator}")) {
        runCatching {
            val relative = if (folderPath == publicPath) "" else folder.relativeTo(publicDownloads).invariantSeparatorsPath
            val documentId = listOf("Download", relative).filter { it.isNotBlank() }.joinToString("/")
            val folderUri = DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "primary:$documentId"
            )
            // 用查看意图打开文件夹：ACTION_OPEN_DOCUMENT_TREE 是选文件夹的界面，
            // 点“打开文件夹”会进到选择存储位置，不是要的效果。
            // 这里不加 FLAG_GRANT_READ_URI_PERMISSION：这个地址是拼出来的，
            // 应用本来就没有它的使用权限，再去授权会直接报没权限；文件管理器自己就能打开。
            openFolderUri(context, folderUri)
        }.onFailure {
            Toast.makeText(context, "无法打开下载文件夹：${it.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
        }
    } else {
        Toast.makeText(context, "此目录位于应用私有存储中，无法在系统文件管理器中直接打开", Toast.LENGTH_LONG).show()
    }
}

private fun copyTaskFileToTree(
    context: Context,
    task: DownloadTask,
    treeUri: Uri,
    move: Boolean
): Pair<Uri, String> {
    val taskFile = if (task.savePath.startsWith("content://")) null else File(task.savePath)
    val sourceFile = if (taskFile?.isDirectory == true) findPlayableFile(taskFile) else taskFile
    val sourceUri = task.savePath.takeIf { it.startsWith("content://") }?.let(Uri::parse)
    require(sourceFile?.isFile == true || sourceUri != null) { "找不到可复制的文件" }
    val fileName = sourceFile?.name ?: task.title
    val extension = fileName.substringAfterLast('.', "").lowercase()
    val mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
    val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
    val destination = DocumentsContract.createDocument(context.contentResolver, parent, mimeType, fileName)
        ?: error("无法在所选目录创建文件")
    val treeDocument = DocumentsContract.buildDocumentUriUsingTree(
        treeUri,
        DocumentsContract.getDocumentId(destination)
    )
    try {
        val input = sourceFile?.inputStream() ?: context.contentResolver.openInputStream(sourceUri!!)
            ?: error("无法读取源文件")
        input.use { source ->
            context.contentResolver.openOutputStream(treeDocument, "w")?.use { output ->
                source.copyTo(output)
            } ?: error("无法写入目标文件")
        }
    } catch (error: Exception) {
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, treeDocument) }
        throw error
    }
    if (move) {
        if (sourceFile != null) check(sourceFile.delete()) { "复制完成，但无法删除原文件" }
        else check(context.contentResolver.delete(sourceUri!!, null, null) > 0) { "复制完成，但无法删除原文件" }
    }
    return treeDocument to fileName
}

private fun findPlayableFile(root: File): File? {
    val playableExtensions = setOf("mp4", "mkv", "webm", "mov", "avi", "ts", "m4v", "mp3", "m4a", "aac", "flac", "wav", "ogg")
    val pending = java.util.ArrayDeque<File>()
    pending.add(root)
    var inspected = 0
    while (pending.isNotEmpty() && inspected < 300) {
        val current = pending.removeFirst()
        inspected++
        if (current.isFile) {
            if (current.extension.lowercase() in playableExtensions) return current
        } else {
            current.listFiles()?.sortedBy { it.name }?.take(40)?.forEach(pending::addLast)
        }
    }
    return null
}

@Composable
private fun AddLinkDialog(
    youtubeEnabled: Boolean,
    onDismiss: () -> Unit,
    onPickTorrentFile: (Boolean) -> Unit,
    onConfirm: (String, String?, Int?, Int?, Boolean) -> Unit
) {
    var planned by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var fileName by remember { mutableStateOf("") }
    var selectedHeight by remember { mutableStateOf<Int?>(null) }
    var selectedAudio by remember { mutableStateOf<Int?>(null) }
    var linkTab by remember { mutableIntStateOf(0) }
    val lineCount = text.lines().map { it.trim() }.count { it.isNotEmpty() }
    val isMultiLine = linkTab == 1
    val isYoutube = linkTab == 0 && lineCount == 1 && isYouTubePageLink(text)
    val heights = listOf(360, 480, 720, 1080, 1440, 2160)
    val audioBitrates = YoutubeMediaResolver.audioBitrateChoices
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建下载任务") },
        text = {
            Column(modifier = Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                TabRow(selectedTabIndex = linkTab) {
                    Tab(selected = linkTab == 0, onClick = { linkTab = 0 }) {
                        Text("单个链接", modifier = Modifier.padding(vertical = 10.dp))
                    }
                    Tab(selected = linkTab == 1, onClick = { linkTab = 1 }) {
                        Text("批量链接", modifier = Modifier.padding(vertical = 10.dp))
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = {
                        Text(
                            if (linkTab == 1) "每行一个链接，可多行粘贴"
                            else if (youtubeEnabled) "输入链接：YouTube、直链、magnet:?、.m3u8"
                            else "输入链接：直链、magnet:?、.m3u8"
                        )
                    },
                    singleLine = linkTab == 0,
                    maxLines = if (linkTab == 1) 8 else 1,
                    minLines = if (linkTab == 1) 4 else 1,
                    modifier = Modifier.fillMaxWidth()
                )
                if (isMultiLine) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "已输入 $lineCount 行，将一次添加 $lineCount 个任务（YouTube 链接和剧集页请逐条添加）。",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (!isMultiLine) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = fileName,
                        onValueChange = { fileName = it },
                        label = { Text("文件名（可选，空着按链接取名）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { onPickTorrentFile(planned) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("选择 .torrent 文件") }
                Text(
                    "有 .torrent 文件也可以直接选：单文件直接下载，多文件会弹列表让您勾选。",
                    style = MaterialTheme.typography.bodySmall
                )
                if (isYoutube && youtubeEnabled) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("视频清晰度", style = MaterialTheme.typography.titleSmall)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        heights.forEach { height ->
                            FilterChip(
                                selected = selectedHeight == height,
                                onClick = { selectedHeight = if (selectedHeight == height) null else height },
                                label = {
                                    Text(when (height) {
                                        1440 -> "2K · 1440p"
                                        2160 -> "4K · 2160p"
                                        else -> "${height}p"
                                    })
                                }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("音频码率", style = MaterialTheme.typography.titleSmall)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        audioBitrates.forEach { bitrate ->
                            FilterChip(
                                selected = selectedAudio == bitrate,
                                onClick = { selectedAudio = if (selectedAudio == bitrate) null else bitrate },
                                label = { Text("${bitrate}k") }
                            )
                        }
                    }
                    Text(
                        if (selectedHeight != null && selectedAudio != null && !isYouTubePlaylistLink(text))
                            "已选清晰度与音频：点“开始下载”后直接启动；所选档位不可用时自动降到下一档。"
                        else if (selectedHeight == null && selectedAudio != null && !isYouTubePlaylistLink(text))
                            "未选视频清晰度：只下载音频，并转换保存为 .m4a。"
                        else if (isYouTubePlaylistLink(text))
                            "播放列表会先读取条目；未选视频清晰度时可只下载音频（.m4a），再多选条目。"
                        else
                            "选好音频码率和视频清晰度可直接下载；只选音频不选清晰度时会保存为 .m4a。",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = planned, onCheckedChange = { planned = it })
                    Column {
                        Text("加入计划队列", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "先排队不立即下载，到“队列”页点开始队列后按并行数依次下载",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (youtubeEnabled) {
                    Text(
                        "只选音频、不选视频清晰度时仅下载音频并转成 .m4a；未完成其他选项时会先解析。同名文件不会覆盖已有文件。",
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    Text("同名文件不会覆盖已有文件。", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onConfirm(
                    text,
                    fileName.ifBlank { null },
                    selectedHeight,
                    selectedAudio,
                    planned
                )
            }) { Text(if (planned) "加入队列" else "开始下载") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/**
 * 磁力/种子文件选择对话框（复用 YoutubePickerDialog 的多选样式）：
 * 每行文件名 + 大小，默认全选；什么都不选时“开始下载”不可点。
 * 注意：传回的是文件在种子里的原始下标（填充文件不占位、不重排），
 * 引擎直接按它调 session.add。
 */
@Composable
private fun MagnetFilePickerDialog(
    title: String,
    files: List<MagnetFileInfo>,
    onDismiss: () -> Unit,
    onConfirm: (List<UInt>) -> Unit,
    initialSelected: Set<UInt>? = null,
    confirmLabel: String = "开始下载"
) {
    var selected by remember(files) {
        mutableStateOf(initialSelected ?: files.map { it.index }.toSet())
    }
    val allSelected = selected.size == files.size
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "$title（${files.size} 个文件）",
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 260.dp, max = 560.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Checkbox(
                        checked = allSelected,
                        onCheckedChange = { checked ->
                            selected = if (checked) files.map { it.index }.toSet() else emptySet()
                        }
                    )
                    Text(
                        if (allSelected) "已全选" else "全选",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        "已选 ${selected.size} 个",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                LazyColumn {
                    items(files) { file ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Checkbox(
                                checked = file.index in selected,
                                onCheckedChange = { checked ->
                                    selected =
                                        if (checked) selected + file.index else selected - file.index
                                }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    file.name,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    formatSize(file.size.toLong()),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selected.isNotEmpty(),
                onClick = { onConfirm(files.filter { it.index in selected }.map { it.index }) }
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private fun formatSpeed(bytesPerSec: Long): String = when {
    bytesPerSec >= 1024 * 1024 -> String.format("%.1f MB/s", bytesPerSec / (1024.0 * 1024.0))
    bytesPerSec >= 1024 -> String.format("%.1f KB/s", bytesPerSec / 1024.0)
    else -> "$bytesPerSec B/s"
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 * 1024 -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024 * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> String.format("%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatDuration(seconds: Long): String {
    val safeSeconds = seconds.coerceAtLeast(0L)
    val hours = safeSeconds / 3600
    val minutes = (safeSeconds % 3600) / 60
    val remainder = safeSeconds % 60
    return if (hours > 0) {
        String.format("%d:%02d:%02d", hours, minutes, remainder)
    } else if (minutes > 0) {
        String.format("%dm%02ds", minutes, remainder)
    } else {
        "${remainder}s"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsDialog(
    youtubeEnabled: Boolean,
    themeStyle: String,
    retryEnabled: Boolean,
    retryMaxAttempts: Int,
    retryDelaySecs: Int,
    retryAlways: Boolean,
    removeAds: Boolean,
    ytDlpUpdateStatus: String?,
    checkingYtDlpUpdate: Boolean,
    downloadDir: String,
    downloadLocation: String,
    hasAllFilesAccess: Boolean,
    onThemeStyleChange: (String) -> Unit,
    onRetryEnabledChange: (Boolean) -> Unit,
    onRetryMaxAttemptsChange: (Int) -> Unit,
    onRetryDelaySecsChange: (Int) -> Unit,
    onRetryAlwaysChange: (Boolean) -> Unit,
    onRemoveAdsChange: (Boolean) -> Unit,
    onDownloadLocationChange: (String) -> Unit,
    onOpenAllFilesAccess: () -> Unit,
    onCheckYtDlpUpdates: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var hasStoredCookieData by remember { mutableStateOf(YoutubeCookieStore.hasAnyCookieData(context)) }
    var hasYoutubeCookies by remember { mutableStateOf(false) }
    var checkingCookieStore by remember { mutableStateOf(true) }
    var youtubeCookiesEnabled by remember { mutableStateOf(false) }
    var youtubeCookieCount by remember { mutableIntStateOf(YoutubeCookieStore.cookieCount(context)) }
    var cookieNotice by remember { mutableStateOf<String?>(null) }
    var importingCookieFile by remember { mutableStateOf(false) }
    var clearingCookieData by remember { mutableStateOf(false) }
    var updatingCookieSetting by remember { mutableStateOf(false) }
    LaunchedEffect(context) {
        val (flags, count) = withContext(Dispatchers.IO) {
            Pair(
                Triple(
                    YoutubeCookieStore.hasAnyCookieData(context),
                    YoutubeCookieStore.hasCookies(context),
                    YoutubeCookieStore.isEnabled(context)
                ),
                YoutubeCookieStore.cookieCount(context)
            )
        }
        hasStoredCookieData = flags.first
        hasYoutubeCookies = flags.second
        youtubeCookiesEnabled = flags.third
        youtubeCookieCount = count
        checkingCookieStore = false
    }
    val cookieFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                importingCookieFile = true
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val count = YoutubeCookieStore.importFile(context, uri)
                        count to YoutubeCookieStore.isEnabled(context)
                    }
                }
                importingCookieFile = false
                result.onSuccess { (count, enabled) ->
                    hasStoredCookieData = true
                    hasYoutubeCookies = true
                    youtubeCookieCount = count
                    youtubeCookiesEnabled = enabled
                    cookieNotice = "已加密导入 $count 个 YouTube/Google Cookie；${if (youtubeCookiesEnabled) "已启用" else "尚未启用"}。"
                }.onFailure { error ->
                    cookieNotice = error.message ?: "Cookie 文件导入失败"
                }
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column {
                    Text("外观主题", style = MaterialTheme.typography.titleSmall)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = themeStyle == "default",
                            onClick = { onThemeStyleChange("default") },
                            label = { Text("标准") }
                        )
                        FilterChip(
                            selected = themeStyle == "light",
                            onClick = { onThemeStyleChange("light") },
                            label = { Text("浅色") }
                        )
                        for (theme in GradientThemes) {
                            FilterChip(
                                selected = themeStyle == theme.id,
                                onClick = { onThemeStyleChange(theme.id) },
                                label = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier.size(14.dp)
                                                .clip(RoundedCornerShape(3.dp))
                                                .background(Brush.horizontalGradient(theme.stops))
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(theme.name)
                                    }
                                }
                            )
                        }
                    }
                }
                Column {
                    Text("下载目录", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(downloadDir, style = MaterialTheme.typography.bodySmall)
                }
                Column {
                    Text("下载位置", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        RadioButton(
                            selected = downloadLocation == "public",
                            onClick = { onDownloadLocationChange("public") }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text("手机存储 Download/MDM", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "文件管理器直接能找到；需要所有文件访问权限",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        RadioButton(
                            selected = downloadLocation == "private",
                            onClick = { onDownloadLocationChange("private") }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text("应用私有目录", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "不需要权限，但文件管理器看不到",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    if (downloadLocation == "public" && !hasAllFilesAccess) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "还没开启所有文件访问权限，现在下载会先存在应用私有目录。这个权限在“设置 - 应用 - 特殊应用权限 - 所有文件访问权限”里，不在应用详情的常规权限列表里，所以那边看着是灰的。",
                            style = MaterialTheme.typography.bodySmall
                        )
                        TextButton(onClick = onOpenAllFilesAccess) { Text("去开启权限") }
                    }
                    Text("切换后重启应用生效", style = MaterialTheme.typography.bodySmall)
                }
                Column {
                    Text("重试设置（m3u8 视频）", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("出错重试", style = MaterialTheme.typography.bodyMedium)
                            Text("下载出错时自动重试", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = retryEnabled, onCheckedChange = onRetryEnabledChange)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("始终重试", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "即使服务器错误无法恢复，也始终重试下载",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Switch(checked = retryAlways, onCheckedChange = onRetryAlwaysChange)
                    }
                    Text(
                        "请注意：启用始终重试将导致过多的数据浪费和电量消耗",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = retryMaxAttempts.toString(),
                        onValueChange = {
                            val digits = it.filter { c -> c.isDigit() }
                            onRetryMaxAttemptsChange(digits.toIntOrNull() ?: 0)
                        },
                        label = { Text("重试次数（0 代表无限）") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = retryDelaySecs.toString(),
                        onValueChange = {
                            val digits = it.filter { c -> c.isDigit() }
                            onRetryDelaySecsChange(digits.toIntOrNull() ?: 0)
                        },
                        label = { Text("重试间隔（秒）") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("去广告（m3u8 视频）", style = MaterialTheme.typography.bodyMedium)
                            Text("同一列表拉两次，不一样的广告分片跳过不下", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = removeAds, onCheckedChange = onRemoveAdsChange)
                    }
                }
                if (youtubeEnabled) {
                    Column {
                        Text("YouTube 登录 Cookie", style = MaterialTheme.typography.titleSmall)
                        Text(
                            when {
                                checkingCookieStore -> "正在检查本机 Cookie…"
                                hasYoutubeCookies ->
                                    "已导入 $youtubeCookieCount 个 YouTube/Google Cookie · ${if (youtubeCookiesEnabled) "已启用" else "已停用"}"
                                hasStoredCookieData -> "本机存在 Cookie 数据或残留临时副本，但当前不可用；可重新导入或清除。"
                                else -> "尚未导入 Cookie 文件"
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("用于需要登录的 YouTube 下载", style = MaterialTheme.typography.bodyMedium)
                                Text("停用只影响新请求；已开始的请求可能继续使用临时副本。", style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(
                                checked = youtubeCookiesEnabled && hasYoutubeCookies,
                                enabled = hasYoutubeCookies && !checkingCookieStore && !updatingCookieSetting &&
                                    !clearingCookieData && !importingCookieFile,
                                onCheckedChange = { enabled ->
                                    coroutineScope.launch {
                                        updatingCookieSetting = true
                                        val result = withContext(Dispatchers.IO) {
                                            runCatching {
                                                YoutubeCookieStore.setEnabled(context, enabled)
                                                YoutubeCookieStore.isEnabled(context)
                                            }
                                        }
                                        updatingCookieSetting = false
                                        result.onSuccess { isEnabled ->
                                            youtubeCookiesEnabled = isEnabled
                                            cookieNotice = if (isEnabled) {
                                                "已启用 Cookie，用于之后开始的请求。"
                                            } else {
                                                "已停用 Cookie，用于之后开始的请求。"
                                            }
                                        }.onFailure {
                                            cookieNotice = it.message ?: "Cookie 设置更新失败"
                                        }
                                    }
                                }
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { cookieFilePicker.launch(arrayOf("text/*", "application/octet-stream")) },
                                enabled = !importingCookieFile && !clearingCookieData
                            ) {
                                Text(if (importingCookieFile) "正在导入…" else "导入 cookies.txt")
                            }
                            TextButton(
                                onClick = {
                                    coroutineScope.launch {
                                        clearingCookieData = true
                                        val result = withContext(Dispatchers.IO) {
                                            runCatching { YoutubeCookieStore.clear(context) }
                                        }
                                        val (flags, count) = withContext(Dispatchers.IO) {
                                            Pair(
                                                Triple(
                                                    YoutubeCookieStore.hasAnyCookieData(context),
                                                    YoutubeCookieStore.hasCookies(context),
                                                    YoutubeCookieStore.isEnabled(context)
                                                ),
                                                YoutubeCookieStore.cookieCount(context)
                                            )
                                        }
                                        hasStoredCookieData = flags.first
                                        hasYoutubeCookies = flags.second
                                        youtubeCookiesEnabled = flags.third
                                        youtubeCookieCount = count
                                        clearingCookieData = false
                                        cookieNotice = when {
                                            result.isFailure -> result.exceptionOrNull()?.message ?: "清除 Cookie 失败"
                                            result.getOrDefault(false) -> "已清除本机保存的 Cookie。"
                                            else -> "Cookie 清理未能完全完成；请稍后重试，或重新导入。"
                                        }
                                    }
                                },
                                enabled = hasStoredCookieData && !clearingCookieData && !importingCookieFile
                            ) {
                                Text(if (clearingCookieData) "清除中…" else "清除")
                            }
                        }
                        Text(
                            "仅手动导入你本人已登录浏览器导出的 Netscape 格式文件。应用只保留 YouTube/Google 域名 Cookie，并用 Android Keystore 加密存于本机（不备份、不上传）。Cookie 等同登录凭据，请勿分享；此功能不提供内置登录，也不绕过验证码。清除会删除当前临时副本，进行中的登录请求可能失败。",
                            style = MaterialTheme.typography.bodySmall
                        )
                        cookieNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text("yt-dlp 视频解析", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "更新检查为手动操作，只使用 Stable，不会自动切换到 Nightly。",
                            style = MaterialTheme.typography.bodySmall
                        )
                        TextButton(onClick = onCheckYtDlpUpdates, enabled = !checkingYtDlpUpdate) {
                            if (checkingYtDlpUpdate) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(if (checkingYtDlpUpdate) "正在检查…" else "检查 yt-dlp 更新（Stable）")
                        }
                        ytDlpUpdateStatus?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成") }
        }
    )
}

/**
 * 任务类型分类（下载页类型筛选与统计环形图共用）：
 * 视频（HLS/YouTube/视频扩展名）、安装包/apk（exe/msi/dmg/pkg/apk 等）、
 * 压缩包、音频、文档、种子（磁力/.torrent）、其他。
 */
private fun taskTypeCategory(task: DownloadTask): String {
    val titleName = task.title.substringAfterLast('/').substringAfterLast('\\')
    val sourceName = task.sourceUrl.substringBefore('?').substringBefore('#')
        .substringAfterLast('/').substringAfterLast('\\')
    val extension = titleName.substringAfterLast('.', "").lowercase()
        .ifBlank { sourceName.substringAfterLast('.', "").lowercase() }
    return when {
        task.kind == DownloadKind.TORRENT_MAGNET || extension == "torrent" -> "torrent"
        task.kind == DownloadKind.HLS || task.kind == DownloadKind.YOUTUBE ||
            extension in VIDEO_EXTENSIONS -> "video"
        extension in setOf("apk", "aab", "apks", "xapk", "exe", "msi", "dmg", "pkg", "deb", "rpm") -> "installer"
        extension in ARCHIVE_EXTENSIONS -> "archive"
        extension in AUDIO_EXTENSIONS -> "audio"
        extension in setOf(
            "pdf", "doc", "docx", "txt", "epub", "mobi", "xls", "xlsx",
            "ppt", "pptx", "csv", "md"
        ) -> "doc"
        else -> "other"
    }
}

/**
 * 裸 info-hash（40 位十六进制或 32 位 base32）补成 magnet:? 链接，
 * 让解析页声称的 info-hash 支持真实可用；不是哈希的原样返回。
 */
private fun normalizeMagnetHash(line: String): String {
    val value = line.trim()
    return when {
        value.matches(Regex("[0-9a-fA-F]{40}")) -> "magnet:?xt=urn:btih:$value"
        value.matches(Regex("[A-Z2-7]{32}")) -> "magnet:?xt=urn:btih:$value"
        else -> value
    }
}

/** 虚线边框（解析页 .torrent 上传区用，Compose 的 BorderStroke 没有虚线）。 */
private fun Modifier.dashedBorder(color: Color, strokeWidth: Dp, cornerRadius: Dp): Modifier =
    this.drawBehind {
        val stroke = Stroke(
            width = strokeWidth.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f)
        )
        drawRoundRect(
            color = color,
            style = stroke,
            cornerRadius = CornerRadius(cornerRadius.toPx())
        )
    }
