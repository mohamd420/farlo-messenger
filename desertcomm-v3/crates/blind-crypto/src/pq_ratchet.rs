use chacha20poly1305::{
    aead::{Aead, KeyInit, Payload},
    ChaCha20Poly1305, Nonce,
};
use ml_kem::kem::{Decapsulate, Encapsulate};
use ml_kem::{Encoded, EncodedSizeUser, KemCore, MlKem768};
use rand::{rngs::OsRng, RngCore};
use std::collections::{HashMap, VecDeque};
use x25519_dalek::{PublicKey, StaticSecret};
use zeroize::{Zeroize, Zeroizing};

const MAX_SKIP: usize = 64;
const MAX_JUMP: usize = 512;

fn kdf_rk(rk: &[u8; 32], dh_out: &[u8; 32]) -> ([u8; 32], [u8; 32], [u8; 32]) {
    let mut input = [0u8; 64];
    input[..32].copy_from_slice(rk);
    input[32..].copy_from_slice(dh_out);
    let new_rk = blake3::derive_key("farlo-v6-dr-root", &input);
    let new_ck = blake3::derive_key("farlo-v6-dr-chain", &input);
    let new_nhk = blake3::derive_key("farlo-v6-dr-nhk", &input);
    input.zeroize();
    (new_rk, new_ck, new_nhk)
}

fn kdf_ck(ck: &[u8; 32]) -> ([u8; 32], [u8; 32]) {
    let next_ck = blake3::derive_key("farlo-v49-ck-step", ck);
    let msg_key = blake3::derive_key("farlo-v49-msg-key", ck);
    (next_ck, msg_key)
}

fn xor_header(hdr_key: &[u8; 32], nonce: &[u8; 12], input: &[u8; 40]) -> [u8; 40] {
    let mut mask = [0u8; 40];
    let mut hasher = blake3::Hasher::new_keyed(hdr_key);
    hasher.update(nonce);
    hasher.finalize_xof().fill(&mut mask);
    let mut out = [0u8; 40];
    for i in 0..40 {
        out[i] = input[i] ^ mask[i];
    }
    mask.zeroize();
    out
}

fn derive_hybrid_root(
    x_ss: &[u8; 32],
    pq_ss: &[u8],
    peer_ek: &[u8],
    ct: &[u8],
    init_x: &[u8; 32],
    resp_x: &[u8; 32],
) -> [u8; 32] {
    let mut h = blake3::Hasher::new_derive_key("farlo-v6-pq-hybrid-root");
    h.update(x_ss);
    h.update(pq_ss);
    h.update(init_x);
    h.update(resp_x);
    h.update(peer_ek);
    h.update(ct);
    let mut out = [0u8; 32];
    out.copy_from_slice(h.finalize().as_bytes());
    out
}

pub fn mlkem768_keygen() -> (Zeroizing<Vec<u8>>, Vec<u8>) {
    let (dk, ek) = MlKem768::generate(&mut OsRng);
    (
        Zeroizing::new(dk.as_bytes().as_slice().to_vec()),
        ek.as_bytes().as_slice().to_vec(),
    )
}

pub fn hybrid_pq_initiate(
    peer_ek_bytes: &[u8],
    my_x_priv: &[u8; 32],
    peer_x_pub: &[u8; 32],
) -> Result<(Vec<u8>, [u8; 32]), &'static str> {
    let enc_ek: Encoded<<MlKem768 as KemCore>::EncapsulationKey> =
        peer_ek_bytes.try_into().map_err(|_| "bad mlkem ek len")?;
    let ek = <MlKem768 as KemCore>::EncapsulationKey::from_bytes(&enc_ek);
    let (ct, pq_ss) = ek
        .encapsulate(&mut OsRng)
        .map_err(|_| "mlkem encapsulate failed")?;

    let sk = StaticSecret::from(*my_x_priv);
    let pk = PublicKey::from(*peer_x_pub);
    let x_ss = sk.diffie_hellman(&pk);
    if !x_ss.was_contributory() {
        return Err("non-contributory X25519 key");
    }

    let init_x = PublicKey::from(&sk);
    let root = derive_hybrid_root(
        x_ss.as_bytes(),
        pq_ss.as_slice(),
        peer_ek_bytes,
        ct.as_slice(),
        init_x.as_bytes(),
        peer_x_pub,
    );
    Ok((ct.as_slice().to_vec(), root))
}

pub fn hybrid_pq_respond(
    my_dk_bytes: &[u8],
    ct_bytes: &[u8],
    my_x_priv: &[u8; 32],
    peer_x_pub: &[u8; 32],
) -> Result<[u8; 32], &'static str> {
    let enc_dk: Encoded<<MlKem768 as KemCore>::DecapsulationKey> =
        my_dk_bytes.try_into().map_err(|_| "bad mlkem dk len")?;
    let dk = <MlKem768 as KemCore>::DecapsulationKey::from_bytes(&enc_dk);
    let ct: ml_kem::Ciphertext<MlKem768> = ct_bytes.try_into().map_err(|_| "bad mlkem ct len")?;
    let pq_ss = dk
        .decapsulate(&ct)
        .map_err(|_| "mlkem decapsulate failed")?;

    let sk = StaticSecret::from(*my_x_priv);
    let pk = PublicKey::from(*peer_x_pub);
    let x_ss = sk.diffie_hellman(&pk);
    if !x_ss.was_contributory() {
        return Err("non-contributory X25519 key");
    }

    let my_ek = dk.encapsulation_key().as_bytes();
    let resp_x = PublicKey::from(&sk);
    let root = derive_hybrid_root(
        x_ss.as_bytes(),
        pq_ss.as_slice(),
        my_ek.as_slice(),
        ct_bytes,
        peer_x_pub,
        resp_x.as_bytes(),
    );
    Ok(root)
}

#[derive(Clone)]
pub struct PqRatchetSession {
    root_key: [u8; 32],
    hks: Option<[u8; 32]>,
    nhks: [u8; 32],
    hkr: Option<[u8; 32]>,
    nhkr: [u8; 32],
    dh_priv: [u8; 32],
    dh_pub: [u8; 32],
    peer_dh_pub: Option<[u8; 32]>,
    send_ck: Option<[u8; 32]>,
    recv_ck: Option<[u8; 32]>,
    ns: u32,
    nr: u32,
    pn: u32,
    skipped: HashMap<([u8; 32], u32), [u8; 32]>,
    skipped_order: VecDeque<([u8; 32], u32)>,
}

impl Drop for PqRatchetSession {
    fn drop(&mut self) {
        self.root_key.zeroize();
        if let Some(ref mut k) = self.hks {
            k.zeroize();
        }
        self.nhks.zeroize();
        if let Some(ref mut k) = self.hkr {
            k.zeroize();
        }
        self.nhkr.zeroize();
        self.dh_priv.zeroize();
        if let Some(ref mut k) = self.send_ck {
            k.zeroize();
        }
        if let Some(ref mut k) = self.recv_ck {
            k.zeroize();
        }
        for (_, v) in self.skipped.iter_mut() {
            v.zeroize();
        }
    }
}

impl PqRatchetSession {
    pub fn init_sender(
        shared_root: [u8; 32],
        peer_ratchet_pub: [u8; 32],
    ) -> Result<Self, &'static str> {
        let hks_init = blake3::derive_key("farlo-v6-init-hks-a2b", &shared_root);
        let hkr_init = blake3::derive_key("farlo-v6-init-hks-b2a", &shared_root);
        let nhkr_init = blake3::derive_key("farlo-v6-init-nhk-b2a", &shared_root);
        let sk = StaticSecret::random_from_rng(OsRng);
        let pub_k = PublicKey::from(&sk);
        let dh = sk.diffie_hellman(&PublicKey::from(peer_ratchet_pub));
        if !dh.was_contributory() {
            return Err("non-contributory peer ratchet key");
        }
        let (rk, sck, nhks) = kdf_rk(&shared_root, dh.as_bytes());
        Ok(Self {
            root_key: rk,
            hks: Some(hks_init),
            nhks,
            hkr: Some(hkr_init),
            nhkr: nhkr_init,
            dh_priv: sk.to_bytes(),
            dh_pub: pub_k.to_bytes(),
            peer_dh_pub: Some(peer_ratchet_pub),
            send_ck: Some(sck),
            recv_ck: Some(blake3::derive_key("farlo-v49-init-b2a", &shared_root)),
            ns: 0,
            nr: 0,
            pn: 0,
            skipped: HashMap::new(),
            skipped_order: VecDeque::new(),
        })
    }

    pub fn init_receiver(shared_root: [u8; 32], my_ratchet_priv: [u8; 32]) -> Self {
        let hks_init = blake3::derive_key("farlo-v6-init-hks-b2a", &shared_root);
        let nhks_init = blake3::derive_key("farlo-v6-init-nhk-b2a", &shared_root);
        let nhkr_init = blake3::derive_key("farlo-v6-init-hks-a2b", &shared_root);
        let sk = StaticSecret::from(my_ratchet_priv);
        let pub_k = PublicKey::from(&sk);
        Self {
            root_key: shared_root,
            hks: Some(hks_init),
            nhks: nhks_init,
            hkr: None,
            nhkr: nhkr_init,
            dh_priv: my_ratchet_priv,
            dh_pub: pub_k.to_bytes(),
            peer_dh_pub: None,
            send_ck: Some(blake3::derive_key("farlo-v49-init-b2a", &shared_root)),
            recv_ck: None,
            ns: 0,
            nr: 0,
            pn: 0,
            skipped: HashMap::new(),
            skipped_order: VecDeque::new(),
        }
    }

    pub fn export_bytes(&self) -> Zeroizing<Vec<u8>> {
        let mut out = Vec::with_capacity(340 + self.skipped.len() * 68);
        out.push(0xF4);
        out.extend_from_slice(&self.root_key);
        out.extend_from_slice(&self.nhks);
        out.extend_from_slice(&self.nhkr);
        out.extend_from_slice(&self.dh_priv);
        out.extend_from_slice(&self.dh_pub);
        let flags: u8 = (if self.peer_dh_pub.is_some() { 1 } else { 0 })
            | (if self.send_ck.is_some() { 2 } else { 0 })
            | (if self.recv_ck.is_some() { 4 } else { 0 })
            | (if self.hks.is_some() { 8 } else { 0 })
            | (if self.hkr.is_some() { 16 } else { 0 });
        out.push(flags);
        if let Some(k) = &self.peer_dh_pub {
            out.extend_from_slice(k);
        }
        if let Some(k) = &self.send_ck {
            out.extend_from_slice(k);
        }
        if let Some(k) = &self.recv_ck {
            out.extend_from_slice(k);
        }
        if let Some(k) = &self.hks {
            out.extend_from_slice(k);
        }
        if let Some(k) = &self.hkr {
            out.extend_from_slice(k);
        }
        out.extend_from_slice(&self.ns.to_be_bytes());
        out.extend_from_slice(&self.nr.to_be_bytes());
        out.extend_from_slice(&self.pn.to_be_bytes());
        let cnt = self.skipped.len().min(MAX_SKIP) as u16;
        out.extend_from_slice(&cnt.to_be_bytes());
        for key @ (pk, n) in self.skipped_order.iter().take(MAX_SKIP) {
            let Some(mk) = self.skipped.get(key) else {
                continue;
            };
            out.extend_from_slice(pk);
            out.extend_from_slice(&n.to_be_bytes());
            out.extend_from_slice(mk);
        }
        Zeroizing::new(out)
    }

    pub fn import_bytes(data: &[u8]) -> Result<Self, &'static str> {
        if data.len() < 1 + 160 + 1 + 14 || (data[0] != 0xF3 && data[0] != 0xF4) {
            return Err("bad pq state header");
        }
        let version = data[0];
        let mut off = 1usize;
        let take32 = |d: &[u8], o: &mut usize| -> Result<[u8; 32], &'static str> {
            if *o + 32 > d.len() {
                return Err("truncated pq state");
            }
            let mut b = [0u8; 32];
            b.copy_from_slice(&d[*o..*o + 32]);
            *o += 32;
            Ok(b)
        };
        let root_key = take32(data, &mut off)?;
        let nhks = take32(data, &mut off)?;
        let nhkr = take32(data, &mut off)?;
        let dh_priv = take32(data, &mut off)?;
        let dh_pub = take32(data, &mut off)?;
        if off >= data.len() {
            return Err("missing flags");
        }
        let flags = data[off];
        off += 1;
        let peer_dh_pub = if (flags & 1) != 0 {
            Some(take32(data, &mut off)?)
        } else {
            None
        };
        let send_ck = if (flags & 2) != 0 {
            Some(take32(data, &mut off)?)
        } else {
            None
        };
        let recv_ck = if (flags & 4) != 0 {
            Some(take32(data, &mut off)?)
        } else {
            None
        };
        let hks = if (flags & 8) != 0 {
            Some(take32(data, &mut off)?)
        } else {
            None
        };
        let hkr = if (flags & 16) != 0 {
            Some(take32(data, &mut off)?)
        } else {
            None
        };
        if off + 14 > data.len() {
            return Err("truncated counters");
        }
        let ns = u32::from_be_bytes(data[off..off + 4].try_into().map_err(|_| "ns")?);
        let nr = u32::from_be_bytes(data[off + 4..off + 8].try_into().map_err(|_| "nr")?);
        let pn = u32::from_be_bytes(data[off + 8..off + 12].try_into().map_err(|_| "pn")?);
        let cnt =
            u16::from_be_bytes(data[off + 12..off + 14].try_into().map_err(|_| "cnt")?) as usize;
        off += 14;
        if cnt > MAX_SKIP || off + cnt * 68 > data.len() {
            return Err("bad skipped len");
        }
        let mut skipped = HashMap::with_capacity(cnt);
        let mut skipped_order = VecDeque::with_capacity(cnt);
        for _ in 0..cnt {
            let hk_or_pk = take32(data, &mut off)?;
            let n = u32::from_be_bytes(data[off..off + 4].try_into().map_err(|_| "sn")?);
            off += 4;
            let mk = take32(data, &mut off)?;
            if version == 0xF4 {
                skipped.insert((hk_or_pk, n), mk);
                skipped_order.push_back((hk_or_pk, n));
            }
        }
        Ok(Self {
            root_key,
            hks,
            nhks,
            hkr,
            nhkr,
            dh_priv,
            dh_pub,
            peer_dh_pub,
            send_ck,
            recv_ck,
            ns,
            nr,
            pn,
            skipped,
            skipped_order,
        })
    }

    pub fn encrypt(&mut self, plaintext: &[u8]) -> Result<Vec<u8>, &'static str> {
        let mut ck = self.send_ck.ok_or("send chain not initialized")?;
        let hk = self.hks.ok_or("send header key missing")?;
        let (next_ck, mk) = kdf_ck(&ck);
        ck.zeroize();
        self.send_ck = Some(next_ck);
        let n = self.ns;
        self.ns = self.ns.checked_add(1).ok_or("send counter overflow")?;

        let mut nonce_bytes = [0u8; 12];
        OsRng.fill_bytes(&mut nonce_bytes);
        let mut hdr = [0u8; 40];
        hdr[..32].copy_from_slice(&self.dh_pub);
        hdr[32..36].copy_from_slice(&self.pn.to_be_bytes());
        hdr[36..40].copy_from_slice(&n.to_be_bytes());
        let enc_hdr = xor_header(&hk, &nonce_bytes, &hdr);

        let mk = Zeroizing::new(mk);
        let cipher = ChaCha20Poly1305::new_from_slice(&*mk).map_err(|_| "cipher init")?;
        let ct = cipher
            .encrypt(
                Nonce::from_slice(&nonce_bytes),
                Payload {
                    msg: plaintext,
                    aad: &hdr,
                },
            )
            .map_err(|_| "encrypt failed")?;

        let mut out = Vec::with_capacity(12 + 40 + ct.len());
        out.extend_from_slice(&nonce_bytes);
        out.extend_from_slice(&enc_hdr);
        out.extend_from_slice(&ct);
        Ok(out)
    }

    fn skip_message_keys(&mut self, until: u32) -> Result<(), &'static str> {
        if until < self.nr {
            return Err("stale or replayed message number");
        }
        if (until - self.nr) as usize > MAX_JUMP {
            return Err("skip window exceeded");
        }
        if let Some(hkr) = self.hkr {
            while self.nr < until {
                if self.skipped.len() >= MAX_SKIP {
                    if let Some(evict_k) = self
                        .skipped_order
                        .pop_front()
                        .or_else(|| self.skipped.keys().next().copied())
                    {
                        if let Some(mut old_mk) = self.skipped.remove(&evict_k) {
                            old_mk.zeroize();
                        }
                    }
                }
                let mut ck = self.recv_ck.ok_or("recv chain missing")?;
                let (next_ck, mk) = kdf_ck(&ck);
                ck.zeroize();
                self.recv_ck = Some(next_ck);
                self.skipped.insert((hkr, self.nr), mk);
                self.skipped_order.push_back((hkr, self.nr));
                self.nr = self.nr.checked_add(1).ok_or("recv counter overflow")?;
            }
        }
        Ok(())
    }

    pub fn decrypt(&mut self, packet: &[u8]) -> Result<Vec<u8>, &'static str> {
        if packet.len() < 12 + 40 + 16 {
            return Err("packet too short");
        }
        let nonce_arr: [u8; 12] = packet[0..12].try_into().map_err(|_| "bad nonce")?;
        let enc_hdr: [u8; 40] = packet[12..52].try_into().map_err(|_| "bad enc_hdr")?;
        let nonce = Nonce::from_slice(&nonce_arr);
        let ct = &packet[52..];

        // 1) Try skipped keys using stored historical header keys (Signal HE-DR spec)
        let mut cand_hks: Vec<[u8; 32]> = Vec::new();
        for &(stored_hk, _) in self.skipped.keys() {
            if !cand_hks.contains(&stored_hk) {
                cand_hks.push(stored_hk);
            }
        }
        for cand_hk in cand_hks {
            let hdr = xor_header(&cand_hk, &nonce_arr, &enc_hdr);
            let n = u32::from_be_bytes(hdr[36..40].try_into().map_err(|_| "bad n")?);
            if let Some(mut mk) = self.skipped.get(&(cand_hk, n)).copied() {
                let cipher = ChaCha20Poly1305::new_from_slice(&mk).map_err(|_| "cipher init")?;
                if let Ok(pt) = cipher.decrypt(nonce, Payload { msg: ct, aad: &hdr }) {
                    mk.zeroize();
                    if let Some(mut old) = self.skipped.remove(&(cand_hk, n)) {
                        old.zeroize();
                    };
                    self.skipped_order.retain(|k| k != &(cand_hk, n));
                    return Ok(pt);
                }
                mk.zeroize();
            }
        }

        // 2) Try current receiving header key (same DH epoch)
        if let Some(hkr) = self.hkr {
            let hdr = xor_header(&hkr, &nonce_arr, &enc_hdr);
            let mut hdr_pub = [0u8; 32];
            hdr_pub.copy_from_slice(&hdr[0..32]);
            let n = u32::from_be_bytes(hdr[36..40].try_into().map_err(|_| "bad n")?);
            if Some(hdr_pub) == self.peer_dh_pub
                && n >= self.nr
                && ((n - self.nr) as usize) <= MAX_JUMP
            {
                let mut trial = self.clone();
                trial.skip_message_keys(n)?;
                let mut ck = trial.recv_ck.ok_or("recv chain missing")?;
                let (next_ck, mut mk) = kdf_ck(&ck);
                ck.zeroize();
                trial.recv_ck = Some(next_ck);
                trial.nr = trial.nr.checked_add(1).ok_or("recv counter overflow")?;
                let cipher = ChaCha20Poly1305::new_from_slice(&mk).map_err(|_| "cipher init")?;
                if let Ok(pt) = cipher.decrypt(nonce, Payload { msg: ct, aad: &hdr }) {
                    mk.zeroize();
                    *self = trial;
                    return Ok(pt);
                }
                mk.zeroize();
            }
        }

        // 3) Try next receiving header key (new DH ratchet step with PN preservation)
        let hdr = xor_header(&self.nhkr, &nonce_arr, &enc_hdr);
        let mut hdr_pub = [0u8; 32];
        hdr_pub.copy_from_slice(&hdr[0..32]);
        let pn = u32::from_be_bytes(hdr[32..36].try_into().map_err(|_| "bad pn")?);
        let n = u32::from_be_bytes(hdr[36..40].try_into().map_err(|_| "bad n")?);
        if (n as usize) > MAX_JUMP {
            return Err("skip window exceeded");
        }
        if self.peer_dh_pub.is_some() && (pn < self.nr || ((pn - self.nr) as usize) > MAX_JUMP) {
            return Err("invalid previous chain len");
        }

        let mut trial = self.clone();
        if trial.peer_dh_pub.is_some() {
            trial.skip_message_keys(pn)?;
        }
        trial.dh_ratchet_step(hdr_pub)?;
        trial.skip_message_keys(n)?;

        let mut ck = trial.recv_ck.ok_or("recv chain missing")?;
        let (next_ck, mk) = kdf_ck(&ck);
        ck.zeroize();
        trial.recv_ck = Some(next_ck);
        trial.nr = trial.nr.checked_add(1).ok_or("recv counter overflow")?;

        let mk = Zeroizing::new(mk);
        let cipher = ChaCha20Poly1305::new_from_slice(&*mk).map_err(|_| "cipher init")?;
        let pt = cipher
            .decrypt(nonce, Payload { msg: ct, aad: &hdr })
            .map_err(|_| "aead verify failed")?;

        *self = trial;
        Ok(pt)
    }

    fn dh_ratchet_step(&mut self, peer_pub: [u8; 32]) -> Result<(), &'static str> {
        self.pn = self.ns;
        self.ns = 0;
        self.nr = 0;
        self.peer_dh_pub = Some(peer_pub);
        self.hkr = Some(self.nhkr);

        let sk_old = StaticSecret::from(self.dh_priv);
        let dh_recv = sk_old.diffie_hellman(&PublicKey::from(peer_pub));
        if !dh_recv.was_contributory() {
            return Err("non-contributory peer DH key");
        }
        let (mut rk1, rck, new_nhkr) = kdf_rk(&self.root_key, dh_recv.as_bytes());
        self.recv_ck = Some(rck);
        self.nhkr = new_nhkr;

        let sk_new = StaticSecret::random_from_rng(OsRng);
        let pub_new = PublicKey::from(&sk_new);
        let dh_send = sk_new.diffie_hellman(&PublicKey::from(peer_pub));
        if !dh_send.was_contributory() {
            return Err("non-contributory peer DH key");
        }
        let (rk2, sck, new_nhks) = kdf_rk(&rk1, dh_send.as_bytes());
        rk1.zeroize();
        self.root_key = rk2;
        self.dh_priv = sk_new.to_bytes();
        self.dh_pub = pub_new.to_bytes();
        self.send_ck = Some(sck);
        self.hks = Some(self.nhks);
        self.nhks = new_nhks;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_atomic_ratchet_resists_forged_packets() {
        let (dk_b, ek_b) = mlkem768_keygen();
        let sk_a = StaticSecret::random_from_rng(OsRng);
        let pk_a = PublicKey::from(&sk_a);
        let sk_b = StaticSecret::random_from_rng(OsRng);
        let pk_b = PublicKey::from(&sk_b);
        let eph_b_sk = StaticSecret::random_from_rng(OsRng);
        let eph_b_pk = PublicKey::from(&eph_b_sk);

        let (ct, root_a) = hybrid_pq_initiate(&ek_b, &sk_a.to_bytes(), pk_b.as_bytes()).unwrap();
        let root_b = hybrid_pq_respond(&dk_b, &ct, &sk_b.to_bytes(), pk_a.as_bytes()).unwrap();
        assert_eq!(root_a, root_b);

        let mut alice = PqRatchetSession::init_sender(root_a, *eph_b_pk.as_bytes()).unwrap();
        let mut bob = PqRatchetSession::init_receiver(root_b, eph_b_sk.to_bytes());

        let m1 = alice.encrypt(b"hello-pq").unwrap();
        assert!(!m1
            .windows(32)
            .any(|w| w == pk_a.as_bytes() || w == pk_b.as_bytes()));

        let mut forged = m1.clone();
        forged[55] ^= 0xFF;
        assert!(bob.decrypt(&forged).is_err());
        assert_eq!(bob.decrypt(&m1).unwrap(), b"hello-pq");
    }

    #[test]
    fn test_v5_acceptance_persistence_and_skip_recovery() {
        let root = [0x42u8; 32];
        let bob_eph_sk = StaticSecret::random_from_rng(OsRng);
        let bob_eph_pk = PublicKey::from(&bob_eph_sk);
        assert!(PqRatchetSession::init_sender(root, [0u8; 32]).is_err());
        let mut alice = PqRatchetSession::init_sender(root, bob_eph_pk.to_bytes()).unwrap();
        let mut bob = PqRatchetSession::init_receiver(root, bob_eph_sk.to_bytes());

        let b1 = bob.encrypt(b"hello-from-bob-first").unwrap();
        assert_eq!(alice.decrypt(&b1).unwrap(), b"hello-from-bob-first");

        let mut alice2 = PqRatchetSession::import_bytes(&alice.export_bytes()).unwrap();
        let mut bob2 = PqRatchetSession::import_bytes(&bob.export_bytes()).unwrap();

        for i in 0..70u32 {
            let _ = alice2.encrypt(format!("lost-{i}").as_bytes()).unwrap();
        }
        let a_last = alice2.encrypt(b"after-jump").unwrap();
        assert_eq!(bob2.decrypt(&a_last).unwrap(), b"after-jump");
    }

    #[test]
    fn test_v527_out_of_order_across_dh_epochs() {
        let root = [0x99u8; 32];
        let bob_eph_sk = StaticSecret::random_from_rng(OsRng);
        let bob_eph_pk = PublicKey::from(&bob_eph_sk);
        let mut alice = PqRatchetSession::init_sender(root, bob_eph_pk.to_bytes()).unwrap();
        let mut bob = PqRatchetSession::init_receiver(root, bob_eph_sk.to_bytes());

        // Epoch 1: Alice sends a0 (delayed) and a1 (delivered)
        let a0_delayed = alice.encrypt(b"delayed-epoch-1").unwrap();
        let a1 = alice.encrypt(b"delivered-epoch-1").unwrap();
        assert_eq!(bob.decrypt(&a1).unwrap(), b"delivered-epoch-1");

        // Bob replies -> triggers DH ratchet step on Alice
        let b0 = bob.encrypt(b"bob-reply").unwrap();
        assert_eq!(alice.decrypt(&b0).unwrap(), b"bob-reply");

        // Epoch 2: Alice sends a2 -> triggers DH ratchet step on Bob (rotates Bob's hkr!)
        let a2 = alice.encrypt(b"epoch-2-msg").unwrap();
        assert_eq!(bob.decrypt(&a2).unwrap(), b"epoch-2-msg");

        // Export/import roundtrip to verify persistence of historical hkr
        let mut bob_reloaded = PqRatchetSession::import_bytes(&bob.export_bytes()).unwrap();
        assert_eq!(
            bob_reloaded.decrypt(&a0_delayed).unwrap(),
            b"delayed-epoch-1"
        );
        // Replay of delayed message must fail
        assert!(bob_reloaded.decrypt(&a0_delayed).is_err());
    }
}
