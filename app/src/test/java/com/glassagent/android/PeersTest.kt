package com.glassagent.android

import com.glassagent.android.bridge.Backoff
import com.glassagent.android.bridge.PairingCodec
import com.glassagent.android.bridge.Peer
import com.glassagent.android.bridge.PinnedTls
import com.glassagent.android.bridge.RemoteCommand
import com.glassagent.android.bridge.StatusOutbox
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PeersTest {
    private val fp = "Mxl0t6PBS2HtyDw2T9Ma0KhFbGJseEpVQuB54JrZcuY"

    @Test fun fingerprintMatchesSampleInDocs() = assertEquals(fp, PinnedTls.fingerprint("GlassAgent".toByteArray()))

    @Test fun pairingKeepsEncryptionKey() {
        val p = PairingCodec.parse("""{"host":"10.0.0.2","port":3777,"token":"t","pcName":"PC","tlsPort":3779,"fp":"$fp"}""")!!
        assertEquals(3779, p.linkPort)
        assertEquals(p.first("10.0.0.9"), PairingCodec.parse(PairingCodec.withHost(p, "10.0.0.9")))
        assertEquals(3777, PairingCodec.parse("""{"host":"10.0.0.2","port":3777,"token":"t"}""")!!.linkPort)
    }

    @Test fun brokenEncryptionKeyIsRefusedNotDowngraded() =
        assertNull(PairingCodec.parse("""{"host":"10.0.0.2","port":3777,"token":"t","fp":"abc"}"""))

    @Test fun backoffGrowsThenStaysAndResets() {
        val b = Backoff()
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 15000L, 30000L, 30000L), List(7) { b.next() })
        b.reset()
        assertEquals(1000L, b.next())
    }

    @Test fun peerListAndTargets() {
        val peers = Peer.parse(JSONObject("""{"self":"a","peers":[
            {"id":"pc","name":"MAY-TINH","platform":"pc","caps":["agent","files","keys"],"proto":2,"secure":true},
            {"id":"i1","name":"iPhone","platform":"ios","caps":["agent","files"],"proto":2,"secure":true},
            {"id":"v1","name":"Cũ","platform":"android","caps":[],"proto":1}]}"""))
        assertEquals(3, peers.size)
        assertEquals(listOf("pc", "i1", "all"), Peer.options(peers, "agent", all = true).map { it.first })
        assertEquals(listOf("pc"), Peer.options(peers, "keys", all = true).map { it.first })
        assertEquals("iPhone (iPhone)", Peer.options(peers, "files", all = false)[1].second)
        assertTrue(Peer.parse(JSONObject()).isEmpty())
    }

    @Test fun commandStatusOnlyTouchesItsOwnDevice() {
        val list = listOf(RemoteCommand("c1", "pc", "PC", "x"), RemoteCommand("c1", "i1", "iPhone", "x"))
        val run = RemoteCommand.update(list, "c1", "i1", "running", "")
        assertEquals(listOf("sent", "running"), run.map { it.state })
        assertEquals("Đang tạm dừng: Mất mạng", RemoteCommand.update(run, "c1", "i1", "paused", "Mất mạng").first { it.cmdId == "c1" && it.peerId == "i1" }.label)
        val done = RemoteCommand.update(run, "c1", "i1", "done", "Xong rồi")
        assertEquals("Đã xong: Xong rồi", done[1].label)
        // Trạng thái đến trùng hoặc đến muộn, trạng thái lạ: giữ nguyên.
        assertEquals(done, RemoteCommand.update(done, "c1", "i1", "running", ""))
        assertEquals(done, RemoteCommand.update(done, "c1", "pc", "la-lung", ""))
    }

    @Test fun statusIsKeptUntilPcAnswersALaterPing() {
        val o = StatusOutbox()
        o.put("i1", "c1", "running", "")
        val e = o.put("i1", "c1", "done", "x".repeat(9000))
        assertEquals(1, o.waiting().size)
        assertEquals(StatusOutbox.MAX_MESSAGE, e.payload.getString("message").length)
        o.onPong(500) // chưa gửi được lần nào
        assertEquals(1, o.waiting().size)
        o.sent(e, 1000)
        o.onPong(900) // ping gửi trước trạng thái
        assertFalse(o.waiting().isEmpty())
        o.onPong(1001)
        assertTrue(o.waiting().isEmpty())
    }
}
