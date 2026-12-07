# Architectural Security Decisions — Farlo Messenger

1. **Hybrid Post-Quantum Ratchet (`ML-KEM-768 + X25519`)**: Combines classical X25519 with NIST FIPS 203 ML-KEM-768 so security holds if either primitive remains unbroken.
2. **Verify-Before-Commit Ratchets**: Both `PqRatchetSession` and `GroupSenderChain` clone/peek state and verify ChaCha20-Poly1305 AEAD tags before mutating ratchet state or consuming skipped keys.
3. **Zero-Leak OkHttp Tor Transport (`applyTorNoLeakSocks`)**: Overrides OkHttp's `Dns` and `SocketFactory` to pass unresolved hostnames (`InetSocketAddress.createUnresolved`) directly over Tor SOCKS5, preventing local ISP DNS leaks and enabling `.onion` relays.
- **Release Hardening & Source Transparency:** Release builds enable R8 minification (`isMinifyEnabled = true`) while full Kotlin and Rust source code remains public under GPL-3.0-only with CI binary verification.
5. **v6.0 Wire-Protocol Deferrals**: Rotating BLE beacons, rotating Nostr `#p` tags, `PQR3:` header MAC/`PN`/`hdr_key` rotation, and 3-message `Noise_XX` BLE handshakes require breaking wire compatibility and are intentionally grouped into `v6.0` with a Dual-Stack migration window.