// TEST-ONLY compile stubs for okhttp3 — used by the jvm-verify
// generated-project compile check. Never shipped; real builds resolve
// com.squareup.okhttp3:okhttp from Maven Central.
package okhttp3

import java.io.Closeable

class HttpUrl internal constructor(private val value: String) {
    override fun toString(): String = value
}

class Request private constructor(val url: HttpUrl) {
    class Builder {
        private var url: HttpUrl = HttpUrl("")
        fun url(value: String): Builder = apply { url = HttpUrl(value) }
        fun build(): Request = Request(url)
    }
}

class ResponseBody {
    fun string(): String = ""
}

class Response : Closeable {
    val code: Int get() = 200
    val isSuccessful: Boolean get() = true
    val request: Request get() = Request.Builder().url("").build()
    val body: ResponseBody? get() = null
    override fun close() = Unit
}

class Call {
    fun execute(): Response = Response()
}

class OkHttpClient {
    fun newCall(request: Request): Call = Call()
}

class Headers {
    class Builder {
        fun build(): Headers = Headers()
    }
}
