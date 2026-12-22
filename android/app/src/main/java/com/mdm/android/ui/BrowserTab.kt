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
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
 * item 40（可设置内置广告过滤，AdAway 卡片样式；工具栏排版修）：
 *  - “过滤器”入口改成广告过滤设置页（对话框）：总开关“去广告”+“已拦截 N”
 *    从工具栏搬进来；每组是一个卡片（左边复选框、名称、地址小字、更新状态、
 *    右下角“Xk hosts”数量），不是一条条规则行：AdAway 官方 hosts、
 *    Pete Lowe blocklist、StevenBlack Unified、中文广告、弹窗广告、恼人广告，
 *    6 组默认全开；手动过滤器（item 36 的自定义规则）是设置页里的一个单独
 *    入口，点进去是原来的逐行编辑框；自定义源（用户自己加的名称+地址，和
 *    内置组一样有开关/数量/更新时间，可删除）。
 *  - 列表从网上下载更新（“更新过滤器”按钮下所有已开的组；开没下载过的组时
 *    先下载再开），缓存放应用私有文件目录 filesDir/adblock，一组一个文件；
 *    解析出的域名集合只放内存（启动时从缓存重建），不塞 SharedPreferences。
 *  - hosts + ABP 混合解析（逐行流式）：hosts 行取最后一个字段当域名，跳过
 *    # 注释、空行、localhost 等本机项和纯 IP；ABP 只取 ||域名^，
 *    @@||域名^ 记放行例外（匹配时例外优先）；跳过 ! 注释、##/#@#/#%# 元素
 *    隐藏与脚本规则、/正则/、URL 片段。现有内置的约 67 个中文广告域名清单
 *    保留，作为一直生效的内置基线（不用下载、不单独成卡）。
 *  - 网站白名单：设置页里加域名加白，白名单里的站不拦截（shouldBlockUrl
 *    里先查白名单），支持删除。
 *  - 工具栏第二行只剩过滤器/书签/扫描本页 + 右边“发现 N 个”（单行不换行），
 *    “去广告”开关和“已拦截 N”不再占工具栏位置。
 *  - 地址栏去掉后面的搜索（放大镜）按钮，只剩后退/前进/刷新/输入框/星星；
 *    输入框本来就有 imeAction=Go + onGo 提交（回车走通），只删按钮，并在
 *    onGo 里补上收起键盘；输入框占满剩余宽度。（后退按钮在 item 42 去掉了，
 *    见下面。）
 *
 * item 42（历史记录 + 地址栏排版；YouTube 修法已撤）：
 *  - YouTube 开去广告就加载不了：用户在 154 上试出是三组 AdGuard ABP 规则
 *    （中文广告 filter_224、弹窗广告 filter_19、恼人广告 filter_14）的问题，
 *    关掉三组就正常了，不用修；item 42 里那套 overlay 脚本修法已整个撤掉，
 *    OVERLAY_BLOCK_JS 恢复原样。
 *  - 历史记录：主页面加载完成时记一条（标题+网址+时间），存 mdm_settings 的
 *    browser_history（JSON 数组，照抄书签做法），最多 100 条，同网址只留
 *    最新一条放最前面；工具栏第二行“书签”旁边加“历史”按钮，点开对话框
 *    （照抄书签对话框）：标题+网址小字+时间，点一条打开，每条可删，左下角
 *    “清空全部”；不记 about:blank 和空地址。
 *  - 地址栏去掉后退按钮，只留前进（系统返回手势/返回键还能后退）；输入框
 *    移到最左边，新顺序：输入框（占满剩余宽度）→ 前进 → 刷新 → 星星书签。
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
 *  - 广告过滤只按域名拦（item 40）：不做元素隐藏（## 规则不解析）；弹窗广告
 *    和恼人广告两个 ABP 列表里很多是隐藏元素/脚本规则（##、#%#），在 mdm 里
 *    只取其中能取的 ||域名^，效果不如完整广告拦截器；首次下载较重
 *    （StevenBlack 约 2.5MB、恼人广告约 4.8MB），解析在后台线程做；
 *    列表更新需要联网，失败时留旧缓存。
 */
private const val PREF_ADBLOCK = "browser_adblock"
/** 隐形广告遮罩拦截（adblock-overlay）单独开关，默认开；总开关关了就不注。 */
private const val PREF_OVERLAY_BLOCK = "browser_overlay_block"
private const val PREF_CUSTOM_FILTERS = "browser_custom_filters"
private const val PREF_BOOKMARKS = "browser_bookmarks"
private const val PREF_HISTORY = "browser_history"
private const val PREF_FILTER_META = "browser_filter_meta"
private const val PREF_WHITELIST = "browser_whitelist"
private const val PREF_CUSTOM_SOURCES = "browser_filter_sources"
/** 每组过滤器的开关存在各自的键：browser_filter_enabled_<id>。 */
private const val PREF_FILTER_ENABLED_PREFIX = "browser_filter_enabled_"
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
    "growingio.com",
    // 影视站广告联盟脚本域名（2026-12-15 qwmkv/66s6 实测）：脚本注入随机标签
    // 自定义元素 + base64 data URI 背景图横幅，子域名数字轮换，按后缀匹配。
    "qiq15od.com",
    "82gd88v.com",
    "iaqienbz.com"
)

private val MEDIA_EXTS = setOf(
    "m3u8", "mp4", "m4v", "m4a", "mp3", "webm", "mkv", "mov", "avi", "flv", "ts",
    "aac", "ogg", "opus", "wav", "apk", "zip", "rar", "7z", "pdf", "epub", "exe",
    "dmg", "torrent"
)

private data class FoundLink(val url: String, val kind: String)

private data class Bookmark(val title: String, val url: String)
private data class HistoryEntry(val title: String, val url: String, val time: Long)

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

/**
 * HLS 去重归一化（2026-12-22）：同一视频的总清单和分清单算同一个任务。
 * 例：…/31506_c8045671/index.m3u8（总清单）与
 *     …/31506_c8045671/3000k/hls/mixed.m3u8（3000k 分清单）
 * 归一化键都取视频目录 …/31506_c8045671，比较时键相同即重复。
 *
 * 规则（只对 http/https 的 .m3u8，其余链接返回 null、只走原样字符串去重）：
 *  - 文件名是通用清单名（index/playlist/master/mixed/chunklist/media/video/
 *    stream/hls/main/default，可带 -_ 后缀如 index_720、chunklist_w123）或
 *    清晰度/码率名（1080P.m3u8、3000k.m3u8）时，键 = 所在目录，再把目录尾部
 *    的分清单段逐段剥掉：hls、mixed、清晰度（720p/4k/hd…）、码率（3000k、
 *    1500kbps…）、分辨率（1280x720），含 hls-720p 这类组合段；
 *  - 文件名有实际意义（如剧名/集数 12.m3u8）时不剥目录，键 = 目录+文件名，
 *    免得同目录不同集被误判；例外：文件名正好等于剥完后目录的最后一段
 *    （…/31506/3000k/hls/31506.m3u8），按视频目录归一；
 *  - 剥完目录为空（站点根目录下的清单）返回 null，不归一，免得不同视频
 *    在根目录撞键；纯数字目录段不剥（可能是集数，如 …/show/12/index.m3u8）；
 *  - 协议 http/https 视为相同，host 转小写，默认端口去掉；查询串只去掉
 *    签名类易变参数（token/sign/expires/auth_key…），其余参数保留并排序，
 *    免得靠 ?id= 区分集数的链接被误判，刷新换签名又能认出是同一条。
 *
 * 代价：不同清晰度的分清单（720k 与 3000k）键也相同，想换清晰度重下要先
 * 删旧任务；目录本身是剧集目录、集数只藏在分清单内部时也会误判重复。
 */
private val HLS_GENERIC_STEM = Regex(
    "^(index|playlist|master|mixed|chunklist|media|video|stream|hls|main|default)([-_].*)?$",
    RegexOption.IGNORE_CASE
)
private val HLS_QUALITY_SEGMENT = Regex(
    "^(\\d{3,4}p|4k|8k|2k|hd|sd|fhd|uhd|qhd)$", RegexOption.IGNORE_CASE
)
private val HLS_BITRATE_SEGMENT = Regex(
    "^(\\d{3,5}k|\\d+(\\.\\d+)?(kbps|mbps)|\\d{3,4}x\\d{3,4})$", RegexOption.IGNORE_CASE
)
private val HLS_VOLATILE_QUERY_KEYS = setOf(
    "token", "access_token", "sign", "signature", "expires", "expire", "expiry",
    "auth_key", "authkey", "policy", "hdnea", "hdnts", "timestamp", "ts", "nonce"
)

/** 目录尾段是不是分清单段（hls/mixed/清晰度/码率/分辨率，含 hls-720p 组合）。 */
private fun isHlsVariantSegment(segment: String): Boolean {
    var s = segment.lowercase()
    if (s == "hls" || s == "mixed") return true
    if (s.startsWith("hls-") || s.startsWith("hls_")) s = s.substring(4)
    if (s.endsWith("-hls") || s.endsWith("_hls")) s = s.dropLast(4)
    return HLS_QUALITY_SEGMENT.matches(s) || HLS_BITRATE_SEGMENT.matches(s)
}

/** m3u8 链接的归一化去重键；不适用归一的链接返回 null。 */
private fun hlsDedupeKey(url: String): String? {
    val uri = runCatching { Uri.parse(url.trim()) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return null
    val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
    val segments = runCatching { uri.pathSegments }.getOrNull()
        ?.filter { it.isNotEmpty() } ?: return null
    val fileName = segments.lastOrNull() ?: return null
    if (!fileName.endsWith(".m3u8", ignoreCase = true)) return null
    val stem = fileName.dropLast(".m3u8".length)
    val dir = segments.dropLast(1).toMutableList()
    val genericStem = HLS_GENERIC_STEM.matches(stem) ||
        HLS_QUALITY_SEGMENT.matches(stem) || HLS_BITRATE_SEGMENT.matches(stem)
    val identity: String = if (genericStem) {
        while (dir.size > 1 && isHlsVariantSegment(dir.last())) dir.removeAt(dir.lastIndex)
        // 剥完只剩一段且它本身是分清单段（如 /3000k/mixed.m3u8）：没有视频
        // 身份段，不归一。
        if (dir.isEmpty() || (dir.size == 1 && isHlsVariantSegment(dir[0]))) return null
        dir.joinToString("/")
    } else {
        val stripped = dir.toMutableList()
        while (stripped.size > 1 && isHlsVariantSegment(stripped.last())) {
            stripped.removeAt(stripped.lastIndex)
        }
        if (stripped.isNotEmpty() && stripped.last() == stem &&
            !(stripped.size == 1 && isHlsVariantSegment(stripped[0]))
        ) {
            stripped.joinToString("/")
        } else {
            (dir + fileName).joinToString("/")
        }
    }
    val port = uri.port.takeIf { it > 0 && it != 80 && it != 443 }
    val authority = if (port == null) host else "$host:$port"
    val query = uri.query?.split('&')
        ?.filter { it.isNotBlank() }
        ?.filter { it.substringBefore('=').lowercase() !in HLS_VOLATILE_QUERY_KEYS }
        ?.sorted()
        ?.joinToString("&") ?: ""
    return if (query.isEmpty()) "$authority/$identity" else "$authority/$identity?$query"
}

/** 与已有任务是否重复：原样相同，或 m3u8 归一化键相同（总清单 vs 分清单）。 */
private fun isDuplicateTaskUrl(url: String, existingTaskUrls: Set<String>): Boolean {
    if (url in existingTaskUrls) return true
    val key = hlsDedupeKey(url) ?: return false
    return existingTaskUrls.any { hlsDedupeKey(it) == key }
}

/** 两条链接是不是同一视频的总/分清单（归一化键相同且非空）。 */
private fun isSameHlsVideo(urlA: String, urlB: String): Boolean {
    val keyA = hlsDedupeKey(urlA) ?: return false
    return keyA == hlsDedupeKey(urlB)
}

private fun isSegmentUrl(url: String): Boolean {
    val lower = url.lowercase()
    if (".m3u8" in lower) return false
    val ext = lower.substringBefore('?').substringBefore('#').substringAfterLast('.', "")
    return ext == "ts"
}

/** 外挂字幕（item 49）：独立的字幕文件，和视频分开下、存同名文件。 */
private val SUBTITLE_EXTS = setOf("srt", "vtt")

private fun isSubtitleUrl(url: String): Boolean {
    val lower = url.lowercase()
    val ext = lower.substringBefore('?').substringBefore('#').substringAfterLast('.', "")
    return ext in SUBTITLE_EXTS
}

/** 视频链接（item 49 配对判断用）：播单和常见视频格式，分片不算。 */
private fun isVideoUrl(url: String): Boolean {
    val lower = url.lowercase()
    if (".m3u8" in lower) return true
    val ext = lower.substringBefore('?').substringBefore('#').substringAfterLast('.', "")
    return ext in setOf("mp4", "m4v", "mkv", "webm", "mov", "avi", "flv")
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

/** 历史记录（item 42）：mdm_settings 的 browser_history，JSON 数组，每项 {"t": 标题, "u": 网址, "ts": 毫秒时间戳}。 */
private fun loadHistory(prefs: SharedPreferences): List<HistoryEntry> {
    val raw = prefs.getString(PREF_HISTORY, "") ?: return emptyList()
    if (raw.isBlank()) return emptyList()
    return try {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i) ?: return@mapNotNull null
            val url = obj.optString("u").trim()
            if (url.isBlank()) return@mapNotNull null
            HistoryEntry(title = obj.optString("t").trim(), url = url, time = obj.optLong("ts", 0L))
        }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun saveHistory(prefs: SharedPreferences, list: List<HistoryEntry>) {
    val arr = JSONArray()
    for (h in list) {
        arr.put(JSONObject().put("t", h.title).put("u", h.url).put("ts", h.time))
    }
    prefs.edit().putString(PREF_HISTORY, arr.toString()).apply()
}

/** 历史记录的时间显示（item 42）：今天的只显示 HH:mm，其余显示 MM-dd HH:mm。 */
private fun formatHistoryTime(time: Long): String {
    val dayFmt = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
    val sameDay = dayFmt.format(Date(time)) == dayFmt.format(Date(System.currentTimeMillis()))
    return SimpleDateFormat(if (sameDay) "HH:mm" else "MM-dd HH:mm", Locale.getDefault()).format(Date(time))
}

/**
 * 广告过滤源（item 40，AdAway 卡片样式；hosts + ABP 混合）。
 * 6 组默认全开（和 AdAway 截图里全勾上一致）；没下载过的显示“未下载”，
 * 点“更新过滤器”才下载。现有内置的约 67 个中文广告域名清单（AD_DOMAINS）
 * 保留，作为一直生效的内置基线（不用下载、不单独成卡）。
 */
private data class FilterSourceDef(
    val id: String,
    val name: String,
    val url: String,
    val defaultEnabled: Boolean
)

private val BUILTIN_FILTER_SOURCES = listOf(
    FilterSourceDef(
        "adaway", "AdAway 官方 hosts",
        "https://adaway.org/hosts.txt", true
    ),
    FilterSourceDef(
        "peterlowe", "Pete Lowe blocklist hosts",
        "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext",
        true
    ),
    FilterSourceDef(
        "stevenblack", "StevenBlack Unified hosts",
        "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts", true
    ),
    FilterSourceDef(
        "cn_ads", "中文广告",
        "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_224_Chinese/filter.txt",
        true
    ),
    FilterSourceDef(
        "popups", "弹窗广告",
        "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_19_Annoyances_Popups/filter.txt",
        true
    ),
    FilterSourceDef(
        "annoyances", "恼人广告",
        "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_14_Annoyances/filter.txt",
        true
    )
)

/** 用户自己加的过滤器源（item 40）：存在 PREF_CUSTOM_SOURCES，JSON 数组。 */
private data class CustomFilterSource(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean
)

/** 一组列表的下载信息：解析出的域名数、文件大小、更新时间（毫秒）。 */
private data class FilterMeta(val count: Int, val sizeBytes: Long, val updatedMillis: Long)

/** 下载列表解析出的域名集合（只放内存；开关/更新后重建）。 */
private class FilterDomainSets {
    @Volatile var blocked: Set<String> = emptySet()
    @Volatile var exceptions: Set<String> = emptySet()
}

private fun isFilterEnabledById(prefs: SharedPreferences, id: String, default: Boolean): Boolean =
    prefs.getBoolean(PREF_FILTER_ENABLED_PREFIX + id, default)

private fun isFilterEnabled(prefs: SharedPreferences, def: FilterSourceDef): Boolean =
    isFilterEnabledById(prefs, def.id, def.defaultEnabled)

private fun setFilterEnabled(prefs: SharedPreferences, id: String, enabled: Boolean) {
    prefs.edit().putBoolean(PREF_FILTER_ENABLED_PREFIX + id, enabled).apply()
}

/** hosts 缓存目录：应用私有文件目录下的 adblock 子目录，一组一个文件。 */
private fun filterCacheDir(context: Context): File =
    File(context.filesDir, "adblock").apply { if (!exists()) mkdirs() }

private fun filterCacheFile(context: Context, id: String): File =
    File(filterCacheDir(context), "$id.txt")

/** hosts 文件里要跳过的本机项（别把 localhost 当广告域名收进去）。 */
private val LOCALHOST_NAMES = setOf(
    "localhost", "localhost.localdomain", "local", "broadcasthost",
    "ip6-localhost", "ip6-loopback", "ip6-allnodes", "ip6-allrouters", "ip6-allhosts"
)

private fun isValidDomain(d: String): Boolean {
    if (!d.contains('.')) return false
    if (d.startsWith(".") || d.endsWith(".") || d.startsWith("-") || d.endsWith("-")) return false
    if (".." in d) return false
    return d.all { it.isLetterOrDigit() || it == '.' || it == '-' }
}

/** 纯 IP 字面量（IPv4 四段数字，或含冒号的 IPv6）：不要当域名。 */
private fun isIpLiteral(s: String): Boolean {
    if (':' in s) return true
    val parts = s.split('.')
    return parts.size == 4 && parts.all { it.isNotEmpty() && it.all { c -> c.isDigit() } }
}

/** 从一条 ABP 规则里取域名（只处理 ||域名^ 形式）；取不到返回 null。 */
private fun extractAbpDomain(rule: String): String? {
    var r = rule.trim()
    if (r.startsWith("||")) r = r.substring(2)
    // 去掉 $ 后面的选项（如 $third-party、$document）。
    val dollar = r.indexOf('$')
    if (dollar >= 0) r = r.substring(0, dollar)
    // 去掉 ^ 后面的部分。
    val caret = r.indexOf('^')
    if (caret >= 0) r = r.substring(0, caret)
    // 去掉路径。
    val slash = r.indexOf('/')
    if (slash >= 0) r = r.substring(0, slash)
    r = r.trim().lowercase()
    if (r.isEmpty()) return null
    if ('*' in r) return null // 通配符域名没法按后缀匹配，跳过。
    if (!isValidDomain(r)) return null
    return r
}

/**
 * 过滤器列表解析（item 40）：hosts + ABP 混合，逐行流式读，不整段进内存。
 * 返回（拦截域名集合，放行例外集合）。
 *  - hosts 行：`IP 域名`（空格或 Tab 分隔）或单独一个域名，取最后一个字段当域名；
 *    跳过 # 注释、空行、本机项和纯 IP。
 *  - ABP 域名规则：只取 ||域名^（去掉后面的 $选项）；@@||域名^ 是放行规则，记例外集合。
 *  - 跳过：! 注释、[Adblock ...] 头、## / #@# / #%# 元素隐藏与脚本规则、/正则/、
 *    URL 片段规则、不含域名的行。弹窗广告/恼人广告两个 ABP 列表里很多是隐藏元素/
 *    脚本规则（##、#%#），按域名拦用不上，只取其中能取的 ||域名^。
 */
private fun parseFilterLines(reader: BufferedReader): Pair<Set<String>, Set<String>> {
    val blocked = mutableSetOf<String>()
    val exceptions = mutableSetOf<String>()
    var line: String?
    while (reader.readLine().also { line = it } != null) {
        val raw = line!!.trim()
        if (raw.isEmpty()) continue
        if (raw.startsWith("!")) continue
        if (raw.startsWith("[")) continue
        if (raw.startsWith("#")) continue
        if ("##" in raw || "#@#" in raw || "#%#" in raw) continue
        if (raw.startsWith("@@")) {
            val domain = extractAbpDomain(raw.substring(2))
            if (domain != null) exceptions.add(domain)
            continue
        }
        if (raw.startsWith("||")) {
            val domain = extractAbpDomain(raw)
            if (domain != null) blocked.add(domain)
            continue
        }
        if (raw.startsWith("/")) continue
        // hosts 行：取最后一个字段当域名。
        val domain = raw.split(Regex("\\s+")).last().trim().lowercase()
        if (domain.isEmpty()) continue
        if (domain in LOCALHOST_NAMES) continue
        if (isIpLiteral(domain)) continue
        if (!isValidDomain(domain)) continue
        blocked.add(domain)
    }
    return blocked to exceptions
}

private fun parseFilterFile(file: File): Pair<Set<String>, Set<String>> {
    if (!file.exists()) return emptySet<String>() to emptySet()
    return try {
        BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8)).use { parseFilterLines(it) }
    } catch (_: Exception) {
        emptySet<String>() to emptySet()
    }
}

/** host 按后缀匹配域名集合（和 isAdUrl 的匹配语义一致，走 HashSet 查后缀，量大也不慢）。 */
private fun hostInDomainSet(host: String, set: Set<String>): Boolean {
    var h = host.lowercase()
    while (true) {
        if (h in set) return true
        val dot = h.indexOf('.')
        if (dot < 0) return false
        h = h.substring(dot + 1)
    }
}

private fun hostOf(url: String): String? = try {
    Uri.parse(url).host?.lowercase()
} catch (_: Exception) {
    null
}

/** 近似注册域（最后两段，co.uk 这类取三段）：弹窗同站判断用，不追求 PSL 精确。 */
private fun registrableDomain(host: String): String {
    val parts = host.lowercase().split('.').filter { it.isNotEmpty() }
    if (parts.size <= 2) return parts.joinToString(".")
    val secondLevel = setOf("co", "com", "net", "org", "ac", "gov", "edu")
    val take = if (parts[parts.size - 2] in secondLevel && parts.last().length == 2) 3 else 2
    return parts.takeLast(take).joinToString(".")
}

private fun sameSite(hostA: String?, hostB: String?): Boolean =
    hostA != null && hostB != null && registrableDomain(hostA) == registrableDomain(hostB)

/** 登录/支付类弹窗放行：OAuth、扫码登录、验证码、收银台常跨域开窗，拦了就登不进去。 */
private fun isLoginLikeUrl(url: String): Boolean {
    val lower = url.lowercase()
    return listOf(
        "accounts.", "oauth", "openid", "/login", "login.", "/auth", "auth.",
        "/sso", "sso.", "passport", "captcha", "/verify", "verify.",
        "/pay", "pay.", "checkout", "alipay", "wechat", "wxpay", "qrconnect"
    ).any { it in lower }
}

/** 弹窗目标是下载文件：不打开页面，直接进下载流程（网盘真下载常是新窗口直链）。 */
private fun isDownloadLikeUrl(url: String): Boolean {
    if (isMediaUrl(url) || isSubtitleUrl(url)) return true
    val ext = url.lowercase().substringBefore('?').substringBefore('#')
        .substringAfterLast('.', "")
    if (ext in setOf(
            "apk", "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso", "img",
            "exe", "msi", "dmg", "pkg", "deb", "rpm", "torrent", "pdf", "epub",
            "mobi", "azw3", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "bin"
        )
    ) return true
    // 网盘/CDN 真下载常是无扩展名直链，路径带 download/file 字样。
    val path = url.lowercase().substringBefore('?').substringBefore('#')
    return "/download" in path || "download." in path || "/down/" in path ||
        "/file/" in path || path.endsWith("/file")
}

/** 下载信息存取：PREF_FILTER_META，一个 JSON 对象，id -> {"c": 规则数, "s": 大小, "u": 更新时间}。 */
private fun loadFilterMeta(prefs: SharedPreferences): Map<String, FilterMeta> {
    val raw = prefs.getString(PREF_FILTER_META, "") ?: return emptyMap()
    if (raw.isBlank()) return emptyMap()
    return try {
        val obj = JSONObject(raw)
        val out = mutableMapOf<String, FilterMeta>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val m = obj.optJSONObject(k) ?: continue
            out[k] = FilterMeta(count = m.optInt("c"), sizeBytes = m.optLong("s"), updatedMillis = m.optLong("u"))
        }
        out
    } catch (_: Exception) {
        emptyMap()
    }
}

private fun saveFilterMeta(prefs: SharedPreferences, meta: Map<String, FilterMeta>) {
    val obj = JSONObject()
    for ((k, v) in meta) {
        obj.put(k, JSONObject().put("c", v.count).put("s", v.sizeBytes).put("u", v.updatedMillis))
    }
    prefs.edit().putString(PREF_FILTER_META, obj.toString()).apply()
}

/** 网站白名单（item 40）：一行一个域名；白名单里的站不拦截。 */
private fun loadWhitelist(prefs: SharedPreferences): List<String> {
    val raw = prefs.getString(PREF_WHITELIST, "") ?: return emptyList()
    return raw.lines().map { it.trim().lowercase() }
        .filter { it.isNotEmpty() && isValidDomain(it) }.distinct()
}

private fun saveWhitelist(prefs: SharedPreferences, list: List<String>) {
    prefs.edit().putString(PREF_WHITELIST, list.joinToString("\n")).apply()
}

private fun isWhitelisted(url: String, prefs: SharedPreferences): Boolean {
    val host = hostOf(url) ?: return false
    val list = loadWhitelist(prefs)
    if (list.isEmpty()) return false
    return list.any { host == it || host.endsWith(".$it") }
}

/**
 * YouTube 豁免点击守卫（CLICK_GUARD_JS）：整页是 ytm-* 自定义元素，
 * 视频卡片缩略图是 absolute 定位的 img/透明覆盖层，点击穿透逻辑会把
 * 它误判成盖住链接的透明点击层，pointerdown 拦下真点击、抬手补发
 * 合成 click；YouTube 的 SPA 导航不认这个合成 click，随后真实 click
 * 又被防重复窗口吞掉，表现就是点其他视频没反应。YouTube 本身没有
 * 网盘式点击劫持，豁免注入；域名拦截（shouldBlockUrl）不受影响，
 * 广告域名照常拦。脚本内另有一道同名检查兜底重定向落点。
 */
private fun isClickGuardExempt(url: String): Boolean {
    val host = hostOf(url) ?: return false
    return host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com") ||
        host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com")
}

/** 自定义源存取（item 40）：PREF_CUSTOM_SOURCES，JSON 数组，每项 {"id", "n": 名称, "u": 地址, "e": 开关}。 */
private fun loadCustomSources(prefs: SharedPreferences): List<CustomFilterSource> {
    val raw = prefs.getString(PREF_CUSTOM_SOURCES, "") ?: return emptyList()
    if (raw.isBlank()) return emptyList()
    return try {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = obj.optString("id").trim()
            val name = obj.optString("n").trim()
            val url = obj.optString("u").trim()
            if (id.isBlank() || name.isBlank() || url.isBlank()) return@mapNotNull null
            CustomFilterSource(id = id, name = name, url = url, enabled = obj.optBoolean("e", false))
        }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun saveCustomSources(prefs: SharedPreferences, list: List<CustomFilterSource>) {
    val arr = JSONArray()
    for (s in list) {
        arr.put(JSONObject().put("id", s.id).put("n", s.name).put("u", s.url).put("e", s.enabled))
    }
    prefs.edit().putString(PREF_CUSTOM_SOURCES, arr.toString()).apply()
}

/**
 * 下载一组过滤器列表到缓存文件（item 40）：后台线程跑，流式复制不整段进内存；
 * 下完解析出域名数，回调 (ok, domainCount, sizeBytes) 在下载线程执行，调用方自己
 * post 回主线程。失败留旧缓存（不删目标文件）；一个域名都没解析出来也当失败。
 */
private fun downloadFilterList(
    context: Context,
    id: String,
    url: String,
    onDone: (ok: Boolean, domainCount: Int, sizeBytes: Long) -> Unit
) {
    Thread {
        var ok = false
        var count = 0
        var size = 0L
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 120000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
            )
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                throw java.io.IOException("HTTP ${conn.responseCode}")
            }
            val dir = filterCacheDir(context)
            val tmp = File(dir, "$id.tmp")
            val target = File(dir, "$id.txt")
            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(8192)
                    var n: Int
                    while (input.read(buf).also { n = it } != -1) output.write(buf, 0, n)
                }
            }
            size = tmp.length()
            val (parsedBlocked, parsedExceptions) = parseFilterFile(tmp)
            count = parsedBlocked.size + parsedExceptions.size
            if (count == 0) throw java.io.IOException("no domains parsed")
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            ok = true
        } catch (_: Exception) {
            ok = false
        }
        onDone(ok, count, size)
    }.start()
}

/**
 * 从 prefs 和缓存文件重建拦截域名集合（启动时 + 开关/更新后调；调用方放后台线程）。
 * 内置的约 67 个中文广告域名（AD_DOMAINS）是常驻基线，不走这里，由 isAdUrl 直接查。
 */
private fun rebuildFilterDomains(context: Context, prefs: SharedPreferences): Pair<Set<String>, Set<String>> {
    val blocked = mutableSetOf<String>()
    val exceptions = mutableSetOf<String>()
    for (def in BUILTIN_FILTER_SOURCES) {
        if (!isFilterEnabled(prefs, def)) continue
        val (b, e) = parseFilterFile(filterCacheFile(context, def.id))
        blocked.addAll(b)
        exceptions.addAll(e)
    }
    for (src in loadCustomSources(prefs)) {
        if (!src.enabled) continue
        val (b, e) = parseFilterFile(filterCacheFile(context, src.id))
        blocked.addAll(b)
        exceptions.addAll(e)
    }
    return blocked to exceptions
}

/** 卡片右下角的数量（AdAway 的样子）：域名数四舍五入到 k，如 80608 显示 81k hosts；不足 1k 显示具体数字。 */
private fun formatHostsCount(count: Int): String {
    return if (count >= 1000) "${(count + 500) / 1000}k hosts" else "$count hosts"
}

private fun formatFilterTime(millis: Long): String {
    if (millis <= 0) return "未知"
    return try {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
    } catch (_: Exception) {
        "未知"
    }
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
/** 清晰度/画质标签（item 41）：1080P/720P/480P/4K/8K/HD/SD 这类只是清晰度，不是名字。 */
private val QUALITY_LABEL = Regex("^(\\d{3,4}p|4k|8k|hd|sd|fhd|uhd|qhd|2k)$", RegexOption.IGNORE_CASE)

/**
 * 地址里猜出来的名字是不是正经文件名。
 * 没意义的：index.m3u8、index_xxx.ts、playlist/master/mixed 这类通用播放列表名、
 * seg-12.ts 这类分片名、纯数字、纯哈希（16 位以上十六进制串）、
 * 1080P/720P/4K/HD 这类清晰度标签（ppnix 的 /info/m3u8/{id}/1080P.m3u8）。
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
    if (QUALITY_LABEL.matches(stem)) return false
    return true
}

/**
 * 集数标记（item 43）：标题里已有集数时不用再补。
 * 认：中文“第12集/第12话”、EP12/E12（前面不能是字母或数字，免得 STEP12 这类误伤）、S01E12。
 */
private val EPISODE_IN_TITLE = listOf(
    Regex("第\\d+[集话]"),
    Regex("(?<![A-Za-z0-9])EP?\\d+", RegexOption.IGNORE_CASE),
    Regex("S\\d+E\\d+", RegexOption.IGNORE_CASE)
)

/** 标题里是不是已经有集数标记（大小写不敏感）。 */
private fun titleHasEpisode(title: String): Boolean {
    return EPISODE_IN_TITLE.any { it.containsMatchIn(title) }
}

/**
 * 从地址里找集数（item 43）：播电视剧时页面标题常常只有剧名、没有集数，集数藏在地址里。
 * 顺序：中文“第12集/第12话”→ S01E12 → EP12 → E12 → episode-12 → 最后一段纯数字。
 * 1080P/720P/4K 这类清晰度标签不是集数；纯数字只取 1..9999，且 1900..2099 当年份不取、
 * 超过 4 位的当视频 ID 不取。
 */
private fun extractEpisodeNumber(url: String): Int? {
    val decoded = runCatching {
        URLDecoder.decode(url.substringBefore('?').substringBefore('#'), "UTF-8")
    }.getOrNull() ?: url.substringBefore('?').substringBefore('#')
    Regex("第(\\d+)[集话]").find(decoded)?.groupValues?.getOrNull(1)?.toIntOrNull()
        ?.takeIf { it in 1..9999 }?.let { return it }
    Regex("S\\d+E(\\d+)", RegexOption.IGNORE_CASE).find(decoded)?.groupValues?.getOrNull(1)?.toIntOrNull()
        ?.takeIf { it in 1..9999 }?.let { return it }
    Regex("(?<![A-Za-z0-9])EP(\\d+)", RegexOption.IGNORE_CASE).find(decoded)?.groupValues?.getOrNull(1)?.toIntOrNull()
        ?.takeIf { it in 1..9999 }?.let { return it }
    Regex("(?<![A-Za-z0-9])E(\\d+)", RegexOption.IGNORE_CASE).find(decoded)?.groupValues?.getOrNull(1)?.toIntOrNull()
        ?.takeIf { it in 1..9999 }?.let { return it }
    Regex("episode[-_]?(\\d+)", RegexOption.IGNORE_CASE).find(decoded)?.groupValues?.getOrNull(1)?.toIntOrNull()
        ?.takeIf { it in 1..9999 }?.let { return it }
    // 最后一段是纯数字（ppnix 的 /info/m3u8/{id}/12.m3u8 里的 12）。
    val lastStem = decoded.substringAfterLast('/').substringBeforeLast('.', "").trim()
    if (PURE_DIGITS.matches(lastStem)) {
        val n = lastStem.toIntOrNull()
        if (n != null && n in 1..9999 && n !in 1900..2099) return n
    }
    return null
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
        // 集数（item 43）：标题里没有集数时，从地址里找集数缀上（如“剧名”+ 12 →“剧名第12集”）。
        // 只在走页面标题定名这条路时补；地址文件名本身就是正经文件名时不动。
        val base = if (!titleHasEpisode(title)) {
            extractEpisodeNumber(url)?.let { ep -> "${title}第${ep}集" } ?: title
        } else {
            title
        }
        val name = if (ext != null && !base.endsWith(".$ext", ignoreCase = true)) "$base.$ext" else base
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
      return /\.(m3u8|mp4|m4v|m4a|mp3|webm|mkv|mov|avi|flv|ts|aac|ogg|opus|wav|srt|vtt)(\?|#|$)/i.test(u)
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
 * 点击层/空白区域广告跳转防护：
 * - 只处理覆盖页面大部分区域、透明且可疑的 fixed/absolute 元素；
 * - 保留链接、按钮、表单、媒体控件和播放器交互；
 * - 拦截普通空白区域点击后触发的 window.open/popunder。
 * 仅在浏览器去广告总开关开启时注入。
 */
private val CLICK_GUARD_JS = """
(function () {
  try {
    if (window.__mdmClickGuardInstalled) return;
    // YouTube 豁免（与 Kotlin 侧 isClickGuardExempt 同规则）：注入时机
    // 可能落在重定向前的旧页上下文，落点再判一次，SPA 点击不被吃。
    var guardHost = (location.hostname || '').toLowerCase();
    if (guardHost === 'youtu.be' || guardHost === 'youtube.com' ||
        guardHost.slice(-12) === '.youtube.com' ||
        guardHost === 'youtube-nocookie.com' ||
        guardHost.slice(-21) === '.youtube-nocookie.com') return;
    window.__mdmClickGuardInstalled = true;

    var lastSafeGesture = 0;
    var lastGestureWasAction = false;
    var scanTimer = 0;

    function area(el) {
      try {
        var r = el.getBoundingClientRect();
        return Math.max(0, r.width) * Math.max(0, r.height);
      } catch (e) { return 0; }
    }

    function isActionable(el) {
      try {
        for (var n = el, depth = 0; n && depth < 7; n = n.parentElement, depth++) {
          var tag = (n.tagName || '').toLowerCase();
          if (/^(a|button|input|select|textarea|label|summary|video|audio|iframe|object|embed)$/.test(tag)) return true;
          if (n.isContentEditable || n.getAttribute('role') === 'button' ||
              n.getAttribute('role') === 'link' || n.hasAttribute('onclick')) return true;
          if (n.closest && n.closest('[data-mdm-allow-click]')) return true;
        }
      } catch (e) {}
      return false;
    }

    function hasVisibleContent(el) {
      try {
        if ((el.innerText || '').trim().length > 0) return true;
        // 元素本身就是媒体也算有内容：只查子元素会把 absolute 定位的
        // 缩略图 img 误判成透明点击层（YouTube 视频卡片正是这种结构）。
        if (/^(img|video|audio|canvas|svg|iframe)$/.test((el.tagName || '').toLowerCase())) return true;
        return !!el.querySelector('img,video,audio,canvas,svg,input,select,textarea,button,iframe');
      } catch (e) { return true; }
    }

    function suspiciousOverlay(el) {
      try {
        if (!el || el === document.body || el === document.documentElement) return false;
        if (el.hasAttribute('data-mdm-allow-click')) return false;
        var ownTag = (el.tagName || '').toLowerCase();
        // 表单/媒体/播放器本体永不处理；普通 a/div 不再因“可点”免检——
        // 网盘点击层正是全屏透明 <a target=_blank>，以前被 isActionable 放过。
        if (/^(input|select|textarea|video|audio|iframe|object|embed|form)$/.test(ownTag)) return false;
        if (isActionable(el) && hasVisibleContent(el)) return false;

        var s = window.getComputedStyle(el);
        if (!s || (s.position !== 'fixed' && s.position !== 'absolute')) return false;
        if (s.display === 'none' || s.visibility === 'hidden' || s.pointerEvents === 'none') return false;

        var r = el.getBoundingClientRect();
        var vw = Math.max(document.documentElement.clientWidth, window.innerWidth || 0);
        var vh = Math.max(document.documentElement.clientHeight, window.innerHeight || 0);
        if (!vw || !vh) return false;

        var ratio = (Math.max(0, r.width) * Math.max(0, r.height)) / (vw * vh);
        var opacity = parseFloat(s.opacity || '1');
        var bg = (s.backgroundColor || '').replace(/\s+/g, '');
        var bgTransparent = bg === 'transparent' || /,0\)$/.test(bg);
        // opacity:1 但背景全透明、无可见内容的跨域链接层同样是点击劫持；
        // 同域透明层可能是播放器点按区，不动。
        var crossOriginLink = false;
        try {
          crossOriginLink = ownTag === 'a' && !!el.hostname &&
            el.hostname !== location.hostname;
        } catch (e) {}
        var transparent = opacity <= 0.10 ||
          (bgTransparent && !hasVisibleContent(el) && crossOriginLink);
        var coversScreen = ratio >= 0.32 &&
          r.width >= vw * 0.55 && r.height >= vh * 0.35;
        var suspiciousZ = false;
        var z = parseInt(s.zIndex, 10);
        if (!isNaN(z) && z >= 100) suspiciousZ = true;

        return coversScreen && (transparent || suspiciousZ && opacity <= 0.18);
      } catch (e) { return false; }
    }

    function neutralize(el) {
      if (!suspiciousOverlay(el)) return;
      try {
        el.style.setProperty('pointer-events', 'none', 'important');
        el.setAttribute('data-mdm-click-guard', '1');
      } catch (e) {}
    }

    function scan(root) {
      try {
        if (!root) root = document;
        if (root.nodeType === 1) neutralize(root);
        var nodes = root.querySelectorAll ? root.querySelectorAll('*') : [];
        for (var i = 0; i < nodes.length && i < 1800; i++) neutralize(nodes[i]);
      } catch (e) {}
    }

    function scheduleScan() {
      if (scanTimer) return;
      scanTimer = setTimeout(function () {
        scanTimer = 0;
        scan(document);
      }, 120);
    }

    document.addEventListener('DOMContentLoaded', scheduleScan, true);
    window.addEventListener('load', scheduleScan, true);
    window.addEventListener('resize', scheduleScan, true);
    window.addEventListener('scroll', scheduleScan, true);

    // 点击穿透：透明层盖住真按钮时，摘掉层并在抬手时把 click 补发给下面的
    // 可点元素，一次点中下载，不用先跳一次广告再回来点。只盖住按钮的小层
    // （面积够不上 suspiciousOverlay）也靠 elementsFromPoint 栈识别：
    // 栈顶是无可见内容、背景透明的 fixed/absolute 元素，下面有可点元素。
    var pendingThrough = null;
    var suppressClickUntil = 0;

    function layerOverActionable(x, y) {
      try {
        var stack = document.elementsFromPoint(x, y) || [];
        var layers = [];
        for (var i = 0; i < stack.length; i++) {
          var el = stack[i];
          if (el === document.body || el === document.documentElement) break;
          if (suspiciousOverlay(el)) { layers.push(el); continue; }
          var tag = (el.tagName || '').toLowerCase();
          if (/^(input|select|textarea|video|audio|iframe|object|embed|form)$/.test(tag)) break;
          if (isActionable(el) && hasVisibleContent(el)) {
            return layers.length ? { layers: layers, target: el } : null;
          }
          var st = window.getComputedStyle(el);
          var bg2 = (st.backgroundColor || '').replace(/\s+/g, '');
          var clear = parseFloat(st.opacity || '1') <= 0.10 ||
            ((bg2 === 'transparent' || /,0\)$/.test(bg2)) && !hasVisibleContent(el));
          if ((st.position === 'fixed' || st.position === 'absolute') && clear &&
              !el.hasAttribute('data-mdm-allow-click')) {
            layers.push(el);
            continue;
          }
          break;
        }
      } catch (e) {}
      return null;
    }

    document.addEventListener('pointerdown', function (ev) {
      try {
        var target = ev.target;
        lastGestureWasAction = isActionable(target);
        if (lastGestureWasAction) lastSafeGesture = Date.now();
        else lastSafeGesture = 0;
        pendingThrough = null;

        var hit = layerOverActionable(ev.clientX, ev.clientY);
        if (hit) {
          hit.layers.forEach(function (el) {
            try {
              el.style.setProperty('pointer-events', 'none', 'important');
              el.setAttribute('data-mdm-click-guard', '1');
            } catch (e) {}
          });
          pendingThrough = { target: hit.target, x: ev.clientX, y: ev.clientY, t: Date.now() };
          lastGestureWasAction = true;
          lastSafeGesture = Date.now();
          ev.preventDefault();
          ev.stopImmediatePropagation();
          return;
        }
        // 命中可疑透明覆盖层（下面没有可点元素）时，直接穿透该层。
        for (var n = target, depth = 0; n && depth < 5; n = n.parentElement, depth++) {
          if (suspiciousOverlay(n)) {
            neutralize(n);
            ev.preventDefault();
            ev.stopImmediatePropagation();
            return;
          }
        }
      } catch (e) {}
    }, true);

    document.addEventListener('pointerup', function (ev) {
      try {
        if (!pendingThrough) return;
        var p = pendingThrough;
        pendingThrough = null;
        var moved = Math.abs(ev.clientX - p.x) + Math.abs(ev.clientY - p.y);
        if (moved > 24 || Date.now() - p.t > 900) return;
        suppressClickUntil = Date.now() + 600;
        ev.preventDefault();
        ev.stopImmediatePropagation();
        var clickable = p.target.closest ?
          (p.target.closest('a,button,[role="button"],[role="link"],[onclick]') || p.target) :
          p.target;
        // 目标是包着链接的容器时 closest 向上找不到 a，合成 click 点在
        // 容器上 SPA 站点不认、真实 click 又被吞，等于没点。退而点
        // 容器里的第一个链接。
        if (clickable === p.target && p.target.querySelector) {
          var innerLink = p.target.querySelector('a[href]');
          if (innerLink) clickable = innerLink;
        }
        clickable.click();
      } catch (e) {}
    }, true);

    document.addEventListener('click', function (ev) {
      try {
        // 穿透补发的 click 之后，浏览器可能再生成一个真实 click，吞掉防重复触发。
        if (Date.now() < suppressClickUntil && !ev.isTrusted) return;
        if (Date.now() < suppressClickUntil && ev.isTrusted) {
          ev.preventDefault();
          ev.stopImmediatePropagation();
          return;
        }
        if (isActionable(ev.target)) {
          lastGestureWasAction = true;
          lastSafeGesture = Date.now();
          return;
        }
        lastGestureWasAction = false;
        lastSafeGesture = 0;

        for (var n = ev.target, depth = 0; n && depth < 5; n = n.parentElement, depth++) {
          if (suspiciousOverlay(n)) {
            neutralize(n);
            ev.preventDefault();
            ev.stopImmediatePropagation();
            return;
          }
        }
      } catch (e) {}
    }, true);

    // window.open 经常被广告脚本用于“点击页面任意位置即跳转”。
    // 真实链接/按钮触发的打开仍放行；空白区域触发的弹窗予以阻止。
    try {
      var originalOpen = window.open;
      function fakeWindow() {
        // 返回假窗口而不是 null：脚本以为弹窗成功，就不会走
        // “弹窗被拦就把当前页跳去广告”的兜底分支。
        var fake = {
          closed: false, opener: null,
          focus: function () {}, blur: function () {},
          close: function () { fake.closed = true; },
          postMessage: function () {},
          document: { write: function () {}, writeln: function () {}, close: function () {} }
        };
        fake.location = { href: '', assign: function () {}, replace: function () {} };
        fake.window = fake;
        return fake;
      }
      function openAllowed(url) {
        try {
          if (!url || url === 'about:blank') return false;
          var u = new URL(url, location.href);
          if (u.protocol !== 'http:' && u.protocol !== 'https:') return false;
          if (u.hostname === location.hostname) return true;
          var lower = u.href.toLowerCase();
          if (/(accounts\.|oauth|openid|\/login|login\.|\/auth|auth\.|\/sso|sso\.|passport|captcha|\/verify|verify\.|\/pay|pay\.|checkout|alipay|wechat|wxpay|qrconnect)/.test(lower)) return true;
          if (/\.(apk|zip|rar|7z|tar|gz|iso|exe|msi|dmg|torrent|pdf|epub|mp4|mkv|webm|mov|mp3|m4a|flac)(\?|#|$)/.test(lower)) return true;
          if (/(\/download|download\.|\/down\/|\/file\/|\/file$)/.test(lower.split('?')[0])) return true;
          return false;
        } catch (e) { return false; }
      }
      window.open = function (url, name, features) {
        try {
          var elapsed = Date.now() - lastSafeGesture;
          if (!lastGestureWasAction || elapsed > 900) {
            return fakeWindow();
          }
          // 点真按钮时广告脚本顺手 window.open 跨域广告页：以前因手势
          // 合法被放行，正是网盘头几次点击跳广告的主因。跨域且非
          // 登录/下载的弹窗一律挡下；同域、登录、下载直链放行，
          // 原生 onCreateWindow 再兜底判一次。
          if (!openAllowed(url)) return fakeWindow();
        } catch (e) { return fakeWindow(); }
        return originalOpen.apply(window, arguments);
      };
    } catch (e) {}

    // 识别横幅广告：既检查广告语义标记，也检查页面顶部/底部的大幅横向图片或 iframe。
    // 很多站点把广告包装成普通 img/a/div，不带 ad、banner 等 class，因此不能只依赖命名。
    function hideAdBanners(root) {
      try {
        root = root || document;
        var selector = 'iframe, img, a[href], [style*="background-image"], [id*="ad" i], [class*="ad" i], [id*="banner" i], [class*="banner" i], [data-ad], [aria-label*="广告"]';
        var nodes = [];
        if (root.nodeType === 1) nodes.push(root);
        if (root.querySelectorAll) {
          var found = root.querySelectorAll(selector);
          for (var i = 0; i < found.length && i < 1600; i++) nodes.push(found[i]);
        }
        // 横幅常是 body 的直接子元素（顶部静态条/底部 fixed 条），class 又不带 ad/banner、
        // 背景图写在 CSS 类里时上面的选择器根本选不中它；把 body 直接子元素补进来查。
        if (document.body && document.body.children) {
          var kids = document.body.children;
          for (var k = 0; k < kids.length; k++) {
            if (nodes.indexOf(kids[k]) < 0) nodes.push(kids[k]);
          }
        }
        var vw = Math.max(document.documentElement.clientWidth, window.innerWidth || 0);
        var vh = Math.max(document.documentElement.clientHeight, window.innerHeight || 0);
        if (!vw || !vh) return;

        nodes.forEach(function (el) {
          if (!el || !el.hasAttribute || el.hasAttribute('data-mdm-allow-click') ||
              (el.closest && el.closest('[data-mdm-allow-click]'))) return;
          var tag = (el.tagName || '').toLowerCase();
          var r = el.getBoundingClientRect();
          // 先用尺寸便宜地筛掉绝大多数普通链接/容器，再读 computedStyle（贵）。
          if (!/^(iframe|img)$/.test(tag) &&
              (r.width < vw * 0.55 || r.height < 40 || r.height > Math.min(420, vh * 0.5))) return;
          // 广告图经常由站点 CSS 类规则设置背景图，而不是写在 style 属性里；
          // 这里必须读 computedStyle，否则这类横幅会被前面的筛选条件直接漏掉。
          var style = getComputedStyle(el);
          var bgImage = style.backgroundImage || '';
          // 只认 url(...) 背景图；渐变（linear-gradient）多是站点自己的顶栏/按钮，不算广告图。
          var hasBackgroundImage = bgImage.indexOf('url(') >= 0;
          var knownTagEarly = /^(div|a|span|section|header|footer|nav|main|article|aside|ul|ol|li|p|h1|h2|h3|h4|h5|h6|table|form|button|input|select|textarea|label|video|audio|canvas|svg|figure|figcaption|blockquote|pre|code|em|strong|small|i|b|u|s|br|hr)$/.test(tag);
          if (!/^(iframe|img)$/.test(tag) && !hasBackgroundImage && knownTagEarly) return;

          var idClass = ((el.id || '') + ' ' + (typeof el.className === 'string' ? el.className : '') +
            ' ' + (el.getAttribute('aria-label') || '') + ' ' + (el.getAttribute('data-ad') || '')).toLowerCase();
          var adNamed = /(^|[\\s_-])(ad|ads|advert|advertisement|banner|sponsor|推广|广告)([\\s_-]|$)/i.test(idClass) ||
            el.hasAttribute('data-ad') || (el.getAttribute('aria-label') || '').indexOf('广告') >= 0;

          // 宽高比只看页面上实际显示的尺寸。广告素材原图常是 1200x628 这类比例，
          // 显示时被裁成全宽矮条；把 naturalWidth/naturalHeight 混进来算，
          // ratio 会被原图拉到 2.15 以下，横幅就漏了。
          var ratio = r.width / Math.max(1, r.height);
          var wideCreative = r.width >= vw * 0.68 && r.height >= 48 &&
            r.height <= Math.min(340, vh * 0.42) && ratio >= 2.15;
          var inEdgeBand = r.top <= vh * 0.38 || r.bottom >= vh * 0.62;
          var fixedEdge = (style.position === 'fixed' || style.position === 'sticky') &&
            (r.top <= 12 || r.bottom >= vh - 12);
          // 播放器 iframe（play.dyttzyv.com/share/ 这类）也是全宽贴顶，不能误藏：
          // src 含 play/share/player/video 的放行；横幅 iframe 一般高 <=160 且很扁。
          var iframeSrc = (el.getAttribute && el.getAttribute('src') || '').toLowerCase();
          var playerIframe = tag === 'iframe' &&
            /(play|share|player|video|embed)/.test(iframeSrc);
          var iframeBanner = tag === 'iframe' && !playerIframe && r.width >= vw * 0.55 &&
            r.height >= 40 && r.height <= 160 && ratio >= 2.5;
          // 全宽图片被外站链接包裹：这类横幅不要求在边缘带，链接跳外域名即藏。
          var externalLinked = false;
          try {
            var link = el.closest ? el.closest('a[href]') : null;
            if (link && link.hostname && link.hostname !== location.hostname &&
                r.width >= vw * 0.68 && r.height >= 48) externalLinked = true;
          } catch (e) {}
          // 全宽背景图且图片挂在外站域名：广告素材基本都挂广告 CDN，
          // 站点自己的顶栏背景图是同域名/相对路径，不会误伤。
          var externalBackground = false;
          try {
            var bgMatch = /url\(["']?([^"')]+)["']?\)/.exec(bgImage);
            if (bgMatch) {
              var bgHost = new URL(bgMatch[1], location.href).hostname;
              if (bgHost && bgHost !== location.hostname &&
                  r.width >= vw * 0.68 && r.height >= 48 &&
                  r.height <= Math.min(340, vh * 0.42) && ratio >= 2.15) externalBackground = true;
            }
          } catch (e) {}
          // 贴顶/贴底 fixed 的全宽矮条（img/iframe/背景图）不看命名直接藏；
          // 站点自己的底部导航是纯色背景+图标，进不了这里。
          var fixedBanner = (style.position === 'fixed' || style.position === 'sticky') &&
            r.width >= vw * 0.9 && r.height >= 48 &&
            r.height <= Math.min(340, vh * 0.42) && ratio >= 2.15 &&
            (r.top <= 12 || r.bottom >= vh - 12);
          // 边缘带全宽矮条只对 img/iframe 直接藏；div/a 背景图还要外站图、外链、
          // 广告命名或 fixed 贴边之一，避免把站点自己的同域名顶栏背景图藏掉。
          var wideImgEdge = (/^(img)$/.test(tag) || tag === 'iframe' && !playerIframe && r.height <= 160) && wideCreative && inEdgeBand;
          // 广告联盟横幅：随机标签自定义元素（kypdum/vtvqcym 这类）全宽矮条，
          // 或全宽 data URI 背景图（图片不走网络，域名拦截看不见）。
          var knownTags = /^(div|a|span|section|header|footer|nav|main|article|aside|ul|ol|li|p|h1|h2|h3|h4|h5|h6|table|form|button|input|select|textarea|label|video|audio|canvas|svg|figure|figcaption|blockquote|pre|code|em|strong|small|i|b|u|s|br|hr|img|iframe)$/;
          var customBanner = !knownTags.test(tag) && r.width >= vw * 0.9 &&
            r.height >= 48 && r.height <= Math.min(340, vh * 0.42);
          var dataUriBanner = bgImage.indexOf('url("data:') >= 0 || bgImage.indexOf("url('data:") >= 0 ||
            bgImage.indexOf('url(data:') >= 0;
          dataUriBanner = dataUriBanner && r.width >= vw * 0.9 &&
            r.height >= 48 && r.height <= Math.min(340, vh * 0.42);
          // 内容守卫：含可见文字或媒体子元素的是页面内容，不是横幅。
          // YouTube 等现代站点整页是自定义元素（ytm-*），全宽视频卡片和
          // 顶栏的尺寸正好落进 customBanner/fixedBanner 的范围，没这道
          // 守卫会被 MutationObserver 持续隐藏，页面看起来像加载不了——
          // 这正是“去广告总开关开着、各条目全关 YouTube 仍打不开”的原因：
          // 本脚本只受总开关控制，没有单独条目开关。广告联盟横幅是背景图，
          // 无文字、无媒体子元素，不受守卫影响。明确广告命名的仍照藏。
          var hasContent = false;
          try {
            hasContent = (el.innerText || '').trim().length > 0 ||
              !!el.querySelector('img,video,audio,canvas,svg,iframe,input,select,textarea,button');
          } catch (e) { hasContent = true; }
          if (!(adNamed && (wideCreative || iframeBanner || fixedEdge) ||
                !hasContent && (wideImgEdge || iframeBanner && inEdgeBand ||
                externalLinked || externalBackground || fixedBanner ||
                customBanner || dataUriBanner))) return;

          // 向上寻找真正承载横幅的链接/包装层，避免只隐藏图片后留下空白点击区域。
          var victim = el;
          for (var p = el.parentElement, depth = 0; p && depth < 3; p = p.parentElement, depth++) {
            if (p === document.body || p === document.documentElement) break;
            var pr = p.getBoundingClientRect();
            if (pr.width >= vw * 0.62 && pr.height >= 40 &&
                pr.height <= Math.min(420, vh * 0.5) && pr.width / Math.max(1, pr.height) >= 1.8 &&
                (p.innerText || '').trim().length === 0) {
              victim = p;
            } else if (victim !== el) {
              break;
            }
          }
          if (victim.hasAttribute('data-mdm-allow-click') || victim.closest('[data-mdm-allow-click]')) return;
          victim.style.setProperty('display', 'none', 'important');
          victim.style.setProperty('pointer-events', 'none', 'important');
          victim.setAttribute('data-mdm-ad-hidden', '1');
        });
      } catch (e) {}
    }
    hideAdBanners(document);
    // 广告脚本常在页面稳定后延迟插入横幅，或用定时器把 display 改回来；
    // 前 30 秒每秒重扫一次兜底，之后靠 MutationObserver。
    var bannerRescans = 0;
    var bannerTimer = setInterval(function () {
      hideAdBanners(document);
      if (++bannerRescans >= 30) clearInterval(bannerTimer);
    }, 1000);
    window.addEventListener('load', function () { hideAdBanners(document); }, true);
    window.addEventListener('resize', function () { hideAdBanners(document); }, true);
    window.addEventListener('scroll', function () { hideAdBanners(document); }, true);

    if (window.MutationObserver && document.documentElement) {
      var observer = new MutationObserver(function (records) {
        try {
          records.forEach(function (record) {
            if (record.type === 'childList') {
              record.addedNodes.forEach(function (node) {
                if (node.nodeType === 1) {
                  neutralize(node);
                  scan(node);
                }
              });
            } else if (record.type === 'attributes') {
              neutralize(record.target);
            }
          });
          hideAdBanners(document);
        } catch (e) {}
      });
      observer.observe(document.documentElement, {
        childList: true, subtree: true, attributes: true,
        attributeFilter: ['style', 'class']
      });
    }
    scheduleScan();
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
    if (/\.(mp4|m4v|m4a|mp3|webm|mkv|mov|avi|flv|apk|zip|rar|7z|pdf|epub|m3u8|srt|vtt)(\?|#|$)/i.test(h)) {
      try { push(new URL(h, location.href).href, '链接'); } catch (e) {}
    }
  });
  document.querySelectorAll('video source, video, audio source, audio, track').forEach(function(el){
    var s = el.getAttribute('src') || el.currentSrc || '';
    if (s) { try { push(new URL(s, location.href).href, '媒体'); } catch (e) {} }
  });
  var html = document.documentElement.innerHTML || '';
  (html.match(/https?:\/\/[^\s"'<>]+\.m3u8[^\s"'<>]*/gi) || []).forEach(function(u){ push(u, 'm3u8'); });
  (html.match(/magnet:\?[^\s"'<>]+/gi) || []).forEach(function(u){ push(u, '磁力'); });
  try {
    performance.getEntriesByType('resource').forEach(function(e){
      var u = e.name || '';
      if (/\.(m3u8|mp4|m4v|m4a|mp3|webm|mkv|mov|avi|flv|ts|aac|ogg|opus|wav|srt|vtt)(\?|#|$)/i.test(u) || u.indexOf('.m3u8') !== -1) {
        try { push(new URL(u, location.href).href, '资源'); } catch (e2) {}
      }
    });
  } catch (e) {}
  return JSON.stringify(out);
})();
""".trimIndent()

private class MdmJsBridge(private val onMediaUrl: (String) -> Unit) {
    @JavascriptInterface
    fun onMediaUrl(url: String?) {
        val trimmed = url?.trim().orEmpty()
        if (trimmed.length in 8..4096 &&
            (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true))
        ) {
            onMediaUrl(trimmed)
        }
    }
}

/** 发现链接弹窗里的一行：种类标签 + 可点下载的链接（item 35 从弹窗里抽出来复用）。 */
@Composable
private fun FoundLinkRow(
    item: FoundLink,
    displayKind: String,
    onPick: (String) -> Boolean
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
                // 重复任务时 onPick 自己弹“任务已存在”，这里不再报“已添加下载”。
                if (onPick(item.url)) {
                    Toast.makeText(context, "已添加下载", Toast.LENGTH_SHORT).show()
                }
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
    /** 已加入下载的链接：从弹窗列表移除，但留在 foundSet 里防本页重复嗅探立刻加回；
     *  页面刷新/跳转时随旧页链接一起清掉（见 resetFoundForNewPage），当前页重新
     *  嗅探到同一链接会再次出现在弹窗里，再点时靠任务列表去重提醒“任务已存在”。 */
    val submittedUrls = mutableSetOf<String>()
    /** 页面世代：本标签每次刷新/跳转到新页 +1。嗅探是异步的（shouldInterceptRequest
     *  在后台线程、JS 桥在 JS 线程，结果都 post 回主线程），旧页排队中的结果可能在
     *  清理之后才落地把旧链接加回来；捕获世代、落地时对不上就丢弃。后台线程要读，
     *  故 @Volatile。只动本标签自己的列表，别的标签页嗅到的不受影响。 */
    @Volatile var pageGeneration = 0

    /** 刷新/跳转到新页：只保留当前页嗅到的链接，之前页面的全部排除。
     *  foundUrls/foundSet/submittedUrls 一起清——当前页链接重新嗅探即可再出现，
     *  已加入下载的再点由 submitDownload 对照任务列表弹“任务已存在”。 */
    fun resetFoundForNewPage() {
        pageGeneration++
        foundUrls.clear()
        foundSet.clear()
        submittedUrls.clear()
    }

    fun removeFound(url: String) {
        foundUrls.removeAll { it.url == url }
    }

    /** 移除该链接及同一视频的总/分清单等价链接，并记入 submittedUrls 防本页立刻加回。 */
    fun removeFoundAndEquivalents(url: String) {
        val removed = foundUrls.filter { it.url == url || isSameHlsVideo(it.url, url) }
        removed.forEach { submittedUrls.add(it.url) }
        foundUrls.removeAll(removed)
        submittedUrls.add(url)
    }

    fun addFound(url: String, kind: String, generation: Int? = null, isBlocked: (String) -> Boolean) {
        // 旧页的异步嗅探结果迟到：页面已经换了，丢弃，别把旧链接加回当前页列表。
        if (generation != null && generation != pageGeneration) return
        if (url.isBlank()) return
        // blob:/data: 不是真实网络地址（hls.js 的 MSE 播放地址只在页面内有效），下不了，不进列表。
        val lower = url.lowercase()
        if (lower.startsWith("blob:") || lower.startsWith("data:")) return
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
    onSubmitLink: (String, String?) -> Unit,
    // 现有下载任务的链接集合：嗅探弹窗点链接时去重，相同链接或同一视频的总/分清单
    // 弹“任务已存在”不重复添加（归一化规则见 hlsDedupeKey）。
    existingTaskUrls: Set<String> = emptySet(),
    // 切标签修法（item 43）：MainScreen 让浏览器常驻组合、切走只隐藏不 dispose；
    // visible=false 时后退键不归浏览器、WebView 不挂接（首次打开前不预加载）。
    visible: Boolean = true,
    // lite 版没有 yt-dlp：YouTube 视频页不显示下载按钮（点了也解析不了）。
    youtubeEnabled: Boolean = false
) {
    // DownloadListener 是建 WebView 时绑的旧闭包，去重集合要用 rememberUpdatedState 读最新值。
    val existingTaskUrlsState = rememberUpdatedState(existingTaskUrls)
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("mdm_settings", Context.MODE_PRIVATE) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    // 地址栏回车提交时收起键盘（item 40：搜索按钮去掉后，键盘确认键是唯一的提交入口）。
    val keyboardController = LocalSoftwareKeyboardController.current
    var adBlockEnabled by remember { mutableStateOf(prefs.getBoolean(PREF_ADBLOCK, true)) }
    var overlayEnabled by remember { mutableStateOf(prefs.getBoolean(PREF_OVERLAY_BLOCK, true)) }
    var blockedCount by remember { mutableIntStateOf(0) }
    var showPicker by remember { mutableStateOf(false) }
    var segmentsExpanded by remember { mutableStateOf(false) }
    var showFilterDialog by remember { mutableStateOf(false) }
    var customFilterText by remember { mutableStateOf(prefs.getString(PREF_CUSTOM_FILTERS, "") ?: "") }
    var customRuleCount by remember { mutableIntStateOf(parseCustomFilters(customFilterText).size) }
    var showBookmarks by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    // 广告过滤设置页（item 40）：列表开关/下载信息/自定义源/白名单的状态都放这里。
    var showFilterSettings by remember { mutableStateOf(false) }
    var showAddSourceDialog by remember { mutableStateOf(false) }
    var filterEnabled by remember {
        mutableStateOf(BUILTIN_FILTER_SOURCES.associate { it.id to isFilterEnabled(prefs, it) })
    }
    var customSources by remember { mutableStateOf(loadCustomSources(prefs)) }
    var filterMeta by remember { mutableStateOf(loadFilterMeta(prefs)) }
    var filterUpdating by remember { mutableStateOf(false) }
    var whitelist by remember { mutableStateOf(loadWhitelist(prefs)) }
    var whitelistDraft by remember { mutableStateOf("") }
    var newSourceName by remember { mutableStateOf("") }
    var newSourceUrl by remember { mutableStateOf("") }
    // 下载列表解析出的拦截域名集合（只放内存；重建在后台线程做，写回走主线程）。
    val filterSets = remember { FilterDomainSets() }
    var bookmarks by remember { mutableStateOf(loadBookmarks(prefs)) }
    var history by remember { mutableStateOf(loadHistory(prefs)) }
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
    // 切走隐藏时不归浏览器管（visible=false 时不拦截其它标签的后退键）。
    BackHandler(enabled = visible && activeTab.canGoBack) { activeTab.webView?.goBack() }

    // 首次进浏览器时从缓存文件重建下载列表的域名集合（item 40；后台线程做，
    // StevenBlack 解析要一阵子，别堵主线程；没下过的组没有缓存文件，直接跳过）。
    LaunchedEffect(Unit) {
        Thread {
            val (blocked, exceptions) = rebuildFilterDomains(context, prefs)
            mainHandler.post {
                filterSets.blocked = blocked
                filterSets.exceptions = exceptions
            }
        }.start()
    }

    /** 这个 URL 是否该拦（内置基线 + 下载的列表 + 自定义过滤器；只在去广告开关开着时）。 */
    fun shouldBlockUrl(url: String): Boolean {
        if (!prefs.getBoolean(PREF_ADBLOCK, true)) return false
        // 白名单优先：白名单里的站不拦截。
        if (isWhitelisted(url, prefs)) return false
        val host = hostOf(url) ?: return false
        // 放行例外优先于拦截（ABP 的 @@ 规则）。
        if (hostInDomainSet(host, filterSets.exceptions)) return false
        // 内置基线（约 67 个中文广告域名）一直生效。
        if (isAdUrl(url)) return true
        if (hostInDomainSet(host, filterSets.blocked)) return true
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
    fun submitDownload(url: String, cdName: String? = null): Boolean {
        val tab = tabs.getOrNull(activeTabIndex) ?: tabs.firstOrNull() ?: return false
        // 与已存在任务重复（同链接，或同一视频的总清单 vs 分清单，见 hlsDedupeKey）：
        // 提醒，不重复添加，并把等价链接一并从弹窗列表去掉；记入 submittedUrls，
        // 下次刷新仍可重新嗅探、再提醒。
        if (isDuplicateTaskUrl(url, existingTaskUrlsState.value)) {
            Toast.makeText(context, "任务已存在", Toast.LENGTH_SHORT).show()
            tab.removeFoundAndEquivalents(url)
            return false
        }
        // 成对字幕先捕获（下面马上把链接从弹窗列表移除，finish 里再找就找不到了）。
        val firstSub = if (isVideoUrl(url)) {
            tab.foundUrls.firstOrNull { isSubtitleUrl(it.url) }
                ?.takeIf { !it.url.equals(url, ignoreCase = true) }
        } else null
        // 同一字幕链接已在下载任务里（先手动点了字幕、刷新后又嗅探到等）：
        // 不再自动配对，避免随机名一份 + 与视频同名一份重复下载。
        val pairedSub = firstSub?.takeIf { it.url !in existingTaskUrlsState.value }
        // 加入下载后从“发现的链接”列表移除，同一视频的总/分清单等价链接一并去掉；
        // foundSet 里保留，防本页重复嗅探立刻加回。
        tab.removeFoundAndEquivalents(url)
        // 已存在的字幕也一并从弹窗去掉，免得留着再点一次弹“任务已存在”。
        firstSub?.let {
            tab.removeFound(it.url)
            tab.submittedUrls.add(it.url)
        }
        val webView = tab.webView
        val fallbackTitle = tab.title
        var submitted = false
        fun finish(liveTitle: String?) {
            if (submitted) return
            submitted = true
            val videoName = resolveDownloadName(url, cdName, liveTitle ?: fallbackTitle)
            onSubmitLink(url, videoName)
            // 成对字幕（item 49）：本页还嗅到字幕时，随视频一起下，存同名文件、放同一目录。
            // 只给视频链接配对（字幕自己、分片、安装包等不配对）；同页第一个字幕就当是本视频的，
            // 时间线以同页为准——不同视频的字幕不会出现在同一页上；扩展名跟源文件（.srt 就是 .srt）。
            if (pairedSub != null) {
                val sub = pairedSub
                run {
                    val subExt = sub.url.lowercase().substringBefore('?').substringBefore('#')
                        .substringAfterLast('.', "srt")
                    val base = videoName?.substringBeforeLast('.', "")
                        ?.takeIf { it.isNotBlank() } ?: videoName
                    val subName = if (base.isNullOrBlank()) null else "${base}.${subExt}"
                    onSubmitLink(sub.url, subName)
                }
            }
        }
        if (webView == null) {
            finish(null)
            return true
        }
        try {
            webView.evaluateJavascript("document.title") { result ->
                finish(parseJsString(result))
            }
            mainHandler.postDelayed({ finish(null) }, 500)
        } catch (_: Exception) {
            finish(null)
        }
        return true
    }

    /** 历史记录（item 42）：新记录放最前面，同网址只留最新一条，最多 100 条。 */
    fun recordHistory(url: String, title: String) {
        if (url.isBlank() || url == "about:blank") return
        val entry = HistoryEntry(title = title.ifBlank { url }, url = url, time = System.currentTimeMillis())
        val updated = (listOf(entry) + history.filter { it.url != url }).take(100)
        history = updated
        saveHistory(prefs, updated)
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
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                settings.safeBrowsingEnabled = true
            }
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
                    // 主框架无用户手势的跨站跳转常见于点击劫持/广告脚本重定向。
                    // 用户主动点击的链接（hasGesture=true）及同站导航不受影响。
                    val currentHost = hostOf(view?.url.orEmpty())
                    val targetHost = hostOf(url)
                    if (prefs.getBoolean(PREF_ADBLOCK, true) &&
                        request.isForMainFrame && !request.hasGesture() &&
                        currentHost != null && targetHost != null &&
                        !currentHost.equals(targetHost, ignoreCase = true)) {
                        blockedCount++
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
                    if (isMediaUrl(url) || isSubtitleUrl(url)) {
                        val generation = tab.pageGeneration
                        mainHandler.post { tab.addFound(url, "嗅探", generation) { shouldBlockUrl(it) } }
                    }
                    return null
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    // 新页面开始：复位 per-load 注入标志；去广告总开关和遮罩开关都开着时先试注一次遮罩脚本。
                    // 注意：这次试注不置位——跨页跳转时它可能丢在旧页面的 JS 上下文里，
                    // 真正起作用的是 onPageFinished 那一次（见下面）。
                    tab.overlayInjected = false
                    // 页面刷新/跳转：只留当前页嗅到的链接，之前页面的全部清掉
                    // （只清本标签自己的，别的标签页不受影响）。已加入下载的链接也
                    // 一并放行，当前页重新嗅探到会再出现在弹窗里，再点时由
                    // submitDownload 对照任务列表弹“任务已存在”。
                    // 例外：点直链文件（.mp4/.apk 等）触发的下载导航并不离开当前页，
                    // 不清，免得下个文件就把本页已嗅到的链接弄没了。
                    if (url == null || (!isMediaUrl(url) && !isSubtitleUrl(url))) {
                        tab.resetFoundForNewPage()
                    }
                    if (prefs.getBoolean(PREF_ADBLOCK, true) &&
                        !isWhitelisted(url.orEmpty(), prefs) &&
                        !isClickGuardExempt(url.orEmpty())) {
                        view?.evaluateJavascript(CLICK_GUARD_JS, null)
                    }
                    if (prefs.getBoolean(PREF_ADBLOCK, true) && prefs.getBoolean(PREF_OVERLAY_BLOCK, true)) {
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
                    // 历史记录（item 42）：主页面加载完成时记一条；iframe 回调的 url
                    // 和当前页不一致，不记。
                    if (url != null && url != "about:blank" && url == view?.url) {
                        recordHistory(url, tab.title)
                    }
                    tab.canGoBack = view?.canGoBack() ?: false
                    tab.canGoForward = view?.canGoForward() ?: false
                    // 注入 fetch/XHR 挂钩（对付 blob/MSE 播放页）。
                    view?.evaluateJavascript(HOOK_JS, null)
                    // 点击层防护：补注确保页面加载完成后也生效（脚本自身防重复）。
                    // 白名单站不注：用户加白就是要它原样工作（含跨域弹窗）。
                    if (prefs.getBoolean(PREF_ADBLOCK, true) &&
                        !isWhitelisted(url.orEmpty(), prefs) &&
                        !isClickGuardExempt(url.orEmpty())) {
                        view?.evaluateJavascript(CLICK_GUARD_JS, null)
                    }
                    // 遮罩脚本本页还没注过就补注一次（仅主框架回调时置位，避免 iframe 提前置位）。
                    if (prefs.getBoolean(PREF_ADBLOCK, true) && prefs.getBoolean(PREF_OVERLAY_BLOCK, true) && !tab.overlayInjected && url == view?.url) {
                        tab.overlayInjected = true
                        view?.evaluateJavascript(OVERLAY_BLOCK_JS, null)
                    }
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    // SPA 页内跳转（pushState 换集等）不走 onPageStarted，旧页链接
                    // 同样要排除：同站且网址（去掉 # 锚点）变了就当换了页，清本标签
                    // 的发现列表并同步地址栏。只变锚点不算换页；跨站的回调多半是
                    // iframe 自己的历史，不动当前页的列表。整页加载时 onPageStarted
                    // 已先把 tab.url 更新成新网址，这里比对相同、不会重复清。
                    if (url.isNullOrBlank() || url == "about:blank" || isReload) return
                    val old = tab.url
                    if (old.isBlank()) return
                    if (hostOf(old) != hostOf(url)) return
                    if (old.substringBefore('#') == url.substringBefore('#')) {
                        tab.url = url
                        tab.urlInput = url
                        return
                    }
                    tab.resetFoundForNewPage()
                    tab.url = url
                    tab.urlInput = url
                    if (tab === tabs.getOrNull(activeTabIndex)) onUrlChange(url)
                    tab.canGoBack = view?.canGoBack() ?: false
                    tab.canGoForward = view?.canGoForward() ?: false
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
                    // 弹窗放行规则（item 35 + 网盘跳广告修）：拦截开着时，非手势
                    // 弹窗一律不放行；手势弹窗拿到目标 URL 后再判：广告清单命中
                    // 不放行；下载直链直接进下载流程；同站、登录/支付类交给主
                    // WebView 打开；其余跨域弹窗（点下载先跳的广告页正是这种，
                    // 以前因手势合法被放行、把主页面带走）不放行。当前站加了
                    // 白名单则不做跨域拦截。拦截关掉时不做检查。
                    // 代价：普通跨域 target=_blank 链接也会被挡，要看的站加白名单。
                    val transport = resultMsg?.obj as? WebView.WebViewTransport
                        ?: return false
                    val mainView = view ?: return false
                    val adBlock = prefs.getBoolean(PREF_ADBLOCK, true)
                    if (adBlock && !isUserGesture) return false
                    val mainHost = hostOf(mainView.url.orEmpty())
                    val mainWhitelisted = isWhitelisted(mainView.url.orEmpty(), prefs)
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
                            // about:blank 是 window.open() 空开后等脚本赋
                            // location 的中间态：别把主页面刷成空白，也别
                            // 急着销毁临时 view，等它真正的目标。
                            if (url.isBlank() || url == "about:blank") return true
                            if (adBlock && shouldBlockUrl(url)) {
                                mainHandler.post { blockedCount++ }
                                finishTemp()
                                return true
                            }
                            if (adBlock && !mainWhitelisted) {
                                when {
                                    url.startsWith("magnet:?") -> {
                                        onSubmitLink(url, null)
                                        Toast.makeText(context, "已添加下载", Toast.LENGTH_SHORT).show()
                                    }
                                    isDownloadLikeUrl(url) -> {
                                        if (submitDownload(url)) {
                                            Toast.makeText(context, "已添加下载", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    sameSite(mainHost, hostOf(url)) || isLoginLikeUrl(url) ->
                                        mainView.loadUrl(url)
                                    else -> mainHandler.post { blockedCount++ }
                                }
                                finishTemp()
                                return true
                            }
                            val scheme = request.url?.scheme?.lowercase()
                            if (scheme == "http" || scheme == "https") {
                                mainView.loadUrl(url)
                            }
                            finishTemp()
                            return true
                        }

                        override fun onPageFinished(v: WebView?, url: String?) {
                            // 没被拦截又没触发 shouldOverrideUrlLoading 的兜底：
                            // 不留隐藏窗口，直接销毁临时 view。
                            finishTemp()
                        }

                        override fun onReceivedError(
                            v: WebView?,
                            request: WebResourceRequest?,
                            error: android.webkit.WebResourceError?
                        ) {
                            finishTemp()
                        }
                    }
                    transport.webView = temp
                    resultMsg?.sendToTarget()
                    // 空开后一直不赋 location 的临时 view，15 秒后回收，别留隐藏窗口。
                    mainHandler.postDelayed({ finishTemp() }, 15_000)
                    return true
                }
            }
            setDownloadListener(DownloadListener { url, _, contentDisposition, _, _ ->
                if (submitDownload(url, fileNameFromContentDisposition(contentDisposition, url))) {
                    Toast.makeText(context, "已添加下载", Toast.LENGTH_SHORT).show()
                }
            })
            addJavascriptInterface(
                MdmJsBridge { mediaUrl ->
                    val generation = tab.pageGeneration
                    mainHandler.post { tab.addFound(mediaUrl, "嗅探", generation) { shouldBlockUrl(it) } }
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
        val generation = tab.pageGeneration
        webView.evaluateJavascript(SCAN_JS) { result ->
            // 扫描期间已经刷新/跳到别的页：这是旧页的结果，丢弃，别污染当前页列表。
            if (generation != tab.pageGeneration) return@evaluateJavascript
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
                        tab.addFound(url, kind, generation) { shouldBlockUrl(it) }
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
    // 当前页是 YouTube 视频页（watch/youtu.be/shorts）时给一个下载按钮，
    // 点击把规范化后的单视频网址交现有 yt-dlp 解析流程选格式（SnapTube 式）。
    // tab.url 随整页加载和 SPA 跳转更新，按钮显隐跟着当前视频走。
    val youtubeVideoUrl = if (youtubeEnabled) canonicalYouTubeVideoUrl(currentUrl) else null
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

    /** 重建拦截域名集合并写回内存（item 40；解析在后台线程做，写回走主线程）。 */
    fun rebuildFilterSets() {
        Thread {
            val (blocked, exceptions) = rebuildFilterDomains(context, prefs)
            mainHandler.post {
                filterSets.blocked = blocked
                filterSets.exceptions = exceptions
            }
        }.start()
    }

    /** 开/关一组内置过滤器（item 40）：没下载过的先下载，成功才开，失败留关并 Toast。 */
    fun toggleBuiltinGroup(def: FilterSourceDef, enable: Boolean) {
        if (!enable) {
            setFilterEnabled(prefs, def.id, false)
            filterEnabled = filterEnabled + (def.id to false)
            rebuildFilterSets()
            return
        }
        if (filterCacheFile(context, def.id).exists()) {
            setFilterEnabled(prefs, def.id, true)
            filterEnabled = filterEnabled + (def.id to true)
            rebuildFilterSets()
            return
        }
        filterUpdating = true
        downloadFilterList(context, def.id, def.url) { ok, count, size ->
            mainHandler.post {
                filterUpdating = false
                if (ok) {
                    val updated = filterMeta + (def.id to FilterMeta(count, size, System.currentTimeMillis()))
                    filterMeta = updated
                    saveFilterMeta(prefs, updated)
                    setFilterEnabled(prefs, def.id, true)
                    filterEnabled = filterEnabled + (def.id to true)
                    rebuildFilterSets()
                    Toast.makeText(context, "${def.name}：已下载 $count 条规则", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "${def.name} 下载失败，请检查网络后重试", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /** 开/关自定义源（item 40）：没下载过的先下载，成功才开，失败留关并 Toast。 */
    fun toggleCustomSource(src: CustomFilterSource, enable: Boolean) {
        if (!enable) {
            val updated = customSources.map { if (it.id == src.id) it.copy(enabled = false) else it }
            customSources = updated
            saveCustomSources(prefs, updated)
            rebuildFilterSets()
            return
        }
        if (filterCacheFile(context, src.id).exists()) {
            val updated = customSources.map { if (it.id == src.id) it.copy(enabled = true) else it }
            customSources = updated
            saveCustomSources(prefs, updated)
            rebuildFilterSets()
            return
        }
        filterUpdating = true
        downloadFilterList(context, src.id, src.url) { ok, count, size ->
            mainHandler.post {
                filterUpdating = false
                if (ok) {
                    val withMeta = filterMeta + (src.id to FilterMeta(count, size, System.currentTimeMillis()))
                    filterMeta = withMeta
                    saveFilterMeta(prefs, withMeta)
                    val updated = customSources.map { if (it.id == src.id) it.copy(enabled = true) else it }
                    customSources = updated
                    saveCustomSources(prefs, updated)
                    rebuildFilterSets()
                    Toast.makeText(context, "${src.name}：已下载 $count 条规则", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "${src.name} 下载失败，请检查网络后重试", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /** 删除自定义源（item 40）：缓存文件一起删，下载信息也清掉。 */
    fun deleteCustomSource(src: CustomFilterSource) {
        filterCacheFile(context, src.id).delete()
        val updated = customSources.filter { it.id != src.id }
        customSources = updated
        saveCustomSources(prefs, updated)
        val metaUpdated = filterMeta - src.id
        filterMeta = metaUpdated
        saveFilterMeta(prefs, metaUpdated)
        rebuildFilterSets()
        Toast.makeText(context, "已删除 ${src.name}", Toast.LENGTH_SHORT).show()
    }

    /** “更新过滤器”（item 40）：下载所有已开的内置组 + 已开的自定义组；失败的组留旧缓存。 */
    fun updateAllFilters() {
        val targets = mutableListOf<Pair<String, String>>() // (id, url)
        for (def in BUILTIN_FILTER_SOURCES) {
            if (filterEnabled[def.id] == true) targets.add(def.id to def.url)
        }
        for (src in customSources) {
            if (src.enabled) targets.add(src.id to src.url)
        }
        if (targets.isEmpty()) {
            Toast.makeText(context, "没有已开启的在线过滤器", Toast.LENGTH_SHORT).show()
            return
        }
        filterUpdating = true
        var remaining = targets.size
        var okCount = 0
        val newMeta = filterMeta.toMutableMap()
        for ((id, url) in targets) {
            downloadFilterList(context, id, url) { ok, count, size ->
                mainHandler.post {
                    if (ok) {
                        okCount++
                        newMeta[id] = FilterMeta(count, size, System.currentTimeMillis())
                    }
                    remaining--
                    if (remaining == 0) {
                        filterUpdating = false
                        filterMeta = newMeta.toMap()
                        saveFilterMeta(prefs, newMeta)
                        rebuildFilterSets()
                        Toast.makeText(
                            context,
                            if (okCount == targets.size) "过滤器已全部更新"
                            else "已更新 $okCount/${targets.size} 组，失败的组保留旧缓存",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    /** 添加自定义源（item 40）：校验地址，保存后立即在后台下载一次，成功就启用。 */
    fun addCustomSource(name: String, url: String) {
        val trimmedUrl = url.trim()
        if (!trimmedUrl.startsWith("http://") && !trimmedUrl.startsWith("https://")) {
            Toast.makeText(context, "地址必须是 http:// 或 https:// 开头", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            URL(trimmedUrl)
        } catch (_: Exception) {
            Toast.makeText(context, "地址格式不对", Toast.LENGTH_SHORT).show()
            return
        }
        val id = "custom" + System.currentTimeMillis()
        val src = CustomFilterSource(
            id = id,
            name = name.trim().ifBlank { trimmedUrl },
            url = trimmedUrl,
            enabled = false
        )
        val updated = customSources + src
        customSources = updated
        saveCustomSources(prefs, updated)
        showAddSourceDialog = false
        filterUpdating = true
        downloadFilterList(context, id, trimmedUrl) { ok, count, size ->
            mainHandler.post {
                filterUpdating = false
                if (ok) {
                    val withMeta = filterMeta + (id to FilterMeta(count, size, System.currentTimeMillis()))
                    filterMeta = withMeta
                    saveFilterMeta(prefs, withMeta)
                    val enabled = customSources.map { if (it.id == id) it.copy(enabled = true) else it }
                    customSources = enabled
                    saveCustomSources(prefs, enabled)
                    rebuildFilterSets()
                    Toast.makeText(context, "${src.name}：已下载 $count 条规则", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "${src.name} 下载失败，已保存但未启用", Toast.LENGTH_SHORT).show()
                }
            }
        }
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
            OutlinedTextField(
                value = activeTab.urlInput,
                onValueChange = { activeTab.urlInput = it },
                // item 43：提示词去掉（太长会换行把框撑高）；singleLine = true 让框固定单行高度。
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = {
                    goTo(activeTab.urlInput)
                    keyboardController?.hide()
                }),
                modifier = Modifier.weight(1f)
            )
            IconButton(
                enabled = activeTab.canGoForward,
                onClick = { activeTab.webView?.goForward() }
            ) {
                Icon(Icons.Rounded.ArrowForward, contentDescription = "前进")
            }
            IconButton(onClick = { activeTab.webView?.reload() }) {
                Icon(Icons.Rounded.Refresh, contentDescription = "刷新")
            }
            IconButton(onClick = { toggleBookmark() }) {
                Icon(
                    if (isBookmarked) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    contentDescription = if (isBookmarked) "取消收藏" else "收藏",
                    tint = if (isBookmarked) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface
                )
            }
        }
        // 工具栏第二行（item 40）：只剩过滤器/书签/扫描本页 + 右边“发现 N 个”；
        // “去广告”开关和“已拦截 N”搬进过滤器设置页了，不再占工具栏位置。
        Row(
            modifier = Modifier.fillMaxWidth().background(toolbarSurface)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TextButton(onClick = { showFilterSettings = true }) {
                Text(if (customRuleCount > 0) "过滤器（$customRuleCount）" else "过滤器")
            }
            TextButton(onClick = { showBookmarks = true }) { Text("书签") }
            TextButton(onClick = { showHistory = true }) { Text("历史") }
            TextButton(onClick = { runScan() }) { Text("扫描本页") }
            Spacer(modifier = Modifier.weight(1f))
            TextButton(
                enabled = activeTab.foundUrls.isNotEmpty(),
                onClick = { showPicker = true }
            ) { Text("发现 ${activeTab.foundUrls.size} 个", maxLines = 1) }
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
                // 切标签修法（item 43）：只在可见时挂接 WebView。隐藏时不新建、不重载，
                // WebView 留在 0 尺寸的容器里；切回来 update 再跑一次，sync 时已挂好就什么都不做。
                // 首次打开前 visible=false，不预加载上次网址。
                update = { container -> if (visible) syncActiveWebView(container) },
                onRelease = { container -> container.removeAllViews() }
            )
            if (youtubeVideoUrl != null) {
                ExtendedFloatingActionButton(
                    onClick = { onSubmitLink(youtubeVideoUrl, null) },
                    icon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                    text = { Text("下载视频") },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
                )
            }
        }
    }

    if (showPicker) {
        // 展示分组（item 35）：播放列表最前，完整文件其次，.ts 分片折叠成一组。
        // 收集逻辑照常（一个不少收），只改展示和排序。
        val foundUrls = activeTab.foundUrls
        val playlists = foundUrls.filter { isPlaylistUrl(it.url) }
        val segments = foundUrls.filter { isSegmentUrl(it.url) }
        val subtitles = foundUrls.filter { isSubtitleUrl(it.url) }
        val others = foundUrls.filter { !isPlaylistUrl(it.url) && !isSegmentUrl(it.url) && !isSubtitleUrl(it.url) }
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
                    items(subtitles, key = { it.url }) { item ->
                        FoundLinkRow(item, "字幕") { url -> submitDownload(url) }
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
                    // 只清当前标签页自己的发现列表；世代 +1 顺带丢弃排队中的旧结果。
                    activeTab.resetFoundForNewPage()
                }) { Text("清空") }
            }
        )
    }

    if (showFilterSettings) {
        // 广告过滤设置页（item 40，AdAway 卡片样式）：总开关 + 已拦截数 + 来源卡片
        // + 更新 + 自定义源 + 白名单。手动过滤器编辑器（showFilterDialog）从这里进。
        AlertDialog(
            onDismissRequest = { showFilterSettings = false },
            title = { Text("广告过滤") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 总开关 + 已拦截数（从工具栏搬进来）。
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("去广告", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = adBlockEnabled,
                            onCheckedChange = {
                                adBlockEnabled = it
                                prefs.edit().putBoolean(PREF_ADBLOCK, it).apply()
                                // javaScriptCanOpenWindowsAutomatically 恒为 true（item 35）：
                                // 必须是 true，onCreateWindow 才会被回调，放行与否由它里面定。
                            }
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            "已拦截 $blockedCount",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    // 隐形广告遮罩拦截（adblock-overlay）单独开关：只管遮罩这一项，
                    // 总开关关了就不注；改完下次加载页面时起作用，不用重启。
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "隐形广告遮罩拦截（adblock-overlay）",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Switch(
                                checked = overlayEnabled,
                                onCheckedChange = {
                                    overlayEnabled = it
                                    prefs.edit().putBoolean(PREF_OVERLAY_BLOCK, it).apply()
                                }
                            )
                        }
                        Text(
                            "拦页面上透明的广告遮罩和点击劫持。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text("过滤器来源", style = MaterialTheme.typography.titleSmall)
                    // 内置 6 组：每组一个卡片（复选框、名称、地址小字、更新状态、右下角数量）。
                    for (def in BUILTIN_FILTER_SOURCES) {
                        val meta = filterMeta[def.id]
                        val enabled = filterEnabled[def.id] == true
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = enabled,
                                        onCheckedChange = { toggleBuiltinGroup(def, it) }
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(def.name, style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            def.url,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        if (meta != null) "无需更新，最后更新于 ${formatFilterTime(meta.updatedMillis)}"
                                        else "未下载",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.weight(1f))
                                    if (meta != null) {
                                        Text(
                                            formatHostsCount(meta.count),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                            }
                        }
                    }
                    // 自定义源：同样卡片，右边多一个删除。
                    for (src in customSources) {
                        val meta = filterMeta[src.id]
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = src.enabled,
                                        onCheckedChange = { toggleCustomSource(src, it) }
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(src.name, style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            src.url,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        onClick = { deleteCustomSource(src) },
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.Delete,
                                            contentDescription = "删除来源",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        if (meta != null) "无需更新，最后更新于 ${formatFilterTime(meta.updatedMillis)}"
                                        else "未下载",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.weight(1f))
                                    if (meta != null) {
                                        Text(
                                            formatHostsCount(meta.count),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                            }
                        }
                    }
                    // 手动过滤器：设置页里的单独入口，点进去是原来的逐行编辑框（不是主界面）。
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("手动过滤器", style = MaterialTheme.typography.bodyMedium)
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            "规则 $customRuleCount 条",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(onClick = { showFilterDialog = true }) { Text("编辑") }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TextButton(
                            enabled = !filterUpdating,
                            onClick = { updateAllFilters() }
                        ) { Text(if (filterUpdating) "正在更新…" else "更新过滤器") }
                        TextButton(onClick = {
                            newSourceName = ""
                            newSourceUrl = ""
                            showAddSourceDialog = true
                        }) { Text("添加过滤器源") }
                    }
                    Text("网站白名单", style = MaterialTheme.typography.titleSmall)
                    if (whitelist.isEmpty()) {
                        Text(
                            "白名单里的站不拦截",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    for (domain in whitelist) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                domain,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            IconButton(
                                onClick = {
                                    val updated = whitelist.filter { it != domain }
                                    whitelist = updated
                                    saveWhitelist(prefs, updated)
                                },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Delete,
                                    contentDescription = "删除白名单",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = whitelistDraft,
                            onValueChange = { whitelistDraft = it },
                            placeholder = { Text("输入域名，如 example.com") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            val domain = whitelistDraft.trim().lowercase()
                            if (!isValidDomain(domain)) {
                                Toast.makeText(context, "域名格式不对", Toast.LENGTH_SHORT).show()
                                return@TextButton
                            }
                            if (domain in whitelist) {
                                Toast.makeText(context, "已经在白名单里", Toast.LENGTH_SHORT).show()
                                return@TextButton
                            }
                            val updated = whitelist + domain
                            whitelist = updated
                            saveWhitelist(prefs, updated)
                            whitelistDraft = ""
                        }) { Text("添加") }
                    }
                    Text(
                        "只按域名拦截，不隐藏页面元素；列表缓存在本地，更新需要联网，失败时保留旧的。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showFilterSettings = false }) { Text("关闭") }
            }
        )
    }

    if (showAddSourceDialog) {
        // 添加过滤器源（item 40）：名称 + 地址，保存后立即在后台下载一次。
        AlertDialog(
            onDismissRequest = { showAddSourceDialog = false },
            title = { Text("添加过滤器源") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newSourceName,
                        onValueChange = { newSourceName = it },
                        placeholder = { Text("名称，如：我的 hosts") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newSourceUrl,
                        onValueChange = { newSourceUrl = it },
                        placeholder = { Text("列表地址，如 https://example.com/hosts.txt") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "只支持 hosts 和 ABP 域名规则（||域名^）；按域名拦截，不隐藏页面元素。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { addCustomSource(newSourceName, newSourceUrl) }) { Text("添加并下载") }
            },
            dismissButton = {
                TextButton(onClick = { showAddSourceDialog = false }) { Text("取消") }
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

    if (showHistory) {
        // 历史记录（item 42）：点一条打开，点删除删掉，左下角“清空全部”。
        AlertDialog(
            onDismissRequest = { showHistory = false },
            title = { Text("历史记录（${history.size}）") },
            text = {
                if (history.isEmpty()) {
                    Text(
                        "还没有浏览记录",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 480.dp)) {
                        items(history, key = { it.url }) { entry ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clickable {
                                        showHistory = false
                                        goTo(entry.url)
                                    }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        entry.title.ifBlank { entry.url },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Text(
                                        entry.url,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        formatHistoryTime(entry.time),
                                        maxLines = 1,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val updated = history.filter { it.url != entry.url }
                                        history = updated
                                        saveHistory(prefs, updated)
                                    },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Delete,
                                        contentDescription = "删除历史记录",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showHistory = false }) { Text("关闭") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        history = emptyList()
                        saveHistory(prefs, emptyList())
                    }
                ) { Text("清空全部") }
            }
        )
    }
}
