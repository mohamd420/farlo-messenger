# desertcomm-v3 — Farlo Messenger Rust Core

## Production Crates (Compiled into libdesertcomm_v3.so)
- **blind-crypto**: ML-KEM-768 + X25519 hybrid PQ Double Ratchet (PQR2:), Group Sender-Key Ratchet (GRP2:), Ed25519, k256 Schnorr, Noise IK.
- **dtn-router**: Blind-Hop DTN store-and-forward queue, TTL expiry, and deduplication.
- **desertcomm-ffi**: JNI cdylib bridge exposing 41 verified symbols to Android.
- **fec-interleaver** & **framing-clock-core** & **dsp-modem**: RaptorQ FEC, monotonic clock stratum, and experimental acoustic framing primitives.

## Experimental / Research Workspace Crates (Not Linked into Android APK)
- **neural-squeeze** & **rf-channel-sim**: Standalone research crates for future low-bitrate compression and RF channel simulation; excluded from Android release binaries.
