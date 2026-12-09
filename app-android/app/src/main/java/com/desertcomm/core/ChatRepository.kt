package com.desertcomm.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import com.desertcomm.BleManager
import com.desertcomm.BleState
import com.desertcomm.MainActivity
import com.desertcomm.modem.SatelliteNtnManager
import com.desertcomm.modem.SubNoiseAudioModem
import com.desertcomm.p2p.WifiDirectManager
import com.desertcomm.p2p.OnlineBlindRelay
import com.desertcomm.p2p.WispLanMesh
import com.desertcomm.security.HardwareKeystore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

enum class SendTransportMode(val label: String) {
    LOCAL_DIRECT("قريب"),
    SATELLITE_NTN("فضائي"),
    TACTICAL_RADIO("تكتيكي"),
    SUB_NOISE_8FSK("تحت الضجيج")
}

data class ChatMessage(
    val text: String,
    val isMe: Boolean,
    val timeText: String,
    val statusBadge: String = "",
    val uid: String = UUID.randomUUID().toString().take(8),
    val expiresAtMs: Long = 0L
)

object ChatRepository {
    private val UUID_STRICT_REGEX =
        Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    private fun verifyAndPinSenderKeys(
        appContext: Context,
        sender: String,
        senderPubB64: String,
        sigB64: String?,
        canonical: ByteArray
    ): Boolean =
        BleHandshakeHandler.verifyAndPinSenderKeys(
            appContext,
            sender,
            senderPubB64,
            sigB64,
            canonical
        )

    @Volatile
    private var myBleEphPub: ByteArray? = null
    private fun deriveBleDirKey(
        shared: ByteArray,
        label: String,
        transcript: ByteArray
    ): ByteArray =
        BleHandshakeHandler.deriveBleDirKey(shared, label, transcript)

    private fun signBleHandshake(ephPub: ByteArray, peerEph: ByteArray? = null): ByteArray? =
        BleHandshakeHandler.signBleHandshake(myStaticPriv, myStaticPub, ephPub, peerEph)

    private var lastVerifiedBlePeerId: String?
        get() = BleHandshakeHandler.lastVerifiedBlePeerId
        set(v) {
            BleHandshakeHandler.lastVerifiedBlePeerId = v
        }

    private fun verifyBleHandshake(
        ctx: Context,
        raw: ByteArray,
        expectedPeerEph: ByteArray? = null
    ): ByteArray? =
        BleHandshakeHandler.verifyBleHandshake(ctx, raw, expectedPeerEph)

    private fun unwrapMediaPayload(raw: String): String = EnvelopeCodec.unwrapMediaPayload(raw)
    private fun computeExpiryMs(raw: String): Long = EnvelopeCodec.computeExpiryMs(raw)
    private fun deleteMediaFilesForText(ctx: Context, text: String) =
        EnvelopeCodec.deleteMediaFilesForText(ctx, text)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val cryptoExecutor = java.util.concurrent.ThreadPoolExecutor(
        4,
        4,
        60L,
        java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.ArrayBlockingQueue(256),
        java.util.concurrent.ThreadPoolExecutor.DiscardPolicy()
    )
    private val mediaExecutor = java.util.concurrent.ThreadPoolExecutor(
        2,
        2,
        30L,
        java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.ArrayBlockingQueue(8),
        java.util.concurrent.ThreadPoolExecutor.DiscardPolicy()
    )
    private val diskExecutor = Executors.newSingleThreadExecutor()
    private val dtnScheduler = Executors.newSingleThreadScheduledExecutor()

    private val _myId = MutableStateFlow("جاري التوليد...")
    val myId: StateFlow<String> = _myId.asStateFlow()

    private val _conversations =
        MutableStateFlow(mapOf("" to emptyList<ChatMessage>()).filterKeys { false })
    val conversations = _conversations.asStateFlow()

    private val _savedPeers = MutableStateFlow<List<String>>(emptyList())
    val savedPeers: StateFlow<List<String>> = _savedPeers.asStateFlow()

    private val _nicknames = MutableStateFlow(mapOf("" to "").filterKeys { false })
    val nicknames = _nicknames.asStateFlow()

    private val _groups = MutableStateFlow(mapOf("" to "").filterKeys { false })
    val groups = _groups.asStateFlow()

    private val _blockedPeers = MutableStateFlow<Set<String>>(emptySet())
    val blockedPeers = _blockedPeers.asStateFlow()
    private val _onlineEnabled = MutableStateFlow(true)
    val onlineEnabled = _onlineEnabled.asStateFlow()

    private val _unreadCounts = MutableStateFlow(mapOf("" to 0).filterKeys { false })
    val unreadCounts = _unreadCounts.asStateFlow()

    @Volatile
    var currentOpenChatId: String? = null

    private val _transferProgress = MutableStateFlow(mapOf("" to 0f).filterKeys { false })
    val transferProgress = _transferProgress.asStateFlow()
    private val _reactions = MutableStateFlow(emptyMap<String, String>())
    val reactions = _reactions.asStateFlow()
    private val _chatLastActivity = MutableStateFlow(emptyMap<String, Long>())
    val chatLastActivity = _chatLastActivity.asStateFlow()

    fun sendReaction(
        appContext: Context,
        chatId: String,
        targetUid: String,
        emoji: String,
        sendMode: SendTransportMode
    ) {
        val updated = _reactions.value.toMutableMap()
        if (updated.size >= 500) updated.keys.firstOrNull()?.let { updated.remove(it) }
        updated["${chatId.trim().uppercase()}|$targetUid"] = emoji.take(8)
        _reactions.value = updated
        sendMessage(appContext, chatId, "REACT|$targetUid|${emoji.take(8)}", sendMode)
    }

    private fun scheduleDeliveryRetry(
        chatId: String,
        msgUid: String,
        destTag: String,
        dtnEnvelope: String
    ) {
        listOf(4_000L, 12_000L, 30_000L, 60_000L).forEach { waitMs ->
            mainHandler.postDelayed({
                val stillUnacked =
                    _conversations.value[chatId]?.firstOrNull { it.uid == msgUid }?.statusBadge != "✓✓"
                if (stillUnacked && _onlineEnabled.value) {
                    /* sender never wipes active PQ session on slow ACK */
                    if (waitMs == 4_000L && (BleManager.isHandshakeCompleted || BleManager.peers.value.isNotEmpty())) { // Hybrid BLE failover
                        cryptoExecutor.execute {
                            val bleKey = bleTxKey
                            if (BleManager.isHandshakeCompleted && bleKey != null) {
                                NativeBridge.safeSeal(
                                    bleKey,
                                    dtnEnvelope.toByteArray(Charsets.UTF_8)
                                ).onSuccess { pkts ->
                                    val mid = SecureRandom().nextInt()
                                    BleManager.sendPackets(pkts.map { pkt ->
                                        ByteBuffer.allocate(4 + pkt.size).putInt(mid).put(pkt)
                                            .array()
                                    })
                                }
                            } else {
                                NativeBridgeV3.dtnEnqueueBundle(
                                    dtnEnvelope.toByteArray(Charsets.UTF_8),
                                    System.currentTimeMillis(),
                                    86_400_000L
                                )
                                val pNear = BleManager.peers.value.firstOrNull {
                                    chatId.startsWith(
                                        it.id,
                                        ignoreCase = true
                                    )
                                } ?: BleManager.peers.value.firstOrNull()
                                if (pNear != null && BleManager.bleState.value != BleState.CONNECTING) {
                                    appCtxRef?.let { BleManager.connectToDevice(it, pNear.device) }
                                }
                            }
                        }
                    }
                    OnlineBlindRelay.ensureConnected()
                    OnlineBlindRelay.publishEnvelope(destTag, dtnEnvelope, null)
                }
            }, waitMs)
        }
    }

    private fun scheduleAutoDeleteIfExpiring(
        chatId: String,
        msgUid: String,
        text: String,
        isMe: Boolean? = null
    ) {
        val clean =
            if (text.indexOf(":\n") in 1..64) text.substring(text.indexOf(":\n") + 2) else text
        if (clean.startsWith("EXP|")) {
            val sec = clean.split("|", limit = 3).getOrNull(1)?.toIntOrNull() ?: return
            if (sec in 5..86400) {
                mainHandler.postDelayed({
                    val stillPending =
                        (isMe == true) && (_conversations.value[chatId]?.firstOrNull { it.uid == msgUid && it.isMe }?.statusBadge == "⏳")
                    if (stillPending) {
                        mainHandler.postDelayed(
                            { deleteLocalMessage(chatId, msgUid, isMe) },
                            30_000L
                        )
                    } else {
                        deleteLocalMessage(chatId, msgUid, isMe)
                    }
                }, sec * 1000L)
            }
        }
    }

    private val _dtnQueuedCount = MutableStateFlow(0)
    val dtnQueuedCount: StateFlow<Int> = _dtnQueuedCount.asStateFlow()

    private val _keystoreReady = MutableStateFlow(false)
    val keystoreReady: StateFlow<Boolean> = _keystoreReady.asStateFlow()

    @Volatile
    var sessionKey: ByteArray? = null
        private set
    @Volatile
    private var bleTxKey: ByteArray? = null
    @Volatile
    private var bleRxKey: ByteArray? = null
    private val blindRelayTimes = java.util.ArrayDeque<Long>()
    private fun allowBlindRelay(): Boolean = synchronized(blindRelayTimes) {
        val n = System.currentTimeMillis()
        while (blindRelayTimes.isNotEmpty() && blindRelayTimes.first() < n - 60_000L) blindRelayTimes.removeFirst()
        if (blindRelayTimes.size >= 20) false else {
            blindRelayTimes.addLast(n)
            true
        }
    }

    @Volatile
    private var engineStarted = false
    @Volatile
    var isUiInForeground = false

    fun onUiVisibilityChanged(inForeground: Boolean) {
        isUiInForeground = inForeground
        BleManager.setPowerMode(inForeground)
        WispLanMesh.setForegroundPower(inForeground)
    }

    private var appCtxRef: Context? = null
    @Volatile
    private var myStaticPriv: ByteArray? = null
    @Volatile
    private var myStaticPub: ByteArray? = null
    private var myStaticEdPub: ByteArray? = null
    private val _myDisplayName = MutableStateFlow("")
    val myDisplayName: StateFlow<String> = _myDisplayName.asStateFlow()
    private val _peerProfileNames = MutableStateFlow(mapOf("" to "").minus(""))
    val peerProfileNames = _peerProfileNames.asStateFlow()
    private val _hiddenChats = MutableStateFlow<Set<String>>(emptySet())
    val hiddenChats: StateFlow<Set<String>> = _hiddenChats.asStateFlow()
    private val announcedNameTargets = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val distributedGrpKeys = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val pendingGroupBundles =
        java.util.Collections.synchronizedList(mutableListOf<Triple<String, Int, String>>())
    private val grpSkReqCooldownMs =
        java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Long>>()
    private val grpSkReplyCooldownMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val grpSkGroupRateMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val seenBundleUids =
        java.util.Collections.synchronizedSet(java.util.LinkedHashSet<String>())
    private val groupAckReceivers =
        java.util.concurrent.ConcurrentHashMap<String, MutableSet<String>>()
    private val autoPqResyncLastMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile
    private var lastPqResyncBroadcastMs: Long = 0L

    private val _peerLastSeenMs = kotlinx.coroutines.flow.MutableStateFlow(emptyMap<String, Long>())
    val peerLastSeenMs = _peerLastSeenMs.asStateFlow()
    private val _myBio = kotlinx.coroutines.flow.MutableStateFlow("")
    val myBio = _myBio.asStateFlow()
    private val _myAvatarB64 = kotlinx.coroutines.flow.MutableStateFlow("")
    val myAvatarB64 = _myAvatarB64.asStateFlow()
    private val _peerBios = kotlinx.coroutines.flow.MutableStateFlow(emptyMap<String, String>())
    val peerBios = _peerBios.asStateFlow()
    private val _peerAvatars = kotlinx.coroutines.flow.MutableStateFlow(emptyMap<String, String>())
    val peerAvatars = _peerAvatars.asStateFlow()
    @Volatile
    private var profilesLoaded = false

    fun ensureProfilesLoaded(context: Context) {
        if (profilesLoaded) return
        profilesLoaded = true
        _myBio.value = HardwareKeystore.getMyBio(context)
        _myAvatarB64.value = HardwareKeystore.getMyAvatarB64(context)
        _peerBios.value = HardwareKeystore.getAllPeerBios(context)
        _peerAvatars.value = HardwareKeystore.getAllPeerAvatars(context)
    }

    private val v6CapablePeers = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val lastProfileSyncMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val syncedProfileToV6Peers =
        java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private fun markPeerV6AndSyncProfile(context: Context, peerId: String) {
        val clean = peerId.trim().uppercase()
        if (!clean.startsWith("DC-")) return
        v6CapablePeers.add(clean)
        val nowSyncMs = System.currentTimeMillis(); val prevSyncMs = lastProfileSyncMs[clean] ?: 0L; if (nowSyncMs - prevSyncMs > 60_000L) { lastProfileSyncMs[clean] = nowSyncMs; syncedProfileToV6Peers.add(clean);
            ensureProfilesLoaded(context)
            val b = _myBio.value
            val av = _myAvatarB64.value
            if (b.isNotBlank()) sendControlEnvelope(
                context,
                clean,
                "PROFILE_BIO|$b",
                SendTransportMode.LOCAL_DIRECT
            )
            if (av.isNotBlank()) sendControlEnvelope(
                context,
                clean,
                "PROFILE_AVATAR|$av",
                SendTransportMode.LOCAL_DIRECT
            )
        }
    }

    fun setMyBio(context: Context, rawBio: String) {
        val clean = rawBio.trim().take(120)
        HardwareKeystore.setMyBio(context, clean)
        _myBio.value = clean
        ((v6CapablePeers + HardwareKeystore.getSavedPeerIds(context)) - HardwareKeystore.getBlockedPeers(context)).distinct().forEach { tid ->
            sendControlEnvelope(
                context,
                tid,
                "PROFILE_BIO|$clean",
                SendTransportMode.LOCAL_DIRECT
            )
        }
    }

    fun setMyAvatarB64(context: Context, b64: String) {
        val clean = b64.trim().take(32_000)
        HardwareKeystore.setMyAvatarB64(context, clean)
        _myAvatarB64.value = clean
        ((v6CapablePeers + HardwareKeystore.getSavedPeerIds(context)) - HardwareKeystore.getBlockedPeers(context)).distinct().forEach { tid ->
            sendControlEnvelope(
                context,
                tid,
                "PROFILE_AVATAR|$clean",
                SendTransportMode.LOCAL_DIRECT
            )
        }
    }

    private val sentReadUids = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
    private val lastPresenceSentMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val msgUidToHopUid = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun recordPeerSeen(peerId: String) {
        val clean = peerId.trim().uppercase()
        if (!clean.startsWith("DC-")) return
        val now = System.currentTimeMillis()
        mainHandler.post {
            val map = _peerLastSeenMs.value.toMutableMap()
            map[clean] = now
            _peerLastSeenMs.value = map
        }
    }

    fun formatLastSeen(lastSeenMs: Long?): String? {
        if (lastSeenMs == null || lastSeenMs <= 0L) return null
        val diff = System.currentTimeMillis() - lastSeenMs
        if (diff < 90_000L) return com.desertcomm.ui.SadaStrings.tr("متصل الآن", "Online")
        val tStr = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(lastSeenMs))
        return if (diff < 86_400_000L) {
            com.desertcomm.ui.SadaStrings.tr("آخر ظهور $tStr", "Last seen $tStr")
        } else {
            val dStr =
                SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(lastSeenMs))
            com.desertcomm.ui.SadaStrings.tr("آخر ظهور $dStr", "Last seen $dStr")
        }
    }

    private val v6ProbeSentMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun probeV6Capability(context: Context, chatId: String) {
        val clean = chatId.trim().uppercase()
        if (!clean.startsWith("DC-")) return
        val now = System.currentTimeMillis()
        val prev = v6ProbeSentMs[clean] ?: 0L
        if (now - prev < 120_000L) return
        v6ProbeSentMs[clean] = now
        // ACK|v6_CAP is silently ignored by v5.2.8 (no message shown), while v6 peers recognize it!
        sendControlEnvelope(context, clean, "ACK|v6_CAP", SendTransportMode.LOCAL_DIRECT)
    }

    fun sendPresenceHeartbeat(context: Context, chatId: String) {
        val clean = chatId.trim().uppercase()
        if (!clean.startsWith("DC-")) return
        probeV6Capability(context, clean)
        if (!v6CapablePeers.contains(clean)) return
        if (!HardwareKeystore.isPresenceEnabled(context)) return
        val now = System.currentTimeMillis()
        val prev = lastPresenceSentMs[clean] ?: 0L
        if (now - prev < 45_000L) return
        lastPresenceSentMs[clean] = now
        sendControlEnvelope(context, clean, "PRESENCE|v6", SendTransportMode.LOCAL_DIRECT)
    }

    fun markMediaOpened(context: Context, chatId: String, msgUid: String) {
        val clean = chatId.trim().uppercase()
        if (!clean.startsWith("DC-")) return
        if (!v6CapablePeers.contains(clean)) return
        if (!HardwareKeystore.isReadReceiptsEnabled(context)) return
        val key = "$clean|$msgUid"
        if (!sentReadUids.add(key)) return
        sendControlEnvelope(context, clean, "READ|$msgUid", SendTransportMode.LOCAL_DIRECT)
    }

    private fun applyReadReceipts(chatId: String, uids: List<String>) {
        val targetSet = uids.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        if (targetSet.isEmpty()) return
        mainHandler.post {
            val map = _conversations.value.toMutableMap()
            var changed = false
            val list = map[chatId]?.map { m ->
                if (m.isMe && m.uid in targetSet && m.statusBadge != "✓✓R") {
                    changed = true
                    m.copy(statusBadge = "✓✓R")
                } else m
            } ?: return@post
            if (changed) {
                map[chatId] = list
                _conversations.value = map
                appCtxRef?.let { persistHistoryToDisk(it, map) }
            }
        }
    }

    fun getShareableContactCode(): String {
        val pub = myStaticPub ?: return _myId.value
        val ed = myStaticEdPub
        val keyPart = if (ed != null) Base64.encodeToString(
            pub,
            Base64.NO_WRAP
        ) + "." + Base64.encodeToString(ed, Base64.NO_WRAP) else Base64.encodeToString(
            pub,
            Base64.NO_WRAP
        )
        return _myId.value + ":" + keyPart
    }

    fun getShareableCodeForPeer(context: Context, peerId: String): String? {
        val clean = peerId.trim().uppercase()
        if (clean == _myId.value.uppercase()) return getShareableContactCode()
        val xPub = HardwareKeystore.getPeerPublicKey(context, clean) ?: return null
        val edPub = HardwareKeystore.getPeerEdKey(context, clean) ?: return null
        return "$clean:${Base64.encodeToString(xPub, Base64.NO_WRAP)}.${
            Base64.encodeToString(
                edPub,
                Base64.NO_WRAP
            )
        }"
    }

    private val pendingMessages = mutableMapOf<Int, MutableList<ByteArray>>()
    private val completedMsgIds = LinkedHashSet<Int>()
    private fun padEnvelopePayload(s: String): String = EnvelopeCodec.padEnvelopePayload(s)
    private fun unpadEnvelopePayload(s: String): String = EnvelopeCodec.unpadEnvelopePayload(s)

    private val pqActiveTags = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val pqOfferedPeers = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val pqSuspendedPeers = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val pendingGroupWelcomes =
        java.util.concurrent.ConcurrentHashMap<String, MutableList<String>>()
    private val pendingStrictPqMsgs =
        java.util.concurrent.ConcurrentHashMap<String, MutableList<Pair<String, SendTransportMode>>>()

    private fun flushPendingAfterPqReady(appContext: Context, peerId: String) {
        val norm = peerId.trim().uppercase()
        pqSuspendedPeers.remove(norm)
        refreshOnlineSubscriptions(appContext)
        pendingGroupWelcomes.remove(norm)?.forEach { wp ->
            sendControlEnvelope(
                appContext,
                norm,
                wp,
                SendTransportMode.LOCAL_DIRECT
            )
        }
        pendingStrictPqMsgs.remove(norm)?.forEach { (pt, sm) ->
            cryptoExecutor.execute {
                sendMessage(
                    appContext,
                    norm,
                    pt,
                    sm,
                    skipLocalAppend = true
                )
            }
        }
    }

    fun isStrictPqMode(context: Context): Boolean =
        context.getSharedPreferences("desertcomm_secure_prefs", Context.MODE_PRIVATE)
            .getBoolean("strict_pq_mode", false)

    fun setStrictPqMode(context: Context, enabled: Boolean) {
        context.getSharedPreferences("desertcomm_secure_prefs", Context.MODE_PRIVATE).edit()
            .putBoolean("strict_pq_mode", enabled).apply()
    }


    private val deliveredDtnMap = HashMap<String, Long>()
    private var dedupLoaded = false
    @Volatile
    private var dedupDirty = false
    @Volatile
    private var dedupFlushScheduled = false
    fun flushDedupNow(ctx: Context) {
        synchronized(deliveredDtnMap) {
            dedupFlushScheduled = false
            if (!dedupDirty) return
            dedupDirty = false
            val file = java.io.File(ctx.filesDir, "farlo_dedup_24h.txt")
            runCatching {
                val sb = StringBuilder()
                deliveredDtnMap.forEach { (k, v) ->
                    sb.append(k).append('|').append(v).append('\n')
                }
                val enc = HardwareKeystore.encryptKeystoreAad(
                    sb.toString().toByteArray(Charsets.UTF_8),
                    "farlo_dedup_24h_v6"
                ) ?: return@runCatching
                val tmp = java.io.File(ctx.filesDir, "farlo_dedup_24h.txt.tmp")
                tmp.writeText(enc, Charsets.UTF_8)
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, true)
                    tmp.delete()
                }
            }
        }
    }

    @Volatile
    private var dedupHmacKey: ByteArray? = null
    private fun computeDedupTag(uid: String): String {
        val k = dedupHmacKey ?: run {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            md.update("FARLO-DEDUP-KEY-v6|".toByteArray(Charsets.UTF_8))
            md.update(_myId.value.toByteArray(Charsets.UTF_8))
            myStaticPriv?.let { md.update(it) }
            md.digest().also { dedupHmacKey = it }
        }
        val mac = javax.crypto.Mac.getInstance("HmacSHA256"); mac.init(
            javax.crypto.spec.SecretKeySpec(
                k,
                "HmacSHA256"
            )
        )
        return mac.doFinal(uid.toByteArray(Charsets.UTF_8)).take(16)
            .joinToString("") { "%02x".format(it) }
    }

    private fun markDeliveredOnce(ctx: Context, uid: String): Boolean {
        synchronized(deliveredDtnMap) {
            val now = System.currentTimeMillis();
            val cutoff = now - 90_000_000L
            val file = java.io.File(ctx.filesDir, "farlo_dedup_24h.txt")
            if (!dedupLoaded) {
                if (file.exists()) runCatching {
                    val rawTxt = file.readText(Charsets.UTF_8)
                    val plain = if (rawTxt.startsWith("enc:")) HardwareKeystore.decryptKeystoreAad(
                        rawTxt,
                        "farlo_dedup_24h_v6"
                    )?.toString(Charsets.UTF_8).orEmpty() else rawTxt
                    plain.lineSequence().forEach { l ->
                        val i = l.lastIndexOf('|')
                        if (i > 0) {
                            val t = l.substring(i + 1).toLongOrNull() ?: 0L
                            if (t >= cutoff) deliveredDtnMap[l.substring(0, i)] = t
                        }
                    }
                }
                dedupLoaded = true
            }
            deliveredDtnMap.entries.removeIf { it.value < cutoff }
            val keyH = computeDedupTag(uid)
            if (deliveredDtnMap.containsKey(keyH)) return false
            deliveredDtnMap[keyH] = now
            dedupDirty = true
            if (!dedupFlushScheduled) {
                dedupFlushScheduled = true
                val appC = ctx.applicationContext
                mainHandler.postDelayed({ diskExecutor.execute { flushDedupNow(appC) } }, 2_000L)
            }
            return true
        }
    }

    private val relayedDtnIds = LinkedHashMap<String, Long>(256, 0.75f, true)
    private fun markRelayedDtn(uid: String): Boolean = synchronized(relayedDtnIds) {
        val now = System.currentTimeMillis()
        val prev = relayedDtnIds[uid]
        if (prev != null && now - prev < 21_600_000L) false else {
            if (relayedDtnIds.size >= 2000) {
                val it = relayedDtnIds.entries.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
            relayedDtnIds[uid] = now
            true
        }
    }

    private val sentToPeerBundles = mutableMapOf<String, MutableMap<String, Long>>()
    private const val MAX_MESH_HOPS = 6

    private fun blindDestTag(id: String): String = EnvelopeCodec.blindDestTag(id)

    private fun grpDayTag(ctx: Context, gid: String, dayOffset: Long = 0L): String {
        val gk = HardwareKeystore.getGroupKey(ctx, gid) ?: return blindDestTag(gid)
        val day = (System.currentTimeMillis() / 86_400_000L) + dayOffset
        val md = MessageDigest.getInstance("SHA-256")
        md.update("GRP-DAY|${gid.trim().uppercase()}|$day|".toByteArray(Charsets.UTF_8))
        md.update(gk)
        return md.digest().take(8).joinToString("") { "%02X".format(it) }
    }

    private fun pairDayTag(ctx: Context, peerId: String, dayOffset: Long = 0L): String {
        val priv = myStaticPriv ?: return blindDestTag(peerId)
        val peerPub = HardwareKeystore.getPeerPublicKey(ctx, peerId) ?: return blindDestTag(peerId)
        val day = (System.currentTimeMillis() / 86_400_000L) + dayOffset
        return NativeBridgeV3.derivePairDayTag(priv, peerPub, day) ?: blindDestTag(peerId)
    }

    private fun allKnownPairPeers(ctx: Context): Set<String> {
        val s = LinkedHashSet<String>(_savedPeers.value)
        _groups.value.keys.forEach { gid ->
            GroupAdminManager.loadRoster(
                ctx,
                gid
            )?.members?.forEach { m ->
                if (!m.id.equals(
                        _myId.value,
                        ignoreCase = true
                    )
                ) s.add(m.id.uppercase())
            }
        }
        return s
    }

    private fun isMyPairDayTag(ctx: Context, destTag: String): Boolean =
        allKnownPairPeers(ctx).any { p ->
            pairDayTag(ctx, p, 0L) == destTag || pairDayTag(
                ctx,
                p,
                -1L
            ) == destTag || pairDayTag(ctx, p, 1L) == destTag
        }

    private fun initDeterministicGroupState(ctx: Context, gid: String, epoch: Int): ByteArray? {
        val st = NativeBridgeV3.grpInitSenderState(epoch) ?: return null
        val gk = HardwareKeystore.getGroupKey(ctx, gid);
        val ed = myStaticEdPub
        if (st.size >= 16 && gk != null && ed != null) {
            NativeBridgeV3.grpDeriveSenderTag(gk, epoch, ed)
                ?.let { d -> if (d.size == 8) System.arraycopy(d, 0, st, 8, 8) }
        }
        return st
    }

    private fun nowTime(): String = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())

    fun startEngine(appContext: Context) {
        if (engineStarted) return
        engineStarted = true

        appCtxRef = appContext.applicationContext
        createMessageNotificationChannel(appContext)
        EncryptedMediaTransfer.wipeVolatileMediaCache(appContext, includeShare = true)
        loadHistoryFromDisk(appContext)
        _savedPeers.value = HardwareKeystore.getSavedPeerIds(appContext)
        _nicknames.value = HardwareKeystore.getAllNicknames(appContext)
        _blockedPeers.value = HardwareKeystore.getBlockedPeers(appContext)
        _groups.value = HardwareKeystore.getAllGroups(appContext)

        val (sPriv, sPub) = HardwareKeystore.getOrCreateStaticKeypair(appContext) {
            val pair = NativeBridgeV3.generateStaticKeypair() ?: error("Static keygen failed")
            pair[0] to pair[1]
        }
        myStaticPriv = sPriv
        myStaticPub = sPub
        val edPub = NativeBridgeV3.deriveEdPublicKey(sPriv) ?: error("Ed25519 keygen failed")
        myStaticEdPub = edPub
        appContext.getSharedPreferences("desertcomm_secure_prefs", Context.MODE_PRIVATE).edit()
            .putString("static_ed_pub_b64", Base64.encodeToString(edPub, Base64.NO_WRAP)).commit()
        val permanent = HardwareKeystore.deriveIdV5(edPub, sPub) ?: error("ID v5 derivation failed")
        _myId.value = permanent
        _myDisplayName.value = HardwareKeystore.getMyDisplayName(appContext)
        _peerProfileNames.value = HardwareKeystore.getAllPeerProfileNames(appContext)
        _hiddenChats.value = HardwareKeystore.getHiddenChats(appContext)
        diskExecutor.execute {
            val legacyMediaDir = java.io.File(appContext.filesDir, "farlo_media")
            if (legacyMediaDir.exists()) legacyMediaDir.deleteRecursively()
        }

        cryptoExecutor.execute {
            runCatching {
                HardwareKeystore.migrateLegacyStorageToAad(appContext)
                val dtnKey = HardwareKeystore.getOrCreateDtnStorageKey(appContext)
                NativeBridgeV3.initDtnStore(dtnKey)
                HardwareKeystore.loadAllPqSessionStates(appContext).forEach { (tag, st) ->
                    if (NativeBridgeV3.pqImportSession(
                            tag,
                            st
                        )
                    ) pqActiveTags.add(tag)
                }
            }.onSuccess {
                _keystoreReady.value = true
            }.onFailure { e ->
                Log.e("DesertRepo", "Keystore/DTN init error: ${e.message}")
            }
        }

        BleManager.init(appContext)
        BleManager.onDisconnected =
            { sessionKey = null; bleTxKey = null; bleRxKey = null; lastVerifiedBlePeerId = null }

        WifiDirectManager.onFrameReceived = { frame ->
            cryptoExecutor.execute {
                handleIncoming(appContext, String(frame, Charsets.UTF_8))
            }
        }
        WifiDirectManager.onConnectedReady = {
            // F-05: Do not auto-flush unauthenticated DTN queue over raw Wi-Fi Direct; only explicit E2EE messages are sent
            BleManager.setStatus(
                com.desertcomm.ui.SadaStrings.tr(
                    "Wi-Fi Direct جاهز (تشفير طرفي نشط)",
                    "Wi-Fi Direct ready (E2EE active)"
                )
            )
        }
        if (!HardwareKeystore.isTorProxyEnabled(appContext)) WifiDirectManager.start(appContext)
        WispLanMesh.onPacketReceived = { pkt ->
            if (!HardwareKeystore.isTorProxyEnabled(appContext)) {
                cryptoExecutor.execute { handleIncoming(appContext, pkt, fromLan = true) }
            }
        }
        if (!HardwareKeystore.isTorProxyEnabled(appContext)) WispLanMesh.start(appContext) else WispLanMesh.stop()
        _onlineEnabled.value = HardwareKeystore.isOnlineRelayEnabled(appContext)
        OnlineBlindRelay.onRelayConnected = {
            mainHandler.postDelayed(
                { cryptoExecutor.execute { flushDtnOverOnline(appContext) } },
                1_500L
            )
        }
        OnlineBlindRelay.onEnvelopeReceived = { env ->
            cryptoExecutor.execute { handleIncoming(appContext, env, fromOnline = true) }
        }
        if (HardwareKeystore.isTorProxyEnabled(appContext)) {
            OnlineBlindRelay.setTorRequired(true)
            com.desertcomm.p2p.EmbeddedTorManager.start(appContext) { p ->
                OnlineBlindRelay.setTorEnabled(true, p)
                refreshOnlineSubscriptions(appContext)
            }
        } else {
            OnlineBlindRelay.setTorEnabled(false)
            refreshOnlineSubscriptions(appContext)
        }
        BleManager.onAirBurstReceived = { pkt ->
            cryptoExecutor.execute { handleIncoming(appContext, pkt) }
        }

        BleManager.onReadyForHandshake = { isServer ->
            if (!isServer) {
                cryptoExecutor.execute {
                    BleManager.setStatus("1/4: توليد وإرسال مفتاح العميل...")
                    NativeBridge.safeGenerateSessionKey()
                        .onSuccess { pubKey ->
                            myBleEphPub = pubKey
                            signBleHandshake(pubKey, null)?.let { BleManager.sendHandshake(it) }
                                ?: BleManager.setStatus("فشل توقيع مصافحة البلوتوث")
                        }
                        .onFailure { err -> BleManager.setStatus("فشل توليد المفتاح: ${err.message}") }
                }
            }
        }

        BleManager.onHandshakeReceived = hs@{ rawHandshake ->
            val peerPubKey = verifyBleHandshake(
                appContext,
                rawHandshake,
                if (BleManager.isServer) null else myBleEphPub
            ) ?: run {
                BleManager.setStatus("⚠️ تم رفض مصافحة بلوتوث غير موقّعة")
                BleManager.recordHandshakeFailure(BleManager.getActiveRemoteMac())
                BleManager.disconnectActivePeer()
                return@hs
            }
            val peerId = lastVerifiedBlePeerId.orEmpty().uppercase()
            val myIdUp = _myId.value.uppercase()
            if (BleManager.isServer) {
                BleManager.setStatus("2/4: استلم الخادم المفتاح، جاري الرد...")
                val serverPub = NativeBridge.safeGenerateSessionKey().getOrElse { err ->
                    BleManager.setStatus("فشل مفتاح الخادم: ${err.message}"); BleManager.disconnectActivePeer(); return@hs
                }
                val shared =
                    NativeBridge.safeComputeSharedKeyFor(serverPub, peerPubKey).getOrElse { err ->
                        BleManager.setStatus("فشل المفتاح المشترك: ${err.message}"); BleManager.disconnectActivePeer(); return@hs
                    }
                val tr =
                    peerPubKey + serverPub + peerId.toByteArray(Charsets.UTF_8) + myIdUp.toByteArray(
                        Charsets.UTF_8
                    )
                signBleHandshake(serverPub, peerPubKey)?.let { BleManager.sendHandshake(it) }
                    ?: run {
                        BleManager.disconnectActivePeer()
                        return@hs
                    }
                synchronized(pendingMessages) { pendingMessages.clear() }
                bleTxKey = deriveBleDirKey(shared, "BLE-S2C", tr); bleRxKey =
                    deriveBleDirKey(shared, "BLE-C2S", tr); sessionKey = bleTxKey
                BleManager.markSecureConnected()
                cryptoExecutor.execute {
                    Thread.sleep(250)
                    if (lastVerifiedBlePeerId?.let { vid ->
                            _savedPeers.value.any {
                                it.equals(
                                    vid,
                                    ignoreCase = true
                                )
                            }
                        } == true) {
                        bleTxKey?.let { flushDtnOverBle(appContext, it) }
                    }
                }
            } else {
                BleManager.setStatus("3/4: استلم العميل الرد، جاري حساب المفتاح...")
                val myEph = myBleEphPub ?: run { BleManager.disconnectActivePeer(); return@hs }
                val shared =
                    NativeBridge.safeComputeSharedKeyFor(myEph, peerPubKey).getOrElse { err ->
                        BleManager.setStatus("فشل إتمام المصافحة: ${err.message}"); BleManager.disconnectActivePeer(); return@hs
                    }
                val tr =
                    myEph + peerPubKey + myIdUp.toByteArray(Charsets.UTF_8) + peerId.toByteArray(
                        Charsets.UTF_8
                    )
                synchronized(pendingMessages) { pendingMessages.clear() }
                bleTxKey = deriveBleDirKey(shared, "BLE-C2S", tr); bleRxKey =
                    deriveBleDirKey(shared, "BLE-S2C", tr); sessionKey = bleTxKey
                BleManager.markSecureConnected()
                cryptoExecutor.execute {
                    Thread.sleep(250)
                    if (lastVerifiedBlePeerId?.let { vid ->
                            _savedPeers.value.any {
                                it.equals(
                                    vid,
                                    ignoreCase = true
                                )
                            }
                        } == true) {
                        bleTxKey?.let { flushDtnOverBle(appContext, it) }
                    }
                }
            }
        }

        BleManager.onDataReceived = { data ->
            val currentKey = bleRxKey
            if (BleManager.isHandshakeCompleted && currentKey != null && data.size > 4) {
                cryptoExecutor.execute {
                    val msgId = ByteBuffer.wrap(data, 0, 4).int
                    val shard = data.copyOfRange(4, data.size)
                    if (shard.size < 4) return@execute
                    val totalShards = ByteBuffer.wrap(shard, 0, 2).short.toInt() and 0xFFFF
                    val shardIdx = ByteBuffer.wrap(shard, 2, 2).short.toInt() and 0xFFFF
                    if (totalShards !in 1..512 || shardIdx !in 0 until totalShards || shard.size > 65_536) return@execute
                    var readyBleText: String? = null
                    synchronized(pendingMessages) {
                        if (completedMsgIds.contains(msgId)) return@execute
                        if (!pendingMessages.containsKey(msgId) && pendingMessages.size >= 32) {
                            pendingMessages.keys.firstOrNull()?.let { pendingMessages.remove(it) }
                        }
                        val totalBufferedBytes =
                            pendingMessages.values.sumOf { lst -> lst.sumOf { it.size } }
                        if (totalBufferedBytes + shard.size > 2_097_152) return@execute
                        val list = pendingMessages.getOrPut(msgId) { mutableListOf() }
                        if (list.isNotEmpty()) {
                            val expectedTotal =
                                ByteBuffer.wrap(list[0], 0, 2).short.toInt() and 0xFFFF
                            if (expectedTotal != totalShards) return@execute
                        }
                        val msgBytes = list.sumOf { it.size }
                        if (msgBytes + shard.size > 524_288) return@execute
                        if (list.none {
                                it.size >= 4 && ((ByteBuffer.wrap(
                                    it,
                                    2,
                                    2
                                ).short.toInt() and 0xFFFF) == shardIdx)
                            }) {
                            list.add(shard)
                        }
                        if (list.size >= totalShards) {
                            val ordered =
                                list.sortedBy { ByteBuffer.wrap(it, 2, 2).short.toInt() and 0xFFFF }
                            val attempt = NativeBridge.safeOpen(currentKey, ordered)
                            pendingMessages.remove(msgId)
                            if (attempt.isSuccess) {
                                val rawText = String(attempt.getOrThrow(), Charsets.UTF_8)
                                completedMsgIds.add(msgId)
                                if (completedMsgIds.size > 200) completedMsgIds.remove(
                                    completedMsgIds.first()
                                )
                                readyBleText = rawText
                            } else {
                                BleManager.setStatus("تعذر فك تشفير الرسالة")
                            }
                        }
                    }
                    readyBleText?.let { handleIncoming(appContext, it) }
                }
            }
        }

        if (!HardwareKeystore.isTorProxyEnabled(appContext)) BleManager.startDiscoveryAndServer(
            appContext,
            permanent
        )
        dtnScheduler.scheduleWithFixedDelay({
            runCatching {
                if (_dtnQueuedCount.value <= 0) return@runCatching
                if (BleManager.bleState.value == BleState.IDLE || BleManager.bleState.value == BleState.ERROR) { if (!HardwareKeystore.isTorProxyEnabled(appContext)) BleManager.startDiscoveryAndServer(appContext, _myId.value); return@runCatching }
                if (BleManager.bleState.value == BleState.CONNECTED_SECURE) { val activeKey = bleTxKey; if (activeKey != null && lastVerifiedBlePeerId?.let { vid -> _savedPeers.value.any { it.equals(vid, ignoreCase = true) } } == true) { flushDtnOverBle(appContext, activeKey) }; return@runCatching }
                if (BleManager.bleState.value != BleState.ADVERTISING_AND_SCANNING) return@runCatching
                if (WifiDirectManager.isConnected.value) return@runCatching

                val bundles =
                    NativeBridgeV3.dtnListRelayBundles(System.currentTimeMillis()) ?: emptyArray()
                if (bundles.isEmpty()) {
                    _dtnQueuedCount.value = 0
                    return@runCatching
                }

                val peersList = BleManager.peers.value
                if (peersList.isEmpty()) return@runCatching

                // 1) إذا كان المستقبل نفسه قريباً -> نتصل به مباشرة بدون أي وسيط
                val directTarget = peersList.firstOrNull { peer ->
                    val peerTag = blindDestTag(peer.id)
                    bundles.any { b ->
                        val p = String(b, Charsets.UTF_8).split("|", limit = 5)
                        val uid = p.getOrNull(1) ?: return@any false
                        val destTag = p.getOrNull(2) ?: ""
                        destTag == peerTag && ((System.currentTimeMillis() - (sentToPeerBundles[peer.id]?.get(
                            uid
                        ) ?: 0L)) >= 60_000L)
                    }
                }
                if (directTarget != null) {
                    BleManager.connectToDevice(appContext, directTarget.device)
                    return@runCatching
                }

                // 2) المستقبل بعيد -> نختار وسيطاً قريباً لم يستلم هذه الحزم بعد للتمرير الأعمى الصامت
                val relayCandidate = peersList.firstOrNull { peer ->
                    bundles.any { b ->
                        val uid = String(b, Charsets.UTF_8).split("|", limit = 3).getOrNull(1)
                            ?: return@any false
                        ((System.currentTimeMillis() - (sentToPeerBundles[peer.id]?.get(uid)
                            ?: 0L)) >= 60_000L)
                    }
                } ?: return@runCatching

                BleManager.connectToDevice(appContext, relayCandidate.device)
            }
        }, 15, 15, TimeUnit.SECONDS)
    }

    private fun handleIncoming(
        appContext: Context,
        rawText: String,
        fromOnline: Boolean = false,
        fromLan: Boolean = false
    ) {
        val localId = _myId.value.uppercase()
        if (rawText.startsWith("DTN|")) {
            val parts = rawText.split("|", limit = 5)
            if (parts.size == 5) {
                val bundleUid = parts[1]
                if (rawText.length > 262_144) return
                if (bundleUid.length !in 6..64 || !bundleUid.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' }) return
                val destTag = parts[2]
                if (destTag != "*" && (destTag.length !in 12..64 || !destTag.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' })) return
                val hops =
                    parts[3].toIntOrNull() ?: return; if (hops < 0 || hops > MAX_MESH_HOPS) return
                val rawBody = parts[4]
                val myTag = blindDestTag(localId)

                val matchedGroupId = _groups.value.keys.firstOrNull {
                    grpDayTag(
                        appContext,
                        it,
                        0L
                    ) == destTag || grpDayTag(appContext, it, -1L) == destTag || grpDayTag(
                        appContext,
                        it,
                        1L
                    ) == destTag || blindDestTag(it) == destTag
                }
                if (matchedGroupId != null && rawBody.startsWith("GRP2:")) {
                    var grpDecOk = false
                    if (true) {
                        val gKey = HardwareKeystore.getGroupKey(appContext, matchedGroupId)
                        if (gKey != null) {
                            val epNow = HardwareKeystore.getGroupEpoch(appContext, matchedGroupId)
                            val pktRaw = runCatching {
                                Base64.decode(
                                    rawBody.removePrefix("GRP2:"),
                                    Base64.NO_WRAP
                                )
                            }.getOrNull()
                            val peekStag = if (pktRaw != null) NativeBridgeV3.grpPeekSenderTag(
                                matchedGroupId,
                                gKey,
                                pktRaw
                            ) else null
                            val peekStagHex = peekStag?.joinToString("") { "%02x".format(it) }
                            val selfSt = HardwareKeystore.loadGroupChainState(
                                appContext,
                                matchedGroupId,
                                epNow,
                                "SELF"
                            )
                            val selfStagHex =
                                if (selfSt != null && selfSt.size >= 16) selfSt.copyOfRange(8, 16)
                                    .joinToString("") { "%02x".format(it) } else null
                            if (peekStagHex != null && peekStagHex == selfStagHex) return
                            var grpVSender = "";
                            var grpVBody = "";
                            var grpVUid = "";
                            var grpDecNull = false
                            synchronized(groupLock(matchedGroupId)) {
                                val decTriple = runCatching {
                                    decryptGroupMessageTentative(
                                        appContext,
                                        matchedGroupId,
                                        gKey,
                                        rawBody.removePrefix("GRP2:")
                                    )
                                }.getOrNull()
                                val dec = decTriple?.first
                                if (dec != null) {
                                    grpDecOk = true
                                    if (dec.startsWith("MSG2|v5|")) {
                                        val mp = dec.split("|", limit = 8)
                                        if (mp.size == 8) {
                                            val sId = mp[2].uppercase()
                                            val tsMs = mp[5].toLongOrNull()
                                            val nowMs = System.currentTimeMillis()
                                            val sUid = mp[4].trim()
                                            if (mp[3].uppercase() == matchedGroupId.uppercase() && tsMs != null && tsMs >= nowMs - 86_400_000L && tsMs <= nowMs + 600_000L && UUID_STRICT_REGEX.matches(
                                                    sUid
                                                ) && sId != localId && !_blockedPeers.value.contains(
                                                    sId
                                                )
                                            ) {
                                                val gp = mp[6].split(".", limit = 2)
                                                val bTxt = mp[7]
                                                val gCanonStr =
                                                    "MSG2|v5|$sId|${mp[3]}|${mp[4]}|${mp[5]}|${gp[0]}|$bTxt"
                                                val grpEp = HardwareKeystore.getGroupEpoch(
                                                    appContext,
                                                    matchedGroupId
                                                )
                                                val stagHexCheck = decTriple.second
                                                val stagOwner = GroupAdminManager.getSenderTagOwner(
                                                    appContext,
                                                    matchedGroupId,
                                                    grpEp,
                                                    stagHexCheck
                                                )
                                                if (verifyAndPinSenderKeys(
                                                        appContext,
                                                        sId,
                                                        gp[0],
                                                        gp.getOrNull(1),
                                                        gCanonStr.toByteArray(Charsets.UTF_8)
                                                    ) && GroupAdminManager.isVerifiedMember(
                                                        appContext,
                                                        matchedGroupId,
                                                        grpEp,
                                                        sId
                                                    ) && stagOwner != null && stagOwner.equals(
                                                        sId,
                                                        ignoreCase = true
                                                    ) && HardwareKeystore.saveGroupChainState(
                                                        appContext,
                                                        matchedGroupId,
                                                        grpEp,
                                                        stagHexCheck,
                                                        decTriple.third
                                                    ) && markDeliveredOnce(appContext, "$sId:$sUid")
                                                ) {
                                                    grpVSender = sId; grpVBody = bTxt; grpVUid =
                                                        sUid
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    grpDecNull = true
                                }
                            }
                            if (grpDecNull && peekStagHex != null) {
                                val hasKnownChain = HardwareKeystore.loadGroupChainState(
                                    appContext,
                                    matchedGroupId,
                                    epNow,
                                    peekStagHex
                                ) != null
                                if (!hasKnownChain) {
                                    val taggedEnv = "$peekStagHex|$rawText"
                                    synchronized(pendingGroupBundles) {
                                        if (pendingGroupBundles.none { it.first == matchedGroupId && it.second == epNow && it.third == taggedEnv }) {
                                            if (pendingGroupBundles.size >= 32) pendingGroupBundles.removeAt(
                                                0
                                            )
                                            pendingGroupBundles.add(
                                                Triple(
                                                    matchedGroupId,
                                                    epNow,
                                                    taggedEnv
                                                )
                                            )
                                        }
                                    }
                                    val cdKey = "$matchedGroupId|$epNow|$peekStagHex"
                                    val nowReq = System.currentTimeMillis()
                                    val lastGrpReq = grpSkGroupRateMs[matchedGroupId] ?: 0L
                                    if (nowReq - lastGrpReq >= 15_000L) {
                                        if (grpSkReqCooldownMs.size >= 64) {
                                            grpSkReqCooldownMs.entries.removeIf { nowReq - it.value.first > 600_000L }
                                            if (grpSkReqCooldownMs.size >= 64) grpSkReqCooldownMs.keys.firstOrNull()
                                                ?.let { grpSkReqCooldownMs.remove(it) }
                                        }
                                        val prevCd = grpSkReqCooldownMs[cdKey]
                                        val waitMs = prevCd?.second ?: 30_000L
                                        if (prevCd == null || nowReq - prevCd.first >= waitMs) {
                                            grpSkGroupRateMs[matchedGroupId] = nowReq
                                            grpSkReqCooldownMs[cdKey] =
                                                nowReq to (waitMs * 2L).coerceAtMost(300_000L)
                                            GroupAdminManager.loadRoster(
                                                appContext,
                                                matchedGroupId
                                            )?.members?.forEach { m ->
                                                if (!m.id.equals(_myId.value, ignoreCase = true)) {
                                                    sendControlEnvelope(
                                                        appContext,
                                                        m.id,
                                                        "GRP_SK_REQ|$matchedGroupId|$epNow",
                                                        SendTransportMode.LOCAL_DIRECT
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (grpVSender.isNotEmpty()) {
                                if (true) {
                                    if (true) {
                                        val sender = grpVSender;
                                        val body = grpVBody;
                                        val signedMsgUid = grpVUid;
                                        val isTrustedSender = true
                                        if (body.startsWith("PROFILE_NAME|")) {
                                            if (!isTrustedSender) return;
                                            val pname =
                                                body.removePrefix("PROFILE_NAME|").trim().take(40)
                                            if (pname.isNotEmpty()) {
                                                HardwareKeystore.setPeerProfileName(
                                                    appContext,
                                                    sender,
                                                    pname
                                                )
                                                _peerProfileNames.value =
                                                    HardwareKeystore.getAllPeerProfileNames(
                                                        appContext
                                                    )
                                            }
                                            return
                                        }
                                        if (body.startsWith("PROFILE_BIO|")) {
                                            if (!isTrustedSender) return;
                                            val pbio =
                                                body.removePrefix("PROFILE_BIO|").trim().take(120)
                                            HardwareKeystore.setPeerBio(appContext, sender, pbio)
                                            _peerBios.value =
                                                HardwareKeystore.getAllPeerBios(appContext)
                                            return
                                        }
                                        if (body.startsWith("PROFILE_AVATAR|")) {
                                            if (!isTrustedSender) return;
                                            val pav = body.removePrefix("PROFILE_AVATAR|").trim()
                                            val avBmpCheck =
                                                if (pav.length in 32..32_000) ImageHelper.decodeBase64ToBitmap(
                                                    pav
                                                ) else null
                                            if (avBmpCheck != null && avBmpCheck.width in 16..512 && avBmpCheck.height in 16..512) {
                                                HardwareKeystore.setPeerAvatarB64(
                                                    appContext,
                                                    sender,
                                                    pav
                                                )
                                                _peerAvatars.value =
                                                    HardwareKeystore.getAllPeerAvatars(appContext)
                                            }
                                            return
                                        }
                                        val isGroupAdminSender = GroupAdminManager.isAdmin(
                                            appContext,
                                            matchedGroupId,
                                            sender
                                        )
                                        val isAllowedWhileLocked =
                                            body.startsWith("GRP_LEAVE|") || body.startsWith("PROFILE_")
                                        if (isGroupLocked(
                                                appContext,
                                                matchedGroupId
                                            ) && !isGroupAdminSender && !isAllowedWhileLocked
                                        ) return
                                        if (body.startsWith("GRP_NAME|")) {
                                            if (GroupAdminManager.isAdmin(
                                                    appContext,
                                                    matchedGroupId,
                                                    sender
                                                )
                                            ) {
                                                val newGn =
                                                    body.removePrefix("GRP_NAME|").trim().take(48)
                                                if (newGn.isNotEmpty()) {
                                                    HardwareKeystore.getGroupKey(
                                                        appContext,
                                                        matchedGroupId
                                                    )?.let { gk ->
                                                        _groups.value = HardwareKeystore.saveGroup(
                                                            appContext,
                                                            matchedGroupId,
                                                            newGn,
                                                            gk
                                                        )
                                                    }
                                                    _nicknames.value =
                                                        HardwareKeystore.setPeerNickname(
                                                            appContext,
                                                            matchedGroupId,
                                                            newGn
                                                        )
                                                    appendMessage(
                                                        matchedGroupId,
                                                        ChatMessage(
                                                            "✏️ " + com.desertcomm.ui.SadaStrings.tr(
                                                                "قام المشرف بتغيير اسم المجموعة إلى «$newGn»",
                                                                "Admin renamed the group to \"$newGn\""
                                                            ),
                                                            isMe = false,
                                                            timeText = nowTime(),
                                                            uid = signedMsgUid
                                                        )
                                                    )
                                                }
                                            }
                                            return
                                        }
                                        if (body.startsWith("GRP_LOCK|")) {
                                            if (GroupAdminManager.isAdmin(
                                                    appContext,
                                                    matchedGroupId,
                                                    sender
                                                )
                                            ) {
                                                val isL =
                                                    body.removePrefix("GRP_LOCK|").trim() == "1"
                                                applyGroupLockLocal(appContext, matchedGroupId, isL)
                                                val note =
                                                    if (isL) com.desertcomm.ui.SadaStrings.tr(
                                                        "🔒 قفل المشرف الدردشة — الإرسال للمشرفين فقط",
                                                        "🔒 Admin locked chat — admins only"
                                                    ) else com.desertcomm.ui.SadaStrings.tr(
                                                        "🔓 فتح المشرف الدردشة للجميع",
                                                        "🔓 Admin unlocked chat for everyone"
                                                    )
                                                appendMessage(
                                                    matchedGroupId,
                                                    ChatMessage(
                                                        note,
                                                        isMe = false,
                                                        timeText = nowTime(),
                                                        uid = signedMsgUid
                                                    )
                                                )
                                            }
                                            return
                                        }
                                        if (body.startsWith("GRP_ADDED|")) {
                                            if (GroupAdminManager.isAdmin(
                                                    appContext,
                                                    matchedGroupId,
                                                    sender
                                                )
                                            ) {
                                                val ap = body.removePrefix("GRP_ADDED|")
                                                    .split("|", limit = 2)
                                                val addedId = ap.getOrNull(0)?.trim().orEmpty()
                                                val addedName =
                                                    if (addedId.isNotEmpty()) resolveDisplayName(
                                                        addedId
                                                    ) else ""
                                                if (addedName.isNotBlank()) {
                                                    appendMessage(
                                                        matchedGroupId,
                                                        ChatMessage(
                                                            "➕ " + com.desertcomm.ui.SadaStrings.tr(
                                                                "تمت إضافة $addedName إلى المجموعة",
                                                                "$addedName was added to the group"
                                                            ),
                                                            isMe = false,
                                                            timeText = nowTime(),
                                                            uid = signedMsgUid
                                                        )
                                                    )
                                                }
                                            }
                                            return
                                        }
                                        if (body.startsWith("REACT|")) {
                                            val rp = body.split("|", limit = 3)
                                            if (rp.size == 3) {
                                                val updated = _reactions.value.toMutableMap()
                                                if (updated.size >= 500) updated.keys.firstOrNull()
                                                    ?.let { updated.remove(it) }
                                                updated["${
                                                    matchedGroupId.trim().uppercase()
                                                }|${rp[1].trim()}"] = rp[2].take(8)
                                                _reactions.value = updated
                                            }
                                            return
                                        }
                                        if (body.startsWith("GRP_LEAVE|")) {
                                            val leaver = resolveDisplayName(sender)
                                            matchedGroupId?.let { gidNotNull ->
                                                appendMessage(
                                                    gidNotNull,
                                                    ChatMessage(
                                                        "🚪 $leaver " + com.desertcomm.ui.SadaStrings.tr(
                                                            "غادر المجموعة",
                                                            "left the group"
                                                        ),
                                                        isMe = false,
                                                        timeText = nowTime(),
                                                        uid = signedMsgUid
                                                    )
                                                )
                                            }
                                            if (matchedGroupId != null && GroupAdminManager.isAdmin(
                                                    appContext,
                                                    matchedGroupId,
                                                    localId
                                                )
                                            ) {
                                                removeMemberFromGroup(
                                                    appContext,
                                                    matchedGroupId,
                                                    sender,
                                                    notifyRemoved = false
                                                )
                                            }
                                            return
                                        }
                                        val senderLabel = resolveDisplayName(sender)
                                        if (body.startsWith("PTT_LIVE|")) {
                                            if (!HardwareKeystore.isMuted(appContext) && isUiInForeground) {
                                                mainHandler.post {
                                                    com.desertcomm.p2p.SadaCallManager.onIncomingPttLive(
                                                        appContext,
                                                        matchedGroupId,
                                                        bundleUid,
                                                        body
                                                    )
                                                }
                                            }
                                            return
                                        }
                                        val isMediaPayload =
                                            body.startsWith("VOICE:") || body.startsWith("IMG:") || body.startsWith(
                                                "HDIMG|"
                                            ) || body.startsWith("HDVOICE|") || body.startsWith("VIDEO|") || body.startsWith(
                                                "FILE|"
                                            ) || body.startsWith("PTT:") || body.startsWith("LOC:")
                                        val displayBody =
                                            if (isMediaPayload) body else "$senderLabel:\n$body"
                                        if (_conversations.value[matchedGroupId]?.any { it.uid == signedMsgUid } == true) return
                                        appendMessage(
                                            matchedGroupId,
                                            ChatMessage(
                                                displayBody,
                                                isMe = false,
                                                timeText = nowTime(),
                                                statusBadge = if (hops > 0) "↻$hops" else "",
                                                uid = signedMsgUid,
                                                expiresAtMs = computeExpiryMs(body)
                                            )
                                        )
                                        scheduleAutoDeleteIfExpiring(
                                            matchedGroupId,
                                            signedMsgUid,
                                            body,
                                            isMe = false
                                        )
                                        sendControlEnvelope(
                                            appContext,
                                            sender,
                                            "GRP_ACK|$matchedGroupId|$signedMsgUid",
                                            SendTransportMode.LOCAL_DIRECT
                                        )
                                        val gName = _groups.value[matchedGroupId] ?: matchedGroupId
                                        BleManager.setStatus("رسالة جديدة في مجموعة $gName")
                                        if (!isUiInForeground && !HardwareKeystore.isMuted(
                                                appContext
                                            )
                                        ) {
                                            showIncomingNotification(
                                                appContext,
                                                matchedGroupId,
                                                gName,
                                                "$senderLabel: " + when {
                                                    body.startsWith("VOICE:") -> "🎤 رسالة صوتية"
                                                    body.startsWith("IMG:") -> "📷 صورة"
                                                    else -> body
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    // استمرار تمرير رسالة المجموعة لباقي الأعضاء
                    val grpRelayKey =
                        com.desertcomm.p2p.NostrCrypto.sha256Hex("RELAY|$destTag|$rawBody")
                    if (grpDecOk && !fromOnline && hops < MAX_MESH_HOPS && markRelayedDtn(
                            grpRelayKey
                        )
                    ) {
                        val nextEnvelope = "DTN|$bundleUid|$destTag|${hops + 1}|$rawBody"
                        if (!HardwareKeystore.isTorProxyEnabled(appContext)) WispLanMesh.broadcastDtnEnvelope(
                            nextEnvelope
                        )
                        if (_onlineEnabled.value) OnlineBlindRelay.publishEnvelope(
                            destTag,
                            nextEnvelope
                        )
                        NativeBridgeV3.dtnEnqueueBundle(
                            nextEnvelope.toByteArray(Charsets.UTF_8),
                            System.currentTimeMillis(),
                            86_400_000L
                        )
                        val all = NativeBridgeV3.dtnListRelayBundles(System.currentTimeMillis())
                            ?: emptyArray()
                        HardwareKeystore.persistDtnBundles(appContext, all.toList())
                        _dtnQueuedCount.value = all.size
                    }
                    return
                }
                if (destTag == myTag || destTag == "*" || isMyPairDayTag(appContext, destTag)) {
                    val alreadySeen = seenBundleUids.contains(bundleUid)
                    if (alreadySeen) return
                    if (true) {
                        val wasBox = rawBody.startsWith("BOX:")
                        var matchedPqTag: String? = null
                        val decryptedInner = when {
                            rawBody.startsWith("BOX:") -> {
                                val priv = myStaticPriv
                                if (priv != null) {
                                    runCatching {
                                        val box = Base64.decode(
                                            rawBody.removePrefix("BOX:"),
                                            Base64.NO_WRAP
                                        )
                                        val pt = NativeBridgeV3.openFromSender(priv, box)!!
                                        String(pt, Charsets.UTF_8)
                                    }.getOrNull()
                                } else null
                            }

                            rawBody.startsWith("PQR2:") && destTag != "*" -> {
                                runCatching {
                                    val pkt =
                                        Base64.decode(rawBody.removePrefix("PQR2:"), Base64.NO_WRAP)
                                    synchronized(pqActiveTags) {
                                        val combined = NativeBridgeV3.pqRatchetDecryptAny(pkt)
                                        if (combined == null) {
                                            BleManager.setStatus(
                                                com.desertcomm.ui.SadaStrings.tr(
                                                    "⚠️ وصلت رسالة مشفّرة (PQ) بدون جلسة مطابقة",
                                                    "⚠️ Encrypted PQ message received without matching session"
                                                )
                                            )
                                            null
                                        } else {
                                            val sep = combined.indexOf('|'.code.toByte())
                                            if (sep <= 0) {
                                                null
                                            } else {
                                                val matchedTag =
                                                    String(combined, 0, sep, Charsets.UTF_8)
                                                matchedPqTag = matchedTag
                                                val st = NativeBridgeV3.pqExportSession(matchedTag)
                                                if (st != null && HardwareKeystore.savePqSessionState(
                                                        appContext,
                                                        matchedTag,
                                                        st
                                                    )
                                                ) {
                                                    synchronized(seenBundleUids) {
                                                        if (seenBundleUids.size >= 1500) {
                                                            val iter = seenBundleUids.iterator()
                                                            repeat(300) {
                                                                if (iter.hasNext()) {
                                                                    iter.next()
                                                                    iter.remove()
                                                                }
                                                            }
                                                        }
                                                        seenBundleUids.add(bundleUid)
                                                    }
                                                    String(
                                                        combined,
                                                        sep + 1,
                                                        combined.size - sep - 1,
                                                        Charsets.UTF_8
                                                    )
                                                } else null
                                            }
                                        }
                                    }
                                }.getOrNull()
                            }

                            rawBody.startsWith("PQR:") -> null
                            rawBody.startsWith("ENC:") -> null
                            else -> null
                        }
                        val unpaddedInner = decryptedInner?.let { unpadEnvelopePayload(it) }
                        if (unpaddedInner != null && unpaddedInner.startsWith("MSG2|v5|")) {
                            val isV5 = unpaddedInner.startsWith("MSG2|v5|")
                            val mParts = if (isV5) unpaddedInner.split(
                                "|",
                                limit = 8
                            ) else unpaddedInner.split("|", limit = 4)
                            if ((isV5 && mParts.size == 8) || (!isV5 && mParts.size == 4)) {
                                val sender =
                                    if (isV5) mParts[2].uppercase() else mParts[1].uppercase()
                                if (sender == localId) return
                                if (isV5 && mParts[3].uppercase() != localId) return
                                val pubParts =
                                    (if (isV5) mParts[6] else mParts[2]).split(".", limit = 2)
                                val body = if (isV5) mParts[7] else mParts[3]
                                val canonicalStr =
                                    if (isV5) "MSG2|v5|$sender|${mParts[3]}|${mParts[4]}|${mParts[5]}|${pubParts[0]}|$body" else "MSG|$sender|${pubParts[0]}|$body"
                                val tsMs = mParts[5].toLongOrNull() ?: return
                                val nowMs = System.currentTimeMillis()
                                if (tsMs < nowMs - 86_400_000L || tsMs > nowMs + 600_000L) return
                                val signedMsgUid = mParts[4].trim()
                                if (!UUID_STRICT_REGEX.matches(signedMsgUid)) return
                                val signedDedupId = "$sender:$signedMsgUid"
                                if (matchedPqTag != null && !matchedPqTag.equals(
                                        blindDestTag(sender),
                                        ignoreCase = true
                                    )
                                ) return
                                if (_blockedPeers.value.contains(sender)) return
                                val isTrustedSender = _savedPeers.value.any {
                                    it.equals(
                                        sender,
                                        ignoreCase = true
                                    )
                                } || _groups.value.keys.any { gid ->
                                    GroupAdminManager.loadRoster(
                                        appContext,
                                        gid
                                    )?.members?.any {
                                        it.id.equals(
                                            sender,
                                            ignoreCase = true
                                        )
                                    } == true
                                }
                                if (!isTrustedSender && !_conversations.value.containsKey(sender)) {
                                    val unsavedCount = _conversations.value.keys.count { cid ->
                                        cid.startsWith("DC-") && _savedPeers.value.none {
                                            it.equals(
                                                cid,
                                                ignoreCase = true
                                            )
                                        }
                                    }
                                    if (unsavedCount >= 20) return
                                }
                                if (!verifyAndPinSenderKeys(
                                        appContext,
                                        sender,
                                        pubParts[0],
                                        pubParts.getOrNull(1),
                                        canonicalStr.toByteArray(Charsets.UTF_8)
                                    )
                                ) return
                                synchronized(seenBundleUids) {
                                    if (seenBundleUids.size >= 1500) {
                                        val iter = seenBundleUids.iterator()
                                        repeat(300) {
                                            if (iter.hasNext()) {
                                                iter.next()
                                                iter.remove()
                                            }
                                        }
                                    }
                                    seenBundleUids.add(bundleUid)
                                }
                                if (!markDeliveredOnce(appContext, signedDedupId)) return
                                if (isTrustedSender) recordPeerSeen(sender)
                                val isBoxAllowedCtrl =
                                    body == "PQ_RESET" || body.startsWith("PQ_OFFER|") || body.startsWith(
                                        "PQ_ACCEPT|"
                                    )
                                if (wasBox && (pqActiveTags.contains(blindDestTag(sender)) || isStrictPqMode(appContext)) && !isBoxAllowedCtrl) {
                                    BleManager.setStatus(
                                        com.desertcomm.ui.SadaStrings.tr(
                                            "⚠️ تم رفض رسالة BOX منخفضة التشفير مع جلسة PQ نشطة",
                                            "⚠️ Rejected downgraded BOX message on active PQ session"
                                        )
                                    )
                                    return
                                }
                                if (body == "PQ_RESET") {
                                    if (!isTrustedSender) return
                                    val dTag = blindDestTag(sender)
                                    if (pqActiveTags.remove(dTag)) {
                                        pqSuspendedPeers.add(sender.uppercase())
                                    }
                                    pqOfferedPeers.remove(sender)
                                    NativeBridgeV3.pqRemoveSession(dTag)
                                    HardwareKeystore.clearPqSessionState(appContext, dTag)
                                    HardwareKeystore.clearPendingPqKeys(appContext, sender)
                                    appendMessage(
                                        sender,
                                        ChatMessage(
                                            com.desertcomm.ui.SadaStrings.tr(
                                                "⚠️ تم إعادة ضبط جلسة التشفير الكمي — تحقق من رقم الأمان",
                                                "⚠️ PQ session reset — verify Safety Number"
                                            ), isMe = false, timeText = nowTime()
                                        )
                                    )
                                    return
                                }
                                if (body.startsWith("PQ_OFFER|")) {
                                    if (!isTrustedSender) return
                                    val offerParts =
                                        body.removePrefix("PQ_OFFER|").split("|", limit = 3)
                                    val isForce = offerParts.getOrNull(2)?.trim() == "FORCE"
                                    if (!isForce && pqOfferedPeers.contains(sender) && localId > sender) return
                                    val peerEk = runCatching {
                                        Base64.decode(
                                            offerParts[0].trim(),
                                            Base64.NO_WRAP
                                        )
                                    }.getOrNull()
                                    val peerEphRatchet = offerParts.getOrNull(1)?.let {
                                        runCatching {
                                            Base64.decode(
                                                it.trim(),
                                                Base64.NO_WRAP
                                            )
                                        }.getOrNull()
                                    }?.takeIf { it.size == 32 }
                                    val myPriv = myStaticPriv
                                    val peerPub =
                                        HardwareKeystore.getPeerPublicKey(appContext, sender)
                                    if (peerEk != null && peerEphRatchet != null && myPriv != null && peerPub != null) {
                                        val ct = synchronized(pqActiveTags) {
                                            val c = NativeBridgeV3.pqInitiateSession(
                                                blindDestTag(sender),
                                                peerEk,
                                                myPriv,
                                                peerPub,
                                                peerEphRatchet
                                            )
                                            if (c != null) {
                                                val pqSt = NativeBridgeV3.pqExportSession(
                                                    blindDestTag(sender)
                                                )
                                                if (pqSt != null && HardwareKeystore.savePqSessionState(
                                                        appContext,
                                                        blindDestTag(sender),
                                                        pqSt
                                                    )
                                                ) {
                                                    pqActiveTags.add(blindDestTag(sender))
                                                    c
                                                } else null
                                            } else null
                                        }
                                        if (ct != null) {
                                            val suffix = if (isForce) "|FORCE" else ""
                                            sendControlEnvelope(
                                                appContext,
                                                sender,
                                                "PQ_ACCEPT|" + Base64.encodeToString(
                                                    ct,
                                                    Base64.NO_WRAP
                                                ) + suffix,
                                                SendTransportMode.LOCAL_DIRECT
                                            )
                                            flushPendingAfterPqReady(appContext, sender)
                                            if (isForce) {
                                                BleManager.setStatus(
                                                    com.desertcomm.ui.SadaStrings.tr(
                                                        "🔄 تمت إعادة مزامنة التشفير (PQ) بنجاح",
                                                        "🔄 PQ encryption resynced"
                                                    )
                                                )
                                                appendMessage(
                                                    sender,
                                                    ChatMessage(
                                                        com.desertcomm.ui.SadaStrings.tr(
                                                            "⚠️ تمت إعادة تهيئة جلسة التشفير الكمي — تحقق من رقم الأمان",
                                                            "⚠️ PQ session re-initialized — verify Safety Number"
                                                        ), isMe = false, timeText = nowTime()
                                                    )
                                                )
                                            }
                                        }
                                    }
                                    return
                                }
                                if (body.startsWith("PQ_ACCEPT|")) {
                                    val acceptParts =
                                        body.removePrefix("PQ_ACCEPT|").split("|", limit = 2)
                                    val isForce = acceptParts.getOrNull(1)?.trim() == "FORCE"
                                    if (!isForce && pqActiveTags.contains(blindDestTag(sender)) && localId < sender) return
                                    val ct = runCatching {
                                        Base64.decode(
                                            acceptParts[0].trim(),
                                            Base64.NO_WRAP
                                        )
                                    }.getOrNull()
                                    val myPriv = myStaticPriv
                                    val pendingPq =
                                        HardwareKeystore.loadPendingPqKeys(appContext, sender)
                                    val dk = pendingPq?.first
                                    val rPriv = pendingPq?.second
                                    val peerPub =
                                        HardwareKeystore.getPeerPublicKey(appContext, sender)
                                    if (ct != null && myPriv != null && dk != null && rPriv != null && peerPub != null) {
                                        val ok = synchronized(pqActiveTags) {
                                            if (NativeBridgeV3.pqAcceptSession(
                                                    blindDestTag(sender),
                                                    dk,
                                                    ct,
                                                    myPriv,
                                                    peerPub,
                                                    rPriv
                                                )
                                            ) {
                                                val pqSt = NativeBridgeV3.pqExportSession(
                                                    blindDestTag(sender)
                                                )
                                                if (pqSt != null && HardwareKeystore.savePqSessionState(
                                                        appContext,
                                                        blindDestTag(sender),
                                                        pqSt
                                                    )
                                                ) {
                                                    pqActiveTags.add(blindDestTag(sender))
                                                    true
                                                } else false
                                            } else false
                                        }
                                        if (ok) {
                                            HardwareKeystore.clearPendingPqKeys(appContext, sender)
                                            flushPendingAfterPqReady(appContext, sender)
                                            if (isForce) {
                                                BleManager.setStatus(
                                                    com.desertcomm.ui.SadaStrings.tr(
                                                        "🔄 تمت إعادة مزامنة التشفير (PQ) بنجاح",
                                                        "🔄 PQ encryption resynced"
                                                    )
                                                )
                                                appendMessage(
                                                    sender,
                                                    ChatMessage(
                                                        com.desertcomm.ui.SadaStrings.tr(
                                                            "⚠️ تمت إعادة تهيئة جلسة التشفير الكمي — تحقق من رقم الأمان",
                                                            "⚠️ PQ session re-initialized — verify Safety Number"
                                                        ), isMe = false, timeText = nowTime()
                                                    )
                                                )
                                            }
                                        }
                                    }
                                    return
                                }
                                if (body.startsWith("PROFILE_NAME|")) {
                                    if (!isTrustedSender) return;
                                    val pname = body.removePrefix("PROFILE_NAME|").trim().take(40)
                                    if (pname.isNotEmpty()) {
                                        HardwareKeystore.setPeerProfileName(
                                            appContext,
                                            sender,
                                            pname
                                        )
                                        _peerProfileNames.value =
                                            HardwareKeystore.getAllPeerProfileNames(appContext)
                                    }
                                    return
                                }
                                unhideChat(appContext, sender)
                                if (body.startsWith("EDIT|")) {
                                    val ep = body.split("|", limit = 3)
                                    if (ep.size == 3) {
                                        applyRemoteEdit(sender, ep[1], ep[2])
                                    }
                                    return
                                }
                                if (body.startsWith("ACK|")) {
                                    val ackUid = body.removePrefix("ACK|").trim()
                                    if (ackUid == "v6_CAP") {
                                        val wasKnown =
                                            v6CapablePeers.contains(sender.trim().uppercase())
                                        markPeerV6AndSyncProfile(appContext, sender)
                                        if (!wasKnown) sendControlEnvelope(
                                            appContext,
                                            sender,
                                            "ACK|v6_CAP",
                                            SendTransportMode.LOCAL_DIRECT
                                        )
                                        return
                                    }
                                    applyDeliveryAck(sender, ackUid)
                                    cryptoExecutor.execute {
                                        val cur =
                                            NativeBridgeV3.dtnListRelayBundles(System.currentTimeMillis())
                                                ?: emptyArray()
                                        val matchHop = msgUidToHopUid[ackUid] ?: ackUid
                                        var removedAny = false
                                        cur.forEach { b ->
                                            val bp = String(b, Charsets.UTF_8).split("|", limit = 4)
                                            if ((bp.getOrNull(1) == matchHop || bp.getOrNull(1) == ackUid) && (bp.getOrNull(
                                                    2
                                                ) == blindDestTag(sender) || bp.getOrNull(2) == pairDayTag(
                                                    appContext,
                                                    sender,
                                                    0L
                                                ) || bp.getOrNull(2) == pairDayTag(
                                                    appContext,
                                                    sender,
                                                    -1L
                                                ))
                                            ) {
                                                NativeBridgeV3.dtnRemoveBundle(b)
                                                removedAny = true
                                            }
                                        }
                                        if (removedAny) {
                                            msgUidToHopUid.remove(ackUid)
                                            val left =
                                                NativeBridgeV3.dtnListRelayBundles(System.currentTimeMillis())
                                                    ?: emptyArray()
                                            HardwareKeystore.persistDtnBundles(
                                                appContext,
                                                left.toList()
                                            )
                                            _dtnQueuedCount.value = left.size
                                        }
                                    }
                                    return
                                }
                                if (body.startsWith("READ|")) {
                                    markPeerV6AndSyncProfile(appContext, sender)
                                    val uids =
                                        body.removePrefix("READ|").split(",").map { it.trim() }
                                            .filter { it.isNotEmpty() }.take(30)
                                    applyReadReceipts(sender, uids)
                                    return
                                }
                                if (body.startsWith("PRESENCE|")) {
                                    recordPeerSeen(sender)
                                    if (body.contains("v6")) markPeerV6AndSyncProfile(
                                        appContext,
                                        sender
                                    )
                                    return
                                }
                                if (body.startsWith("PROFILE_BIO|")) {
                                    if (!isTrustedSender) return;
                                    val pbio = body.removePrefix("PROFILE_BIO|").trim().take(120)
                                    HardwareKeystore.setPeerBio(appContext, sender, pbio)
                                    _peerBios.value = HardwareKeystore.getAllPeerBios(appContext)
                                    return
                                }
                                if (body.startsWith("PROFILE_AVATAR|")) {
                                    if (!isTrustedSender) return;
                                    val pav = body.removePrefix("PROFILE_AVATAR|").trim()
                                    val avBmpCheck =
                                        if (pav.length in 32..32_000) ImageHelper.decodeBase64ToBitmap(
                                            pav
                                        ) else null
                                    if (avBmpCheck != null && avBmpCheck.width in 16..512 && avBmpCheck.height in 16..512) {
                                        HardwareKeystore.setPeerAvatarB64(appContext, sender, pav)
                                        _peerAvatars.value =
                                            HardwareKeystore.getAllPeerAvatars(appContext)
                                    }
                                    return
                                }
                                if (body.startsWith("WEBRTC_OFFER|") || body.startsWith("WEBRTC_ANSWER|") || body.startsWith(
                                        "WEBRTC_ICE|"
                                    ) || body.startsWith("WEBRTC_END|")
                                ) {
                                    if (body.startsWith("WEBRTC_OFFER|") && _savedPeers.value.none {
                                            it.equals(
                                                sender,
                                                ignoreCase = true
                                            )
                                        }) {
                                        return
                                    }
                                    val callerName = _nicknames.value[sender] ?: sender
                                    mainHandler.post {
                                        com.desertcomm.p2p.SadaCallManager.onIncomingSignal(
                                            appContext,
                                            sender,
                                            callerName,
                                            body
                                        )
                                    }
                                    return
                                }
                                if (body.startsWith("PTT_LIVE|")) {
                                    if (_savedPeers.value.any {
                                            it.equals(
                                                sender,
                                                ignoreCase = true
                                            )
                                        } && !HardwareKeystore.isMuted(appContext) && isUiInForeground) {
                                        mainHandler.post {
                                            com.desertcomm.p2p.SadaCallManager.onIncomingPttLive(
                                                appContext,
                                                sender,
                                                bundleUid,
                                                body
                                            )
                                        }
                                    }
                                    return
                                }
                                if (body.startsWith("REACT|")) {
                                    val rp = body.split("|", limit = 3)
                                    if (rp.size == 3) {
                                        val updated = _reactions.value.toMutableMap()
                                        if (updated.size >= 500) updated.keys.firstOrNull()
                                            ?.let { updated.remove(it) }
                                        updated["${sender.trim().uppercase()}|${rp[1].trim()}"] =
                                            rp[2].take(8)
                                        _reactions.value = updated
                                    }
                                    return
                                }
                                if (body.startsWith("HDIMG|") || body.startsWith("HDVOICE|")) {
                                    val mp = body.split("|")
                                    val declBytes =
                                        mp.getOrNull(2)?.toLongOrNull() ?: Long.MAX_VALUE
                                    val isSaved = _savedPeers.value.any {
                                        it.equals(
                                            sender,
                                            ignoreCase = true
                                        )
                                    }
                                    if (isSaved && HardwareKeystore.isTorProxyEnabled(appContext) && mp.size >= 5 && declBytes in 1..(8L * 1024L * 1024L) && mediaExecutor.activeCount < 2 && mediaExecutor.queue.size < 4) {
                                        downloadMediaForMessage(
                                            appContext,
                                            signedMsgUid,
                                            mp[1],
                                            mp[3],
                                            mp[4],
                                            maxBytes = 8L * 1024L * 1024L,
                                            writePlainToDisk = false
                                        ) {}
                                    }
                                }
                                if (body.startsWith("EXP|")) {
                                    scheduleAutoDeleteIfExpiring(
                                        sender,
                                        signedMsgUid,
                                        body,
                                        isMe = false
                                    )
                                }
                                if (body.startsWith("DEL|")) {
                                    val delUid = body.removePrefix("DEL|").trim()
                                    applyRemoteDelete(sender, delUid)
                                    return
                                }
                                if (body.startsWith("GRP_KICKED|")) {
                                    val kp = body.split("|", limit = 4)
                                    if (kp.size >= 2) {
                                        val gid = kp[1].trim().uppercase()
                                        val existing = GroupAdminManager.loadRoster(appContext, gid)
                                        val kickEp = kp.getOrNull(3)?.toIntOrNull() ?: 0
                                        if (existing != null && existing.adminId.equals(
                                                sender,
                                                ignoreCase = true
                                            ) && (kickEp >= existing.epoch)
                                        ) {
                                            appendMessage(
                                                gid,
                                                ChatMessage(
                                                    "🚫 " + com.desertcomm.ui.SadaStrings.tr(
                                                        "تمت إزالتك من المجموعة من قبل المشرف",
                                                        "You were removed from this group by the admin"
                                                    ),
                                                    isMe = false,
                                                    timeText = nowTime(),
                                                    uid = signedMsgUid
                                                )
                                            )
                                            GroupAdminManager.removeRoster(appContext, gid)
                                            _groups.value =
                                                HardwareKeystore.removeGroup(appContext, gid)
                                            refreshOnlineSubscriptions(appContext)
                                            val kMsg = com.desertcomm.ui.SadaStrings.tr(
                                                "🚫 تمت إزالتك من مجموعة ${existing.name} من قبل المشرف",
                                                "🚫 You were removed from ${existing.name} by the admin"
                                            )
                                            BleManager.setStatus(kMsg)
                                            mainHandler.post {
                                                android.widget.Toast.makeText(
                                                    appContext,
                                                    kMsg,
                                                    android.widget.Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }
                                    }
                                    return
                                }
                                if (body.startsWith("GRP_ACK|")) {
                                    val ap = body.split("|", limit = 3)
                                    if (ap.size == 3) {
                                        val gid = ap[1].trim().uppercase()
                                        val ackUid = ap[2].trim()
                                        if (!UUID_STRICT_REGEX.matches(ackUid)) return
                                        val hasPendingOutgoing =
                                            _conversations.value[gid]?.any { it.isMe && it.uid == ackUid && it.statusBadge != "✓✓" } == true
                                        val roster = GroupAdminManager.loadRoster(appContext, gid)
                                        if (hasPendingOutgoing && roster != null && roster.members.any {
                                                it.id.equals(
                                                    sender,
                                                    ignoreCase = true
                                                )
                                            }) {
                                            val needed = (roster.members.size - 1).coerceAtLeast(1)
                                            val ackKey = "$gid|$ackUid"
                                            if (!groupAckReceivers.containsKey(ackKey) && groupAckReceivers.size >= 512) {
                                                groupAckReceivers.keys.firstOrNull()
                                                    ?.let { groupAckReceivers.remove(it) }
                                            }
                                            val ackSet = groupAckReceivers.getOrPut(ackKey) {
                                                java.util.Collections.synchronizedSet(mutableSetOf())
                                            }
                                            ackSet.add(sender.uppercase())
                                            if (ackSet.size >= needed) {
                                                groupAckReceivers.remove(ackKey)
                                                applyDeliveryAck(gid, ackUid)
                                            }
                                        }
                                    }
                                    return
                                }
                                if (body.startsWith("GRP_WELCOME|")) {
                                    if (wasBox) return;
                                    val wp = body.split("|", limit = 4)
                                    if (wp.size == 4) {
                                        val gkBytes = runCatching {
                                            Base64.decode(
                                                wp[1].trim(),
                                                Base64.NO_WRAP
                                            )
                                        }.getOrNull()
                                        val rJson = runCatching {
                                            String(
                                                Base64.decode(
                                                    wp[2].trim(),
                                                    Base64.NO_WRAP
                                                ), Charsets.UTF_8
                                            )
                                        }.getOrNull()
                                        val admSt = runCatching {
                                            Base64.decode(
                                                wp[3].trim(),
                                                Base64.NO_WRAP
                                            )
                                        }.getOrNull()
                                        val roster = rJson?.let { GroupAdminManager.fromJson(it) }
                                        if (gkBytes != null && gkBytes.size == 32 && roster != null) {
                                            // F3: Sender MUST always be the roster admin
                                            if (!sender.equals(
                                                    roster.adminId,
                                                    ignoreCase = true
                                                )
                                            ) return
                                            val existing = GroupAdminManager.loadRoster(
                                                appContext,
                                                roster.groupId
                                            )
                                            // F2: Reject takeover of an existing local group that has no roster
                                            val localKey = HardwareKeystore.getGroupKey(
                                                appContext,
                                                roster.groupId
                                            )
                                            if (existing == null && (_groups.value.containsKey(
                                                    roster.groupId
                                                ) || localKey != null)
                                            ) return
                                            // F2: Only saved contacts may invite to a brand-new group
                                            if (existing == null && !_savedPeers.value.any {
                                                    it.equals(
                                                        sender,
                                                        ignoreCase = true
                                                    )
                                                }) return
                                            val expectedAdmin = existing?.adminId ?: sender
                                            val amMember = roster.members.any {
                                                it.id.equals(
                                                    _myId.value,
                                                    ignoreCase = true
                                                )
                                            }
                                            // F3: Reject downgrade or same-epoch different-key welcome
                                            val epochOk = when {
                                                existing == null -> true
                                                roster.epoch > existing.epoch -> true
                                                roster.epoch == existing.epoch -> localKey != null && localKey.contentEquals(
                                                    gkBytes
                                                )

                                                else -> false
                                            }
                                            val gkHash = GroupAdminManager.sha256B64(gkBytes)
                                            if (amMember && epochOk && GroupAdminManager.verifyRoster(
                                                    appContext,
                                                    roster,
                                                    expectedAdmin,
                                                    gkHash
                                                )
                                            ) {
                                                val isEpochBump =
                                                    existing != null && roster.epoch > existing.epoch
                                                if (isEpochBump) {
                                                    GroupAdminManager.clearSenderTagOwners(
                                                        appContext,
                                                        roster.groupId
                                                    )
                                                    distributedGrpKeys.removeIf { it.startsWith("${roster.groupId}|") }
                                                }
                                                GroupAdminManager.saveRoster(appContext, roster)
                                                _groups.value = HardwareKeystore.saveGroup(
                                                    appContext,
                                                    roster.groupId,
                                                    roster.name,
                                                    gkBytes
                                                )
                                                if (existing == null || isEpochBump) {
                                                    HardwareKeystore.rotateGroupKey(
                                                        appContext,
                                                        roster.groupId,
                                                        gkBytes,
                                                        roster.epoch
                                                    )
                                                }
                                                _nicknames.value = HardwareKeystore.setPeerNickname(
                                                    appContext,
                                                    roster.groupId,
                                                    roster.name
                                                )
                                                if (admSt != null && admSt.size >= 50 && NativeBridgeV3.grpValidateSenderState(
                                                        admSt,
                                                        roster.epoch
                                                    )
                                                ) {
                                                    val stagHex = admSt.copyOfRange(8, 16)
                                                        .joinToString("") { "%02x".format(it) }
                                                    val expAdmTag = HardwareKeystore.getPeerEdKey(
                                                        appContext,
                                                        roster.adminId
                                                    )?.let { ed ->
                                                        HardwareKeystore.getGroupKey(
                                                            appContext,
                                                            roster.groupId
                                                        )?.let { gkb ->
                                                            NativeBridgeV3.grpDeriveSenderTag(
                                                                gkb,
                                                                roster.epoch,
                                                                ed
                                                            )
                                                        }
                                                    }?.joinToString("") { "%02x".format(it) }
                                                    if (expAdmTag != null && stagHex == expAdmTag && GroupAdminManager.bindSenderTagOwner(
                                                            appContext,
                                                            roster.groupId,
                                                            roster.epoch,
                                                            stagHex,
                                                            roster.adminId
                                                        )
                                                    ) {
                                                        HardwareKeystore.saveGroupChainState(
                                                            appContext,
                                                            roster.groupId,
                                                            roster.epoch,
                                                            stagHex,
                                                            admSt
                                                        )
                                                    }
                                                }
                                                var mySt = HardwareKeystore.loadGroupChainState(
                                                    appContext,
                                                    roster.groupId,
                                                    roster.epoch,
                                                    "SELF"
                                                )
                                                if (mySt == null) {
                                                    mySt = initDeterministicGroupState(
                                                        appContext,
                                                        roster.groupId,
                                                        roster.epoch
                                                    )
                                                    if (mySt != null) HardwareKeystore.saveGroupChainState(
                                                        appContext,
                                                        roster.groupId,
                                                        roster.epoch,
                                                        "SELF",
                                                        mySt
                                                    )
                                                }
                                                if (mySt != null) distributeMyGroupSenderKey(
                                                    appContext,
                                                    roster.groupId,
                                                    roster.epoch,
                                                    mySt
                                                )
                                                unhideChat(
                                                    appContext,
                                                    roster.groupId
                                                ); refreshOnlineSubscriptions(appContext)
                                                BleManager.setStatus(
                                                    com.desertcomm.ui.SadaStrings.tr(
                                                        "تمت إضافتك إلى مجموعة ${roster.name} (الحقبة #${roster.epoch})",
                                                        "Joined group ${roster.name} (Epoch #${roster.epoch})"
                                                    )
                                                )
                                            }
                                        }
                                    }
                                    return
                                }
                                if (body.startsWith("GRP_SK|")) {
                                    if (wasBox) return;
                                    val sp = body.split("|", limit = 4)
                                    if (sp.size == 4) {
                                        val gid = sp[1].trim().uppercase()
                                        val ep = sp[2].trim().toIntOrNull() ?: 0
                                        val stBytes = runCatching {
                                            Base64.decode(
                                                sp[3].trim(),
                                                Base64.NO_WRAP
                                            )
                                        }.getOrNull()
                                        if (gid.startsWith("GRP-") && ep >= 1 && stBytes != null && stBytes.size >= 50 && NativeBridgeV3.grpValidateSenderState(
                                                stBytes,
                                                ep
                                            ) && GroupAdminManager.isVerifiedMember(
                                                appContext,
                                                gid,
                                                ep,
                                                sender
                                            )
                                        ) {
                                            val stagHex = stBytes.copyOfRange(8, 16)
                                                .joinToString("") { "%02x".format(it) }
                                            val expDetTag =
                                                HardwareKeystore.getPeerEdKey(appContext, sender)
                                                    ?.let { ed ->
                                                        HardwareKeystore.getGroupKey(
                                                            appContext,
                                                            gid
                                                        )?.let { gk ->
                                                            NativeBridgeV3.grpDeriveSenderTag(
                                                                gk,
                                                                ep,
                                                                ed
                                                            )
                                                        }
                                                    }?.joinToString("") { "%02x".format(it) }
                                            if (expDetTag == null || stagHex != expDetTag) return
                                            // F11: Reject sender_tag colliding with our own SELF chain
                                            val mySelfSt = HardwareKeystore.loadGroupChainState(
                                                appContext,
                                                gid,
                                                ep,
                                                "SELF"
                                            )
                                            val mySelfTag =
                                                if (mySelfSt != null && mySelfSt.size >= 16) mySelfSt.copyOfRange(
                                                    8,
                                                    16
                                                ).joinToString("") { "%02x".format(it) } else null
                                            if (stagHex == mySelfTag) return
                                            if (GroupAdminManager.bindSenderTagOwner(
                                                    appContext,
                                                    gid,
                                                    ep,
                                                    stagHex,
                                                    sender
                                                )
                                            ) {
                                                val existing = HardwareKeystore.loadGroupChainState(
                                                    appContext,
                                                    gid,
                                                    ep,
                                                    stagHex
                                                )
                                                val newCnt =
                                                    ByteBuffer.wrap(stBytes, 4, 4).int.toUInt()
                                                val oldCnt =
                                                    if (existing != null && existing.size >= 8) ByteBuffer.wrap(
                                                        existing,
                                                        4,
                                                        4
                                                    ).int.toUInt() else 0u
                                                if (existing == null || newCnt > oldCnt) {
                                                    HardwareKeystore.saveGroupChainState(
                                                        appContext,
                                                        gid,
                                                        ep,
                                                        stagHex,
                                                        stBytes
                                                    )
                                                }
                                                grpSkReqCooldownMs.remove("$gid|$ep|$stagHex")
                                                // F1: Replay ONLY pending bundles whose sender_tag matches this stagHex
                                                val prefix = "$stagHex|"
                                                val toReplay = synchronized(pendingGroupBundles) {
                                                    val matched = pendingGroupBundles.filter {
                                                        it.first == gid && it.second == ep && it.third.startsWith(
                                                            prefix
                                                        )
                                                    }
                                                    pendingGroupBundles.removeAll(matched)
                                                    matched
                                                }
                                                toReplay.forEach { (_, _, taggedEnv) ->
                                                    val envStr = taggedEnv.removePrefix(prefix)
                                                    cryptoExecutor.execute {
                                                        handleIncoming(
                                                            appContext,
                                                            envStr
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    return
                                }
                                if (body.startsWith("GRP_SK_REQ|")) {
                                    val sp = body.split("|", limit = 3)
                                    if (sp.size == 3) {
                                        val gid = sp[1].trim().uppercase()
                                        val ep = HardwareKeystore.getGroupEpoch(appContext, gid)
                                        if (GroupAdminManager.isVerifiedMember(
                                                appContext,
                                                gid,
                                                ep,
                                                sender
                                            ) && !_blockedPeers.value.contains(sender)
                                        ) {
                                            // F1: Rate-limit GRP_SK replies per (sender, gid, ep) to max once per 30s
                                            val rKey = "$sender|$gid|$ep"
                                            val nowMs = System.currentTimeMillis()
                                            val prevMs = grpSkReplyCooldownMs[rKey] ?: 0L
                                            if (nowMs - prevMs >= 30_000L) {
                                                grpSkReplyCooldownMs[rKey] = nowMs
                                                HardwareKeystore.loadGroupChainState(
                                                    appContext,
                                                    gid,
                                                    ep,
                                                    "SELF"
                                                )?.let { mySt ->
                                                    sendControlEnvelope(
                                                        appContext,
                                                        sender,
                                                        "GRP_SK|$gid|$ep|${
                                                            Base64.encodeToString(
                                                                mySt,
                                                                Base64.NO_WRAP
                                                            )
                                                        }",
                                                        SendTransportMode.LOCAL_DIRECT
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    return
                                }
                                if (body.startsWith("GRP_HIST|")) {
                                    if (wasBox) return;
                                    // F6: Process Admin-shared group history cleanly into group chat (never leak raw text to 1-to-1)
                                    val hp = body.split("|", limit = 3)
                                    if (hp.size == 3) {
                                        val gid = hp[1].trim().uppercase()
                                        val histPrefs = appContext.getSharedPreferences(
                                            "farlo_grp_hist_once",
                                            Context.MODE_PRIVATE
                                        )
                                        val roster = GroupAdminManager.loadRoster(appContext, gid)
                                        if (roster != null && roster.adminId.equals(
                                                sender,
                                                ignoreCase = true
                                            ) && !histPrefs.getBoolean(gid, false)
                                        ) {
                                            histPrefs.edit().putBoolean(gid, true).apply()
                                            runCatching {
                                                val arrJson = String(
                                                    Base64.decode(
                                                        hp[2].trim(),
                                                        Base64.NO_WRAP
                                                    ), Charsets.UTF_8
                                                )
                                                val arr = org.json.JSONArray(arrJson)
                                                val existingUids =
                                                    _conversations.value[gid].orEmpty()
                                                        .map { it.uid }.toSet()
                                                val sharedTag = com.desertcomm.ui.SadaStrings.tr(
                                                    "[سجل مشارك] ",
                                                    "[Shared] "
                                                )
                                                for (i in 0 until arr.length().coerceAtMost(50)) {
                                                    val o = arr.getJSONObject(i)
                                                    val u = o.optString("u", "").trim()
                                                    val t = o.optString("t", "").take(4000)
                                                    val tm = o.optString("tm", nowTime())
                                                    val sId = o.optString("s", "")
                                                    if (UUID_STRICT_REGEX.matches(u) && t.isNotBlank() && !existingUids.contains(
                                                            u
                                                        )
                                                    ) {
                                                        val prefix = if (sId.isNotBlank()) "${
                                                            resolveDisplayName(sId)
                                                        }: " else ""
                                                        val display =
                                                            "$sharedTag" + (if (t.startsWith(prefix)) t else "$prefix$t")
                                                        appendMessage(
                                                            gid,
                                                            ChatMessage(
                                                                display,
                                                                isMe = false,
                                                                timeText = tm,
                                                                uid = u
                                                            )
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    return
                                }
                                if (body.startsWith("PROFILE_NAME|")) {
                                    if (!isTrustedSender) return;
                                    val pname = body.removePrefix("PROFILE_NAME|").trim().take(40)
                                    if (pname.isNotEmpty()) {
                                        HardwareKeystore.setPeerProfileName(
                                            appContext,
                                            sender,
                                            pname
                                        )
                                        _peerProfileNames.value =
                                            HardwareKeystore.getAllPeerProfileNames(appContext)
                                    }
                                    return
                                }
                                val hopTag = if (hops > 0) "↻$hops" else ""
                                if (_conversations.value[sender]?.any { it.uid == signedMsgUid } == true) return
                                appendMessage(
                                    sender,
                                    ChatMessage(
                                        body,
                                        isMe = false,
                                        timeText = nowTime(),
                                        statusBadge = hopTag,
                                        uid = signedMsgUid,
                                        expiresAtMs = computeExpiryMs(body)
                                    )
                                )
                                sendControlEnvelope(
                                    appContext,
                                    sender,
                                    "ACK|$signedMsgUid",
                                    SendTransportMode.LOCAL_DIRECT
                                )
                                val senderLabel = resolveDisplayName(sender)
                                BleManager.setStatus("رسالة جديدة من $senderLabel")
                                if (!isUiInForeground && !HardwareKeystore.isMuted(appContext)) {
                                    showIncomingNotification(
                                        appContext, sender, senderLabel, when {
                                            body.startsWith("PTT:") -> "📻 بث لاسلكي فوري"
                                            body.startsWith("VOICE:") -> "🎤 رسالة صوتية"
                                            body.startsWith("IMG:") -> "📷 صورة مشفرة"
                                            body.startsWith("LOC:") -> "📍 موقع جغرافي"
                                            else -> body
                                        }
                                    )
                                }
                            }
                        }
                    }
                } else if (!fromOnline && rawText.length <= 65_536 && allowBlindRelay() && hops < MAX_MESH_HOPS && markRelayedDtn(
                        com.desertcomm.p2p.NostrCrypto.sha256Hex("RELAY|$destTag|$rawBody")
                    )
                ) {
                    // وسيط أعمى وصامت 100%: منع التكرار ببصمة المحتوى لمنع حلقات التوجيه والتضخيم
                    val hopUid = UUID.randomUUID().toString().take(8)
                    val nextEnvelope = "DTN|$hopUid|$destTag|${hops + 1}|$rawBody"
                    if (!HardwareKeystore.isTorProxyEnabled(appContext)) WispLanMesh.broadcastDtnEnvelope(
                        nextEnvelope
                    )
                    if (!fromLan && _onlineEnabled.value) OnlineBlindRelay.publishEnvelope(
                        destTag,
                        nextEnvelope
                    )
                    val existingBundles =
                        NativeBridgeV3.dtnListRelayBundles(System.currentTimeMillis())
                            ?: emptyArray()
                    val alreadyStored = existingBundles.any { b ->
                        val bp = String(b, Charsets.UTF_8).split("|", limit = 5)
                        bp.size == 5 && bp[2] == destTag && bp[4] == rawBody
                    }
                    if (!alreadyStored) {
                        NativeBridgeV3.dtnEnqueueBundle(
                            nextEnvelope.toByteArray(Charsets.UTF_8),
                            System.currentTimeMillis(),
                            86_400_000L
                        )
                    }
                    val all = NativeBridgeV3.dtnListRelayBundles(System.currentTimeMillis())
                        ?: emptyArray()
                    HardwareKeystore.persistDtnBundles(appContext, all.toList())
                    _dtnQueuedCount.value = all.size
                }
                return
            }
        }
    }

    private fun flushDtnOverOnline(appContext: Context) {
        if (!_onlineEnabled.value || !OnlineBlindRelay.isOnlineConnected.value) return
        val relays = NativeBridgeV3.dtnListRelayBundles(System.currentTimeMillis()) ?: return
        if (relays.isEmpty()) return
        relays.forEach { bundleBytes ->
            val env = String(bundleBytes, Charsets.UTF_8)
            val p = env.split("|", limit = 5)
            val uid = p.getOrNull(1).orEmpty()
            val destTag = p.getOrNull(2).orEmpty()
            if (uid.isNotEmpty() && destTag.isNotEmpty()) {
                OnlineBlindRelay.publishEnvelope(destTag, env) { ok ->
                    if (ok) {
                        val uiUid =
                            msgUidToHopUid.entries.firstOrNull { it.value == uid }?.key ?: uid
                        _conversations.value.keys.forEach { cid ->
                            updateMessageBadgeIfPending(
                                cid,
                                uiUid,
                                "✓"
                            )
                        }
                        cryptoExecutor.execute {
                            NativeBridgeV3.dtnRemoveBundle(bundleBytes)
                            val left =
                                NativeBridgeV3.dtnListRelayBundles(System.currentTimeMillis())
                                    ?: emptyArray()
                            diskExecutor.execute {
                                HardwareKeystore.persistDtnBundles(
                                    appContext,
                                    left.toList()
                                )
                            }
                            _dtnQueuedCount.value = left.size
                        }
                    }
                }
            }
        }
    }

    private fun flushDtnOverBle(appContext: Context, key: ByteArray) {
        val relays = NativeBridgeV3.dtnListRelayBundles(System.currentTimeMillis()) ?: return
        if (relays.isEmpty()) return
        val peerId = lastVerifiedBlePeerId ?: return
        val peerTag = blindDestTag(peerId)
        val alreadySent = sentToPeerBundles.getOrPut(peerId) { mutableMapOf() }

        var sentNow = 0
        val remaining = mutableListOf<ByteArray>()

        relays.forEach { bundleBytes ->
            val p = String(bundleBytes, Charsets.UTF_8).split("|", limit = 5)
            val uid = p.getOrNull(1) ?: ""
            val destTag = p.getOrNull(2) ?: ""

            if (uid.isNotEmpty() && (System.currentTimeMillis() - (alreadySent[uid]
                    ?: 0L)) >= 60_000L
            ) {
                NativeBridge.safeSeal(key, bundleBytes).onSuccess { packets ->
                    val msgId = SecureRandom().nextInt()
                    val framed = packets.map { pkt ->
                        ByteBuffer.allocate(4 + pkt.size).putInt(msgId).put(pkt).array()
                    }
                    BleManager.sendPackets(framed)
                    alreadySent[uid] = System.currentTimeMillis()
                    sentNow++
                }
            }
            // نحذف الحزمة فقط إذا كان هذا الهاتف هو المستهدف المباشر؛ أما لو كان وسيطاً فنحتفظ بها لهواتف أخرى
            if (destTag != peerTag) {
                remaining.add(bundleBytes)
            }
        }

        // M3/N5: keep bundles with original TTL until signed ACK confirms delivery or 24h TTL expires
        val activeBundles =
            NativeBridgeV3.dtnListRelayBundles(System.currentTimeMillis()) ?: emptyArray()
        HardwareKeystore.persistDtnBundles(appContext, activeBundles.toList())
        _dtnQueuedCount.value = activeBundles.size

        // إذا كان التمرير في الخلفية عبر وسيط، نغلق القناة بصمت بعد ثانيتين لمواصلة البحث
        if (sentNow > 0 && !isUiInForeground) {
            mainHandler.postDelayed({ BleManager.disconnectSilentForNextHop() }, 2_000L)
        }
    }

    private fun setProgress(uid: String, progress: Float?) {
        mainHandler.post {
            val map = _transferProgress.value.toMutableMap()
            if (progress == null || progress >= 1.0f) map.remove(uid) else map[uid] = progress
            _transferProgress.value = map
        }
    }

    fun sendOnlineEncryptedMedia(
        appContext: Context,
        chatId: String,
        kindPrefix: String, // "HDIMG" | "VIDEO" | "FILE" | "HDVOICE"
        rawBytes: ByteArray,
        fileName: String,
        sendMode: SendTransportMode
    ) {
        if (!(_onlineEnabled.value && OnlineBlindRelay.isOnlineConnected.value)) {
            BleManager.setStatus("إرسال الملفات والفيديو والوسائط عالية الدقة متاح في وضع الإنترنت فقط")
            return
        }
        val uid = UUID.randomUUID().toString().take(8)
        val cleanName = fileName.replace("|", "_")
        val tempKey = "LOCAL_$uid"
        runCatching {
            EncryptedMediaTransfer.stableCacheFile(appContext, tempKey, cleanName)
                .writeBytes(rawBytes)
        }
        appendMessage(
            chatId,
            ChatMessage(
                "$kindPrefix|$cleanName|${rawBytes.size}|local|$tempKey",
                isMe = true,
                timeText = nowTime(),
                statusBadge = "⏳",
                uid = uid
            )
        )
        mediaExecutor.execute {
            EncryptedMediaTransfer.encryptAndUploadBytes(appContext, rawBytes, fileName) { _ ->
            }.onSuccess { res ->
                runCatching {
                    EncryptedMediaTransfer.stableCacheFile(appContext, tempKey, cleanName).delete()
                }
                mainHandler.post {
                    val cur = _conversations.value.toMutableMap()
                    cur[chatId] = cur[chatId].orEmpty().filterNot { it.uid == uid }
                    _conversations.value = cur
                    val payload =
                        "$kindPrefix|${res.fileName}|${res.sizeBytes}|${res.downloadUrl}|${res.keyB64}"
                    cryptoExecutor.execute { sendMessage(appContext, chatId, payload, sendMode) }
                }
            }.onFailure { err ->
                runCatching {
                    EncryptedMediaTransfer.stableCacheFile(appContext, tempKey, cleanName).delete()
                }
                mainHandler.post {
                    val cur = _conversations.value.toMutableMap()
                    cur[chatId] = cur[chatId].orEmpty()
                        .map { if (it.uid == uid) it.copy(statusBadge = "⚠️") else it }
                    _conversations.value = cur
                }
                BleManager.setStatus("فشل رفع الملف: ${err.message}")
            }
        }
    }

    fun downloadMediaForMessage(
        appContext: Context,
        msgUid: String,
        fileName: String,
        url: String,
        keyB64: String,
        maxBytes: Long = 25L * 1024L * 1024L,
        writePlainToDisk: Boolean = true,
        onReady: (java.io.File) -> Unit
    ) {
        val readyExisting = if (writePlainToDisk) EncryptedMediaTransfer.stableCacheFile(
            appContext,
            keyB64,
            fileName
        ) else EncryptedMediaTransfer.encryptedVaultFile(appContext, keyB64)
        if (readyExisting.exists() && readyExisting.length() > 0) {
            mainHandler.post { onReady(readyExisting) }; return
        }
        setProgress(msgUid, 0.05f)
        mediaExecutor.execute {
            EncryptedMediaTransfer.downloadAndDecryptToFile(
                appContext,
                msgUid,
                url,
                keyB64,
                fileName,
                maxBytes,
                writePlainToDisk
            ) { p ->
                setProgress(msgUid, p)
            }.onSuccess { file ->
                setProgress(msgUid, null)
                mainHandler.post { onReady(file) }
            }.onFailure { err ->
                setProgress(msgUid, null)
                BleManager.setStatus("فشل تنزيل الملف: ${err.message}")
            }
        }
    }

    fun sendLocation(
        appContext: Context,
        chatId: String,
        lat: Double,
        lon: Double,
        sendMode: SendTransportMode
    ) {
        val formatted = String.format(Locale.US, "LOC:%.5f,%.5f", lat, lon)
        sendMessage(appContext, chatId, formatted, sendMode)
    }

    fun sendImageBase64(
        appContext: Context,
        chatId: String,
        imgB64: String,
        sendMode: SendTransportMode
    ) {
        sendMessage(appContext, chatId, "IMG:$imgB64", sendMode)
    }

    fun forwardMessage(
        appContext: Context,
        targetChatId: String,
        msgText: String,
        sendMode: SendTransportMode
    ) {
        sendMessage(appContext, targetChatId, msgText, sendMode)
    }

    fun sendVoiceNote(
        appContext: Context,
        chatId: String,
        audioBytes: ByteArray,
        sendMode: SendTransportMode
    ) {
        val b64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
        sendMessage(appContext, chatId, "VOICE:$b64", sendMode)
    }

    fun sendMessage(
        appContext: Context,
        chatId: String,
        textToSend: String,
        sendMode: SendTransportMode,
        skipLocalAppend: Boolean = false
    ) {
        if (chatId.startsWith("GRP-") && isGroupLocked(
                appContext,
                chatId
            ) && !GroupAdminManager.isAdmin(appContext, chatId, _myId.value)
        ) {
            BleManager.setStatus(
                com.desertcomm.ui.SadaStrings.tr(
                    "المجموعة مقفلة — الإرسال للمشرف فقط",
                    "Group locked — admins only"
                )
            )
            return
        }
        val time = nowTime()
        val msgUid = UUID.randomUUID().toString()
        val initialBadge = when {
            sendMode == SendTransportMode.SUB_NOISE_8FSK -> "♪"
            sendMode == SendTransportMode.SATELLITE_NTN -> "🛰"
            WifiDirectManager.isConnected.value -> "✓"
            BleManager.bleState.value == BleState.CONNECTED_SECURE && sessionKey != null -> "✓"
            _onlineEnabled.value && OnlineBlindRelay.isOnlineConnected.value -> "✓"
            else -> "⏳"
        }
        // إظهار الرسالة على الشاشة فوراً (0ms) بدون أي تجميد للواجهة
        if (chatId.startsWith("GRP-") && GroupAdminManager.loadRoster(
                appContext,
                chatId.trim().uppercase()
            ) == null
        ) {
            BleManager.setStatus(
                com.desertcomm.ui.SadaStrings.tr(
                    "⚠️ مجموعة قديمة بدون قائمة أعضاء موقّعة — يرجى إعادة إنشائها من المشرف",
                    "⚠️ Legacy group without signed roster — ask Admin to recreate"
                )
            )
            return
        }
        if (chatId.startsWith("GRP-") && !_groups.value.containsKey(chatId.trim().uppercase())) {
            BleManager.setStatus(
                com.desertcomm.ui.SadaStrings.tr(
                    "لم تعد عضواً في هذه المجموعة",
                    "You are no longer a member of this group"
                )
            )
            return
        }
        if (_blockedPeers.value.contains(chatId.trim().uppercase())) {
            BleManager.setStatus(
                com.desertcomm.ui.SadaStrings.tr(
                    "هذا المستخدم محظور — ألغِ الحظر أولاً للإرسال",
                    "Contact is blocked — unblock first to send"
                )
            )
            return
        }
        val isSilentSignal =
            textToSend.startsWith("WEBRTC_") || textToSend.startsWith("PTT_LIVE|") || textToSend.startsWith(
                "CALL_"
            ) || textToSend.startsWith("REACT|")
        if (!isSilentSignal && !skipLocalAppend) {
            appendMessage(
                chatId,
                ChatMessage(
                    textToSend,
                    true,
                    time,
                    initialBadge,
                    msgUid,
                    expiresAtMs = computeExpiryMs(textToSend)
                )
            )
            scheduleAutoDeleteIfExpiring(chatId, msgUid, textToSend, isMe = true)
        }

        cryptoExecutor.execute {
            diskExecutor.execute { savePeer(appContext, chatId) }
            val localId = _myId.value
            val myPubB64 = myStaticPub?.let { Base64.encodeToString(it, Base64.NO_WRAP) } ?: ""
            val tsMs = System.currentTimeMillis()
            val scopeId = chatId.trim().uppercase()
            val rawSignInput = "MSG2|v5|$localId|$scopeId|$msgUid|$tsMs|$myPubB64|$textToSend"
            val sigB64 = myStaticPriv?.let {
                NativeBridgeV3.signSenderPayload(
                    it,
                    rawSignInput.toByteArray(Charsets.UTF_8)
                )
            }?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
            val pubField = if (sigB64 != null) "$myPubB64.$sigB64" else myPubB64
            val innerPayload = "MSG2|v5|$localId|$scopeId|$msgUid|$tsMs|$pubField|$textToSend"
            val myNm = _myDisplayName.value.trim()
            if (myNm.isNotEmpty() && announcedNameTargets.add(chatId)) {
                sendControlEnvelope(appContext, chatId, "PROFILE_NAME|$myNm", sendMode)
            }
            val groupKey = if (chatId.startsWith("GRP-")) HardwareKeystore.getGroupKey(
                appContext,
                chatId
            ) else null
            val recipientPub = if (groupKey == null) HardwareKeystore.getPeerPublicKey(
                appContext,
                chatId
            ) else null
            val encryptedBody = when {
                groupKey != null -> runCatching {
                    encryptGroupMessage(appContext, chatId, groupKey, innerPayload)!!
                }.getOrElse {
                    BleManager.setStatus(
                        com.desertcomm.ui.SadaStrings.tr(
                            "فشل التشفير — تم إيقاف الإرسال لحمايتك",
                            "Encryption failed — send aborted"
                        )
                    )
                    return@execute
                }

                recipientPub != null && pqActiveTags.contains(blindDestTag(chatId)) -> runCatching {
                    val pkt = synchronized(pqActiveTags) {
                        val p = NativeBridgeV3.pqRatchetEncrypt(
                            blindDestTag(chatId),
                            padEnvelopePayload(innerPayload).toByteArray(Charsets.UTF_8)
                        )!!
                        val st = NativeBridgeV3.pqExportSession(blindDestTag(chatId))
                            ?: error("PQ export failed")
                        if (!HardwareKeystore.savePqSessionState(
                                appContext,
                                blindDestTag(chatId),
                                st
                            )
                        ) error("PQ persist failed")
                        p
                    }
                    "PQR2:" + Base64.encodeToString(pkt, Base64.NO_WRAP)
                }.getOrElse {
                    BleManager.setStatus(
                        com.desertcomm.ui.SadaStrings.tr(
                            "⚠️ تعذّر تشفير جلسة PQ — أعد المحاولة لإعادة المزامنة",
                            "⚠️ PQ session encrypt failed — retry to resync"
                        )
                    )
                    return@execute
                }

                recipientPub != null -> runCatching {
                    if (!isPqHandshakePayload(textToSend) && pqOfferedPeers.add(chatId)) {
                        val mlk =
                            NativeBridgeV3.pqGenerateMlkem768Keypair()?.takeIf { it.size == 2 }
                        val rPair = NativeBridgeV3.generateStaticKeypair()?.takeIf { it.size == 2 }
                        if (mlk != null && rPair != null && HardwareKeystore.savePendingPqKeys(
                                appContext,
                                chatId,
                                mlk[0],
                                rPair[0]
                            )
                        ) {
                            sendControlEnvelope(
                                appContext,
                                chatId,
                                "PQ_OFFER|" + Base64.encodeToString(
                                    mlk[1],
                                    Base64.NO_WRAP
                                ) + "|" + Base64.encodeToString(rPair[1], Base64.NO_WRAP),
                                sendMode
                            )
                        }
                    }
                    if (pqSuspendedPeers.contains(chatId.uppercase())) {
                        BleManager.setStatus(
                            com.desertcomm.ui.SadaStrings.tr(
                                "⚠️ تم تعليق الإرسال لحمايتك من خفض التشفير الكمي — أعد مزامنة PQ",
                                "⚠️ Send paused to prevent PQ downgrade — resync PQ in Contact Info"
                            )
                        )
                        return@execute
                    }
                    if (isStrictPqMode(appContext) && !isPqHandshakePayload(textToSend)) {
                        val q = pendingStrictPqMsgs.computeIfAbsent(chatId.uppercase()) {
                            java.util.Collections.synchronizedList(mutableListOf())
                        }
                        synchronized(q) {
                            if (q.size >= 10) q.removeAt(0)
                            q.add(textToSend to sendMode)
                        }
                        BleManager.setStatus(
                            com.desertcomm.ui.SadaStrings.tr(
                                "🔒 وضع PQ الصارم: بانتظار إتمام المصافحة الكمية قبل الإرسال",
                                "🔒 Strict PQ: waiting for PQ handshake before sending"
                            )
                        )
                        return@execute
                    }
                    val box = NativeBridgeV3.sealToRecipient(
                        recipientPub,
                        padEnvelopePayload(innerPayload).toByteArray(Charsets.UTF_8)
                    )!!
                    "BOX:" + Base64.encodeToString(box, Base64.NO_WRAP)
                }.getOrElse {
                    BleManager.setStatus(
                        com.desertcomm.ui.SadaStrings.tr(
                            "فشل التشفير — تم إيقاف الإرسال لحمايتك",
                            "Encryption failed — send aborted"
                        )
                    )
                    return@execute
                }

                else -> {
                    BleManager.setStatus(
                        com.desertcomm.ui.SadaStrings.tr(
                            "يرجى مسح QR أو لصق الكود الكامل للجهة قبل الإرسال (ممنوع التشفير بدون مفتاح المستلم)",
                            "Scan QR or paste contact's full invite code first (recipient key required)"
                        )
                    )
                    return@execute
                }
            }
            val destTag = when {
                chatId.startsWith("GRP-") -> grpDayTag(appContext, chatId)
                pqActiveTags.contains(blindDestTag(chatId)) -> pairDayTag(appContext, chatId, 0L)
                else -> blindDestTag(chatId)
            }
            val hopUid = UUID.randomUUID().toString().take(8)
            if (msgUidToHopUid.size >= 1024) {
                msgUidToHopUid.clear()
            }
            msgUidToHopUid[msgUid] = hopUid
            val dtnEnvelope = "DTN|$hopUid|$destTag|0|$encryptedBody"
            val key = bleTxKey
            val isSecure = BleManager.bleState.value == BleState.CONNECTED_SECURE && key != null
            val wfdConnected = WifiDirectManager.isConnected.value

            when (sendMode) {
                SendTransportMode.LOCAL_DIRECT -> {
                    markRelayedDtn(msgUid)
                    fun enqueueAndTriggerBle() {
                        val payload = dtnEnvelope.toByteArray(Charsets.UTF_8)
                        NativeBridgeV3.dtnEnqueueBundle(
                            payload,
                            System.currentTimeMillis(),
                            86_400_000L
                        )
                        val all = NativeBridgeV3.dtnListRelayBundles(System.currentTimeMillis())
                            ?: emptyArray()
                        diskExecutor.execute {
                            HardwareKeystore.persistDtnBundles(
                                appContext,
                                all.toList()
                            )
                        }
                        _dtnQueuedCount.value = all.size
                        // محاولة اتصال BLE فورية بالهدف أو أقرب وسيط بدون انتظار 15 ثانية
                        if (HardwareKeystore.isTorProxyEnabled(appContext)) return
                        val activeBleKey = bleTxKey
                        if (BleManager.bleState.value == BleState.CONNECTED_SECURE && activeBleKey != null && lastVerifiedBlePeerId?.let { vid -> _savedPeers.value.any { it.equals(vid, ignoreCase = true) } } == true) { flushDtnOverBle(appContext, activeBleKey); updateMessageBadgeIfPending(chatId, msgUid, "\u2713"); return }
                        val peersNow = BleManager.peers.value
                        if (peersNow.isEmpty()) BleManager.startDiscoveryAndServer(
                            appContext,
                            localId
                        )
                        val direct =
                            peersNow.firstOrNull { chatId.startsWith(it.id, ignoreCase = true) }
                                ?: peersNow.firstOrNull()
                        if (direct != null && BleManager.bleState.value != BleState.CONNECTING) {
                            BleManager.connectToDevice(appContext, direct.device)
                        }
                    }

                    if (!HardwareKeystore.isTorProxyEnabled(appContext)) WispLanMesh.broadcastDtnEnvelope(
                        dtnEnvelope
                    )
                    if (wfdConnected) {
                        WifiDirectManager.sendFrame(dtnEnvelope.toByteArray(Charsets.UTF_8))
                    }
                    val onlineReady =
                        _onlineEnabled.value && OnlineBlindRelay.isOnlineConnected.value
                    if (!onlineReady && isSecure && key != null) {
                        NativeBridge.safeSeal(key, dtnEnvelope.toByteArray(Charsets.UTF_8))
                            .onSuccess { packets ->
                                val mid = SecureRandom().nextInt()
                                val framed = packets.map { pkt ->
                                    ByteBuffer.allocate(4 + pkt.size).putInt(mid).put(pkt).array()
                                }
                                BleManager.sendPackets(framed)
                                updateMessageBadgeIfPending(chatId, msgUid, "\u2713")
                            }
                    }
                    if (onlineReady) {
                        val needAckRetry =
                            !textToSend.startsWith("WEBRTC_") && !textToSend.startsWith("PTT_LIVE|") && !textToSend.startsWith(
                                "ACK|"
                            ) && !chatId.startsWith("GRP-")
                        if (needAckRetry) scheduleDeliveryRetry(
                            chatId,
                            msgUid,
                            destTag,
                            dtnEnvelope
                        )
                        OnlineBlindRelay.publishEnvelope(destTag, dtnEnvelope) { ok ->
                            if (ok) {
                                updateMessageBadgeIfPending(chatId, msgUid, "✓")
                            } else {
                                cryptoExecutor.execute { enqueueAndTriggerBle() }
                            }
                        }
                    }
                    if (!wfdConnected && !(isSecure && key != null) && !onlineReady) {
                        enqueueAndTriggerBle()
                    }
                }

                SendTransportMode.SUB_NOISE_8FSK -> {
                    SubNoiseAudioModem.transmitTextOverAudio(dtnEnvelope.toByteArray(Charsets.UTF_8))
                        .onFailure { err -> BleManager.setStatus("فشل 8-FSK: ${err.message}") }
                }

                SendTransportMode.SATELLITE_NTN -> {
                    SatelliteNtnManager.sendEncryptedBurst(
                        appContext,
                        dtnEnvelope.toByteArray(Charsets.UTF_8)
                    )
                        .onSuccess { info -> BleManager.setStatus(info) }
                        .onFailure { err ->
                            BleManager.setStatus(
                                err.message ?: "Satellite غير متاح"
                            )
                        }
                }

                SendTransportMode.TACTICAL_RADIO -> {
                    BleManager.setStatus("بانتظار ربط قطعة LoRa/VHF")
                }
            }
        }
    }

    fun refreshOnlineSubscriptions(context: Context) {
        val localId = _myId.value
        if (!localId.startsWith("DC-")) return
        val tags = mutableListOf(blindDestTag(localId))
        _groups.value.keys.forEach {
            tags.add(grpDayTag(context, it, 0L))
            tags.add(grpDayTag(context, it, -1L))
            tags.add(grpDayTag(context, it, 1L))
        }
        allKnownPairPeers(context).take(128).forEach { p ->
            tags.add(pairDayTag(context, p, 0L))
            tags.add(pairDayTag(context, p, -1L))
            tags.add(pairDayTag(context, p, 1L))
        }
        OnlineBlindRelay.configureAndStart(
            HardwareKeystore.getRelayServerUrl(context),
            tags,
            _onlineEnabled.value
        )
    }

    fun setOnlineRelayEnabled(context: Context, enabled: Boolean) {
        _onlineEnabled.value = enabled
        HardwareKeystore.setOnlineRelayEnabled(context, enabled)
        refreshOnlineSubscriptions(context)
    }

    private fun distributeMyGroupSenderKey(
        ctx: Context,
        gid: String,
        epoch: Int,
        stateBytes: ByteArray
    ) {
        val roster = GroupAdminManager.loadRoster(ctx, gid) ?: return
        if (roster.epoch != epoch) return
        val b64 = Base64.encodeToString(stateBytes, Base64.NO_WRAP)
        roster.members.forEach { m ->
            val pid = m.id.uppercase()
            if (pid != _myId.value.uppercase() && !_blockedPeers.value.contains(pid)) {
                val keyTag = "$gid|$epoch|$pid"
                if (distributedGrpKeys.add(keyTag)) {
                    sendControlEnvelope(
                        ctx,
                        pid,
                        "GRP_SK|$gid|$epoch|$b64",
                        SendTransportMode.LOCAL_DIRECT
                    )
                }
            }
        }
    }

    private val groupChainLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()
    private fun groupLock(gid: String): Any =
        groupChainLocks.computeIfAbsent(gid.trim().uppercase()) { Any() }

    private fun encryptGroupMessage(
        ctx: Context,
        groupId: String,
        groupKey: ByteArray,
        innerPayload: String
    ): String? {
        val gid = groupId.trim().uppercase()
        return synchronized(groupLock(gid)) {
            val epoch = HardwareKeystore.getGroupEpoch(ctx, gid)
            var prev = HardwareKeystore.loadGroupChainState(ctx, gid, epoch, "SELF")
            if (prev == null) {
                prev = initDeterministicGroupState(ctx, gid, epoch) ?: return@synchronized null
                HardwareKeystore.saveGroupChainState(ctx, gid, epoch, "SELF", prev)
            }
            distributeMyGroupSenderKey(ctx, gid, epoch, prev)
            val res = NativeBridgeV3.grpRatchetEncrypt(
                gid,
                _myId.value,
                groupKey,
                epoch,
                prev,
                innerPayload.toByteArray(Charsets.UTF_8)
            ) ?: return@synchronized null
            if (res.size < 4) return@synchronized null
            val stLen = ByteBuffer.wrap(res, 0, 4).int
            if (stLen <= 0 || 4 + stLen >= res.size) return@synchronized null
            val newState = res.copyOfRange(4, 4 + stLen)
            val pkt = res.copyOfRange(4 + stLen, res.size)
            if (!HardwareKeystore.saveGroupChainState(
                    ctx,
                    gid,
                    epoch,
                    "SELF",
                    newState
                )
            ) return@synchronized null
            "GRP2:" + Base64.encodeToString(pkt, Base64.NO_WRAP)
        }
    }

    private fun decryptGroupMessageTentative(
        ctx: Context,
        groupId: String,
        groupKey: ByteArray,
        b64Pkt: String
    ): Triple<String, String, ByteArray>? {
        val gid = groupId.trim().uppercase()
        val pkt = runCatching { Base64.decode(b64Pkt, Base64.NO_WRAP) }.getOrNull() ?: return null
        if (pkt.size < 44) return null
        val epoch = HardwareKeystore.getGroupEpoch(ctx, gid)
        val stag = NativeBridgeV3.grpPeekSenderTag(gid, groupKey, pkt) ?: return null
        val stagHex = stag.joinToString("") { "%02x".format(it) }
        val prev = HardwareKeystore.loadGroupChainState(ctx, gid, epoch, stagHex) ?: return null
        val res = NativeBridgeV3.grpRatchetDecrypt(gid, groupKey, epoch, prev, pkt) ?: return null
        if (res.size < 4) return null
        val stLen = ByteBuffer.wrap(res, 0, 4).int
        if (stLen <= 0 || 4 + stLen > res.size) return null
        val newState = res.copyOfRange(4, 4 + stLen)
        val pt = res.copyOfRange(4 + stLen, res.size)
        return Triple(String(pt, Charsets.UTF_8), stagHex, newState)
    }

    fun rotateGroupKey(context: Context, groupId: String): Int {
        val gid = groupId.trim().uppercase()
        val priv = myStaticPriv ?: return -1
        val current = GroupAdminManager.loadRoster(context, gid) ?: return -1
        if (!current.adminId.equals(_myId.value, ignoreCase = true)) return -1
        val newKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
        if (current.epoch >= 1_000_000) return -1;
        val newEpoch = current.epoch + 1
        val newRoster = GroupAdminManager.createSignedRoster(
            priv,
            gid,
            current.name,
            newEpoch,
            current.adminId,
            current.members,
            GroupAdminManager.sha256B64(newKey)
        ) ?: return -1
        if (!GroupAdminManager.saveRoster(context, newRoster)) return -1
        GroupAdminManager.clearSenderTagOwners(context, gid)
        HardwareKeystore.rotateGroupKey(context, gid, newKey, newEpoch); refreshOnlineSubscriptions(
            context
        )
        distributedGrpKeys.removeIf { it.startsWith("$gid|") }
        pushGroupWelcomeToMembers(context, newRoster, newKey)
        return newEpoch
    }

    fun resolveDisplayName(id: String): String {
        val k = id.trim().uppercase()
        return _nicknames.value[k]?.takeIf { it.isNotBlank() }
            ?: _groups.value[k]?.takeIf { it.isNotBlank() }
            ?: _peerProfileNames.value[k]?.takeIf { it.isNotBlank() }?.let { "$it (${k.take(10)})" }
            ?: id
    }

    fun resetAndResyncPqSession(context: Context, peerId: String) {
        val pid = peerId.trim().uppercase()
        if (pid.startsWith("GRP-")) return
        cryptoExecutor.execute {
            val tag = blindDestTag(pid)
            pqActiveTags.remove(tag)
            pqOfferedPeers.remove(pid)
            NativeBridgeV3.pqRemoveSession(tag)
            HardwareKeystore.clearPqSessionState(context, tag)
            HardwareKeystore.clearPendingPqKeys(context, pid)
            val mlk = NativeBridgeV3.pqGenerateMlkem768Keypair()?.takeIf { it.size == 2 }
            val rPair = NativeBridgeV3.generateStaticKeypair()?.takeIf { it.size == 2 }
            if (mlk != null && rPair != null && HardwareKeystore.savePendingPqKeys(
                    context,
                    pid,
                    mlk[0],
                    rPair[0]
                )
            ) {
                pqSuspendedPeers.remove(pid.uppercase())
                val offer = "PQ_OFFER|" + Base64.encodeToString(
                    mlk[1],
                    Base64.NO_WRAP
                ) + "|" + Base64.encodeToString(rPair[1], Base64.NO_WRAP) + "|FORCE"
                sendControlEnvelope(context, pid, offer, SendTransportMode.LOCAL_DIRECT)
            }
            OnlineBlindRelay.refreshSubscriptionsAndKeepAlive()
            BleManager.setStatus(
                com.desertcomm.ui.SadaStrings.tr(
                    "🔄 تمت إعادة مزامنة التشفير تلقائياً",
                    "🔄 Encryption resynced"
                )
            )
        }
    }

    fun setMyDisplayName(context: Context, rawName: String) {
        val clean = rawName.trim().take(40)
        HardwareKeystore.setMyDisplayName(context, clean)
        _myDisplayName.value = clean
        announcedNameTargets.clear()
        if (clean.isNotEmpty()) {
            val targets = (_savedPeers.value + _groups.value.keys).distinct()
            targets.forEach { t ->
                sendControlEnvelope(
                    context,
                    t,
                    "PROFILE_NAME|$clean",
                    SendTransportMode.LOCAL_DIRECT
                )
            }
        }
    }

    fun unhideChat(context: Context, chatId: String) {
        _hiddenChats.value = HardwareKeystore.unhideChat(context, chatId)
    }

    fun clearChatHistory(context: Context, chatId: String) {
        mainHandler.post {
            val map = _conversations.value.toMutableMap()
            map[chatId]?.forEach { m -> deleteMediaFilesForText(context, m.text) }
            map[chatId] = emptyList()
            _conversations.value = map
            persistHistoryToDisk(context, map)
        }
    }

    fun deleteChatKeepContact(context: Context, chatId: String) {
        mainHandler.post {
            val map = _conversations.value.toMutableMap()
            map[chatId]?.forEach { m -> deleteMediaFilesForText(context, m.text) }
            map.remove(chatId)
            _conversations.value = map
            _hiddenChats.value = HardwareKeystore.hideChatFromList(context, chatId)
            persistHistoryToDisk(context, map)
        }
    }

    fun removeContactPermanently(context: Context, chatId: String) {
        mainHandler.post {
            val map = _conversations.value.toMutableMap()
            map[chatId]?.forEach { m -> deleteMediaFilesForText(context, m.text) }
            map.remove(chatId)
            _conversations.value = map
            _savedPeers.value = HardwareKeystore.removeSavedPeer(context, chatId)
            _hiddenChats.value = HardwareKeystore.unhideChat(context, chatId)
            persistHistoryToDisk(context, map)
        }
    }

    fun leaveGroup(context: Context, groupId: String, sendMode: SendTransportMode) {
        val gid = groupId.trim().uppercase()
        val label = _myDisplayName.value.ifBlank { _myId.value.take(11) }
        sendControlEnvelope(context, gid, "GRP_LEAVE|$label", sendMode)
        mainHandler.postDelayed({
            val map = _conversations.value.toMutableMap()
            map[gid]?.forEach { m -> deleteMediaFilesForText(context, m.text) }
            map.remove(gid)
            _conversations.value = map
            GroupAdminManager.removeRoster(context, gid); _groups.value =
            HardwareKeystore.removeGroup(context, gid)
            _savedPeers.value = HardwareKeystore.removeSavedPeer(context, gid)
            persistHistoryToDisk(context, map)
            refreshOnlineSubscriptions(context)
        }, 600L)
    }

    private fun buildMemberInfo(context: Context, memberId: String): GroupMemberInfo? {
        val id = memberId.trim().uppercase()
        if (id.equals(_myId.value, ignoreCase = true)) {
            val xp = myStaticPub ?: return null
            val ep = myStaticEdPub ?: return null
            return GroupMemberInfo(
                id,
                Base64.encodeToString(xp, Base64.NO_WRAP),
                Base64.encodeToString(ep, Base64.NO_WRAP)
            )
        }
        val xp = HardwareKeystore.getPeerPublicKey(context, id) ?: return null
        val edB64 =
            context.getSharedPreferences("farlo_ed_pins", Context.MODE_PRIVATE).getString(id, null)
                ?: return null
        return GroupMemberInfo(id, Base64.encodeToString(xp, Base64.NO_WRAP), edB64)
    }

    private fun pushGroupWelcomeToMembers(
        context: Context,
        roster: SignedGroupRoster,
        groupKey: ByteArray
    ) {
        var mySt =
            HardwareKeystore.loadGroupChainState(context, roster.groupId, roster.epoch, "SELF")
        if (mySt == null) {
            mySt = initDeterministicGroupState(context, roster.groupId, roster.epoch) ?: return
            if (!HardwareKeystore.saveGroupChainState(
                    context,
                    roster.groupId,
                    roster.epoch,
                    "SELF",
                    mySt
                )
            ) return
        }
        val gkB64 = Base64.encodeToString(groupKey, Base64.NO_WRAP)
        val rB64 = Base64.encodeToString(
            GroupAdminManager.toJson(roster).toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP
        )
        val stB64 = Base64.encodeToString(mySt, Base64.NO_WRAP)
        val payload = "GRP_WELCOME|$gkB64|$rB64|$stB64"
        roster.members.forEach { m ->
            if (!m.id.equals(
                    _myId.value,
                    ignoreCase = true
                ) && !_blockedPeers.value.contains(m.id.uppercase())
            ) {
                cryptoExecutor.execute {
                    if (!pqActiveTags.contains(blindDestTag(m.id))) {
                        val q = pendingGroupWelcomes.computeIfAbsent(m.id.uppercase()) {
                            java.util.Collections.synchronizedList(mutableListOf())
                        }
                        synchronized(q) {
                            if (!q.contains(payload)) {
                                if (q.size >= 10) q.removeAt(0); q.add(payload)
                            }
                        }
                        if (pqOfferedPeers.add(m.id.uppercase())) {
                            val mlk =
                                NativeBridgeV3.pqGenerateMlkem768Keypair()?.takeIf { it.size == 2 }
                            val rPair =
                                NativeBridgeV3.generateStaticKeypair()?.takeIf { it.size == 2 }
                            if (mlk != null && rPair != null && HardwareKeystore.savePendingPqKeys(
                                    context,
                                    m.id,
                                    mlk[0],
                                    rPair[0]
                                )
                            ) {
                                sendControlEnvelope(
                                    context,
                                    m.id,
                                    "PQ_OFFER|" + Base64.encodeToString(
                                        mlk[1],
                                        Base64.NO_WRAP
                                    ) + "|" + Base64.encodeToString(rPair[1], Base64.NO_WRAP),
                                    SendTransportMode.LOCAL_DIRECT
                                )
                            }
                        }
                        BleManager.setStatus(
                            com.desertcomm.ui.SadaStrings.tr(
                                "جاري تأسيس جلسة PQ قبل إرسال مفتاح المجموعة إلى " + m.id,
                                "Establishing PQ session before sending group key to " + m.id
                            )
                        )
                        return@execute
                    }
                    sendControlEnvelope(context, m.id, payload, SendTransportMode.LOCAL_DIRECT)
                    // retry handled cleanly by sendControlEnvelope on !ok
                }
            }
        }
    }

    fun createGroup(context: Context, groupName: String): String {
        val priv = myStaticPriv ?: return ""
        val myInfo = buildMemberInfo(context, _myId.value) ?: return ""
        val gid =
            "GRP-" + com.desertcomm.p2p.NostrCrypto.sha256Hex("FARLO-GRP|${_myId.value.uppercase()}|${UUID.randomUUID()}")
                .take(16).uppercase()
        val cleanName = groupName.trim().ifEmpty { gid }
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val roster = GroupAdminManager.createSignedRoster(
            priv,
            gid,
            cleanName,
            1,
            _myId.value,
            listOf(myInfo),
            GroupAdminManager.sha256B64(key)
        ) ?: return ""
        if (!GroupAdminManager.saveRoster(context, roster)) return ""
        _groups.value = HardwareKeystore.saveGroup(context, gid, cleanName, key)
        HardwareKeystore.rotateGroupKey(context, gid, key, 1)
        _nicknames.value = HardwareKeystore.setPeerNickname(context, gid, cleanName)
        initDeterministicGroupState(context, gid, 1)?.let {
            HardwareKeystore.saveGroupChainState(
                context,
                gid,
                1,
                "SELF",
                it
            )
        }
        refreshOnlineSubscriptions(context)
        return gid
    }

    fun addMemberToGroup(
        context: Context,
        groupId: String,
        memberId: String,
        shareHistory: Boolean = false
    ): Boolean {
        val gid = groupId.trim().uppercase()
        val priv = myStaticPriv ?: return false
        val current = GroupAdminManager.loadRoster(context, gid) ?: return false
        if (!current.adminId.equals(_myId.value, ignoreCase = true)) return false
        val newMem = buildMemberInfo(context, memberId) ?: return false
        if (current.members.any { it.id.equals(newMem.id, ignoreCase = true) }) return true
        if (current.epoch >= 1_000_000) return false;
        val newEpoch = current.epoch + 1
        val newKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val newMembers = (current.members + newMem).distinctBy { it.id.uppercase() }
        val newRoster = GroupAdminManager.createSignedRoster(
            priv,
            gid,
            current.name,
            newEpoch,
            current.adminId,
            newMembers,
            GroupAdminManager.sha256B64(newKey)
        ) ?: return false
        if (!GroupAdminManager.saveRoster(context, newRoster)) return false
        GroupAdminManager.clearSenderTagOwners(context, gid)
        HardwareKeystore.rotateGroupKey(context, gid, newKey, newEpoch); refreshOnlineSubscriptions(
            context
        )
        distributedGrpKeys.removeIf { it.startsWith("$gid|") }
        pushGroupWelcomeToMembers(context, newRoster, newKey)
        val addedLabel = resolveDisplayName(newMem.id)
        appendMessage(
            gid,
            ChatMessage(
                "➕ " + com.desertcomm.ui.SadaStrings.tr(
                    "تمت إضافة $addedLabel إلى المجموعة",
                    "$addedLabel was added to the group"
                ), isMe = false, timeText = nowTime()
            )
        )
        mainHandler.postDelayed({
            cryptoExecutor.execute {
                sendControlEnvelope(
                    context,
                    gid,
                    "GRP_ADDED|${newMem.id}",
                    SendTransportMode.LOCAL_DIRECT
                )
            }
        }, 1_200L)
        if (shareHistory) {
            val recent = (_conversations.value[gid] ?: emptyList())
                .filter {
                    it.expiresAtMs == 0L && !it.text.startsWith("EXP|") && !it.text.startsWith(
                        "GRP_"
                    ) && !it.text.startsWith("PROFILE_NAME|")
                }
                .takeLast(50)
            if (recent.isNotEmpty()) {
                val arr = org.json.JSONArray()
                recent.forEach { m ->
                    val o = org.json.JSONObject()
                    o.put(
                        "t",
                        if (m.isMe) "${resolveDisplayName(_myId.value)}:\n${m.text}" else m.text
                    )
                    o.put("tm", m.timeText)
                    o.put("u", m.uid)
                    arr.put(o)
                }
                val hB64 = Base64.encodeToString(
                    arr.toString().toByteArray(Charsets.UTF_8),
                    Base64.NO_WRAP
                )
                mainHandler.postDelayed({
                    cryptoExecutor.execute {
                        sendControlEnvelope(
                            context,
                            newMem.id,
                            "GRP_HIST|$gid|$hB64",
                            SendTransportMode.LOCAL_DIRECT
                        )
                    }
                }, 2_000L)
            }
        }
        return true
    }

    fun removeMemberFromGroup(
        context: Context,
        groupId: String,
        memberId: String,
        notifyRemoved: Boolean = true
    ): Boolean {
        val gid = groupId.trim().uppercase()
        val priv = myStaticPriv ?: return false
        val current = GroupAdminManager.loadRoster(context, gid) ?: return false
        if (!current.adminId.equals(_myId.value, ignoreCase = true)) return false
        if (memberId.equals(current.adminId, ignoreCase = true)) return false
        val remaining = current.members.filterNot { it.id.equals(memberId, ignoreCase = true) }
        if (remaining.size == current.members.size) return false
        if (current.epoch >= 1_000_000) return false;
        val newEpoch = current.epoch + 1
        val newKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val newRoster = GroupAdminManager.createSignedRoster(
            priv,
            gid,
            current.name,
            newEpoch,
            current.adminId,
            remaining,
            GroupAdminManager.sha256B64(newKey)
        ) ?: return false
        if (!GroupAdminManager.saveRoster(context, newRoster)) return false
        GroupAdminManager.clearSenderTagOwners(context, gid)
        HardwareKeystore.rotateGroupKey(context, gid, newKey, newEpoch); refreshOnlineSubscriptions(
            context
        )
        distributedGrpKeys.removeIf { it.startsWith("$gid|") }
        pushGroupWelcomeToMembers(context, newRoster, newKey)
        if (notifyRemoved) sendControlEnvelope(
            context,
            memberId,
            "GRP_KICKED|$gid|${current.name}|$newEpoch",
            SendTransportMode.LOCAL_DIRECT
        )
        return true
    }


    fun joinGroupFromCode(context: Context, rawCode: String): String? {
        if (!rawCode.startsWith("GRP|")) return null
        // F4: Unrostered QR codes lack Admin Ed25519 signature; require direct Admin invite via GRP_WELCOME
        BleManager.setStatus(
            com.desertcomm.ui.SadaStrings.tr(
                "⚠️ دعوة QR للمجموعات معطّلة لأمان التشفير — اطلب من المشرف إضافتك مباشرة من قائمة الأعضاء",
                "⚠️ Group QR join disabled for security — ask the Admin to add you directly"
            )
        )
        return null
    }


    fun markChatRead(context: Context, chatId: String) {
        currentOpenChatId = chatId
        mainHandler.post {
            val map = _unreadCounts.value.toMutableMap()
            val removedKeys = map.keys.filter { it.equals(chatId, ignoreCase = true) }
            removedKeys.forEach { map.remove(it) }
            if (removedKeys.isNotEmpty()) {
                _unreadCounts.value = map
            }
        }
        runCatching {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.cancel(chatId.hashCode())
        }
        val clean = chatId.trim().uppercase()
        if (clean.startsWith("DC-")) {
            sendPresenceHeartbeat(context, clean)
            if (v6CapablePeers.contains(clean) && HardwareKeystore.isReadReceiptsEnabled(context)) {
                val msgs =
                    _conversations.value[chatId] ?: _conversations.value[clean] ?: emptyList()
                val toRead = msgs.takeLast(30).filter { m ->
                    !m.isMe &&
                        !m.text.startsWith("VOICE:") &&
                        !m.text.startsWith("PTT:") &&
                        !m.text.startsWith("HDVOICE|") &&
                        !m.text.startsWith("FILE|") &&
                        !m.text.startsWith("VIDEO|") &&
                        sentReadUids.add("$clean|${m.uid}")
                }.map { it.uid }
                if (toRead.isNotEmpty()) {
                    sendControlEnvelope(
                        context,
                        clean,
                        "READ|" + toRead.joinToString(","),
                        SendTransportMode.LOCAL_DIRECT
                    )
                }
            }
        }
    }

    fun clearOpenChat() {
        currentOpenChatId = null
    }

    fun setBlocked(context: Context, peerId: String, blocked: Boolean) {
        _blockedPeers.value = HardwareKeystore.setPeerBlocked(context, peerId, blocked)
    }

    fun deleteConversation(context: Context, chatId: String) {
        mainHandler.post {
            val map = _conversations.value.toMutableMap()
            map[chatId]?.forEach { m -> deleteMediaFilesForText(context, m.text) }
            map.remove(chatId)
            _conversations.value = map
            _savedPeers.value = HardwareKeystore.removeSavedPeer(context, chatId)
            if (chatId.startsWith("GRP-")) {
                _groups.value = HardwareKeystore.removeGroup(context, chatId)
                GroupAdminManager.removeRoster(context, chatId)
            }
            persistHistoryToDisk(context, map)
        }
    }

    fun editSentMessage(
        context: Context,
        chatId: String,
        msgUid: String,
        newText: String,
        sendMode: SendTransportMode
    ) {
        val clean = newText.trim()
        if (clean.isEmpty()) return
        mainHandler.post {
            val map = _conversations.value.toMutableMap()
            val list = map[chatId]?.map { m ->
                if (m.uid == msgUid) m.copy(text = clean, statusBadge = "معدّلة") else m
            } ?: return@post
            map[chatId] = list
            _conversations.value = map
            persistHistoryToDisk(context, map)
        }
        if (!chatId.startsWith("GRP-")) sendControlEnvelope(
            context,
            chatId,
            "EDIT|$msgUid|$clean",
            sendMode
        )
    }

    private fun deleteLocalMessage(chatId: String, msgUid: String, expectedIsMe: Boolean? = null) {
        mainHandler.post {
            val map = _conversations.value.toMutableMap()
            map[chatId]?.filter { it.uid == msgUid && (expectedIsMe == null || it.isMe == expectedIsMe) }
                ?.forEach { m -> appCtxRef?.let { deleteMediaFilesForText(it, m.text) } }
            val list =
                map[chatId]?.filterNot { it.uid == msgUid && (expectedIsMe == null || it.isMe == expectedIsMe) }
                    ?: return@post
            map[chatId] = list
            _conversations.value = map
            appCtxRef?.let { persistHistoryToDisk(it, map) }
        }
    }

    fun deleteMessage(
        context: Context,
        chatId: String,
        msgUid: String,
        sendMode: SendTransportMode,
        notifyPeer: Boolean
    ) {
        mainHandler.post {
            val map = _conversations.value.toMutableMap()
            map[chatId]?.filter { it.uid == msgUid }
                ?.forEach { m -> appCtxRef?.let { deleteMediaFilesForText(it, m.text) } }
            val list = map[chatId]?.filterNot { it.uid == msgUid } ?: return@post
            map[chatId] = list
            _conversations.value = map
            persistHistoryToDisk(context, map)
        }
        if (notifyPeer && !chatId.startsWith("GRP-")) {
            sendControlEnvelope(context, chatId, "DEL|$msgUid", sendMode)
        }
    }

    private fun applyRemoteEdit(chatId: String, msgUid: String, newText: String) {
        mainHandler.post {
            val map = _conversations.value.toMutableMap()
            val list = map[chatId]?.map { m ->
                if (m.uid == msgUid && !m.isMe) m.copy(
                    text = newText,
                    statusBadge = "معدّلة"
                ) else m
            } ?: return@post
            map[chatId] = list
            _conversations.value = map
            appCtxRef?.let { persistHistoryToDisk(it, map) }
        }
    }

    private fun updateMessageBadgeIfPending(chatId: String, msgUid: String, badge: String) {
        mainHandler.post {
            val map = _conversations.value.toMutableMap()
            val list = map[chatId]?.map { m ->
                if (m.uid == msgUid && m.statusBadge == "⏳") m.copy(statusBadge = badge) else m
            } ?: return@post
            map[chatId] = list
            _conversations.value = map
        }
    }

    private fun applyDeliveryAck(chatId: String, msgUid: String) {
        mainHandler.post {
            val map = _conversations.value.toMutableMap()
            val list = map[chatId]?.map { m ->
                if (m.uid == msgUid && m.statusBadge != "✓✓R") m.copy(statusBadge = "✓✓") else m
            } ?: return@post
            map[chatId] = list
            _conversations.value = map
            appCtxRef?.let { persistHistoryToDisk(it, map) }
        }
    }

    private fun applyRemoteDelete(chatId: String, msgUid: String) {
        mainHandler.post {
            val map = _conversations.value.toMutableMap()
            map[chatId]?.filter { it.uid == msgUid && !it.isMe }
                ?.forEach { m -> appCtxRef?.let { deleteMediaFilesForText(it, m.text) } }
            val list = map[chatId]?.filterNot { it.uid == msgUid && !it.isMe } ?: return@post
            map[chatId] = list
            _conversations.value = map
            appCtxRef?.let { persistHistoryToDisk(it, map) }
        }
    }

    private fun sendControlEnvelope(
        appContext: Context,
        chatId: String,
        controlBody: String,
        sendMode: SendTransportMode
    ) {
        cryptoExecutor.execute {
            val localId = _myId.value
            val myPubB64 = myStaticPub?.let { Base64.encodeToString(it, Base64.NO_WRAP) } ?: ""
            val ctrlUid = UUID.randomUUID().toString()
            val ctrlTs = System.currentTimeMillis()
            val ctrlScope = chatId.trim().uppercase()
            val rawCtrl = "MSG2|v5|$localId|$ctrlScope|$ctrlUid|$ctrlTs|$myPubB64|$controlBody"
            val ctrlSig = myStaticPriv?.let {
                NativeBridgeV3.signSenderPayload(
                    it,
                    rawCtrl.toByteArray(Charsets.UTF_8)
                )
            }?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
            val ctrlPub = if (ctrlSig != null) "$myPubB64.$ctrlSig" else myPubB64
            val innerPayload = "MSG2|v5|$localId|$ctrlScope|$ctrlUid|$ctrlTs|$ctrlPub|$controlBody"
            val groupKey = if (chatId.startsWith("GRP-")) HardwareKeystore.getGroupKey(
                appContext,
                chatId
            ) else null
            val recipientPub = if (groupKey == null) HardwareKeystore.getPeerPublicKey(
                appContext,
                chatId
            ) else null

            val encryptedBody = when {
                groupKey != null -> runCatching {
                    encryptGroupMessage(appContext, chatId, groupKey, innerPayload)!!
                }.getOrElse { return@execute }

                recipientPub != null && pqActiveTags.contains(blindDestTag(chatId)) && !controlBody.startsWith(
                    "PQ_"
                ) -> runCatching {
                    val pkt = synchronized(pqActiveTags) {
                        val p = NativeBridgeV3.pqRatchetEncrypt(
                            blindDestTag(chatId),
                            padEnvelopePayload(innerPayload).toByteArray(Charsets.UTF_8)
                        )!!
                        val st = NativeBridgeV3.pqExportSession(blindDestTag(chatId))
                            ?: error("PQ export failed")
                        if (!HardwareKeystore.savePqSessionState(
                                appContext,
                                blindDestTag(chatId),
                                st
                            )
                        ) error("PQ persist failed")
                        p
                    }
                    "PQR2:" + Base64.encodeToString(pkt, Base64.NO_WRAP)
                }.getOrElse { return@execute }

                recipientPub != null -> runCatching {
                    if (controlBody.startsWith("GRP_WELCOME|") || controlBody.startsWith("GRP_SK|") || controlBody.startsWith(
                            "GRP_HIST|"
                        )
                    ) {
                        val q = pendingGroupWelcomes.computeIfAbsent(chatId.uppercase()) {
                            java.util.Collections.synchronizedList(mutableListOf())
                        }
                        synchronized(q) {
                            if (!q.contains(controlBody)) {
                                if (q.size >= 16) q.removeAt(0); q.add(controlBody)
                            }
                        }
                        if (pqOfferedPeers.add(chatId.uppercase())) {
                            val mlk =
                                NativeBridgeV3.pqGenerateMlkem768Keypair()?.takeIf { it.size == 2 }
                            val rPair =
                                NativeBridgeV3.generateStaticKeypair()?.takeIf { it.size == 2 }
                            if (mlk != null && rPair != null && HardwareKeystore.savePendingPqKeys(
                                    appContext,
                                    chatId,
                                    mlk[0],
                                    rPair[0]
                                )
                            ) {
                                sendControlEnvelope(
                                    appContext,
                                    chatId,
                                    "PQ_OFFER|" + Base64.encodeToString(
                                        mlk[1],
                                        Base64.NO_WRAP
                                    ) + "|" + Base64.encodeToString(rPair[1], Base64.NO_WRAP),
                                    SendTransportMode.LOCAL_DIRECT
                                )
                            }
                        }
                        return@execute
                    }
                    if (pqSuspendedPeers.contains(chatId.uppercase())) {
                        BleManager.setStatus(
                            com.desertcomm.ui.SadaStrings.tr(
                                "⚠️ تم تعليق الإرسال لحمايتك من خفض التشفير الكمي — أعد مزامنة PQ",
                                "⚠️ Send paused to prevent PQ downgrade — resync PQ in Contact Info"
                            )
                        )
                        return@execute
                    }
                    val isPqHandshake = controlBody == "PQ_RESET" || controlBody.startsWith("PQ_OFFER|") || controlBody.startsWith("PQ_ACCEPT|"); if (isStrictPqMode(appContext) && !isPqHandshake) return@execute
                        val box = NativeBridgeV3.sealToRecipient(
                        recipientPub,
                        padEnvelopePayload(innerPayload).toByteArray(Charsets.UTF_8)
                    )!!
                    "BOX:" + Base64.encodeToString(box, Base64.NO_WRAP)
                }.getOrElse { return@execute }

                else -> return@execute
            }

            val destTag = when {
                chatId.startsWith("GRP-") -> grpDayTag(appContext, chatId)
                pqActiveTags.contains(blindDestTag(chatId)) -> pairDayTag(appContext, chatId, 0L)
                else -> blindDestTag(chatId)
            }
            val dtnEnvelope =
                "DTN|${UUID.randomUUID().toString().take(8)}|$destTag|0|$encryptedBody"
            val isImportantCtrl =
                controlBody.startsWith("GRP_WELCOME|") || controlBody.startsWith("GRP_KICKED|") || controlBody.startsWith(
                    "GRP_SK|"
                ) || controlBody.startsWith("GRP_HIST|") || controlBody.startsWith("PQ_OFFER|") || controlBody.startsWith(
                    "PQ_ACCEPT|"
                ) || controlBody.startsWith("GRP_LEAVE|") || controlBody.startsWith("GRP_ACK|")

            fun enqueueControlToDtn() {
                if (!isImportantCtrl) return
                NativeBridgeV3.dtnEnqueueBundle(
                    dtnEnvelope.toByteArray(Charsets.UTF_8),
                    System.currentTimeMillis(),
                    86_400_000L
                )
                val all =
                    NativeBridgeV3.dtnListRelayBundles(System.currentTimeMillis()) ?: emptyArray()
                HardwareKeystore.persistDtnBundles(appContext, all.toList())
                _dtnQueuedCount.value = all.size
            }

            val onlineReady = _onlineEnabled.value && OnlineBlindRelay.isOnlineConnected.value
            if (onlineReady) {
                OnlineBlindRelay.publishEnvelope(destTag, dtnEnvelope) { ok ->
                    if (!ok && isImportantCtrl) {
                        mainHandler.postDelayed({
                            OnlineBlindRelay.publishEnvelope(destTag, dtnEnvelope) { ok2 ->
                                if (!ok2) cryptoExecutor.execute { enqueueControlToDtn() }
                            }
                        }, 3_000L)
                    }
                }
                return@execute
            }

            // Off-grid path only when Internet is NOT connected
            if (!HardwareKeystore.isTorProxyEnabled(appContext)) WispLanMesh.broadcastDtnEnvelope(
                dtnEnvelope
            )
            val key = bleTxKey
            val isSecure = BleManager.bleState.value == BleState.CONNECTED_SECURE && key != null
            if (WifiDirectManager.isConnected.value) {
                WifiDirectManager.sendFrame(dtnEnvelope.toByteArray(Charsets.UTF_8))
            } else if (isSecure && key != null) {
                NativeBridge.safeSeal(key, dtnEnvelope.toByteArray(Charsets.UTF_8))
                    .onSuccess { packets ->
                        val mid = SecureRandom().nextInt()
                        val framed = packets.map { pkt ->
                            ByteBuffer.allocate(4 + pkt.size).putInt(mid).put(pkt).array()
                        }
                        BleManager.sendPackets(framed)
                    }
            } else {
                enqueueControlToDtn()
            }
        }
    }

    fun savePeer(context: Context, peerId: String) {
        val prev = _savedPeers.value
        val updated = HardwareKeystore.savePeerId(context, peerId)
        _savedPeers.value = updated
        if (updated.size != prev.size) refreshOnlineSubscriptions(context)
    }

    fun setNickname(context: Context, peerId: String, nickname: String) {
        val cleanGn = nickname.trim().take(48)
        if (peerId.startsWith("GRP-") && cleanGn.isNotEmpty() && GroupAdminManager.isAdmin(
                context,
                peerId,
                _myId.value
            )
        ) {
            HardwareKeystore.getGroupKey(context, peerId)?.let { gk ->
                _groups.value = HardwareKeystore.saveGroup(context, peerId, cleanGn, gk)
            }
            sendControlEnvelope(
                context,
                peerId,
                "GRP_NAME|$cleanGn",
                SendTransportMode.LOCAL_DIRECT
            )
        }
        _nicknames.value = HardwareKeystore.setPeerNickname(context, peerId, nickname)
    }

    private val _lockedGroups = MutableStateFlow<Set<String>>(emptySet())
    val lockedGroups: StateFlow<Set<String>> = _lockedGroups
    private var lockedGroupsLoaded = false
    fun isGroupLocked(context: Context, gid: String): Boolean {
        if (!lockedGroupsLoaded) {
            val st = com.desertcomm.security.EncryptedMetadataStore.getStringSet(
                context.getSharedPreferences(
                    "desertcomm_secure_prefs",
                    Context.MODE_PRIVATE
                ), "locked_groups"
            )
            _lockedGroups.value = st.map { it.uppercase() }.toSet()
            lockedGroupsLoaded = true
        }
        return _lockedGroups.value.contains(gid.trim().uppercase())
    }

    private fun applyGroupLockLocal(context: Context, gid: String, locked: Boolean) {
        isGroupLocked(context, gid)
        val key = gid.trim().uppercase()
        val next = if (locked) _lockedGroups.value + key else _lockedGroups.value - key
        _lockedGroups.value = next
        com.desertcomm.security.EncryptedMetadataStore.putStringSet(
            context.getSharedPreferences(
                "desertcomm_secure_prefs",
                Context.MODE_PRIVATE
            ), "locked_groups", next
        )
    }

    fun setGroupLocked(context: Context, gid: String, locked: Boolean) {
        if (!gid.startsWith("GRP-") || !GroupAdminManager.isAdmin(context, gid, _myId.value)) return
        applyGroupLockLocal(context, gid, locked)
        sendControlEnvelope(
            context,
            gid,
            "GRP_LOCK|" + (if (locked) "1" else "0"),
            SendTransportMode.LOCAL_DIRECT
        )
        val note = if (locked) com.desertcomm.ui.SadaStrings.tr(
            "🔒 قفلت الدردشة — الإرسال للمشرفين فقط",
            "🔒 You locked chat — admins only"
        ) else com.desertcomm.ui.SadaStrings.tr(
            "🔓 فتحت الدردشة للجميع",
            "🔓 You unlocked chat for everyone"
        )
        appendMessage(gid, ChatMessage(note, isMe = false, timeText = nowTime()))
    }

    private fun appendMessage(chatId: String, msg: ChatMessage) {
        _chatLastActivity.value = _chatLastActivity.value + (chatId to System.currentTimeMillis())
        mainHandler.post {
            val map = _conversations.value.toMutableMap()
            map[chatId] = (map[chatId] ?: emptyList()) + msg
            if (!msg.isMe && (!isUiInForeground || !currentOpenChatId.equals(
                    chatId,
                    ignoreCase = true
                ))
            ) {
                val uMap = _unreadCounts.value.toMutableMap()
                uMap[chatId] = (uMap[chatId] ?: 0) + 1
                _unreadCounts.value = uMap
            }
            _conversations.value = map
            appCtxRef?.let { persistHistoryToDisk(it, map) }
        }
    }

    private fun persistHistoryToDisk(context: Context, map: Map<String, List<ChatMessage>>) {
        diskExecutor.execute { ChatHistoryStore.saveSync(context, map) }
    }

    private fun loadHistoryFromDisk(context: Context) {
        cryptoExecutor.execute {
            val loaded = ChatHistoryStore.loadSync(context) ?: return@execute
            if (loaded.conversations.isNotEmpty()) {
                mainHandler.post { _conversations.value = loaded.conversations }
            }
            loaded.pendingExpiries.forEach { (cid, msg, delayMs) ->
                mainHandler.postDelayed({ deleteLocalMessage(cid, msg.uid, msg.isMe) }, delayMs)
            }
            if (loaded.needsResave) persistHistoryToDisk(context, loaded.conversations)
        }
    }

    private fun createMessageNotificationChannel(context: Context) =
        MessageNotificationHelper.createChannel(context)

    private fun showIncomingNotification(
        context: Context,
        senderId: String,
        title: String,
        body: String
    ) = MessageNotificationHelper.showIncoming(
        context,
        senderId,
        title,
        body,
        _unreadCounts.value.count { it.value > 0 })
}

internal fun isPqHandshakePayload(payload: String): Boolean = payload == "PQ_RESET" || payload.startsWith("PQ_OFFER|") || payload.startsWith("PQ_ACCEPT|")
