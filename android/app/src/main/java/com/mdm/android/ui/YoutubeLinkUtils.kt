package com.mdm.android.ui

import android.net.Uri

fun isYouTubePageLink(input: String): Boolean {
    val value = input.trim()
    if (value.isEmpty()) return false
    val withScheme = if (value.contains("://")) value else "https://$value"
    val host = runCatching { Uri.parse(withScheme).host?.lowercase() }.getOrNull() ?: return false
    return host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com")
}

/**
 * 从 YouTube 视频页网址提取视频 id：watch?v=、youtu.be/<id>、shorts/<id>、live/<id>。
 * 首页/搜索/频道/播放列表页返回 null。浏览器据此决定是否显示“下载视频”按钮。
 */
fun youtubeVideoId(input: String): String? {
    val value = input.trim()
    if (value.isEmpty()) return null
    val withScheme = if (value.contains("://")) value else "https://$value"
    val uri = runCatching { Uri.parse(withScheme) }.getOrNull() ?: return null
    val host = uri.host?.lowercase() ?: return null
    val segments = uri.pathSegments.orEmpty().filter { it.isNotBlank() }
    val id = when {
        host == "youtu.be" -> segments.firstOrNull()
        host == "youtube.com" || host.endsWith(".youtube.com") -> when (segments.firstOrNull()) {
            "watch" -> uri.getQueryParameter("v")
            "shorts", "live" -> segments.getOrNull(1)
            else -> null
        }
        else -> null
    }?.trim()
    // 视频 id 只含字母/数字/-/_；不合规的一律当不是视频页，宁可不显示按钮。
    return id?.takeIf { it.length >= 6 && it.all { c -> c.isLetterOrDigit() || c == '-' || c == '_' } }
}

/**
 * 规范化成单视频网址再交 yt-dlp 解析：去掉 list/index 等参数，
 * 免得在播放列表里点开的视频被当成整个列表解析；shorts 也统一成 watch。
 */
fun canonicalYouTubeVideoUrl(input: String): String? =
    youtubeVideoId(input)?.let { "https://www.youtube.com/watch?v=$it" }

fun isYouTubePlaylistLink(input: String): Boolean {
    val value = input.trim()
    if (value.isEmpty()) return false
    val withScheme = if (value.contains("://")) value else "https://$value"
    val uri = runCatching { Uri.parse(withScheme) }.getOrNull() ?: return false
    return uri.path.orEmpty().contains("/playlist", ignoreCase = true) ||
        !uri.getQueryParameter("list").isNullOrBlank()
}

/** ppnix 剧集页（如 /cn/tv/1304.html）：页面里带剧集编号，可直接拼出各集地址。 */
fun isPpnixSeriesPage(input: String): Boolean {
    val value = input.trim()
    if (value.isEmpty()) return false
    val withScheme = if (value.contains("://")) value else "https://$value"
    val uri = runCatching { Uri.parse(withScheme) }.getOrNull() ?: return false
    val host = uri.host?.lowercase() ?: return false
    if (host != "ppnix.com" && !host.endsWith(".ppnix.com")) return false
    return uri.path.orEmpty().contains("/tv/", ignoreCase = true)
}
