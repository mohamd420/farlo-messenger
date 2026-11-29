# Farlo Messenger — Protocol Specification (v5.0.0)

This document specifies the cryptographic and transport protocol implemented in **Farlo v5.0.0** (`desertcomm-v3` Rust core + `app-android` Kotlin client). It describes only mechanisms that are actively compiled, wired, and verified in this repository.

## 1. Identity & Key Binding
- **Static Keys**: Each device generates a persistent `X25519` static keypair and derives its `Ed25519` signing keypair via domain-separated KDF (`farlo-v48-ed25519-sender-auth`).
- **128-Bit Identity (`DC-`)**: `ID = "DC-" + HEX_UPPER(BLAKE3_derive("farlo-v5-identity-128", ed25519_vk || x25519_pub)[0..16])` (35 characters total).
- **Contact Exchange & Pinning**: QR codes (camera scan, shareable PNG card, or gallery import) carry `DC-{32hex}:{X25519_b64}.{Ed25519_b64}`. Clients reject any contact code whose keys do not hash to the claimed 128-bit ID or conflict with previously pinned keys.
- **Safety Numbers**:
  - **1-to-1**: 30-digit fingerprint derived from canonical ordering of both peers' `(ID, X25519_pub, Ed25519_vk)` via 50 rounds of `SHA-256`. Direct camera scans auto-mark the contact verified.
  - **Groups**: 30-digit fingerprint derived from `SHA-256("farlo-v5-group-safety|" || groupId || "|" || epoch || "|" || groupKey32)` (50 rounds), matching across all members and updating on every Epoch rotation.

## 2. Canonical Message Authentication (`MSG2|v5`)
Every 1-to-1 and group payload is wrapped in a signed canonical envelope:
`MSG2|v5|{senderId}|{scopeId}|{msgUid}|{timestampMs}|{x25519_b64}.{ed25519_sig_b64}|{body}`
- **Verification**: Receivers verify the `Ed25519` signature, enforce 128-bit ID binding, reject timestamps outside `[-24h, +10m]`, and deduplicate `(senderId:msgUid)` in an ordered persistent FIFO ring (`2,000` entries).
- **No Unauthenticated Fallback**: Legacy `MSG|` and cleartext fallbacks are removed.

## 3. 1-to-1 Hybrid Post-Quantum Double Ratchet (`PQR2:`)
- **Handshake**: `ML-KEM-768` + `X25519` hybrid key exchange (`PQ_OFFER` / `PQ_ACCEPT`) with a dedicated ephemeral `X25519` ratchet key and deterministic tie-breaker (`localId > sender`) on simultaneous offers.
- **Encrypted Header & Zero Cleartext Sender Metadata**:
  - Each `PQR2:` packet encrypts its 36-byte ratchet header (`dh_pub[32] || counter[4]`) using a `BLAKE3` XOF keystream keyed by `hdr_key || nonce[12]`.
  - Payload is encrypted with `ChaCha20-Poly1305` binding the 36-byte header as `AAD`.
  - Receivers decrypt via `pqRatchetDecryptAny` without cleartext sender tags on the wire.
- **DoS & Crash Safety**:
  - Skipped-key cache is bounded (`MAX_SKIP = 64`, `MAX_JUMP = 512`), evicting and zeroizing the oldest skipped key on overflow.
  - Session state is persisted synchronously to `HardwareKeystore` before transmission and after decryption.
  - Undecryptable `PQR2:` packets surface a UI warning and trigger rate-limited `PQ_OFFER` resynchronization.

## 4. Group E2EE Sender-Key Ratchet (`GRP2:`)
- **Per-Sender Chain**: Each `(groupId, epoch, sender)` derives an independent `BLAKE3` chain key (`farlo-v5-grp-sender-ck`). Each message derives `MK_n` (`farlo-v5-grp-msg-key`), advances `CK_{n+1}` (`farlo-v5-grp-next-ck`), and immediately zeroizes `CK_n` (Forward Secrecy).
- **Wire Format**: `[epoch: 4B][counter: 4B][sender_tag: 8B][nonce: 12B][ChaCha20-Poly1305 CT + 16B tag]` where `sender_tag = BLAKE3("farlo-v5-grp-stag", root_key || sender_id)[0..8]` and `AAD = "farlo-v5-grp2|" || group_id || epoch || counter || sender_tag`.
- **Out-of-Order & Replay Protection**: Bounded skipped-key cache (`MAX_GRP_SKIP = 64`, `MAX_GRP_JUMP = 256`); replayed counters and mismatched epochs are rejected.
- **Epoch Rotation & Leave**: Rotating the group key increments `epoch`, generates a fresh 32-byte root key, wipes old chain states, and issues a new invite QR (`GRP|{id}|{name}|{key_b64}|{epoch}`). Leaving sends an authenticated `GRP_LEAVE|` notice and wipes local group keys and history.

## 5. Transport & Off-Grid Layer
- **Global Online (Nostr `kind 1059`)**: Publishes blinded DTN envelopes across 4 verified relays (`nostr.oxtr.dev`, `relay.snort.social`, `relay.primal.net`, `nostr.bitcoiner.social`) with `["OK", id, true]` confirmation.
- **Embedded Tor Fail-Closed**: When Tor mode is enabled, `OnlineBlindRelay` blocks all direct WebSocket connections until the embedded Tor SOCKS5 proxy is ready.
- **BLE L2CAP & Blind-Hop DTN**:
  - Advertises a compact 15-byte beacon (`DC-{8hex}|{PSM}`) within the 31-byte BLE legacy advertising limit.
  - Authenticates every BLE L2CAP link with a 128-byte `Ed25519`-signed handshake (`BLE-HS-V5|`).
  - Automatically connects to nearby Farlo peers/relays to forward queued DTN bundles, preserving original 24h TTLs until signed `ACK` confirmation or natural expiry.

## 6. Local Device Protections
- 100% open-source native library (`libdesertcomm_v3.so`); no proprietary crypto blobs.
- `FLAG_SECURE` enabled by default (toggleable in Settings).
- Encrypted media vault files are deleted when their message or chat is deleted.
- Encrypted backups exclude public identity keys (`static_pub_b64`, `static_ed_pub_b64`) and rely on user passphrase protection.

## 7. Cryptographic Unit Tests
Run `cargo test -p blind-crypto` inside `desertcomm-v3` (9 tests covering PQ ratchet persistence, 70-drop skip eviction, group forward secrecy, replay rejection, out-of-order group delivery, and epoch rotation isolation).