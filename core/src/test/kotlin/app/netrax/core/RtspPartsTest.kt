package app.netrax.core

import app.netrax.core.h264.AccessUnit
import app.netrax.core.h264.H264Depacketizer
import app.netrax.core.h264.Sps
import app.netrax.core.rtsp.RtpPacket
import app.netrax.core.rtsp.RtspAuth
import app.netrax.core.rtsp.RtspUrl
import app.netrax.core.rtsp.Sdp
import app.netrax.core.testutil.AnnexB
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RtspPartsTest {
    @Test fun `parses Tapo style SDP`() {
        val sdp = """
            v=0
            o=- 14665860 31787219 1 IN IP4 192.168.1.20
            s=Session streamed by "TP-LINK RTSP Server"
            t=0 0
            a=smart_encoder:virtualIFrame=1
            m=video 0 RTP/AVP 96
            c=IN IP4 0.0.0.0
            b=AS:4096
            a=range:npt=0-
            a=control:track1
            a=rtpmap:96 H264/90000
            a=fmtp:96 packetization-mode=1; profile-level-id=4D0032; sprop-parameter-sets=Z00AMp2oFAFuQA==,aO48gA==
            m=audio 0 RTP/AVP 8
            a=rtpmap:8 PCMA/8000
            a=control:track2
        """.trimIndent()
        val t = Sdp.parseVideoTrack(sdp)!!
        assertEquals(96, t.payloadType)
        assertEquals("H264", t.codec)
        assertEquals("track1", t.control)
        assertEquals(7, t.sps!![0].toInt() and 0x1f)
        assertEquals(8, t.pps!![0].toInt() and 0x1f)
    }

    @Test fun `no video track gives null`() {
        assertNull(Sdp.parseVideoTrack("v=0\nm=audio 0 RTP/AVP 8\na=rtpmap:8 PCMA/8000\n"))
    }

    @Test fun `url keeps credentials out of requests and resolves controls`() {
        val u = RtspUrl.parse("rtsp://cam%40home:p%3Ass@192.168.1.20/stream1")
        assertEquals("cam@home", u.user)
        assertEquals("p:ss", u.password)
        assertEquals("rtsp://192.168.1.20:554/stream1", u.requestUrl)
        assertEquals("rtsp://192.168.1.20:554/stream1/track1", u.resolveControl("rtsp://192.168.1.20:554/stream1/", "track1"))
        assertEquals("rtsp://x/abs", u.resolveControl(null, "rtsp://x/abs"))
        assertEquals("rtsp://192.168.1.20:554/stream1", u.resolveControl(null, "*"))
    }

    @Test fun `digest matches RFC 2617 example`() {
        // RFC 2617 section 3.5, adapted: check the HA1/HA2 math without qop.
        val auth = RtspAuth("Mufasa", "Circle Of Life")
        auth.onChallenge(listOf("Digest realm=\"testrealm@host.com\", nonce=\"dcd98b7102dd2f0e8b11d0f600bfb0c093\""))
        val h = auth.header("GET", "/dir/index.html")!!
        val ha1 = RtspAuth.md5("Mufasa:testrealm@host.com:Circle Of Life")
        val ha2 = RtspAuth.md5("GET:/dir/index.html")
        assertTrue(h.contains("response=\"${RtspAuth.md5("$ha1:dcd98b7102dd2f0e8b11d0f600bfb0c093:$ha2")}\""))
    }

    @Test fun `parses SPS dimensions with cropping`() {
        val sps = AnnexB.nals(AnnexB.resource("test360p15.h264")).first { (it[0].toInt() and 0x1f) == 7 }
        val info = Sps.parse(sps)
        assertEquals(640, info.width)
        assertEquals(360, info.height)
        assertEquals(100, info.profileIdc)
    }

    @Test fun `parses a 1440p main-profile SPS like the C320WS main stream`() {
        val sps = intArrayOf(0x67,0x4d,0x40,0x32,0xec,0xa0,0x14,0x00,0x5a,0xd8,0x08,0x80,0x00,0x00,0x03,0x00,0x80,0x00,0x00,0x03,0x01,0x07,0x8c,0x18,0xcb)
            .map { it.toByte() }.toByteArray()
        val info = Sps.parse(sps)
        assertEquals(2560, info.width)
        assertEquals(1440, info.height)
        assertEquals(77, info.profileIdc)
    }

    @Test fun `depacketizes single NAL, STAP-A and FU-A`() {
        val sps = byteArrayOf(0x67, 1, 2, 3)
        val pps = byteArrayOf(0x68, 4, 5)
        val idr = ByteArray(3000) { (it % 251).toByte() }.also { it[0] = 0x65 }
        val p = ByteArray(10) { 7 }.also { it[0] = 0x41 }
        val pkts = ArrayList<ByteArray>()
        // STAP-A with SPS + PPS
        pkts.add(byteArrayOf(24, 0, 4) + sps + byteArrayOf(0, 3) + pps)
        // FU-A IDR in three parts
        val chunks = listOf(1 until 1000, 1000 until 2000, 2000 until 3000)
        chunks.forEachIndexed { i, r ->
            val s = if (i == 0) 0x80 else 0
            val e = if (i == 2) 0x40 else 0
            pkts.add(byteArrayOf((0x60 or 28).toByte(), (s or e or 5).toByte()) + idr.sliceArray(r))
        }
        var seq = 65534 // crosses sequence wraparound
        var params: Pair<ByteArray, ByteArray>? = null
        val d = H264Depacketizer { a, b -> params = a to b }
        val frames = ArrayList<AccessUnit>()
        pkts.forEachIndexed { i, payload -> frames += d.push(rtp(seq++, 1000, i == pkts.lastIndex, payload)) }
        frames += d.push(rtp(seq++, 4000, true, p))
        assertEquals(2, frames.size)
        assertTrue(frames[0].isKeyframe)
        assertArrayEquals(idr, frames[0].nals.single())
        assertArrayEquals(sps, params!!.first)
        assertArrayEquals(pps, params!!.second)
        assertEquals(3000L, frames[1].timestamp90k - frames[0].timestamp90k)
    }

    @Test fun `packet loss drops frames until next keyframe`() {
        val d = H264Depacketizer()
        val idr = byteArrayOf(0x65, 1)
        val p = byteArrayOf(0x41, 1)
        val out = ArrayList<AccessUnit>()
        out += d.push(rtp(1, 0, true, idr))
        out += d.push(rtp(2, 3000, true, p))
        out += d.push(rtp(4, 6000, true, p)) // seq 3 lost
        out += d.push(rtp(5, 9000, true, p))
        out += d.push(rtp(6, 12000, true, idr))
        out += d.push(rtp(7, 15000, true, p))
        assertEquals(listOf(true, false, true, false), out.map { it.isKeyframe })
        assertEquals(1L, d.lostPackets)
    }

    @Test fun `timestamps extend past 32-bit wraparound`() {
        val d = H264Depacketizer()
        val a = d.push(rtp(1, 0xFFFFF000L, true, byteArrayOf(0x65, 1)))
        val b = d.push(rtp(2, 0x00000A00L, true, byteArrayOf(0x41, 1)))
        assertEquals(0x1A00L, b[0].timestamp90k - a[0].timestamp90k)
    }

    private fun rtp(seq: Int, ts: Long, marker: Boolean, payload: ByteArray): RtpPacket {
        val b = ByteArray(12 + payload.size)
        b[0] = 0x80.toByte(); b[1] = ((if (marker) 0x80 else 0) or 96).toByte()
        b[2] = (seq shr 8).toByte(); b[3] = seq.toByte()
        b[4] = (ts shr 24).toByte(); b[5] = (ts shr 16).toByte(); b[6] = (ts shr 8).toByte(); b[7] = ts.toByte()
        System.arraycopy(payload, 0, b, 12, payload.size)
        return RtpPacket.parse(b, 0, b.size)!!
    }
}
