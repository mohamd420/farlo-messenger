# Security Policy — Farlo Messenger (v5.0.0)

## Supported Version
| Version | Status |
|---|---|
| `v5.0.0` | Active (Current Release) |
| `< v5.0.0` | Unsupported (Legacy 32-bit IDs / pre-ratchet) |

## Implemented Protections in v5.0.0
- **Open-Source Rust Core (`libdesertcomm_v3.so`)**: Compiled from `desertcomm-v3` (`cargo test -p blind-crypto -p dtn-router`); legacy proprietary binaries removed.
- **128-Bit Key-Bound Identity & Pinning**: `DC-{32hex}` derived from `BLAKE3(Ed25519 || X25519)` with strict verification on QR scan and every message (`MSG2|v5`).
- **1-to-1 Hybrid Post-Quantum Double Ratchet (`PQR2:`)**: `ML-KEM-768 + X25519`, encrypted 36-byte headers, zero cleartext sender tags, synchronous Keystore AES-GCM persistence verified before sending.
- **Group Sender-Key Ratchet (`GRP2:`)**: Per-sender random `BLAKE3` chains (Forward Secrecy), encrypted headers, verify-before-commit, 1-to-1 `GRP_SK|` distribution, and manual Epoch key rotation.
- **Transport Hardening**: Fail-closed Embedded Tor (blocks both WebSockets and `postRaw` HTTP), `wss://`-only custom relays, Nostr event envelope validation, and 160-byte identity-bound `Ed25519`-signed BLE L2CAP handshakes.
- **Local Storage Hardening**: Android Keystore `AES-GCM` encryption (with AAD) for PQ sessions, group keys, and group ratchet chains; `FLAG_SECURE` enabled by default; allowlisted, size-capped encrypted backups; persistent disappearing message deletion.

## Planned for v5.1 (Not Yet Implemented)
- Full `OpenMLS` authenticated group membership management.
- `SQLCipher` encrypted database storage migration.
- Independent third-party formal cryptographic audit and reproducible CI builds.

> **Disclosure:** Farlo v5.0.0 has undergone iterative static code reviews and live device testing, but has **not** yet completed a formal independent third-party cryptographic audit. Do not rely on it where physical safety depends on formally audited software.

## Reporting a Vulnerability
Please report security issues privately via GitHub Security Advisories on `mohamd420/farlo-messenger` before public disclosure.