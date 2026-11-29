# Farlo Messenger (v5.0.0)

**Farlo** is a 100% open-source (`GPL-3.0`), self-contained Android + Rust end-to-end encrypted messenger designed to work both **globally over Nostr relays (with optional fail-closed Embedded Tor)** and **completely off-grid via Bluetooth LE (L2CAP) + Blind-Hop DTN** — with zero central servers and zero Google Play Services dependencies.

## Key Security & Architecture Highlights (v5.0.0)
- **100% Open-Source Rust Cryptography (`libdesertcomm_v3.so`)**: Built directly from `desertcomm-v3`; all legacy proprietary binaries have been removed.
- **128-Bit Key-Bound Identities**: `DC-{32hex}` IDs cryptographically derived from `BLAKE3(Ed25519 || X25519)` with strict key pinning on QR scan/import.
- **Hybrid Post-Quantum 1-to-1 E2EE (`PQR2:`)**: `ML-KEM-768 + X25519` Double Ratchet with encrypted ratchet headers (`BLAKE3` XOF + `ChaCha20-Poly1305` AAD), zero cleartext sender metadata, synchronous state persistence, and bounded DoS-safe skip cache (`MAX_SKIP = 64`).
- **Ratcheted Group E2EE (`GRP2:`)**: Independent per-sender `BLAKE3` ratchet chains for Forward Secrecy, manual **Epoch Key Rotation** to isolate departed members, **Leave Group** support, and deterministic Group Safety Numbers.
- **Canonical Signatures & Anti-Replay (`MSG2|v5`)**: Every 1-to-1 and group message is `Ed25519`-signed over sender, scope, message UID, timestamp (`24h` window), and body, with persistent ordered FIFO deduplication.
- **Signed Off-Grid BLE + Blind-Hop DTN**: 128-byte `Ed25519`-signed BLE L2CAP handshake, automatic nearby peer/relay discovery (`15-byte` beacon), and 24h DTN store-and-forward preserved until signed `ACK`.
- **Fail-Closed Embedded Tor**: Blocks direct WebSocket connections until the embedded Tor SOCKS5 proxy is ready.
- **Privacy & UX**: `FLAG_SECURE` screen protection (toggleable in Settings), shareable QR PNG cards & gallery QR import, separate **Chats** and **Contacts** tabs, WhatsApp/Telegram-style Chat/Group Info sheet, synced Display Names, media vault deletion on message delete, and full Arabic / English bilingual UI.

See [PROTOCOL.md](PROTOCOL.md) for the full technical specification.

## Building from Source

### 1. Rust Core (`desertcomm-v3`)

    cd desertcomm-v3
    cargo test -p blind-crypto
    RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384" cargo ndk -t arm64-v8a -o ../app-android/app/src/main/jniLibs build --release -p desertcomm-ffi

### 2. Android APK (`app-android`)

    cd app-android
    ./gradlew assembleRelease --no-daemon

## License
Licensed under **GNU GPL v3.0**.