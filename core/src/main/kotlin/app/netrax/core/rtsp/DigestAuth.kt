package app.netrax.core.rtsp

import java.security.MessageDigest
import java.util.Base64

/** Builds RTSP Authorization headers for Basic and Digest (RFC 2617, MD5) challenges. */
class RtspAuth(private val user: String, private val password: String) {
    private var challenge: Map<String, String>? = null
    private var scheme: String? = null
    private var nc = 0

    /** Remembers the strongest challenge in the WWW-Authenticate headers of a 401 response. */
    fun onChallenge(headers: List<String>): Boolean {
        val digest = headers.firstOrNull { it.trim().startsWith("Digest", ignoreCase = true) }
        val basic = headers.firstOrNull { it.trim().startsWith("Basic", ignoreCase = true) }
        when {
            digest != null -> { scheme = "Digest"; challenge = parseParams(digest.trim().substring(6)); nc = 0 }
            basic != null -> { scheme = "Basic"; challenge = emptyMap() }
            else -> return false
        }
        return true
    }

    val hasChallenge: Boolean get() = scheme != null

    fun header(method: String, uri: String): String? {
        return when (scheme) {
            "Basic" -> "Basic " + Base64.getEncoder().encodeToString("$user:$password".toByteArray())
            "Digest" -> {
                val c = challenge ?: return null
                val realm = c["realm"] ?: ""
                val nonce = c["nonce"] ?: ""
                val qop = c["qop"]?.split(',')?.map { it.trim() }?.firstOrNull { it == "auth" }
                val ha1 = md5("$user:$realm:$password")
                val ha2 = md5("$method:$uri")
                val sb = StringBuilder("Digest username=\"$user\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\"")
                if (qop != null) {
                    nc++
                    val ncStr = "%08x".format(nc)
                    val cnonce = md5("$nonce:$nc:${System.nanoTime()}").take(16)
                    val response = md5("$ha1:$nonce:$ncStr:$cnonce:$qop:$ha2")
                    sb.append(", qop=$qop, nc=$ncStr, cnonce=\"$cnonce\", response=\"$response\"")
                } else {
                    sb.append(", response=\"${md5("$ha1:$nonce:$ha2")}\"")
                }
                c["opaque"]?.let { sb.append(", opaque=\"$it\"") }
                sb.append(", algorithm=MD5")
                sb.toString()
            }
            else -> null
        }
    }

    companion object {
        fun md5(s: String): String =
            MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

        /** Parses `key="value", key2=value2` lists, allowing commas inside quotes. */
        fun parseParams(s: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            var i = 0
            while (i < s.length) {
                while (i < s.length && (s[i] == ' ' || s[i] == ',')) i++
                val eq = s.indexOf('=', i)
                if (eq < 0) break
                val key = s.substring(i, eq).trim().lowercase()
                i = eq + 1
                val value: String
                if (i < s.length && s[i] == '"') {
                    val end = s.indexOf('"', i + 1).let { if (it < 0) s.length else it }
                    value = s.substring(i + 1, end)
                    i = end + 1
                } else {
                    val end = s.indexOf(',', i).let { if (it < 0) s.length else it }
                    value = s.substring(i, end).trim()
                    i = end
                }
                out[key] = value
            }
            return out
        }
    }
}
