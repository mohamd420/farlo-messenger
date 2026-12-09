<p align="center">
  <img src="docs/banner-farlo.svg" alt="Farlo Messenger" width="100%"/>
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0--only-10b981.svg" alt="GPL-3.0"/></a>
  <a href="https://github.com/mohamd420/farlo-messenger/releases/tag/v6.1.0"><img src="https://img.shields.io/badge/Release-v6.1.0-0ea5e9.svg" alt="v6.1.0"/></a>
  <img src="https://img.shields.io/badge/Android-10%2B%20(API%2029%2B)-3ddc84.svg" alt="Android 10+"/>
  <img src="https://img.shields.io/badge/Core-Rust%20%2B%20Kotlin-f97316.svg" alt="Rust + Kotlin"/>
  <img src="https://img.shields.io/badge/Google%20Services-Zero%20GMS%2FFCM-ef4444.svg" alt="Zero GMS"/>
</p>

**Farlo Messenger** is a 100% open-source, decentralized, hybrid **online + off-grid** messenger for Android powered by a native **Rust** cryptographic core (`libdesertcomm_v3.so`). It requires no phone number, no email, no Google Play Services, and no central account server.

When internet is available, Farlo routes encrypted envelopes across decentralized **Nostr** relays (with optional fail-closed **Embedded Tor**). When the internet drops or is blocked, Farlo automatically fails over to **Bluetooth LE L2CAP**, **Wi-Fi Direct**, **Local LAN Mesh**, and **Blind-Hop Delay-Tolerant Networking (DTN)**.

## Screenshots

| Encrypted Chat | Media & Reactions | Decentralized Relays | Post-Quantum & Call Privacy | Hybrid Mesh & Tor |
|:---:|:---:|:---:|:---:|:---:|
| <img src="docs/screenshots/chat.jpg" width="165"/> | <img src="docs/screenshots/chat1.jpg" width="165"/> | <img src="docs/screenshots/relays.jpg" width="165"/> | <img src="docs/screenshots/security.jpg" width="165"/> | <img src="docs/screenshots/network.jpg" width="165"/> |

## Key Capabilities

- **Hybrid Post-Quantum E2EE (`PQR2:`):** `ML-KEM-768 + X25519` Double Ratchet implemented in Rust, with optional **Strict Post-Quantum Mode** to prevent downgrade.
- **Authenticated Group Messaging (`GRP2:`):** Ed25519-signed Group Sender-Key Ratchet with forward secrecy and epoch rotation.
- **True Off-Grid Failover:** 168-byte signed **BLE L2CAP** encrypted channels, **Wi-Fi Direct**, **LAN Mesh**, and **Blind-Hop DTN** store-and-forward bundles that flush automatically when peers reconnect.
- **Censorship Resistance:** Multi-relay **Nostr (`kind 1059`)** transport with optional fail-closed **Embedded Tor (Arti/Tor)** and no Orbot required.
- **Encrypted Voice Calls:** WebRTC audio with optional **Hide Call IP (TURN-Only)** mode and self-hostable `coturn` support.
- **Zero Telemetry & 100% FOSS:** No GMS, no Firebase/FCM, no analytics, encrypted local backups (`SADA_BK2|`), and `FLAG_SECURE` screen protection enabled by default.

## Download & Verify (`v6.1.0`)

- **GitHub Release:** [Download Farlo-v6.1.0.apk](https://github.com/mohamd420/farlo-messenger/releases/tag/v6.1.0)
- **Community & Updates:** [Telegram Channel (@Farlo_Messenger)](https://t.me/Farlo_Messenger)
- **APK SHA-256 (`v6.1.0`, `versionCode 151`):**
  ```text
  70C72B9651FC4436F6652CD11EF964266B514A2989C3BE8FDEB9615E3B7E4EBB
  ```
- **Native Rust Core SHA-256 (`arm64-v8a/libdesertcomm_v3.so`):**
  ```text
  8fac6d2c71ba18af72d63b9c8062aa61cf13732757c4d9a6b6a09977fca95af5
  ```

## Security Status & Transparency

- Farlo has undergone internal static, binary-hardening (Full RELRO, BIND_NOW, NX, 16 KB ELF alignment), and cryptographic-protocol review.
- **Independent Audit Status:** Farlo has **not yet** undergone an independent third-party cryptographic audit, and CI-enforced bit-for-bit reproducible builds are on the roadmap. Please review [SECURITY.md](SECURITY.md) before relying on it in high-risk environments.

## Self-Hosting & Sovereign Deployment

Organizations and local communities can deploy an isolated relay and TURN stack using `sada-server` and `coturn` with zero external cloud dependencies. Point clients to your private `wss://` relay inside **Decentralized Relays**.

## Building from Source

```bash
# 1. Run Android unit tests
cd app-android && ./gradlew :app:testDebugUnitTest

# 2. Build Release APK
./gradlew :app:assembleRelease
```

## License

Licensed under the **GNU General Public License v3.0 only** (`GPL-3.0-only`). See [LICENSE](LICENSE) for full terms.