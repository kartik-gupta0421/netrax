package app.netrax.core.rtsp

import java.io.BufferedInputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

class RtspException(message: String, val statusCode: Int = 0) : IOException(message)

/** What the camera agreed to send after PLAY. */
data class RtspStreamInfo(val track: SdpVideoTrack, val sessionTimeoutSec: Int, val server: String?)

/**
 * A minimal RTSP 1.0 client for pulling an H.264 stream from an IP camera over RTP/TCP interleaved.
 *
 * It does only what recording needs: OPTIONS, DESCRIBE, SETUP (video only), PLAY, keep-alive and
 * TEARDOWN, with Basic or Digest login. It is blocking: run it on an IO thread and call [close]
 * from anywhere to stop it.
 */
class RtspClient(
    private val url: RtspUrl,
    private val connectTimeoutMs: Int = 5_000,
    private val readTimeoutMs: Int = 10_000,
    private val userAgent: String = "NETRAX",
) {
    private var socket: Socket? = null
    private lateinit var input: BufferedInputStream
    private lateinit var output: OutputStream
    private var cseq = 0
    private var session: String? = null
    private var sessionTimeoutSec = 60
    private var useGetParameter = false
    private var contentBase: String? = null
    private val auth = if (url.user != null) RtspAuth(url.user, url.password ?: "") else null
    @Volatile private var closed = false
    private var videoChannel = 0

    /** Connects and starts playback. Throws [RtspException] (401 means wrong login) or [IOException]. */
    fun start(): RtspStreamInfo {
        val s = Socket()
        socket = s
        s.tcpNoDelay = true
        s.receiveBufferSize = 512 * 1024
        s.connect(InetSocketAddress(url.host, url.port), connectTimeoutMs)
        s.soTimeout = readTimeoutMs
        input = BufferedInputStream(s.getInputStream(), 256 * 1024)
        output = s.getOutputStream()

        val options = request("OPTIONS", url.requestUrl)
        useGetParameter = options.header("public")?.contains("GET_PARAMETER", ignoreCase = true) == true

        val describe = request("DESCRIBE", url.requestUrl, listOf("Accept: application/sdp"))
        contentBase = describe.header("content-base") ?: describe.header("content-location")
        val sdp = String(describe.body, Charsets.UTF_8)
        val track = Sdp.parseVideoTrack(sdp) ?: throw RtspException("Camera offered no video track")
        if (track.codec != "H264") throw RtspException("Video codec ${track.codec} is not supported yet (need H.264)")

        val controlUrl = url.resolveControl(contentBase, track.control)
        val setup = request("SETUP", controlUrl, listOf("Transport: RTP/AVP/TCP;unicast;interleaved=0-1"))
        val sessionHeader = setup.header("session") ?: throw RtspException("SETUP gave no session")
        session = sessionHeader.substringBefore(';').trim()
        Regex("timeout=(\\d+)").find(sessionHeader)?.groupValues?.get(1)?.toIntOrNull()?.let { if (it in 5..600) sessionTimeoutSec = it }
        setup.header("transport")?.let { t ->
            Regex("interleaved=(\\d+)").find(t)?.groupValues?.get(1)?.toIntOrNull()?.let { videoChannel = it }
        }
        request("PLAY", contentBase ?: url.requestUrl, listOf("Range: npt=0.000-"))
        return RtspStreamInfo(track, sessionTimeoutSec, options.header("server") ?: describe.header("server"))
    }

    /**
     * Reads RTP packets until [close] is called or the connection fails, calling [onPacket] for each
     * video packet. The packet's payload aliases an internal buffer that is reused after the call.
     * Sends a keep-alive at half the session timeout.
     */
    fun readLoop(onPacket: (RtpPacket) -> Unit) {
        val buf = ByteArray(65_536 + 4)
        var lastKeepAlive = System.nanoTime()
        val keepAliveNs = sessionTimeoutSec * 1_000_000_000L / 2
        while (!closed) {
            val first = readByte()
            if (first == '$'.code) {
                val channel = readByte()
                val len = (readByte() shl 8) or readByte()
                readFully(buf, 0, len)
                if (channel == videoChannel) {
                    RtpPacket.parse(buf, 0, len)?.let(onPacket)
                }
            } else {
                // An RTSP response (to a keep-alive) or a server request; read and drop it.
                readMessage(first)
            }
            val now = System.nanoTime()
            if (now - lastKeepAlive > keepAliveNs) {
                lastKeepAlive = now
                send(if (useGetParameter) "GET_PARAMETER" else "OPTIONS", contentBase ?: url.requestUrl, emptyList())
            }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        val s = socket ?: return
        try {
            if (session != null && !s.isClosed) {
                s.soTimeout = 1000
                send("TEARDOWN", contentBase ?: url.requestUrl, emptyList())
            }
        } catch (_: Exception) {
        }
        try { s.close() } catch (_: Exception) {}
    }

    // ---- request/response plumbing ----

    class Response(val status: Int, val reason: String, val headers: List<Pair<String, String>>, val body: ByteArray) {
        fun header(name: String) = headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
        fun headers(name: String) = headers.filter { it.first.equals(name, ignoreCase = true) }.map { it.second }
    }

    private fun request(method: String, uri: String, extra: List<String> = emptyList()): Response {
        repeat(2) { attempt ->
            val seq = send(method, uri, extra)
            var resp: Response
            do {
                resp = readResponseSkippingData()
            } while ((resp.header("cseq")?.trim()?.toIntOrNull() ?: seq) < seq)
            if (resp.status == 401 && attempt == 0 && auth != null && auth.onChallenge(resp.headers("www-authenticate"))) {
                return@repeat
            }
            if (resp.status != 200) {
                val hint = if (resp.status == 401) " (check the camera account username and password)" else ""
                throw RtspException("$method failed: ${resp.status} ${resp.reason}$hint", resp.status)
            }
            return resp
        }
        throw RtspException("$method failed: login rejected (check the camera account username and password)", 401)
    }

    private fun send(method: String, uri: String, extra: List<String>): Int {
        val seq = ++cseq
        val sb = StringBuilder()
        sb.append(method).append(' ').append(uri).append(" RTSP/1.0\r\n")
        sb.append("CSeq: ").append(seq).append("\r\n")
        sb.append("User-Agent: ").append(userAgent).append("\r\n")
        session?.let { sb.append("Session: ").append(it).append("\r\n") }
        auth?.takeIf { it.hasChallenge }?.header(method, uri)?.let { sb.append("Authorization: ").append(it).append("\r\n") }
        for (h in extra) sb.append(h).append("\r\n")
        sb.append("\r\n")
        output.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        output.flush()
        return seq
    }

    private fun readResponseSkippingData(): Response {
        while (true) {
            val first = readByte()
            if (first == '$'.code) {
                readByte()
                val len = (readByte() shl 8) or readByte()
                readFully(ByteArray(len), 0, len)
                continue
            }
            return readMessage(first) ?: continue
        }
    }

    /** Reads an RTSP message whose first byte is [first]. Returns null for server-to-client requests. */
    private fun readMessage(first: Int): Response? {
        val statusLine = (first.toChar() + readLine()).trim()
        val headers = ArrayList<Pair<String, String>>()
        while (true) {
            val line = readLine()
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx > 0) headers.add(line.substring(0, idx).trim() to line.substring(idx + 1).trim())
        }
        val length = headers.firstOrNull { it.first.equals("content-length", true) }?.second?.toIntOrNull() ?: 0
        val body = ByteArray(length)
        if (length > 0) readFully(body, 0, length)
        if (!statusLine.startsWith("RTSP/")) return null
        val parts = statusLine.split(' ', limit = 3)
        return Response(parts.getOrNull(1)?.toIntOrNull() ?: 0, parts.getOrElse(2) { "" }, headers, body)
    }

    private fun readLine(): String {
        val sb = StringBuilder()
        while (true) {
            val c = readByte()
            if (c == '\n'.code) break
            if (c != '\r'.code) sb.append(c.toChar())
            if (sb.length > 8192) throw RtspException("Header line too long")
        }
        return sb.toString()
    }

    private fun readByte(): Int {
        val b = try { input.read() } catch (e: SocketTimeoutException) {
            throw RtspException("No data from camera for ${readTimeoutMs / 1000} s")
        }
        if (b < 0) throw EOFException("Camera closed the connection")
        return b
    }

    private fun readFully(b: ByteArray, off: Int, len: Int) {
        var n = 0
        while (n < len) {
            val r = try { input.read(b, off + n, len - n) } catch (e: SocketTimeoutException) {
                throw RtspException("No data from camera for ${readTimeoutMs / 1000} s")
            }
            if (r < 0) throw EOFException("Camera closed the connection")
            n += r
        }
    }
}
