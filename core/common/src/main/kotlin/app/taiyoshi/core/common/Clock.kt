package app.taiyoshi.core.common

/**
 * Time abstraction. Production uses [SystemClock]; tests use [FixedClock]
 * so update schedules and cache expiry are deterministic.
 */
fun interface Clock {
    fun nowMillis(): Long

    companion object {
        val System: Clock = Clock { java.lang.System.currentTimeMillis() }
    }
}

class FixedClock(private var now: Long) : Clock {
    override fun nowMillis(): Long = now

    fun advance(millis: Long) {
        now += millis
    }

    fun set(millis: Long) {
        now = millis
    }
}
