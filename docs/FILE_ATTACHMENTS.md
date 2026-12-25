# Secure File Attachment System

Added on top of recoverable baseline checkpoint **`checkpoint/pre-attachments-v0.1.0`** (`4082056`).
The existing `llama.cpp` `b13630` Snapdragon configuration (`HTP0`, `GGML_HEXAGON_NHMX=0`, `OPPOLL=0`, `low_balanced`/`balanced`, `-fa on`, `-ngl 99`, `-t 2`), model (`Qwen2.5-3B-Instruct-Q4_0.gguf`), and visual identity were **preserved unchanged**.

## Baseline Recorded Before Changes

- **Git checkpoint**: tag `checkpoint/pre-attachments-v0.1.0` / branch `backup/pre-attachments` at `4082056`
- **CI baseline**: GitHub Actions run `51727843354` (`success`, 9/9 JVM test suites passed, `app-debug.apk` ~96.1 MiB, `app-release-unsigned.apk` ~71.8 MiB)
- **Active inference backend config**: `llama.cpp` `b13630` (`feee865ca632e12074ea7bf8b40f4ea4b4de5499`), loopback `libllama_server.so` + optional JNI
- **Physical device metrics**: Not recorded in the build environment (no Realme GT 6T attached). Termux reference baselines remain separately tracked in `ReferenceBenchmarks.kt`.

## New & Modified Components

| Component | Purpose |
|---|---|
| `domain/model/AttachmentModels.kt` | `AttachmentCategory`, `AttachmentStatus`, `AttachmentSettings`, `ChatAttachment` |
| `domain/model/AppModels.kt` | Adds `attachments: List<ChatAttachment>` to `ChatMessage` |
| `domain/model/RuntimeModels.kt` | Adds `attachments: AttachmentSettings` to `AppSettings` |
| `data/attachment/FileSignatureValidator.kt` | Pure-Kotlin magic-byte & OOXML/ODF structural validator, executable rejection, filename sanitization, MIME allowlists |
| `data/attachment/AttachmentStorageManager.kt` | Private `cacheDir/attachments_tmp` & `filesDir/attachments` directories, headroom checks, TTL cleanup, scoped URI permission retain/release |
| `data/attachment/AttachmentProcessor.kt` | Bounded `Semaphore(2)` background `ContentResolver` stream processor (64 KiB chunks, hard byte cap, `RGB_565` 256px thumbnails, bounded UTF-8 text previews, SHA-256, cancel/retry) |
| `data/local/Entities.kt` & `LilTorchDatabase.kt` | Room schema `v1 -> v2` with non-destructive `MIGRATION_1_2` (`messages.attachmentsJson`) |
| `res/xml/backup_rules.xml` & `data_extraction_rules.xml` | Excludes private `attachments/` directory from cloud backup and device transfer |
| `ui/screens/chat/ChatAttachmentUi.kt` | Plus (`+`) composer button, animated `AttachmentPickerSheet` (Files, Documents, Photos, Spreadsheets + Keep toggle), `AttachmentTray` (thumbnail, type, size, progress/status, cancel/retry/remove), and `MessageAttachmentsRow` |
| `ui/screens/chat/ChatScreen.kt` & `ChatViewModel.kt` | Wires `OpenMultipleDocuments` + `PickMultipleVisualMedia` (Android Photo Picker), lifecycle handling, bounded attachment text preview injection for offline inference |
| `ui/screens/settings/SettingsScreen.kt` | Configurable limits (max files/message, max file MB, max total MB, keep by default, Clear Temporary Cache) |
| `domain/runtime/ContextBudgetManager.kt` | `formatMessageWithAttachments` helper capping extracted text to protect KV cache budget |
| `app/src/test/.../FileSignatureValidatorTest.kt` | Unit tests for signatures, OOXML/ODF containers, executable blocking, path traversal sanitization, and context formatting |

## Security & Privacy Invariants

1. **Zero new storage permissions**: No `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, or `MANAGE_EXTERNAL_STORAGE` requested. Photos use Android Photo Picker (`PickMultipleVisualMedia`); files/documents/spreadsheets use SAF `ACTION_OPEN_DOCUMENT` (`OpenMultipleDocuments`).
2. **Scoped URI permissions**: `takePersistableUriPermission` is called **only** when the user enables **Keep attachments on device**, and released upon deletion.
3. **Magic-byte & container validation**: Validates PNG, JPEG, WebP, GIF, BMP, PDF (`%PDF-`), RTF, DOCX (`[Content_Types].xml` + `word/`), XLSX (`[Content_Types].xml` + `xl/`), ODS (`content.xml` + `mimetype`), and UTF-8 text/CSV/TSV/JSON/MD/XML/YAML. Rejects disguised ELF, PE (`MZ`), DEX, Mach-O, arbitrary ZIPs, `.apk`/`.sh`/`.exe`/`.so`, empty files, and spoofed sizes exceeding limits.
4. **Bounded memory**: Streams via `ContentResolver.openInputStream` in 64 KiB chunks with `Semaphore(2)` max concurrency and `RGB_565` downsampled 256px thumbnails.
5. **Private storage & cleanup**: Ephemeral files live in `cacheDir/attachments_tmp` (swept automatically on app launch after retention TTL, default 24 h); retained files live in `filesDir/attachments` (excluded from backups, wiped on conversation/all-chat deletion).
6. **Zero external transmission**: Attachments are never uploaded or sent off-device.

## Known Limitations

- **Text extraction scope**: Plain-text formats (`.txt`, `.md`, `.csv`, `.tsv`, `.json`, `.xml`, `.yaml`, `.log`) provide bounded local text previews to `Qwen2.5-3B-Instruct-Q4_0.gguf`. Full binary PDF/DOCX/XLSX text extraction and multimodal vision inference for photos are not bundled yet (to keep APK footprint and memory usage lean).
- **Physical-device validation pending**: Installing the upgraded APK and exercising SAF/Photo Picker revocation, large-file handling, and thumbnail rendering on the Realme GT 6T (`RMX3853`) still needs to be run on hardware.
