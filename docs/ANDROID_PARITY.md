# Android parity ledger

## Metadata round trip

The additive Drive v1 adapter transfers note provenance and chat Favorites/Archive between PCs. Android retains those fields, plus future card/chat/message/memory fields, through phone edits/restart without adding desktop controls to the phone. Pre-merge local views keep incoming foreign details from triggering the optimistic edit guard. This improves persistence compatibility; project-workspace and rich editor/UI parity remain incomplete.

## Drive sync adapter — 6 December 2026

Android baseline reviewed at merged main `fb27355`. The new [Drive Personal-workspace adapter](GOOGLE_DRIVE_DEVICE_SYNC.md) transfers logical cards/chats/media and retains unsupported Android fields/memories. Stable message IDs prevent duplicate imports; native SQLite stays independent of Room. Separate Windows project databases, rich-canvas editing and live Google/Windows acceptance remain pending. No source-code notification automation or model sharing is enabled.

Original copied-source SHA: `0bda3d8583d1f53b6f305e1eeb22628c17a08e66`.

| Capability | Status | Evidence / remaining acceptance |
| --- | --- | --- |
| Five destinations, theme/settings hierarchy | Platform-adapted | Designer-requested left navigation; Windows resize/DPI/focus pending |
| Text memories, plain notes/tasks | Implemented desktop subset | SQLite round-trip/edit/delete, Unicode and upstream task checks |
| Shared river simulation/species/ASCII | Platform-adapted | Pure Kotlin source and Java2D adapter; focus-driven movement, snapshot/render regression |
| Navigation/card/typography vocabulary | Platform-adapted | Upstream tokens/icons/logo, system UI font on Windows |
| Capture anchor motion/directional transitions | Pending | Bottom anchor retained; animation parity not yet implemented |
| Chat personality and local provider | Platform-adapted | Exact instruction asset; pinned verified GGUF download, bundled CPU runtime; real Windows performance pending |
| Searchable multi-session chat and composer model menu | Platform-adapted | Reviewed Android main `5b05604861a3e7d236b820e603c620deea61fe93`. Desktop uses SQLite thread IDs, saved Favorites/Archive and the bundled Qwen/Whisper providers. Legacy messages migrate together. |
| Cloud provider/agent tools/preferences/semantic retrieval | Pending | UI explicitly states limitations; no fake action execution |
| Rich note blocks/canvas/attachments | Pending | No claim of full data compatibility |
| ZIP v2 Android↔Windows backup | Pending | Requires digest/media/traversal/duplicate fixtures and reciprocal tests |
| Whisper Tiny/Base dictation | Platform-adapted | Explicit Java Sound mic → bundled whisper.cpp → reviewable draft; hardware/language acceptance pending |
| Moonshine, cleanup and TTS | Pending | No claim of complete Android voice pack parity |
| Google Drive/account | Preview adapters | Google/GitHub sign-in and a separate read-only Drive metadata grant. Provider registration, live acceptance and backup remain pending. |
| Windows hotkeys/tray/notifications/insertion | Partial | Opt-in tray, global hold-to-dictate and Windows UI Automation window resizing. Notifications and foreground insertion remain pending. |
| Android change-notification issues | Pending configuration | Source tracked only; no sender/receiver/secrets or external messages created |
| Windows native packaging/signing | Pending acceptance | CI packages an unsigned MSI with bundled inference engines; physical install/upgrade and signing pending |

The November Android reference also includes richer note blocks, Parakeet speech, MCP plugins, opt-in Firebase sync and revised spacing. Those Android capabilities require separate Windows adapters. The desktop model menu uses the reviewed Windows GGUF catalog.
