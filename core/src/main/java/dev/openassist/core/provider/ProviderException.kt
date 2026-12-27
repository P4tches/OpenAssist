package dev.openassist.core.provider

enum class ErrorKind {
    AUTH,
    NOT_FOUND,
    RATE_LIMIT,
    SERVER,
    TIMEOUT,
    TLS,
    CANCELED,
    MALFORMED,
    INSECURE,
    NETWORK
}

class ProviderException(
    val kind: ErrorKind,
    override val message: String,
    val retryAfterSeconds: Long? = null
) : Exception(message) {
    fun userMessage(): String = when (kind) {
        ErrorKind.AUTH -> "Authentication failed: $message"
        ErrorKind.NOT_FOUND -> "Model or endpoint not found: $message"
        ErrorKind.RATE_LIMIT -> buildString {
            append("Rate limited: $message")
            retryAfterSeconds?.let { append(" (retry after ${it}s)") }
        }
        ErrorKind.SERVER -> "Provider server error: $message"
        ErrorKind.TIMEOUT -> "Request timed out: $message"
        ErrorKind.TLS -> "TLS/certificate error: $message"
        ErrorKind.CANCELED -> "Canceled"
        ErrorKind.MALFORMED -> "Malformed provider response: $message"
        ErrorKind.INSECURE -> message
        ErrorKind.NETWORK -> "Network error: $message"
    }
}
