package com.desertcomm.p2p

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

object OnlineBlindRelay {
    private const val TAG = "SadaMultiRelay"
    private const val NOSTR_KIND = 1059

    private val defaultNostrRelays = java.util.concurrent.CopyOnWriteArrayList(listOf(
        "wss://nostr.data.haus",
        "wss://relay.primal.net",
        "wss://relay.snort.social",
        "wss://relay.nostr.wirednet.jp",
        "wss://nostr.bitcoiner.social"
    ))

    private fun buildClient(useTor: Boolean, port: Int = 9050): OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
        .pingInterval(25, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false)
        .connectTimeout(if (useTor) 20 else 6, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .apply {
            if (useTor) EmbeddedTorManager.applyTorNoLeakSocks(this, port)
            else dns(com.desertcomm.core.EncryptedMediaTransfer.safeDns)
        }
        .build()

    private val pendingOkCallbacks = java.util.concurrent.ConcurrentHashMap<String, (Boolean) -> Unit>()
    private val recentEnvelopeMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var torEnabled: Boolean = false
    @Volatile private var torRequired: Boolean = false
    @Volatile private var torReadyPort: Int = -1

    fun setTorRequired(required: Boolean) {
        torRequired = required
        if (required && torReadyPort <= 0) {
            nostrSockets.values.forEach { runCatching { it.close(1000, "tor_wait") } }
            nostrSockets.clear(); nostrConnected.clear()
            ntfyWs?.close(1000, "tor_wait"); ntfyWs = null; ntfyConnected = false
            updateConnectionState()
        }
    }
    @Volatile private var client: OkHttpClient = buildClient(false)

    fun setTorEnabled(useTor: Boolean, port: Int = EmbeddedTorManager.socksPort) {
        torRequired = useTor
        torReadyPort = if (useTor && port > 0) port else -1
        if (torEnabled == useTor && !useTor) return
        torEnabled = useTor
        client = buildClient(useTor, port)
        if (enabled && subscribedTopics.isNotEmpty()) {
            connectAllNostrRelays()
            if (!isDefaultNtfyHost(baseUrl)) connectNtfyWebSocket()
        }
    }

    private val chunkBuffer = mutableMapOf<String, MutableMap<Int, String>>()
    private const val MAX_CHUNK_CHARS = 2800
    private val reconnectExecutor = Executors.newSingleThreadScheduledExecutor()
    private val publishExecutor = java.util.concurrent.ThreadPoolExecutor(
        2, 4, 30L, java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.ArrayBlockingQueue(128),
        java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy()
    )

    private val nostrSockets = ConcurrentHashMap<String, WebSocket>()
    private val nostrConnected = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val relayBackoffSec = ConcurrentHashMap<String, Long>()
    private val relayFirstOpenDone = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    @Volatile private var lastConnectedCbMs: Long = 0L
    @Volatile private var lastEventSeenSec: Long = 0L

    private var ntfyWs: WebSocket? = null
    @Volatile private var ntfyConnected: Boolean = false
    @Volatile private var baseUrl: String = "https://ntfy.sh"
    @Volatile private var subscribedTopics: List<String> = emptyList()
    @Volatile private var enabled: Boolean = false
    @Volatile private var networkAvailable: Boolean = true

    private val _isOnlineConnected = MutableStateFlow(false)
    val isOnlineConnected: StateFlow<Boolean> = _isOnlineConnected.asStateFlow()

    private val _connectedRelayCount = MutableStateFlow(0)
    val connectedRelayCount: StateFlow<Int> = _connectedRelayCount.asStateFlow()

    private val _relayStatuses = MutableStateFlow(emptyMap<String, Boolean>())
    val relayStatuses = _relayStatuses.asStateFlow()

    fun addCustomRelay(url: String) {
        val clean = url.trim().trimEnd('/')
        if (clean.startsWith("wss://")) { // F-07: TLS required
            if (!defaultNostrRelays.contains(clean)) {
                defaultNostrRelays.add(clean)
                updateConnectionState()
                if (enabled) connectSingleNostrRelay(clean)
            }
        }
    }

    var onEnvelopeReceived: ((String) -> Unit)? = null
    var onRelayConnected: (() -> Unit)? = null

    private fun isDefaultNtfyHost(url: String): Boolean = runCatching {
        val h = java.net.URI(url).host?.lowercase() ?: return@runCatching false
        h == "ntfy.sh" || h.endsWith(".ntfy.sh")
    }.getOrDefault(false)

    fun topicForTag(destTag: String): String = "sada_v4_${destTag.uppercase()}"

    private fun updateConnectionState() {
        val total = nostrConnected.size + (if (ntfyConnected) 1 else 0)
        val statusMap = linkedMapOf<String, Boolean>()
        defaultNostrRelays.forEach { r -> statusMap[r] = nostrConnected.contains(r) }
        statusMap[baseUrl] = ntfyConnected
        _relayStatuses.value = statusMap
        _connectedRelayCount.value = total
        _isOnlineConnected.value = total > 0
    }

    fun configureAndStart(serverUrl: String, destTags: List<String>, isEnabled: Boolean) {
        val newBase = serverUrl.trim().trimEnd('/').ifEmpty { "https://ntfy.sh" }
        val newTopics = destTags.distinct().map { topicForTag(it) }
        val baseChanged = newBase != baseUrl
        val topicsChanged = newTopics != subscribedTopics
        baseUrl = newBase
        subscribedTopics = newTopics
        enabled = isEnabled
        networkAvailable = true
        if (!enabled || subscribedTopics.isEmpty()) { stop(); return }
        if (!baseChanged && nostrConnected.isNotEmpty()) {
            if (topicsChanged) refreshSubscriptionsAndKeepAlive(force = true)
            return
        }
        connectAllNostrRelays()
        if (!isDefaultNtfyHost(baseUrl)) connectNtfyWebSocket()
    }

    fun onNetworkAvailable() {
        networkAvailable = true
        ensureConnected()
    }

    fun onNetworkLost() {
        networkAvailable = false
        nostrSockets.values.forEach { runCatching { it.cancel() } }
        nostrSockets.clear()
        nostrConnected.clear()
        runCatching { ntfyWs?.cancel() }
        ntfyWs = null
        ntfyConnected = false
        updateConnectionState()
    }

    @Volatile private var lastRefreshReqMs: Long = 0L

    fun refreshSubscriptionsAndKeepAlive(force: Boolean = false) {
        val nowMs = System.currentTimeMillis()
        if (!force && (nowMs - lastRefreshReqMs) < 45_000L) { ensureConnected(); return }
        lastRefreshReqMs = nowMs
        if (!enabled || !networkAvailable || subscribedTopics.isEmpty()) return
        if (torRequired && torReadyPort <= 0) return
        ensureConnected()
        val since = (System.currentTimeMillis() / 1000L) - 3600L
        val tagsJson = JSONArray(subscribedTopics.map { NostrCrypto.sha256Hex(it) })
        val filter = JSONObject().apply {
            put("kinds", JSONArray(listOf(NOSTR_KIND)))
            put("#p", tagsJson)
            put("since", since)
        }
        val reqMsg = JSONArray().apply {
            put("REQ")
            put("sada_sub")
            put(filter)
        }.toString()
        for ((url, ws) in nostrSockets) {
            if (nostrConnected.contains(url)) {
                val sent = runCatching { ws.send(reqMsg) }.getOrDefault(false)
                if (!sent) {
                    nostrSockets.remove(url)
                    nostrConnected.remove(url)
                    connectSingleNostrRelay(url)
                }
            }
        }
        updateConnectionState()
    }

    fun ensureConnected() {
        if (!enabled || !networkAvailable || subscribedTopics.isEmpty()) return
        for (relayUrl in defaultNostrRelays) {
            if (!nostrConnected.contains(relayUrl) && !nostrSockets.containsKey(relayUrl)) {
                connectSingleNostrRelay(relayUrl)
            }
        }
        if (!ntfyConnected && ntfyWs == null) {
            if (!isDefaultNtfyHost(baseUrl)) connectNtfyWebSocket()
        }
    }

    fun stop() {
        enabled = false
        nostrSockets.values.forEach { runCatching { it.close(1000, "Air-Gap") } }
        nostrSockets.clear()
        nostrConnected.clear()
        runCatching { ntfyWs?.close(1000, "Air-Gap") }
        ntfyWs = null
        ntfyConnected = false
        updateConnectionState()
    }

    private fun connectAllNostrRelays() {
        nostrSockets.values.forEach { runCatching { it.cancel() } }
        nostrSockets.clear()
        nostrConnected.clear()
        updateConnectionState()
        for (relayUrl in defaultNostrRelays) {
            connectSingleNostrRelay(relayUrl)
        }
    }

    private fun connectSingleNostrRelay(relayUrl: String) {
        if (torRequired && torReadyPort <= 0) return
        if (!enabled || !networkAvailable || subscribedTopics.isEmpty()) return
        synchronized(nostrSockets) {
            if (nostrSockets.containsKey(relayUrl)) return
            val req = Request.Builder().url(relayUrl).build()
            val ws = client.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (nostrSockets[relayUrl] !== webSocket) {
                        runCatching { webSocket.close(1000, "stale") }
                        return
                    }
                    nostrConnected.add(relayUrl)
                    updateConnectionState()
                    val nowSec = System.currentTimeMillis() / 1000L
                    val since = if (relayFirstOpenDone.add(relayUrl)) {
                        nowSec - 43200L
                    } else if (lastEventSeenSec > 0L) {
                        (lastEventSeenSec - 120L).coerceAtLeast(nowSec - 43200L)
                    } else {
                        nowSec - 3600L
                    }
                    val tagsJson = JSONArray(subscribedTopics.map { NostrCrypto.sha256Hex(it) })
                    val filter = JSONObject().apply {
                        put("kinds", JSONArray(listOf(NOSTR_KIND)))
                        put("#p", tagsJson)
                        put("since", since)
                    }
                    val reqMsg = JSONArray().apply {
                        put("REQ")
                        put("sada_sub")
                        put(filter)
                    }.toString()
                    webSocket.send(reqMsg)
                    Log.d(TAG, "Nostr relay connected: $relayUrl")
                    val now = System.currentTimeMillis()
                    if (now - lastConnectedCbMs > 5_000L) {
                        lastConnectedCbMs = now
                        onRelayConnected?.invoke()
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.length > 262_144) return
                    runCatching {
                        val arr = JSONArray(text)
                        val kindTag = arr.optString(0)
                        if (arr.length() >= 3 && kindTag == "EVENT") {
                            val ev = arr.optJSONObject(2) ?: return
                            if (ev.optInt("kind", -1) != 1059) return
                            val evId = ev.optString("id")
                            val evPub = ev.optString("pubkey")
                            val evSig = ev.optString("sig")
                            val evCreated = ev.optLong("created_at", -1L)
                            val evTags = (ev.optJSONArray("tags")?.toString() ?: "[]").replace("\\/", "/")
                            if (evId.length != 64 || evPub.length != 64 || evSig.length != 128 || evCreated <= 0L) return
                            val content = ev.optString("content", "")
                            if (content.isEmpty() || content.length > 200_000) return
                            val nowSecEv = System.currentTimeMillis() / 1000L
                            if (evCreated < nowSecEv - 86_400L || evCreated > nowSecEv + 600L) return
                            val tagsArr = ev.optJSONArray("tags") ?: return
                            if (tagsArr.length() == 0 || tagsArr.length() > 16) return
                            val myTopicHashes = subscribedTopics.map { NostrCrypto.sha256Hex(it) }.toSet()
                            var matchedTarget = false
                            for (ti in 0 until tagsArr.length()) {
                                val tItem = tagsArr.optJSONArray(ti) ?: continue
                                if (tItem.length() >= 2 && tItem.optString(0) == "p" && myTopicHashes.contains(tItem.optString(1).lowercase())) {
                                    matchedTarget = true
                                    break
                                }
                            }
                            if (!matchedTarget) return
                            if (seenNostrEventIds.containsKey(evId)) return
                if (!com.desertcomm.core.NativeBridgeV3.verifyNostrEventK256(evId, evPub, evCreated, 1059, evTags, content, evSig)) return
                if (!allowNostrEvent(evId, evPub)) return
                            lastEventSeenSec = System.currentTimeMillis() / 1000L; deliverPayload(content)
                        } else if (arr.length() >= 3 && kindTag == "OK") {
                            val evId = arr.optString(1)
                            val accepted = arr.optBoolean(2, false)
                            if (accepted) {
                                relayBackoffSec[relayUrl] = 3L
                                pendingOkCallbacks.remove(evId)?.invoke(true)
                            } else {
                                Log.w(TAG, "Relay REJECTED $relayUrl: ${arr.optString(3)}")
                            }
                        } else if (kindTag == "EOSE") {
                            relayBackoffSec[relayUrl] = 3L
                        } else if (arr.length() >= 2 && kindTag == "CLOSED") {
                            Log.w(TAG, "Relay CLOSED $relayUrl: ${arr.optString(2)}")
                            reconnectExecutor.schedule({
                                if (enabled && nostrSockets[relayUrl] === webSocket && nostrConnected.contains(relayUrl)) {
                                    val since = (System.currentTimeMillis() / 1000L) - 300L
                                    val tagsJson = JSONArray(subscribedTopics.map { NostrCrypto.sha256Hex(it) })
                                    val filter = JSONObject().apply {
                                        put("kinds", JSONArray(listOf(NOSTR_KIND)))
                                        put("#p", tagsJson)
                                        put("since", since)
                                    }
                                    val reqMsg = JSONArray().apply { put("REQ"); put("sada_sub"); put(filter) }.toString()
                                    runCatching { webSocket.send(reqMsg) }
                                }
                            }, 5L, TimeUnit.SECONDS)
                        }
                    }
                }

                private fun handleDisconnect(webSocket: WebSocket, reason: String) {
                    val isCurrent = synchronized(nostrSockets) {
                        if (nostrSockets[relayUrl] === webSocket) {
                            nostrSockets.remove(relayUrl)
                            nostrConnected.remove(relayUrl)
                            true
                        } else false
                    }
                    if (!isCurrent) return
                    Log.d(TAG, "Relay disconnected $relayUrl: $reason")
                    updateConnectionState()
                    if (enabled && networkAvailable) {
                        val delaySec = relayBackoffSec[relayUrl] ?: 3L
                        relayBackoffSec[relayUrl] = (delaySec * 2L).coerceAtMost(60L)
                        reconnectExecutor.schedule({
                            if (enabled && networkAvailable && !nostrSockets.containsKey(relayUrl)) {
                                connectSingleNostrRelay(relayUrl)
                            }
                        }, delaySec, TimeUnit.SECONDS)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    handleDisconnect(webSocket, t.message ?: "failure")
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    handleDisconnect(webSocket, "closed $code $reason")
                }
            })
            nostrSockets[relayUrl] = ws
        }
    }

    private fun connectNtfyWebSocket() {
        if (torRequired && torReadyPort <= 0) return
        if (!enabled || !networkAvailable || subscribedTopics.isEmpty()) return
        runCatching { ntfyWs?.cancel() }
        if (!baseUrl.startsWith("https://", ignoreCase = true)) return
        val wsBase = baseUrl.replaceFirst("https://", "wss://", ignoreCase = true)
        val topicsPath = subscribedTopics.joinToString(",")
        val url = "$wsBase/$topicsPath/ws?since=12h"
        val req = Request.Builder().url(url).build()
        ntfyWs = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                ntfyConnected = true
                updateConnectionState()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.length > 262_144) return
                runCatching {
                    val obj = JSONObject(text)
                    if (obj.optString("event") == "message") {
                        deliverPayload(obj.optString("message", ""), allowChunks = true)
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                ntfyConnected = false
                ntfyWs = null
                updateConnectionState()
                if (enabled) {
                    reconnectExecutor.schedule({
                        if (enabled && !ntfyConnected) connectNtfyWebSocket()
                    }, 3L, TimeUnit.SECONDS)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                ntfyConnected = false
                ntfyWs = null
                updateConnectionState()
            }
        })
    }

    private val chunkTimestamps = mutableMapOf<String, Long>()
    private val seenNostrEventIds = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val pubkeyRateWindow = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Int>>()
    @Volatile private var ntfyBackoffSec = 3L
    @Volatile private var globalRateWinMs = 0L
    @Volatile private var globalRateCnt = 0
    private fun allowNostrEvent(evId: String, evPub: String): Boolean {
        val now = System.currentTimeMillis()
        if (seenNostrEventIds.size >= 4096) { seenNostrEventIds.entries.removeIf { now - it.value > 600_000L }
        if (seenNostrEventIds.size >= 4096) seenNostrEventIds.keys.take(512).forEach { seenNostrEventIds.remove(it) } }
        if (seenNostrEventIds.putIfAbsent(evId, now) != null) return false
        synchronized(pubkeyRateWindow) {
            if (now - globalRateWinMs > 10_000L) { globalRateWinMs = now; globalRateCnt = 0 }
            if (globalRateCnt >= 400) return false
            globalRateCnt++
            if (pubkeyRateWindow.size >= 1024) { pubkeyRateWindow.entries.removeIf { now - it.value.first > 20_000L } }
            val prev = pubkeyRateWindow[evPub]
            val next = if (prev == null || now - prev.first > 10_000L) now to 1 else prev.first to (prev.second + 1)
            pubkeyRateWindow[evPub] = next
            if (next.second > 20) return false
        }
        return true
    }
    private fun deliverPayload(msg: String, allowChunks: Boolean = false) {
        when {
            msg.startsWith("DTN|") -> {
                val msgUid = NostrCrypto.sha256Hex(msg)
                val now = System.currentTimeMillis()
                val prev = recentEnvelopeMs[msgUid]
                if (prev == null || now - prev > 15_000L) {
                    recentEnvelopeMs[msgUid] = now
                    if (recentEnvelopeMs.size > 1500) { val cut = now - 30_000L
                    recentEnvelopeMs.entries.removeIf { it.value < cut }
                    if (recentEnvelopeMs.size > 1500) recentEnvelopeMs.keys.take(300).forEach { recentEnvelopeMs.remove(it) } }
                    onEnvelopeReceived?.invoke(msg)
                }
            }
            msg.startsWith("CHK|") -> if (allowChunks) handleIncomingChunk(msg)
        }
    }

    private fun handleIncomingChunk(raw: String) {
        val p = raw.split("|", limit = 5)
        if (p.size != 5) return
        val cid = p[1]
        val idx = p[2].toIntOrNull() ?: return
        val total = p[3].toIntOrNull() ?: return
        val part = p[4]
        val partBytes = part.toByteArray(Charsets.UTF_8).size
        if (cid.length !in 1..64 || total !in 1..64 || idx !in 0 until total || partBytes > 16_384) return
        val nowChk = System.currentTimeMillis()
        val assembled = synchronized(chunkBuffer) {
            val expired = chunkTimestamps.entries.filter { nowChk - it.value > 45_000L }.map { it.key }
            expired.forEach { chunkBuffer.remove(it); chunkTimestamps.remove(it) }
            if (!chunkBuffer.containsKey(cid) && chunkBuffer.size >= 64) {
                chunkBuffer.keys.firstOrNull()?.let { chunkBuffer.remove(it); chunkTimestamps.remove(it) }
            }
            chunkTimestamps[cid] = nowChk
            val map = chunkBuffer.getOrPut(cid) { mutableMapOf() }
            val curBytes = map.values.sumOf { it.toByteArray(Charsets.UTF_8).size } - (map[idx]?.toByteArray(Charsets.UTF_8)?.size ?: 0)
            if (curBytes + partBytes > 262_144) return@synchronized null
            map[idx] = part
            if (map.size == total) {
                val full = (0 until total).joinToString("") { map[it] ?: "" }
                chunkBuffer.remove(cid); chunkTimestamps.remove(cid)
                if (full.toByteArray(Charsets.UTF_8).size <= 262_144) full else null
            } else null
        }
        if (assembled != null && assembled.startsWith("DTN|")) {
            deliverPayload(assembled)
        }
    }

    fun publishEnvelope(destTag: String, dtnEnvelope: String, onResult: ((Boolean) -> Unit)? = null) {
        if (!enabled) {
            onResult?.invoke(false)
            return
        }
        val topic = topicForTag(destTag)
        val hasCustomNtfy = !isDefaultNtfyHost(baseUrl)

        // 1) البث اللامركزي الفوري عبر جميع مرحّلات Nostr المتصلة
        if (nostrSockets.isNotEmpty()) {
            publishExecutor.execute {
                runCatching {
                    val eventJson = NostrCrypto.buildSignedEventJson(NostrCrypto.sha256Hex(topic), dtnEnvelope, NOSTR_KIND)
                    val evId = Regex("\"id\":\"([0-9a-f]{64})\"").find(eventJson)?.groupValues?.get(1)
                    if (evId != null && onResult != null) {
                        pendingOkCallbacks[evId] = onResult
                    }
                    var sentCount = 0
                    for ((url, ws) in nostrSockets) {
                        if (nostrConnected.contains(url) && ws.send(eventJson)) {
                            sentCount++
                        }
                    }
                    if (sentCount > 0) {
                        if (hasCustomNtfy) publishViaNtfy(topic, dtnEnvelope, null)
                        if (evId != null && onResult != null) {
                            reconnectExecutor.schedule({
                                pendingOkCallbacks.remove(evId)?.let { cb -> ensureConnected(); cb(false) }
                            }, 3500L, TimeUnit.MILLISECONDS)
                        } else {
                            onResult?.invoke(true)
                        }
                    } else {
                        if (evId != null) pendingOkCallbacks.remove(evId)
                        ensureConnected()
                        if (hasCustomNtfy) publishViaNtfy(topic, dtnEnvelope, onResult) else onResult?.invoke(false)
                    }
                }
            }
            return
        }

        // 2) الاحتياط عبر الخادم الخاص فقط (لا سقوط صامت نحو ntfy.sh العام)
        if (hasCustomNtfy) {
            publishViaNtfy(topic, dtnEnvelope, onResult)
        } else {
            ensureConnected()
            onResult?.invoke(false)
        }
    }

    private fun publishViaNtfy(topic: String, dtnEnvelope: String, onResult: ((Boolean) -> Unit)?) {
        val url = "$baseUrl/$topic"
        if (dtnEnvelope.length <= 6000) {
            postRaw(url, dtnEnvelope, true, onResult)
            return
        }
        val cid = java.util.UUID.randomUUID().toString().take(8)
        val parts = dtnEnvelope.chunked(MAX_CHUNK_CHARS)
        val total = parts.size
        val okCount = AtomicInteger(0)
        val doneCount = AtomicInteger(0)
        parts.forEachIndexed { idx, part ->
            val chunkMsg = "CHK|$cid|$idx|$total|$part"
            postRaw(url, chunkMsg, true) { ok ->
                if (ok) okCount.incrementAndGet()
                if (doneCount.incrementAndGet() == total) {
                    onResult?.invoke(okCount.get() == total)
                }
            }
        }
    }

    private fun postRaw(url: String, text: String, retryOn429: Boolean = true, onResult: ((Boolean) -> Unit)? = null) {
        if (torRequired && torReadyPort <= 0) { onResult?.invoke(false); return } // H3: fail-closed
        val body = text.toByteArray(Charsets.UTF_8).toRequestBody("text/plain; charset=utf-8".toMediaType())
        val req = Request.Builder().url(url).post(body).build()
        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { onResult?.invoke(false) }
            override fun onResponse(call: Call, response: Response) {
                val code = response.code
                val ok = response.isSuccessful
                response.close()
                if (code == 429 && retryOn429) {
                    reconnectExecutor.schedule({ postRaw(url, text, retryOn429 = false, onResult = onResult) }, 4L, TimeUnit.SECONDS)
                    return
                }
                onResult?.invoke(ok)
            }
        })
    }
}
