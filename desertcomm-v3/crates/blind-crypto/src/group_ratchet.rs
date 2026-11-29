use chacha20poly1305::{
    aead::{Aead, KeyInit, Payload},
    ChaCha20Poly1305, Nonce,
};
use rand::RngCore;
use std::collections::BTreeMap;
use zeroize::Zeroize;

pub const MAX_GRP_SKIP: usize = 64;
pub const MAX_GRP_JUMP: u32 = 256;
pub const GRP2_HEADER_LEN: usize = 4 + 4 + 8 + 12; // epoch(4) + counter(4) + sender_tag(8) + nonce(12)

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

pub fn derive_sender_tag(root_key: &[u8; 32], sender_id: &str) -> [u8; 8] {
    let mut input = Vec::with_capacity(32 + sender_id.len());
    input.extend_from_slice(root_key);
    input.extend_from_slice(sender_id.as_bytes());
    let full = blake3::derive_key("farlo-v5-grp-stag", &input);
    let mut tag = [0u8; 8];
    tag.copy_from_slice(&full[..8]);
    tag
}

fn derive_initial_ck(root_key: &[u8; 32], epoch: u32, group_id: &str, sender_tag: &[u8; 8]) -> [u8; 32] {
    let mut input = Vec::with_capacity(32 + 4 + group_id.len() + 1 + 8);
    input.extend_from_slice(root_key);
    input.extend_from_slice(&epoch.to_be_bytes());
    input.extend_from_slice(group_id.as_bytes());
    input.push(b'|');
    input.extend_from_slice(sender_tag);
    blake3::derive_key("farlo-v5-grp-sender-ck", &input)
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

impl GroupSenderChain {
    pub fn new(root_key: &[u8; 32], epoch: u32, group_id: &str, sender_tag: [u8; 8]) -> Self {
        let ck = derive_initial_ck(root_key, epoch, group_id, &sender_tag);
        Self {
            epoch,
            next_counter: 0,
            sender_tag,
            chain_key: ck,
            skipped: BTreeMap::new(),
        }
    }

    pub fn encrypt(&mut self, group_id: &str, plaintext: &[u8]) -> Result<Vec<u8>, GroupRatchetError> {
        let counter = self.next_counter;
        let mut mk = kdf_msg_key(&self.chain_key, counter);
        let next_ck = kdf_next_ck(&self.chain_key);
        self.chain_key.zeroize();
        self.chain_key = next_ck;
        self.next_counter = counter.checked_add(1).ok_or(GroupRatchetError::CryptoFailed)?;

        let mut nonce_bytes = [0u8; 12];
        rand::rngs::OsRng.fill_bytes(&mut nonce_bytes);
        let aad = build_aad(group_id, self.epoch, counter, &self.sender_tag);
        let cipher = ChaCha20Poly1305::new((&mk).into());
        let ct = cipher
            .encrypt(Nonce::from_slice(&nonce_bytes), Payload { msg: plaintext, aad: &aad })
            .map_err(|_| GroupRatchetError::CryptoFailed)?;
        mk.zeroize();

        let mut out = Vec::with_capacity(GRP2_HEADER_LEN + ct.len());
        out.extend_from_slice(&self.epoch.to_be_bytes());
        out.extend_from_slice(&counter.to_be_bytes());
        out.extend_from_slice(&self.sender_tag);
        out.extend_from_slice(&nonce_bytes);
        out.extend_from_slice(&ct);
        Ok(out)
    }

    pub fn decrypt(&mut self, group_id: &str, packet: &[u8]) -> Result<Vec<u8>, GroupRatchetError> {
        if packet.len() < GRP2_HEADER_LEN + 16 {
            return Err(GroupRatchetError::InvalidPacket);
        }
        let epoch = u32::from_be_bytes(packet[0..4].try_into().unwrap());
        let counter = u32::from_be_bytes(packet[4..8].try_into().unwrap());
        let mut stag = [0u8; 8];
        stag.copy_from_slice(&packet[8..16]);
        let nonce_bytes = &packet[16..28];
        let ct = &packet[28..];

        if epoch != self.epoch || stag != self.sender_tag {
            return Err(GroupRatchetError::EpochMismatch);
        }

        let aad = build_aad(group_id, epoch, counter, &stag);

        if let Some(mut mk) = self.skipped.remove(&counter) {
            let cipher = ChaCha20Poly1305::new((&mk).into());
            let res = cipher.decrypt(Nonce::from_slice(nonce_bytes), Payload { msg: ct, aad: &aad });
            mk.zeroize();
            return res.map_err(|_| GroupRatchetError::CryptoFailed);
        }

        if counter < self.next_counter {
            return Err(GroupRatchetError::ReplayDetected);
        }
        let jump = counter - self.next_counter;
        if jump > MAX_GRP_JUMP {
            return Err(GroupRatchetError::SkipLimitExceeded);
        }

        // Advance tentative chain and decrypt BEFORE committing state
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
        let mut target_mk = kdf_msg_key(&tmp_ck, counter);
        let final_ck = kdf_next_ck(&tmp_ck);
        tmp_ck.zeroize();

        let cipher = ChaCha20Poly1305::new((&target_mk).into());
        let pt = cipher.decrypt(Nonce::from_slice(nonce_bytes), Payload { msg: ct, aad: &aad });
        target_mk.zeroize();

        match pt {
            Ok(plain) => {
                self.chain_key.zeroize();
                self.chain_key = final_ck;
                self.next_counter = counter + 1;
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
                for (_, mut v) in new_skipped {
                    v.zeroize();
                }
                Err(GroupRatchetError::CryptoFailed)
            }
        }
    }

    pub fn export_state(&self) -> Vec<u8> {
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
        out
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

pub fn extract_packet_header(packet: &[u8]) -> Option<(u32, u32, [u8; 8])> {
    if packet.len() < GRP2_HEADER_LEN + 16 {
        return None;
    }
    let epoch = u32::from_be_bytes(packet[0..4].try_into().ok()?);
    let counter = u32::from_be_bytes(packet[4..8].try_into().ok()?);
    let mut stag = [0u8; 8];
    stag.copy_from_slice(&packet[8..16]);
    Some((epoch, counter, stag))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_group_ratchet_forward_secrecy_and_replay_rejection() {
        let root = [0x42u8; 32];
        let gid = "GRP-TEST1234";
        let tag = derive_sender_tag(&root, "DC-ALICE");
        let mut alice = GroupSenderChain::new(&root, 1, gid, tag);
        let mut bob = GroupSenderChain::new(&root, 1, gid, tag);

        let ck0 = alice.chain_key;
        let p0 = alice.encrypt(gid, b"hello group 0").unwrap();
        let ck1 = alice.chain_key;
        assert_ne!(ck0, ck1, "chain key must ratchet forward after every message");
        let p1 = alice.encrypt(gid, b"hello group 1").unwrap();

        assert_eq!(bob.decrypt(gid, &p0).unwrap(), b"hello group 0");
        assert_eq!(bob.decrypt(gid, &p1).unwrap(), b"hello group 1");
        assert_eq!(bob.decrypt(gid, &p0).unwrap_err(), GroupRatchetError::ReplayDetected);

        let exported = bob.export_state();
        let mut bob_restored = GroupSenderChain::import_state(&exported).unwrap();
        let p2 = alice.encrypt(gid, b"after restart").unwrap();
        assert_eq!(bob_restored.decrypt(gid, &p2).unwrap(), b"after restart");
    }

    #[test]
    fn test_group_ratchet_out_of_order_and_skip_eviction() {
        let root = [0x7Au8; 32];
        let gid = "GRP-SKIP";
        let tag = derive_sender_tag(&root, "DC-ALICE");
        let mut alice = GroupSenderChain::new(&root, 1, gid, tag);
        let mut bob = GroupSenderChain::new(&root, 1, gid, tag);

        let mut packets = Vec::new();
        for i in 0..72u32 {
            packets.push(alice.encrypt(gid, format!("m-{i}").as_bytes()).unwrap());
        }
        // Receive #71 first -> skips 0..70, bounded to MAX_GRP_SKIP (64)
        assert_eq!(bob.decrypt(gid, &packets[71]).unwrap(), b"m-71");
        assert_eq!(bob.skipped.len(), MAX_GRP_SKIP);
        // Recent skipped (#10) still decrypts; oldest evicted (#0) fails
        assert_eq!(bob.decrypt(gid, &packets[10]).unwrap(), b"m-10");
        assert_eq!(bob.decrypt(gid, &packets[0]).unwrap_err(), GroupRatchetError::ReplayDetected);
    }

    #[test]
    fn test_group_ratchet_epoch_rotation_isolates_removed_member() {
        let root1 = [0x11u8; 32];
        let root2 = [0x99u8; 32];
        let gid = "GRP-ROTATE";
        let tag1 = derive_sender_tag(&root1, "DC-ALICE");
        let tag2 = derive_sender_tag(&root2, "DC-ALICE");

        let mut alice_e2 = GroupSenderChain::new(&root2, 2, gid, tag2);
        let mut removed_bob_e1 = GroupSenderChain::new(&root1, 1, gid, tag1);
        let mut active_carol_e2 = GroupSenderChain::new(&root2, 2, gid, tag2);

        let p_e2 = alice_e2.encrypt(gid, b"secret after removal").unwrap();
        assert_eq!(removed_bob_e1.decrypt(gid, &p_e2).unwrap_err(), GroupRatchetError::EpochMismatch);
        assert_eq!(active_carol_e2.decrypt(gid, &p_e2).unwrap(), b"secret after removal");
    }
}