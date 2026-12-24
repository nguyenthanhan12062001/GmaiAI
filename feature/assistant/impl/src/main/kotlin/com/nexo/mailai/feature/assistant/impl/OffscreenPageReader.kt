package com.nexo.mailai.feature.assistant.impl

import android.app.Presentation
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Message
import android.view.ViewGroup
import android.webkit.DownloadListener
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.nexo.mailai.core.common.AppDispatchers
import com.nexo.mailai.core.common.runCatchingCancellable
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.InetAddress
import javax.inject.Inject
import javax.inject.Singleton

internal data class RenderedPageResult(
  val url: String,
  val title: String,
  val text: String,
  val error: String? = null,
)

/**
 * Private VirtualDisplay + Presentation window so WebView runs JS and paints off-screen
 * without requiring SYSTEM_ALERT_WINDOW or interrupting the user's UI. Main thread only.
 */
internal class OffscreenBrowserHost(private val appContext: Context) {
  private var frames: HandlerThread? = null
  private var reader: ImageReader? = null
  private var display: VirtualDisplay? = null
  private var presentation: Presentation? = null
  private var container: FrameLayout? = null

  fun host(view: WebView): Boolean {
    val root = ensureWindow() ?: return false
    if (view.parent === root) return true
    (view.parent as? ViewGroup)?.removeView(view)
    root.removeAllViews()
    root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    return true
  }

  fun close() {
    runCatching { container?.removeAllViews() }
    runCatching { presentation?.dismiss() }
    runCatching { display?.release() }
    runCatching { reader?.close() }
    runCatching { frames?.quitSafely() }
    presentation = null
    display = null
    reader = null
    container = null
    frames = null
  }

  private fun ensureWindow(): FrameLayout? {
    container?.let { if (presentation?.isShowing == true) return it }
    close()
    return runCatching {
      val metrics = appContext.resources.displayMetrics
      val width = minOf(metrics.widthPixels, metrics.heightPixels).coerceAtLeast(360)
      val height = maxOf(metrics.widthPixels, metrics.heightPixels).coerceAtLeast(640)
      val thread = HandlerThread("mailai-offscreen-browser").apply { start() }
      frames = thread
      val imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).apply {
        setOnImageAvailableListener({ r -> runCatching { r.acquireLatestImage()?.close() } }, Handler(thread.looper))
      }
      reader = imageReader
      val manager = appContext.getSystemService(DisplayManager::class.java)
      val virtual = manager.createVirtualDisplay(
        "mailai-offscreen-browser",
        width,
        height,
        metrics.densityDpi,
        imageReader.surface,
        0,
      ) ?: error("Không tạo được VirtualDisplay")
      display = virtual
      val root = FrameLayout(appContext)
      val window = Presentation(appContext, virtual.display).apply {
        setContentView(root)
        setCancelable(false)
        show()
      }
      presentation = window
      container = root
      root
    }.onFailure { close() }.getOrNull()
  }
}

/** Tracks real WebView navigation commit/finish via generation counters and DOM ready probes. */
internal class PageLoadTracker {
  data class DocumentProbe(val url: String?, val ready: Boolean)
  data class Snapshot(
    val generation: Int,
    val finishedGeneration: Int,
    val loading: Boolean,
    val committedUrl: String?,
    val documentUrl: String? = null,
    val documentReady: Boolean = false,
    val error: String? = null,
  )

  @Volatile private var generation = 0
  @Volatile private var finishedGeneration = 0
  @Volatile private var loading = false
  @Volatile private var committedUrl: String? = null
  @Volatile private var error: String? = null
  @Volatile private var download: String? = null

  val currentGeneration: Int get() = generation
  val hasDownload: Boolean get() = download != null

  fun onStarted() {
    generation++
    loading = true
    error = null
  }

  fun clearDownload() {
    download = null
  }

  fun onFinished(url: String?) {
    if (!loading) return
    finishedGeneration = generation
    loading = false
    if (!url.isNullOrBlank()) committedUrl = url
  }

  fun onError(description: String?) {
    error = description
    loading = false
    finishedGeneration = generation
  }

  fun onDownload(description: String) {
    download = description
    loading = false
    finishedGeneration = generation
  }

  fun takeDownload(): String? = download.also { download = null }

  fun snapshot(probe: DocumentProbe? = null): Snapshot = Snapshot(
    generation = generation,
    finishedGeneration = finishedGeneration,
    loading = loading,
    committedUrl = committedUrl,
    documentUrl = probe?.url,
    documentReady = probe?.ready == true,
    error = error,
  )

  companion object {
    fun didStart(snapshot: Snapshot, generationBefore: Int, urlBefore: String?): Boolean =
      snapshot.generation > generationBefore || documentChanged(snapshot, urlBefore)

    fun isSettled(snapshot: Snapshot, generationBefore: Int, urlBefore: String?): Boolean {
      if (snapshot.finishedGeneration > generationBefore) return true
      if (snapshot.documentUrl == null || !snapshot.documentReady) return false
      return urlBefore == null || documentChanged(snapshot, urlBefore)
    }

    private fun documentChanged(snapshot: Snapshot, urlBefore: String?): Boolean =
      urlBefore != null && snapshot.documentUrl != null && snapshot.documentUrl != urlBefore
  }
}

/**
 * Sandboxed headless WebView reader for JS-heavy/SPA pages, strictly locked to verified public
 * http(s) destinations with automatic dialog dismissal and SSRF request blocking.
 */
@Singleton
class OffscreenPageReader @Inject constructor(
  @ApplicationContext private val appContext: Context,
  private val dispatchers: AppDispatchers,
  private val json: Json,
) {
  private val renderMutex = Mutex()
  private val host = OffscreenBrowserHost(appContext)
  private val tracker = PageLoadTracker()
  private var webView: WebView? = null

  internal suspend fun readRenderedPage(rawUrl: String, maxChars: Int = 20_000): RenderedPageResult =
    renderMutex.withLock {
      val parsed = runCatching { Uri.parse(rawUrl) }.getOrNull()
        ?: throw IOException("URL không hợp lệ.")
      val scheme = parsed.scheme?.lowercase()
      val targetHost = parsed.host?.trim().orEmpty()
      if (scheme !in setOf("http", "https") || targetHost.isEmpty()) {
        throw IOException("Chỉ hỗ trợ địa chỉ http:// hoặc https:// công khai.")
      }
      if (!parsed.userInfo.isNullOrEmpty()) {
        throw IOException("Không hỗ trợ URL chứa thông tin đăng nhập trực tiếp.")
      }
      withContext(dispatchers.io) {
        PublicHttpAddresses.validate(InetAddress.getAllByName(targetHost).toList())
      }

      var currentView: WebView? = null
      try {
        val urlBefore = withContext(dispatchers.main) {
          val wv = getOrCreateWebView()
          currentView = wv
          tracker.clearDownload()
          val before = wv.url
          val genBefore = tracker.currentGeneration
          wv.loadUrl(rawUrl)
          before to genBefore
        }

        val outcome = awaitNavigation(urlBefore.second, urlBefore.first)
        if (!outcome.download.isNullOrBlank()) {
          return@withLock RenderedPageResult(
            url = rawUrl,
            title = "",
            text = "",
            error = "Liên kết trả về tệp tải xuống (${outcome.download}) thay vì trang web.",
          )
        }

        // Allow client-side SPA frameworks a brief hydration beat after onPageFinished.
        delay(450L)

        val (finalUrl, title, rawBody) = withContext(dispatchers.main) {
          val wv = getOrCreateWebView()
          currentView = wv
          val extracted = evalRawOn(wv, EXTRACT_VISIBLE_TEXT_JS)
          Triple(
            wv.url?.takeIf { it.isNotBlank() } ?: rawUrl,
            wv.title.orEmpty(),
            decodeJsString(extracted),
          )
        }

        val clean = rawBody.trim()
        val finalText = clean.take(maxChars.coerceIn(1_000, 60_000))
        val err = outcome.error?.takeIf { it.isNotBlank() && finalText.isEmpty() }
        RenderedPageResult(url = finalUrl, title = title, text = finalText, error = err)
      } catch (e: kotlinx.coroutines.CancellationException) {
        withContext(dispatchers.main) { currentView?.let { runCatching { it.stopLoading() } } }
        throw e
      }
    }

  private fun isSafePublicHttpUri(uri: Uri?): Boolean {
    if (uri == null) return false
    val scheme = uri.scheme?.lowercase() ?: return false
    if (scheme !in setOf("http", "https")) return false
    if (!uri.userInfo.isNullOrEmpty()) return false
    val h = uri.host?.lowercase()?.trimEnd('.') ?: return false
    if (h.isEmpty() || h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") ||
      h.endsWith(".internal") || h.endsWith(".lan") || h == "appassets.androidplatform.net"
    ) {
      return false
    }
    return runCatching {
      PublicHttpAddresses.validate(InetAddress.getAllByName(h).toList())
      true
    }.getOrDefault(false)
  }

  private fun blockedResponse(): WebResourceResponse =
    WebResourceResponse(
      "text/plain",
      "utf-8",
      403,
      "Blocked",
      emptyMap(),
      ByteArrayInputStream("Blocked non-public request".toByteArray()),
    )

  private fun getOrCreateWebView(): WebView {
    webView?.let {
      host.host(it)
      return it
    }
    val wv = WebView(appContext).apply {
      settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        setSupportMultipleWindows(false)
        javaScriptCanOpenWindowsAutomatically = false
        userAgentString = BROWSER_USER_AGENT
      }
      layout(0, 0, 1080, 1920)
      webChromeClient = object : WebChromeClient() {
        override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult): Boolean {
          result.confirm()
          return true
        }

        override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult): Boolean {
          result.cancel()
          return true
        }

        override fun onJsPrompt(view: WebView?, url: String?, message: String?, defaultValue: String?, result: JsPromptResult): Boolean {
          result.cancel()
          return true
        }

        override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean = false
      }
      webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
          return !isSafePublicHttpUri(request?.url)
        }

        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
          val u = request?.url ?: return null
          if (u.scheme?.lowercase() == "about" || u.scheme?.lowercase() == "data") return null
          if (!isSafePublicHttpUri(u)) return blockedResponse()
          return super.shouldInterceptRequest(view, request)
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
          super.onPageStarted(view, url, favicon)
          tracker.onStarted()
        }

        override fun onPageFinished(view: WebView?, url: String?) {
          super.onPageFinished(view, url)
          tracker.onFinished(url)
        }

        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
          super.onReceivedError(view, request, error)
          if (request?.isForMainFrame == true) {
            tracker.onError(error?.description?.toString())
          }
        }

        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
          if (webView === view) webView = null
          runCatching {
            (view?.parent as? ViewGroup)?.removeView(view)
            view?.destroy()
          }
          tracker.onError("Tiến trình trình duyệt nền vừa khởi động lại.")
          return true
        }
      }
      setDownloadListener(DownloadListener { url, _, _, mimeType, _ ->
        tracker.onDownload("${mimeType.ifBlank { "tệp" }} (${url.take(100)})")
      })
    }
    webView = wv
    host.host(wv)
    wv.loadUrl("about:blank")
    return wv
  }

  private suspend fun evalRawOn(wv: WebView, code: String, timeoutMs: Long = 10_000L): String =
    withContext(dispatchers.main) {
      val deferred = CompletableDeferred<String>()
      wv.evaluateJavascript(code) { res -> deferred.complete(res ?: "null") }
      val result = withTimeoutOrNull(timeoutMs) { deferred.await() }
      if (result == null) {
        unwedgeWebView(wv)
        throw IllegalStateException("Trình duyệt nền phản hồi quá lâu (${timeoutMs}ms).")
      }
      result
    }

  private suspend fun unwedgeWebView(wv: WebView) = withContext(dispatchers.main) {
    runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        wv.webViewRenderProcess?.terminate()
      }
    }
    runCatching {
      wv.stopLoading()
      wv.loadUrl("about:blank")
    }
    if (webView === wv) webView = null
    runCatching {
      (wv.parent as? ViewGroup)?.removeView(wv)
      wv.destroy()
    }
    host.close()
  }

  private suspend fun readDocumentProbe(): PageLoadTracker.DocumentProbe? {
    val wv = webView ?: return null
    val raw = withTimeoutOrNull(1_200L) {
      runCatchingCancellable { evalRawOn(wv, DOCUMENT_PROBE_JS, 1_200L) }.getOrNull()
    } ?: return null
    return runCatching {
      val decoded = decodeJsString(raw)
      val obj = json.parseToJsonElement(decoded).jsonObject
      PageLoadTracker.DocumentProbe(
        url = (obj["href"] as? JsonPrimitive)?.contentOrNull,
        ready = (obj["ready"] as? JsonPrimitive)?.booleanOrNull == true,
      )
    }.getOrNull()
  }

  private data class NavOutcome(val started: Boolean, val settled: Boolean, val error: String?, val download: String?)

  private suspend fun awaitNavigation(
    generationBefore: Int,
    urlBefore: String?,
    detectMs: Long = 2_500L,
    finishMs: Long = 15_000L,
  ): NavOutcome {
    var probe: PageLoadTracker.DocumentProbe? = null
    var started = PageLoadTracker.didStart(tracker.snapshot(probe), generationBefore, urlBefore)
    var detectWaited = 0L
    while (!started && detectWaited < detectMs && !tracker.hasDownload) {
      delay(120L)
      detectWaited += 120L
      if (tracker.currentGeneration > generationBefore) {
        started = true
        break
      }
      probe = readDocumentProbe() ?: probe
      started = PageLoadTracker.didStart(tracker.snapshot(probe), generationBefore, urlBefore)
    }
    if (tracker.hasDownload) {
      return NavOutcome(started, settled = false, error = tracker.snapshot().error, download = tracker.takeDownload())
    }
    if (!started) {
      return NavOutcome(started = false, settled = false, error = tracker.snapshot().error, download = null)
    }
    var settled = PageLoadTracker.isSettled(tracker.snapshot(probe), generationBefore, urlBefore)
    var finishWaited = 0L
    while (!settled && finishWaited < finishMs && !tracker.hasDownload) {
      delay(150L)
      finishWaited += 150L
      if (PageLoadTracker.isSettled(tracker.snapshot(), generationBefore, urlBefore)) {
        settled = true
        break
      }
      probe = readDocumentProbe() ?: probe
      settled = PageLoadTracker.isSettled(tracker.snapshot(probe), generationBefore, urlBefore)
    }
    val snap = tracker.snapshot(probe)
    return NavOutcome(started = true, settled = settled, error = snap.error, download = tracker.takeDownload())
  }

  private fun decodeJsString(raw: String): String {
    if (raw == "null") return ""
    return runCatching {
      val el = json.parseToJsonElement(raw)
      if (el is JsonPrimitive) el.content else raw
    }.getOrDefault(raw.trim('"'))
  }

  private companion object {
    val DOCUMENT_PROBE_JS =
      "(function(){return JSON.stringify({href:String(location.href||''),ready:document.readyState==='complete'});})()"

    val EXTRACT_VISIBLE_TEXT_JS = """
      (function(){
        var a = document.querySelector('article');
        var m = document.querySelector('main');
        if (a && a.innerText && a.innerText.trim().length > 200) return a.innerText;
        if (m && m.innerText && m.innerText.trim().length > 200) return m.innerText;
        return document.body ? document.body.innerText :
          (document.documentElement ? document.documentElement.innerText : '');
      })()
    """.trimIndent()
  }
}
