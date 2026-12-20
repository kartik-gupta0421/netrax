package app.netrax.core

import app.netrax.core.alerts.AlertDispatcher
import app.netrax.core.alerts.AlertEngine
import app.netrax.core.alerts.AlertInputs
import app.netrax.core.alerts.NtfyClient
import app.netrax.core.health.HealthHistory
import app.netrax.core.health.HealthSample
import app.netrax.core.record.CameraStatus
import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.Collections

class AlertsTest {
    private val min = 60_000L

    private fun health(t: Long, pct: Int = 80, temp: Double = 30.0, plugged: Boolean = true, storage: Boolean = true) =
        HealthSample(t, pct, temp, plugged, plugged, 100, 50, storage, t)

    @Test fun `camera offline alerts once after 2 minutes and once when back`() {
        val e = AlertEngine()
        val h = HealthHistory().also { it.add(health(0)) }
        fun eval(now: Long, lastFrame: Long) =
            e.evaluate(AlertInputs(now, mapOf("c1" to 1), listOf(CameraStatus("c1", startedAtMs = 0, lastFrameAtMs = lastFrame)), h, false))

        assertTrue(eval(60 * min, 59 * min).isEmpty())
        assertTrue(eval(61 * min - 1, 59 * min).isEmpty()) // 2 min not yet passed
        val a = eval(61 * min, 59 * min)
        assertEquals(listOf("NETRAX: Camera 1 offline"), a.map { it.title })
        assertTrue(eval(90 * min, 59 * min).isEmpty()) // no repeats
        val back = eval(91 * min, 91 * min)
        assertEquals("NETRAX: Camera 1 back online", back.single().title)
        assertTrue(back.single().resolved)
    }

    @Test fun `removing an offline camera does not send back online`() {
        val e = AlertEngine()
        val st = CameraStatus("c1", startedAtMs = 0)
        assertEquals(1, e.evaluate(AlertInputs(3 * min, mapOf("c1" to 1), listOf(st), HealthHistory(), false)).size)
        assertTrue(e.evaluate(AlertInputs(4 * min, emptyMap(), emptyList(), HealthHistory(), false)).isEmpty())
    }

    @Test fun `camera that never connected alerts 2 minutes after start`() {
        val e = AlertEngine()
        val a = e.evaluate(AlertInputs(3 * min, mapOf("c1" to 2), listOf(CameraStatus("c1", startedAtMs = 0)), HealthHistory(), false))
        assertEquals("NETRAX: Camera 2 offline", a.single().title)
    }

    @Test fun `alert text names no people and carries no picture`() {
        val e = AlertEngine()
        val a = e.evaluate(AlertInputs(10 * min, mapOf("front-door-cam" to 1), listOf(CameraStatus("front-door-cam", startedAtMs = 0)), HealthHistory(), false))
        assertFalse(a.single().title.contains("front-door"))
        assertFalse(a.single().message.contains("front-door"))
    }

    @Test fun `hub health alerts - hot with hysteresis, unplugged, draining`() {
        val h = HealthHistory()
        h.add(health(0, temp = 46.0))
        assertTrue(h.isHot())
        h.add(health(min, temp = 43.0))
        assertTrue(h.isHot()) // still above the cool-down threshold
        h.add(health(2 * min, temp = 41.0))
        assertFalse(h.isHot())

        val u = HealthHistory()
        u.add(health(0, plugged = false)); u.add(health(4 * min, plugged = false))
        assertEquals(null, u.unpluggedSince())
        u.add(health(5 * min, plugged = false))
        assertEquals(0L, u.unpluggedSince())

        val d = HealthHistory()
        d.add(health(0, pct = 90)); d.add(health(30 * min, pct = 87)); d.add(health(50 * min, pct = 84))
        assertTrue(d.drainingWhilePlugged())
    }

    @Test fun `ntfy publish, heartbeat and retry after failure`() {
        val got = Collections.synchronizedList(ArrayList<String>())
        var fail = true
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val code = if (fail) 503 else 200
            if (!fail) got.add("${ex.requestMethod} ${ex.requestURI.path} title=${ex.requestHeaders.getFirst("Title")} prio=${ex.requestHeaders.getFirst("Priority")} delay=${ex.requestHeaders.getFirst("Delay")} body=$body")
            ex.sendResponseHeaders(code, -1); ex.close()
        }
        server.start()
        try {
            val topic = NtfyClient.randomTopic()
            assertEquals(32, topic.length)
            val client = NtfyClient("http://127.0.0.1:${server.address.port}", topic)
            val d = AlertDispatcher({ client })
            val e = AlertEngine()
            d.enqueue(e.evaluate(AlertInputs(10 * min, mapOf("c" to 1), listOf(CameraStatus("c", startedAtMs = 0)), HealthHistory(), false)))
            assertEquals(0, d.flush()) // server down: stays queued
            assertEquals(1, d.pending)
            fail = false
            assertEquals(1, d.flush())
            assertTrue(d.heartbeat("20m"))
            assertEquals("POST /$topic title=NETRAX: Camera 1 offline prio=4 delay=null", got[0].substringBefore(" body="))
            assertEquals("POST /$topic/hub-heartbeat title=NETRAX: hub not heard from prio=5 delay=20m", got[1].substringBefore(" body="))
            assertEquals("ntfy://ntfy.sh/$topic", NtfyClient("https://ntfy.sh", topic).subscribeLink())
        } finally {
            server.stop(0)
        }
    }
}
