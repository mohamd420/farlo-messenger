# Changelog — Farlo Messenger

## [6.1.0] - In Development (dev branch)
### Architecture & Code Quality
- Modularized MainActivity.kt (3,454 -> 1,208 lines) into dedicated Compose screens: HomeScreen, ChatScreen, SettingsScreen, ChatInfoScreen, PinLockDialogs, QrAndSystemDialogs, and FarloUiHelpers.
- Extracted EnvelopeCodec and MessageNotificationHelper from ChatRepository with expanded JVM unit tests.
- Added ARCHITECTURE.md and CHANGELOG.md for transparent security review.
### Security & Reliability
- Fixed WispLanMesh UDP broadcast starvation by separating rxExecutor and txExecutor.
- Rebuilt libdesertcomm_v3.so with --remap-path-prefix to strip host build paths, removed orphan generateElligatorKeypair export (exact 41/41 JNI parity), and wrapped deriveCrv passphrase in Zeroizing<String>.
- Added 25MB pre-read cap in ImageHelper.compressUriToBase64.

## [6.0.1] - 2026-12-07
- Fixed selection top bar actions (Delete, Reply, Copy, Forward) blocked by the floating reaction popup.
- Fixed background voice call microphone muting on Android 11+ via FOREGROUND_SERVICE_MICROPHONE promotion.
- Fixed Wi-Fi Direct restart after toggling Tor off and backup app language restoration.

## [6.0.0] - 2026-12-07
- Upgraded ML-KEM-768 + X25519 hybrid PQ Double Ratchet with full handshake transcript binding (farlo-v6-pq-hybrid-root).
- Added daily rotating Nostr pair/group tags, rotating BLE beacons, fail-closed Embedded Tor without DNS leaks, SSRF-blocking safeDns, and PBKDF2-600k encrypted backups.
- Added Group Admin chat lock/unlock, live group rename sync, and floating reaction bar.

## [5.2.8] - 2026-12-03
- 100% FOSS GPL-3.0 baseline with Rust cryptographic core, Nostr kind 1059, BLE L2CAP, Wi-Fi Direct, and Blind-Hop DTN.
