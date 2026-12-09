# Contributing to Farlo Messenger

Thank you for helping strengthen open-source, resilient communication.

## Workflow
1. Fork the repository and branch off `dev`.
2. Keep changes strictly FOSS (no proprietary SDKs, GMS, FCM, or telemetry).
3. Run unit tests before opening a PR: `cd app-android && ./gradlew :app:testDebugUnitTest`.
4. For Rust core changes in `desertcomm-v3`, ensure all JNI exports remain parity-matched and pass `cargo test`.

## Security Vulnerabilities
Do not open public issues for security bugs. Follow the disclosure process in [SECURITY.md](SECURITY.md).