package com.desertcomm.core

object NativeBridgeV3 {
    init {
        System.loadLibrary("desertcomm_v3")
    }

    external fun tickClock(monotonicMs: Long, osSleepDetected: Boolean): Int
    external fun deriveCrv(
        passphrase: String,
        mgrs: String,
        nonce: ByteArray,
        hourCounter: Long,
        totalChannels: Int
    ): IntArray?

    external fun sealRaptorQ(key: ByteArray, plaintext: ByteArray): Array<ByteArray>?
    external fun openRaptorQ(key: ByteArray, packets: Array<ByteArray>): ByteArray?
    external fun encodeSubNoise8FskPcm(payload: ByteArray, baseFreqHz: Float, sampleRate: Int): ShortArray?
    external fun decodeSubNoise8FskPcm(pcm: ShortArray, baseFreqHz: Float, sampleRate: Int, expectedBytes: Int): ByteArray?
    external fun initDtnStore(storageKey: ByteArray): Boolean
    external fun dtnEnqueueBundle(bundlePayload: ByteArray, nowUtcMs: Long, ttlMs: Long): ByteArray?
    external fun dtnListRelayBundles(nowUtcMs: Long): Array<ByteArray>?
    external fun dtnClearStore()
    external fun dtnRemoveBundle(payload: ByteArray)
    external fun sealDtnBody(key: ByteArray, plaintext: ByteArray): ByteArray?
    external fun openDtnBody(key: ByteArray, ciphertext: ByteArray): ByteArray?
    external fun generateStaticKeypair(): Array<ByteArray>?
    external fun sealToRecipient(recipientPub: ByteArray, plaintext: ByteArray): ByteArray?
    external fun openFromSender(myPriv: ByteArray, sealedBox: ByteArray): ByteArray?

    fun safeTickClock(monotonicMs: Long, osSleepDetected: Boolean): Result<Int> = runCatching {
        tickClock(monotonicMs, osSleepDetected)
    }

    fun safeDeriveCrv(
        passphrase: String,
        mgrs: String,
        nonce: ByteArray,
        hourCounter: Long,
        totalChannels: Int
    ): Result<IntArray> = runCatching {
        deriveCrv(passphrase, mgrs, nonce, hourCounter, totalChannels)
            ?.takeIf { it.size == 3 }
            ?: error("CRV derivation returned null")
    }

    external fun signSenderPayload(staticPriv: ByteArray, payload: ByteArray): ByteArray?
    external fun deriveEdPublicKey(staticPriv: ByteArray): ByteArray?
    external fun deriveIdV5(edPub: ByteArray, xPub: ByteArray): String?
    external fun bleGenerateSessionKey(): ByteArray?
    external fun bleComputeSharedKeyFor(myPub: ByteArray, peerPub: ByteArray): ByteArray?
    external fun verifySenderPayload(expectedVk: ByteArray, sigBundle: ByteArray, payload: ByteArray): Boolean
    external fun grpDeriveSenderTag(groupKey: ByteArray, epoch: Int, senderEdPub: ByteArray): ByteArray?
    external fun derivePairDayTag(myPriv: ByteArray, peerPub: ByteArray, utcDay: Long): String?
    external fun verifyNostrEventK256(idHex: String, pubkeyHex: String, createdAt: Long, kind: Int, tagsJson: String, content: String, sigHex: String): Boolean
    external fun buildNostrEventK256(pTagHex: String, content: String, createdAt: Long, kind: Int): String?
    external fun pqGenerateMlkem768Keypair(): Array<ByteArray>?
    external fun pqInitiateSession(peerId: String, peerEk: ByteArray, myXPriv: ByteArray, peerXPub: ByteArray, peerRatchetPub: ByteArray): ByteArray?
    external fun pqAcceptSession(peerId: String, myDk: ByteArray, mlkemCt: ByteArray, myXPriv: ByteArray, peerXPub: ByteArray, myRatchetPriv: ByteArray): Boolean
    external fun pqRatchetEncrypt(peerId: String, plaintext: ByteArray): ByteArray?
    external fun pqRatchetDecrypt(peerId: String, packet: ByteArray): ByteArray?
    external fun pqRatchetDecryptAny(packet: ByteArray): ByteArray?
    external fun pqExportSession(peerId: String): ByteArray?
    external fun pqImportSession(peerId: String, state: ByteArray): Boolean
    external fun pqHasSession(peerId: String): Boolean
    external fun pqRemoveSession(peerId: String): Boolean
    external fun grpRatchetEncrypt(groupId: String, senderId: String, rootKey: ByteArray, epoch: Int, stateBytes: ByteArray?, plaintext: ByteArray): ByteArray?
    external fun grpRatchetDecrypt(groupId: String, rootKey: ByteArray, epoch: Int, stateBytes: ByteArray?, packet: ByteArray): ByteArray?
    external fun grpValidateSenderState(stateBytes: ByteArray, expectedEpoch: Int): Boolean
    external fun grpPeekSenderTag(groupId: String, hdrKey: ByteArray, packet: ByteArray): ByteArray?
    external fun grpInitSenderState(epoch: Int): ByteArray?


}