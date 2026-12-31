package com.example.data

import android.util.Log
import com.example.model.DEFAULT_P2P_PORT
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Privacy-first local Wi-Fi peer-to-peer voice transport for Group Mode.
 * Voice packets are encoded as 8-bit μ-law (16 KB/s per peer), tagged with a room-code hash,
 * transmitted ONLY directly between phones on the same local network, and NEVER sent to or stored on any server.
 */
class LanP2pVoiceManager(
    private val port: Int = DEFAULT_P2P_PORT,
    private val onPeerAudioFrame: (peerUid: String, pcmFloat: FloatArray, count: Int) -> Unit,
) {
    private val running = AtomicBoolean(false)
    private var socket: DatagramSocket? = null
    private var rxThread: Thread? = null

    @Volatile private var roomHash: Int = 0
    @Volatile private var localUidBytes: ByteArray = ByteArray(0)
    private val peerAddresses = ConcurrentHashMap<String, InetAddress>()

    fun start(roomCode: String, selfUid: String): String {
        roomHash = roomCode.hashCode()
        localUidBytes = selfUid.take(24).toByteArray(Charsets.UTF_8)
        if (!running.getAndSet(true)) {
            try {
                socket = DatagramSocket(port).apply {
                    broadcast = true
                    soTimeout = 0
                }
                rxThread = Thread(::receiveLoop, "PresencaP2pRx").apply {
                    priority = Thread.MAX_PRIORITY - 1
                    start()
                }
            } catch (e: Exception) {
                Log.w(TAG, "P2P UDP socket could not bind on port $port: ${e.message}")
                running.set(false)
            }
        }
        return detectLocalLanIpv4()
    }

    fun updatePeers(peers: Map<String, String>) {
        peerAddresses.clear()
        peers.forEach { (uid, ip) ->
            if (ip.isNotBlank()) {
                try {
                    peerAddresses[uid] = InetAddress.getByName(ip)
                } catch (_: Exception) {
                }
            }
        }
    }

    fun sendLocalVoiceFrame(pcmFloat: FloatArray, count: Int) {
        val sock = socket ?: return
        if (!running.get() || peerAddresses.isEmpty() || count <= 0) return

        // Header: 4 bytes roomHash + 1 byte uidLen + uidBytes + μ-law audio bytes
        val uidLen = localUidBytes.size.coerceAtMost(24)
        val packetSize = 5 + uidLen + count
        val data = ByteArray(packetSize)
        ByteBuffer.wrap(data).putInt(roomHash)
        data[4] = uidLen.toByte()
        System.arraycopy(localUidBytes, 0, data, 5, uidLen)
        val audioOffset = 5 + uidLen
        for (i in 0 until count) {
            data[audioOffset + i] = encodeMuLaw(pcmFloat[i])
        }

        for (addr in peerAddresses.values) {
            try {
                sock.send(DatagramPacket(data, data.size, addr, port))
            } catch (_: Exception) {
            }
        }
    }

    fun stop() {
        running.set(false)
        peerAddresses.clear()
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
        try {
            rxThread?.join(150)
        } catch (_: InterruptedException) {
        }
        rxThread = null
    }

    private fun receiveLoop() {
        val buf = ByteArray(1024)
        val floatBuf = FloatArray(512)
        val pkt = DatagramPacket(buf, buf.size)
        val sock = socket ?: return
        while (running.get() && !sock.isClosed) {
            try {
                sock.receive(pkt)
                if (pkt.length <= 6) continue
                val hash = ByteBuffer.wrap(pkt.data, 0, 4).int
                if (hash != roomHash) continue
                val uidLen = pkt.data[4].toInt() and 0xFF
                if (uidLen <= 0 || uidLen > 24 || pkt.length <= 5 + uidLen) continue
                val peerUid = String(pkt.data, 5, uidLen, Charsets.UTF_8)
                val audioOffset = 5 + uidLen
                val count = (pkt.length - audioOffset).coerceAtMost(floatBuf.size)
                for (i in 0 until count) {
                    floatBuf[i] = decodeMuLaw(pkt.data[audioOffset + i])
                }
                onPeerAudioFrame(peerUid, floatBuf, count)
            } catch (_: Exception) {
                if (!running.get()) break
            }
        }
    }

    // Standard ITU-T G.711 μ-law compression (2:1 compression with crisp voice dynamics)
    private fun encodeMuLaw(sample: Float): Byte {
        var s = (sample.coerceIn(-1f, 1f) * 32767f).toInt()
        val sign = if (s < 0) 0x80 else 0
        if (s < 0) s = -s
        if (s > 32635) s = 32635
        s += 0x84
        var exponent = 7
        var mask = 0x4000
        while ((s and mask) == 0 && exponent > 0) {
            exponent--
            mask = mask shr 1
        }
        val mantissa = (s shr (exponent + 3)) and 0x0F
        return (sign or (exponent shl 4) or mantissa).inv().toByte()
    }

    private fun decodeMuLaw(uLawByte: Byte): Float {
        val u = uLawByte.toInt().inv() and 0xFF
        val sign = u and 0x80
        val exponent = (u shr 4) and 0x07
        val mantissa = u and 0x0F
        var s = ((mantissa shl 3) + 0x84) shl exponent
        s -= 0x84
        if (sign != 0) s = -s
        return (s / 32768f).coerceIn(-1f, 1f)
    }

    companion object {
        private const val TAG = "LanP2pVoice"

        fun detectLocalLanIpv4(): String = try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            var candidate = ""
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        candidate = addr.hostAddress ?: ""
                        if (candidate.startsWith("192.168.") || candidate.startsWith("10.")) {
                            return candidate
                        }
                    }
                }
            }
            candidate
        } catch (_: Exception) {
            ""
        }
    }
}
