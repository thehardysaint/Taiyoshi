package app.taiyoshi.data.creator.net

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * Shares cookies between OkHttp and the system [CookieManager] so a
 * Cloudflare clearance cookie obtained in the webview is presented on
 * the next plain HTTP attempt (and vice versa).
 */
class WebViewCookieJar : CookieJar {

    private val manager: CookieManager get() = CookieManager.getInstance()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        manager.setAcceptCookie(true)
        val builder = url.toString()
        cookies.forEach { cookie ->
            manager.setCookie(builder, cookie.toString())
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val header = manager.getCookie(url.toString()) ?: return emptyList()
        val now = System.currentTimeMillis()
        return header.split(";").mapNotNull { raw ->
            Cookie.parse(url, raw.trim())
        }.filter { it.expiresAt > now }
    }
}
