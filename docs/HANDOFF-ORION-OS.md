# Orion: engineering handoff

**24 December 2026 update.** New since the last commit: `device/` (phone control), `shell/AssistantPlan.kt`, `runtime/LinuxCatalog.kt`, `ui/shell/Monitor.kt`, `WindowShots.kt`, `LiveMorph.kt`, and Orion's direct tool in `OrionWorkspaceTools.kt`. [Goals](GOALS.md) section 7 lists the owner's requests from the ChatGPT session and what is still unchecked. Device check for phone control: `am instrument -w -e voice device`, see `DeviceControlFixture.kt`.

**22 December 2026 update.** The desktop Home is back and improved, and every AI agent is its own app. [Goals](GOALS.md) is the checklist with what was and was not verified; the last [diary](DEVELOPMENT-DIARY.md) entry has the measurements. Where this file describes screens differently, those two are newer. For speed checks use `tools/device/honorqa-fast.gradle`, never a debug build.

**21 December 2026 update.** For current assistant behavior, use [Orion commands](ORION-COMMANDS.md), [Ask Orion](ORION-ASSISTANT.md) and the [development diary](DEVELOPMENT-DIARY.md). The older provider examples and test results below describe the December 3 build. Gemini Live now supports trusted owner commands without screen sharing. Orion delegates to GPT-6.2 Sol High for Codex. Directly resumed chats keep their saved configuration.

Last updated: **3 December 2026** (desktop workstation UI/UX + pro AI agent workspace & multi-display scaling redesign on branch `codex/orion-rebuild`, uncommitted for owner review; builds on commit `f026ea6`).

This document is the single source of truth for whoever continues Orion. It covers the product, the current
design direction, how the code is organised, how to build and test on the phones, what has been verified,
what has not, the known problems and the plan. Keep it current: **update this file in the same commit as any
change that makes it wrong** (see section 13).

The older, very detailed record of the 1 December work (provider sign-ins, ACP wire tests, native terminal
measurements, SHA-256s of QA APKs, Magic7 Pro evidence) is preserved unchanged in
[`docs/archive/HANDOFF-2026-12-01.md`](archive/HANDOFF-2026-12-01.md). Read it when you need that history; do not
follow its navigation or design direction, which this document replaces.

---

## 1. What Orion is

Orion is an Android app that turns an **unrooted** phone into a full development computer: **a whole new OS
inside Android**. The owner's bar is "the best version possible, at any cost, without root".

- Ubuntu 24.04 (ARM64) runs inside the app under **PRoot**. Real Linux tools (git, python, node, gcc, apt) run
  there.
- AI coding agents (Claude Code, Codex, Antigravity, Gemini CLI, Grok Build) run as **native apps** inside Orion,
  with Orion's own chat UI, signed in with the owner's provider accounts.
- Orion also builds Android APKs on the phone with a bundled ARM64 JDK, SDK, aapt2 and d8 (outside Ubuntu).
- The look should be **"dead close to Apple"** (macOS/iOS feel) without using any Apple assets, and must scale from
  a 720 px wide phone to tablets and external monitors.

---

## 2. The current UI direction: a desktop (decided 2 December 2026)

The owner rejected the earlier iOS-Home design (v3 "project-first" tabs and the 16-screen `docs/ui-design/os/`
set) as "not like a desktop". The owner's current requirements, in their words condensed:

1. **A desktop with all the apps on it** (AI apps, Files, Terminal, Browser, Settings…). Open apps from the desktop or
   from search.
2. **Every app opens in a window** with close, minimise, floating (small window) and split-screen controls.
3. **Many windows at once, including several instances of the same AI app** (for example two Claude windows in
   different folders).
4. **A taskbar that shows open apps**, hides itself to save screen space, and lives **as a small thin card on any
   edge of the screen** that the user can move. Tapping it or swiping in on it opens it.
5. **No Android-style swipe navigation gestures** (they fight the system gestures).
6. **Split combinations stay available in the side bar** (open them again as the same combination) until closed.
7. **A root drive like a PC's C:** drive. Files creates and manages folders and projects there.
8. **Terminal is an app.** It opens at the drive root, or in any folder from Files.
9. **AI apps let you choose or create the project folder** when they open.
10. **Quick toggles** (Wi-Fi, Bluetooth, and so on) are in the bar.
11. **Apple-quality look**, properly scaled on every display including the Honor Play.
12. Agents must **know the device and environment** they run in (done: section 6).

Everything in sections 3 to 7 implements this. The approved workstation UI/UX specification and interactive
prototype now live in [`docs/ui-design/desktop/DESIGN-SPEC.md`](ui-design/desktop/DESIGN-SPEC.md) and
[`docs/ui-design/desktop/index.html`](ui-design/desktop/index.html) (the earlier v3 design canvas and
`docs/ui-design/v3/` remain superseded).

### Ratified architectural decisions (locked 2 December 2026 in `DESIGN-SPEC.md` Section 6)

1. **Edge Taskbar trigger**: tap-first + inward swipe on `4 dp` inset handle, with `Modifier.systemGestureExclusion()` on Left/Right edges so Android system Back does not conflict.
2. **Workbench `.desktop` launchers**: `X-Orion-Workbench` (`opensWeb`) entries group inside a Desktop `Workbench · N` folder sheet with per-tool Pin-to-Desk; non-workbench Linux X11 apps (e.g., Blender) and Core Apps sit directly on the Desktop.
3. **Smart Hybrid Taskbar (33+ windows)**: attention pill + `↩ Return` pill + persistent Split Combos + top 3 recent windows + Grouped App Stacks when > 5 single windows + 1-tap `All (N)` opening `ShellOverview` Switcher + Pinned Apps + inline Quick Toggles (`Wi-Fi`, `BT`, `Awake`, `Desk`).
4. **Decoupled `Editor`**: independent multi-tab `WindowType.Editor` app (`ToolWindowsFilesEditor.kt`); tapping code/text files in `Files` opens/focuses `Editor` (plus `"Open beside Files"`).
5. **Mirroring & Desk Mode**: automatic width adaptation plus explicit `DeskLayoutMode` (`Auto`, `Phone`, `Desk Layout`), `100%–175%` UI scale (`LocalDensity`), Pinned Dock, `DeskTopMenuBar`, and toggleable `DeskWidgetsRail` even during Android screen mirroring.
6. **Return Point (`↩ <window>`)**: shown both in the active window chrome header and in Taskbar / Dock / Activity / `OrionKeyBar`.

---

## 3. Repository, branches, stack

| Item | Value |
|---|---|
| Local path | `C:\Work\legionStudio\OrionRebuild` (Windows 11; PowerShell and Git Bash) |
| Remote | `https://github.com/srideep47/OrionRebuild.git` |
| Branch | `codex/orion-rebuild` (also the main/PR base). **`f026ea6` is committed but not pushed** (1 ahead of origin). Ask before pushing. |
| Modules | `:app`, `:terminal` (PTY plus the native terminal view), `:terminal:termux` (vendored Termux terminal-emulator/terminal-view v0.118.3, Apache-2.0), `:buildtools` |
| Language/UI | Kotlin, Jetpack Compose, Compose BOM 2025.01.01 (Material3 present but not used for user-facing controls) |
| SDK | minSdk 28, **targetSdk 28 on purpose** (only targetSdk ≤ 28 may exec binaries downloaded into app data; also allows Wi-Fi/Bluetooth toggling). Sideloaded only, never Play Store. |
| ABI | arm64-v8a only |
| Package | `com.legion.orion.rebuild`; test build `com.legion.orion.rebuild.honorqa` |
| Linux | Ubuntu 24.04 under PRoot, at `filesDir/linux-v1/ubuntu`. Full VMs (QEMU) exist in `runtime/LinuxVm.kt` but are secondary. |
| Upstream sources | Git submodules `upstream/codex` and `upstream/grok-build` (Apache-2.0), see `tools/agents/README.md` |
| Line endings | **LF** in the repo. On Windows write files with LF (Python: `newline="\n"`). |

Other folders: `docs/design/` is untracked and not part of this work; leave it alone. `docs/workstation-roadmap.md`
and `docs/magic7-pro-verification.md` are older notes.

---

## 4. Architecture

### 4.1 Layers

```
MainActivity
 └─ ui/Workspace.kt ── ui/ShellWorkspace.kt          (glue: shell state + view model → desktop)
     └─ ui/shell/Desktop.kt  OrionDesktop(...)        (wallpaper, icons, windows, edge bar, Control Center, Spotlight)
         └─ WindowFrame(...) → windowContent(window)  (each app's UI: ToolWindows.kt, ChatWindow.kt, …)
shell/        WindowManager, ShellStore, ShellPersistence, JobRegistry, WorkspaceService, WorkNotifications
runtime/      LinuxRuntime (PRoot), AgentGuide, LinuxVm, guest resolver (DNS)
workspace/    Projects (project records, drive/folder ids)
ui/           WorkspaceViewModel (state, files, git, jobs, agents), ToolWindows, ChatWindow, AgentChat (ACP),
              CodexAppChat, ClaudeCliChat, AgentSignIn, PreviewWindow, DesktopViewer (VNC/X for the VM)
ui/theme/     OrionTheme, OrionIos (PressHighlight, OrionAlert, OrionField, OrionSwitch, OrionToast),
              OrionIcons (vector icons from Ionicons), OrionComponents, OrionOverlays, OrionKeyBar, StatusGlyph
```

### 4.2 Windows and jobs (core rule)

- A **window** (`ShellWindow`) is UI. A **job** (`ShellJob` in `JobRegistry`) is a running process (terminal, agent,
  build). **They have separate lifetimes**: closing a window never stops its job. Stop is a separate, red action.
- `WorkspaceService` is a foreground service that keeps jobs alive while Orion is in the background.
- The CPU wake lock follows running builds, tasks, and native agent turns. Settings → Battery and background can
  also include open-ended Terminal, CLI agent, and VM sessions when the owner needs unattended commands there.
- Build & Run shares a cancellable build slot for configured Linux builds and Android APK builds. Each build gets
  a worker budget based on available RAM, other work, and Android power saver or thermal status (API 29+).
  The budget supplies defaults to Make, CMake, Cargo, and Go, and governs worker and heap limits for the APK
  builders. Commands launched directly from Terminal or a vendor CLI control their own worker counts.
- Shell state (windows, focus, MRU order, per-window UI map) is persisted in shared prefs `orion-shell.xml`,
  key `snapshot` (`ShellPersistence`). After a process death, running jobs come back as *interrupted* and the
  desktop shows a "sessions were interrupted" banner with Restart.

### 4.3 Window state (desktop model)

Per-window values live in the window's `ui` map in `ShellStore`/`WindowManager`:

| Key | Meaning |
|---|---|
| `min` | `"1"` when minimised. `focusWindow` clears it. |
| `mode` | `max` (full screen), `float`, `left`, `right` (left/right = top/bottom half in portrait) |
| `x`,`y`,`w`,`h` | floating frame in dp |
| `group` | split-combination id; windows sharing it are a combo |

`WindowManager` adds `assignProject`, `minimize`, `minimizeAll`; `uniqueTitle` is internal. Windows are drawn in
reverse MRU order (focused on top). On the first start of a process, `minimizeAll` runs once so restored windows do
not pile up over the desktop. Fully covered frames behind an opaque full-screen window leave composition while
retaining their jobs, saved UI, and browser pages.

Split groups (`Desktop.kt`): `groupOf`, `ungroup`; minimise and show act on the whole group. Choosing "Top/Left
half" or "Bottom/Right half" pairs the window with the most recent other visible window and gives both the same
`group`. The group appears as one combo tile in the edge bar until either window is closed or taken out of the split.

### 4.4 The desktop (`ui/shell/Desktop.kt`)

- Home and Spotlight also show supported `.desktop` entries from `~/.local/share/applications`. `LinuxDesktopApps`
  watches this directory and reads launch arguments directly. `Terminal=true` entries run in an Orion terminal.
  The Workbench entries use `X-Orion-Workbench=true` and return an HTTP loopback URL with `--print-url`, which
  Orion opens in a named preview window. Entries appear after installation. Orion runs the command on a tap.
  The 2 December QA update showed all 16 Workbench launchers on the physical Honor Play. The Workbench hub and
  SQLite both opened in Orion windows, and SQLite ran the 200,000-row workload from its window.
- Graphical entries can set `X-Orion-Graphical=true`. Orion launches them in an X11 session using Ubuntu's
  TigerVNC server and displays it through the existing `DesktopViewer` over a private Unix socket. The launcher
  supplies touch orbit, wheel zoom, right-click, and keyboard input. `Icon=` supports PNG files and PNG names
  in the Ubuntu and user hicolor icon directories. Use `tools/device/orion-blender-setup.sh` to install the Ubuntu
  ARM64 Blender package, register its official logo, and clone the matching upstream source into the drive.
  Verified 2 December on the Honor Play: Blender 4.0.2 (AArch64), the Home logo, and touch orbit and zoom in the
  Blender window. This phone uses Mesa llvmpipe. A 96 × 96 Cycles CPU test rendered with denoising disabled.

- **`OsApp` / `osApps`**: `files`, `terminal`, `editor`, `claude`, `codex`, `antigravity`, `gemini`, `grok`, `Orion` (custom-endpoint `Orion Agent`), `browser`, `git`, `build`, `linux` (Linux Apps / VM desktop), `store`, `activity`, `settings`, plus `Workbench · N` Desktop folder (`WORKBENCH_FOLDER_ID`) for web workbenches and direct icons for graphical Linux apps.
- **`LocalLaunch`**: composition local so any app (for example Files) can open another app in a folder.
- **`OrionDesktop(...)`**: wallpaper, optional `DeskWidgetsRail`, icon grid (`DesktopArea` with `DeskLayoutMode`), compact 1-line interrupted recovery card, floating/tiling/fullscreen `WindowFrame`s, `BackHandler` (Android Back dismisses overlays/bar or minimises the active window), Bluetooth keyboard shortcuts (`Meta+Space`, `Meta+A`, `Alt+Tab`, `Meta+W/M/N/Arrows`).
- **`WindowFrame`**: `44 dp` touch-target header with traffic lights (`#FF5F57`, `#FEBC2E`, `#28C840`), optional `↩ Return` pill, non-wrapping job status pill, explicit 1-tap `Open beside` chooser menu, layout menu (including `Swap split panes` and `Unsplit`), and Android-style floating window resize (`FloatingResizeHandles`: visible curved `BottomStart`/`BottomEnd` corner arcs, `Left`/`Right`/`Bottom` edge drag strips, edge-anchored `DesktopArea.resize`, minimum `200×160 dp`, live dimension badge during drag).
- **`EdgeBar` & `DeskPinnedDock`**: position saved in `desktop.xml` (`edge`, `along`). Pinned top utilities (`Search`, `Ask Orion`, `Desktop`, `All (N)`), scrollable middle combos/windows/stacks/pins, pinned inline quick toggles (`Wi-Fi`, `BT`, `Awake`, `Desk`), `StatusButton`, and `Activity` bell. `EdgeHandle` applies `systemGestureExclusion()` on vertical edges. `DeskPinnedDock` + `DeskTopMenuBar` appear when not `compact`.
- **`SystemAssistantSheet` & `OrionAppStoreSheet`** (`ui/shell/AssistantAndStore.kt`): `"Ask Orion"` natural-language OS planner (`planAssistantCommand`) + delegation to any CLI/API agent; App Store with 4 tabs (`Discover`, `AI Agents`, `Linux`, `Updates`).
- **`ShellOverview` Switcher** (`ui/shell/ShellOverview.kt`): revived & upgraded 33-window grid/project switcher with live search, `Attention` / `Failed` / app / provider filter chips, and `↩ Return` pill.
- **`Toggles` / `ControlCenter`**: Wi-Fi (`WifiManager.setWifiEnabled`, allowed at targetSdk 28), Bluetooth (`BluetoothAdapter.enable/disable`), torch (`CameraManager`), `Keep CPU awake`, `Desk Layout`, battery level.
- **`Spotlight`**: search apps, open windows, drive folders, or trigger `"Ask Orion"`.
- **R6 cleanup**: shared widgets (`LocalProjectFrame`, `LocalProjectActions`, `agentMonogram`, `agentColor`, `AssistantOrb`, `HomeWallpaper`, `AgentPickerSheet`) moved to `ui/shell/ShellWidgets.kt`; deprecated v1/OS/v3 shell files (`OrionShell.kt`, `OsNavigation.kt`, `OsSplit.kt`, `OsSwitcher.kt`, `ProjectShell.kt`, `ShellHome.kt`, `ShellLauncher.kt`, `WindowShelf.kt`) deleted.

### 4.5 The Orion drive and projects

- The **Orion drive** is the guest's `/root` (`~`). On Android: `filesDir/linux-v1/ubuntu/root`. When Linux is ready,
  Orion creates `~/Projects`, `~/Documents`, `~/Downloads`. Files shows it as **Orion**, hides dotfiles at the drive
  level.
- Project ids (`workspace/Projects.kt`):
  - `DRIVE_ID = "drive"`: the whole drive (Terminal opens here by default).
  - `FOLDER_PREFIX = "dir:"` + path relative to the drive, e.g. `dir:Projects/myapp`.
  - Older projects: `filesDir/projects/<uuid>`, bind-mounted at `/workspaces/<id>` (still supported, shown under
    "Earlier projects").
- `LinuxRuntime`: `drive`, `drivePath()`, `workspacePath`. Drive and folder projects get **no bind mount**; their
  working directory is `/root/<rel>`. Only old uuid projects are bind-mounted.
- `WorkspaceViewModel`: `recentFolders`, `folderProject`, `allProjects()` (drive + recent folders + old
  projects), `openFolder(rel)`, `createFolder(rel)`, `driveFolders()`, `folderAt(projectId, directory)`.
  `drivePrefs` is a **getter**, not `lazy`, because it is used during `init` (a lazy here caused a startup NPE).
  `refreshGit` skips folders without `.git`.
- AI app windows start **without** a project. `ShellWorkspace` then shows the **FolderPicker**: create a new
  project (`~/Projects/<name>`), recent folders, drive folders, earlier projects. Picking calls
  `assignProject` and `model.startAgent(...)`. Agents only start when `projectId != null`.
- Files has **"Open this folder in an app"** (Terminal and each agent) through `LocalLaunch` + `model.folderAt`.
- Files is no longer a single-instance tool, so several Files windows can be open.

### 4.6 Agents

| Agent | How Orion talks to it | File |
|---|---|---|
| Antigravity (`agy acp`), Gemini CLI, Grok Build (`grok agent stdio`) | ACP (JSON-RPC over stdio): streaming, thoughts, tool calls, plans, permission cards → job *NeedsYou*, Stop = `session/cancel`, queued prompts | `ui/AgentChat.kt`, `ui/ChatWindow.kt` |
| Codex | `codex app-server` over stdio, launched with `--no-daemon` (PRoot pid issue) | `ui/CodexAppChat.kt` |
| Claude Code | official CLI structured stream (`--output-format stream-json`), `--bare` in integrated chat | `ui/ClaudeCliChat.kt` |

In a project folder, Codex Chat also offers Orion-owned tools for listing, reading, and writing project files,
plus a command tool using the existing **Allow once / Deny** review. Choosing a project requests Codex's
workspace-write mode. Orion checks paths against the selected project, honours read-only responses from
Codex, and shows the exact argument list before starting a command. Approved commands can access the Ubuntu
environment. This route
handles Android guests where Codex's own Linux shell sandbox cannot establish mount isolation. A native CLI shell
inside Codex still uses Codex's sandbox and its own approval flow. The Codex terminal launch allows it to ask
for approvals without changing the global account configuration.

Each chat window has a Chat/Terminal switch (the vendor's own CLI in the same folder). Sign-in uses the vendors'
device-code flows (`ui/AgentSignIn.kt` + the sign-in sheet in `ToolWindows.kt`); the owner always completes the
sign-in in the provider's own page. **For Claude Code tests, use Haiku only** (owner's choice). Browser hand-off:
`xdg-open`/`$BROWSER`/`orion-open` in the guest emit `OSC 7777;open;<url>`, the terminal opens it on Android.

### 4.7 Terminal

The terminal is native (Termux `terminal-emulator` + `terminal-view` v0.118.3) on Orion's own PTY and transcript
recorder. It keeps: the sticky Ctrl/Alt key bar, exact (no-suggestion) input that works with SwiftKey, OSC 7777
browser hand-off, OSC 8 links, scrollback restore, transcripts at `files/shell-logs/<job id>`. Prompt is
`~/dir branch $` from `/etc/orion-bashrc`.

Output updates are coalesced to a display frame. A short fallback drains output while hidden or with the display
off so programs waiting for terminal replies can proceed. Measure frame time, build time, and battery use on a
physical phone before claiming a gain from the new scheduling policies.

---

## 5. Look and feel rules

- Apple-like, **no Apple assets**: never ship SF Pro, SF Symbols or Apple UI kits. Use **Inter** and **Ionicons 7.4.0**
  (MIT), converted to vectors in `ui/theme/OrionIcons.kt`. New icons: take the Ionicons SVG (unpkg
  `ionicons@7.4.0/dist/svg/<name>.svg`) and add it the same way.
- Colours: background `#000`, surfaces `#1C1C1E` / `#2C2C2E` / `#3A3A3C`, accent `#0A84FF`, secondary label
  `rgba(235,235,245,.6)`, green `#30D158`, orange `#FF9F0A`, red `#FF453A`. Traffic lights as in 4.4.
- Use Orion's components (`PressHighlight` instead of ripple, `OrionAlert`, `OrionField`, `OrionSwitch`,
  `OrionToast`, `PillButton`, `ListCard`, `SegmentedControl`, `StatusGlyph`). No Material ripples, dialogs or form
  controls in user-facing UI.
- Job glyphs: running = blue ring, needs you = orange `!`, finished = green ✓, failed = red ✕, interrupted = grey ‖.
- Scaling: sizes in dp, layouts that adapt by width (`compact` for phones). Check every change on the Honor Play
  (720×1560, 320 dpi, small) and on a large screen. The Play has no blur (API 28); use solid fallbacks.
- No swipe-navigation gestures inside Orion. Interaction is tap, long-press, drag of the edge card, title-bar
  drag of floating windows, and Android Back (= minimise).

---

## 6. AgentGuide: what agents know about the device

`runtime/AgentGuide.kt` runs in `LinuxRuntime.prepare` every time Linux starts. It writes `/etc/orion/ORION.md`
and merges the same text, between the markers
`<!-- orion:environment:begin (managed by Orion; edits here are replaced) -->` and
`<!-- orion:environment:end -->`, into `~/.claude/CLAUDE.md`, `~/.codex/AGENTS.md`, `~/.gemini/GEMINI.md` and
`/workspaces/AGENTS.md`. Text outside the markers is the user's and is kept.

It contains live values (phone model, Android version, SoC, cores and clocks, RAM, free storage, screen, kernel,
installed tools) and instructions: PRoot limits (no systemd/Docker/mount/sudo, ptrace tools mostly fail, process
start cost), the drive layout, the desktop model, running and previewing servers on localhost, **Android builds are
done by Orion's Build & Run, not inside Ubuntu**, other builds, memory limits, and how to work with a phone user.
Verified on the Honor Play: the files exist with the real specs (HUAWEI COR-AL00, Kirin 970, 8 cores, 5.6 GB,
Android 9). **Not yet verified:** asking each agent "what device are we on?" and checking the answer.

**Keep it in sync**: whenever the desktop model, drive layout, Build & Run or app names change, update the text in
`AgentGuide.render()`.

---

## 7. Status: verified vs not verified (as of 2 December redesign)

### Verified on the physical Honor Play (`RFS3Y18821034001`, COR-AL00, API 28, `720x1560`) — 2–3 December redesign

- `:app:testDebugUnitTest` (`50` tests, `0` failures, `0` skipped — including `DocumentReadersTest` covering OOXML `.xlsx`/`.docx` parsing, RFC-4180 CSV/TSV, Markdown file/link extraction, and `AgentTranscriptStore` tool/plan round-trip) and `:app:lintDebug` (`0` errors, `16` warnings) pass cleanly.
- `.honorqa` install (`--no-streaming`), cold launch, API 28 solid glass fallback, and 0 crashes in `logcat -b crash`.
- **ZCode-Inspired Universal File & Document Viewers (`DocumentReaders.kt`, `RichMarkdown.kt`, `DocumentViewers.kt`, `ToolWindowsFilesEditor.kt`, `file_paths.xml`)**:
  - `androidx.core.content.FileProvider` (`${applicationId}.fileprovider`) wired in `AndroidManifest.xml` for `"Open externally"` (`Intent.ACTION_VIEW`) and `"Share file"` (`Intent.ACTION_SEND`) across Android apps, plus APK install hand-off.
  - Native viewers verified on Honor Play via `Files` -> `~/Projects/Atlas Foundry/qa/`:
    - **Markdown** (`qa-report.md`): `[Preview | Code]` toggle, task checkboxes, inline code chips, GFM tables, and clickable `[label](target)` links (`hp-viewer-md.png`).
    - **Spreadsheet** (`metrics.xlsx` / `.csv` / `.tsv`): zero-dependency `ZipInputStream` + `DocumentBuilderFactory` OOXML parser + RFC-4180 CSV grid with sheet selector, live row filter, row/col badge, and `"Open externally"` bar (`hp-viewer-xlsx.png`).
    - **Document & Presentation** (`brief.docx` / `.pptx`): OOXML paragraph/heading/bullet/table/slide extraction rendered natively (`hp-viewer-docx.png`).
    - **PDF, Image, SVG/HTML, Binary**: Android `PdfRenderer` multi-page viewer, image viewer, local `file://` WebView SVG/HTML preview (`PreviewWindow.kt`), and binary metadata summary card.
    - **Post-QA fixes (compiled + unit-tested cleanly; pending USB reconnect to re-capture on Honor Play)**: forced binary viewer routing by `PreviewFormat` so ASCII-clean PDFs render via `PdfRenderer` instead of raw code; bounded workspace tree lookup (`WorkspaceViewModel.findProjectFile`) so bare-filename Markdown links (e.g. `[metrics.xlsx](metrics.xlsx)`) resolve into subfolders like `qa/`; concise `"Workspace"` tab/mode labels; typed `Read`/`Edited`/`Searched`/`Ran` badges for `orion_*` workspace tools in `CodexAppChat.kt`.
- **Pro AI Agent Workspace & Rich Chat (`ChatWindow.kt`, `AgentChatPanels.kt`, `AgentChat.kt`, `AgentTranscriptStore.kt`, `ClaudeCliChat.kt`, `CodexAppChat.kt`)**:
  - Live `Codex` `GPT-6.1 Terra` turn with pinned expandable `Approval needed` (`Show full`, `Allow once / Deny`), live `orion_list_files`/`orion_read_file`/`orion_run_command` tool pills, rich GFM Markdown table, and clickable file links (`hp-codex-reply.png`, `hp-codex-final.png`).
  - `AgentSettingsSheet` `[Controls | Workspace | Display]` tabs (1-tap Agent instructions editor row, MCP servers, slash commands, session tools, and persisted display switches verified cleanly on Honor Play `Controls` & `Workspace` tabs; `Display` tab and `ArtifactReferenceCard`s verified in code/tests and ready for next USB pass).
  - Unified `UnifiedConversationBar` (`32 dp` action buttons with `17 dp` `+`, `Chat`, and `...` icons), compact `[Chat | Terminal]` header in `AgentsWindow`, keyboard-open compact single-row composer (`+` | input | optional Stop | `Send`, `hp-codex-ime.png`), portrait split compression, and `OrionAgentConfigView` presets.
- **Desktop & Multi-Corner Floating Resize (`Desktop.kt`, `DesktopGeometry.kt`)**:
  - Verified live on Honor Play: floating window curved bottom-left/bottom-right corner brackets + bottom resize strip, real touch corner-drag shrink (`Floating window` before/after resize), and `landscapePhone` (`600+ × <480 dp`) side-by-side split & density-scale rules.
- Desktop (`Orion (C:)`, `Ask Orion`, `Search`, `Activity` bell + badge, recovery card, Desktop apps + `Atlas Foundry`, `Blender`, `Workbench` folder).
- `Workbench` folder sheet (`16 web tools`, `Pin to Desk`), `Activity` triage sheet (`Failed` cards, `Open log`, `Dismiss N interrupted`), `Control Center` (`Wi-Fi`, `Bluetooth`, `Flashlight`, `Keep awake`, `DISPLAY & MIRRORING`).
- `EdgeBar` on API 28 (`All`, alerts, inline `Wi-Fi / BT / Awake / Desk` quick toggles, `Control Center`, `Activity`), dragging the Edge Handle across edges and persistence in `shared_prefs/desktop.xml` (`edge`, `along`).
- Real PRoot Ubuntu flows: `Claude Code` `FolderPicker` listing real `~/Projects`, `Files` browsing `~/Projects/Atlas Foundry` -> tapping `BUILD_BRIEF.md` into the independent multi-tab `Editor`, `"Open beside"` starting PRoot Ubuntu `Terminal` in split with `Files`, minimizing the split to `EdgeBar` (`Split: Terminal and Files`), **restoring the exact split combo in one tap**, and live `Blender 4` X11 session (`DesktopViewer`).

### Verified on the Android emulator (`emulator-5554`, `1080x2400`, API 36, pure UI only — 2 December)

- Pure-UI visual + accessibility tree checks verified on `emulator-5554`: `Ask Orion` Assistant sheet, `App Store` 4-tab modal, `ShellOverview` 33-Window Switcher (`All`, `Editor`, `Browser`, `Files` filter chips), empty-repo `Git` screen (`Initialize Git repository`), `Settings` (`Displays & Desk Mode`, `100%–175%` scale), and explicit `Desk Layout` (`DeskTopMenuBar`, `DeskWidgetsRail`, `DeskPinnedDock`, floating window + `Files + Editor` split).

### Not verified yet (next verification targets)

- Live AI chat turn with pinned `PermissionCard` approval, `Ask Orion` delegation to an agent, and `Open log beside Agent` end-to-end inside PRoot.
- `Files` multi-select Zip/Extract/Export/Trash/Restore, `Git` live diff/branch operations, and `Browser` Dev Console under localhost server traffic.
- Physical `Wi-Fi` / `Bluetooth` / torch hardware state changes via the Control Center / taskbar buttons on Honor Play.
- Large screens & physical hardware keyboard/mouse on **Magic7 Pro (`AXUG025411000804`)**, tablet, and external monitor (**ask the owner before installing on Magic7**).

### Known issues

- Bottom-docked `EdgeHandle` on 3-button nav phones (Honor Play) can sit near the bottom control row (`DesktopViewer` `Keys`); consider adding `navigationBarsPadding()` to the bottom handle offset.
- Old uuid projects are not yet auto-migrated into `~/Projects` (still work from "Earlier projects").
- Hardware key `Back` when a `Dialog`-backed sheet's text field holds soft keyboard focus dismisses the IME first before dismissing the sheet on the next Back / outside tap / `Escape`.
- adb burst typing can double characters; use `tools/device/type.py` (one key at a time).
- The emulator cannot run PRoot (seccomp crash); use it for pure UI checks only.

---

## 8. Building and testing on real phones

### Devices

| Phone | adb serial | Notes |
|---|---|---|
| Honor Play COR-AL00, Android 9 (API 28) | `RFS3Y18821034001` | **Current test phone.** 720×1560, 320 dpi, Kirin 970, ~5.6 GB. No blur. |
| Honor Magic7 Pro PTP-N49, Android 17 (API 37) | `AXUG025411000804` | Primary owner phone. 1280×2800, 476 dpi. Install with `--user 0`. **Ask the owner before installing anything on it.** Phantom-process limit disabled there (owner approved). |

### Commands (PowerShell, repo root)

```powershell
.\gradlew.bat --init-script tools\device\honorqa.gradle :app:assembleDebug
```
```powershell
adb -s RFS3Y18821034001 install --no-streaming -r app\build\outputs\apk\debug\app-debug.apk
```
```powershell
adb -s RFS3Y18821034001 shell am start -n com.legion.orion.rebuild.honorqa/com.legion.orion.rebuild.MainActivity
```
```powershell
adb -s RFS3Y18821034001 exec-out screencap -p > shot.png
```
```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug
```

- Launch with `am start` as above; `monkey` sometimes opened a different app.
- Drive the UI: `python tools/device/ui.py list` and `python tools/device/ui.py tap "<text or description>" [index]`;
  type with `python tools/device/type.py "<text>"` (set `ORION_DEVICE=<serial>`; add a second argument to skip Enter).
- Read app files: `adb shell run-as com.legion.orion.rebuild.honorqa ls files/linux-v1/ubuntu/root`. In Git Bash set
  `MSYS_NO_PATHCONV=1` first.
- Rotation and other tips: see the owner's notes; `adb shell settings put system user_rotation 1` changes rotation
  only if auto-rotate is off (that is a phone setting: ask first).
- QA evidence from 1 December lives on the PC under `%LOCALAPPDATA%\OrionQA\2026-12-01`.

### Hard rules for the phones

- **Never uninstall, clear or overwrite the real `com.legion.orion.rebuild`** on either phone (signed by another
  machine, owner data, no backup). Only install the `.honorqa` build.
- Do not uninstall the honorqa build either without asking (it holds signed-in agents and test projects).
- The phones lock themselves: ask the owner to unlock. **Never type passwords, PINs, or sign in for the owner.**
- Ask before changing any phone setting.

---

## 9. Owner preferences (follow them)

- Test on the real phone; show screenshots; report honestly what was verified and what was not. Never invent numbers.
- Ask before: committing, pushing, changing phone settings, installing on the Magic7, deleting anything,
  downloading new tools or dependencies.
- **Commits and PRs: no AI co-author lines and no "Generated with…" lines, ever.** Author is the owner's git identity.
- No root. No Apple assets. Plain, short explanations. Quality and robustness before speed.
- Design decisions are the owner's. If a requirement is unclear, ask with concrete options.

---

## 10. Roadmap (in order)

**R1. Verify the desktop on the Honor Play.** Walk every "Not verified" item in section 7 with screenshots. Fix
what fails (start with combo restore from the bar and edge-card dragging).

**R2. Apple polish pass (UI implemented; physical Play check pending).** Window chrome (`44 dp` traffic lights, WCAG AA contrast tokens `accentFill`/`accentText`, non-wrapping status pills, `14 dp` rounded corners, frosted/API-28 glass layers), compact single-line interruption recovery banner. Compare side by side on physical Honor Play next.

**R3. Scaling (UI implemented; external monitor / Magic7 check pending).** Explicit `DeskLayoutMode` (`Auto`, `Phone`, `Desk Layout`), `100%–175%` `LocalDensity` UI scaling, `DeskTopMenuBar`, `DeskPinnedDock`, toggleable `DeskWidgetsRail`, and Bluetooth keyboard shortcuts (`Meta+Space`, `Meta+A`, `Alt+Tab`, `Meta+W/M/N/Arrows`).

**R4. Files & independent Editor (UI implemented; PRoot testing pending).** Decoupled multi-tab `WindowType.Editor` (`ToolWindowsFilesEditor.kt`) with Undo/Redo, Find & Replace, Word Wrap, modified-line gutter markers, and `Ask Agent` handoff; Ubuntu-grade `FilesWindow` with Places strip, Breadcrumbs, Grid/List toggle, Multi-select Copy/Move/Zip/Extract/Export/Trash/Restore, Git Init/Diff/Branch, and Build/Browser Dev Console improvements. Auto-migration of legacy UUID projects into `~/Projects` remains open.

**R5. Notifications, Activity & Window Switcher (implemented).** Sticky pinned approval cards in `ChatWindow`, `Open log beside Agent` on failed builds, `Dismiss all` interrupted sessions, `↩ Return` pill across header/bar/dock/KeyBar, and upgraded 33-Window `ShellOverview` Switcher with `Failed` + provider filter chips.

**R6. Dead code removal (done).** Deprecated shell files (`OrionShell.kt`, `ShellHome.kt`, `ShellLauncher.kt`, `OsNavigation.kt`, `OsSwitcher.kt`, `OsSplit.kt`, `WindowShelf.kt`, `ProjectShell.kt`) removed after migrating shared helpers into `ui/shell/ShellWidgets.kt`.

**R7. Robustness.** Phantom-process detection guidance (`ChildProcessSetupCard` added in Settings; live ADB helper / battery exemption polish continues).

**R8. The Assistant (`SystemAssistantSheet`, UI & deterministic OS planner implemented).** Natural-language OS command planner (`planAssistantCommand` with Confirm/Undo for destructive actions) plus agent delegation. Formal `orion-os` ACP MCP server tool exposure remains next.

**R9. App Store and Orion web apps (UI implemented).** 4-tab `OrionAppStoreSheet` (including active-session update deferral guard) and `Workbench · N` Desktop folder for `.desktop` `opensWeb` apps with Pin-to-Desk. Note X11 server / baseline profiles / R8 remain future work.

---

## 11. Pitfalls already hit (do not repeat)

- `lazy` properties read during a ViewModel's `init` before they are initialised → NPE at startup. Use getters.
- Writing Compose state during composition (window clamping) → use local clamped values.
- Restored windows all visible at launch → `minimizeAll()` once per process.
- A tab/tool picking an old window of the same type → prefer the window the action opened.
- Codex under PRoot needs `--no-daemon`.
- Network changes: Orion rewrites the guest's `/etc/resolv.conf` on default-network changes (`GuestResolver`).
- `run-as` shells have no network; test networking inside the app.
- Writing Kotlin through shell heredocs mangles quotes and escapes; edit files with a proper editor/tool.
- Android's phantom-process killer (Android 12+) kills child processes beyond 32 in the background.
- **`GlassBackdrop` self-recording crash**: never nest `GlassSurface(backdrop)` inside `Modifier.glassBackdrop(backdrop)` (or place `AndroidView`s inside it); Skia `RenderThread` segfaults (`SIGSEGV SEGV_ACCERR`) from recursive graphics layer recording. Keep blur consumers as siblings outside the backdrop wrapper (`Desktop.kt`).

---

## 12. Key files quick map

| Need to change… | File |
|---|---|
| Desktop, windows, edge bar, Dock, Top Menu Bar, Control Center, Spotlight | `app/src/main/java/com/legion/orion/rebuild/ui/shell/Desktop.kt` |
| Desktop layout preferences, display modes (`DeskLayoutMode`), telemetry | `ui/shell/DesktopPrefs.kt`, `ui/shell/DesktopGeometry.kt` |
| Ask Orion Assistant, App Store, Workbench folder sheets | `ui/shell/AssistantAndStore.kt` |
| 33-window Switcher, Activity sheet, shared shell widgets | `ui/shell/ShellOverview.kt`, `ui/shell/ShellActivity.kt`, `ui/shell/ShellWidgets.kt` |
| How a window's content is chosen, Settings, folder picker, setup | `ui/ShellWorkspace.kt` |
| Files explorer & multi-tab code Editor | `ui/ToolWindowsFilesEditor.kt` |
| Terminal, Git diff/branches, Build & Run, sign-in sheet | `ui/ToolWindows.kt` |
| Browser & Dev Console | `ui/PreviewWindow.kt` |
| Approved desktop spec & interactive prototype | `docs/ui-design/desktop/DESIGN-SPEC.md`, `docs/ui-design/desktop/index.html` |
| Chat UI | `ui/ChatWindow.kt`; protocols in `AgentChat.kt`, `CodexAppChat.kt`, `ClaudeCliChat.kt` |
| State, files, git, jobs, drive helpers | `ui/WorkspaceViewModel.kt` |
| Window state and persistence | `shell/WindowManager.kt`, `shell/ShellStore.kt`, `shell/ShellPersistence.kt` |
| Jobs and background | `shell/JobRegistry.kt`, `shell/WorkspaceService.kt`, `shell/WorkNotifications.kt` |
| PRoot launch, mounts, drive paths | `runtime/LinuxRuntime.kt` |
| What agents are told | `runtime/AgentGuide.kt` |
| Project ids | `workspace/Projects.kt` |
| Icons, theme, iOS components | `ui/theme/OrionIcons.kt`, `OrionTheme.kt`, `OrionIos.kt`, `OrionComponents.kt` |
| Permissions | `app/src/main/AndroidManifest.xml` |
| Test build variant | `tools/device/honorqa.gradle` |
| Unit tests | `app/src/test/java/com/legion/orion/rebuild/` |

---

## 13. Keeping this handoff maintained

- Update the header date and commit when you change this file.
- When something moves from "Not verified" to verified, move it in section 7 and say on which phone.
- When the owner makes a design decision, record it in section 2 with the date.
- When you finish a roadmap item, mark it done in section 10 with the commit.
- New pitfalls go in section 11. New important files go in section 12.
- Change `AgentGuide.render()` whenever the user-facing model changes, so agents stay accurate.
