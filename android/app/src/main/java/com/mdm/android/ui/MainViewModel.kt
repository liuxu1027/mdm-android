package com.mdm.android.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mdm.android.service.DownloadForegroundService
import com.mdm.android.service.EngineRegistry
import com.mdm.android.service.YoutubeRuntime
import com.mdm.android.service.YoutubeDownloadSpec
import com.mdm.android.service.YoutubeMediaResolver
import com.mdm.android.service.YoutubeResolveResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.mdm_android.DownloadKind
import uniffi.mdm_android.DownloadState
import uniffi.mdm_android.DownloadTask
import uniffi.mdm_android.MagnetMetadata
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** 选 .torrent 文件时拷到应用私有目录下的子目录（断点续传按路径重读它）。 */
private const val TORRENT_FILES_DIR = "torrent-files"

sealed class YoutubeResolveUiState {
    object Idle : YoutubeResolveUiState()
    object Loading : YoutubeResolveUiState()
    data class Ready(
        val result: YoutubeResolveResult,
        val initialTargetHeight: Int? = null,
        val initialAudioCeiling: Int? = null
    ) : YoutubeResolveUiState()
    data class Failed(val message: String) : YoutubeResolveUiState()
}

/** 磁力/种子文件选择：粘贴磁力或选 .torrent 文件后先拿文件列表，再让用户勾选。 */
sealed class MagnetPickerUiState {
    object Loading : MagnetPickerUiState()
    data class Ready(
        val source: String,
        val metadata: MagnetMetadata,
        val isTorrentFile: Boolean = false,
        val planned: Boolean = false
    ) : MagnetPickerUiState()
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    val tasks: StateFlow<List<DownloadTask>> = EngineRegistry.tasks

    private val prefs =
        application.getSharedPreferences("mdm_settings", Context.MODE_PRIVATE)

    /**
     * 下载速度趋势采样（最近 60 个点，每 2 秒一个，约 2 分钟）。
     * 放 ViewModel 常驻采样：以前在统计页 Composable 的 remember 里，
     * 切换标签页页面销毁，记录就没了。页面只读这份列表。
     */
    val speedSamples = mutableStateListOf<Long>()

    init {
        viewModelScope.launch {
            while (true) {
                delay(2000)
                val total = tasks.value
                    .filter { it.state == DownloadState.DOWNLOADING }
                    .sumOf { it.speedBytesPerSec.toLong() }
                speedSamples.add(total)
                if (speedSamples.size > 60) speedSamples.removeAt(0)
            }
        }
    }

    var themeStyle by mutableStateOf(
        prefs.getString("theme_style", "default")?.takeIf { it == "light" || gradientThemeById(it) != null } ?: "default"
    )
        private set

    var youtubeResolveState by mutableStateOf<YoutubeResolveUiState>(YoutubeResolveUiState.Idle)
        private set
    private var youtubeResolveJob: kotlinx.coroutines.Job? = null
    private var youtubeRequestedName: String? = null
    // 新建时勾了“加入计划队列”：YouTube 要先解析/选格式，标记先存着，建任务时带上。
    private var youtubePlanned: Boolean = false

    var magnetPickerState by mutableStateOf<MagnetPickerUiState?>(null)
        private set
    private var magnetPickerJob: kotlinx.coroutines.Job? = null

    /** 已有磁力/种子任务改选文件：任务开始后也能点开改，确认后立刻生效。 */
    sealed class TorrentFilesUiState {
        object Loading : TorrentFilesUiState()
        data class Ready(
            val taskId: String,
            val metadata: MagnetMetadata,
            val initialSelected: Set<UInt>
        ) : TorrentFilesUiState()
    }

    var torrentFilesState by mutableStateOf<TorrentFilesUiState?>(null)
        private set
    private var torrentFilesJob: kotlinx.coroutines.Job? = null

    fun openTorrentFiles(task: DownloadTask) {
        torrentFilesJob?.cancel()
        torrentFilesState = TorrentFilesUiState.Loading
        torrentFilesJob = viewModelScope.launch {
            try {
                val engine = awaitEngine()
                val metadata = withContext(Dispatchers.IO) { engine.fetchTaskFiles(task.id) }
                // 没选过（selectedFiles 为空）就是全下，初始全选。
                val initial = task.selectedFiles?.toSet()
                    ?: metadata.files.map { it.index }.toSet()
                torrentFilesState = TorrentFilesUiState.Ready(task.id, metadata, initial)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                torrentFilesState = null
                batchMessage = "读取文件列表失败：${error.message?.take(80)?.ifBlank { null } ?: "请重试"}"
            }
        }
    }

    fun dismissTorrentFiles() {
        torrentFilesJob?.cancel()
        torrentFilesJob = null
        torrentFilesState = null
    }

    fun confirmTorrentFiles(taskId: String, files: List<UInt>) {
        torrentFilesState = null
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val engine = awaitEngine()
                engine.updateTorrentFiles(taskId, files)
            }
            result.onFailure { error ->
                withContext(Dispatchers.Main) {
                    batchMessage = "改选文件失败：${error.message?.take(80)?.ifBlank { null } ?: "请重试"}"
                }
            }
        }
    }

    /**
     * 磁力直接加入列表：不再先取文件列表（DHT 找元数据经常要等很久，
     * 界面上一直转“正在获取文件列表”），直接全下。
     * 文件选择只在 .torrent 文件（本地解析，很快）时保留。
     */
    fun startMagnetPicker(magnet: String, planned: Boolean = false) {
        magnetPickerJob?.cancel()
        magnetPickerJob = null
        magnetPickerState = null
        addMagnetDownload(magnet, null, planned)
    }

    fun dismissMagnetPicker() {
        magnetPickerJob?.cancel()
        magnetPickerJob = null
        magnetPickerState = null
    }

    /** 拉起前台服务并等引擎 attach（空闲自停/刚启动时 engine 为 null）。 */
    private suspend fun awaitEngine(): uniffi.mdm_android.DownloadEngine {
        EngineRegistry.engine?.let { return it }
        ensureServiceStarted()
        repeat(100) {
            delay(100L)
            EngineRegistry.engine?.let { return it }
        }
        error("下载引擎启动超时，请重试")
    }

    /** 文件选择对话框里点“开始下载”：带选中索引进下载。 */
    fun confirmMagnetDownload(magnet: String, files: List<UInt>, planned: Boolean = false) {
        magnetPickerState = null
        addMagnetDownload(magnet, files, planned)
    }

    /**
     * 从系统文件选择器 / 文件管理器打开 .torrent 文件：
     * 先把文件拷到应用私有目录（断点续传要按路径重读它，SAF 的 content:// 链接
     * 进程重启后就读不到了），再走文件选择流程。
     */
    fun addTorrentFile(uri: Uri, planned: Boolean = false) {
        viewModelScope.launch {
            val path = runCatching {
                withContext(Dispatchers.IO) { copyTorrentFile(uri) }
            }.getOrNull()
            if (path == null) {
                batchMessage = "读取 .torrent 文件失败"
                return@launch
            }
            startTorrentFilePicker(path, planned)
        }
    }

    private fun copyTorrentFile(uri: Uri): String {
        val ctx = getApplication<Application>()
        val name = runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "file.torrent"
        val stem = name.substringBeforeLast('.', name).takeIf { it.isNotBlank() } ?: "file"
        val safe = stem.filter { it.isLetterOrDigit() || it in "-_." }.takeIf { it.isNotBlank() } ?: "file"
        val dir = File(ctx.filesDir, TORRENT_FILES_DIR).apply { mkdirs() }
        var target = File(dir, "$safe.torrent")
        var n = 1
        while (target.exists()) {
            target = File(dir, "$safe-$n.torrent")
            n++
        }
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        } ?: error("无法打开文件")
        return target.absolutePath
    }

    /**
     * .torrent 文件选择：元数据就在文件里，直接解析，不用等 DHT 找 peer，
     * 选完文件马上就能弹列表。单文件直接跳过选择全下。
     * 注意：文件解析失败时不回退到“全下”（引擎一样读不出来），直接报错。
     */
    fun startTorrentFilePicker(path: String, planned: Boolean = false) {
        magnetPickerJob?.cancel()
        magnetPickerState = MagnetPickerUiState.Loading
        magnetPickerJob = viewModelScope.launch {
            try {
                // 引擎只活在前台服务里：无活动任务 15 秒空闲自停后 engine 被 detach，
                // 界面还开着时直接读就是 null。先拉起服务，等引擎 attach 再解析。
                val engine = awaitEngine()
                val metadata = withContext(Dispatchers.IO) {
                    engine.fetchTorrentFileMetadata(path)
                }
                if (metadata.files.size <= 1) {
                    magnetPickerState = null
                    addTorrentFileDownload(path, null, planned)
                } else {
                    magnetPickerState = MagnetPickerUiState.Ready(path, metadata, isTorrentFile = true, planned = planned)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                magnetPickerState = null
                batchMessage = "读取 .torrent 文件失败：${error.message?.take(80)?.ifBlank { null } ?: "文件无效"}"
            }
        }
    }

    /** 文件选择对话框里点“开始下载”：带选中索引进下载。 */
    fun confirmTorrentDownload(path: String, files: List<UInt>, planned: Boolean = false) {
        magnetPickerState = null
        addTorrentFileDownload(path, files, planned)
    }

    private fun addTorrentFileDownload(path: String, files: List<UInt>?, planned: Boolean = false) {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, DownloadForegroundService::class.java).apply {
            action = DownloadForegroundService.ACTION_ADD_TORRENT_FILE
            putExtra(DownloadForegroundService.EXTRA_URL, path)
            putExtra(DownloadForegroundService.EXTRA_PLANNED, planned)
            if (!files.isNullOrEmpty()) {
                putIntegerArrayListExtra(
                    DownloadForegroundService.EXTRA_TORRENT_FILES,
                    ArrayList(files.map { it.toInt() })
                )
            }
        }
        ContextCompat.startForegroundService(ctx, intent)
    }

    private fun addMagnetDownload(magnet: String, files: List<UInt>?, planned: Boolean = false) {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, DownloadForegroundService::class.java).apply {
            action = DownloadForegroundService.ACTION_ADD_MAGNET
            putExtra(DownloadForegroundService.EXTRA_URL, magnet.trim())
            putExtra(DownloadForegroundService.EXTRA_PLANNED, planned)
            if (!files.isNullOrEmpty()) {
                putIntegerArrayListExtra(
                    DownloadForegroundService.EXTRA_MAGNET_FILES,
                    ArrayList(files.map { it.toInt() })
                )
            }
        }
        ContextCompat.startForegroundService(ctx, intent)
    }
    var ytDlpUpdateStatus by mutableStateOf<String?>(null)
        private set
    var checkingYtDlpUpdate by mutableStateOf(false)
        private set

    fun updateThemeStyle(value: String) {
        val style = when (value) {
            "light" -> "light"
            else -> if (gradientThemeById(value) != null) value else "default"
        }
        themeStyle = style
        prefs.edit().putString("theme_style", style).apply()
    }

    /** 每任务默认连接数（1-32），新下载生效。上限 32 = 上游引擎 MAX_CONNECTIONS（IDM 也是 32）。 */
    var maxConnections by mutableStateOf(prefs.getInt("max_connections", 8))
        private set

    /** 同时运行的下载任务总数（1-8），默认 3。 */
    var maxConcurrentTasks by mutableIntStateOf(prefs.getInt("max_concurrent_tasks", 3).coerceIn(1, 8))
        private set

    /** 全局限速 bytes/s，0 = 不限速。 */
    var speedLimitBps by mutableLongStateOf(prefs.getLong("speed_limit_bps", 0L))
        private set

    /** 下载保存目录（只读展示）。 */
    var downloadDir by mutableStateOf(
        DownloadForegroundService.resolveDownloadDir(application).absolutePath
    )
        private set

    fun ensureServiceStarted() {
        val ctx = getApplication<Application>()
        ContextCompat.startForegroundService(
            ctx,
            Intent(ctx, DownloadForegroundService::class.java)
        )
    }

    private var ytDlpCheckGeneration = 0

    fun checkYtDlpUpdates() {
        val ctx = getApplication<Application>()
        checkingYtDlpUpdate = true
        // 兜底超时：服务侧若被系统停掉等原因没回广播，界面不能永远停在“正在检查”。
        val generation = ++ytDlpCheckGeneration
        viewModelScope.launch {
            delay(120_000L)
            if (generation == ytDlpCheckGeneration && checkingYtDlpUpdate) {
                checkingYtDlpUpdate = false
                ytDlpUpdateStatus = "yt-dlp 更新检查超时（120 秒无结果），请确认网络/代理后重试"
            }
        }
        ytDlpUpdateStatus = "正在使用 Stable 检查 yt-dlp 更新…"
        runCatching {
            val intent = Intent(ctx, DownloadForegroundService::class.java).apply {
                action = DownloadForegroundService.ACTION_UPDATE_YTDLP
            }
            ContextCompat.startForegroundService(ctx, intent)
        }.onFailure { error ->
            checkingYtDlpUpdate = false
            ytDlpUpdateStatus = "无法启动更新检查：${error.message ?: "未知错误"}"
        }
    }

    fun onYtDlpUpdateStatus(message: String) {
        ytDlpUpdateStatus = message
        checkingYtDlpUpdate = message.startsWith("正在") || message.contains("已在进行中")
    }

    fun updateMaxConnections(value: Int) {
        val v = value.coerceIn(1, 32)
        maxConnections = v
        prefs.edit().putInt("max_connections", v).apply()
        EngineRegistry.engine?.setDefaultConnections(v.toUInt())
    }

    fun updateMaxConcurrentTasks(value: Int) {
        val v = value.coerceIn(1, 8)
        maxConcurrentTasks = v
        prefs.edit().putInt("max_concurrent_tasks", v).apply()
        EngineRegistry.engine?.setMaxConcurrentTasks(v.toUInt())
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, DownloadForegroundService::class.java).apply {
            action = DownloadForegroundService.ACTION_UPDATE_CONCURRENCY
        }
        runCatching { ContextCompat.startForegroundService(ctx, intent) }
    }

    fun updateSpeedLimitBps(value: Long) {
        val v = value.coerceAtLeast(0L)
        speedLimitBps = v
        prefs.edit().putLong("speed_limit_bps", v).apply()
        EngineRegistry.engine?.setSpeedLimitBps(v.toULong())
    }

    /** 全局上传限速 bytes/s，0 = 不限速（只对磁力做种上传生效）。 */
    var uploadLimitBps by mutableLongStateOf(prefs.getLong("upload_limit_bps", 0L))
        private set

    fun updateUploadLimitBps(value: Long) {
        val v = value.coerceAtLeast(0L)
        uploadLimitBps = v
        prefs.edit().putLong("upload_limit_bps", v).apply()
        EngineRegistry.engine?.setUploadLimitBps(v.toULong())
    }

    /** m3u8 出错自动重试（对标 1DM 的重试设置）。 */
    var retryEnabled by mutableStateOf(prefs.getBoolean("retry_enabled", true))
        private set
    var retryMaxAttempts by mutableIntStateOf(prefs.getInt("retry_max_attempts", 999999))
        private set
    var retryDelaySecs by mutableIntStateOf(prefs.getInt("retry_delay_secs", 5))
        private set
    var retryAlways by mutableStateOf(prefs.getBoolean("retry_always", false))
        private set

    private fun applyRetrySettings() {
        EngineRegistry.engine?.setRetrySettings(
            retryEnabled,
            retryMaxAttempts.toUInt(),
            retryDelaySecs.toULong(),
            retryAlways
        )
    }

    fun updateRetryEnabled(value: Boolean) {
        retryEnabled = value
        prefs.edit().putBoolean("retry_enabled", value).apply()
        applyRetrySettings()
    }

    fun updateRetryMaxAttempts(value: Int) {
        val v = value.coerceAtLeast(0)
        retryMaxAttempts = v
        prefs.edit().putInt("retry_max_attempts", v).apply()
        applyRetrySettings()
    }

    fun updateRetryDelaySecs(value: Int) {
        val v = value.coerceAtLeast(0)
        retryDelaySecs = v
        prefs.edit().putInt("retry_delay_secs", v).apply()
        applyRetrySettings()
    }

    fun updateRetryAlways(value: Boolean) {
        retryAlways = value
        prefs.edit().putBoolean("retry_always", value).apply()
        applyRetrySettings()
    }

    /** m3u8 去广告：同一列表拉两次，不一样的分片就是动态插入的广告，跳过不下。 */
    var removeAds by mutableStateOf(prefs.getBoolean("remove_ads", false))
        private set

    fun updateRemoveAds(value: Boolean) {
        removeAds = value
        prefs.edit().putBoolean("remove_ads", value).apply()
        EngineRegistry.engine?.setRemoveAds(value)
    }

    /** m3u8 同时下载的分片数（4-16），默认 8，新下载生效。 */
    var hlsParallelSegments by mutableIntStateOf(prefs.getInt("hls_parallel_segments", 8))
        private set

    fun updateHlsParallelSegments(value: Int) {
        val v = value.coerceIn(4, 16)
        hlsParallelSegments = v
        prefs.edit().putInt("hls_parallel_segments", v).apply()
        EngineRegistry.engine?.setHlsParallelSegments(v.toUInt())
    }

    /** 下载位置选择：public = 手机存储 Download/MDM，private = 应用私有目录。 */
    var downloadLocation by mutableStateOf(prefs.getString("download_location", "public") ?: "public")
        private set

    fun updateDownloadLocation(value: String) {
        val v = if (value == "private") "private" else "public"
        downloadLocation = v
        prefs.edit().putString("download_location", v).apply()
        downloadDir = DownloadForegroundService.resolveDownloadDir(getApplication()).absolutePath
    }

    /**
     * pickMagnetFiles=true 时，单条磁力先弹文件选择（多文件才弹，单文件直接下）；
     * 多行粘贴和重新下载传 false，不弹选择框。
     * magnetFiles 不为空时按它下（重新下载带上原来选的文件，不弹框也不变全下）。
     */
    fun addLink(
        rawInput: String,
        filename: String? = null,
        targetHeight: Int? = null,
        audioCeiling: Int? = null,
        pickMagnetFiles: Boolean = true,
        magnetFiles: List<UInt>? = null,
        referer: String? = null,
        planned: Boolean = false
    ) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return
        if (trimmed.startsWith("magnet:?")) {
            if (pickMagnetFiles) startMagnetPicker(trimmed, planned)
            else addMagnetDownload(trimmed, magnetFiles, planned)
            return
        }
        if (isYouTubePageLink(trimmed)) {
            if (!YoutubeRuntime.youtubeEnabled) {
                youtubeResolveState = YoutubeResolveUiState.Failed("此版本不支持该链接类型。")
                return
            }
            if (audioCeiling != null && !isYouTubePlaylistLink(trimmed)) {
                youtubeRequestedName = filename?.trim()?.takeIf { it.isNotBlank() }
                val spec = YoutubeMediaResolver.directSpec(
                    url = trimmed,
                    requestedName = youtubeRequestedName,
                    targetHeight = targetHeight,
                    audioCeiling = audioCeiling,
                    ffmpegEnabled = YoutubeRuntime.ffmpegEnabled
                )
                addYoutubeDownloads(listOf(spec), planned)
            } else {
                resolveYoutubeLink(trimmed, filename, targetHeight, audioCeiling, planned)
            }
            return
        }
        val ctx = getApplication<Application>()
        val action = when {
            trimmed.substringBefore("?").endsWith(".m3u8", ignoreCase = true) ->
                DownloadForegroundService.ACTION_ADD_HLS
            else -> DownloadForegroundService.ACTION_ADD_HTTP
        }
        val intent = Intent(ctx, DownloadForegroundService::class.java).apply {
            this.action = action
            putExtra(DownloadForegroundService.EXTRA_URL, trimmed)
            putExtra(DownloadForegroundService.EXTRA_PLANNED, planned)
            if (!filename.isNullOrBlank()) {
                putExtra(DownloadForegroundService.EXTRA_FILENAME, filename.trim())
            }
            // 浏览器抓到的链接把所在页面地址当 Referer 传下去：有些站对不带
            // Referer 的请求直接回 403（按过期报）。没有就不传。
            if (!referer.isNullOrBlank()) {
                putExtra(DownloadForegroundService.EXTRA_REFERER, referer.trim())
            }
        }
        ContextCompat.startForegroundService(ctx, intent)
    }

    /** 多行粘贴的添加结果。 */
    data class AddLinksResult(val added: Int, val skippedYoutube: Int, val skippedSeries: Int)

    /** 批量/剧集添加完成或失败后的一次性提示，由界面消费后清空。 */
    var batchMessage by mutableStateOf<String?>(null)
        private set

    fun consumeBatchMessage() {
        batchMessage = null
    }

    /**
     * 多行粘贴：按行切分，一行一个任务。
     * 只有一行时行为与 addLink 相同（文件名透传）；多行时文件名忽略，每行按链接取名。
     * YouTube 链接和剧集页地址跳过不加（请逐条添加，剧集页请单独粘贴）。
     */
    fun addLinks(
        rawText: String,
        filename: String? = null,
        referer: String? = null,
        planned: Boolean = false
    ): AddLinksResult {
        val lines = rawText.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (lines.isEmpty()) return AddLinksResult(0, 0, 0)
        var added = 0
        var skippedYoutube = 0
        var skippedSeries = 0
        for (line in lines) {
            when {
                isYouTubePageLink(line) -> skippedYoutube++
                isPpnixSeriesPage(line) -> skippedSeries++
                else -> {
                    // 单行粘贴才弹磁力文件选择；多行粘贴直接全下，不逐个弹框。
                    // 单条磁力走选择框时任务还没建（等用户勾选才建），不计入 added，
                    // 否则“已添加 1 个任务”的提示会在用户取消选择后撒谎。
                    val isSingleMagnetPicker = lines.size == 1 && line.startsWith("magnet:?")
                    addLink(line, filename = if (lines.size == 1) filename else null, pickMagnetFiles = lines.size == 1, referer = if (lines.size == 1) referer else null, planned = planned)
                    if (!isSingleMagnetPicker) added++
                }
            }
        }
        return AddLinksResult(added, skippedYoutube, skippedSeries)
    }

    /** ppnix 剧集页：抓页面，读剧集编号，拼出各集地址后批量添加。 */
    fun resolveSeriesPage(url: String, planned: Boolean = false) {
        val pageUrl = url.trim()
        viewModelScope.launch {
            val episodes = runCatching {
                withContext(Dispatchers.IO) {
                    parsePpnixSeries(pageUrl, fetchText(pageUrl))
                }
            }
            when {
                episodes.isFailure -> {
                    val reason = episodes.exceptionOrNull()?.message?.take(80)?.ifBlank { null }
                    batchMessage = "读取剧集页失败：${reason ?: "网络错误"}"
                }
                episodes.getOrNull().isNullOrEmpty() -> {
                    batchMessage = "这个页面里没有找到剧集，请确认链接"
                }
                else -> {
                    val result = addLinks(episodes.getOrNull()!!.joinToString("\n"), planned = planned)
                    batchMessage = "已添加 ${result.added} 集"
                }
            }
        }
    }

    private fun fetchText(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 15000
        connection.setRequestProperty(
            "User-Agent",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"
        )
        connection.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    /** 从 ppnix 剧集页 HTML 里读出剧集编号，拼成各集 m3u8 地址。 */
    private fun parsePpnixSeries(pageUrl: String, html: String): List<String> {
        val id = Regex("""infoid\s*=\s*(\d+)""").find(html)?.groupValues?.getOrNull(1)
            ?: return emptyList()
        val listBody = Regex("""m3u8\s*=\s*\[([^\]]*)\]""").find(html)?.groupValues?.getOrNull(1)
            ?: return emptyList()
        val episodes = Regex("""'([^']+)'""").findAll(listBody).map { it.groupValues[1] }.toList()
        if (episodes.isEmpty()) return emptyList()
        val host = runCatching { Uri.parse(pageUrl).host }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: "www.ppnix.com"
        return episodes.map { ep -> "https://$host/info/m3u8/$id/$ep.m3u8" }
    }

    fun resolveYoutubeLink(
        url: String,
        filename: String? = null,
        targetHeight: Int? = null,
        audioCeiling: Int? = null,
        planned: Boolean = false
    ) {
        if (!YoutubeRuntime.youtubeEnabled) {
            youtubeResolveState = YoutubeResolveUiState.Failed("此版本不支持该链接类型。")
            return
        }
        youtubeResolveJob?.cancel()
        youtubePlanned = planned
        youtubeRequestedName = filename?.trim()?.takeIf { it.isNotBlank() }
        youtubeResolveState = YoutubeResolveUiState.Loading
        youtubeResolveJob = viewModelScope.launch {
            try {
                val result = YoutubeMediaResolver.resolve(getApplication(), url.trim())
                youtubeResolveState = YoutubeResolveUiState.Ready(result, targetHeight, audioCeiling)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                youtubeResolveState = YoutubeResolveUiState.Failed(
                    error.message?.take(220)?.ifBlank { null } ?: "YouTube 信息解析失败"
                )
            }
        }
    }

    fun dismissYoutubePicker() {
        youtubeResolveJob?.cancel()
        youtubeResolveJob = null
        youtubeRequestedName = null
        youtubePlanned = false
        youtubeResolveState = YoutubeResolveUiState.Idle
    }

    fun addYoutubeDownloads(specs: List<YoutubeDownloadSpec>, planned: Boolean? = null) {
        if (specs.isEmpty()) return
        val effectivePlanned = planned ?: youtubePlanned
        val ctx = getApplication<Application>()
        val names = ArrayList(specs.mapIndexed { index, spec ->
            if (specs.size == 1 && index == 0) youtubeRequestedName ?: spec.title else spec.title
        })
        val intent = Intent(ctx, DownloadForegroundService::class.java).apply {
            action = DownloadForegroundService.ACTION_ADD_YOUTUBE_BATCH
            putStringArrayListExtra(DownloadForegroundService.EXTRA_YOUTUBE_URLS, ArrayList(specs.map { it.url }))
            putStringArrayListExtra(DownloadForegroundService.EXTRA_YOUTUBE_NAMES, names)
            putStringArrayListExtra(DownloadForegroundService.EXTRA_YOUTUBE_FORMATS, ArrayList(specs.map { it.formatSelector }))
            putStringArrayListExtra(DownloadForegroundService.EXTRA_YOUTUBE_SUBTITLES, ArrayList(specs.map { it.subtitleLanguage.orEmpty() }))
            putStringArrayListExtra(DownloadForegroundService.EXTRA_YOUTUBE_AUDIO_ONLY, ArrayList(specs.map { it.audioOnly.toString() }))
            putExtra(DownloadForegroundService.EXTRA_PLANNED, effectivePlanned)
        }
        ContextCompat.startForegroundService(ctx, intent)
        dismissYoutubePicker()
    }

    fun redownload(task: DownloadTask) {
        if (task.kind == DownloadKind.YOUTUBE) {
            val ctx = getApplication<Application>()
            val intent = Intent(ctx, DownloadForegroundService::class.java).apply {
                action = DownloadForegroundService.ACTION_REDOWNLOAD_YOUTUBE
                putExtra(DownloadForegroundService.EXTRA_TASK_ID, task.id)
            }
            ContextCompat.startForegroundService(ctx, intent)
        } else {
            // 重新下载不弹文件选择，带上原来选的文件（没选过就是全下）。
            addLink(task.sourceUrl, task.title, pickMagnetFiles = false, magnetFiles = task.selectedFiles)
        }
    }

    fun retryOptions(task: DownloadTask) {
        if (task.kind == DownloadKind.YOUTUBE) {
            resolveYoutubeLink(task.sourceUrl)
        } else {
            redownload(task)
        }
    }

    /** 彻底退出：停掉下载服务、去掉通知栏，界面随后关闭。 */
    fun exit() {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, DownloadForegroundService::class.java).apply {
            action = DownloadForegroundService.ACTION_EXIT
        }
        ctx.stopService(intent)
    }

    fun pause(id: String) {
        if (tasks.value.firstOrNull { it.id == id }?.kind == DownloadKind.YOUTUBE) {
            sendYoutubeTaskAction(DownloadForegroundService.ACTION_PAUSE_YOUTUBE, id)
        } else {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { EngineRegistry.engine?.pauseTask(id) }
            }
        }
    }

    /** 队列页“开始队列”：放行全部计划任务，之后按并发上限依次启动。 */
    fun startPlannedQueue() {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, DownloadForegroundService::class.java).apply {
            action = DownloadForegroundService.ACTION_START_PLANNED_QUEUE
        }
        ContextCompat.startForegroundService(ctx, intent)
    }

    fun resume(id: String) {
        // 排队中的任务点“继续” = 只放行这一个计划任务（普通排队任务放行也无害，
        // 它本来就在等并发位）。引擎 resumeTask 对 Queued 是报错的，不能走那条。
        if (tasks.value.firstOrNull { it.id == id }?.state == DownloadState.QUEUED) {
            val ctx = getApplication<Application>()
            val intent = Intent(ctx, DownloadForegroundService::class.java).apply {
                action = DownloadForegroundService.ACTION_START_PLANNED_TASK
                putExtra(DownloadForegroundService.EXTRA_TASK_ID, id)
            }
            ContextCompat.startForegroundService(ctx, intent)
            return
        }
        if (tasks.value.firstOrNull { it.id == id }?.kind == DownloadKind.YOUTUBE) {
            sendYoutubeTaskAction(DownloadForegroundService.ACTION_RESUME_YOUTUBE, id)
        } else {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { EngineRegistry.engine?.resumeTask(id) }
            }
        }
    }

    fun remove(id: String, deleteFiles: Boolean) {
        val task = tasks.value.firstOrNull { it.id == id }
        if (task?.savePath?.startsWith("content://") == true) {
            if (deleteFiles) {
                runCatching { getApplication<Application>().contentResolver.delete(Uri.parse(task.savePath), null, null) }
            }
            val ctx = getApplication<Application>()
            val intent = Intent(ctx, DownloadForegroundService::class.java).apply {
                action = DownloadForegroundService.ACTION_REMOVE_EXTERNAL_TASK
                putExtra(DownloadForegroundService.EXTRA_TASK_ID, id)
            }
            ContextCompat.startForegroundService(ctx, intent)
            return
        }
        if (task?.kind == DownloadKind.YOUTUBE) {
            val ctx = getApplication<Application>()
            val intent = Intent(ctx, DownloadForegroundService::class.java).apply {
                action = DownloadForegroundService.ACTION_REMOVE_YOUTUBE
                putExtra(DownloadForegroundService.EXTRA_TASK_ID, id)
                putExtra(DownloadForegroundService.EXTRA_DELETE_FILES, deleteFiles)
            }
            ContextCompat.startForegroundService(ctx, intent)
        } else {
            // ANR 修复：removeTask 是同步调 Rust 引擎（block_on 等 session 删完），
            // 在主线程上跑会卡死界面；挪到 IO 线程，删完引擎推 tasks 流刷新列表。
            viewModelScope.launch(Dispatchers.IO) {
                // 删除失败要告诉用户，不再悄悄没反应（磁力任务正在下载时删，引擎里会话移除会失败）。
                val result = runCatching { EngineRegistry.engine?.removeTask(id, deleteFiles) }
                result.onFailure { error ->
                    if (error.message?.contains("not found", ignoreCase = true) == true) {
                        // 引擎里已经没有这个任务，界面上的是旧快照复活的幽灵记录：
                        // 走外部任务移除路径清掉注册表并落盘，不再报删除失败。
                        val ctx = getApplication<Application>()
                        val intent = Intent(ctx, DownloadForegroundService::class.java).apply {
                            action = DownloadForegroundService.ACTION_REMOVE_EXTERNAL_TASK
                            putExtra(DownloadForegroundService.EXTRA_TASK_ID, id)
                        }
                        ContextCompat.startForegroundService(ctx, intent)
                    } else {
                        withContext(Dispatchers.Main) {
                            batchMessage = "删除失败：${error.message?.take(80)?.ifBlank { null } ?: "请重试"}"
                        }
                    }
                }
                // 只有引擎删成功了，才清掉前面拷到应用私有目录的那份种子文件副本
                // （mdm 自己拷的副本，不是用户的文件；只清 torrent-files 目录下的）。
                // 删失败时留着：任务还在列表里，重试删除还需要它解析 info-hash。
                if (result.isSuccess && task?.kind == DownloadKind.TORRENT_FILE) {
                    val path = task.sourceUrl
                    val dir = File(getApplication<Application>().filesDir, TORRENT_FILES_DIR)
                    if (path.startsWith(dir.absolutePath + File.separator)) {
                        runCatching { File(path).delete() }
                    }
                }
            }
        }
    }

    private fun sendYoutubeTaskAction(action: String, id: String) {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, DownloadForegroundService::class.java).apply {
            this.action = action
            putExtra(DownloadForegroundService.EXTRA_TASK_ID, id)
        }
        ContextCompat.startForegroundService(ctx, intent)
    }

    fun updateTaskUrl(id: String, newUrl: String): Result<Unit> = runCatching {
        val engine = EngineRegistry.engine ?: error("下载引擎尚未启动")
        engine.updateTaskSourceUrl(id, newUrl.trim())
    }

    fun rename(id: String, newTitle: String): Result<Unit> = runCatching {
        require(newTitle.isNotBlank()) { "文件名不能为空" }
        val task = tasks.value.firstOrNull { it.id == id } ?: error("找不到下载任务")
        if (task.savePath.startsWith("content://")) {
            val extension = task.title.substringAfterLast('.', "")
                .takeIf { it.isNotBlank() && task.title.lastIndexOf('.') > 0 }
            val enteredName = newTitle.trim()
            val preservedName = if (extension == null) enteredName
            else "${enteredName.substringBeforeLast('.', enteredName)}.$extension"
            val renamed = DocumentsContract.renameDocument(
                getApplication<Application>().contentResolver,
                Uri.parse(task.savePath),
                preservedName
            ) ?: error("系统文件管理器无法重命名此文件")
            updateTaskLocation(id, renamed.toString(), preservedName)
            return@runCatching
        }
        if (task.kind == DownloadKind.YOUTUBE) {
            val source = File(task.savePath)
            require(source.isFile) { "找不到下载文件，无法重命名" }
            val extension = source.extension.takeIf { it.isNotBlank() }
            val enteredName = newTitle.trim()
            val baseName = if (extension == null) enteredName else enteredName.substringBeforeLast('.', enteredName)
            val destination = File(source.parentFile, buildString {
                append(baseName)
                if (extension != null) append(".$extension")
            })
            require(source.absolutePath == destination.absolutePath || !destination.exists()) { "同名文件已存在，请换一个名称" }
            if (source.absolutePath != destination.absolutePath) {
                check(source.renameTo(destination)) { "重命名失败" }
            }
            val cleanBase = destination.nameWithoutExtension
            getApplication<Application>()
                .getSharedPreferences("youtube_download_options", Context.MODE_PRIVATE)
                .edit()
                .putString("$id.name", cleanBase)
                .putString("$id.prefix", cleanBase)
                .apply()
            updateTaskLocation(id, destination.absolutePath, destination.name)
            return@runCatching
        }
        val engine = EngineRegistry.engine ?: error("下载引擎尚未启动")
        engine.renameTask(id, newTitle.trim())
    }

    fun updateTaskLocation(id: String, path: String, title: String) {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, DownloadForegroundService::class.java).apply {
            action = DownloadForegroundService.ACTION_UPDATE_TASK_LOCATION
            putExtra(DownloadForegroundService.EXTRA_TASK_ID, id)
            putExtra(DownloadForegroundService.EXTRA_TASK_PATH, path)
            putExtra(DownloadForegroundService.EXTRA_FILENAME, title)
        }
        ContextCompat.startForegroundService(ctx, intent)
    }

    fun clearFinished() {
        tasks.value
            .filter { it.state == DownloadState.COMPLETED || it.state == DownloadState.FAILED }
            .forEach { remove(it.id, false) }
    }
}
