# Changes

## 0.2.4 desktop preview

Turning off global dictation now waits for Windows to release the shortcut.

## 0.2.3 desktop preview

Chat history search lives in Settings → Workspace.

Windows installs the application under `%LOCALAPPDATA%\Alter Desktop`. Upgrading a legacy installation protects the existing workspace, downloaded models and project files under `%LOCALAPPDATA%\Alter`. Windows CI checks both Qwen sizes and transcribes a synthetic spoken command with Whisper Tiny and Base.

## 0.2.2 desktop preview

GitHub file editing creates a reviewed draft PR on a new branch. Skills can require plugins. Home shows deferred approvals and recent projects. Local model selection checks chat capabilities. Settings measures local engine load time, first reply latency and peak working set. Added Figma Cloud layer reads and Windows UI Automation controls for maximizing or restoring a selected window.

## 0.2.1 desktop preview

Moved project and command controls into Settings and placed Plugins in the chat sidebar. Windows uses its system UI font. The full-height sidebar shares one edge with its icon rail. Plugin setup and permissions open on Connect.

## 0.2.0 desktop preview

Added project skills, a command palette, confirmed model function calls, Figma Desktop MCP selection metadata, separate Spotify/Calendar/Drive grants, a Windows hold-to-dictate shortcut and opt-in Windows Credential Manager storage.

Project workspaces isolate chat, notes and settings. Settings offers local GGUF loading, account setup status, activity history and weekday GitHub workflow briefs. The chat composer accepts reviewed repository and Spotify launch commands. The optional tray keeps scheduled briefs running while the window is closed.

Reduced the rail and Alter mark, matched the navigation surface to Workspace details, and added a rail collapse button with a persistent toolbar restore control. Desktop icons use the Android rounded Hugeicons set with a chat bubble for conversations.

## Desktop palette correction

Applied the Android dark and light Material schemes throughout the desktop UI, including the rail, sidebar, chat composer, dialogs and settings.

## 0.1.4 · Desktop dashboard

Applied the designer’s two dashboard references across the native shell. Added a framed labeled activity rail, searchable and collapsible conversation groups, persisted Favorites and Archive, category counts, model management and a responsive workspace inspector. The bottom text composer supports local model selection, verified downloads, dictation, send and stop. Legacy messages migrate into one thread; new conversations keep independent histories. Reviewed Android main at `5b05604`.

The first full Windows Qwen check reproduced an engine exit after file verification. The included CPU binaries now link their inference libraries into each executable and serve one chat at a time. Windows packaging exercises the small GGUF with a real completion and prints the synthetic test runtime log on failure.

## Portable local inference and desktop design review

- Rebuilt the bundled llama.cpp and whisper.cpp engines with a portable CPU target instead of the CI runner's native instruction set, and linked the Windows C runtime statically. CI now starts each packaged executable with `--version` before publishing the MSI. This addresses a likely cause of startup exits on laptops with different CPUs; the exact failure on the user's PC still requires the runtime log.
- Model startup failures now report the Windows exit code or a brief log-based diagnosis, offer **Open runtime log** in the app, and clear the stale “Verifying and loading…” status. Version increased to 0.1.2 so the MSI upgrades 0.1.1.
- Added an interactive HTML design review and screenshots for Home, Alter AI, Memories, Upcoming, Notes, Appearance, AI models, About and the plus menu. These use sample content and do not replace the native UI pending review.
- Applied the approved visual direction to the native Compose app: responsive 234px/64px navigation, structured Home hero and empty state, calmer content cards, local-first status, grouped settings navigation, clearer model cards and a focused chat layout. The pitch-black canvas, gray surfaces, Alter yellow, existing logo, river rules and plus-only capture remain the product foundation.
- Increased the installer version to 0.1.3 for the native visual update; installing it upgrades 0.1.2 without removing local data or downloaded models.

## Windows installer

- Added an unsigned per-user MSI artifact alongside the portable app image. The installer adds Alter to the Start menu and retains a stable upgrade identity for later versioned releases.
- Set the Windows executable, installer and shortcut icon from Alter's existing Android launcher mark (`ic_launcher.webp` at the pinned reference SHA), preserving the yellow face on its dark background.
- Windows CI builds the installer after adding the pinned local text and voice engines and inspects the MSI file table for both executables. README now distinguishes installation from extracting the portable ZIP.
- Moved the native binaries into Compose's packaged app resources, which both the portable image and MSI copy. The first MSI attempt omitted them because it built a fresh app image after they had been added to the earlier portable image; CI caught that before publication.
- Version bumped to 0.1.1. Windows installation, upgrade behavior and SmartScreen presentation still need a physical Windows acceptance check.

## Desktop redesign and local models

- Moved navigation into the designer-requested left panel while retaining Alter's icons, Satoshi and palette. Fixed startup animation state by pausing only when hidden/minimized and moved river rendering off the UI thread; retained upstream fish behavior and ASCII sampling. Linux desktop screenshots at two times differ, confirming animation advances.
- Added official Qwen3 0.6B Q8_0 / 4B Q4_K_M and multilingual Whisper Tiny/Base model entries with immutable source revisions, exact sizes and SHA-256 values. In-app downloads verify before activation; Windows CI builds pinned CPU llama.cpp and whisper.cpp runtimes for the app artifact. No weights are bundled.
- Added local text model startup and explicit microphone → Whisper transcription → reviewable prompt. GPU inference, physical Windows speech quality and complete Android agent/voice parity still need acceptance.
- Added RAM/CPU-based model suggestion and river frame budget, capped river render resolution, and checked free disk space before model downloads. Existing data and model files remain outside the replaceable app folder.
- Hardware-budget regression added: 8 tests passed on Linux, 0 failures/skips. The app's About page links to newer builds; automatic installer updates are not implemented.
- Replaced the labeled Capture capsule with the designer-requested plus-only control. Its supported actions expand and return at that button's lower-corner anchor.
- Corrected the root Compose Surface to use pitch-black background explicitly; the default Material surface had made the entire desktop workspace gray (#18181B). Sidebar and card surfaces retain the gray token.
- Linux checks after the capture and color correction: 7 tests passed, 0 skipped/failed; internal UI run succeeded. Sampled screenshot pixels confirm main workspace `#000000` and sidebar `#18181B`.
- Linux checks: `./gradlew test` passed 7 tests, 0 failures/skips; model catalog and digest checks are included. Internal desktop UI run completed and two screenshots taken 3.5 seconds apart had different SHA-256 values, confirming the fish animation advances. Windows native runtimes and physical microphone remain untested here.

## Download handoff

- Windows CI now uploads its `createDistributable` app image as the `Alter-Windows` Actions artifact only after Windows tests and packaging pass. README explains extraction and launch. This is an unsigned development app image; a signed installer and Windows hardware acceptance are still outstanding.

## 25 October 2026 — first desktop increment

- Recorded Android merged-main reference `0bda3d8583d1f53b6f305e1eeb22628c17a08e66` and source hashes. Brought over pure task parsing, shoal simulation, icon vectors, theme colors and exact runtime personality; added a Java2D renderer adapter.
- Added Compose Desktop shell with five destinations, local SQLite text memories/plain notes/tasks, search/edit/checkbox completion/soft delete, settings, Satoshi and root-owned river. Added manual local llama.cpp HTTP chat and Windows model guidance for low-memory PCs and Ryzen/RTX 4050 systems.
- Pinned Gradle 8.14.3 and its wrapper checksum; verified JDK 21.0.13 and official Satoshi hashes in the cloud setup. Added Linux/Windows source-check CI and Windows application-image task. No installer has been published.
- Validation in Linux cloud: `scripts/setup_cloud.sh` succeeded; `./gradlew test` passed **6 tests, 0 failures/skips**. Compose window started under an internal Xorg display and produced `build/screenshots/desktop.png`; visually checked Home, navigation and shared river. The run used Skiko's fallback rendering API because this virtual display has no GL context. Native Windows build/run, model throughput, device DPI/keyboard/mouse, microphone and installer tests are unrun.
- Android notification-only GitHub linkage and complete Android↔Windows backup remain pending. No Android source changes or personal data were added.

## Desktop agent foundation

Added the full product map, external Ollama/LM Studio model discovery, explicitly selected session-only OpenAI chat, and reviewed local capture actions using the Android skills catalog. Discovery and model routing are covered by loopback fixture tests.

## 6 December 2026 — Google Drive cross-device goal, initial Personal adapter

Requested: same-account phone/Windows data in the user's own Google Drive. Implemented stable logical keys, causal version-vector merge with retained concurrent copies and durable deletion, verified content-addressed attachments, native message/sidecar mapping, account binding and opt-in/pause. Backup restore/erase pauses/resets history; Drive sync objects no longer crowd out ZIP recovery listing. Android Room7 and existing Firestore/ZIP remain. Windows preserves unsupported Android payloads and displays synced media cards; credentials use a separate native Drive vault target. Public desktop OAuth registration ID is generated into build resources; no tokens/secrets are committed.

Validation: Android finish_task passed 292 tests, zero failures/errors/skips, compilation and credential-free check; eight Python tooling tests passed; lint 0 errors, 203 warnings, 3 hints. Android connected-Drive Settings rendering reviewed. Windows maintained suite passed 32 tests with 2 hardware/package skips (34 total), including reciprocal SQLite, causal conflict/deletion and real-loopback HTTP fixtures. Shared Kotlin contract copies verified identical. The temporary Windows headless renderer crashed; temporary code/log removed and maintained tests re-passed. Windows visuals, native vault, live OAuth, actual two-phone/two-PC media/edit/offline/revocation/quota/process-kill acceptance remain unrun. No release/artifact publication.

Status: PARTIAL source integration; live acceptance BLOCKED on a verified shared Google project and Android/Desktop clients. Windows project databases and full rich-canvas/memory UI parity remain required goal work, not delivered. Next pickup: configure OAuth as documented, run disposable multi-device acceptance and finish those platform scopes. Branch codex/google-drive-device-sync; Android baseline fb27355 and Windows baseline 28e180a6efbb229dfc56136864318b63c4daaba1. Goal remains active.

Markdown review accounting for sync impact:

Updated: AGENTS.md, CHANGES.md, DESIGN_SYSTEM.md, PLANS.md, PROJECT.md, README.md, docs/ANDROID_PARITY.md, docs/DESKTOP_PRODUCT_GOAL.md, docs/GOOGLE_DRIVE_DEVICE_SYNC.md.

Reviewed without applicable changes (unrelated/runtime/model/license/historical scope retained): design/README.md, docs/WINDOWS_MODELS.md, src/main/resources/ALTER_INSTRUCTIONS.md.

## 6 December 2026 — Metadata compatibility continuation

Implemented: Android carries opaque card/chat/message/memory fields through native edits and checkpoint restart, using current replica values for foreign metadata. Windows transfers record provenance and Favorites/Archive, including explicit true-to-false updates. Incoming foreign metadata does not falsely trigger the local-edit guard: both adapters compare the pre-merge export view. Reuses existing Room7 and desktop tables; no UI, credentials, permissions, model or protocol-version change. No external account was accessed.

Validation: Android source-only finish passed compilation, 293 host tests (zero failures/errors/skips) and credential-free configuration; eight Python tooling tests passed. Windows maintained suite: 35 total, 33 pass and two hardware/package skips, zero failures/errors. New Room and SQLite fixtures cover edits, restart, newer foreign metadata, conversation options and native message identity. A failing intermediate metadata fixture exposed the incorrect optimistic guard; focused and full re-runs passed after the fix. Shared alter.sync source copies are unchanged. Lint and visual acceptance were not repeated for this non-UI change.

Status: metadata source work TESTED on host. Goal remains active and overall PARTIAL/BLOCKED on shared Google project/OAuth registration and real phone/Windows acceptance; separate project-workspace and rich-data scope remain incomplete. Draft PRs remain pending owner permission; no attempt was made to bypass the previous approval rejection. No APK, installer, merge or release. Source pickup baselines: Android f714ff8, Windows c1bf8a8. Next: configure the existing Google setup, verify live multi-device flows, complete remaining platform scope.

Markdown review accounting (inventory checked for metadata/sync impact; unrelated history/provenance/runtime guidance preserved):

Updated: AGENTS.md, CHANGES.md, PLANS.md, PROJECT.md, README.md, docs/ANDROID_PARITY.md, docs/GOOGLE_DRIVE_DEVICE_SYNC.md.

Reviewed without applicable change: DESIGN_SYSTEM.md, design/README.md, docs/DESKTOP_PRODUCT_GOAL.md, docs/WINDOWS_MODELS.md, src/main/resources/ALTER_INSTRUCTIONS.md.

## 6 December 2026 — Authorization feedback and setup clarification

Windows source: renewal/expiry checks now run inside the sync error handler. Failed automatic renewal updates the visible status with safe retry/reconnect guidance instead of retaining old success/connected text; local records and enablement are kept. Provider errors are not printed as tokens/JSON. A narrow injectable renewal/vault boundary lets host tests exercise failure without Google access or real Credential Manager writes. Existing production OAuth/vault defaults remain.

Validation: Windows maintained suite passed 35 tests with two hardware/package skips (37 total), zero failures/errors. New tests cover failed renewal with local-note preservation and expired permission without a refresh token. Android runtime/source is unchanged from 47132b6; its last 293-test source validation remains the evidence, not a new Android test run. No new UI layout, native vault, real Google, APK, installer or release check. Google's official desktop OAuth guide was read: client_secret is optional for both exchange and refresh; setup docs now state that the installed Drive path needs its packaged public Client ID. No real project/client registration or login was performed.

Goal remains active and PARTIAL/BLOCKED on owner Google configuration/live phone-PC acceptance. A product clarification is pending: separate project workspaces on the phone versus Personal-only initial scope. Project code/UI was not changed while awaiting that choice. Draft PR publication remains unapproved and was not retried. Source pickup baselines: Android 47132b6, Windows 580153b.

Markdown review accounting for authorization/setup scope:

Updated: CHANGES.md, PLANS.md, PROJECT.md, README.md, docs/DESKTOP_PRODUCT_GOAL.md, docs/GOOGLE_DRIVE_DEVICE_SYNC.md.

Reviewed without applicable changes (existing unrelated/runtime/model/design/historical guidance retained): AGENTS.md, DESIGN_SYSTEM.md, design/README.md, docs/ANDROID_PARITY.md, docs/WINDOWS_MODELS.md, src/main/resources/ALTER_INSTRUCTIONS.md.
