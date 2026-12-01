# Orion: handoff (1 December 2026)

This is the complete state of the Orion work: the vision, everything done so far and why, what is in the
code today, what was measured on real phones, the decisions the owner made, and the plan from here.
Read it all before changing anything. The prompt for continuing the work is in
[`docs/CHATGPT-PROMPT.md`](CHATGPT-PROMPT.md).

---

## 1. The vision (the owner's words, condensed)

Orion is an Android app that turns an unrooted phone (primary: **Honor Magic7 Pro**, Android 17) into a
primary development computer, and more: **a whole new OS inside Android**.

- You open the app, unlock it, and land on a **Home screen that holds every app** (iOS-style pages, **no app
  drawer**), with **many widgets** that track everything (agents, jobs, builds, CI, servers, system, to-dos…).
- **Look:** Apple's design language: icons, type, colours, shapes. **Behaviour:** flexible like a desktop
  Linux, with full **multi-window** work (full screen, split, floating; free windows on a monitor).
- **AI agents are native apps**: Claude Code, Codex, Antigravity, Grok Build, Gemini CLI. They are installed and
  updated from an **App Store**, open as native chat apps, sign in with their own accounts.
- A **system Assistant** ("Siri for the OS"): choose its model from any signed-in agent; it controls the OS
  (open/close apps, find/move/organise files, create and run projects, install apps, change settings). Anything
  destructive asks first.
- **Build your own apps with AI**: ask the Assistant, it makes an app that lands on Home and updates in place.
- **Files** as good as Ubuntu's Files. Settings, Control Center, Notification Center, app switcher.
- Works phone-only (portrait/landscape, keyboard over the screen), with Bluetooth keyboard + mouse, and on a
  monitor (desk layout; separate second screen where Android allows).
- Scale: ~10 Claude + 10 Codex sessions, 10 browser tabs, 2–3 previews, across projects. A **window and its job
  have separate lifetimes**; closing a window never stops the job.
- **"The best version possible, at any cost, without root."**

---

## 2. Repository and branches

- Repo: `C:\Work\legionStudio\OrionRebuild`, branch **`codex/orion-rebuild`**.
- `origin/codex/orion-rebuild` is at `d4b7cee` (the first design handoff). **11 local commits are not pushed**
  (Codex's Stage 1–2 implementation and its test records, ending `17efed5`).
- **Everything described in sections 4–9 is uncommitted** in the working tree (about 25 files changed plus new
  files). It builds (`:app:assembleDebug` passes as of this handoff). Commit it first, in logical commits.
- `docs/design/` (untracked) was already there and is not part of this work. Leave it alone.

Stack: Kotlin + Jetpack Compose (Material3 BOM 2025.01.01), minSdk 28, **targetSdk 28 on purpose** (Android
only lets a targetSdk ≤ 28 app execute binaries it downloads into its data directory; this is a sideloaded
build). arm64-v8a only. Package `com.legion.orion.rebuild`. Modules: `:app`, `:terminal` (PTY + xterm.js in a
WebView today), `:buildtools`. Linux = Ubuntu 24.04 under **PRoot** (`files/linux-v1/`). Full VMs = QEMU.

---

## 3. Design documents

| Path | What |
|---|---|
| `docs/ui-design/DESIGN-SPEC.md` | Tokens, icons, the window/job model, shell components, per-screen behaviour (Shell v1) |
| `docs/ui-design/CODEX-PROMPT.md` | The original 7-stage plan Codex followed (Stages 1–2 done) |
| `docs/ui-design/screens/*.dc.html` + `png/` | Shell v1: 39 screens, exact copies, rendered at 2× |
| **`docs/ui-design/os/screens/*.dc.html` + `os/png/`** | **Orion OS: the current target design, 16 screens** |
| `docs/ui-design/reviews/` | Stage 1/2 reviews, emulator and phone screenshots |

Open any `.dc.html` in a browser (the bundled `support.js` renders it offline, including clicks and state).
The PNGs are what each screen should look like. The live, editable canvas is a claude.ai Design artifact
(page "Orion OS"); the repo copies are the source of truth for you.

**Orion OS screens** (`docs/ui-design/os/png/`):

| Screen | Purpose |
|---|---|
| OS-Lock | Lock screen: time, status widgets, approvals answerable from the lock screen (fingerprint) |
| OS-Home | Home page 1: Assistant widget, Running + Projects widgets, app grid, Search pill, page dots, dock |
| OS-Widgets | Home page 2: widgets: Agents, System, Servers, Builds & PRs, Agent limits, To-do |
| OS-WidgetGallery | Add a widget: 19 widget types in Work / AI / System / Personal, sizes S/M/L with live preview |
| OS-Search | Pull down on Home: apps, projects, files, actions, plus "Ask Orion" |
| OS-Assistant | Assistant overlay: what it did (with Undo), approval card for destructive actions, model chip |
| OS-Notifications | Notification Center: Needs you (Allow/Deny, inline reply), Running (progress), Earlier |
| OS-Control | Control Center: Linux status, toggles (keep awake, DND, dark, desk), Assistant model, text size |
| OS-Switcher | Open apps as cards, filtered by project; drag a card onto another for split |
| OS-Split | Split screen (two panes, drag handle) + a floating window |
| OS-Navigation | **The navigation system** (see below) |
| OS-Store | App Store: Discover / Agents / Linux / Updates, Get / Update / Open, auto-update |
| OS-Files | Files: path bar, places, grid/list, selection mode with Copy/Move/Compress/Share/Trash, search |
| OS-Settings | iOS grouped Settings: profile, Assistant (model, permissions), accounts, Home, Linux, storage… |
| OS-BuildApp | Ask the Assistant for an app → preview, name/colour/icon → added to Home (+ a widget) |
| OS-Desk | Desk mode on a monitor: menu bar, desktop widgets, free windows, dock with running dots |

**Navigation system (must be identical everywhere):**
- Bottom bar: swipe up = Home; swipe up and hold = open apps; swipe along = previous/next app; press and
  hold = Assistant.
- Pull down from top-left = Notification Center; top-right = Control Center; anywhere on Home = Search.
- Swipe left/right on Home = Home pages. Hold an icon or widget = edit Home / add widgets.
- Inside apps: back chevron that names its destination, large titles that shrink, sheets drag down to close,
  one segmented control per app (never nested tabs). Android's edge-swipe Back still works.
- Keyboard: Meta = Home, Meta+Space = Search, Alt+Tab = switch, Meta+O = Assistant, Meta+←/→ = snap.

**Visual resources:** Apple's own UI kits, SF Pro and SF Symbols are licensed only for Apple platforms and must
not ship in Orion. We use **Inter** (close to SF Pro) and **Ionicons 7.4.0** (MIT, iOS-style; the SVGs used in
the designs are inlined in the `.dc.html` files). Colours: bg `#000`, surfaces `#1C1C1E` / `#2C2C2E` /
`#3A3A3C`, accent `#0A84FF`, secondary label `rgba(235,235,245,.6–.7)`, green `#30D158`, orange `#FF9F0A`,
red `#FF453A`. Job state glyphs: running (blue ring), needs you (orange !), finished (green ✓), failed (red ✕),
interrupted (grey ‖).

---

## 4. What was done in this session, and why

### 4.1 Review and fixes of Codex's Stage 1–2 (shell)
Found on the emulator and the phones, all fixed (uncommitted):
- **One attention definition** (`ShellWidgets.kt`: `unresolved`, `attention`, `needsYouCount`, `failedCount`,
  `unseenFinished`) so Home, the shelf capsule, Activity and Overview agree. Counts disagreed before.
- `ShellJob.age()`, `restartable`, `ShellWindow.displayTitle` (names windows by file/folder/site, not "Files 3").
- Activity: attention cards with age and Restart/Re-run, "Finished since you looked", compact rows.
- Restarting a failed job marks the old failure seen.
- **Dock reuses single-view tools** (Files, Git, Build, Packages, Settings, Projects, VM, Desktop) instead of
  stacking duplicates; terminals/agents/browsers still open new windows (`ShellWorkspace.kt`).
- **Return chip** no longer sticks forever: cleared on Home and when a new window opens (`WindowManager.kt`).
- **Closing a window from Overview keeps you in Overview** (close no longer bumps `navigationVersion`).
- **Failed jobs show the real error line** from the transcript (`failureSummary` in `WorkspaceViewModel.kt`).
- **Keyboard detection:** the activity is `adjustResize` without edge-to-edge, so Compose's IME inset is always
  0; `rememberKeyboardVisible()` (`OrionShell.kt`) uses the visible window frame. The shelf now hides while
  typing.
- Landscape: Home merges search and dock into one bar; Overview uses 3–4 columns on wide screens.
- Terminal icon (`OrionIcons.Terminal`), "Review diff" only on code windows, Browser hides the keyboard on Go.

### 4.2 Typing in terminals and code fields
SwiftKey was capitalising, auto-correcting and inserting spaces into shell commands. `TerminalView` now reports
`TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | TYPE_TEXT_FLAG_NO_SUGGESTIONS` (the Termux approach). Command, package,
file-name and URL fields use `CodeKeyboard`; the code editor uses a password-type keyboard (no suggestions;
text stays visible). Verified exact on the phone. Note: adb's burst injection (dozens of keys in ms) can still
double letters; human-speed typing is exact. Check with a Bluetooth keyboard.

### 4.3 Tool windows rebuilt to the design (`ToolWindows.kt`, new)
Files, Editor (line numbers that stay aligned with wrapping, light syntax highlighting, undo, key bar), Terminal
(chips, key caps, full key bar with sticky Ctrl/Alt that also apply to the next typed letter), Git (Changes /
History / Branches, per-file staging checkboxes, +/− counts, commit box, pull/push, agent branches), Build & Run
(targets, commands, output, recent runs), Agents (sessions by state, filter, new-session sheet, setup sheet),
Browser (bottom address bar). Git data comes from one PRoot process (`GIT_SNAPSHOT`) because each PRoot start
costs time. Short prompt `~/dir branch $` via `/etc/orion-bashrc` (`LinuxRuntime.writePromptFile`).
Window panes are black; panels draw their own surface1 cards. Old Material panels were deleted.

### 4.4 Apple-like feel (`theme/OrionIos.kt`, new)
- Ripple removed app-wide; `PressHighlight` (iOS-style brighten on press) installed as `LocalIndication`.
- `OrionAlert` (iOS alert), `OrionField`, `OrionSwitch` (green iOS switch), `OrionToast` (replaces snackbar).
- New Project is an iOS sheet (starter cards, grouped details, switch). All `AlertDialog`s, outlined text
  fields, radio/checkbox, Material switch were replaced. Install tool and VM windows restyled.
- Fields inside sheets request focus only after the sheet's window has focus (it silently failed before).

### 4.5 Agents
- **Codex fails under PRoot** with "failed to record pid-managed app-server … start time"; fixed by launching
  with `--no-daemon` (`Agent.launchArgs`).
- **Browser hand-off:** there is no browser inside Linux. `xdg-open`, `sensible-browser`, `www-browser`,
  `orion-open` in the guest write `OSC 7777;open;<url>` to the terminal; the terminal opens it on Android.
  `BROWSER=/usr/local/bin/orion-open`. OSC 8 hyperlinks are clickable. Loopback `http://localhost|127.0.0.1`
  links are allowed. Verified: `xdg-open https://example.com/` opened the phone's browser.
- **Sign-in like OrionBuilderAndroid** (`C:\Work\legionStudio\OrionBuilderAndroid`, see its
  `codex/CodexAuthManager.kt`, `grok/GrokAuthManager.kt`, `claudecode/ClaudeCodeAuthManager.kt`):
  device-code flows. `AgentSignIn.kt` + the sign-in sheet in `ToolWindows.kt`:
  Codex `codex login --device-auth`, Grok `grok login --device-auth` (both flags confirmed on the phone),
  Claude `claude auth login --claudeai` (paste the code back), Gemini/Antigravity interactive. Orion reads the
  link and code, shows them natively, copies the code, opens the page. **Built and installed; not yet
  completed by a person** (the phone locked).
- **Native chat over ACP** (`AgentChat.kt`, `ChatWindow.kt`, new; Agent Client Protocol = JSON-RPC over the
  agent's stdin/stdout). `agy acp` (Antigravity) and `gemini --experimental-acp` open in Orion's chat window:
  streamed replies, thoughts, tool calls with diff counts, plans, permission cards (`session/request_permission`
  → job **NeedsYou**, answerable from Home/notifications), Stop (`session/cancel`), queued messages. Tries
  `--effort low` first, picks a model containing "hydrogen" via `session/set_model` when offered. Chat/Terminal
  switch. **It compiles; it has never been run.** The owner is signed in to Antigravity on the Magic7 Pro and
  wants it tested with model **Hydrogen at Low effort**. First run will need the ACP event shapes checked
  against what `agy acp` actually sends (log stdout to a file and compare).
- Installed on the Magic7 Pro test copy: Codex 0.172.0, Grok 1.0.96, Antigravity 1.5.20.

### 4.6 Orion OS redesign
See section 3. Owner decisions: iOS look; **no app drawer, everything on Home**; full widget set; local
profile with passcode/fingerprint; Assistant default model = first signed-in agent, switchable in Control
Center; Ionicons + Inter instead of Apple assets; one navigation system everywhere.

### 4.7 Stack assessment and benchmark (Magic7 Pro)
Decision: **keep Kotlin + Compose** for the OS shell; change four subsystems (section 7). Measured:

| Test (in PRoot Ubuntu) | Seccomp on (our build, default) | Off |
|---|---|---|
| Start 200 processes | 0.97 s | 1.60 s |
| Walk ~40k files | 0.47 s | 0.98 s |
| Git init + add 50 + commit + status | 0.27 s | 0.50 s |
| Python CPU work | 0.45 s | 0.37 s |

- 200 process starts from Android's own shell took 1.40 s, so PRoot is not the process-start bottleneck.
- **One open terminal costs ~250 MB** (app +109 MB, plus a 137 MB WebView renderer process).
- **Android's phantom-process killer** (limit 32 child processes) killed the terminal itself
  ("Killing PhantomProcessRecord … Trimming phantom processes") within a minute in the background.
  With `settings put global settings_enable_monitor_phantom_procs false` (= Developer options → Disable child
  process restrictions), **63 processes survived 90 s in the background with zero kills.** That setting is
  now applied on the Magic7 Pro (owner approved). Orion is not battery-optimisation exempt yet.
- `run-as` shells have no network (no inet group); test network things inside the app.

---

## 5. Testing on real phones

| Phone | adb serial | Notes |
|---|---|---|
| Honor Magic7 Pro (PTP-N49), Android 17, API 37, 12 GB | `AXUG025411000804` | Primary. 1280×2800, density 476. Phantom limit off. Install with `--user 0` (a private-space user exists) |
| Honor Play (COR-AL00), Android 9, API 28 | `RFS3Y18821034001` | Old device; no blur; good for low-end checks |

- **Signing:** both phones' real `com.legion.orion.rebuild` were signed by another machine's key; this PC cannot
  update them. **Never uninstall them** (user data, no backup). Test builds go side by side as
  `com.legion.orion.rebuild.honorqa`:
  `.\gradlew.bat --init-script tools\device\honorqa.gradle :app:assembleDebug` then
  `adb -s <serial> install --user 0 --no-streaming -r app\build\outputs\apk\debug\app-debug.apk`.
- Drive the UI: `tools/device/ui.py list|tap "<text or content description>" [index]` and
  `tools/device/type.py "<text>"` (set `ORION_DEVICE=<serial>`; types one key at a time; add a 2nd arg to skip
  Enter). Screenshots: `adb -s <serial> exec-out screencap -p > shot.png`.
- In Git Bash set `MSYS_NO_PATHCONV=1` before adb commands with device paths.
- App files: `adb shell run-as com.legion.orion.rebuild.honorqa ...` (Linux guest at
  `files/linux-v1/ubuntu`, terminal transcripts at `files/shell-logs/<job id>`).
- Benchmark: `tools/bench/proot-bench.sh` (push to `/data/local/tmp`, run with `run-as <pkg> sh`).
- The phones lock themselves; ask the owner to unlock. Never type passwords or PINs.
- Emulator (`emulator-5560`, x86_64) cannot run PRoot (seccomp crash); use it only for pure UI checks.
- Repo files are **LF**; on Windows, write files with LF (Python: `newline="\n"`).
- Lint baseline: 0 errors, 7 warnings (GradleDependency ×6, ChromeOsAbiSupport). Re-run after big changes.

---

## 6. Owner preferences (follow them)

- Test on the real phone, show screenshots, report honestly (what was verified vs not).
- Design first in the canvas/design files, then build to match exactly.
- Ask before committing or pushing, before changing phone settings, and before anything destructive.
- Never invent numbers or results. Never use Apple's proprietary assets. No root.
- Plain, short explanations; iOS-quality polish; efficiency and robustness matter more than speed of delivery.

---

## 7. The plan from here (in order)

**Phase 0: commit.** Commit the uncommitted work in logical commits (shell fixes; keyboard; tool windows;
iOS feel; agents sign-in + browser bridge; ACP chat; OS designs + tools; handoff docs). Ask the owner before
pushing (11 older local commits are also unpushed).

**Phase 1: robustness foundations.**
1. Phantom-process handling: detect the limit at startup (`settings get global
   settings_enable_monitor_phantom_procs`, Android 12+), explain it in a native onboarding card and deep-link to
   Developer options; later apply it automatically through Shizuku (Phase 6).
2. Request battery-optimisation exemption (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`), proper foreground
   service types, a single ongoing notification while jobs run.
3. **Native terminal**: replace the WebView/xterm.js terminal with Termux's `terminal-emulator` +
   `terminal-view` libraries (Apache-2.0; confirm the licence of the exact version you vendor), wired to our
   existing PTY (`TerminalSession`). Keep: sticky Ctrl/Alt key bar, the no-suggestion input type, OSC 7777
   browser hand-off, OSC 8 links, scrollback restore, transcripts. Re-measure memory (target: a few MB per
   terminal instead of ~250 MB) and startup time.

**Phase 2: Orion OS shell (match `docs/ui-design/os/` exactly).**
Lock screen (local profile, passcode/biometric via `BiometricPrompt`), Home pages with apps and widgets (drag
to rearrange, folders), widget system (the 19 widget types; S/M/L; live data from the job registry, Linux, Git,
system), pull-down Search, Notification Center, Control Center, app switcher grouped by project, split screen
and floating windows, the navigation gestures in section 3, "Use Orion as Home" (handle `ACTION_MAIN` +
`CATEGORY_HOME` so the user can make Orion the phone's launcher), landscape and desk mode (free windows; second
display through Android's `Presentation`/display APIs where available). Wallpaper and text size settings.

**Phase 3: agents as native apps.**
Finish and test ACP chat with Antigravity (model Hydrogen, effort Low) on the Magic7 Pro; complete device-code
sign-in for Codex and Grok with the owner; add Claude Code and Codex chat views (Claude Code: stream-JSON mode /
Agent SDK or an ACP adapter; Codex: `codex app-server` or an ACP adapter), keeping Chat/Terminal switch.

**Phase 4: the Assistant.** An `orion-os` MCP server inside Orion (tools: list/open/close/arrange apps and
windows; search/open/move/rename/tag files; create/clone/run/commit projects; install/update apps; read/change
settings; add widgets), passed to the chosen agent through ACP `session/new` → `mcpServers`. Destructive tools
always go through an approval card. Assistant overlay as designed.

**Phase 5: App Store and your own apps.** App manifest (id, name, icon, type: native / agent / linux /
web-app, version), a hosted catalog, install/update/remove (agent CLIs via `AgentInstaller`, apt packages, web
apps), update badges, auto-update that waits for running sessions. "Orion web apps": HTML/JS run in an Orion
window with a small permissioned SDK (files, windows, notifications, DND, Assistant); the Assistant builds them
(`OS-BuildApp`).

**Phase 6: deeper and faster.**
- Files app at Nautilus level (places, path bar, grid/list, multi-select, drag between windows, compress/extract,
  Open with, previews, tags, Git badges, 30-day Trash, search by name and contents).
- Native fast-path tools (Android-native git/node/ripgrep/python builds run without PRoot for hot paths).
- Linux GUI apps through an in-app X11 display server (the Termux:X11 approach) instead of the QEMU VM;
  touch-direct and trackpad modes; GPU later via Mesa/Turnip. Note Termux:X11 is GPLv3: do not copy its code
  into Orion without the owner deciding on licensing; write our own or use a compatible library.
- Shizuku integration (optional, user-enabled): apply the phantom setting, silent APK installs, logcat for the
  device-test window.
- Notification access (phone notifications inside Orion), usage of the second display.
- Performance hygiene: baseline profiles, R8, newest Compose BOM, only compose visible windows.

**Known open issues:** Honor Play lacks blur (API 28); Overview shows numbered titles for duplicate windows;
adb burst typing doubles letters (verify real keyboards); ACP chat untested; sign-in sheets untested by a person;
project creation leaves "No project" windows if tools are opened before a project exists.
