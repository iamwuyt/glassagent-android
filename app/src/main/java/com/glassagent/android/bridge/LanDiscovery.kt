package com.glassagent.android.bridge

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException

/** Tìm PC trong mạng bằng gói UDP, kiểu Xender. */
object LanDiscovery {
    private const val WAIT_MS = 1500

    /** Phát gói tìm PC tới mọi địa chỉ broadcast của điện thoại (Wi-Fi, hotspot) và các /24 trong QR. */
    fun find(p: Pairing): List<PcFound> {
        val targets = LinkedHashSet<String>()
        targets.add("255.255.255.255")
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) ia.broadcast?.hostAddress?.let { targets.add(it) }
            }
        } catch (_: Exception) {
        }
        targets.addAll(PairingCodec.guessBroadcasts(p.hosts))
        val results = ArrayList<PcFound>()
        try {
            DatagramSocket().use { sock ->
                sock.broadcast = true
                sock.soTimeout = 300
                val msg = PairingCodec.DISCOVERY_MAGIC.toByteArray()
                for (t in targets) {
                    try {
                        sock.send(DatagramPacket(msg, msg.size, InetAddress.getByName(t), p.port + 1))
                    } catch (_: Exception) {
                    }
                }
                val buf = ByteArray(4096)
                val deadline = System.currentTimeMillis() + WAIT_MS
                while (System.currentTimeMillis() < deadline) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(pkt)
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                    PairingCodec.parseDiscoverReply(text, pkt.address?.hostAddress)?.let { if (it !in results) results.add(it) }
                }
            }
        } catch (_: Exception) {
            // Không có mạng: coi như không tìm thấy, lần thử sau sẽ tìm lại.
        }
        return results
    }
}
