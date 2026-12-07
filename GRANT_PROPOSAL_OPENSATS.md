# Farlo Messenger — OpenSats / NLnet Grant Proposal

## Project Summary
Farlo Messenger is a 100% Free and Open-Source (GPL-3.0-only) Android messenger built with Kotlin/Jetpack Compose and an open-source Rust cryptographic core (desertcomm-v3 / libdesertcomm_v3.so). It requires zero phone numbers, zero emails, and zero Google Play Services (GMS/FCM), providing seamless hybrid communication online (Nostr kind 1059 + optional fail-closed Embedded Tor) and off-grid (signed BLE L2CAP, Wi-Fi Direct, WISP LAN, and Blind-Hop DTN).

## Current Production Status (v6.0.1 -> v6.1.0)
- **Implemented & Shipped**: Hybrid Post-Quantum Double Ratchet (ML-KEM-768 + X25519 with full transcript binding), Ed25519-signed Group Sender-Key Ratchet (GRP2:), fail-closed Embedded Tor with zero DNS leaks, daily rotating Nostr pair/group tags, rotating BLE beacons, Android Keystore StrongBox/TEE AES-256-GCM storage with domain-separated AAD, PBKDF2-600k + XChaCha20 encrypted backups, and Arabic/English UI.
- **Audit Readiness**: Two independent white-box source & ELF binary audits rated v6.0.x at 9.0/10 with 0 Critical, 0 High, and 0 Medium findings.

## Proposed Grant Milestones
1. **Milestone 1 — Encrypted Metadata Storage & Media Streaming**: All local metadata (contacts, nicknames, group rosters, peer profiles, avatars, lock states, and PIN counters) are already encrypted at rest in v6.1.0 via Android Keystore AES-256-GCM AAD. Milestone 1 will migrate chat history beyond the 150-message JSON cap into SQLCipher and replace temporary media cache files with zero-disk ProxyFileDescriptor chunked AEAD streaming.
2. **Milestone 2 — Decentralized Blossom Media & LAN Fragmentation**: Replace temporary public media hosts with Nostr-native Blossom (BUD-01/BUD-02) servers (including self-hosted Docker support) and add RaptorQ/UDP fragmentation for WispLanMesh.
3. **Milestone 3 — PQR3: Periodic PQ PCS & O(1) Session Lookup**: Add periodic ML-KEM-768 re-encapsulation for post-quantum post-compromise security and rotating 4-byte session lookup tags with dual-stack PQR2: compatibility.
4. **Milestone 4 — Independent Third-Party Cryptographic Audit & Reproducible F-Droid Release**: Commission a public third-party security audit of blind-crypto and desertcomm-ffi, and establish bit-for-bit reproducible builds on F-Droid.
