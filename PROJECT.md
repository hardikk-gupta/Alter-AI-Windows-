# Project and framework decision

## Drive authorization feedback — 6 December 2026

Windows now reports failed token renewal and expired permission in the visible sync status, including automatic attempts, while keeping local data intact. Its maintained suite passes 35 tests with two hardware/package skips (37 total). Google documents the desktop client secret as optional; the installed Drive path uses the packaged public Client ID. See docs/GOOGLE_DRIVE_DEVICE_SYNC.md. No live authorization was performed. The owner must still configure the shared Google project and clarify whether projects belong on the phone or Personal sync ships first; no project-workspace behavior was changed while that decision is pending.

## Cross-platform metadata follow-up — 6 December 2026

The Drive Personal-workspace adapter now carries unrecognized card/chat/message/memory fields through Android edits and restarts. Windows note provenance and chat Favorites/Archive travel between PCs; phones preserve those fields without introducing a new phone UI. Optimistic edit checks compare the original local snapshot, so newly downloaded metadata is not mistaken for an intervening local edit. Source integration remains partial overall: shared Google OAuth setup, real multi-device acceptance, project workspaces and rich-data UI parity are still outstanding. See docs/GOOGLE_DRIVE_DEVICE_SYNC.md.

## Google Drive device sync — 6 December 2026

The active goal is same-account Android ↔ Windows data sync in the user's own Google Drive. The initial **Personal workspace** integration is on `codex/google-drive-device-sync`: stable record keys, causal merging/conflict copies, verified media, explicit opt-in/pause, foreground/background retries and direct Google authorization. Existing Firestore and ZIP backup remain. See [setup, protocol and remaining scope](docs/GOOGLE_DRIVE_DEVICE_SYNC.md). Live Google configuration/acceptance is BLOCKED; Windows project databases and full rich-data UI parity remain PARTIAL. No current release contains these branch-only changes.

## Source

Canonical product reference: hardikk-gupta/ALTER-AI-code-base, merged main at `0bda3d8583d1f53b6f305e1eeb22628c17a08e66`, matching the 25 October handoff baseline. Inspected native boundaries, card entity/parser, UI card composition/theme/nav, river simulation/renderer, model manifest, runtime personality, voice and backup documentation. Selected source hashes and destinations are in upstream/android.lock.json. Android documentation has superseded sections: current AGENTS corrections/source take precedence over old mandatory-APK instructions.

## Feature/design/platform map

| Area | Reference | Desktop boundary |
| --- | --- | --- |
| Notes/tasks | AlterData.kt, TaskText.kt, MemoryCards.kt | Independent SQLite schema; same primitive field names and checkbox rules; rich blocks/board objects still pending |
| UI | Color.kt, Type.kt, Theme.kt, AdaptiveBottomNavigation.kt | Compose Desktop, Windows system typography, original bottom destinations and envelope cards; desktop acceptance pending |
| River | ShoalSimulation.kt, KoiAsciiRenderer.kt | Pure simulation copied; Android graphics mapped to Java2D, fixed ASCII sampling retained |
| Agent | ALTER_INSTRUCTIONS.md, AlterAgent.kt | Exact personality resource, local conversation only; validated tools/retrieval not yet ported |
| Models | ModelCatalog.kt, local_models.json | Windows llama.cpp loopback provider; manual Windows GGUF installation instead of Android LiteRT binaries |
| Voice/files | VoicePack.kt, whisper/Moonshine integrations | Pending Windows microphone, ASR, file picker/extraction, TTS and cancellation acceptance |
| Backup/account | AlterBackup.kt, DriveBackup.kt | Pending logical ZIP v2 compatibility fixtures and desktop OAuth; no Android database copying |
| OS integration | Android services/receivers | Pending Windows notifications, focus-safe insertion, explicit hotkeys/tray permissions |

## Framework

Evaluated Compose Multiplatform Desktop/JVM first as requested. Chosen for the first increment: Kotlin/JVM + Compose Desktop, JDK 21, Gradle 8.14.3, Kotlin 2.2.20, Compose 1.9.1. Desktop supports Windows x64 JVM/native distribution tasks and reuses pure Kotlin behavior and Compose vector assets. Android AGP/LiteRT dependencies are excluded. A JRE is insufficient for compiling and native packaging.

This is a desktop JVM target rather than a speculative shared-core rewrite. Java2D replaces Android Canvas only at the river drawing boundary. Compose/Skiko owns desktop UI. SQLite JDBC supplies Windows/Linux native drivers; JSON is used only for the local model protocol. Windows native application images must be built/tested on Windows; Linux success does not establish Windows packaging/runtime compatibility.

## Persistence and generation

Schema version 2 stores local text/note/upcoming cards, soft deletion, theme/server-port preferences and separate persistent conversations with favorite/archive preferences. IDs are numeric, timestamps are epoch milliseconds, display uses the OS zone and Unicode remains intact. Unsupported database versions fail before schema writes. SQLite WAL/busy timeout are enabled. This is not an Android Room file or full archive implementation. Existing task parsing/completion is copied with provenance.

Local chat sends only the last 20 conversation messages and the runtime instructions to `127.0.0.1`, with a 512-token output cap. Curated model files are fetched from immutable official revisions and verified by exact size and SHA-256 before a bundled CPU llama.cpp server starts. Voice uses explicit Java Sound recording and a bundled whisper.cpp CLI with a separately selected verified multilingual model. Transcription fills a prompt for review; it does not send automatically. Stop cancels the HTTP future; a failed/cancelled reply is not saved. The sidebar selects a saved conversation. Settings → Workspace can search conversation content. Cloud fallback and semantic retrieval are unavailable. Windows CI builds the native runtimes from pinned upstream commits. No model weights are bundled.

Data at rest uses the user's OS account storage, without application encryption. Backups, synchronization, cloud credentials and installer signing are separate increments. Do not expose the local inference server to the LAN.

Reviewed Android main at `5b05604861a3e7d236b820e603c620deea61fe93` for the desktop dashboard. Windows adapts the current session history, copyable replies and inline model selection, alongside the two designer-provided layout references. The file-level hashes in the original lock still identify the source of previously copied assets.
