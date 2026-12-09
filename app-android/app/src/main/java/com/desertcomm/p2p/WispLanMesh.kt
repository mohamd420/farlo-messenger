package com.desertcomm.p2p

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

object WispLanMesh {
    private const val TAG = "DesertWISP"
    private const val PORT = 49155
    private const val MULTICAST_GROUP = "239.255.77.77"
    private const val SINGLE_MTU_CHARS = 1200
    private const val CHUNK_CHARS = 1050
    private const val MAX_ENVELOPE_CHARS = 30_000
    private const val MAX_CHUNKS = 30
    private const val MAX_CONCURRENT_MSGS = 32
    private const val CHUNK_TTL_MS = 10_000L

    private val rxExecutor = Executors.newSingleThreadExecutor()
    private val txExecutor = ThreadPoolExecutor(1, 4, 30L, TimeUnit.SECONDS, ArrayBlockingQueue(32), ThreadPoolExecutor.DiscardPolicy())
    private var multicastLock: WifiManager.MulticastLock? = null
    private var rxSocket: MulticastSocket? = null
    @Volatile private var running = false

    private data class ChunkBucket(val total: Int, val parts: Array<String?>, val createdMs: Long)
    private val chunkMap = LinkedHashMap<String, ChunkBucket>()

    var onPacketReceived: ((String) -> Unit)? = null

    internal fun fragmentEnvelope(dtnEnvelope: String): List<String> {
        if (dtnEnvelope.isEmpty() || dtnEnvelope.length > MAX_ENVELOPE_CHARS) return emptyList()
        if (dtnEnvelope.toByteArray(Charsets.UTF_8).size <= SINGLE_MTU_CHARS) return listOf(dtnEnvelope)
        val parts = dtnEnvelope.chunked(CHUNK_CHARS)
        if (parts.size > MAX_CHUNKS) return emptyList()
        val msgId = UUID.randomUUID().toString().replace("-", "").take(8)
        return parts.mapIndexed { idx, chunk -> "WCHK|$msgId|$idx|${parts.size}|$chunk" }
    }

    internal fun ingestPacket(raw: String, nowMs: Long = System.currentTimeMillis()): String? {
        if (raw.startsWith("DTN|")) return raw
        if (!raw.startsWith("WCHK|")) return null
        val p = raw.split("|", limit = 5)
        if (p.size != 5) return null
        val msgId = p[1]
        val idx = p[2].toIntOrNull() ?: return null
        val total = p[3].toIntOrNull() ?: return null
        val body = p[4]
        if (msgId.length != 8 || total !in 2..MAX_CHUNKS || idx !in 0 until total || body.length > CHUNK_CHARS + 16) return null
        synchronized(chunkMap) {
            val it = chunkMap.entries.iterator()
            while (it.hasNext()) { if (nowMs - it.next().value.createdMs > CHUNK_TTL_MS) it.remove() }
            val bucket = chunkMap[msgId] ?: run {
                if (chunkMap.size >= MAX_CONCURRENT_MSGS) {
                    chunkMap.keys.firstOrNull()?.let { chunkMap.remove(it) }
                }
                ChunkBucket(total, arrayOfNulls(total), nowMs).also { chunkMap[msgId] = it }
            }
            if (bucket.total != total) return null
            bucket.parts[idx] = body
            if (bucket.parts.all { it != null }) {
                chunkMap.remove(msgId)
                val assembled = bucket.parts.joinToString("")
                return if (assembled.startsWith("DTN|") && assembled.length <= MAX_ENVELOPE_CHARS) assembled else null
            }
            return null
        }
    }

    fun start(context: Context) {
        if (running) return
        running = true
        runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wm?.createMulticastLock("DesertComm::WispMeshLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        rxExecutor.execute {
            try {
                val sock = MulticastSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(InetSocketAddress(PORT))
                }
                rxSocket = sock
                runCatching { sock.joinGroup(InetAddress.getByName(MULTICAST_GROUP)) }
                val buf = ByteArray(2048)
                val ipRates = HashMap<String, Pair<Long, Int>>(); var globalSec = 0L; var globalCnt = 0
                while (running) {
                    val pkt = DatagramPacket(buf, buf.size)
                    sock.receive(pkt)
                    val text = String(pkt.data, pkt.offset, pkt.length, Charsets.UTF_8)
                    val srcIp = pkt.address?.hostAddress ?: ""
                    val nowSec = System.currentTimeMillis() / 1000L
                    val prevR = ipRates[srcIp]
                    val cnt = if (prevR != null && prevR.first == nowSec) prevR.second + 1 else 1
                    if (nowSec != globalSec) { globalSec = nowSec; globalCnt = 0; ipRates.entries.removeIf { it.value.first != nowSec } }
                    globalCnt++
                    if (ipRates.size < 128 || ipRates.containsKey(srcIp)) ipRates[srcIp] = nowSec to cnt
                    if (globalCnt <= 200 && cnt <= 45) {
                        val assembled = ingestPacket(text)
                        if (assembled != null) onPacketReceived?.invoke(assembled)
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "WISP mesh listener stopped: ${e.message}")
            }
        }
    }

    fun stop() {
        running = false
        runCatching { rxSocket?.close() }
        rxSocket = null
        runCatching { if (multicastLock?.isHeld == true) multicastLock?.release() }
        multicastLock = null
        synchronized(chunkMap) { chunkMap.clear() }
    }

    fun setForegroundPower(active: Boolean) {
        runCatching {
            val lock = multicastLock ?: return
            if (active && !lock.isHeld) lock.acquire()
            else if (!active && lock.isHeld) lock.release()
        }
    }

    fun broadcastDtnEnvelope(dtnEnvelope: String) {
        val frames = fragmentEnvelope(dtnEnvelope)
        if (frames.isEmpty()) return
        txExecutor.execute {
            try {
                DatagramSocket().use { sock ->
                    sock.broadcast = true
                    val targets = mutableSetOf<InetAddress>(
                        InetAddress.getByName("255.255.255.255"),
                        InetAddress.getByName(MULTICAST_GROUP)
                    )
                    val interfaces = NetworkInterface.getNetworkInterfaces()
                    while (interfaces != null && interfaces.hasMoreElements()) {
                        val ni = interfaces.nextElement()
                        if (ni.isLoopback || !ni.isUp) continue
                        for (ia in ni.interfaceAddresses) {
                            ia.broadcast?.let { targets.add(it) }
                        }
                    }
                    for (frame in frames) {
                        val bytes = frame.toByteArray(Charsets.UTF_8)
                        if (bytes.size > 1400) continue
                        for (addr in targets) {
                            runCatching { sock.send(DatagramPacket(bytes, bytes.size, addr, PORT)) }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "WISP broadcast failed: ${e.message}")
            }
        }
    }
}
