# Security Policy — Farlo Messenger (v6.1.0)

## Supported Version
| Version | Status |
|---|---|
| `v6.1.0` | Active (Current Release) |
| `< v6.1.0` | Unsupported |

## Implemented Protections in v6.1.0
- **Open-Source Rust Core (`libdesertcomm_v3.so`)**: Compiled from `desertcomm-v3` (`cargo test -p blind-crypto -p dtn-router`) with `OsRng` for DTN nonces, `zeroize::Zeroizing` on FFI key buffers, per-session bounded BLE ephemeral key map (`bleComputeSharedKeyFor`), and `was_contributory()` checks across all X25519 Diffie-Hellman operations (including `PqRatchetSession::init_sender`, `hybrid_pq_initiate`, `hybrid_pq_respond`, and `dh_ratchet_step`).
- **128-Bit Key-Bound Identity & Safety Numbers**: `DC-{32hex}` derived from `BLAKE3(Ed25519 || X25519)` with strict verification on QR scan and every message (`MSG2|v5`). Safety number verification requires a matching `enc_meta_verified_fp_map` fingerprint (and requires re-verifying Safety Numbers after backup restore for safety).
- **1-to-1 Hybrid Post-Quantum Double Ratchet (`PQR2:`)**: `ML-KEM-768 + X25519`, atomic verify-before-commit decrypt, encrypted 40-byte headers, zero cleartext sender tags, and synchronous Keystore AES-GCM persistence with `pq_sess|<peerTag>` AAD.
- **Group Sender-Key Ratchet (`GRP2:`)**: Ed25519-signed Admin rosters bound to `keyHashB64` and monotonic `epoch` (`1..1,000,000`), verify-before-consume skipped keys, 1-to-1 `GRP_SK|` distribution, and manual Epoch key rotation.
- **Transport & Call Hardening**: Fail-closed Embedded Tor (decoupled from local DNS `safeDns` to prevent DNS leaks and support `.onion`), non-exported broadcast receivers (`ContextCompat.RECEIVER_NOT_EXPORTED`), `usesCleartextTraffic="false"`, native `k256` Schnorr Nostr event signing/verification, no silent fallback to public `ntfy.sh`, saved-peer gating on auto-downloads / WebRTC offers / BLE DTN flushes, `isChannelOpen` guard on live PTT, optional `TURN Relay-Only` call mode, and `coturn` `--denied-peer-ip` SSRF blocking in `sada-server/docker-compose.yml`.
- **Local Storage & App Lock Hardening**: Android Keystore `AES-GCM` with strict AAD (one-time legacy migration, no plaintext fallback), monotonic `elapsedRealtime()` + `BOOT_COUNT` PIN lockout resistant to clock changes and reboots, masked PIN & backup password fields, private lock-screen notifications when locked, `FLAG_SECURE`, explicit cloud-backup/D2D exclusion, allowlisted backups excluding PIN hashes, and in-memory decryption/playback for `VOICE:`, `PTT:`, `HDVOICE`, and `HDIMG`.

## Known Architectural Limits & Planned for v6.2+
- **Metadata Privacy:** Rotating BLE advertisement beacons and daily rotating Nostr pair/group tags (`pairDayTag` / `grpDayTag`) are implemented in v6.1.0; per-step `hdr_key` rotation and O(1) session tags (`PQR3:`) are planned for v6.2+.
- **Database & Group Protocol (`v6.2+`)**: `SQLCipher` database migration and full `OpenMLS` authenticated group membership.
- **Assurance**: Reproducible CI builds (GitHub Actions / F-Droid) and an independent third-party cryptographic audit.

> **Disclosure:** Farlo `v6.1.0` has undergone iterative static security audits and live device testing, but has **not** yet completed a formal independent third-party cryptographic audit.

## Reporting a Vulnerability
Please report security issues privately via GitHub Security Advisories on `mohamd420/farlo-messenger` before public disclosure.

## Call Relay (TURN) Privacy Notice
When no custom TURN server is configured, WebRTC calls may fall back to the TLS-encrypted public relay `turns:openrelay.metered.ca:443 for cross-network NAT traversal. Call audio remains end-to-end encrypted (DTLS-SRTP), while IP metadata is visible to the TURN relay. For sensitive or institutional deployments, configure a self-hosted coturn server using sada-server/docker-compose.yml.
