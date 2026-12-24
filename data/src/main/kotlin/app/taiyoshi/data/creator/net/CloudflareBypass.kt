package app.taiyoshi.data.creator.net

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import app.taiyoshi.domain.creator.net.ClearanceSolver
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Cloudflare **bot-check** clearance solver — the komikku/keiyoshi
 * webview bypasser the M4 brief authorizes, ported to this codebase's
 * structure.
 *
 * What it does (mirrors upstream Komikku `CloudflareInterceptor`):
 *  - only ever invoked when [app.taiyoshi.domain.creator.net.CloudflareChallenge]
 *    says `cf-mitigated: challenge` (a real bot check);
 *  - clears session cookies, loads the URL in a plain [WebView],
 *  - waits for `onPageFinished` where the **clearance cookie changed**
 *    → SOLVED;
 *  - relays challenge-page events through a minimal `postMessage`
 *    bridge (the ONLY exposed method, like upstream's fallback
 *    interface) to classify INTERACTIVE (CAPTCHA — given up, never
 *    solved by us) / FAILED;
 *  - hard timeout → TIMEOUT.
 *
 * Security posture:
 *  - no file access (`allowFileAccess`/`allowContentAccess` off, no
 *    file:// navigation),
 *  - no privileged JS interfaces — the bridge exposes exactly one
 *    string method,
 *  - paywalls/401/402 are never routed here (detection refuses them).
 *
 * [solve] MUST be called off the main thread (it blocks); WebView
 * work itself runs on the main looper.
 */
class CloudflareBypass(private val context: Context) : ClearanceSolver {

    companion object {
        private const val DEFAULT_TIMEOUT_MS = 30_000L
        private const val BRIDGE_NAME = "taiyoshiCf"

        /**
         * Installed into every loaded page: relays challenge events to
         * the bridge so interactive vs failed can be told apart.
         */
        private val MONITOR_SCRIPT = """
            (function () {
              try {
                window.addEventListener('message', function (event) {
                  try {
                    var d = event.data;
                    var t = '';
                    if (typeof d === 'string') t = d;
                    else if (d && (d.type || d.action)) t = String(d.type || d.action);
                    if (!t) return;
                    if (window.$BRIDGE_NAME && window.$BRIDGE_NAME.postMessage) {
                      window.$BRIDGE_NAME.postMessage(t);
                    }
                  } catch (e) {}
                }, true);
              } catch (e) {}
            })();
        """.trimIndent()
    }

    /**
     * Attempts a clearance solve for [url]. Blocks up to [timeoutMs].
     * Returns [ClearanceSolver.Result.SOLVED] when the site set fresh cookies.
     */
    override fun solve(url: String): ClearanceSolver.Result =
        solve(url, DEFAULT_TIMEOUT_MS)

    @SuppressLint("SetJavaScriptEnabled")
    fun solve(url: String, timeoutMs: Long): ClearanceSolver.Result {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // Blocking the main thread would freeze the app (and can
            // deadlock the WebView's own main-looper work).
            return ClearanceSolver.Result.FAILED
        }
        val cookiesBefore = cookiesFor(url)
        val latch = CountDownLatch(1)
        val outcome = AtomicReference(ClearanceSolver.Result.TIMEOUT)
        val holder = arrayOfNulls<WebView>(1)

        Handler(Looper.getMainLooper()).post {
            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.removeSessionCookies(null)
            cookieManager.removeAllCookies(null)

            val webview = WebView(context)
            holder[0] = webview
            val settings = webview.settings
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.allowFileAccessFromFileURLs = false
            settings.allowUniversalAccessFromFileURLs = false

            webview.addJavascriptInterface(Bridge { message ->
                when {
                    message.contains("interactive", ignoreCase = true) ||
                        message.contains("captcha", ignoreCase = true) -> {
                        if (outcome.compareAndSet(ClearanceSolver.Result.TIMEOUT, ClearanceSolver.Result.INTERACTIVE)) {
                            latch.countDown()
                        }
                    }
                    message.contains("fail", ignoreCase = true) ||
                        message.contains("error", ignoreCase = true) -> {
                        if (outcome.compareAndSet(ClearanceSolver.Result.TIMEOUT, ClearanceSolver.Result.FAILED)) {
                            latch.countDown()
                        }
                    }
                }
            }, BRIDGE_NAME)

            webview.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                    val after = cookiesFor(url)
                    if (after != null && after != cookiesBefore) {
                        if (outcome.compareAndSet(ClearanceSolver.Result.TIMEOUT, ClearanceSolver.Result.SOLVED)) {
                            latch.countDown()
                        }
                        return
                    }
                    // Inject the monitor on each finish so late
                    // challenge frames are covered too.
                    view?.evaluateJavascript(MONITOR_SCRIPT, null)
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): Boolean {
                    val scheme = request?.url?.scheme
                    // Keep navigation inside the web session; never
                    // allow file/content schemes.
                    return scheme != null && scheme != "http" && scheme != "https"
                }
            }
            webview.loadUrl(url)
        }

        val finished = latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        val result = if (finished) outcome.get() else ClearanceSolver.Result.TIMEOUT
        // Tear the WebView down on the main thread.
        Handler(Looper.getMainLooper()).post {
            holder[0]?.let { w ->
                runCatching { w.stopLoading() }
                runCatching { w.removeJavascriptInterface(BRIDGE_NAME) }
                runCatching { w.destroy() }
            }
        }
        return result
    }

    private fun cookiesFor(url: String): String? =
        runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()

    /** Minimal bridge — upstream's fallback exposes only postMessage. */
    private class Bridge(private val onMessage: (String) -> Unit) {
        @JavascriptInterface
        fun postMessage(message: String) {
            onMessage(message)
        }
    }
}
