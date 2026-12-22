package com.glassagent.android

import com.glassagent.android.bridge.PairingCodec
import com.glassagent.android.bridge.PcFound
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PairingCodecTest {
    @Test fun parsesOldQrWithoutHosts() {
        val p = PairingCodec.parse("""{"host":"192.168.1.5","port":3777,"token":"abc","pcName":"PC"}""")
        assertNotNull(p)
        assertEquals(listOf("192.168.1.5"), p!!.hosts)
        assertEquals("PC", p.pcName)
    }

    @Test fun mergesHostsKeepingMainFirst() {
        val p = PairingCodec.parse("""{"host":"192.168.1.5","port":3777,"token":"t","hosts":["10.0.0.2","192.168.1.5",""]}""")!!
        assertEquals(listOf("192.168.1.5", "10.0.0.2"), p.hosts)
        assertEquals("192.168.1.5", p.pcName)
    }

    @Test fun usesHostsWhenMainMissing() {
        val p = PairingCodec.parse("""{"host":"","port":3777,"token":"t","hosts":["10.0.0.2"]}""")!!
        assertEquals("10.0.0.2", p.host)
    }

    @Test fun rejectsBadQr() {
        assertNull(PairingCodec.parse("not json"))
        assertNull(PairingCodec.parse("""{"host":"","port":3777}"""))
        assertNull(PairingCodec.parse("""{"host":"1.2.3.4","port":70000}"""))
    }

    @Test fun withHostPutsWorkingHostFirst() {
        val p = PairingCodec.parse("""{"host":"192.168.1.5","port":3777,"token":"t","pcName":"PC"}""")!!
        val o = JSONObject(PairingCodec.withHost(p, "10.0.0.9", listOf("10.0.0.9", "172.16.0.1")))
        assertEquals("10.0.0.9", o.getString("host"))
        assertEquals("t", o.getString("token"))
        assertEquals(3, o.getJSONArray("hosts").length())
    }

    @Test fun parsesDiscoverReply() {
        val r = PairingCodec.parseDiscoverReply(
            """{"type":"discover_reply","pcName":"PC","port":3777,"hosts":["192.168.43.10"],"needsToken":true}""",
            "192.168.43.10",
        )
        assertEquals(PcFound(3777, listOf("192.168.43.10")), r)
        assertNull(PairingCodec.parseDiscoverReply("""{"type":"other"}""", null))
    }

    @Test fun guessesBroadcasts() {
        assertEquals(listOf("192.168.1.255"), PairingCodec.guessBroadcasts(listOf("192.168.1.5", "192.168.1.7", "pc.local")))
    }
}
