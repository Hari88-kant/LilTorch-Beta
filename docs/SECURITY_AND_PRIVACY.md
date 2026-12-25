# Privacy & Security Design

## Core Guarantees

- **Offline-first by default**: LilTorch contains zero analytics, crash reporters, telemetry SDKs, or cloud inference clients.
- **Zero prompt exfiltration**: Prompts, generated responses, and imported GGUF weights remain strictly inside private app storage (`context.filesDir`).
- **No root required**: Never disables SELinux, Play Protect, or Android thermal protections.

## Loopback Server Isolation (`LlamaServerEngine`)

Android requires `android.permission.INTERNET` even to open local TCP sockets to `127.0.0.1`. LilTorch mitigates this strictly:

1. `res/xml/network_security_config.xml` sets `cleartextTrafficPermitted="false"` globally and permits cleartext **only** for `127.0.0.1` and `localhost`.
2. `ServerLaunchConfigBuilder` binds strictly to `--host 127.0.0.1` on an ephemeral OS-assigned port, passes `--offline`, `--no-webui`, and a fresh CSPRNG 256-bit `--api-key` (`Authorization: Bearer <token>`).
3. `LifecycleGuard` cancels active generation on backgrounding (enabled by default) and stops/unloads the server process after the configured idle timeout or severe memory pressure.

## Storage, Backup & Cryptography

- **SAF Import**: Uses Android Storage Access Framework (`ActivityResultContracts.OpenDocument`) so the app never requests broad `MANAGE_EXTERNAL_STORAGE` permissions.
- **Integrity Verification**: Streaming SHA-256 verification on import and on-demand from Model Library; `fetch_llama_cpp.sh` verifies the `b13630` archive hash (`10a4774be4c4f0ce288cb127d95d3af0057f02f993aa28e3d1ba2b7acec857b8`).
- **Android Keystore**: `KeystoreSecretBox` provides AES-256-GCM hardware-backed key wrapping and `SecureRandom` token generation.
- **Backup Exclusion**: `android:allowBackup="false"`, `backup_rules.xml`, and `data_extraction_rules.xml` exclude databases, models, DataStore, and preferences from cloud backup and device-to-device transfer.
- **Sanitized Diagnostics Export**: `DiagnosticsExporter` exports hardware, thermal, backend validation, and benchmark numbers only — **never** prompts, messages, or model contents.
