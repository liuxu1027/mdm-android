package com.mdm.android.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream
import java.net.URLDecoder
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * item 34：内置浏览器（抓取下载链接）。
 *
 * 三种抓法一起上：
 *  (1) 下载监听：点一下就下的直链（DownloadListener）直接交给现有新建下载流程；
 *  (2) JS 扫页面：点“扫描本页”后注入 JS，收集页面里的可下载链接、音视频地址、m3u8、magnet；
 *  (3) 嗅探：shouldInterceptRequest 看每个请求的 URL + JS 改写 fetch/XHR，
 *      播放页一点播放就把媒体/分片地址记下来；blob/MSE 页靠 fetch/XHR 挂钩拿分片地址。
 * DRM 内容不处理，只抓地址。
 *
 * 广告拦截（总开关，默认开，存 mdm_settings 的 browser_adblock）：
 *  (1) 弹窗：javaScriptCanOpenWindowsAutomatically 恒为 true（否则 onCreateWindow
 *      根本不会回调，播放器靠 window.open 开新窗口的做法会被静默拦死）；放行与否
 *      由 onCreateWindow 定：拦截开着时只放用户手势触发的弹窗，且目标过一遍广告
 *      清单，命中的不放行；放行的用临时 WebView 接 transport，拿到 URL 后交给主
 *      WebView 打开（单 WebView 架构，不新建窗口）。拦截关掉时弹窗不做检查。
 *      （item 35 改；原来 onCreateWindow 恒返回 false，播放器点播放没反应就是这么来的）；
 *  (2) 横幅：shouldInterceptRequest 里命中广告域名清单返回空响应；
 *  (3) 点击跳转：shouldOverrideUrlLoading 里对跳转目标再过一遍广告域名清单，命中就拦截。
 * 被拦截的广告请求先过拦截判断，不进嗅探到的媒体列表。
 *
 * item 35（真机反馈修）：
 *  - WebView 背景色跟随主题，两行工具栏加 surface 底色；首次打开无上次网址时加载
 *    内置起始页，不再留空白页。
 *  - 广告域名清单补了一批中文常见广告/统计域名（51.la、cnzz、友盟、百度推广、
 *    360 联盟、快手/抖音/腾讯/阿里/京东/新浪广告等；不含视频站 CDN）。
 *  - HOOK_JS 加固：整段包 try/catch，只记录不改原有 fetch/XHR 的返回值和行为，
 *    MdmBridge 不存在或回调失败也不抛错。
 *  - 发现链接弹窗：m3u8 播放列表排最前并标注“播放列表”，完整文件其次，.ts 分片
 *    折叠成一组并注明“单个只是片段，下整集请选上面的播放列表”；只有分片没有播放
 *    列表时提示；顶部加“抓到的链接有时效，尽快下载”。
 *  - 手机后退键：WebView 能后退时先在 WebView 内后退，否则走系统默认。
 *  - 浏览器页隐藏 MainScreen 顶部栏（见 MainScreen 的 topBar 条件）。
 *
 * item 36（多标签 / 书签 / 自定义过滤器 / 隐形广告遮罩 / 扫描补一路）：
 *  - 多标签：浏览器页内最多 10 个标签页，每个标签独立保存自己的 WebView、
 *    网址、标题、历史、已发现链接；切换标签时只把当前标签的 WebView 挂到
 *    FrameLayout 容器里（同一时间界面上只有一个 WebView）；切到别的底部
 *    标签再回来，WebView 不销毁，只从容器上摘下来，下次再挂回去。
 *  - 书签：地址栏星星收藏当前页；“书签”入口列出已收藏，点一下打开，点删除
 *    删掉；存 mdm_settings 的 browser_bookmarks（JSON 数组，标题+网址）。
 *  - 自定义过滤器：浏览器页“过滤器”入口，多行文本框，一行一条规则（域名或
 *    关键词，支持 ||域名^ 写法）；存 mdm_settings 的 browser_custom_filters；
 *    只在去广告开关开着时生效，改完立即对新请求生效；只拦 mdm 内置浏览器
 *    里的请求，不改系统 hosts，不用 root。
 *  - 隐形广告遮罩：内嵌 adblock-overlay（MIT，见 OVERLAY_BLOCK_JS 头注释）
 *    的核心逻辑，在 onPageStarted 试注一次、onPageFinished 时按 per-load
 *    标志补注（只在去广告开关开着时）；通用遮罩检测 + MutationObserver 兜底。
 *  - 扫描补一路：SCAN_JS 再用 performance.getEntriesByType('resource') 取页面
 *    已经请求过的资源地址，按媒体后缀过滤后收进来（播放器动态取的地址不在
 *    页面源码里，嗅探能抓到、扫描原来抓不到就是这个原因）。
 *  - 过期链接：队首优先做不了（见下面“已知限制”），发现链接弹窗的提示改成
 *    提醒排队也会过期。
 *
 * 已知限制：
 *  - 浏览器里的登录态（Cookie）只留在 WebView 里；下载引擎入口（ACTION_ADD_HTTP/HLS）
 *    只收 URL + 文件名，不支持自定义请求头，引擎的 HTTP 请求也不带 Cookie，
 *    所以需要登录态才能下的站，浏览器里能播、下载时可能要重新验证。
 *  - 隐形广告遮罩：WebView 做不到真正的 document-start，只能在页面开始/完成
 *    时注入，个别在注入前就弹的遮罩可能漏掉，靠 MutationObserver 补；
 *    onPageStarted 的试注在跨页跳转时可能丢在旧页面的 JS 上下文里，不置位，
 *    真正起作用的是 onPageFinished 那一次（per-load 标志由后者置位）。
 *  - 过期链接的队首优先做不了：队列在 Rust 引擎里（addHttpDownload /
 *    addHlsDownload 没有优先级参数，并发上限由 setMaxConcurrentTasks 管），
 *    service 只是把 intent 转给引擎；改 service 和 Rust 不在本次改动范围内。
 *    浏览器加链接时引擎有空位会立即开始，没空位就按 FIFO 排队等，签名可能
 *    先过期；发现链接弹窗里已提醒。
 */
private const val PREF_ADBLOCK = "browser_adblock"
private const val PREF_CUSTOM_FILTERS = "browser_custom_filters"
private const val PREF_BOOKMARKS = "browser_bookmarks"
private const val MAX_TABS = 10

/** 内置广告/追踪域名清单（写死，不联网拉取；按 host 后缀匹配）。 */
private val AD_DOMAINS = setOf(
    "doubleclick.net",
    "googlesyndication.com",
    "googleadservices.com",
    "adservice.google.com",
    "googletagservices.com",
    "2mdn.net",
    "google-analytics.com",
    "googletagmanager.com",
    "taboola.com",
    "outbrain.com",
    "criteo.com",
    "adsrvr.org",
    "adnxs.com",
    "pubmatic.com",
    "rubiconproject.com",
    "openx.net",
    "smartadserver.com",
    "advertising.com",
    "quantserve.com",
    "scorecardresearch.com",
    "casalemedia.com",
    "moatads.com",
    "ads.yahoo.com",
    "amazon-adsystem.com",
    "adsafeprotected.com",
    "hotjar.com",
    "facebook.net",
    "doubleverify.com",
    "ads-twitter.com",
    "ads.linkedin.com",
    "adroll.com",
    "bluekai.com",
    "mathtag.com",
    "addthis.com",
    "sharethis.com",
    "popads.net",
    "popcash.net",
    "adcash.com",
    "propellerads.com",
    "adsterra.com",
    "clickadu.com",
    // 中文常见广告/统计（item 35 补；只挑广告/统计域名，不含视频站 CDN）。
    "51.la",
    "cnzz.com",
    "umeng.com",
    "umengcloud.com",
    "hm.baidu.com",
    "cpro.baidu.com",
    "pos.baidu.com",
    "ad.baidu.com",
    "union.360.cn",
    "e.kuaishou.com",
    "ad.e.kuaishou.com",
    "ad.toutiao.com",
    "oceanengine.com",
    "pangle.io",
    "gdt.qq.com",
    "e.qq.com",
    "ad.qq.com",
    "tanx.com",
    "alimama.com",
    "mmstat.com",
    "atanx.alicdn.com",
    "ad.jd.com",
    "ad.sina.com.cn",
    "talkingdata.com",
    "miaozhen.com",
    "sensorsdata.cn",
    "growingio.com"
)

private val MEDIA_EXTS = setOf(
    "m3u8", "mp4", "m4v", "m4a", "mp3", "webm", "mkv", "mov", "avi", "flv", "ts",
    "aac", "ogg", "opus", "wav", "apk", "zip", "rar", "7z", "pdf", "epub", "exe",
    "dmg", "torrent"
)

private data class FoundLink(val url: String, val kind: String)

private data class Bookmark(val title: String, val url: String)

private fun isAdUrl(url: String): Boolean {
    val host = try {
        Uri.parse(url).host?.lowercase()
    } catch (_: Exception) {
        null
    } ?: return false
    return AD_DOMAINS.any { host == it || host.endsWith(".$it") }
}

private fun isMediaUrl(url: String): Boolean {
    val lower = url.lowercase()
    if (".m3u8" in lower) return true
    val path = lower.substringBefore('?').substringBefore('#')
    val ext = path.substringAfterLast('.', "")
    return ext in MEDIA_EXTS
}

/** 展示用分类（item 35）：m3u8 是播放列表，.ts 是分片，其余是完整文件/磁力。 */
private fun isPlaylistUrl(url: String): Boolean = ".m3u8" in url.lowercase()

private fun isSegmentUrl(url: String): Boolean {
    val lower = url.lowercase()
    if (".m3u8" in lower) return false
    val ext = lower.substringBefore('?').substringBefore('#').substringAfterLast('.', "")
    return ext == "ts"
}

private fun emptyResponse(): WebResourceResponse =
    WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))

/**
 * 自定义过滤器（item 36）：一行一条规则。
 * 支持 ||域名^ 写法（取其中的域名部分，忽略 || 和 ^）；也支持纯关键词；
 * 规则里如果带了协议或路径，只取 host 部分；# 开头当注释跳过。
 */
private fun parseCustomFilters(text: String): List<String> {
    return text.lines().mapNotNull { raw ->
        var rule = raw.trim()
        if (rule.isBlank() || rule.startsWith("#")) return@mapNotNull null
        if (rule.startsWith("||")) rule = rule.substring(2)
        val caret = rule.indexOf('^')
        if (caret >= 0) rule = rule.substring(0, caret)
        if (rule.startsWith("http://") || rule.startsWith("https://")) {
            rule = runCatching { Uri.parse(rule).host ?: rule }.getOrNull() ?: rule
        }
        rule = rule.trim().trimEnd('/')
        rule.takeIf { it.isNotBlank() }
    }.distinct()
}

/** 一条自定义规则是否命中这个 URL：像域名的按 host 后缀匹配，其余按关键词子串匹配。 */
private fun customRuleMatches(rule: String, url: String): Boolean {
    val lowerRule = rule.lowercase()
    val isDomainLike = lowerRule.contains('.') &&
        lowerRule.all { it.isLetterOrDigit() || it == '.' || it == '-' }
    if (isDomainLike) {
        val host = try {
            Uri.parse(url).host?.lowercase()
        } catch (_: Exception) {
            null
        } ?: return false
        return host == lowerRule || host.endsWith(".$lowerRule")
    }
    return url.lowercase().contains(lowerRule)
}

/**
 * 自定义过滤器是否拦截这个 URL：每次都从 prefs 现读现解析，改完立即对新请求生效。
 * 注意：shouldInterceptRequest 在后台线程调这里，prefs.getString 是内存读，没问题。
 */
private fun isCustomBlocked(url: String, prefs: SharedPreferences): Boolean {
    val text = prefs.getString(PREF_CUSTOM_FILTERS, "") ?: return false
    if (text.isBlank()) return false
    return parseCustomFilters(text).any { customRuleMatches(it, url) }
}

/** 书签存取（item 36）：mdm_settings 的 browser_bookmarks，JSON 数组，每项 {"t": 标题, "u": 网址}。 */
private fun loadBookmarks(prefs: SharedPreferences): List<Bookmark> {
    val raw = prefs.getString(PREF_BOOKMARKS, "") ?: return emptyList()
    if (raw.isBlank()) return emptyList()
    return try {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i) ?: return@mapNotNull null
            val url = obj.optString("u").trim()
            if (url.isBlank()) return@mapNotNull null
            Bookmark(title = obj.optString("t").trim(), url = url)
        }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun saveBookmarks(prefs: SharedPreferences, list: List<Bookmark>) {
    val arr = JSONArray()
    for (b in list) {
        arr.put(JSONObject().put("t", b.title).put("u", b.url))
    }
    prefs.edit().putString(PREF_BOOKMARKS, arr.toString()).apply()
}

/** 内置起始页：首次打开没有上次网址时加载，背景/文字色跟随当前主题（item 35）。 */
private fun startPageHtml(backgroundArgb: Int, onBackgroundArgb: Int): String {
    val bg = "#%06X".format(0xFFFFFF and backgroundArgb)
    val fg = "#%06X".format(0xFFFFFF and onBackgroundArgb)
    return """
        <html><head><meta name="viewport" content="width=device-width, initial-scale=1">
        <style>body{background:$bg;color:$fg;font-family:sans-serif;display:flex;align-items:center;justify-content:center;height:100vh;margin:0;text-align:center}div{padding:24px;line-height:1.8}</style></head>
        <body><div>在上方输入网址开始浏览</div></body></html>
    """.trimIndent()
}

private fun guessFileName(url: String): String? {
    return try {
        val raw = url.substringAfterLast('/').substringBefore('?').substringBefore('#')
        val decoded = URLDecoder.decode(raw, "UTF-8")
        decoded.takeIf { it.isNotBlank() && it.contains('.') }
    } catch (_: Exception) {
        null
    }
}

private fun fileNameFromContentDisposition(contentDisposition: String?, url: String): String? {
    if (contentDisposition != null) {
        val encoded = Regex("filename\\*=UTF-8''([^;]+)").find(contentDisposition)
        if (encoded != null) {
            return runCatching { URLDecoder.decode(encoded.groupValues[1], "UTF-8") }.getOrNull()
                ?: guessFileName(url)
        }
        val quoted = Regex("filename=\"([^\"]+)\"").find(contentDisposition)
        if (quoted != null) return quoted.groupValues[1]
    }
    return guessFileName(url)
}

/** 文件名非法字符（Android 上 : * ? " < > | 虽然合法，但同步到 Windows 会坏，统一换掉）。 */
private val ILLEGAL_FILENAME_CHARS = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')

/** 文件名消毒：非法字符换下划线，太长截断（扩展名保留，扩展名超过 10 字就不保留）。 */
private fun sanitizeFileName(name: String): String {
    var t = name.map { c -> if (c in ILLEGAL_FILENAME_CHARS) '_' else c }.joinToString("").trim()
    if (t.length > 60) {
        val dot = t.lastIndexOf('.')
        if (dot > 0 && t.length - dot in 2..11) {
            val ext = t.substring(dot)
            t = t.take(60 - ext.length).trim() + ext
        } else {
            t = t.take(60).trim()
        }
    }
    return t
}

/** 没意义的通用文件名词干：播放列表/分片/哈希这类名字。 */
private val GENERIC_STEMS = setOf(
    "playlist", "master", "chunklist", "media", "mixed", "video", "stream", "hls",
    "file", "download"
)
private val INDEX_NAME = Regex("^index([-_ ].+|\\d+)?$", RegexOption.IGNORE_CASE)
private val SEGMENT_NAME = Regex("^(seg|chunk|part|frag|file)[-_ ]?\\d+$", RegexOption.IGNORE_CASE)
private val PURE_DIGITS = Regex("^\\d+$")
private val LONG_HEX_RUN = Regex("[0-9a-f]{16,}", RegexOption.IGNORE_CASE)

/**
 * 地址里猜出来的名字是不是正经文件名。
 * 没意义的：index.m3u8、index_xxx.ts、playlist/master/mixed 这类通用播放列表名、
 * seg-12.ts 这类分片名、纯数字、纯哈希（16 位以上十六进制串）。
 */
private fun isMeaningfulFileName(name: String?): Boolean {
    if (name.isNullOrBlank() || !name.contains('.')) return false
    val stem = name.substringBeforeLast('.').trim()
    if (stem.isEmpty()) return false
    val lower = stem.lowercase()
    if (lower in GENERIC_STEMS) return false
    if (INDEX_NAME.matches(stem)) return false
    if (SEGMENT_NAME.matches(stem)) return false
    if (PURE_DIGITS.matches(stem)) return false
    if (LONG_HEX_RUN.containsMatchIn(stem)) return false
    return true
}

/**
 * 清理页面标题当文件名：去掉站名后缀和“在线观看/在线播放”这类词。
 * 常见标题形如“xxx第12集在线观看 - xxx影院”“xxx第12集 | xxx影院”。
 */
private fun cleanPageTitle(raw: String): String? {
    var t = raw.trim()
    if (t.isEmpty()) return null
    // 竖线后面通常是站名。
    t = t.split("|").first().trim()
    // 最后一段分隔符后面如果是站名就去掉（站名一般短，超过 12 字的不动，免得误伤正文）。
    // 站名常用“ - ”“_”“-”连着，带空格和不带空格的都试。
    for (sep in listOf(" - ", " — ", " – ", " _ ", "-", "—", "_")) {
        val idx = t.lastIndexOf(sep)
        if (idx > 0) {
            val tail = t.substring(idx + sep.length).trim()
            if (tail.length <= 12 && (tail.contains("影院") || tail.contains("影视")
                        || tail.contains("剧场") || tail.contains("官网") || tail.contains("视频")
                        || tail.contains("在线") || tail.contains("播放") || tail.contains("观看"))
            ) {
                t = t.substring(0, idx).trim()
            }
        }
    }
    // 去掉“在线观看/在线播放/免费观看”这类词。
    t = t.replace("在线观看", "").replace("在线播放", "").replace("免费观看", "")
        .replace("免费播放", "").replace("高清在线", "").trim()
    t = t.trim(' ', '-', '_', '|', '—', '–', '·')
    if (t.isEmpty()) return null
    return sanitizeFileName(t)
}

/**
 * 定下载文件名（item 38）：服务器文件名 > 地址里的正经文件名 > 页面标题 > 地址猜名。
 * 标题当名字时，把地址里的扩展名缀上（直链下出来的文件才有正确后缀；
 * HLS 那边引擎会去掉扩展名改成 .ts，不受影响）。
 */
private fun resolveDownloadName(url: String, cdName: String?, pageTitle: String?): String? {
    cdName?.takeIf { it.isNotBlank() }?.let { return sanitizeFileName(it) }
    val guessed = guessFileName(url)
    if (isMeaningfulFileName(guessed)) return sanitizeFileName(guessed!!)
    cleanPageTitle(pageTitle ?: "")?.let { title ->
        val ext = guessed?.substringAfterLast('.', "")?.takeIf { it.isNotEmpty() && it.length <= 10 }
        val name = if (ext != null && !title.endsWith(".$ext", ignoreCase = true)) "$title.$ext" else title
        return sanitizeFileName(name)
    }
    return guessed?.let { sanitizeFileName(it) }
}

/** evaluateJavascript 回来的 JSON 字符串解出来（和 runScan 同一个办法）。 */
private fun parseJsString(result: String?): String? {
    if (result.isNullOrBlank() || result == "null") return null
    return try {
        JSONTokener(result).nextValue() as? String
    } catch (_: Exception) {
        null
    }?.takeIf { it.isNotBlank() }
}

/** 页面加载完成后注入：改写 fetch/XHR，把请求到的媒体/分片地址报给 MdmBridge。
 *  只记录、不改原有行为：原 fetch/XHR 的参数和返回值原样透传；任何一步出错都吞掉，
 *  不影响页面 JS；MdmBridge 不存在或回调失败也不抛错（item 35 加固）。 */
private val HOOK_JS = """
(function(){
  try {
    if (window.__mdmHooked) return; window.__mdmHooked = true;
    function isMedia(u){
      if (!u) return false;
      return /\.(m3u8|mp4|m4v|m4a|mp3|webm|mkv|mov|avi|flv|ts|aac|ogg|opus|wav)(\?|#|$)/i.test(u)
        || u.indexOf('.m3u8') !== -1;
    }
    function report(u){
      try {
        if (typeof MdmBridge === 'undefined' || !MdmBridge || typeof MdmBridge.onMediaUrl !== 'function') return;
        var abs = new URL(u, location.href).href;
        if (isMedia(abs)) MdmBridge.onMediaUrl(abs);
      } catch (e) {}
    }
    try {
      if (typeof window.fetch === 'function') {
        var ofetch = window.fetch;
        window.fetch = function(input, init){
          try {
            var u = (typeof input === 'string') ? input : (input && input.url) || '';
            report(u);
          } catch (e) {}
          return ofetch.apply(this, arguments);
        };
      }
    } catch (e) {}
    try {
      var proto = XMLHttpRequest.prototype;
      if (proto && typeof proto.open === 'function') {
        var oxhr = proto.open;
        proto.open = function(method, url){
          try { if (typeof url === 'string') report(url); } catch (e) {}
          return oxhr.apply(this, arguments);
        };
      }
    } catch (e) {}
  } catch (e) {}
})();
""".trimIndent()

/**
 * 隐形广告遮罩拦截（item 36）：内嵌 adblock-overlay v1.1.1 的核心逻辑。
 * 来源：https://github.com/devycx/adblock-overlay（MIT 协议，作者 ycx）。
 * 做法：去掉油猴元数据头（==UserScript==），只留立即执行函数体，原样内嵌；
 * 通用遮罩检测（position fixed/absolute + opacity 0~0.05 + background 或
 * vw 宽度）+ MutationObserver 兜底照抄；硬编码的广告家族特征（8210g、
 * mehqk5u、smun7ro、brlvflxk）照抄。只拦截广告，不改页面正常 JS 的返回值和行为。
 * 局限：WebView 做不到真正的 document-start，只能在页面开始/完成时注入，
 * 个别在注入前就弹的遮罩可能漏掉，靠 MutationObserver 补。
 */
private val OVERLAY_BLOCK_JS = """
(function () {
  'use strict';

  /* ===================== Ad signatures ===================== */

  // Ad domain family: the loader builds random/date-based subdomains, but these fragments are fixed
  const AD_HOST = /8210g|mehqk5u|smun7ro/i;
  // Strings found inside the ad loader script
  const AD_CODE = /brlvflxk|mehqk5u|smun7ro|8210g/i;
  // Ad WebSocket signatures
  const AD_WS = /gw\.[a-z0-9-]+\.com|\/8210\b|:20095\b/i;

  const isAdHost = (u) => AD_HOST.test(String(u)) || /gw\.[a-z0-9-]+\.com/i.test(String(u));
  const isAdUrl = (u) => isAdHost(u) || AD_WS.test(String(u));

  // Invisible overlay: fixed/absolute + nearly transparent (0 < opacity <= 0.05) + a background or vw sizing
  function isOverlayStyle(style) {
    if (!style) return false;
    if (!/position\s*:\s*(fixed|absolute)/i.test(style)) return false;
    const m = /opacity\s*:\s*([0-9.]+)/i.exec(style);
    if (!m) return false;
    const o = parseFloat(m[1]);
    if (!(o > 0 && o <= 0.05)) return false; // opacity:0 is normal hiding; leave it alone
    return /background/i.test(style) || /width\s*:\s*[\d.]+vw/i.test(style);
  }

  /* ===================== 1. document.write: rewrite overlays to be invisible and non-clickable ===================== */

  function neutralize(html) {
    if (typeof html !== 'string' || html.indexOf('opacity') < 0) return html;
    return html.replace(/<([a-z][\w-]*)\b[^>]*>/gi, (tag) => {
      const m = /style\s*=\s*("([^"]*)"|'([^']*)')/i.exec(tag);
      if (!m) return tag;
      const style = m[2] !== undefined ? m[2] : m[3];
      if (!isOverlayStyle(style)) return tag;
      const q = m[2] !== undefined ? '"' : "'";
      return tag.replace(m[0], m[0].slice(0, -1) + ';display:none!important;pointer-events:none!important' + q);
    });
  }

  const nativeWrite = document.write;
  document.write = function () {
    return nativeWrite.apply(document, Array.prototype.map.call(arguments, neutralize));
  };
  const nativeWriteln = document.writeln;
  document.writeln = function () {
    return nativeWriteln.apply(document, Array.prototype.map.call(arguments, neutralize));
  };

  /* ===================== 2. insertAdjacentHTML: same treatment ===================== */

  const nativeIAH = Element.prototype.insertAdjacentHTML;
  Element.prototype.insertAdjacentHTML = function (position, html) {
    return nativeIAH.call(this, position, neutralize(html));
  };

  /* ===================== 3. addEventListener: drop ad-redirect handlers ===================== */

  const nativeAEL = EventTarget.prototype.addEventListener;
  EventTarget.prototype.addEventListener = function (type, fn, options) {
    if (typeof fn === 'function' && isAdHandler(fn)) return;
    return nativeAEL.call(this, type, fn, options);
  };

  function isAdHandler(fn) {
    let src;
    try {
      src = Function.prototype.toString.call(fn);
    } catch (e) {
      return false;
    }
    if (AD_CODE.test(src)) return true;
    // Generic signature: a click/touch handler that jumps straight to a suspicious external URL with a port
    if (!/location\s*(\.href\s*)?=|location\s*\.\s*(assign|replace)\s*\(/i.test(src)) return false;
    return (
      /:\d{4,5}\//.test(src) ||
      /\d{4,}[a-z0-9-]*\.[a-z0-9-]+\.(com|net|org|top|xyz|cc|vip|me|cn)\b/i.test(src)
    );
  }

  /* ===================== 4. WebSocket: reject ad servers ===================== */

  const NativeWS = window.WebSocket;
  function FakeWS() {
    this.readyState = 3;
    this.url = '';
  }
  FakeWS.prototype.close =
    FakeWS.prototype.send =
    FakeWS.prototype.addEventListener =
    FakeWS.prototype.removeEventListener =
      function () {};
  function GuardWS(url, protocols) {
    if (isAdUrl(url)) return new FakeWS();
    return new NativeWS(url, protocols);
  }
  GuardWS.prototype = NativeWS.prototype;
  GuardWS.CONNECTING = 0;
  GuardWS.OPEN = 1;
  GuardWS.CLOSING = 2;
  GuardWS.CLOSED = 3;
  window.WebSocket = GuardWS;

  /* ===================== 5. External scripts / iframes: block ad hosts ===================== */

  const srcDesc = Object.getOwnPropertyDescriptor(HTMLScriptElement.prototype, 'src');
  if (srcDesc && srcDesc.set) {
    Object.defineProperty(HTMLScriptElement.prototype, 'src', {
      configurable: true,
      enumerable: srcDesc.enumerable,
      get: srcDesc.get,
      set(v) {
        if (isAdHost(v)) {
          this.setAttribute('data-blocked-src', String(v));
          return;
        }
        srcDesc.set.call(this, v);
      },
    });
  }

  const nativeSetAttr = Element.prototype.setAttribute;
  Element.prototype.setAttribute = function (name, value) {
    if (/^(src|data-src)$/i.test(name) && isAdHost(value)) {
      nativeSetAttr.call(this, 'data-blocked-' + name, String(value));
      return;
    }
    return nativeSetAttr.call(this, name, value);
  };

  /* ===================== 6. new Function: block self-unpacking ad scripts ===================== */

  const NativeFunction = window.Function;
  function GuardFunction() {
    const args = Array.prototype.slice.call(arguments);
    const body = args[args.length - 1];
    if (typeof body === 'string' && AD_CODE.test(body)) return function () {};
    return NativeFunction.apply(null, args);
  }
  GuardFunction.prototype = NativeFunction.prototype;
  window.Function = GuardFunction;

  /* ===================== 7. Fallback: remove overlays, ad scripts, and spacer styles already in the DOM ===================== */

  function clean(el) {
    if (!el || el.nodeType !== 1) return;
    if (isOverlayStyle(el.getAttribute('style'))) {
      el.remove();
      return;
    }
    const tag = el.tagName;
    if (tag === 'SCRIPT' || tag === 'IFRAME' || tag === 'FRAME' || tag === 'EMBED') {
      if (isAdHost(el.getAttribute('src') || '')) {
        el.remove();
        return;
      }
    }
    if (tag === 'STYLE') {
      const t = el.textContent || '';
      if (/brlvflxk/i.test(el.id || '') || /position\s*:\s*initial\s*!important/i.test(t)) el.remove();
    }
  }

  new MutationObserver((list) => {
    for (const m of list) for (const el of m.addedNodes) clean(el);
  }).observe(document, { childList: true, subtree: true });
})();
""".trimIndent()

/**
 * 点“扫描本页”时注入：收集页面里的可下载链接，返回 JSON 数组字符串。
 * item 36 再补一路：播放器运行时动态取的地址不在页面源码里，但已经发出过请求；
 * 用 performance.getEntriesByType('resource') 取页面已经请求过的资源地址，按媒体
 * 后缀（和嗅探一致）过滤后收进来，只收媒体类地址，不收图片、CSS、JS。
 */
private val SCAN_JS = """
(function(){
  var out = [];
  function push(u, kind){ if (u) out.push(kind + '|' + u); }
  document.querySelectorAll('a[href]').forEach(function(a){
    var h = a.getAttribute('href') || '';
    if (/^magnet:/i.test(h)) { push(h, '磁力'); return; }
    if (/\.(mp4|m4v|m4a|mp3|webm|mkv|mov|avi|flv|apk|zip|rar|7z|pdf|epub|m3u8)(\?|#|$)/i.test(h)) {
      try { push(new URL(h, location.href).href, '链接'); } catch (e) {}
    }
  });
  document.querySelectorAll('video source, video, audio source, audio').forEach(function(el){
    var s = el.getAttribute('src') || el.currentSrc || '';
    if (s) { try { push(new URL(s, location.href).href, '媒体'); } catch (e) {} }
  });
  var html = document.documentElement.innerHTML || '';
  (html.match(/https?:\/\/[^\s"'<>]+\.m3u8[^\s"'<>]*/gi) || []).forEach(function(u){ push(u, 'm3u8'); });
  (html.match(/magnet:\?[^\s"'<>]+/gi) || []).forEach(function(u){ push(u, '磁力'); });
  try {
    performance.getEntriesByType('resource').forEach(function(e){
      var u = e.name || '';
      if (/\.(m3u8|mp4|m4v|m4a|mp3|webm|mkv|mov|avi|flv|ts|aac|ogg|opus|wav)(\?|#|$)/i.test(u) || u.indexOf('.m3u8') !== -1) {
        try { push(new URL(u, location.href).href, '资源'); } catch (e2) {}
      }
    });
  } catch (e) {}
  return JSON.stringify(out);
})();
""".trimIndent()

private class MdmJsBridge(private val onMediaUrl: (String) -> Unit) {
    @JavascriptInterface
    fun onMediaUrl(url: String) {
        onMediaUrl(url)
    }
}

/** 发现链接弹窗里的一行：种类标签 + 可点下载的链接（item 35 从弹窗里抽出来复用）。 */
@Composable
private fun FoundLinkRow(
    item: FoundLink,
    displayKind: String,
    onPick: (String) -> Unit
) {
    val context = LocalContext.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            displayKind,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary
        )
        TextButton(
            onClick = {
                onPick(item.url)
                Toast.makeText(context, "已添加下载", Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier.weight(1f)
        ) {
            Text(
                item.url,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

/** 一个浏览器标签页的状态（item 36）：WebView、网址、标题、历史、已发现链接都按标签独立保存。 */
private class BrowserTabState(val id: Int) {
    var webView: WebView? = null
    var title by mutableStateOf("")
    var url by mutableStateOf("")
    var urlInput by mutableStateOf("")
    var progress by mutableIntStateOf(0)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    /** 隐形广告遮罩脚本本页是否已注过（per-load 标志，onPageStarted 时复位，onPageFinished 注入时置位）。 */
    var overlayInjected = false
    val foundUrls = mutableStateListOf<FoundLink>()
    val foundSet = mutableSetOf<String>()

    fun addFound(url: String, kind: String, isBlocked: (String) -> Boolean) {
        if (url.isBlank()) return
        if (isBlocked(url)) return
        if (!foundSet.add(url)) return
        if (foundUrls.size >= 200) {
            val first = foundUrls.first()
            foundSet.remove(first.url)
            foundUrls.removeAt(0)
        }
        foundUrls.add(FoundLink(url, kind))
    }

    /** 标签条上显示的名字：有标题显示标题，否则显示网址缩写，没有网址就是新标签页。 */
    fun displayName(): String {
        if (title.isNotBlank()) return title
        val u = url.takeIf { it.isNotBlank() } ?: urlInput
        if (u.isBlank()) return "新标签页"
        val host = runCatching { Uri.parse(u).host }.getOrNull()?.takeIf { it.isNotBlank() }
        return host ?: u.take(20)
    }
}

@Composable
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
fun BrowserTab(
    lastUrl: String,
    onUrlChange: (String) -> Unit,
    onSubmitLink: (String, String?) -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("mdm_settings", Context.MODE_PRIVATE) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var adBlockEnabled by remember { mutableStateOf(prefs.getBoolean(PREF_ADBLOCK, true)) }
    var blockedCount by remember { mutableIntStateOf(0) }
    var showPicker by remember { mutableStateOf(false) }
    var segmentsExpanded by remember { mutableStateOf(false) }
    var showFilterDialog by remember { mutableStateOf(false) }
    var customFilterText by remember { mutableStateOf(prefs.getString(PREF_CUSTOM_FILTERS, "") ?: "") }
    var customRuleCount by remember { mutableIntStateOf(parseCustomFilters(customFilterText).size) }
    var showBookmarks by remember { mutableStateOf(false) }
    var bookmarks by remember { mutableStateOf(loadBookmarks(prefs)) }
    // 主题色：工具栏底色、WebView 背景、起始页配色都跟随当前主题（item 35）。
    val toolbarSurface = MaterialTheme.colorScheme.surface
    val pageBackground = MaterialTheme.colorScheme.background
    val pageOnBackground = MaterialTheme.colorScheme.onBackground

    // 多标签（item 36）：标签列表 + 当前标签下标；每个标签的状态对象里有自己的 WebView。
    val tabs = remember { mutableStateListOf(BrowserTabState(0)) }
    var activeTabIndex by remember { mutableIntStateOf(0) }
    var nextTabId by remember { mutableIntStateOf(1) }
    val activeTab = tabs.getOrNull(activeTabIndex) ?: tabs.first()

    // 手机后退键：当前标签的 WebView 能后退时先在 WebView 内后退，否则走系统默认（item 35）。
    BackHandler(enabled = activeTab.canGoBack) { activeTab.webView?.goBack() }

    /** 这个 URL 是否该拦（内置清单 + 自定义过滤器；只在去广告开关开着时）。 */
    fun shouldBlockUrl(url: String): Boolean {
        if (!prefs.getBoolean(PREF_ADBLOCK, true)) return false
        if (isAdUrl(url)) return true
        return isCustomBlocked(url, prefs)
    }

    /**
     * 提交下载并定文件名（item 38）：服务器文件名 > 地址里的正经文件名 > 页面标题 > 地址猜名。
     * 页面标题优先取提交那一刻的 document.title（异步 JS，最新鲜）；JS 回调万一不回来
     * （页面刚好销毁），500ms 后用 tab.title（onReceivedTitle 在记的）兜底提交，不丢下载。
     * 磁力不走这里（没有文件名概念，走原来的 onSubmitLink 直通）。
     * 注意：必须放在 createTabWebView 之前——Kotlin 局部函数只能在声明之后调用，
     * 之前放在它后面，下载监听里的调用（1004 行）编译不过（#152 失败原因）。
     */
    fun submitDownload(url: String, cdName: String? = null) {
        val tab = tabs.getOrNull(activeTabIndex) ?: tabs.firstOrNull() ?: return
        val webView = tab.webView
        val fallbackTitle = tab.title
        var submitted = false
        fun finish(liveTitle: String?) {
            if (submitted) return
            submitted = true
            onSubmitLink(url, resolveDownloadName(url, cdName, liveTitle ?: fallbackTitle))
        }
        if (webView == null) {
            finish(null)
            return
        }
        try {
            webView.evaluateJavascript("document.title") { result ->
                finish(parseJsString(result))
            }
            mainHandler.postDelayed({ finish(null) }, 500)
        } catch (_: Exception) {
            finish(null)
        }
    }

    /**
     * 建一个标签的 WebView：item 34/35 的全部配置（clients、监听器、JS 桥、
     * 广告拦截、Cookie）照搬，只是按标签创建，回调都写回所属标签自己的状态。
     * 注意：回调里不要直接拿外层的 activeTab（那是创建时组合的值，会变旧），
     * 要拿 tab 自己；只有上报给 MainScreen 的上次网址才按“是不是当前标签”判断，
     * 判断时现读 activeTabIndex。
     */
    fun createTabWebView(tab: BrowserTabState): WebView {
        return WebView(context).apply {
            // WebView 背景跟随主题，避免白底和主题撞色（item 35）。
            setBackgroundColor(pageBackground.toArgb())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // 恒为 true：必须是 true onCreateWindow 才会被回调，放行与否由它里面定。
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.setSupportMultipleWindows(true)
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val url = request?.url?.toString() ?: return false
                    if (url.startsWith("magnet:?")) {
                        onSubmitLink(url, null)
                        Toast.makeText(context, "已添加下载", Toast.LENGTH_SHORT).show()
                        return true
                    }
                    // 点击跳转：目标是广告域名或命中自定义过滤器就拦截。
                    if (shouldBlockUrl(url)) {
                        blockedCount++
                        return true
                    }
                    val scheme = request.url?.scheme?.lowercase()
                    if (scheme != "http" && scheme != "https") return true
                    return false
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val url = request?.url?.toString() ?: return null
                    // 先过拦截判断：被拦截的广告请求不进媒体列表。
                    if (shouldBlockUrl(url)) {
                        mainHandler.post { blockedCount++ }
                        return emptyResponse()
                    }
                    if (isMediaUrl(url)) {
                        mainHandler.post { tab.addFound(url, "嗅探") { shouldBlockUrl(it) } }
                    }
                    return null
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    // 新页面开始：复位 per-load 注入标志；去广告开着时先试注一次遮罩脚本。
                    // 注意：这次试注不置位——跨页跳转时它可能丢在旧页面的 JS 上下文里，
                    // 真正起作用的是 onPageFinished 那一次（见下面）。
                    tab.overlayInjected = false
                    if (prefs.getBoolean(PREF_ADBLOCK, true)) {
                        view?.evaluateJavascript(OVERLAY_BLOCK_JS, null)
                    }
                    // 起始页是 about:blank，不写进地址栏和上次网址。
                    if (url != null && url != "about:blank") {
                        tab.url = url
                        tab.urlInput = url
                        if (tab === tabs.getOrNull(activeTabIndex)) onUrlChange(url)
                    }
                    tab.progress = 0
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (url != null && url != "about:blank") {
                        tab.url = url
                        tab.urlInput = url
                        if (tab === tabs.getOrNull(activeTabIndex)) onUrlChange(url)
                    }
                    tab.canGoBack = view?.canGoBack() ?: false
                    tab.canGoForward = view?.canGoForward() ?: false
                    // 注入 fetch/XHR 挂钩（对付 blob/MSE 播放页）。
                    view?.evaluateJavascript(HOOK_JS, null)
                    // 遮罩脚本本页还没注过就补注一次（per-load 标志，注完置位；
                    // onPageFinished 可能因 iframe 多次回调，标志防重复）。
                    if (prefs.getBoolean(PREF_ADBLOCK, true) && !tab.overlayInjected) {
                        tab.overlayInjected = true
                        view?.evaluateJavascript(OVERLAY_BLOCK_JS, null)
                    }
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    tab.progress = newProgress
                    tab.canGoBack = view?.canGoBack() ?: false
                    tab.canGoForward = view?.canGoForward() ?: false
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    // 书签和标签条用的页面标题（item 36）。
                    tab.title = title ?: ""
                }

                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: android.os.Message?
                ): Boolean {
                    // 弹窗放行规则（item 35）：拦截开着时，非手势弹窗一律不放行；
                    // 用户手势触发的，目标过一遍广告清单，命中的不放行，其余用临时
                    // WebView 接 transport，拿到 URL 后交给主 WebView 打开（单
                    // WebView 架构，不新建窗口）；拦截关掉时不做检查。
                    val transport = resultMsg?.obj as? WebView.WebViewTransport
                        ?: return false
                    val mainView = view ?: return false
                    val adBlock = prefs.getBoolean(PREF_ADBLOCK, true)
                    if (adBlock && !isUserGesture) return false
                    val temp = WebView(mainView.context)
                    var tempDone = false
                    fun finishTemp() {
                        if (tempDone) return
                        tempDone = true
                        mainHandler.post { temp.destroy() }
                    }
                    temp.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            v: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val url = request?.url?.toString() ?: return true
                            if (adBlock && isAdUrl(url)) {
                                finishTemp()
                                return true
                            }
                            mainView.loadUrl(url)
                            finishTemp()
                            return true
                        }

                        override fun onPageFinished(v: WebView?, url: String?) {
                            // 没被拦截又没触发 shouldOverrideUrlLoading 的兜底：
                            // 不留隐藏窗口，直接销毁临时 view。
                            finishTemp()
                        }
                    }
                    transport.webView = temp
                    resultMsg?.sendToTarget()
                    return true
                }
            }
            setDownloadListener(DownloadListener { url, _, contentDisposition, _, _ ->
                submitDownload(url, fileNameFromContentDisposition(contentDisposition, url))
                Toast.makeText(context, "已添加下载", Toast.LENGTH_SHORT).show()
            })
            addJavascriptInterface(
                MdmJsBridge { mediaUrl ->
                    mainHandler.post { tab.addFound(mediaUrl, "嗅探") { shouldBlockUrl(it) } }
                },
                "MdmBridge"
            )
            // 首个标签恢复上次网址；新标签一律进内置起始页（item 35）。
            val initial = lastUrl.takeIf { tab.id == 0 && it.isNotBlank() && it != "about:blank" }
            if (initial != null) {
                loadUrl(initial)
            } else {
                loadDataWithBaseURL(
                    null,
                    startPageHtml(
                        pageBackground.toArgb(),
                        pageOnBackground.toArgb()
                    ),
                    "text/html",
                    "UTF-8",
                    null
                )
            }
        }
    }

    /** 把当前标签的 WebView 挂到容器里（同一时间界面上只有一个 WebView）。 */
    fun syncActiveWebView(container: FrameLayout) {
        val tab = tabs.getOrNull(activeTabIndex) ?: return
        val wv = tab.webView ?: createTabWebView(tab).also { tab.webView = it }
        // 先从旧父容器上摘下来（切回别的底部标签再回来时，容器是新造的）。
        (wv.parent as? ViewGroup)?.removeView(wv)
        if (container.childCount != 1 || container.getChildAt(0) !== wv) {
            container.removeAllViews()
            container.addView(wv)
        }
    }

    fun addTab() {
        if (tabs.size >= MAX_TABS) {
            Toast.makeText(context, "最多只能开 $MAX_TABS 个标签页", Toast.LENGTH_SHORT).show()
            return
        }
        tabs.add(BrowserTabState(nextTabId++))
        activeTabIndex = tabs.lastIndex
    }

    fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        val tab = tabs[index]
        // 先从父容器摘下再销毁。
        (tab.webView?.parent as? ViewGroup)?.removeView(tab.webView)
        tab.webView?.stopLoading()
        tab.webView?.destroy()
        tab.webView = null
        tabs.removeAt(index)
        if (tabs.isEmpty()) {
            // 关掉最后一个标签时留一个空白新标签，不要把整个浏览器页关掉。
            tabs.add(BrowserTabState(nextTabId++))
            activeTabIndex = 0
        } else if (index < activeTabIndex) {
            // 关掉的是当前标签前面的，当前标签下标往前挪一位，保持指向同一页。
            activeTabIndex--
        } else if (activeTabIndex >= tabs.size) {
            // 关掉的是最后一个且是当前标签，往前挪到新的最后一页。
            activeTabIndex = tabs.lastIndex
        }
    }

    fun goTo(raw: String) {
        val input = raw.trim()
        if (input.isEmpty()) return
        if (input.startsWith("magnet:?")) {
            onSubmitLink(input, null)
            Toast.makeText(context, "已添加下载", Toast.LENGTH_SHORT).show()
            return
        }
        val target = if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(input)) {
            input
        } else {
            "https://$input"
        }
        activeTab.urlInput = target
        activeTab.webView?.loadUrl(target)
    }

    fun runScan() {
        val tab = activeTab
        val webView = tab.webView ?: return
        webView.evaluateJavascript(SCAN_JS) { result ->
            val inner = try {
                JSONTokener(result).nextValue() as? String
            } catch (_: Exception) {
                null
            } ?: return@evaluateJavascript
            var added = 0
            try {
                val arr = JSONArray(inner)
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i)
                    val sep = item.indexOf('|')
                    if (sep > 0) {
                        val kind = item.substring(0, sep)
                        val url = item.substring(sep + 1)
                        val before = tab.foundUrls.size
                        tab.addFound(url, kind) { shouldBlockUrl(it) }
                        if (tab.foundUrls.size > before) added++
                    }
                }
            } catch (_: Exception) {
                // 扫描结果解析失败就当没扫到，不崩。
            }
            if (added > 0) {
                showPicker = true
            } else {
                Toast.makeText(context, "本页没有发现可下载链接", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** 地址栏星星：收藏/取消收藏当前页（item 36）。 */
    val currentUrl = activeTab.url
    val isBookmarked = bookmarks.any { it.url == currentUrl }
    fun toggleBookmark() {
        if (currentUrl.isBlank()) {
            Toast.makeText(context, "先打开一个网页再收藏", Toast.LENGTH_SHORT).show()
            return
        }
        val updated = if (isBookmarked) {
            bookmarks.filter { it.url != currentUrl }
        } else {
            bookmarks + Bookmark(
                title = activeTab.title.ifBlank { currentUrl },
                url = currentUrl
            )
        }
        bookmarks = updated
        saveBookmarks(prefs, updated)
        Toast.makeText(context, if (isBookmarked) "已取消收藏" else "已收藏", Toast.LENGTH_SHORT).show()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 标签条（item 36）：横向滚动，标题 + 关闭 ×；+ 号固定在最右，开新标签。
        Row(
            modifier = Modifier.fillMaxWidth().background(toolbarSurface)
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                tabs.forEachIndexed { index, tab ->
                    val selected = index == activeTabIndex
                    Row(
                        modifier = Modifier.background(
                            if (selected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant
                        )
                            .clickable { activeTabIndex = index }
                            .padding(start = 8.dp, top = 2.dp, bottom = 2.dp, end = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            tab.displayName(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 120.dp),
                            style = MaterialTheme.typography.bodySmall
                        )
                        IconButton(
                            onClick = { closeTab(index) },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "关闭标签",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
            IconButton(onClick = { addTab() }) {
                Icon(Icons.Rounded.Add, contentDescription = "新标签页")
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().background(toolbarSurface)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            IconButton(
                enabled = activeTab.canGoBack,
                onClick = { activeTab.webView?.goBack() }
            ) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "后退")
            }
            IconButton(
                enabled = activeTab.canGoForward,
                onClick = { activeTab.webView?.goForward() }
            ) {
                Icon(Icons.Rounded.ArrowForward, contentDescription = "前进")
            }
            IconButton(onClick = { activeTab.webView?.reload() }) {
                Icon(Icons.Rounded.Refresh, contentDescription = "刷新")
            }
            OutlinedTextField(
                value = activeTab.urlInput,
                onValueChange = { activeTab.urlInput = it },
                placeholder = { Text("输入网址，如 https://example.com") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { goTo(activeTab.urlInput) }),
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { toggleBookmark() }) {
                Icon(
                    if (isBookmarked) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    contentDescription = if (isBookmarked) "取消收藏" else "收藏",
                    tint = if (isBookmarked) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface
                )
            }
            IconButton(onClick = { goTo(activeTab.urlInput) }) {
                Icon(Icons.Rounded.Search, contentDescription = "前往")
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().background(toolbarSurface)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("去广告", style = MaterialTheme.typography.bodyMedium)
            Switch(
                checked = adBlockEnabled,
                onCheckedChange = {
                    adBlockEnabled = it
                    prefs.edit().putBoolean(PREF_ADBLOCK, it).apply()
                    // javaScriptCanOpenWindowsAutomatically 恒为 true（item 35）：
                    // 必须是 true，onCreateWindow 才会被回调，放行与否由它里面定；
                    // 之前这里随开关关掉它，播放器靠 window.open 开新窗口的做法会被静默拦死。
                }
            )
            if (blockedCount > 0) {
                Text(
                    "已拦截 $blockedCount",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { showFilterDialog = true }) {
                    Text(if (customRuleCount > 0) "过滤器（$customRuleCount）" else "过滤器")
                }
                TextButton(onClick = { showBookmarks = true }) { Text("书签") }
                TextButton(onClick = { runScan() }) { Text("扫描本页") }
                TextButton(
                    enabled = activeTab.foundUrls.isNotEmpty(),
                    onClick = { showPicker = true }
                ) { Text("发现 ${activeTab.foundUrls.size} 个") }
            }
        }
        if (activeTab.progress in 1..99) {
            LinearProgressIndicator(
                progress = { activeTab.progress / 100f },
                modifier = Modifier.fillMaxWidth()
            )
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            // 容器只装当前标签的 WebView；切换标签时换子 view，不同时挂多个（item 36）。
            // 切到别的底部标签再回来，容器会重建，WebView 从旧容器摘下再挂回来，不销毁。
            AndroidView(
                factory = { ctx -> FrameLayout(ctx) },
                modifier = Modifier.fillMaxSize(),
                update = { container -> syncActiveWebView(container) },
                onRelease = { container -> container.removeAllViews() }
            )
        }
    }

    if (showPicker) {
        // 展示分组（item 35）：播放列表最前，完整文件其次，.ts 分片折叠成一组。
        // 收集逻辑照常（一个不少收），只改展示和排序。
        val foundUrls = activeTab.foundUrls
        val playlists = foundUrls.filter { isPlaylistUrl(it.url) }
        val segments = foundUrls.filter { isSegmentUrl(it.url) }
        val others = foundUrls.filter { !isPlaylistUrl(it.url) && !isSegmentUrl(it.url) }
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text("发现的链接（${foundUrls.size}）") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 480.dp)) {
                    item(key = "expiry-hint") {
                        Text(
                            "抓到的链接有时效，尽快下载；同时下载太多时会排队等，签名可能先过期",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                    if (segments.isNotEmpty() && playlists.isEmpty()) {
                        item(key = "segments-only-warning") {
                            Text(
                                "只抓到了分片，没有抓到播放列表",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                        }
                    }
                    items(playlists, key = { it.url }) { item ->
                        FoundLinkRow(item, "播放列表") { url -> submitDownload(url) }
                    }
                    items(others, key = { it.url }) { item ->
                        FoundLinkRow(item, item.kind) { url -> submitDownload(url) }
                    }
                    if (segments.isNotEmpty()) {
                        item(key = "segments-header") {
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                TextButton(onClick = { segmentsExpanded = !segmentsExpanded }) {
                                    Text(
                                        if (segmentsExpanded) "分片（${segments.size} 个）▲"
                                        else "分片（${segments.size} 个）▼"
                                    )
                                }
                                Text(
                                    "单个只是片段，下整集请选上面的播放列表",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (segmentsExpanded) {
                            items(segments, key = { it.url }) { item ->
                                FoundLinkRow(item, "分片") { url -> submitDownload(url) }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPicker = false }) { Text("关闭") }
            },
            dismissButton = {
                TextButton(onClick = {
                    activeTab.foundUrls.clear()
                    activeTab.foundSet.clear()
                }) { Text("清空") }
            }
        )
    }

    if (showFilterDialog) {
        // 自定义过滤器对话框（item 36）：多行文本框，一行一条；保存后立即对新请求生效。
        var filterDraft by remember(showFilterDialog) { mutableStateOf(customFilterText) }
        AlertDialog(
            onDismissRequest = { showFilterDialog = false },
            title = { Text("自定义过滤器") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = filterDraft,
                        onValueChange = { filterDraft = it },
                        placeholder = { Text("一行一条，如：\n||example.com^\nads-keyword") },
                        minLines = 8,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "一行一条，保存后立即生效；只对 mdm 内置浏览器生效（不是改系统 hosts，不用 root）。支持 ||域名^ 写法，也支持关键词。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    prefs.edit().putString(PREF_CUSTOM_FILTERS, filterDraft).apply()
                    customFilterText = filterDraft
                    customRuleCount = parseCustomFilters(filterDraft).size
                    showFilterDialog = false
                    Toast.makeText(context, "已保存，立即生效", Toast.LENGTH_SHORT).show()
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showFilterDialog = false }) { Text("取消") }
            }
        )
    }

    if (showBookmarks) {
        // 书签列表（item 36）：点一下打开，点删除删掉。
        AlertDialog(
            onDismissRequest = { showBookmarks = false },
            title = { Text("书签（${bookmarks.size}）") },
            text = {
                if (bookmarks.isEmpty()) {
                    Text(
                        "还没有收藏，打开网页后点地址栏的星星收藏",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 480.dp)) {
                        items(bookmarks, key = { it.url }) { bookmark ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clickable {
                                        showBookmarks = false
                                        goTo(bookmark.url)
                                    }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        bookmark.title.ifBlank { bookmark.url },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Text(
                                        bookmark.url,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val updated = bookmarks.filter { it.url != bookmark.url }
                                        bookmarks = updated
                                        saveBookmarks(prefs, updated)
                                    },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Delete,
                                        contentDescription = "删除书签",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBookmarks = false }) { Text("关闭") }
            }
        )
    }
}
