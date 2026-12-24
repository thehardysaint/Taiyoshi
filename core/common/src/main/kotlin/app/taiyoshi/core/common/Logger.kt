package app.taiyoshi.core.common

/**
 * Minimal logging facade. The app module installs an Android-backed
 * implementation; JVM tests can install [StdoutLogger] or a collector.
 */
interface Logger {
    fun debug(tag: String, message: String)
    fun info(tag: String, message: String)
    fun warn(tag: String, message: String, throwable: Throwable? = null)
    fun error(tag: String, message: String, throwable: Throwable? = null)
}

object StdoutLogger : Logger {
    override fun debug(tag: String, message: String) = println("D/$tag: $message")
    override fun info(tag: String, message: String) = println("I/$tag: $message")
    override fun warn(tag: String, message: String, throwable: Throwable?) {
        println("W/$tag: $message")
        throwable?.let { println("  ${it.stackTraceToString()}") }
    }

    override fun error(tag: String, message: String, throwable: Throwable?) {
        println("E/$tag: $message")
        throwable?.let { println("  ${it.stackTraceToString()}") }
    }
}

object NoopLogger : Logger {
    override fun debug(tag: String, message: String) = Unit
    override fun info(tag: String, message: String) = Unit
    override fun warn(tag: String, message: String, throwable: Throwable?) = Unit
    override fun error(tag: String, message: String, throwable: Throwable?) = Unit
}
