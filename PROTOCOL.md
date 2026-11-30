# Farlo Messenger — Protocol Specification (v5.1.0)

This document specifies the cryptographic and transport protocol implemented in **Farlo v5.1.0** (`desertcomm-v3` Rust core + `app-android` Kotlin client). It describes only mechanisms that are actively compiled, wired, and verified in this repository, and explicitly notes current scope limits.

## 1. Identity & Key Binding
- **Static Keys**: Persistent `X25519` static keypair + domain-separated `Ed25519` signing keypair (`farlo-v48-ed25519-sender-auth`).
- **128-Bit Identity (`DC-`)**: `ID = "DC-" + HEX_UPPER(BLAKE3_derive("farlo-v5-identity-128", ed25519_vk || x25519_pub)[0..16])` (35 chars).
- **Contact Exchange & Pinning**: UTF-8 QR codes (camera scan, shareable PNG card, or gallery import) carry `DC-{32hex}:{X25519_b64}.{Ed25519_b64}`. Keys not hashing to the claimed ID or conflicting with pinned keys are rejected. Direct camera scans auto-verify the contact.
- **Safety Numbers**: 30-digit fingerprints (50 rounds `SHA-256`) over canonical `(ID, X25519, Ed25519)` for 1-to-1 chats, and over `(groupId, epoch, groupHdrKey)` for groups.

## 2. Canonical Message Authentication & Disappearing Messages (`MSG2|v5`)
- Every 1-to-1 and group payload is wrapped in `MSG2|v5|{senderId}|{scopeId}|{msgUid}|{timestampMs}|{x25519_b64}.{ed25519_sig_b64}|{body}`.
- Receivers verify the `Ed25519` signature, enforce 128-bit ID binding, reject timestamps outside `[-24h, +10m]`, deduplicate `(senderId:msgUid)` in a persistent ordered FIFO ring (`2,000` entries), and reject any incoming message colliding with an existing conversation `uid`.
- **Disappearing Messages**: `expiresAtMs` and `uid` are persisted in encrypted history and swept on startup; local expiry deletion binds both `uid` and message direction (`isMe`) and unwraps `EXP|` and group sender prefixes before deleting media vault files.

## 3. 1-to-1 Hybrid Post-Quantum Double Ratchet (`PQR2:`)
- `ML-KEM-768 + X25519` handshake (`PQ_OFFER` / `PQ_ACCEPT`) with dedicated ephemeral `X25519` ratchet key.
- 36-byte ratchet header encrypted via `BLAKE3` XOF (`hdr_key || nonce[12]`) and bound as `ChaCha20-Poly1305` `AAD`; zero cleartext sender tags on the wire (`pqRatchetDecryptAny`).
- Bounded skip cache (`MAX_SKIP = 64`, `MAX_JUMP = 512`), synchronous persistence before send, and no automatic broadcast `PQ_OFFER` on undecryptable packets.

## 4. Group E2EE (Paused in v5.1.0 pending Admin-signed OpenMLS in v5.1)
- Every group has an immutable dminId who signs canonical GRP-ROSTER-V51 membership lists carrying verified (memberId, X25519, Ed25519) tuples. GRP_SK| distribution and GRP_SK_REQ| replies are strictly gated to verified roster members over PQR2:, each sender_tag is bound to its authenticated owner (stag -> senderId), and Admin Add/Kick rotates to epoch + 1 isolating removed members.
- Local encrypted chat history uses structured JSON_V5| format and strict UUID validation on incoming msgUid (R3).

### Legacy Group Ratchet Notes (`GRP2:`)
- **Per-Sender Random Chain Keys**: Each sender initializes a random 32-byte `chain_key` and random 8-byte `sender_tag` (`OsRng`) per `(groupId, epoch)` — NOT derived from the stored group header key. Each message advances `chain_key` via `BLAKE3` and immediately zeroizes the previous key (Forward Secrecy).
- **1-to-1 Distribution & Late Joiners**: Current sender-key snapshots `(epoch, counter, sender_tag, current_ck)` are distributed over 1-to-1 E2EE channels (`GRP_SK|` / `GRP_SK_REQ|`), allowing late joiners (even after 1,000+ messages) to decrypt new messages without decrypting past ones.
- **Encrypted Header & Verify-Before-Commit**: `(counter || sender_tag)` is encrypted using a `BLAKE3` mask keyed by `(groupHdrKey, groupId, epoch, nonce)` and bound as `AAD`. Receiver chain state is committed ONLY AFTER `MSG2|v5` `Ed25519` signature verification passes.
- **Current Scope Limit**: Group membership management is currently QR-invite + manual Epoch rotation (full authenticated membership / `OpenMLS` is planned for `v5.1`).

## 5. Transport & Off-Grid Layer
- **Global Online (Nostr `kind 1059`) & Fail-Closed Tor**: When Tor is required and not ready, all outbound network calls (both WebSocket relays and `postRaw` HTTP) are blocked.
- **Signed BLE L2CAP & Blind-Hop DTN**:
  - 15-byte BLE advertising beacon (`DC-{8hex}|{PSM}`) and shard reassembly sorted by `shardIdx`.
  - 160-byte `Ed25519`-signed BLE handshake (`BLE-HS-V5|`) binding `ephPub`, `staticXPub`, peer ephemeral key, derived 128-bit ID, advertised beacon prefix, and pinned peer keys.
  - `BlindDtnStore::remove_exact_payload` removes a single bundle on signed `ACK` without refreshing remaining bundles' 24h TTLs; BLE peer retries use a 60-second cooldown.

## 6. Local Device Protections & Tests
- 100% open-source Rust (`libdesertcomm_v3.so`), `FLAG_SECURE` enabled by default (toggleable in Settings), legacy unencrypted `filesDir/farlo_media` wiped on startup, and `cargo test -p blind-crypto -p dtn-router` verifies PQ ratchet, group forward secrecy, 1,000-message late joiner, and epoch isolation.