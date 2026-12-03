# Farlo Messenger (v5.2.2)

[![Farlo CI](https://github.com/mohamd420/farlo-messenger/actions/workflows/ci.yml/badge.svg)](https://github.com/mohamd420/farlo-messenger/actions/workflows/ci.yml)
[![Latest Release](https://img.shields.io/github/v/release/mohamd420/farlo-messenger)](https://github.com/mohamd420/farlo-messenger/releases/latest)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

**Farlo** is a 100% open-source (`GPL-3.0`), self-contained Android + Rust end-to-end encrypted messenger designed to work both **globally over Nostr relays (with optional fail-closed Embedded Tor)** and **completely off-grid via Bluetooth LE (L2CAP) + Wi-Fi Direct + Blind-Hop DTN** — with zero central servers and zero Google Play Services dependencies.

## Key Security & Architecture Highlights (v5.2.2)
- **100% Open-Source Rust Cryptography (`libdesertcomm_v3.so`)**: Built and stripped (`strip = true`, `lto = "thin"`) directly from `desertcomm-v3` with `OsRng`, `zeroize::Zeroizing`, and `was_contributory()` checks across all X25519 Diffie-Hellman steps.
- **128-Bit Key-Bound Identities & Safety Numbers**: `DC-{32hex}` IDs cryptographically derived from `BLAKE3(Ed25519 || X25519)` with strict key pinning on QR scan/import and fingerprint-bound Safety Number verification.
- **Hybrid Post-Quantum 1-to-1 E2EE (`PQR2:`)**: `ML-KEM-768 + X25519` atomic verify-before-commit Double Ratchet with encrypted 36-byte headers, zero cleartext sender tags, and Keystore `AES-GCM` AAD persistence.
- **Admin-Signed Group E2EE (`GRP2:`)**: `Ed25519`-signed group rosters bound to `keyHashB64` and monotonic `epoch` (`1..1,000,000`), independent per-sender `BLAKE3` ratchet chains, manual **Epoch Key Rotation**, and **Leave Group** support.
- **Zero-Leak Embedded Tor & Calls**: Fail-closed Tor transport (`applyTorNoLeakSocks`) eliminating OkHttp local DNS leaks with `.onion` support, native `k256` Schnorr Nostr signing/verification, anti-DNS-rebinding `safeDns`, optional **TURN Relay-Only** encrypted custom TURN configuration, and SSRF-hardened `sada-server/docker-compose.yml`.
- **Off-Grid BLE L2CAP + Wi-Fi Direct + Blind-Hop DTN**: 160-byte `Ed25519`-signed BLE handshakes with replay filtering and per-session ephemeral keys, saved-peer gating, and 24h blind store-and-forward preserved until signed `ACK`.
- **Local Storage & Privacy**: Keystore AAD-wrapped PBKDF2 App Lock PIN with monotonic `elapsedRealtime()` + `BOOT_COUNT` lockout, private lock-screen notifications, `FLAG_SECURE`, in-memory decryption/playback for images (`HDIMG`) and voice notes (`VOICE`/`PTT`/`HDVOICE`), and full Arabic / English bilingual UI.

## Documentation
- [Security Policy (`SECURITY.md`)](SECURITY.md)
- [Threat Model (`docs/THREAT-MODEL.md`)](docs/THREAT-MODEL.md)
- [Architectural Security Decisions (`docs/SECURITY-DECISIONS.md`)](docs/SECURITY-DECISIONS.md)
- [Technical Protocol Specification (`PROTOCOL.md`)](PROTOCOL.md)

## Building from Source

### 1. Rust Core (`desertcomm-v3`)

    cd desertcomm-v3
    cargo test -p blind-crypto -p dtn-router
    RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384" cargo ndk -t arm64-v8a -o ../app-android/app/src/main/jniLibs build --release -p desertcomm-ffi

### 2. Android APK (`app-android`)

    cd app-android
    ./gradlew assembleRelease --no-daemon

## License
GNU General Public License v3.0 — see [LICENSE](LICENSE).