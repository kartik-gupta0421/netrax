package app.netrax.core.rtsp

import java.net.URI
import java.net.URLDecoder

/** An rtsp:// address split into the parts the client needs. Credentials are kept out of the request URL. */
data class RtspUrl(
    val host: String,
    val port: Int,
    val path: String,
    val user: String?,
    val password: String?,
) {
    /** The URL sent in requests: no user info. */
    val requestUrl: String get() = "rtsp://${hostForUrl()}:$port$path"

    private fun hostForUrl() = if (host.contains(':')) "[$host]" else host

    /** Resolves an SDP `a=control` value against [base] (Content-Base, or the request URL). */
    fun resolveControl(base: String?, control: String?): String {
        val b = base ?: requestUrl
        if (control.isNullOrBlank() || control == "*") return b
        if (control.startsWith("rtsp://", ignoreCase = true)) return control
        return if (b.endsWith("/")) b + control else "$b/$control"
    }

    override fun toString(): String = requestUrl

    companion object {
        fun parse(url: String, user: String? = null, password: String? = null): RtspUrl {
            val uri = URI(url.trim())
            require(uri.scheme.equals("rtsp", ignoreCase = true)) { "Not an rtsp:// address: $url" }
            val info = uri.rawUserInfo
            val u = user ?: info?.substringBefore(':')?.let { URLDecoder.decode(it, "UTF-8") }
            val p = password ?: info?.takeIf { it.contains(':') }?.substringAfter(':')?.let { URLDecoder.decode(it, "UTF-8") }
            val path = (uri.rawPath?.ifEmpty { "/" } ?: "/") + (uri.rawQuery?.let { "?$it" } ?: "")
            return RtspUrl(uri.host, if (uri.port > 0) uri.port else 554, path, u, p)
        }
    }
}
