package com.mdm.android.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mdm.android.service.YoutubeDownloadSpec
import com.mdm.android.service.YoutubeMediaFormat
import com.mdm.android.service.YoutubeMediaResolver
import com.mdm.android.service.YoutubeResolveResult
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 单视频 Hazel 样式下载面板：底部弹出，音视频分标签，按分辨率分组精确选格式，
 * 每行显示封装、编码、大小和格式号，支持格式筛选与排序。
 * 播放列表不走这里，仍用 YoutubePickerDialog（勾选条目 + 统一清晰度）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HazelYoutubePickerSheet(
    result: YoutubeResolveResult,
    ffmpegEnabled: Boolean,
    downloadDir: String,
    initialTargetHeight: Int? = null,
    onDismiss: () -> Unit,
    onDownload: (List<YoutubeDownloadSpec>) -> Unit
) {
    val entry = result.entries.firstOrNull() ?: return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val videoFormats = remember(entry) { entry.formats.filter(::isVideoFormat) }
    val audioFormats = remember(entry) { entry.formats.filter(::isAudioFormat) }
    val heights = remember(videoFormats) {
        videoFormats.mapNotNull { it.height }.distinct().sortedDescending()
    }
    val preselectedVideo = remember(entry, initialTargetHeight, ffmpegEnabled) {
        initialTargetHeight?.let { target ->
            videoFormats
                .filter { (it.height ?: 0) in 1..target && (ffmpegEnabled || hasAudioFormat(it)) }
                .maxWithOrNull(
                    compareBy<YoutubeMediaFormat> { it.height ?: 0 }
                        .thenBy { it.estimatedSize ?: -1L }
                )
        }
    }

    var tab by remember { mutableIntStateOf(0) } // 0 视频，1 音频
    var groupHeight by remember(entry, preselectedVideo) {
        mutableIntStateOf(preselectedVideo?.height?.takeIf { it in heights } ?: -1)
    } // -1 = 全部
    var filter by remember { mutableIntStateOf(0) } // 0 全部，1 推荐，2 最小格式，3 通用
    var sort by remember { mutableIntStateOf(0) } // 0 画质，1 文件大小，2 封装格式
    var selectedVideo by remember(entry) { mutableStateOf(preselectedVideo) }
    var selectedAudio by remember(entry) { mutableStateOf<YoutubeMediaFormat?>(null) }
    var selectedSubtitle by remember { mutableIntStateOf(0) }

    val subtitleOptions: List<ChoiceOption<String?>> = remember(entry) {
        val languages = entry.allSubtitleLanguages.distinct()
            .sortedWith(
                compareBy<String> { !it.startsWith("zh", ignoreCase = true) }
                    .thenBy { !it.startsWith("en", ignoreCase = true) }
                    .thenBy { it }
            )
        listOf(
            ChoiceOption<String?>("自动选择（中文优先）", null),
            ChoiceOption<String?>("不下载字幕", "")
        ) + languages.map { ChoiceOption(it, it) }
    }
    val filterOptions = remember {
        listOf(
            ChoiceOption("全部", 0),
            ChoiceOption("推荐", 1),
            ChoiceOption("最小格式", 2),
            ChoiceOption("通用", 3)
        )
    }
    val sortOptions = remember {
        listOf(
            ChoiceOption("画质", 0),
            ChoiceOption("文件大小", 1),
            ChoiceOption("封装格式", 2)
        )
    }

    val displayedVideo = remember(videoFormats, groupHeight, filter, sort) {
        val grouped = if (groupHeight < 0) videoFormats
        else videoFormats.filter { it.height == groupHeight }
        applySort(applyFilter(grouped, isAudioTab = false, filter), sort)
    }
    val displayedAudio = remember(audioFormats, filter, sort) {
        applySort(applyFilter(audioFormats, isAudioTab = true, filter), sort)
    }

    val selectedSummary = when {
        tab == 0 && selectedVideo != null -> formatSummary(selectedVideo!!)
        tab == 1 && selectedAudio != null -> formatSummary(selectedAudio!!)
        else -> "请选择格式"
    }
    val canStart = (tab == 0 && selectedVideo != null) || (tab == 1 && selectedAudio != null)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                YoutubeThumbnail(
                    url = entry.thumbnail,
                    modifier = Modifier
                        .size(width = 96.dp, height = 54.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    entry.durationSeconds?.let { seconds ->
                        Text(
                            text = "时长 ${formatDuration(seconds)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("视频") })
                Tab(
                    selected = tab == 1,
                    enabled = audioFormats.isNotEmpty(),
                    onClick = { tab = 1 },
                    text = { Text("音频") }
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("视频质量", style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = selectedSummary,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("保存目录", style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = downloadDir,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
            ChoiceDropdown(
                title = "格式筛选",
                options = filterOptions,
                selectedIndex = filter,
                onSelectedIndexChange = { filter = filterOptions[it].value }
            )
            ChoiceDropdown(
                title = "排序方式",
                options = sortOptions,
                selectedIndex = sort,
                onSelectedIndexChange = { sort = sortOptions[it].value }
            )
            if (tab == 0) {
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = groupHeight < 0,
                        onClick = { groupHeight = -1 },
                        label = { Text("全部 (${videoFormats.size})") }
                    )
                    heights.forEach { height ->
                        val count = videoFormats.count { it.height == height }
                        FilterChip(
                            selected = groupHeight == height,
                            onClick = { groupHeight = height },
                            label = { Text("${height}P ($count)") }
                        )
                    }
                }
            }
            if (!ffmpegEnabled && tab == 0) {
                Text(
                    text = "Full 版可合并分离的视频和音频流；Lite 版只能选自带音频的格式。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            LazyColumn(modifier = Modifier.weight(1f)) {
                if (tab == 0) {
                    items(displayedVideo, key = { it.formatId }) { format ->
                        val enabled = ffmpegEnabled || hasAudioFormat(format)
                        HazelFormatRow(
                            format = format,
                            selected = selectedVideo?.formatId == format.formatId,
                            enabled = enabled,
                            onClick = { selectedVideo = format }
                        )
                    }
                } else {
                    items(displayedAudio, key = { it.formatId }) { format ->
                        HazelFormatRow(
                            format = format,
                            selected = selectedAudio?.formatId == format.formatId,
                            enabled = true,
                            onClick = { selectedAudio = format }
                        )
                    }
                }
            }
            if (tab == 0) {
                ChoiceDropdown(
                    title = "字幕",
                    options = subtitleOptions,
                    selectedIndex = selectedSubtitle,
                    onSelectedIndexChange = { selectedSubtitle = it }
                )
            } else {
                Text(
                    text = "仅下载音频并转换为 m4a；不会下载字幕。",
                    style = MaterialTheme.typography.labelSmall
                )
            }
            Spacer(Modifier.height(8.dp))
            Button(
                enabled = canStart,
                onClick = {
                    val spec = YoutubeMediaResolver.exactSpec(
                        entry = entry,
                        videoFormat = if (tab == 0) selectedVideo else null,
                        audioFormat = if (tab == 1) selectedAudio else null,
                        subtitleLanguageOverride = subtitleOptions[selectedSubtitle].value
                    )
                    if (spec != null) onDownload(listOf(spec))
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("开始下载") }
        }
    }
}

@Composable
private fun HazelFormatRow(
    format: YoutubeMediaFormat,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick, enabled = enabled)
        Box(
            modifier = Modifier
                .background(
                    MaterialTheme.colorScheme.primaryContainer,
                    RoundedCornerShape(4.dp)
                )
                .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
            Text(
                text = format.ext?.uppercase() ?: "?",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = formatLine(format),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = formatDetail(format),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = format.estimatedSize?.let { formatSize(it) } ?: "大小未知",
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1
        )
    }
}

/** 缩略图：不引入图片库，直接用 HttpURLConnection 拉取解码。 */
@Composable
private fun YoutubeThumbnail(url: String?, modifier: Modifier) {
    var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        if (url.isNullOrBlank()) return@LaunchedEffect
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                val connection = URL(url).openConnection().apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                }
                connection.getInputStream().use { stream ->
                    BitmapFactory.decodeStream(stream)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }
    val loaded = bitmap
    if (loaded != null) {
        Image(
            bitmap = loaded,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
    } else {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun isVideoFormat(format: YoutubeMediaFormat): Boolean =
    !format.vcodec.isNullOrBlank() && !format.vcodec.equals("none", true)

private fun isAudioFormat(format: YoutubeMediaFormat): Boolean =
    !format.acodec.isNullOrBlank() && !format.acodec.equals("none", true) && !isVideoFormat(format)

private fun hasAudioFormat(format: YoutubeMediaFormat): Boolean =
    !format.acodec.isNullOrBlank() && !format.acodec.equals("none", true)

private fun codecShort(codec: String?): String =
    codec?.substringBefore(".")?.uppercase()?.takeIf { it.isNotBlank() && it != "NONE" } ?: "—"

/** 本文件私有的大小格式化：MainScreen 里已有同签名的私有版本，复用包内可见的会冲突。 */
private fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> String.format("%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatLine(format: YoutubeMediaFormat): String {
    val parts = mutableListOf<String>()
    format.height?.let { parts += "${it}P" }
    format.abr?.let { parts += "${it.toInt()} kbps" }
    parts += codecShort(format.vcodec ?: format.acodec)
    format.formatNote?.takeIf { it.isNotBlank() }?.let { parts += it }
    return parts.joinToString(" · ")
}

private fun formatDetail(format: YoutubeMediaFormat): String = buildString {
    append("格式 ${format.formatId}")
    if (format.width != null && format.height != null) {
        append(" · ${format.width}×${format.height}")
    }
}

private fun formatSummary(format: YoutubeMediaFormat): String {
    val parts = mutableListOf<String>()
    format.height?.let { parts += "${it}P" }
    format.abr?.let { parts += "${it.toInt()} kbps" }
    format.ext?.uppercase()?.takeIf { it.isNotBlank() }?.let { parts += it }
    parts += codecShort(format.vcodec ?: format.acodec)
    format.estimatedSize?.let { parts += formatSize(it) }
    return parts.joinToString(" · ")
}

private fun formatDuration(seconds: Double): String {
    val total = seconds.toInt().coerceAtLeast(0)
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val secs = total % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, secs)
    else "%d:%02d".format(minutes, secs)
}

/**
 * 格式筛选：推荐 = 常见封装 + 主流编码 + 有大小；最小格式 = 每档分辨率/码率只留最小的；
 * 通用 = 到处都能播的组合（视频 MP4 + AVC1，音频 M4A）。
 */
private fun applyFilter(
    formats: List<YoutubeMediaFormat>,
    isAudioTab: Boolean,
    filter: Int
): List<YoutubeMediaFormat> = when (filter) {
    1 -> formats.filter { format ->
        if (isAudioTab) {
            (format.ext == "m4a" || format.ext == "webm") && format.estimatedSize != null
        } else {
            (format.ext == "mp4" || format.ext == "webm") &&
                (format.vcodec?.startsWith("avc1") == true ||
                    format.vcodec?.startsWith("vp9") == true ||
                    format.vcodec?.startsWith("av01") == true) &&
                format.estimatedSize != null
        }
    }
    2 -> if (isAudioTab) {
        formats.groupBy { it.abr?.toInt() ?: 0 }
            .values.mapNotNull { group -> group.minByOrNull { it.estimatedSize ?: Long.MAX_VALUE } }
    } else {
        formats.groupBy { it.height ?: 0 }
            .values.mapNotNull { group -> group.minByOrNull { it.estimatedSize ?: Long.MAX_VALUE } }
    }
    3 -> formats.filter { format ->
        if (isAudioTab) format.ext == "m4a"
        else format.ext == "mp4" && format.vcodec?.startsWith("avc1") == true
    }
    else -> formats
}

private fun applySort(formats: List<YoutubeMediaFormat>, sort: Int): List<YoutubeMediaFormat> =
    when (sort) {
        1 -> formats.sortedWith(compareByDescending { it.estimatedSize ?: -1L })
        2 -> formats.sortedWith(
            compareBy<YoutubeMediaFormat> { it.ext ?: "" }
                .thenByDescending { it.height ?: 0 }
                .thenByDescending { it.abr ?: 0.0 }
        )
        else -> formats.sortedWith(
            compareByDescending<YoutubeMediaFormat> { it.height ?: 0 }
                .thenByDescending { it.abr ?: 0.0 }
                .thenByDescending { it.estimatedSize ?: -1L }
        )
    }
