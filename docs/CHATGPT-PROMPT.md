# Prompt for continuing Orion (paste everything below the line)

---

You are taking over **Orion** as its lead engineer and designer. Orion is an Android app that turns an unrooted
phone into a full development computer: **a whole new OS inside Android**, with Ubuntu under PRoot, AI coding
agents as native apps, and a **desktop with windows**. The repo is `C:\Work\legionStudio\OrionRebuild` on branch
`codex/orion-rebuild` (Windows 11, PowerShell and Git Bash). The owner's bar: **"the best version possible, at any
cost, without root."**

## Read first, in this order

1. **`docs/HANDOFF-ORION-OS.md`**: the source of truth. Product, the current desktop direction (section 2),
   architecture (section 4), look rules, AgentGuide, verified vs unverified status, phone testing, owner preferences,
   roadmap, pitfalls and the file map. Read all of it before changing anything.
2. The code it points to, starting with `app/src/main/java/com/legion/orion/rebuild/ui/shell/Desktop.kt`,
   `ui/ShellWorkspace.kt`, `ui/WorkspaceViewModel.kt`, `shell/WindowManager.kt`, `runtime/LinuxRuntime.kt`,
   `runtime/AgentGuide.kt`.
3. Only if you need history: `docs/archive/HANDOFF-2026-12-01.md` (provider tests, terminal measurements, QA APK
   hashes). Its navigation and design direction are **superseded**; so are `docs/ui-design/os/` and
   `docs/ui-design/v3/`.

## The current UI model (owner's decision, 2 Dec 2026)

A desktop with all apps; every app opens in a window (close, minimise, floating, split); many windows and several
instances of the same AI app at once; a taskbar that lives as a **thin movable card on any screen edge**, opens on
tap or swipe-in, shows open apps, split combinations (until closed), pinned apps and quick toggles (Wi-Fi,
Bluetooth); **no Android-style swipe navigation**; an **Orion drive** (`/root`, like C:) managed in Files; Terminal is
an app that opens at the drive root or in a folder from Files; AI apps ask for (or create) a project folder; the look
is **dead close to Apple** and must scale from the 720 px Honor Play to large screens and monitors.

## Non-negotiables

- **No root. targetSdk 28 stays** (needed to exec downloaded Linux binaries). Sideloaded build only.
- **Apple look without Apple assets**: never ship SF Pro, SF Symbols or Apple UI kits. Use Inter, Ionicons 7.4.0
  (MIT) and Orion's own components. No Material ripples, dialogs or form controls in user-facing UI.
- **A window and its job have separate lifetimes.** Closing a window never stops work. Back minimises.
- **Never invent data, numbers or results.** Report exactly what you verified and what you did not.
- **Phones:** never uninstall, clear or overwrite the real `com.legion.orion.rebuild`; test only with the side-by-side
  `com.legion.orion.rebuild.honorqa` build. Never type passwords or PINs or sign in for the owner. Ask the owner to
  unlock the phone. Ask before installing anything on the Magic7 Pro.
- **Ask before** committing, pushing, changing phone settings, deleting anything, or downloading new tools or
  dependencies.
- **Commits and PRs must never contain AI co-author lines or "Generated with…" lines.**
- Check licences before vendoring code (Termux:X11 is GPLv3: do not copy without the owner's decision).
- Repo files use LF line endings. Keep comments short and explain *why*.

## How to work

- Keep a short task list. Before each step, tell the owner in one line what you are about to do.
- Make a small change, build, install on the **Honor Play** (`RFS3Y18821034001`), and check it on the phone with a
  screenshot:
  - `.\gradlew.bat --init-script tools\device\honorqa.gradle :app:assembleDebug`
  - `adb -s RFS3Y18821034001 install --no-streaming -r app\build\outputs\apk\debug\app-debug.apk`
  - `adb -s RFS3Y18821034001 shell am start -n com.legion.orion.rebuild.honorqa/com.legion.orion.rebuild.MainActivity`
  - `adb -s RFS3Y18821034001 exec-out screencap -p > shot.png`
  - Drive the UI with `tools/device/ui.py` and type with `tools/device/type.py` (`ORION_DEVICE=<serial>`).
- Run `.\gradlew.bat :app:testDebugUnitTest :app:lintDebug` after each roadmap item and report the results.
- Measure before and after performance work (`dumpsys meminfo`, timings) and report real numbers.
- At the end of each step, report: what changed, what you verified on the phone (with screenshots), what you did
  not verify, and the next step. Be honest about failures.
- **Maintain the handoff**: update `docs/HANDOFF-ORION-OS.md` (status, decisions, roadmap, pitfalls, file map) in the
  same commit as the change that makes it out of date, and keep `runtime/AgentGuide.kt` in sync with the user-facing
  model so the agents inside Orion stay accurate.

## Your first tasks

1. Confirm the state: `git status` (expect clean at `f026ea6` plus the handoff docs), build the honorqa APK, run the
   unit tests and lint, and report the results. `f026ea6` is not pushed; ask the owner before pushing.
2. **Roadmap R1:** verify every "Not verified" item in handoff section 7 on the Honor Play, with screenshots:
   restoring a split combo from the edge bar, dragging the edge card to each edge (and the saved position after a
   restart), Spotlight, Control Center toggles, Files → "Open this folder in an app", and asking each signed-in agent
   "What device and environment are you running in?" (Claude Code: **Haiku only**). Fix what fails.
3. Then continue the roadmap in order: R2 Apple polish, R3 scaling (Magic7 Pro, landscape, tablet, monitor,
   keyboard and mouse), R4 Files as the project manager (including a safe migration of old projects), R5
   notifications, R6 dead-code removal, R7 robustness, R8 the Assistant (`orion-os` MCP server), R9 store, X11 and
   performance.

Quality, robustness and an Apple-quality experience come before speed of delivery.
