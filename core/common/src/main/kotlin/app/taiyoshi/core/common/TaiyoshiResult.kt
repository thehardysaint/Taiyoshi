package app.taiyoshi.core.common

/**
 * Unified result type for fallible operations across Taiyoshi.
 *
 * Business logic never throws across module boundaries; failures are
 * mapped to a [TaiyoshiFailure] so presentation layers can render
 * precise error states instead of generic messages.
 */
sealed class TaiyoshiResult<out T> {
    data class Success<T>(val value: T) : TaiyoshiResult<T>()

    data class Error(val failure: TaiyoshiFailure) : TaiyoshiResult<Nothing>()

    val isSuccess: Boolean get() = this is Success
    val isError: Boolean get() = this is Error

    fun <R> map(transform: (T) -> R): TaiyoshiResult<R> = when (this) {
        is Success -> Success(transform(value))
        is Error -> this
    }

    fun <R> flatMap(transform: (T) -> TaiyoshiResult<R>): TaiyoshiResult<R> = when (this) {
        is Success -> transform(value)
        is Error -> this
    }

    fun getOrNull(): T? = (this as? Success)?.value

    fun failureOrNull(): TaiyoshiFailure? = (this as? Error)?.failure

    inline fun onSuccess(action: (T) -> Unit): TaiyoshiResult<T> {
        if (this is Success) action(value)
        return this
    }

    inline fun onFailure(action: (TaiyoshiFailure) -> Unit): TaiyoshiResult<T> {
        if (this is Error) action(failure)
        return this
    }

    companion object {
        fun <T> success(value: T): TaiyoshiResult<T> = Success(value)
        fun failure(failure: TaiyoshiFailure): TaiyoshiResult<Nothing> = Error(failure)
    }
}

/**
 * Classified failure taxonomy. Each case carries enough context for a
 * screen to decide between retry, configuration guidance, or a hard stop.
 */
sealed class TaiyoshiFailure(
    open val message: String,
    open val cause: Throwable? = null,
) {
    data class Network(
        override val message: String,
        val statusCode: Int? = null,
        val url: String? = null,
        override val cause: Throwable? = null,
    ) : TaiyoshiFailure(message, cause)

    data class Storage(
        override val message: String,
        override val cause: Throwable? = null,
    ) : TaiyoshiFailure(message, cause)

    data class Validation(
        override val message: String,
        val subject: String? = null,
        override val cause: Throwable? = null,
    ) : TaiyoshiFailure(message, cause)

    data class Security(
        override val message: String,
        val subject: String? = null,
        override val cause: Throwable? = null,
    ) : TaiyoshiFailure(message, cause)

    data class Compatibility(
        override val message: String,
        val subject: String? = null,
        override val cause: Throwable? = null,
    ) : TaiyoshiFailure(message, cause)

    data class NotFound(
        override val message: String,
        val subject: String? = null,
    ) : TaiyoshiFailure(message)

    data class Cancelled(
        override val message: String = "Operation cancelled",
    ) : TaiyoshiFailure(message)

    data class Unknown(
        override val message: String,
        override val cause: Throwable? = null,
    ) : TaiyoshiFailure(message, cause)
}
