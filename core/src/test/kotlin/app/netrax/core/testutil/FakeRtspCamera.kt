package app.netrax.core.testutil

import app.netrax.core.rtsp.RtspAuth
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * A tiny RTSP server that behaves like a Tapo camera for tests: Digest login, H.264 over
 * RTP/TCP interleaved, FU-A for large NALs, frames looped from an Annex-B clip at [fps].
 * Tests can drop every connection ([dropClients]) or go offline ([setOnline]).
 */
class FakeRtspCamera(
    private val frames: List<List<ByteArray>>,
    private val fps: Int = 15,
    private val user: String = "tapo",
    private val password: String = "secret",
    private val realm: String = "TP-LINK IP-CAM",
    private val sendSpropInSdp: Boolean = true,
) : AutoCloseable {
    private val server = ServerSocket(0)
    val port: Int get() = server.localPort
    val url: String get() = "rtsp://127.0.0.1:$port/stream1"
    private val clients = CopyOnWriteArrayList<Socket>()
    @Volatile private var online = true
    @Volatile private var running = true
    val sessionsStarted = AtomicInteger()
    val authFailures = AtomicInteger()

    private val sps = frames.flatten().first { (it[0].toInt() and 0x1f) == 7 }
    private val pps = frames.flatten().first { (it[0].toInt() and 0x1f) == 8 }

    init {
        thread(isDaemon = true, name = "fake-cam-accept") {
            while (running) {
                val s = try { server.accept() } catch (_: Exception) { break }
                if (!online) { s.close(); continue }
                clients.add(s)
                thread(isDaemon = true, name = "fake-cam-client") { serve(s) }
            }
        }
    }

    fun dropClients() { clients.forEach { runCatching { it.close() } }; clients.clear() }
    fun setOnline(value: Boolean) { online = value; if (!value) dropClients() }

    override fun close() { running = false; dropClients(); server.close() }

    private fun serve(s: Socket) {
        try {
            s.soTimeout = 0
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
            val out = s.getOutputStream()
            val nonce = RtspAuth.md5("nonce${System.nanoTime()}").take(16)
            var playing = false
            while (!playing) {
                val reqLine = reader.readLine() ?: return
                if (reqLine.isEmpty()) continue
                val headers = HashMap<String, String>()
                while (true) {
                    val l = reader.readLine() ?: return
                    if (l.isEmpty()) break
                    headers[l.substringBefore(':').trim().lowercase()] = l.substringAfter(':').trim()
                }
                val (method, uri) = reqLine.split(' ').let { it[0] to it[1] }
                val cseq = headers["cseq"] ?: "0"
                if (method != "OPTIONS" && !authorized(method, uri, headers["authorization"], nonce)) {
                    authFailures.incrementAndGet()
                    write(out, "RTSP/1.0 401 Unauthorized\r\nCSeq: $cseq\r\nWWW-Authenticate: Digest realm=\"$realm\", nonce=\"$nonce\", algorithm=\"MD5\"\r\n\r\n")
                    continue
                }
                when (method) {
                    "OPTIONS" -> write(out, "RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nPublic: OPTIONS, DESCRIBE, SETUP, PLAY, GET_PARAMETER, TEARDOWN\r\nServer: FakeTapo\r\n\r\n")
                    "DESCRIBE" -> {
                        val sprop = if (sendSpropInSdp) ";sprop-parameter-sets=${b64(sps)},${b64(pps)}" else ""
                        val sdp = "v=0\r\no=- 0 0 IN IP4 127.0.0.1\r\ns=Session\r\nt=0 0\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 H264/90000\r\na=fmtp:96 packetization-mode=1;profile-level-id=640016$sprop\r\na=control:track1\r\nm=audio 0 RTP/AVP 8\r\na=rtpmap:8 PCMA/8000\r\na=control:track2\r\n"
                        write(out, "RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nContent-Base: $uri/\r\nContent-Type: application/sdp\r\nContent-Length: ${sdp.length}\r\n\r\n$sdp")
                    }
                    "SETUP" -> {
                        check(uri.endsWith("/track1")) { "unexpected setup uri $uri" }
                        write(out, "RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nSession: 1234ABCD;timeout=60\r\nTransport: RTP/AVP/TCP;unicast;interleaved=0-1\r\n\r\n")
                    }
                    "PLAY" -> { write(out, "RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nSession: 1234ABCD\r\n\r\n"); playing = true }
                    else -> write(out, "RTSP/1.0 200 OK\r\nCSeq: $cseq\r\n\r\n")
                }
            }
            sessionsStarted.incrementAndGet()
            // Drain keep-alives in the background.
            thread(isDaemon = true) {
                try {
                    while (true) {
                        val l = reader.readLine() ?: break
                        val cseq = if (l.startsWith("CSeq:", true)) l.substringAfter(':').trim() else null
                        if (cseq != null) synchronized(out) { write(out, "RTSP/1.0 200 OK\r\nCSeq: $cseq\r\n\r\n") }
                    }
                } catch (_: Exception) {}
            }
            stream(out)
        } catch (_: Exception) {
        } finally {
            runCatching { s.close() }
            clients.remove(s)
        }
    }

    private fun stream(out: OutputStream) {
        var seq = 1000
        var ts = 0xFFFF0000L // close to wraparound on purpose
        val frameTicks = 90_000L / fps
        val start = System.nanoTime()
        var n = 0L
        while (running) {
            val frame = frames[(n % frames.size).toInt()]
            for ((i, nal) in frame.withIndex()) {
                val last = i == frame.size - 1
                if (nal.size <= 1200) {
                    seq = rtp(out, seq, ts, last, nal, 0, nal.size, null)
                } else {
                    val hdr = nal[0].toInt()
                    var p = 1
                    while (p < nal.size) {
                        val len = minOf(1200, nal.size - p)
                        val startBit = if (p == 1) 0x80 else 0
                        val endBit = if (p + len == nal.size) 0x40 else 0
                        val fu = byteArrayOf(((hdr and 0xe0) or 28).toByte(), (startBit or endBit or (hdr and 0x1f)).toByte())
                        seq = rtp(out, seq, ts, last && endBit != 0, nal, p, len, fu)
                        p += len
                    }
                }
            }
            n++
            ts = (ts + frameTicks) and 0xFFFFFFFFL
            val due = start + n * 1_000_000_000L / fps
            val wait = due - System.nanoTime()
            if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
        }
    }

    private fun rtp(out: OutputStream, seq: Int, ts: Long, marker: Boolean, data: ByteArray, off: Int, len: Int, prefix: ByteArray?): Int {
        val payloadLen = len + (prefix?.size ?: 0)
        val pkt = ByteArray(4 + 12 + payloadLen)
        pkt[0] = '$'.code.toByte(); pkt[1] = 0
        pkt[2] = ((12 + payloadLen) shr 8).toByte(); pkt[3] = (12 + payloadLen).toByte()
        pkt[4] = 0x80.toByte(); pkt[5] = ((if (marker) 0x80 else 0) or 96).toByte()
        pkt[6] = (seq shr 8).toByte(); pkt[7] = seq.toByte()
        pkt[8] = (ts shr 24).toByte(); pkt[9] = (ts shr 16).toByte(); pkt[10] = (ts shr 8).toByte(); pkt[11] = ts.toByte()
        var p = 16
        prefix?.let { System.arraycopy(it, 0, pkt, p, it.size); p += it.size }
        System.arraycopy(data, off, pkt, p, len)
        synchronized(out) { out.write(pkt) }
        return (seq + 1) and 0xffff
    }

    private fun authorized(method: String, uri: String, header: String?, nonce: String): Boolean {
        if (header == null || !header.startsWith("Digest")) return false
        val p = RtspAuth.parseParams(header.removePrefix("Digest").trim())
        val ha1 = RtspAuth.md5("$user:$realm:$password")
        val ha2 = RtspAuth.md5("$method:${p["uri"]}")
        val expected = RtspAuth.md5("$ha1:$nonce:$ha2")
        return p["response"] == expected && p["nonce"] == nonce
    }

    private fun write(out: OutputStream, s: String) { out.write(s.toByteArray(Charsets.ISO_8859_1)); out.flush() }
    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)
}
