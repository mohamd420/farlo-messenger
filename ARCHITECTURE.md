# Farlo Messenger — Architecture Overview

Farlo Messenger is a 100% FOSS (GPL-3.0-only) hybrid online/off-grid Android messenger built with Kotlin/Jetpack Compose and an open-source Rust cryptographic core (`libdesertcomm_v3.so`).

## Repository Layout
- `desertcomm-v3/crates/blind-crypto`: ML-KEM-768 + X25519 hybrid PQ Double Ratchet (`PQR2:`), deterministic Group Sender-Key Ratchet (`GRP2:`), Noise IK, and Ed25519/k256 primitives.
- `desertcomm-v3/crates/dtn-router`: Blind-Hop Delay-Tolerant Networking (DTN) queue, TTL expiry, and bundle deduplication.
- `desertcomm-v3/crates/desertcomm-ffi`: Strict JNI bridge exposing 41 verified symbols to `NativeBridgeV3.kt`.
- `desertcomm-v3/crates/{dsp-modem,fec-interleaver,framing-clock-core}`: Acoustic/FEC/clock primitives for off-grid transport.
- `app-android/app/src/main/java/com/desertcomm/`:
  - `core/`: `ChatRepository`, `GroupAdminManager`, `EncryptedBackupManager`, `EncryptedMediaTransfer`, `NativeBridgeV3`, `ImageHelper`.
  - `p2p/`: `OnlineBlindRelay` (Nostr kind 1059 + ntfy), `EmbeddedTorManager` (fail-closed SOCKS5), `WifiDirectManager`, `WispLanMesh`, `SadaCallManager` (WebRTC).
  - `security/`: `HardwareKeystore` (Android Keystore StrongBox/TEE AES-256-GCM with domain-separated AAD).
  - `service/`: `DesertCommFgService` (foreground connectedDevice/dataSync/microphone service).
  - `ui/`: Compose UI, strings, and theme components.
- `sada-server/`: Self-hosted hardened Docker Compose stack (`ntfy` + `nostr-rs-relay` + `coturn` with SSRF blocks).

## Data & Crypto Flow
1. **Identity**: 128-bit `DC-{32hex}` derived from `BLAKE3(Ed25519 || X25519)` stored wrapped in Android Keystore.
2. **1-to-1 Messaging**: `PQR2:` ML-KEM-768 + X25519 hybrid root (`farlo-v6-pq-hybrid-root`) -> atomic header-encrypted Double Ratchet -> signed `MSG2|v5|` envelope.
3. **Group Messaging**: Ed25519-signed `SignedGroupRoster` bound to `sha256(groupKey)` and monotonic `epoch`, distributed strictly over `PQR2:`, with deterministic sender tags (`GRP2:`).
4. **Transports**: Online via Nostr daily rotating tags (`pairDayTag`/`grpDayTag`) with optional fail-closed Tor; Off-grid via 168-byte signed BLE L2CAP handshakes, Wi-Fi Direct, WISP LAN multicast, and Blind-Hop DTN.

## Historical Naming Compatibility
The Android package ID (com.desertcomm) and internal prefixes (Sada*, SADA_BK2|) are intentionally preserved from the original project codename to guarantee seamless in-place app updates and encrypted backup compatibility for existing users.
