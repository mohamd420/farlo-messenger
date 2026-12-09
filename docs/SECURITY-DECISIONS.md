# Architectural Security Decisions — Farlo Messenger

1. **Hybrid Post-Quantum Ratchet (`ML-KEM-768 + X25519`)**: Combines classical X25519 with NIST FIPS 203 ML-KEM-768 so security holds if either primitive remains unbroken.
2. **Verify-Before-Commit Ratchets**: Both `PqRatchetSession` and `GroupSenderChain` clone/peek state and verify ChaCha20-Poly1305 AEAD tags before mutating ratchet state or consuming skipped keys.
3. **Zero-Leak OkHttp Tor Transport (`applyTorNoLeakSocks`)**: Overrides OkHttp's `Dns` and `SocketFactory` to pass unresolved hostnames (`InetSocketAddress.createUnresolved`) directly over Tor SOCKS5, preventing local ISP DNS leaks and enabling `.onion` relays.
4. **Release Hardening & Source Transparency:** Release builds enable R8 minification (`isMinifyEnabled = true`) while full Kotlin and Rust source code remains public under GPL-3.0-only with CI binary verification.
5. **Metadata Privacy (Implemented in v6.0+):** Rotating BLE advertisement beacons (15-minute intervals) and daily rotating Nostr pair/group tags (pairDayTag / grpDayTag) are implemented in v6.0+; periodic PQ PCS and O(1) session tags (PQR3:) are planned for v6.2+.