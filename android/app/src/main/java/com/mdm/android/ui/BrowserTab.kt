package com.mdm.android.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream
import java.net.URLDecoder
import org.json.JSONArray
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
 *  (1) 弹窗：javaScriptCanOpenWindowsAutomatically=false + onCreateWindow 始终返回 false
 *      （单 WebView 架构，本来也开不了新窗口；开关关掉时 window.open 仍打不开新窗口，
 *      这是架构限制，不是开关失效——见报告）；
 *  (2) 横幅：shouldInterceptRequest 里命中广告域名清单返回空响应；
 *  (3) 点击跳转：shouldOverrideUrlLoading 里对跳转目标再过一遍广告域名清单，命中就拦截。
 * 被拦截的广告请求先过拦截判断，不进嗅探到的媒体列表。
 *
 * 已知限制：
 *  - 浏览器里的登录态（Cookie）只留在 WebView 里；下载引擎入口（ACTION_ADD_HTTP/HLS）
 *    只收 URL + 文件名，不支持自定义请求头，引擎的 HTTP 请求也不带 Cookie，
 *    所以需要登录态才能下的站，浏览器里能播、下载时可能要重新验证。
 *  - 切到别的标签再回来，WebView 会重建，只恢复最后的 URL（页面重新加载），
 *    已发现的链接列表会清空。
 */
private const val PREF_ADBLOCK = "browser_adblock"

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
    "clickadu.com"
)

private val MEDIA_EXTS = setOf(
    "m3u8", "mp4", "m4v", "m4a", "mp3", "webm", "mkv", "mov", "avi", "flv", "ts",
    "aac", "ogg", "opus", "wav", "apk", "zip", "rar", "7z", "pdf", "epub", "exe",
    "dmg", "torrent"
)

private data class FoundLink(val url: String, val kind: String)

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

private fun emptyResponse(): WebResourceResponse =
    WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))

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

/** 页面加载完成后注入：改写 fetch/XHR，把请求到的媒体/分片地址报给 MdmBridge。 */
private val HOOK_JS = """
(function(){
  if (window.__mdmHooked) return; window.__mdmHooked = true;
  function isMedia(u){
    if (!u) return false;
    return /\.(m3u8|mp4|m4v|m4a|mp3|webm|mkv|mov|avi|flv|ts|aac|ogg|opus|wav)(\?|#|$)/i.test(u)
      || u.indexOf('.m3u8') !== -1;
  }
  function report(u){
    try {
      var abs = new URL(u, location.href).href;
      if (isMedia(abs)) MdmBridge.onMediaUrl(abs);
    } catch (e) {}
  }
  try {
    var ofetch = window.fetch;
    window.fetch = function(input, init){
      try {
        var u = (typeof input === 'string') ? input : (input && input.url) || '';
        report(u);
      } catch (e) {}
      return ofetch.apply(this, arguments);
    };
  } catch (e) {}
  try {
    var oxhr = XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open = function(method, url){
      try { if (typeof url === 'string') report(url); } catch (e) {}
      return oxhr.apply(this, arguments);
    };
  } catch (e) {}
})();
""".trimIndent()

/** 点“扫描本页”时注入：收集页面里的可下载链接，返回 JSON 数组字符串。 */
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
  return JSON.stringify(out);
})();
""".trimIndent()

private class MdmJsBridge(private val onMediaUrl: (String) -> Unit) {
    @JavascriptInterface
    fun onMediaUrl(url: String) {
        onMediaUrl(url)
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
    var progress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var urlInput by remember { mutableStateOf(lastUrl) }
    var showPicker by remember { mutableStateOf(false) }
    val foundUrls = remember { mutableStateListOf<FoundLink>() }
    val foundSet = remember { mutableSetOf<String>() }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    fun addFound(url: String, kind: String) {
        if (url.isBlank()) return
        if (isAdUrl(url)) return
        if (!foundSet.add(url)) return
        if (foundUrls.size >= 200) {
            val first = foundUrls.first()
            foundSet.remove(first.url)
            foundUrls.removeAt(0)
        }
        foundUrls.add(FoundLink(url, kind))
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
        urlInput = target
        webViewRef?.loadUrl(target)
    }

    fun runScan() {
        val webView = webViewRef ?: return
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
                        val before = foundUrls.size
                        addFound(url, kind)
                        if (foundUrls.size > before) added++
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

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            IconButton(
                enabled = canGoBack,
                onClick = { webViewRef?.goBack() }
            ) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "后退")
            }
            IconButton(
                enabled = canGoForward,
                onClick = { webViewRef?.goForward() }
            ) {
                Icon(Icons.Rounded.ArrowForward, contentDescription = "前进")
            }
            IconButton(onClick = { webViewRef?.reload() }) {
                Icon(Icons.Rounded.Refresh, contentDescription = "刷新")
            }
            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                placeholder = { Text("输入网址，如 https://example.com") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { goTo(urlInput) }),
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { goTo(urlInput) }) {
                Icon(Icons.Rounded.Search, contentDescription = "前往")
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("去广告", style = MaterialTheme.typography.bodyMedium)
            Switch(
                checked = adBlockEnabled,
                onCheckedChange = {
                    adBlockEnabled = it
                    prefs.edit().putBoolean(PREF_ADBLOCK, it).apply()
                    // 弹窗那项：开关关掉就允许 JS 开新窗口（但单 WebView 仍打不开新窗口，
                    // onCreateWindow 始终返回 false，见文件头注释）。
                    webViewRef?.settings?.javaScriptCanOpenWindowsAutomatically = !it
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
                TextButton(onClick = { runScan() }) { Text("扫描本页") }
                TextButton(
                    enabled = foundUrls.isNotEmpty(),
                    onClick = { showPicker = true }
                ) { Text("发现 ${foundUrls.size} 个") }
            }
        }
        if (progress in 1..99) {
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier.fillMaxWidth()
            )
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.javaScriptCanOpenWindowsAutomatically =
                            !prefs.getBoolean(PREF_ADBLOCK, true)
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
                                // 点击跳转：目标是广告域名就拦截。
                                if (prefs.getBoolean(PREF_ADBLOCK, true) && isAdUrl(url)) {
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
                                if (prefs.getBoolean(PREF_ADBLOCK, true) && isAdUrl(url)) {
                                    mainHandler.post { blockedCount++ }
                                    return emptyResponse()
                                }
                                if (isMediaUrl(url)) {
                                    mainHandler.post { addFound(url, "嗅探") }
                                }
                                return null
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                url?.let {
                                    urlInput = it
                                    onUrlChange(it)
                                }
                                progress = 0
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                url?.let {
                                    urlInput = it
                                    onUrlChange(it)
                                }
                                canGoBack = view?.canGoBack() ?: false
                                canGoForward = view?.canGoForward() ?: false
                                // 注入 fetch/XHR 挂钩（对付 blob/MSE 播放页）。
                                view?.evaluateJavascript(HOOK_JS, null)
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                                canGoBack = view?.canGoBack() ?: false
                                canGoForward = view?.canGoForward() ?: false
                            }

                            override fun onCreateWindow(
                                view: WebView?,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: android.os.Message?
                            ): Boolean {
                                // 单 WebView，不开新窗口：弹窗一律不建窗口。
                                return false
                            }
                        }
                        setDownloadListener(DownloadListener { url, _, contentDisposition, _, _ ->
                            val name = fileNameFromContentDisposition(contentDisposition, url)
                            onSubmitLink(url, name)
                            Toast.makeText(context, "已添加下载", Toast.LENGTH_SHORT).show()
                        })
                        addJavascriptInterface(
                            MdmJsBridge { mediaUrl ->
                                mainHandler.post { addFound(mediaUrl, "嗅探") }
                            },
                            "MdmBridge"
                        )
                        webViewRef = this
                        if (lastUrl.isNotEmpty()) loadUrl(lastUrl)
                    }
                },
                modifier = Modifier.fillMaxSize(),
                onRelease = { webView ->
                    webView.stopLoading()
                    webView.destroy()
                    if (webViewRef === webView) webViewRef = null
                }
            )
        }
    }

    if (showPicker) {
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text("发现的链接（${foundUrls.size}）") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 480.dp)) {
                    items(foundUrls, key = { it.url }) { item ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                item.kind,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            TextButton(
                                onClick = {
                                    onSubmitLink(item.url, guessFileName(item.url))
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
                }
            },
            confirmButton = {
                TextButton(onClick = { showPicker = false }) { Text("关闭") }
            },
            dismissButton = {
                TextButton(onClick = {
                    foundUrls.clear()
                    foundSet.clear()
                }) { Text("清空") }
            }
        )
    }
}
