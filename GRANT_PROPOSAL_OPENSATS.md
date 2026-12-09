# Farlo Messenger — OpenSats / NLnet Grant Proposal

## 1. Project Summary
Farlo Messenger is a 100% Free and Open-Source (GPL-3.0-only) Android messenger built with Kotlin/Jetpack Compose and an open-source Rust cryptographic core (desertcomm-v3 / libdesertcomm_v3.so). It requires zero phone numbers, zero emails, and zero Google Play Services (GMS/FCM), providing seamless hybrid communication online (Nostr kind 1059 + optional fail-closed Embedded Tor without DNS leaks) and off-grid (168-byte signed BLE L2CAP, Wi-Fi Direct, fragmented WISP LAN, and Blind-Hop DTN).

## 2. Verified Production Baseline (v6.1.0)
- **Shipped Cryptography & Transport**: Hybrid ML-KEM-768 + X25519 Double Ratchet (PQR2: with full transcript binding), Ed25519-signed Group Sender-Key Ratchet (GRP2:), fail-closed Embedded Tor (applyTorNoLeakSocks), SSRF-hardened media transfer, daily rotating Nostr pair/group tags, 15-minute rotating BLE beacons, and DoS-hardened WispLanMesh UDP fragmentation.
- **Shipped Android Hardening**: StrongBox/TEE Android Keystore AES-256-GCM with domain-separated AAD across chat history, metadata, peer profiles, verified safety numbers, and fail-closed PIN lockout counters; PBKDF2-600k + XChaCha20 encrypted backups; 41/41 JNI parity with Full RELRO, NX, 16KB page alignment, and zero host build path leaks.
- **Security Review Status (Consistent with SECURITY.md)**: v6.1.0 has undergone iterative white-box static source and ELF binary reviews, but has **not** yet completed a formal independent third-party cryptographic audit (funded under Milestone 4 below).

## 3. Milestones, Timeline, Budget & Acceptance Criteria (6 Months — $38,000 USD)
- **Milestone 1 (Months 1–2 | $9,000) — SQLCipher Unified Database & Zero-Disk Media Streaming**:
  - *Deliverables*: Migrate chat history (removing the 150-message JSON cap) and remaining peer key indices into a unified SQLCipher database keyed by Android Keystore; implement StorageManager.openProxyFileDescriptor chunked AEAD streaming to eliminate temporary cacheDir/farlo_tmp plaintext writes.
  - *Acceptance*: Automated migration tests, zero plaintext files on disk during video/file playback, CI green.
- **Milestone 2 (Months 2–3 | $8,000) — Decentralized Blossom (BUD-01/BUD-02) Media & RaptorQ LAN FEC**:
  - *Deliverables*: Replace temporary public media hosts (tmpfiles.org/filebin.net) with spec-compliant Nostr Blossom (BUD-01/BUD-02, kind 24242 auth) including a self-hosted Blossom service in sada-server/docker-compose.yml; add RaptorQ FEC over WispLanMesh.
  - *Acceptance*: End-to-end encrypted media upload/download verified over Tor against public and self-hosted Blossom servers.
- **Milestone 3 (Months 4–5 | $9,000) — PQR3: Periodic PQ PCS, O(1) Lookup & Modular Repository**:
  - *Deliverables*: Periodic ML-KEM-768 re-encapsulation for post-quantum post-compromise security, rotating 4-byte session lookup tags (dual-stack with PQR2:), NIP-59 timestamp jitter, and full modularization + JNI instrumented tests for ChatRepository.
  - *Acceptance*: Rust property/fuzz tests (cargo-fuzz) and Android instrumented JNI test suite green in CI.
- **Milestone 4 (Month 6 | $12,000) — Independent Third-Party Cryptographic Audit & Reproducible F-Droid Build**:
  - *Deliverables*: Commission and publish an independent third-party security audit of blind-crypto and desertcomm-ffi; establish a deterministic Docker/Nix build environment with bit-for-bit SHA-256 verification in CI and F-Droid submission.
  - *Acceptance*: Public audit report published in repository with all critical/high/medium findings resolved, plus bit-for-bit reproducible APK/SO verification.
