use chacha20poly1305::{
    aead::{Aead, KeyInit, Payload},
    ChaCha20Poly1305, Nonce,
};
use rand::RngCore;
use std::collections::BTreeMap;
use zeroize::Zeroize;

pub const MAX_GRP_SKIP: usize = 64;
pub const MAX_GRP_JUMP: u32 = 256;
// Wire format (G4 encrypted header): epoch(4) + nonce(12) + enc_hdr(12 = counter(4)||sender_tag(8))
pub const GRP2_HEADER_LEN: usize = 4 + 12 + 12;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum GroupRatchetError {
    InvalidPacket,
    EpochMismatch,
    ReplayDetected,
    SkipLimitExceeded,
    CryptoFailed,
}

#[derive(Clone)]
pub struct GroupSenderChain {
    pub epoch: u32,
    pub next_counter: u32,
    pub sender_tag: [u8; 8],
    pub chain_key: [u8; 32],
    pub skipped: BTreeMap<u32, [u8; 32]>,
}

impl Drop for GroupSenderChain {
    fn drop(&mut self) {
        self.chain_key.zeroize();
        for (_, v) in self.skipped.iter_mut() {
            v.zeroize();
        }
    }
}

pub fn generate_random_sender_chain(epoch: u32) -> GroupSenderChain {
    let mut ck = [0u8; 32];
    let mut stag = [0u8; 8];
    rand::rngs::OsRng.fill_bytes(&mut ck);
    rand::rngs::OsRng.fill_bytes(&mut stag);
    GroupSenderChain {
        epoch,
        next_counter: 0,
        sender_tag: stag,
        chain_key: ck,
        skipped: BTreeMap::new(),
    }
}

pub fn from_sender_key_snapshot(
    epoch: u32,
    counter: u32,
    sender_tag: [u8; 8],
    current_ck: [u8; 32],
) -> GroupSenderChain {
    GroupSenderChain {
        epoch,
        next_counter: counter,
        sender_tag,
        chain_key: current_ck,
        skipped: BTreeMap::new(),
    }
}

fn header_mask(hdr_key: &[u8; 32], group_id: &str, epoch: u32, nonce: &[u8; 12]) -> [u8; 12] {
    let mut input = Vec::with_capacity(32 + group_id.len() + 4 + 12);
    input.extend_from_slice(hdr_key);
    input.extend_from_slice(group_id.as_bytes());
    input.extend_from_slice(&epoch.to_be_bytes());
    input.extend_from_slice(nonce);
    let full = blake3::derive_key("farlo-v5-grp2-hdr-mask", &input);
    input.zeroize();
    let mut out = [0u8; 12];
    out.copy_from_slice(&full[..12]);
    out
}

fn kdf_msg_key(ck: &[u8; 32], counter: u32) -> [u8; 32] {
    let mut input = [0u8; 36];
    input[..32].copy_from_slice(ck);
    input[32..].copy_from_slice(&counter.to_be_bytes());
    let out = blake3::derive_key("farlo-v5-grp-msg-key", &input);
    input.zeroize();
    out
}

fn kdf_next_ck(ck: &[u8; 32]) -> [u8; 32] {
    blake3::derive_key("farlo-v5-grp-next-ck", ck)
}

fn build_aad(group_id: &str, epoch: u32, counter: u32, sender_tag: &[u8; 8]) -> Vec<u8> {
    let mut aad = Vec::with_capacity(14 + group_id.len() + 16);
    aad.extend_from_slice(b"farlo-v5-grp2|");
    aad.extend_from_slice(group_id.as_bytes());
    aad.extend_from_slice(&epoch.to_be_bytes());
    aad.extend_from_slice(&counter.to_be_bytes());
    aad.extend_from_slice(sender_tag);
    aad
}

pub fn derive_deterministic_sender_tag(
    group_key: &[u8; 32],
    epoch: u32,
    sender_ed_pub: &[u8; 32],
) -> [u8; 8] {
    let mut h = blake3::Hasher::new_derive_key("farlo-v6-group-sender-tag");
    h.update(group_key);
    h.update(&epoch.to_be_bytes());
    h.update(sender_ed_pub);
    let out = h.finalize();
    let mut t = [0u8; 8];
    t.copy_from_slice(&out.as_bytes()[..8]);
    t
}

pub fn decrypt_packet_header(
    hdr_key: &[u8; 32],
    group_id: &str,
    packet: &[u8],
) -> Option<(u32, u32, [u8; 8], [u8; 12])> {
    if packet.len() < GRP2_HEADER_LEN + 16 {
        return None;
    }
    let epoch = u32::from_be_bytes(packet[0..4].try_into().ok()?);
    let mut nonce = [0u8; 12];
    nonce.copy_from_slice(&packet[4..16]);
    let mask = header_mask(hdr_key, group_id, epoch, &nonce);
    let mut plain_hdr = [0u8; 12];
    for i in 0..12 {
        plain_hdr[i] = packet[16 + i] ^ mask[i];
    }
    let counter = u32::from_be_bytes(plain_hdr[0..4].try_into().ok()?);
    let mut stag = [0u8; 8];
    stag.copy_from_slice(&plain_hdr[4..12]);
    Some((epoch, counter, stag, nonce))
}

impl GroupSenderChain {
    pub fn encrypt(
        &mut self,
        hdr_key: &[u8; 32],
        group_id: &str,
        plaintext: &[u8],
    ) -> Result<Vec<u8>, GroupRatchetError> {
        let counter = self.next_counter;
        let mk = kdf_msg_key(&self.chain_key, counter);
        let next_ck = kdf_next_ck(&self.chain_key);
        self.chain_key.zeroize();
        self.chain_key = next_ck;
        self.next_counter = counter
            .checked_add(1)
            .ok_or(GroupRatchetError::CryptoFailed)?;

        let mut nonce_bytes = [0u8; 12];
        rand::rngs::OsRng.fill_bytes(&mut nonce_bytes);

        // G4: encrypt counter || sender_tag
        let mask = header_mask(hdr_key, group_id, self.epoch, &nonce_bytes);
        let mut plain_hdr = [0u8; 12];
        plain_hdr[0..4].copy_from_slice(&counter.to_be_bytes());
        plain_hdr[4..12].copy_from_slice(&self.sender_tag);
        let mut enc_hdr = [0u8; 12];
        for i in 0..12 {
            enc_hdr[i] = plain_hdr[i] ^ mask[i];
        }

        let aad = build_aad(group_id, self.epoch, counter, &self.sender_tag);
        let mk = zeroize::Zeroizing::new(mk);
        let cipher = ChaCha20Poly1305::new((&*mk).into());
        let ct = cipher
            .encrypt(
                Nonce::from_slice(&nonce_bytes),
                Payload {
                    msg: plaintext,
                    aad: &aad,
                },
            )
            .map_err(|_| GroupRatchetError::CryptoFailed)?;

        let mut out = Vec::with_capacity(GRP2_HEADER_LEN + ct.len());
        out.extend_from_slice(&self.epoch.to_be_bytes());
        out.extend_from_slice(&nonce_bytes);
        out.extend_from_slice(&enc_hdr);
        out.extend_from_slice(&ct);
        Ok(out)
    }

    pub fn decrypt(
        &mut self,
        hdr_key: &[u8; 32],
        group_id: &str,
        packet: &[u8],
    ) -> Result<Vec<u8>, GroupRatchetError> {
        let Some((epoch, counter, stag, nonce_bytes)) =
            decrypt_packet_header(hdr_key, group_id, packet)
        else {
            return Err(GroupRatchetError::InvalidPacket);
        };
        let ct = &packet[GRP2_HEADER_LEN..];

        if epoch != self.epoch || stag != self.sender_tag {
            return Err(GroupRatchetError::EpochMismatch);
        }

        let aad = build_aad(group_id, epoch, counter, &stag);

        if let Some(mut mk) = self.skipped.get(&counter).copied() {
            let cipher = ChaCha20Poly1305::new((&mk).into());
            let res = cipher.decrypt(
                Nonce::from_slice(&nonce_bytes),
                Payload { msg: ct, aad: &aad },
            );
            mk.zeroize();
            if res.is_ok() {
                if let Some(mut old) = self.skipped.remove(&counter) {
                    old.zeroize();
                }
            }
            return res.map_err(|_| GroupRatchetError::CryptoFailed);
        }

        if counter < self.next_counter {
            return Err(GroupRatchetError::ReplayDetected);
        }
        let jump = counter - self.next_counter;
        if jump > MAX_GRP_JUMP {
            return Err(GroupRatchetError::SkipLimitExceeded);
        }

        let mut tmp_ck = self.chain_key;
        let mut tmp_n = self.next_counter;
        let mut new_skipped: Vec<(u32, [u8; 32])> = Vec::new();
        while tmp_n < counter {
            let mk_skip = kdf_msg_key(&tmp_ck, tmp_n);
            new_skipped.push((tmp_n, mk_skip));
            let nck = kdf_next_ck(&tmp_ck);
            tmp_ck.zeroize();
            tmp_ck = nck;
            tmp_n += 1;
        }
        let next_cnt = counter
            .checked_add(1)
            .ok_or(GroupRatchetError::InvalidPacket)?;
        let mut target_mk = kdf_msg_key(&tmp_ck, counter);
        let mut final_ck = kdf_next_ck(&tmp_ck);
        tmp_ck.zeroize();

        let cipher = ChaCha20Poly1305::new((&target_mk).into());
        let pt = cipher.decrypt(
            Nonce::from_slice(&nonce_bytes),
            Payload { msg: ct, aad: &aad },
        );
        target_mk.zeroize();

        match pt {
            Ok(plain) => {
                self.chain_key.zeroize();
                self.chain_key = final_ck;
                self.next_counter = next_cnt;
                for (k, v) in new_skipped {
                    self.skipped.insert(k, v);
                    while self.skipped.len() > MAX_GRP_SKIP {
                        if let Some((&oldest_k, _)) = self.skipped.iter().next() {
                            if let Some(mut evicted) = self.skipped.remove(&oldest_k) {
                                evicted.zeroize();
                            }
                        }
                    }
                }
                Ok(plain)
            }
            Err(_) => {
                final_ck.zeroize();
                for (_, mut v) in new_skipped {
                    v.zeroize();
                }
                Err(GroupRatchetError::CryptoFailed)
            }
        }
    }

    pub fn export_state(&self) -> zeroize::Zeroizing<Vec<u8>> {
        let mut out = Vec::with_capacity(4 + 4 + 8 + 32 + 2 + self.skipped.len() * 36);
        out.extend_from_slice(&self.epoch.to_be_bytes());
        out.extend_from_slice(&self.next_counter.to_be_bytes());
        out.extend_from_slice(&self.sender_tag);
        out.extend_from_slice(&self.chain_key);
        let sc = self.skipped.len().min(MAX_GRP_SKIP) as u16;
        out.extend_from_slice(&sc.to_be_bytes());
        for (&k, v) in self.skipped.iter().take(MAX_GRP_SKIP) {
            out.extend_from_slice(&k.to_be_bytes());
            out.extend_from_slice(v);
        }
        zeroize::Zeroizing::new(out)
    }

    pub fn import_state(data: &[u8]) -> Option<Self> {
        if data.len() < 50 {
            return None;
        }
        let epoch = u32::from_be_bytes(data[0..4].try_into().ok()?);
        let next_counter = u32::from_be_bytes(data[4..8].try_into().ok()?);
        let mut sender_tag = [0u8; 8];
        sender_tag.copy_from_slice(&data[8..16]);
        let mut chain_key = [0u8; 32];
        chain_key.copy_from_slice(&data[16..48]);
        let sc = u16::from_be_bytes(data[48..50].try_into().ok()?) as usize;
        if sc > MAX_GRP_SKIP || data.len() < 50 + sc * 36 {
            return None;
        }
        let mut skipped = BTreeMap::new();
        let mut off = 50;
        for _ in 0..sc {
            let k = u32::from_be_bytes(data[off..off + 4].try_into().ok()?);
            let mut v = [0u8; 32];
            v.copy_from_slice(&data[off + 4..off + 36]);
            skipped.insert(k, v);
            off += 36;
        }
        Some(Self {
            epoch,
            next_counter,
            sender_tag,
            chain_key,
            skipped,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_g1_true_forward_secrecy_compromise_cannot_decrypt_past() {
        let hdr_key = [0x42u8; 32];
        let gid = "GRP-FS";
        let mut alice = generate_random_sender_chain(1);
        let mut bob = from_sender_key_snapshot(
            alice.epoch,
            alice.next_counter,
            alice.sender_tag,
            alice.chain_key,
        );

        let p0 = alice.encrypt(&hdr_key, gid, b"past secret 0").unwrap();
        let p1 = alice.encrypt(&hdr_key, gid, b"past secret 1").unwrap();
        assert_eq!(bob.decrypt(&hdr_key, gid, &p0).unwrap(), b"past secret 0");
        assert_eq!(bob.decrypt(&hdr_key, gid, &p1).unwrap(), b"past secret 1");

        // Attacker steals BOTH hdr_key AND Alice's current ratcheted state after msg 1
        let mut attacker_from_current =
            GroupSenderChain::import_state(&alice.export_state()).unwrap();
        assert_eq!(
            attacker_from_current
                .decrypt(&hdr_key, gid, &p0)
                .unwrap_err(),
            GroupRatchetError::ReplayDetected
        );
        assert_eq!(
            attacker_from_current
                .decrypt(&hdr_key, gid, &p1)
                .unwrap_err(),
            GroupRatchetError::ReplayDetected
        );
        // Header is encrypted (G4): raw sender_tag does not appear in plaintext in packet[16..28]
        assert_ne!(&p0[20..28], &alice.sender_tag);
    }

    #[test]
    fn test_g2_late_joiner_after_1000_messages_reads_new_messages() {
        let hdr_key = [0x7Au8; 32];
        let gid = "GRP-LATE";
        let mut alice = generate_random_sender_chain(1);

        let mut old_pkt = Vec::new();
        for i in 0..1000u32 {
            let pkt = alice
                .encrypt(&hdr_key, gid, format!("old-{i}").as_bytes())
                .unwrap();
            if i == 0 {
                old_pkt = pkt;
            }
        }
        // New member joins at message 1000 via current snapshot distributed over 1-to-1 E2EE
        let mut carol = from_sender_key_snapshot(
            alice.epoch,
            alice.next_counter,
            alice.sender_tag,
            alice.chain_key,
        );
        let p1000 = alice.encrypt(&hdr_key, gid, b"welcome carol 1000").unwrap();
        let p1001 = alice.encrypt(&hdr_key, gid, b"msg 1001").unwrap();

        assert_eq!(
            carol.decrypt(&hdr_key, gid, &p1000).unwrap(),
            b"welcome carol 1000"
        );
        assert_eq!(carol.decrypt(&hdr_key, gid, &p1001).unwrap(), b"msg 1001");
        assert_eq!(
            carol.decrypt(&hdr_key, gid, &old_pkt).unwrap_err(),
            GroupRatchetError::ReplayDetected
        );
    }

    #[test]
    fn test_g1_epoch_rotation_isolates_removed_member() {
        let hdr1 = [0x11u8; 32];
        let hdr2 = [0x99u8; 32];
        let gid = "GRP-ROT";
        let mut alice_e2 = generate_random_sender_chain(2);
        let mut removed_bob_e1 = generate_random_sender_chain(1);
        let mut active_carol_e2 = from_sender_key_snapshot(
            alice_e2.epoch,
            alice_e2.next_counter,
            alice_e2.sender_tag,
            alice_e2.chain_key,
        );

        let p_e2 = alice_e2.encrypt(&hdr2, gid, b"after rotation").unwrap();
        assert_eq!(
            removed_bob_e1.decrypt(&hdr1, gid, &p_e2).unwrap_err(),
            GroupRatchetError::EpochMismatch
        );
        assert_eq!(
            active_carol_e2.decrypt(&hdr2, gid, &p_e2).unwrap(),
            b"after rotation"
        );
    }
}
