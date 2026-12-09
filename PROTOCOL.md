# Farlo Messenger Protocol Specification (v6.1.0)

## 1. Identity Model
- Self-certifying 128-bit identity (DC-<32 hex>) derived from BLAKE3(Ed25519_pub || X25519_pub) with no central server or phone number.
- All MSG2|v5 payloads are signed with Ed25519 and verified via constant-time expected_vk pinning + verify_strict inside Rust (desertcomm-ffi).

## 2. Hybrid Post-Quantum 1-to-1 Session (PQR2:)
- Handshake combines ML-KEM-768 + X25519 with was_contributory() checks and full transcript binding (farlo-v6-pq-hybrid-root over x_ss || pq_ss || init_x || resp_x || peer_ek || ct).
- Ratchet uses Header-Encrypted Double Ratchet (12-byte nonce + 40-byte encrypted header + ChaCha20-Poly1305 AEAD), atomic Verify-Before-Commit (trial.clone()), and Zeroizing key hygiene.
- Optional Strict PQ Mode queues initial 1-to-1 messages until PQ_ACCEPT completes instead of falling back to BOX:.

## 3. Metadata-Resistant Routing (pairDayTag & grpDayTag)
- 1-to-1 Pairwise Daily Tags: Once a PQ session is active, 1-to-1 envelopes route via BLAKE3("farlo-v6-pair-day-tag" || X25519(myPriv, peerPub) || utc_day)[0..8] with a +-1 day receive window. Static blindDestTag is used only for initial introduction.
- Group Daily Tags: Groups rotate #p tags daily via SHA-256("GRP-DAY|" || gid || utc_day || group_key)[0..8].
- Envelope Padding: PAD| buckets span 256, 512, 1024, 2048, 4096, 8192, 16384, 32768, 65536 bytes (retaining 1024 for 1400B UDP MTU).

## 4. Authenticated Groups (GRP2:)
- Membership and admin authority are enforced via Ed25519-signed SignedGroupRoster bound to epoch and SHA-256(group_key).
- Each member 8-byte sender_tag is derived deterministically from BLAKE3("farlo-v6-group-sender-tag" || group_key || epoch || sender_ed_pub)[0..8] to prevent Sender-Tag Squatting.
- GRP_WELCOME|, GRP_SK|, and GRP_HIST| are strictly restricted to PQR2: on both send and receive (never accepted over BOX:).
- Group chain encrypt/decrypt operations are serialized per group via groupLock(gid).

## 5. Off-Grid & Tor Transport Security
- BLE L2CAP: 15-minute rotating FARLO-* beacons, 168-byte signed X25519 + Ed25519 handshake, 5-second timeout, and MAC failure cooldown.
- Tor Isolation: Fail-closed applyTorNoLeakSocks (zero local DNS leaks) disables WebRTC, WISP LAN, and active BLE peer links; HDIMG|/HDVOICE| auto-download is disabled outside Tor.

## 6. Documented Trade-Offs & v6.2+ Roadmap
- Non-Repudiation (No Cryptographic Deniability): Signing MSG2|v5 with static Ed25519 prioritizes verifiable sender authenticity across untrusted offline DTN/mesh relays over deniability.
- First-Contact BLE (TOFU): Initial BLE links with unpinned peers use Trust-On-First-Use until verified out-of-band via QR / Safety Number.
- Planned for v6.2+: Periodic ML-KEM-768 re-encapsulation (PQ PCS), PQR3: 4-byte rotating session hint (O(1) lookup), and SQLCipher local metadata database.
