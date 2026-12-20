package app.netrax.core.alerts

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.security.SecureRandom

/**
 * Sends alerts through ntfy (https://ntfy.sh, or a self-hosted server). No account or key:
 * the random topic name is the secret, shared with family phones by QR code.
 */
class NtfyClient(
    private val server: String,
    private val topic: String,
    private val timeoutMs: Int = 10_000,
) {
    init {
        require(TOPIC_RE.matches(topic)) { "Topic must be 1-64 letters, digits, - or _" }
    }

    /** Publishes a message. [sequenceId] makes later publishes replace it; [delay] (e.g. "20m") schedules it. */
    fun publish(
        title: String,
        message: String,
        priority: Int = 3,
        tags: List<String> = emptyList(),
        sequenceId: String? = null,
        delay: String? = null,
    ) {
        val path = if (sequenceId != null) "$topic/$sequenceId" else topic
        val conn = open(path, "POST")
        conn.setRequestProperty("Title", headerSafe(title))
        conn.setRequestProperty("Priority", priority.toString())
        if (tags.isNotEmpty()) conn.setRequestProperty("Tags", tags.joinToString(","))
        if (delay != null) conn.setRequestProperty("Delay", delay)
        conn.doOutput = true
        conn.outputStream.use { it.write(message.toByteArray(Charsets.UTF_8)) }
        finish(conn)
    }

    /** Cancels a scheduled message (or deletes a delivered one) by its sequence id. */
    fun delete(sequenceId: String) = finish(open("$topic/$sequenceId", "DELETE"))

    /** The link that subscribes the ntfy Android app to this topic; put it in the pairing QR code. */
    fun subscribeLink(): String {
        val host = URI(server).host
        val base = if (URI(server).host == "ntfy.sh") "ntfy://ntfy.sh" else "ntfy://$host"
        return "$base/$topic"
    }

    private fun open(path: String, method: String): HttpURLConnection {
        val url = URI(server.trimEnd('/') + "/" + path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8") }).toURL()
        val c = url.openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        c.setRequestProperty("User-Agent", "NETRAX")
        return c
    }

    private fun finish(c: HttpURLConnection) {
        try {
            val code = c.responseCode
            if (code !in 200..299) throw IOException("ntfy answered $code")
            c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    /** HTTP headers are Latin-1; ntfy reads RFC 2047 encoded words for anything else. */
    private fun headerSafe(s: String): String =
        if (s.all { it.code in 32..126 }) s
        else "=?UTF-8?B?" + java.util.Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8)) + "?="

    companion object {
        private val TOPIC_RE = Regex("[A-Za-z0-9_-]{1,64}")
        private const val ALPHABET = "abcdefghijkmnopqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"

        /** A random 32-character topic, e.g. "netrax-" is not used as a prefix so the topic reveals nothing. */
        fun randomTopic(rnd: SecureRandom = SecureRandom()): String =
            (1..32).map { ALPHABET[rnd.nextInt(ALPHABET.length)] }.joinToString("")
    }
}

/**
 * Delivers alerts reliably: failed sends wait in a queue and are retried, so an alert raised
 * while Wi-Fi is down arrives once it is back. Also keeps the "hub silent" dead-man switch armed.
 */
class AlertDispatcher(
    private val client: () -> NtfyClient?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxQueue: Int = 50,
) {
    private val queue = ArrayDeque<Alert>()
    var lastError: String? = null
        private set
    var lastSentMs: Long = 0
        private set

    @Synchronized fun enqueue(alerts: List<Alert>) {
        for (a in alerts) {
            queue.addLast(a)
            while (queue.size > maxQueue) queue.removeFirst()
        }
    }

    val pending: Int @Synchronized get() = queue.size

    /** Sends what it can; returns how many went out. Call from an IO thread. */
    fun flush(): Int {
        val c = client() ?: return 0
        var sent = 0
        while (true) {
            val a = synchronized(this) { queue.firstOrNull() } ?: break
            try {
                c.publish(a.title, a.message, a.priority.ntfy, a.tags)
                synchronized(this) { queue.removeFirst() }
                sent++
                lastSentMs = clock()
                lastError = null
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
                break
            }
        }
        return sent
    }

    /**
     * Re-arms the dead-man switch: a message scheduled [silenceAfter] from now that says the hub
     * went silent. Each call replaces the previous one, so it is only delivered if the hub stops
     * calling (power cut, theft, crash, Wi-Fi down).
     */
    fun heartbeat(silenceAfter: String = "20m"): Boolean {
        val c = client() ?: return false
        return try {
            c.publish(
                "NETRAX: hub not heard from",
                "The hub phone has not checked in for $silenceAfter. It may be off, unplugged, offline or taken. Recording may have stopped.",
                priority = 5, tags = listOf("rotating_light"), sequenceId = HEARTBEAT_ID, delay = silenceAfter,
            )
            true
        } catch (e: Exception) {
            lastError = e.message ?: e.javaClass.simpleName
            false
        }
    }

    /** Cancels the dead-man message, e.g. when the hub is deliberately stopped. */
    fun disarm() { runCatching { client()?.delete(HEARTBEAT_ID) } }

    companion object { const val HEARTBEAT_ID = "hub-heartbeat" }
}
