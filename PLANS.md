# Delivery plan

## Drive authorization feedback — 6 December 2026

Windows now reports failed token renewal and expired permission in the visible sync status, including automatic attempts, while keeping local data intact. Its maintained suite passes 35 tests with two hardware/package skips (37 total). Google documents the desktop client secret as optional; the installed Drive path uses the packaged public Client ID. See docs/GOOGLE_DRIVE_DEVICE_SYNC.md. No live authorization was performed. The owner must still configure the shared Google project and clarify whether projects belong on the phone or Personal sync ships first; no project-workspace behavior was changed while that decision is pending.

## Cross-platform metadata follow-up — 6 December 2026

Validation: 35 maintained Windows tests, 33 passed and two hardware/package skips, no failures/errors. Android source finish passed 293 tests; eight Python tooling tests passed. No new UI, live Google, native vault or hardware check.

The Drive Personal-workspace adapter now carries unrecognized card/chat/message/memory fields through Android edits and restarts. Windows note provenance and chat Favorites/Archive travel between PCs; phones preserve those fields without introducing a new phone UI. Optimistic edit checks compare the original local snapshot, so newly downloaded metadata is not mistaken for an intervening local edit. Source integration remains partial overall: shared Google OAuth setup, real multi-device acceptance, project workspaces and rich-data UI parity are still outstanding. See docs/GOOGLE_DRIVE_DEVICE_SYNC.md.

## Initial Drive source checkpoint (before metadata follow-up)

Maintained suite: 34 tests, 32 passed and two existing hardware/package skips, zero failures/errors. The native Windows helper and live Google project have not been tested from Linux. A temporary headless Compose capture failed natively (134); maintained tests passed after removing that temporary harness. Complete OAuth and actual Windows/phone acceptance, project databases and rich-data UI parity before closing the active goal. No installer release.

## Google Drive device sync — 6 December 2026

The active goal is same-account Android ↔ Windows data sync in the user's own Google Drive. The initial **Personal workspace** integration is on `codex/google-drive-device-sync`: stable record keys, causal merging/conflict copies, verified media, explicit opt-in/pause, foreground/background retries and direct Google authorization. Existing Firestore and ZIP backup remain. See [setup, protocol and remaining scope](docs/GOOGLE_DRIVE_DEVICE_SYNC.md). Live Google configuration/acceptance is BLOCKED; Windows project databases and full rich-data UI parity remain PARTIAL. No current release contains these branch-only changes.

1. Current desktop increment: local shell, persistent text memories/plain notes/tasks, left Windows navigation, shared river, appearance settings, verified local Qwen download/runtime and Whisper dictation. Validate Linux JVM/UI and Windows CI; Windows model speed/microphone/input hardware acceptance remains separate.
2. Port validated agent tools/retrieval, explicit preferences, rich note block arrays versus canvas objects, provider settings, bounded verified model installation. Never claim a chat answer creates a task.
3. Port voice/files/retrieval/backup, synthetic Android↔Windows ZIP v2 fixtures, Windows OAuth and no-speech/cancellation flows. Local offline speech and Hindi/Hinglish quality need real recordings/hardware.
4. Add Windows notifications/tray/focus-safe insertion/hotkeys after the app works; verify resizing, DPI, keyboard, mouse and reduced motion on Windows.
5. Configure GitHub notification-only linkage once a default branch and scoped cross-repository credentials exist. This build only records upstream SHA/path hashes; it does not deliver notifications. Keep Android untouched. Shared-package extraction or generated update PRs need later explicit authorization.

Windows CI now packages an unsigned per-user MSI with a Start menu entry and stable upgrade identity. Each future release must increase `packageVersion`; automatic update checks, signing and real Windows install/upgrade acceptance remain pending.

The desktop dashboard now follows the two screenshot references and supports searchable multi-session chat, Favorites and Archive. The HTML gallery shows native captures. Continue refining from real saved data and Windows DPI/input acceptance. The 0.1.2 portable CPU runtime still needs a real Windows retry with the user's Qwen model and runtime log if it fails.

Target hardware: low-end CPU PCs as well as the user's Ryzen 7000 HS, RTX 4050, 16 GB RAM system. The reported “4 GB virtual” is not established dedicated GPU memory. Detect/confirm available VRAM before selecting GPU layers. No Windows speed/quality benchmark has run in Linux.

The [desktop product goal](docs/DESKTOP_PRODUCT_GOAL.md) defines the full Windows experience, current implementation, integration dependencies and acceptance checks.

The 0.2.1 preview connects project-scoped actions, plugins, schedules and voice controls. Windows CI exercises packaged Qwen and renders the Plugins screen. Live identity and OAuth provider acceptance requires app registrations. Physical microphone, DPI, shortcut and low-memory measurements remain device checks.

The 0.2.2 preview adds draft PR editing, connection-aware skills, deferred approvals, Figma remote MCP, verified window controls and local model measurements. The [product map](docs/DESKTOP_PRODUCT_GOAL.md) lists remaining live-account and physical-device acceptance for each feature.
