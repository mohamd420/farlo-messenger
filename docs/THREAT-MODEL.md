# Threat Model — Farlo Messenger (v6.1.0)

## 1. Security Goals
Farlo Messenger is designed to provide confidential, integrity-protected, and censorship-resilient messaging both **online** (Nostr `kind 1059` + optional fail-closed Embedded Tor) and **off-grid** (BLE L2CAP + Wi-Fi Direct + Blind-Hop DTN) with zero Google Play Services dependencies.

## 2. Adversaries Considered
- **Passive Network Observer / ISP**: Protected via E2EE (`ML-KEM-768 + X25519` Double Ratchet), Nostr TLS, and optional fail-closed Embedded Tor (`applyTorNoLeakSocks` with zero local DNS leaks and `.onion` support).
- **Malicious Relay / DTN Carrier**: Protected via end-to-end AEAD encryption, native `k256` Schnorr event verification, `Ed25519` sender signatures (`MSG2|v5`), and blind store-and-forward envelopes.
- **Active Remote Stranger / Zero-Click Attacker**: Protected via strict `savedPeers` gating on WebRTC offers, live PTT, media auto-downloads, group welcomes, and BLE DTN flushes; `was_contributory()` on all X25519 DH steps; anti-DNS-rebinding `safeDns`; and `coturn` SSRF blocking.
- **Casual Physical Access**: Protected via `FLAG_SECURE`, Android Keystore `AES-GCM` with strict AAD, Keystore-wrapped PBKDF2 PIN hash with monotonic `elapsedRealtime()` + `BOOT_COUNT` lockout, private lock-screen notifications, and in-memory decryption for images and voice notes.

## 3. Out of Scope / Known Limits (Targeted for v6.2+)
- **Global Metadata Correlation**: Rotating 15-minute BLE beacons (`FARLO-*`) and daily rotating group Nostr tags (`grpDayTag`) are implemented in `v6.1.0`; pairwise daily rotating 1-to-1 Nostr `#p` tags (`pairDayTag`) are implemented in `v6.1.0`.
- **Compromised / Rooted OS**: A privileged attacker with live memory access or root privileges on an unlocked device is outside the threat model.
- **Protocol Upgrades (`v6.2+`)**: Per-step `hdr_key` rotation and `PN` field in `PQR3:`, `SQLCipher` database migration, and `OpenMLS` group membership.
- **Independent Formal Audit**: Farlo `v6.1.0` has passed iterative static security reviews and automated tests, but has not yet undergone a formal third-party cryptographic audit.
- **First-Contact Identity (TOFU)**: Initial BLE handshakes with unpinned peers use Trust-On-First-Use (TOFU); users must verify Safety Numbers or scan QR codes out-of-band before treating a peer as verified.
