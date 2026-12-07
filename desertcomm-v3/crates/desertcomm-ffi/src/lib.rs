use blind_crypto::SpatioTemporalCrv;
use chacha20poly1305::aead::{Aead, KeyInit};
use chacha20poly1305::{XChaCha20Poly1305, XNonce};
use framing_clock_core::ResilientClock;
use jni::objects::{JByteArray, JObject, JObjectArray, JString};
use jni::sys::{jboolean, jbyteArray, jint, jintArray, jlong, jobjectArray};
use jni::JNIEnv;
use once_cell::sync::Lazy;
use rand::{rngs::OsRng, RngCore};
use std::sync::Mutex;

static CLOCK: Lazy<Mutex<ResilientClock>> = Lazy::new(|| Mutex::new(ResilientClock::new_cold(0)));

fn throw(env: &mut JNIEnv, msg: &str) {
    let _ = env.throw_new("java/lang/RuntimeException", msg);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_tickClock(
    _env: JNIEnv,
    _this: JObject,
    monotonic_ms: jlong,
    os_sleep_detected: jboolean,
) -> jint {
    let mut clk = CLOCK.lock().unwrap_or_else(|e| e.into_inner());
    clk.tick(monotonic_ms.max(0) as u64, os_sleep_detected != 0);
    clk.stratum as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_deriveCrv(
    mut env: JNIEnv,
    _this: JObject,
    passphrase: JString,
    mgrs: JString,
    nonce: JByteArray,
    hour_counter: jlong,
    total_channels: jint,
) -> jintArray {
    let pass_str = zeroize::Zeroizing::<String>::new(match env.get_string(&passphrase) {
        Ok(s) => s.into(),
        Err(e) => {
            throw(&mut env, &format!("passphrase error: {e}"));
            return std::ptr::null_mut();
        }
    });
    let mgrs_str: String = match env.get_string(&mgrs) {
        Ok(s) => s.into(),
        Err(e) => {
            throw(&mut env, &format!("mgrs error: {e}"));
            return std::ptr::null_mut();
        }
    };
    let nonce_bytes = match env.convert_byte_array(&nonce) {
        Ok(b) if b.len() == 16 => b,
        _ => {
            throw(&mut env, "mission nonce must be 16 bytes");
            return std::ptr::null_mut();
        }
    };
    let mut n16 = [0u8; 16];
    n16.copy_from_slice(&nonce_bytes);

    match SpatioTemporalCrv::derive_rendezvous(
        &pass_str,
        &mgrs_str,
        &n16,
        hour_counter.max(0) as u64,
        total_channels.max(1) as u16,
    ) {
        Ok(crv) => {
            let out = match env.new_int_array(3) {
                Ok(a) => a,
                Err(e) => {
                    throw(&mut env, &format!("new_int_array: {e}"));
                    return std::ptr::null_mut();
                }
            };
            let vals = [
                crv.channel_index as jint,
                crv.wake_second as jint,
                crv.rendezvous_tag as jint,
            ];
            if let Err(e) = env.set_int_array_region(&out, 0, &vals) {
                throw(&mut env, &format!("set_int_array_region: {e}"));
                return std::ptr::null_mut();
            }
            out.into_raw()
        }
        Err(e) => {
            throw(&mut env, &e.to_string());
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_sealRaptorQ(
    mut env: JNIEnv,
    _this: JObject,
    key: JByteArray,
    plaintext: JByteArray,
) -> jobjectArray {
    let key_bytes = match env.convert_byte_array(&key) {
        Ok(b) if b.len() == 32 => b,
        _ => {
            throw(&mut env, "key must be 32 bytes");
            return std::ptr::null_mut();
        }
    };
    let pt_bytes = match env.convert_byte_array(&plaintext) {
        Ok(b) => b,
        Err(e) => {
            throw(&mut env, &format!("plaintext error: {e}"));
            return std::ptr::null_mut();
        }
    };
    if pt_bytes.len() > 2 * 1024 * 1024 {
        throw(&mut env, "payload > 2MB");
        return std::ptr::null_mut();
    }
    let key_bytes = zeroize::Zeroizing::new(key_bytes);
    let mut k32 = zeroize::Zeroizing::new([0u8; 32]);
    k32.copy_from_slice(&key_bytes);

    let cipher = XChaCha20Poly1305::new((&*k32).into());
    let mut nonce = [0u8; 24];
    OsRng.fill_bytes(&mut nonce);
    let ct = match cipher.encrypt(XNonce::from_slice(&nonce), pt_bytes.as_slice()) {
        Ok(c) => c,
        Err(_) => {
            throw(&mut env, "encryption failed");
            return std::ptr::null_mut();
        }
    };

    let mut framed = Vec::with_capacity(24 + ct.len());
    framed.extend_from_slice(&nonce);
    framed.extend_from_slice(&ct);

    let (cfg, pkts) = match std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        fec_interleaver::raptorq_encode(&framed, 256, 4)
    })) {
        Ok(r) => r,
        Err(_) => {
            throw(&mut env, "RaptorQ encode panic");
            return std::ptr::null_mut();
        }
    };
    let cfg_bytes = cfg.serialize();

    let byte_class = match env.find_class("[B") {
        Ok(c) => c,
        Err(e) => {
            throw(&mut env, &format!("find_class: {e}"));
            return std::ptr::null_mut();
        }
    };
    let null_obj = JObject::null();
    let out = match env.new_object_array((pkts.len() + 1) as i32, &byte_class, &null_obj) {
        Ok(a) => a,
        Err(e) => {
            throw(&mut env, &format!("new_object_array: {e}"));
            return std::ptr::null_mut();
        }
    };

    let cfg_arr = match env.byte_array_from_slice(&cfg_bytes) {
        Ok(a) => a,
        Err(e) => {
            throw(&mut env, &format!("cfg_arr: {e}"));
            return std::ptr::null_mut();
        }
    };
    let _ = env.set_object_array_element(&out, 0, &cfg_arr);
    for (i, p) in pkts.iter().enumerate() {
        if let Ok(a) = env.byte_array_from_slice(p) {
            let _ = env.set_object_array_element(&out, (i + 1) as i32, &a);
        }
    }
    out.into_raw()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_openRaptorQ(
    mut env: JNIEnv,
    _this: JObject,
    key: JByteArray,
    packets: JObjectArray,
) -> jbyteArray {
    let key_bytes = match env.convert_byte_array(&key) {
        Ok(b) if b.len() == 32 => b,
        _ => {
            throw(&mut env, "key must be 32 bytes");
            return std::ptr::null_mut();
        }
    };
    let len = match env.get_array_length(&packets) {
        Ok(l) if l >= 2 => l as usize,
        _ => {
            throw(&mut env, "packets must include config + >=1 packet");
            return std::ptr::null_mut();
        }
    };

    let cfg_obj = match env.get_object_array_element(&packets, 0) {
        Ok(o) => JByteArray::from(o),
        Err(e) => {
            throw(&mut env, &format!("cfg_obj: {e}"));
            return std::ptr::null_mut();
        }
    };
    let cfg_bytes = env.convert_byte_array(&cfg_obj).unwrap_or_default();
    if cfg_bytes.len() != 12 {
        throw(&mut env, "invalid RaptorQ OTI config");
        return std::ptr::null_mut();
    }
    let mut cfg_arr = [0u8; 12];
    cfg_arr.copy_from_slice(&cfg_bytes);
    let cfg = raptorq::ObjectTransmissionInformation::deserialize(&cfg_arr);
    if cfg.transfer_length() == 0
        || cfg.transfer_length() > 2 * 1024 * 1024
        || cfg.symbol_size() < 16
        || cfg.symbol_size() > 4096
        || cfg.source_blocks() < 1
        || cfg.source_blocks() > 16
        || cfg.symbol_alignment() == 0
        || len > 4097
    {
        throw(&mut env, "RaptorQ OTI bounds exceeded");
        return std::ptr::null_mut();
    }

    let mut raw_pkts = Vec::with_capacity(len - 1);
    for i in 1..len {
        if let Ok(elem) = env.get_object_array_element(&packets, i as i32) {
            if !elem.is_null() {
                if let Ok(b) = env.convert_byte_array(&JByteArray::from(elem)) {
                    raw_pkts.push(b);
                }
            }
        }
    }

    let framed = match std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        fec_interleaver::raptorq_decode(cfg, &raw_pkts)
    })) {
        Ok(Ok(d)) => d,
        Ok(Err(e)) => {
            throw(&mut env, &e.to_string());
            return std::ptr::null_mut();
        }
        Err(_) => {
            throw(&mut env, "RaptorQ decoder panic");
            return std::ptr::null_mut();
        }
    };
    if framed.len() < 24 {
        throw(&mut env, "corrupt decrypted frame");
        return std::ptr::null_mut();
    }
    let key_bytes = zeroize::Zeroizing::new(key_bytes);
    let mut k32 = zeroize::Zeroizing::new([0u8; 32]);
    k32.copy_from_slice(&key_bytes);
    let cipher = XChaCha20Poly1305::new((&*k32).into());
    let (nonce, ct) = framed.split_at(24);
    match cipher.decrypt(XNonce::from_slice(nonce), ct) {
        Ok(plain) => env
            .byte_array_from_slice(&plain)
            .map(|a| a.into_raw())
            .unwrap_or(std::ptr::null_mut()),
        Err(_) => {
            throw(&mut env, "AEAD authentication failed");
            std::ptr::null_mut()
        }
    }
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_encodeSubNoise8FskPcm(
    mut env: JNIEnv,
    _this: JObject,
    payload: JByteArray,
    base_freq_hz: jni::sys::jfloat,
    sample_rate: jint,
) -> jni::sys::jshortArray {
    let data = match env.convert_byte_array(&payload) {
        Ok(b) => b,
        Err(e) => {
            throw(&mut env, &format!("payload error: {e}"));
            return std::ptr::null_mut();
        }
    };
    if data.is_empty() || data.len() > 21 {
        throw(&mut env, "8-FSK frame max 21 bytes");
        return std::ptr::null_mut();
    };
    let pcm = match std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let syms = dsp_modem::sub_noise_8fsk::encode_8fsk_frame(&data);
        dsp_modem::sub_noise_8fsk::synthesize_8fsk_pcm(
            &syms,
            base_freq_hz,
            sample_rate.clamp(8000, 96000) as u32,
        )
    })) {
        Ok(p) => p,
        Err(_) => {
            throw(&mut env, "8-FSK panic");
            return std::ptr::null_mut();
        }
    };
    let out = match env.new_short_array(pcm.len() as i32) {
        Ok(a) => a,
        Err(e) => {
            throw(&mut env, &format!("new_short_array: {e}"));
            return std::ptr::null_mut();
        }
    };
    if let Err(e) = env.set_short_array_region(&out, 0, &pcm) {
        throw(&mut env, &format!("set_short_array_region: {e}"));
        return std::ptr::null_mut();
    }
    out.into_raw()
}
use dtn_router::BlindDtnStore;
static DTN_STORE: Lazy<Mutex<Option<BlindDtnStore>>> = Lazy::new(|| Mutex::new(None));
static PQ_SESSION_LRU: Lazy<Mutex<std::collections::VecDeque<String>>> =
    Lazy::new(|| Mutex::new(std::collections::VecDeque::new()));

fn pq_lru_insert(
    map: &mut std::collections::HashMap<String, blind_crypto::pq_ratchet::PqRatchetSession>,
    pid: String,
    sess: blind_crypto::pq_ratchet::PqRatchetSession,
) {
    if let Ok(mut lru) = PQ_SESSION_LRU.lock() {
        lru.retain(|k| k != &pid);
        while map.len() >= 256 && !map.contains_key(&pid) {
            if let Some(oldest) = lru.pop_front() {
                map.remove(&oldest);
            } else if let Some(k) = map.keys().next().cloned() {
                map.remove(&k);
            } else {
                break;
            }
        }
        lru.push_back(pid.clone());
    }
    map.insert(pid, sess);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_initDtnStore(
    mut env: JNIEnv,
    _this: JObject,
    storage_key: JByteArray,
) -> jboolean {
    let key_bytes = match env.convert_byte_array(&storage_key) {
        Ok(b) if b.len() == 32 => b,
        _ => {
            throw(&mut env, "DTN storage key must be 32 bytes");
            return 0;
        }
    };
    let key_bytes = zeroize::Zeroizing::new(key_bytes);
    let mut k32 = zeroize::Zeroizing::new([0u8; 32]);
    k32.copy_from_slice(&key_bytes);
    let mut guard = DTN_STORE.lock().unwrap_or_else(|e| e.into_inner());
    *guard = Some(BlindDtnStore::new(*k32, BlindDtnStore::DEFAULT_MAX_BYTES));
    1
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_dtnEnqueueBundle(
    mut env: JNIEnv,
    _this: JObject,
    bundle_payload: JByteArray,
    now_utc_ms: jlong,
    ttl_ms: jlong,
) -> jbyteArray {
    let payload = match env.convert_byte_array(&bundle_payload) {
        Ok(b) if !b.is_empty() => b,
        _ => {
            throw(&mut env, "invalid DTN bundle payload");
            return std::ptr::null_mut();
        }
    };
    let mut guard = DTN_STORE.lock().unwrap_or_else(|e| e.into_inner());
    let store = match guard.as_mut() {
        Some(s) => s,
        None => {
            throw(&mut env, "DTN store not initialized");
            return std::ptr::null_mut();
        }
    };
    match store.enqueue_blind_bundle(payload, now_utc_ms.max(0) as u64, ttl_ms.max(1000) as u64) {
        Ok(id) => env
            .byte_array_from_slice(&id)
            .map(|a| a.into_raw())
            .unwrap_or(std::ptr::null_mut()),
        Err(e) => {
            throw(&mut env, &e.to_string());
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_dtnListRelayBundles(
    mut env: JNIEnv,
    _this: JObject,
    now_utc_ms: jlong,
) -> jobjectArray {
    let mut guard = DTN_STORE.lock().unwrap_or_else(|e| e.into_inner());
    let store = match guard.as_mut() {
        Some(s) => s,
        None => {
            throw(&mut env, "DTN store not initialized");
            return std::ptr::null_mut();
        }
    };
    let _ = store.evict_expired(now_utc_ms.max(0) as u64);

    let byte_class = match env.find_class("[B") {
        Ok(c) => c,
        Err(e) => {
            throw(&mut env, &format!("find_class: {e}"));
            return std::ptr::null_mut();
        }
    };
    let null_obj = JObject::null();

    let payloads = store.all_relay_payloads();
    let out = match env.new_object_array(payloads.len() as i32, &byte_class, &null_obj) {
        Ok(a) => a,
        Err(e) => {
            throw(&mut env, &format!("new_object_array: {e}"));
            return std::ptr::null_mut();
        }
    };
    for (i, p) in payloads.iter().enumerate() {
        if let Ok(arr) = env.byte_array_from_slice(p) {
            let _ = env.set_object_array_element(&out, i as i32, &arr);
        }
    }
    out.into_raw()
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_dtnClearStore(
    _env: JNIEnv,
    _this: JObject,
) {
    let mut guard = DTN_STORE.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(store) = guard.as_mut() {
        let _ = store.evict_expired(u64::MAX);
    }
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_sealDtnBody(
    mut env: JNIEnv,
    _this: JObject,
    key: JByteArray,
    plaintext: JByteArray,
) -> jbyteArray {
    let key_bytes = match env.convert_byte_array(&key) {
        Ok(b) if b.len() == 32 => b,
        _ => {
            throw(&mut env, "key must be 32 bytes");
            return std::ptr::null_mut();
        }
    };
    let pt = match env.convert_byte_array(&plaintext) {
        Ok(b) => b,
        Err(e) => {
            throw(&mut env, &format!("plaintext error: {e}"));
            return std::ptr::null_mut();
        }
    };
    let key_bytes = zeroize::Zeroizing::new(key_bytes);
    let mut k32 = zeroize::Zeroizing::new([0u8; 32]);
    k32.copy_from_slice(&key_bytes);
    let cipher = XChaCha20Poly1305::new((&*k32).into());
    let mut nonce = [0u8; 24];
    OsRng.fill_bytes(&mut nonce);
    let ct = match cipher.encrypt(XNonce::from_slice(&nonce), pt.as_slice()) {
        Ok(c) => c,
        Err(_) => {
            throw(&mut env, "DTN E2EE encryption failed");
            return std::ptr::null_mut();
        }
    };
    let mut out = Vec::with_capacity(24 + ct.len());
    out.extend_from_slice(&nonce);
    out.extend_from_slice(&ct);
    env.byte_array_from_slice(&out)
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_openDtnBody(
    mut env: JNIEnv,
    _this: JObject,
    key: JByteArray,
    ciphertext: JByteArray,
) -> jbyteArray {
    let key_bytes = match env.convert_byte_array(&key) {
        Ok(b) if b.len() == 32 => b,
        _ => {
            throw(&mut env, "key must be 32 bytes");
            return std::ptr::null_mut();
        }
    };
    let ct_all = match env.convert_byte_array(&ciphertext) {
        Ok(b) if b.len() > 24 => b,
        _ => {
            throw(&mut env, "invalid ciphertext");
            return std::ptr::null_mut();
        }
    };
    let key_bytes = zeroize::Zeroizing::new(key_bytes);
    let mut k32 = zeroize::Zeroizing::new([0u8; 32]);
    k32.copy_from_slice(&key_bytes);
    let cipher = XChaCha20Poly1305::new((&*k32).into());
    let (nonce, ct) = ct_all.split_at(24);
    match cipher.decrypt(XNonce::from_slice(nonce), ct) {
        Ok(plain) => env
            .byte_array_from_slice(&plain)
            .map(|a| a.into_raw())
            .unwrap_or(std::ptr::null_mut()),
        Err(_) => {
            throw(&mut env, "DTN E2EE auth failed");
            std::ptr::null_mut()
        }
    }
}
use x25519_dalek::{PublicKey as X25519Pub, StaticSecret as X25519Priv};

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_generateStaticKeypair(
    mut env: JNIEnv,
    _this: JObject,
) -> jobjectArray {
    let sec = X25519Priv::random_from_rng(OsRng);
    let pubk = X25519Pub::from(&sec);
    let byte_class = match env.find_class("[B") {
        Ok(c) => c,
        Err(e) => {
            throw(&mut env, &format!("find_class: {e}"));
            return std::ptr::null_mut();
        }
    };
    let null_obj = JObject::null();
    let out = match env.new_object_array(2, &byte_class, &null_obj) {
        Ok(a) => a,
        Err(e) => {
            throw(&mut env, &format!("new_object_array: {e}"));
            return std::ptr::null_mut();
        }
    };
    if let Ok(a0) = env.byte_array_from_slice(&sec.to_bytes()) {
        let _ = env.set_object_array_element(&out, 0, &a0);
    }
    if let Ok(a1) = env.byte_array_from_slice(pubk.as_bytes()) {
        let _ = env.set_object_array_element(&out, 1, &a1);
    }
    out.into_raw()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_sealToRecipient(
    mut env: JNIEnv,
    _this: JObject,
    recipient_pub: JByteArray,
    plaintext: JByteArray,
) -> jbyteArray {
    let rpub_bytes = match env.convert_byte_array(&recipient_pub) {
        Ok(b) if b.len() == 32 => b,
        _ => {
            throw(&mut env, "recipient pubkey must be 32 bytes");
            return std::ptr::null_mut();
        }
    };
    let pt = match env.convert_byte_array(&plaintext) {
        Ok(b) => b,
        Err(e) => {
            throw(&mut env, &format!("plaintext error: {e}"));
            return std::ptr::null_mut();
        }
    };
    let mut rpub_arr = [0u8; 32];
    rpub_arr.copy_from_slice(&rpub_bytes);
    let rpub = X25519Pub::from(rpub_arr);

    let eph_sec = X25519Priv::random_from_rng(OsRng);
    let eph_pub = X25519Pub::from(&eph_sec);
    let shared = eph_sec.diffie_hellman(&rpub);
    if !shared.was_contributory() {
        throw(&mut env, "non-contributory recipient X25519 key");
        return std::ptr::null_mut();
    }
    let sym_key = zeroize::Zeroizing::new(blake3::derive_key(
        "desertcomm-sealed-box-v3.1",
        shared.as_bytes(),
    ));

    let cipher = XChaCha20Poly1305::new((&*sym_key).into());
    let mut nonce = [0u8; 24];
    OsRng.fill_bytes(&mut nonce);
    let mut aad = [0u8; 64];
    aad[..32].copy_from_slice(eph_pub.as_bytes());
    aad[32..].copy_from_slice(rpub.as_bytes());
    let ct = match cipher.encrypt(
        XNonce::from_slice(&nonce),
        chacha20poly1305::aead::Payload {
            msg: pt.as_slice(),
            aad: &aad,
        },
    ) {
        Ok(c) => c,
        Err(_) => {
            throw(&mut env, "sealed box encrypt failed");
            return std::ptr::null_mut();
        }
    };

    let mut out = Vec::with_capacity(32 + 24 + ct.len());
    out.extend_from_slice(eph_pub.as_bytes());
    out.extend_from_slice(&nonce);
    out.extend_from_slice(&ct);
    env.byte_array_from_slice(&out)
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_openFromSender(
    mut env: JNIEnv,
    _this: JObject,
    my_priv: JByteArray,
    sealed_box: JByteArray,
) -> jbyteArray {
    let priv_bytes = match env.convert_byte_array(&my_priv) {
        Ok(b) if b.len() == 32 => b,
        _ => {
            throw(&mut env, "private key must be 32 bytes");
            return std::ptr::null_mut();
        }
    };
    let raw = match env.convert_byte_array(&sealed_box) {
        Ok(b) if b.len() > 56 => b,
        _ => {
            throw(&mut env, "invalid sealed box");
            return std::ptr::null_mut();
        }
    };
    let priv_bytes = zeroize::Zeroizing::new(priv_bytes);
    let mut priv_arr = zeroize::Zeroizing::new([0u8; 32]);
    priv_arr.copy_from_slice(&priv_bytes);
    let mut eph_arr = [0u8; 32];
    eph_arr.copy_from_slice(&raw[0..32]);

    let sec = X25519Priv::from(*priv_arr);
    let eph_pub = X25519Pub::from(eph_arr);
    let shared = sec.diffie_hellman(&eph_pub);
    if !shared.was_contributory() {
        throw(&mut env, "non-contributory ephemeral X25519 key");
        return std::ptr::null_mut();
    }
    let sym_key = zeroize::Zeroizing::new(blake3::derive_key(
        "desertcomm-sealed-box-v3.1",
        shared.as_bytes(),
    ));

    let cipher = XChaCha20Poly1305::new((&*sym_key).into());
    let nonce = &raw[32..56];
    let ct = &raw[56..];
    let my_pub = X25519Pub::from(&sec);
    let mut aad = [0u8; 64];
    aad[..32].copy_from_slice(eph_pub.as_bytes());
    aad[32..].copy_from_slice(my_pub.as_bytes());
    match cipher.decrypt(
        XNonce::from_slice(nonce),
        chacha20poly1305::aead::Payload { msg: ct, aad: &aad },
    ) {
        Ok(plain) => env
            .byte_array_from_slice(&plain)
            .map(|a| a.into_raw())
            .unwrap_or(std::ptr::null_mut()),
        Err(_) => {
            throw(&mut env, "sealed box auth failed");
            std::ptr::null_mut()
        }
    }
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_decodeSubNoise8FskPcm(
    mut env: JNIEnv,
    _this: JObject,
    pcm_array: jni::sys::jshortArray,
    base_freq_hz: jni::sys::jfloat,
    sample_rate: jint,
    expected_bytes: jint,
) -> jbyteArray {
    if pcm_array.is_null() {
        return std::ptr::null_mut();
    }
    let jarr = unsafe { jni::objects::JShortArray::from_raw(pcm_array) };
    let len = match env.get_array_length(&jarr) {
        Ok(l) if l > 0 => l as usize,
        _ => return std::ptr::null_mut(),
    };
    if len > 480_000 || expected_bytes <= 0 || expected_bytes > 256 {
        return std::ptr::null_mut();
    };
    let mut pcm = vec![0i16; len];
    if env.get_short_array_region(&jarr, 0, &mut pcm).is_err() {
        return std::ptr::null_mut();
    }
    let decoded = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let syms = dsp_modem::sub_noise_8fsk::demodulate_8fsk_pcm(
            &pcm,
            base_freq_hz,
            sample_rate.clamp(8000, 96000) as u32,
        );
        dsp_modem::sub_noise_8fsk::decode_8fsk_frame(&syms, expected_bytes as usize)
    }))
    .ok()
    .flatten();
    match decoded {
        Some(bytes) => env
            .byte_array_from_slice(&bytes)
            .map(|a| a.into_raw())
            .unwrap_or(std::ptr::null_mut()),
        None => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_signSenderPayload(
    env: JNIEnv,
    _this: JObject,
    static_priv: JByteArray,
    payload: JByteArray,
) -> jbyteArray {
    use ed25519_dalek::{Signer, SigningKey};
    use zeroize::Zeroize;
    let mut priv_bytes = match env.convert_byte_array(&static_priv) {
        Ok(b) if b.len() == 32 => b,
        _ => return std::ptr::null_mut(),
    };
    let msg = match env.convert_byte_array(&payload) {
        Ok(b) => b,
        Err(_) => {
            priv_bytes.zeroize();
            return std::ptr::null_mut();
        }
    };
    let mut seed = blake3::derive_key("farlo-v48-ed25519-sender-auth", &priv_bytes);
    priv_bytes.zeroize();
    let sk = SigningKey::from_bytes(&seed);
    seed.zeroize();
    let vk = sk.verifying_key();
    let sig = sk.sign(&msg);
    let mut out = Vec::with_capacity(96);
    out.extend_from_slice(vk.as_bytes());
    out.extend_from_slice(&sig.to_bytes());
    match env.byte_array_from_slice(&out) {
        Ok(arr) => arr.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_verifySenderPayload(
    env: JNIEnv,
    _this: JObject,
    expected_vk: JByteArray,
    sig_bundle: JByteArray,
    payload: JByteArray,
) -> jni::sys::jboolean {
    use ed25519_dalek::{Signature, VerifyingKey};
    let bundle = match env.convert_byte_array(&sig_bundle) {
        Ok(b) if b.len() == 96 => b,
        _ => return 0,
    };
    let msg = match env.convert_byte_array(&payload) {
        Ok(b) => b,
        Err(_) => return 0,
    };
    let exp = match env.convert_byte_array(&expected_vk) {
        Ok(b) if b.len() == 32 => b,
        _ => return 0,
    };
    let vk_bytes: [u8; 32] = match bundle[0..32].try_into() {
        Ok(a) => a,
        Err(_) => return 0,
    };
    let mut diff = 0u8;
    for i in 0..32 {
        diff |= vk_bytes[i] ^ exp[i];
    }
    if diff != 0 {
        return 0;
    }
    let sig_bytes: [u8; 64] = match bundle[32..96].try_into() {
        Ok(a) => a,
        Err(_) => return 0,
    };
    let vk = match VerifyingKey::from_bytes(&vk_bytes) {
        Ok(v) => v,
        Err(_) => return 0,
    };
    let sig = Signature::from_bytes(&sig_bytes);
    if vk.verify_strict(&msg, &sig).is_ok() {
        1
    } else {
        0
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_grpDeriveSenderTag(
    env: JNIEnv,
    _this: JObject,
    group_key: JByteArray,
    epoch: jni::sys::jint,
    sender_ed_pub: JByteArray,
) -> jni::sys::jbyteArray {
    let gk = zeroize::Zeroizing::new(match jni_bytes32(&env, &group_key) {
        Some(b) => b,
        None => return std::ptr::null_mut(),
    });
    let ed = match jni_bytes32(&env, &sender_ed_pub) {
        Some(b) => b,
        None => return std::ptr::null_mut(),
    };
    if epoch <= 0 {
        return std::ptr::null_mut();
    }
    let tag = blind_crypto::group_ratchet::derive_deterministic_sender_tag(&gk, epoch as u32, &ed);
    env.byte_array_from_slice(&tag)
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_derivePairDayTag(
    env: JNIEnv,
    _this: JObject,
    my_priv: JByteArray,
    peer_pub: JByteArray,
    utc_day: jni::sys::jlong,
) -> jni::sys::jstring {
    let sk_b = match jni_bytes32(&env, &my_priv) {
        Some(b) => zeroize::Zeroizing::new(b),
        None => return std::ptr::null_mut(),
    };
    let pk_b = match jni_bytes32(&env, &peer_pub) {
        Some(b) => b,
        None => return std::ptr::null_mut(),
    };
    let sk = x25519_dalek::StaticSecret::from(*sk_b);
    let dh = sk.diffie_hellman(&x25519_dalek::PublicKey::from(pk_b));
    if !dh.was_contributory() {
        return std::ptr::null_mut();
    }
    let mut h = blake3::Hasher::new_derive_key("farlo-v6-pair-day-tag");
    h.update(dh.as_bytes());
    h.update(&utc_day.to_be_bytes());
    let out = h.finalize();
    let hex: String = out.as_bytes()[..8]
        .iter()
        .map(|b| format!("{:02X}", b))
        .collect();
    env.new_string(&hex)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn farlo_json_esc(s: &str) -> String {
    let mut out = String::with_capacity(s.len() + 2);
    out.push('"');
    for ch in s.chars() {
        match ch {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => out.push_str(&format!("\\u{:04x}", c as u32)),
            c => out.push(c),
        }
    }
    out.push('"');
    out
}

fn farlo_hex(bytes: &[u8]) -> String {
    let mut s = String::with_capacity(bytes.len() * 2);
    for b in bytes {
        s.push_str(&format!("{:02x}", b));
    }
    s
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_buildNostrEventK256(
    mut env: JNIEnv,
    _this: JObject,
    p_tag_hex: jni::objects::JString,
    content: jni::objects::JString,
    created_at: jni::sys::jlong,
    kind: jni::sys::jint,
) -> jni::sys::jstring {
    use k256::schnorr::SigningKey;
    use k256::sha2::{Digest, Sha256};
    use rand::RngCore;
    let p_tag: String = match env.get_string(&p_tag_hex) {
        Ok(s) => s.into(),
        Err(_) => return std::ptr::null_mut(),
    };
    let body: String = match env.get_string(&content) {
        Ok(s) => s.into(),
        Err(_) => return std::ptr::null_mut(),
    };

    let sk = SigningKey::random(&mut rand::rngs::OsRng);
    let pk_hex = farlo_hex(&sk.verifying_key().to_bytes());
    let esc_tag = farlo_json_esc(&p_tag);
    let esc_body = farlo_json_esc(&body);
    let canonical = format!(
        "[0,\"{}\",{},{},[[\"p\",{}]],{}]",
        pk_hex, created_at, kind, esc_tag, esc_body
    );

    let digest = Sha256::digest(canonical.as_bytes());
    let mut id_bytes = [0u8; 32];
    id_bytes.copy_from_slice(&digest);
    let id_hex = farlo_hex(&id_bytes);

    let mut aux = [0u8; 32];
    rand::rngs::OsRng.fill_bytes(&mut aux);
    let sig = match sk.sign_raw(&id_bytes, &aux) {
        Ok(s) => s,
        Err(_) => return std::ptr::null_mut(),
    };
    let sig_hex = farlo_hex(&sig.to_bytes());

    let ev = format!(
        "[\"EVENT\",{{\"id\":\"{}\",\"pubkey\":\"{}\",\"created_at\":{},\"kind\":{},\"tags\":[[\"p\",{}]],\"content\":{},\"sig\":\"{}\"}}]",
        id_hex, pk_hex, created_at, kind, esc_tag, esc_body, sig_hex
    );
    match env.new_string(ev) {
        Ok(js) => js.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

static PQ_SESSIONS: once_cell::sync::Lazy<
    std::sync::Mutex<std::collections::HashMap<String, blind_crypto::pq_ratchet::PqRatchetSession>>,
> = once_cell::sync::Lazy::new(|| std::sync::Mutex::new(std::collections::HashMap::new()));

fn jni_bytes32(env: &JNIEnv, arr: &JByteArray) -> Option<[u8; 32]> {
    let v = zeroize::Zeroizing::new(env.convert_byte_array(arr).ok()?);
    if v.len() != 32 {
        return None;
    }
    let mut out = [0u8; 32];
    out.copy_from_slice(&v);
    Some(out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_pqGenerateMlkem768Keypair(
    mut env: JNIEnv,
    _this: JObject,
) -> jni::sys::jobjectArray {
    let (dk_raw, ek) = blind_crypto::pq_ratchet::mlkem768_keygen();
    let dk = zeroize::Zeroizing::new(dk_raw);
    let cls = match env.find_class("[B") {
        Ok(c) => c,
        Err(_) => return std::ptr::null_mut(),
    };
    let out = match env.new_object_array(2, &cls, &JObject::null()) {
        Ok(a) => a,
        Err(_) => return std::ptr::null_mut(),
    };
    if let Ok(a0) = env.byte_array_from_slice(&dk) {
        let _ = env.set_object_array_element(&out, 0, &a0);
    }
    if let Ok(a1) = env.byte_array_from_slice(&ek) {
        let _ = env.set_object_array_element(&out, 1, &a1);
    }
    out.into_raw()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_pqInitiateSession(
    mut env: JNIEnv,
    _this: JObject,
    peer_id: jni::objects::JString,
    peer_ek: JByteArray,
    my_x_priv: JByteArray,
    peer_x_pub: JByteArray,
    peer_r_pub: JByteArray,
) -> jbyteArray {
    let pid: String = match env.get_string(&peer_id) {
        Ok(s) => s.into(),
        Err(_) => return std::ptr::null_mut(),
    };
    let ek = match env.convert_byte_array(&peer_ek) {
        Ok(b) => b,
        Err(_) => return std::ptr::null_mut(),
    };
    let (Some(mx), Some(px), Some(pr)) = (
        jni_bytes32(&env, &my_x_priv),
        jni_bytes32(&env, &peer_x_pub),
        jni_bytes32(&env, &peer_r_pub),
    ) else {
        return std::ptr::null_mut();
    };
    let mx = zeroize::Zeroizing::new(mx);
    let Ok((ct, root)) = blind_crypto::pq_ratchet::hybrid_pq_initiate(&ek, &mx, &px) else {
        return std::ptr::null_mut();
    };
    let root = zeroize::Zeroizing::new(root);
    let Ok(sess) = blind_crypto::pq_ratchet::PqRatchetSession::init_sender(*root, pr) else {
        return std::ptr::null_mut();
    };
    if let Ok(mut map) = PQ_SESSIONS.lock() {
        pq_lru_insert(&mut map, pid, sess);
    }
    env.byte_array_from_slice(&ct)
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_pqAcceptSession(
    mut env: JNIEnv,
    _this: JObject,
    peer_id: jni::objects::JString,
    my_dk: JByteArray,
    mlkem_ct: JByteArray,
    my_x_priv: JByteArray,
    peer_x_pub: JByteArray,
    my_r_priv: JByteArray,
) -> jni::sys::jboolean {
    let pid: String = match env.get_string(&peer_id) {
        Ok(s) => s.into(),
        Err(_) => return 0,
    };
    let (Ok(dk), Ok(ct)) = (
        env.convert_byte_array(&my_dk),
        env.convert_byte_array(&mlkem_ct),
    ) else {
        return 0;
    };
    let dk = zeroize::Zeroizing::new(dk);
    let (Some(mx), Some(px), Some(mr)) = (
        jni_bytes32(&env, &my_x_priv),
        jni_bytes32(&env, &peer_x_pub),
        jni_bytes32(&env, &my_r_priv),
    ) else {
        return 0;
    };
    let mx = zeroize::Zeroizing::new(mx);
    let mr = zeroize::Zeroizing::new(mr);
    let Ok(root) = blind_crypto::pq_ratchet::hybrid_pq_respond(&dk, &ct, &mx, &px) else {
        return 0;
    };
    let root = zeroize::Zeroizing::new(root);
    if let Ok(mut map) = PQ_SESSIONS.lock() {
        pq_lru_insert(
            &mut map,
            pid,
            blind_crypto::pq_ratchet::PqRatchetSession::init_receiver(*root, *mr),
        );
        return 1;
    }
    0
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_pqRatchetEncrypt(
    mut env: JNIEnv,
    _this: JObject,
    peer_id: jni::objects::JString,
    plaintext: JByteArray,
) -> jbyteArray {
    let pid: String = match env.get_string(&peer_id) {
        Ok(s) => s.into(),
        Err(_) => return std::ptr::null_mut(),
    };
    let Ok(pt) = env.convert_byte_array(&plaintext) else {
        return std::ptr::null_mut();
    };
    let enc = PQ_SESSIONS
        .lock()
        .ok()
        .and_then(|mut m| m.get_mut(&pid)?.encrypt(&pt).ok());
    if enc.is_some() {
        if let Ok(mut lru) = PQ_SESSION_LRU.lock() {
            if let Some(pos) = lru.iter().position(|x| x == &pid) {
                lru.remove(pos);
            }
            lru.push_back(pid.clone());
        }
    }
    enc.and_then(|v| env.byte_array_from_slice(&v).ok())
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_pqRatchetDecrypt(
    mut env: JNIEnv,
    _this: JObject,
    peer_id: jni::objects::JString,
    packet: JByteArray,
) -> jbyteArray {
    let pid: String = match env.get_string(&peer_id) {
        Ok(s) => s.into(),
        Err(_) => return std::ptr::null_mut(),
    };
    let Ok(pkt) = env.convert_byte_array(&packet) else {
        return std::ptr::null_mut();
    };
    let dec = PQ_SESSIONS
        .lock()
        .ok()
        .and_then(|mut m| m.get_mut(&pid)?.decrypt(&pkt).ok());
    dec.and_then(|v| env.byte_array_from_slice(&v).ok())
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_pqExportSession(
    mut env: JNIEnv,
    _this: JObject,
    peer_id: jni::objects::JString,
) -> jbyteArray {
    let pid: String = match env.get_string(&peer_id) {
        Ok(s) => s.into(),
        Err(_) => return std::ptr::null_mut(),
    };
    let data = PQ_SESSIONS.lock().ok().and_then(|m| {
        m.get(&pid)
            .map(|s| zeroize::Zeroizing::new(s.export_bytes()))
    });
    data.and_then(|v| env.byte_array_from_slice(&v).ok())
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_pqImportSession(
    mut env: JNIEnv,
    _this: JObject,
    peer_id: jni::objects::JString,
    state: JByteArray,
) -> jboolean {
    let pid: String = match env.get_string(&peer_id) {
        Ok(s) => s.into(),
        Err(_) => return 0,
    };
    let Ok(bytes_raw) = env.convert_byte_array(&state) else {
        return 0;
    };
    let bytes = zeroize::Zeroizing::new(bytes_raw);
    let Ok(sess) = blind_crypto::pq_ratchet::PqRatchetSession::import_bytes(&bytes) else {
        return 0;
    };
    if let Ok(mut m) = PQ_SESSIONS.lock() {
        pq_lru_insert(&mut m, pid, sess);
        1
    } else {
        0
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_pqHasSession(
    mut env: JNIEnv,
    _this: JObject,
    peer_id: jni::objects::JString,
) -> jboolean {
    let pid: String = match env.get_string(&peer_id) {
        Ok(s) => s.into(),
        Err(_) => return 0,
    };
    if PQ_SESSIONS
        .lock()
        .ok()
        .map(|m| m.contains_key(&pid))
        .unwrap_or(false)
    {
        1
    } else {
        0
    }
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_dtnRemoveBundle(
    env: JNIEnv,
    _this: JObject,
    bundle_payload: JByteArray,
) {
    let Ok(bytes) = env.convert_byte_array(&bundle_payload) else {
        return;
    };
    let mut guard = DTN_STORE.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(store) = guard.as_mut() {
        let _ = store.remove_exact_payload(&bytes);
    }
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_deriveEdPublicKey(
    env: JNIEnv,
    _this: JObject,
    static_priv: JByteArray,
) -> jbyteArray {
    let Ok(sk_raw) = env.convert_byte_array(&static_priv) else {
        return std::ptr::null_mut();
    };
    let sk_bytes = zeroize::Zeroizing::new(sk_raw);
    if sk_bytes.len() != 32 {
        return std::ptr::null_mut();
    }
    let mut seed = [0u8; 32];
    seed.copy_from_slice(&sk_bytes);
    let ed_seed =
        zeroize::Zeroizing::new(blake3::derive_key("farlo-v48-ed25519-sender-auth", &seed));
    zeroize::Zeroize::zeroize(&mut seed);
    let sk = ed25519_dalek::SigningKey::from_bytes(&*ed_seed);
    let vk = sk.verifying_key().to_bytes();
    env.byte_array_from_slice(&vk)
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_deriveIdV5(
    env: JNIEnv,
    _this: JObject,
    ed_pub: JByteArray,
    x_pub: JByteArray,
) -> jni::sys::jstring {
    let Ok(ed_b) = env.convert_byte_array(&ed_pub) else {
        return std::ptr::null_mut();
    };
    let Ok(x_b) = env.convert_byte_array(&x_pub) else {
        return std::ptr::null_mut();
    };
    if ed_b.len() != 32 || x_b.len() != 32 {
        return std::ptr::null_mut();
    }
    let mut combined = [0u8; 64];
    combined[..32].copy_from_slice(&ed_b);
    combined[32..].copy_from_slice(&x_b);
    let hash = blake3::derive_key("farlo-v5-identity-128", &combined);
    let id_str = format!("DC-{}", farlo_hex(&hash[..16]).to_uppercase());
    env.new_string(&id_str)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}
static BLE_EPHEMERAL_KEYS: Lazy<
    Mutex<std::collections::VecDeque<([u8; 32], zeroize::Zeroizing<[u8; 32]>)>>,
> = Lazy::new(|| Mutex::new(std::collections::VecDeque::new()));

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_bleGenerateSessionKey(
    env: JNIEnv,
    _this: JObject,
) -> jbyteArray {
    use x25519_dalek::{PublicKey, StaticSecret};
    let sk = StaticSecret::random_from_rng(rand::rngs::OsRng);
    let pk = PublicKey::from(&sk);
    let pk_bytes = *pk.as_bytes();
    if let Ok(mut q) = BLE_EPHEMERAL_KEYS.lock() {
        while q.len() >= 8 {
            q.pop_front();
        }
        q.push_back((pk_bytes, zeroize::Zeroizing::new(sk.to_bytes())));
    }
    env.byte_array_from_slice(&pk_bytes)
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_bleComputeSharedKeyFor(
    env: JNIEnv,
    _this: JObject,
    my_pub: JByteArray,
    peer_pub: JByteArray,
) -> jbyteArray {
    use x25519_dalek::{PublicKey, StaticSecret};
    let Ok(my_pub_b) = env.convert_byte_array(&my_pub) else {
        return std::ptr::null_mut();
    };
    let Ok(pub_bytes) = env.convert_byte_array(&peer_pub) else {
        return std::ptr::null_mut();
    };
    if my_pub_b.len() != 32 || pub_bytes.len() != 32 {
        return std::ptr::null_mut();
    }
    let mut mp_arr = [0u8; 32];
    mp_arr.copy_from_slice(&my_pub_b);
    let priv_bytes = BLE_EPHEMERAL_KEYS.lock().ok().and_then(|mut q| {
        q.iter()
            .position(|(k, _)| *k == mp_arr)
            .and_then(|idx| q.remove(idx))
            .map(|(_, v)| v)
    });
    let Some(priv_bytes) = priv_bytes else {
        return std::ptr::null_mut();
    };
    let mut p_arr = [0u8; 32];
    p_arr.copy_from_slice(&pub_bytes);
    let sk = StaticSecret::from(*priv_bytes);
    let dh = sk.diffie_hellman(&PublicKey::from(p_arr));
    drop(priv_bytes);
    if !dh.was_contributory() {
        return std::ptr::null_mut();
    }
    let link_key =
        zeroize::Zeroizing::new(blake3::derive_key("farlo-v5-ble-link-key", dh.as_bytes()));
    env.byte_array_from_slice(&*link_key)
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_pqRatchetDecryptAny(
    env: JNIEnv,
    _this: JObject,
    packet: JByteArray,
) -> jbyteArray {
    let Ok(pkt) = env.convert_byte_array(&packet) else {
        return std::ptr::null_mut();
    };
    let res = PQ_SESSIONS.lock().ok().and_then(|mut map| {
        for (tag, sess) in map.iter_mut() {
            if let Ok(pt) = sess.decrypt(&pkt) {
                let mut out = Vec::with_capacity(tag.len() + 1 + pt.len());
                out.extend_from_slice(tag.as_bytes());
                out.push(b'|');
                out.extend_from_slice(&pt);
                return Some(out);
            }
        }
        None
    });
    res.and_then(|v| env.byte_array_from_slice(&v).ok())
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_pqRemoveSession(
    mut env: JNIEnv,
    _this: JObject,
    peer_id: JString,
) -> jboolean {
    let Ok(pid): Result<String, _> = env.get_string(&peer_id).map(|s| s.into()) else {
        return 0;
    };
    if let Ok(mut lru) = PQ_SESSION_LRU.lock() {
        lru.retain(|k| k != &pid);
    };
    let removed = PQ_SESSIONS
        .lock()
        .ok()
        .map(|mut map| map.remove(&pid).is_some())
        .unwrap_or(false);
    if removed {
        1
    } else {
        0
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_grpRatchetEncrypt<'local>(
    mut env: jni::JNIEnv<'local>,
    _class: jni::objects::JClass<'local>,
    group_id: jni::objects::JString<'local>,
    _sender_id: jni::objects::JString<'local>,
    hdr_key: jni::objects::JByteArray<'local>,
    epoch: jni::sys::jint,
    state_bytes: jni::objects::JByteArray<'local>,
    plaintext: jni::objects::JByteArray<'local>,
) -> jni::sys::jbyteArray {
    let Ok(gid): Result<String, _> = env.get_string(&group_id).map(|s| s.into()) else {
        return std::ptr::null_mut();
    };
    let Ok(hk_raw) = env.convert_byte_array(&hdr_key) else {
        return std::ptr::null_mut();
    };
    let hk_vec = zeroize::Zeroizing::new(hk_raw);
    if hk_vec.len() != 32 || epoch <= 0 {
        return std::ptr::null_mut();
    }
    let mut hk = zeroize::Zeroizing::new([0u8; 32]);
    hk.copy_from_slice(&hk_vec);
    let Ok(pt) = env.convert_byte_array(&plaintext) else {
        return std::ptr::null_mut();
    };

    let mut chain = if !state_bytes.is_null() {
        let Ok(raw_st) = env.convert_byte_array(&state_bytes) else {
            return std::ptr::null_mut();
        };
        let st_z = zeroize::Zeroizing::new(raw_st);
        if st_z.is_empty() {
            blind_crypto::group_ratchet::generate_random_sender_chain(epoch as u32)
        } else {
            let Some(c) = blind_crypto::group_ratchet::GroupSenderChain::import_state(&st_z) else {
                return std::ptr::null_mut();
            };
            if c.epoch != epoch as u32 {
                return std::ptr::null_mut();
            }
            c
        }
    } else {
        blind_crypto::group_ratchet::generate_random_sender_chain(epoch as u32)
    };

    let Ok(pkt) = chain.encrypt(&*hk, &gid, &pt) else {
        return std::ptr::null_mut();
    };
    let new_state = zeroize::Zeroizing::new(chain.export_state());
    let mut out = zeroize::Zeroizing::new(Vec::with_capacity(4 + new_state.len() + pkt.len()));
    out.extend_from_slice(&(new_state.len() as u32).to_be_bytes());
    out.extend_from_slice(&new_state);
    out.extend_from_slice(&pkt);
    env.byte_array_from_slice(&out)
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_grpRatchetDecrypt<'local>(
    mut env: jni::JNIEnv<'local>,
    _class: jni::objects::JClass<'local>,
    group_id: jni::objects::JString<'local>,
    hdr_key: jni::objects::JByteArray<'local>,
    epoch: jni::sys::jint,
    state_bytes: jni::objects::JByteArray<'local>,
    packet: jni::objects::JByteArray<'local>,
) -> jni::sys::jbyteArray {
    let Ok(gid): Result<String, _> = env.get_string(&group_id).map(|s| s.into()) else {
        return std::ptr::null_mut();
    };
    let Ok(hk_raw) = env.convert_byte_array(&hdr_key) else {
        return std::ptr::null_mut();
    };
    let hk_vec = zeroize::Zeroizing::new(hk_raw);
    if hk_vec.len() != 32 || epoch <= 0 {
        return std::ptr::null_mut();
    }
    let mut hk = zeroize::Zeroizing::new([0u8; 32]);
    hk.copy_from_slice(&hk_vec);
    let Ok(pkt) = env.convert_byte_array(&packet) else {
        return std::ptr::null_mut();
    };
    if state_bytes.is_null() {
        return std::ptr::null_mut();
    }
    let Ok(st_raw) = env.convert_byte_array(&state_bytes) else {
        return std::ptr::null_mut();
    };
    let st_vec = zeroize::Zeroizing::new(st_raw);
    let Some(mut chain) = blind_crypto::group_ratchet::GroupSenderChain::import_state(&st_vec)
    else {
        return std::ptr::null_mut();
    };
    if chain.epoch != epoch as u32 {
        return std::ptr::null_mut();
    }

    let Ok(pt) = chain.decrypt(&*hk, &gid, &pkt) else {
        return std::ptr::null_mut();
    };
    let new_state = zeroize::Zeroizing::new(chain.export_state());
    let mut out = zeroize::Zeroizing::new(Vec::with_capacity(4 + new_state.len() + pt.len()));
    out.extend_from_slice(&(new_state.len() as u32).to_be_bytes());
    out.extend_from_slice(&new_state);
    out.extend_from_slice(&pt);
    env.byte_array_from_slice(&out)
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_grpValidateSenderState<'local>(
    env: jni::JNIEnv<'local>,
    _class: jni::objects::JClass<'local>,
    state_bytes: jni::objects::JByteArray<'local>,
    expected_epoch: jni::sys::jint,
) -> jni::sys::jboolean {
    if state_bytes.is_null() || expected_epoch <= 0 {
        return 0;
    }
    let Ok(raw) = env.convert_byte_array(&state_bytes) else {
        return 0;
    };
    let st_vec = zeroize::Zeroizing::new(raw);
    match blind_crypto::group_ratchet::GroupSenderChain::import_state(&st_vec) {
        Some(c) if c.epoch == expected_epoch as u32 => 1,
        _ => 0,
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_grpPeekSenderTag<'local>(
    mut env: jni::JNIEnv<'local>,
    _class: jni::objects::JClass<'local>,
    group_id: jni::objects::JString<'local>,
    hdr_key: jni::objects::JByteArray<'local>,
    packet: jni::objects::JByteArray<'local>,
) -> jni::sys::jbyteArray {
    let Ok(gid): Result<String, _> = env.get_string(&group_id).map(|s| s.into()) else {
        return std::ptr::null_mut();
    };
    let Ok(hk_raw) = env.convert_byte_array(&hdr_key) else {
        return std::ptr::null_mut();
    };
    let hk_vec = zeroize::Zeroizing::new(hk_raw);
    if hk_vec.len() != 32 {
        return std::ptr::null_mut();
    }
    let mut hk = zeroize::Zeroizing::new([0u8; 32]);
    hk.copy_from_slice(&hk_vec);
    let Ok(pkt) = env.convert_byte_array(&packet) else {
        return std::ptr::null_mut();
    };
    let Some((_ep, _cnt, stag, _nonce)) =
        blind_crypto::group_ratchet::decrypt_packet_header(&*hk, &gid, &pkt)
    else {
        return std::ptr::null_mut();
    };
    env.byte_array_from_slice(&stag)
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_grpInitSenderState<'local>(
    mut env: jni::JNIEnv<'local>,
    _class: jni::objects::JClass<'local>,
    epoch: jni::sys::jint,
) -> jni::sys::jbyteArray {
    if epoch <= 0 {
        return std::ptr::null_mut();
    }
    let chain = blind_crypto::group_ratchet::generate_random_sender_chain(epoch as u32);
    let st = zeroize::Zeroizing::new(chain.export_state());
    env.byte_array_from_slice(&st)
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn farlo_from_hex(s: &str) -> Option<Vec<u8>> {
    if s.len() % 2 != 0 {
        return None;
    }
    let bytes = s.as_bytes();
    let mut out = Vec::with_capacity(s.len() / 2);
    for i in (0..bytes.len()).step_by(2) {
        let hi = (bytes[i] as char).to_digit(16)?;
        let lo = (bytes[i + 1] as char).to_digit(16)?;
        out.push(((hi << 4) | lo) as u8);
    }
    Some(out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_desertcomm_core_NativeBridgeV3_verifyNostrEventK256(
    mut env: JNIEnv,
    _this: JObject,
    id_hex: jni::objects::JString,
    pubkey_hex: jni::objects::JString,
    created_at: jni::sys::jlong,
    kind: jni::sys::jint,
    tags_json: jni::objects::JString,
    content: jni::objects::JString,
    sig_hex: jni::objects::JString,
) -> jni::sys::jboolean {
    use k256::schnorr::{Signature, VerifyingKey};
    use k256::sha2::{Digest, Sha256};

    let Ok(id_s): Result<String, _> = env.get_string(&id_hex).map(Into::into) else {
        return 0;
    };
    let Ok(pk_s): Result<String, _> = env.get_string(&pubkey_hex).map(Into::into) else {
        return 0;
    };
    let Ok(tags_s): Result<String, _> = env.get_string(&tags_json).map(Into::into) else {
        return 0;
    };
    let Ok(body_s): Result<String, _> = env.get_string(&content).map(Into::into) else {
        return 0;
    };
    let Ok(sig_s): Result<String, _> = env.get_string(&sig_hex).map(Into::into) else {
        return 0;
    };

    let pk_lower = pk_s.to_ascii_lowercase();
    let id_lower = id_s.to_ascii_lowercase();
    if pk_lower.len() != 64 || id_lower.len() != 64 || sig_s.len() != 128 {
        return 0;
    }

    let esc_body = farlo_json_esc(&body_s);
    let canonical = format!(
        "[0,\"{}\",{},{},{},{}]",
        pk_lower, created_at, kind, tags_s, esc_body
    );
    let digest = Sha256::digest(canonical.as_bytes());
    let mut id_bytes = [0u8; 32];
    id_bytes.copy_from_slice(&digest);
    if farlo_hex(&id_bytes) != id_lower {
        return 0;
    }

    let Some(pk_bytes) = farlo_from_hex(&pk_lower) else {
        return 0;
    };
    let Some(sig_bytes) = farlo_from_hex(&sig_s) else {
        return 0;
    };
    let Ok(vk) = VerifyingKey::from_bytes(&pk_bytes) else {
        return 0;
    };
    let Ok(sig) = Signature::try_from(sig_bytes.as_slice()) else {
        return 0;
    };
    if vk.verify_raw(&id_bytes, &sig).is_ok() {
        1
    } else {
        0
    }
}
