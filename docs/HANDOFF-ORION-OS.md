# Orion: handoff (1 December 2026)

This is the complete state of the Orion work: the vision, everything done so far and why, what is in the
code today, what was measured on real phones, the decisions the owner made, and the plan from here.
Read it all before changing anything. The prompt for continuing the work is in
[`docs/CHATGPT-PROMPT.md`](CHATGPT-PROMPT.md).

### Magic7 Pro engineering check, 1 December

The implementation work in this checkout starts from `44e1037`. Physical checks below use the
side-by-side `com.legion.orion.rebuild.honorqa` install on the Magic7 Pro.

- Antigravity ACP 1.5.20 acknowledged model `gemini-4-hydrogen` and `thought_level=low`.
  Orion now selects the advertised configuration and waits for acknowledgement. A live second
  turn recalled the first answer. Approvals from both Home and Chat created the expected QA
  files in the selected project. A queued prompt received a reply, and Stop returned Chat to Ready.
  The initial test exposed a queued reply merging into the previous bubble and a stale Stop summary.
- The archived WebView build used 196,194 KiB app PSS plus 47,181 KiB for its bound renderer with
  one terminal visible. This is a warm process total. Incremental terminal costs need matched
  Home and terminal measurements on each build.
- The native display uses the pinned Termux v0.118.3 emulator and Android view with Orion's existing
  PTY and transcript recorder. The APK includes the module and `wcwidth` notices. The UI reads the
  phone's child-process and battery status and offers Android's settings screens on request.
- On the Magic7 Pro, the Codex device-code sheet produced a full code and opened the official
  verification page. After browser authorization, Codex CLI 0.172.0 reported ChatGPT login inside
  the QA Ubuntu guest. Its refreshed catalog listed `gpt-6.1-terra` and `gpt-5.6-terra`.
  A read-only Codex run explicitly using `gpt-6.1-terra` corrected an off-by-one Python slice
  supplied in the prompt and returned the expected sum of 30. The run finished in 14.8 seconds
  with exit status 0. It did not exercise local file or shell tools. See `codex-terra-magic7.txt`.
- The native QA build passed assembly and lint (0 errors, 8 warnings). Fifteen focused JVM
  tests cover device-code parsing, ACP configuration and conversation turns, and terminal links.
- During a network switch, the saved interactive Terra conversation stalled. Android had two
  current DNS servers and Ubuntu still listed one old server. Opening a separate Ubuntu terminal
  refreshed the resolver and the original turn completed. Terra ran `wc` on the existing QA file
  and returned 7 bytes. A follow-up recalled 7 with zero tool calls. Its separate first-word-length
  answer was off by one. See `codex-existing-chat-magic7.txt`.
- Orion now observes default-network link changes and updates the guest resolver atomically.
  An empty handover or duplicate DNS list leaves the existing file intact. The combined
  native-terminal and DNS build passed 17 JVM tests and was installed over the Magic7 QA
  package with the owner's approval. See `orion-native-network-device.apk` and
  `native-terminal-qa.md` in the evidence folder below.
- The new native terminal reopened the owner's persisted GPT-6.1 Terra conversation in its
  original project. A post-update follow-up in that same conversation recalled 7 with zero tool
  calls. The first Ubuntu prompt appeared by 0.585 seconds in the native capture and by 1.509
  seconds in the old WebView capture. The native build had no bound WebView renderer.
  Foreground Home-to-terminal median PSS changed by +12.88 MiB on the old build and
  −1.41 MiB on the native build. The native delta is within measurement noise; the two
  builds had different sets of running jobs following the update.
- After the owner switched networks again, Android briefly had no default network, then
  reported validated Wi-Fi. Ubuntu's resolver matched Android, and a fresh DNS lookup and
  TLS connection succeeded. The already-open Terra process answered a new prompt with 19.
  Nobody reopened a terminal or restarted Codex. The pre-switch DNS addresses were not
  captured for this handover, so it demonstrates recovery without a manual refresh.
- On the Magic7 Pro the native terminal delivered sticky Ctrl+C and Alt+B once, then delivered
  the next key normally. All six extra keys produced the expected bytes. The input connection
  reported the no-suggestions flag. Tapping an OSC 8 label and emitting OSC 7777 each opened the
  intended URL in Brave. Returning through Home restored the saved viewport at row 55, with
  matching terminal pixels and all transcript markers intact.
- The integrated Home, project-filtered switcher and two-pane QA build passed 19 JVM tests and
  lint reported 0 errors and 8 warnings. The Magic7 Pro accepted the side-by-side APK update.
  The archived file is `orion-home-split-qa.apk`, SHA-256
  `65ee787ce213bde7e869ae4f2839574f2bc360f08950dc59d6c37b8449b3782e`.
- On the Magic7 Pro, dragging a switcher card header onto another opened both windows. An edit
  saved in the upper pane was readable from the lower pane's Linux shell. After a divider drag,
  Home and Switcher restored the original window IDs and divider fraction (0.63637). Taking the
  editor full screen left the other shell running. The swipe and hold gestures opened Search,
  notifications, Controls and Assistant. `phase2-shell-phone.md` links the 13 captures.
- A visual comparison uncovered malformed Home icons on Android. The drawable resources now
  separate the SVG arc flags explicitly. Orion also requests a transient Android navigation bar
  to avoid a second visible gesture handle. In the API 36 emulator, rotating a live pair from
  portrait to landscape moved the divider from horizontal to vertical. Both panes survived a
  horizontal divider drag. The Search field accepted input and the keyboard dismissed normally.
  On the revised Magic7 build, the Home screenshot showed a single bottom handle and complete
  Files, Code, Git, Activity and Settings icons. `phase2-home-reference-before-after.png` compares
  both phone captures with the supplied design. The phone's font scale during the check was 0.85.
- The Android counter sample was imported as source, edited in Orion, then compiled and signed on
  the Magic7 Pro in 51.798 s. The 12,685-byte debug APK has SHA-256
  `7c8a279ac2f9894bb7b344f17554e52b9080d758d30d847d28a96def00772781`. Installed through ADB
  in the API 36 emulator, it displayed the edited title, counted from zero to three and restored
  three after a cold restart. `android-app-proof/` contains the APK, source, build log and captures.
- With the owner's approval, the Magic7 Pro now allows the QA app to request APK installation.
  Android reported `REQUEST_INSTALL_PACKAGES: allow`. For the counter install, Android presented
  a separate confirmation, followed by Honor App Lock asking the owner to authenticate for Google
  Play Store. The per-source setting is intentionally left enabled.
- After owner authentication, Android recorded `com.legion.orion.rebuild.honorqa` as the counter's
  installer. The installed bytes matched the phone-built APK. Orion's Launch action opened the
  edited title, two taps advanced 8 → 9 → 10, and another Launch after stopping only the sample
  restored 10. Android's exit history attributes the Orion workspace process restart during this
  test to `REQUEST_INSTALL_PACKAGES changed` when the source setting was granted. That restart
  interrupted the running Terra process. See `android-app-proof/orion-exit-history-selected.txt`.
- The PC's API 36 x86_64 emulator initially failed inside the bundled ARM64 Java VM at compiler
  startup. On x86 hosts Orion now disables HotSpot's block-zeroing optimization for the bundled
  JVM. The normal **Build APK** action subsequently compiled, signed and verified a starter in
  170.341 s. The emulator's generated APK also passed an independent signature and launcher
  check. The Orion APK containing this change is `orion-android-x86-jdk-qa.apk`, SHA-256
  `9a86693fe82fea966f4cbd5b6afef27d3de51a378e6e3ceed426528384d44444`.
  The offline checkout build passed 19 JVM tests and lint reported 0 errors and 9 warnings.
  On the Magic7 Pro this final build reopened the existing counter APK with Launch available,
  retained the QA install-source permission, and resumed the owner's saved GPT-6.1 Terra chat
  in its original project in Terminal 7.
- On the final build the Grok CLI generated a device code. Orion displayed it in its sign-in
  sheet, copied it to the phone clipboard, and opened the xAI account page in Brave for the
  owner. The owner approved the CLI. On the Magic7, Grok 1.0.97 listed the model catalog and
  `grok-4.7-build-fast` returned 41 for 29 + 12 in eight seconds, with a successful exit.
  See `grok-signin-sheet-crop.png`, `grok-approved-magic7.txt` and `phase2-final-magic7.txt`.
- Evidence on the QA PC is stored under `%LOCALAPPDATA%\OrionQA\2026-12-01`. The file
  `acp-wire-shapes.txt` contains protocol field names and acknowledged configuration values.

### Honor Play provider checks, 1 December

The physical Honor Play (COR-AL00, Android 9 / API 28) received an in-place update of the
side-by-side QA app. The existing **Honor Core QA** project opened. Its ARM64 guest ran Python
3.12.3, Git 2.43.0 and a SQLite calculation. A tap on the terminal's Enter button created the
requested test file. The project terminal also created a separate 76-byte fixture.

After the owner signed in through Brave, source-built Codex 0.172.0 (`gpt-6.1-terra`) and
Grok Build 1.0.45 (Grok 4.7 High) each ran a project command from Orion Chat and returned the
independently measured 76. Neither prompt supplied the expected size. Codex requested
one-time approval when the guest sandbox could not start. The Grok permission card recorded
“Yes, and don't ask again for bash commands”. The original cards on this narrow screen could
clip the other choices. Evidence is in `%LOCALAPPDATA%\OrionQA\2026-12-01\honor-play-current`.

After Google sign-in, Antigravity CLI 1.5.21 acknowledged `gemini-4-hydrogen` and
`thought_level=low`. Orion displayed **Gemini 4 Hydrogen · Low**. From that chat the operator
approved `sha256sum play-qa-acbcee.txt`. The reply matched all 64 characters of an independent
SHA-256 of the file. In the same chat the operator denied a proposed file creation. The chat
returned to Ready and the file was absent in the guest. See `hydrogen-ui-play.json`,
`hydrogen-live-approval.png` and `hydrogen-denied-result.png`.

Four physical taps on the Play also checked the Grok approval layout with disposable local
requests. The same card and ACP response code ran in a separate test app. Each option delivered
its original ID (`allow-once`, `reject-once`, `always-allow`, `reject-always`). The long labels
wrapped and each target measured 608 × 96 pixels. The test sent no decisions to the user's Grok
account. See `honor-play-approval-card/phone-1796143854084959200/wire-receipts.json` in the
dated evidence folder.

In two fresh QA directories, the signed-in Grok 1.0.45 backend also requested permission to read
a marker file. Allowing once returned the independently generated marker to the model. Rejecting
once cancelled the turn and withheld the other marker from both tool output and model reply.
The files' checksums and existing project and account settings were preserved. These live ACP
read requests offered three choices. The separate four-button screen test used Grok's Bash labels.

The final Honor Play QA APK is `orion-play-swiftkey-final-qa.apk`, SHA-256
`146c162954dfd5a4430fe085b540e068b7235f693915fcb30151ae2cc6126688`. SwiftKey previously
capitalized the first letter in a fresh terminal and sometimes kept the last word in its composing
buffer when the operator tapped Orion's Enter button. The terminal now requests exact input,
supplies its starting cursor position and commits pending composition before sending the key.
On the installed build, actual SwiftKey taps entered lowercase `pwd` in a fresh terminal and
Orion Enter returned the project directory with the keyboard visible and hidden. An explicit
Shift+A in `echo A` printed `A`. The raw PTY check also verified one Enter for pending composed
text and preserved Unicode. The offline suite passed all 27 tests. Lint reported 0 errors and
9 warnings. See `swiftkey-final-pwd-visible.png`, `swiftkey-final-explicit-A.png`,
`swiftkey-final-pwd-hidden.png` and `terminal-composition-emulator-validation.txt`.

### Agent interfaces

The project agent tiles open Orion's graphical chat. The Chat/Terminal control opens the vendor's
local CLI in the same project. **Home → App Store → Official apps** also opens the vendor's own
service in an Orion browser window or through Android. Its account and workspace belong to the
provider. The web window exposes **Open in Android** for sites that require the full browser to
sign in. Each provider remains responsible for publishing updates to its hosted UI.

| Provider | Local project interface | Official graphical service and source |
| --- | --- | --- |
| OpenAI | Codex `app-server` over stdio with the installed Codex login | [ChatGPT](https://chatgpt.com/), [Codex on the web](https://chatgpt.com/codex). The [Apache-2.0 source](https://github.com/openai/codex/tree/3d86e43b075adeba2193ec5c22ac92f55afd82e6) in `upstream/codex` includes the Codex terminal UI and app-server protocol. |
| xAI | Grok Build `agent stdio` over ACP with the saved Grok login | [Grok](https://grok.com/). The [Apache-2.0 source](https://github.com/xai-org/grok-build/tree/2bdd1d6a6369de0e8c68132ea4539e9abd9e14a8) in `upstream/grok-build` includes its terminal UI. This snapshot identifies itself as 1.0.45. The QA guest's vendor binary is 1.0.97. |
| Anthropic | Orion talks to the official Claude Code CLI's structured stream. Embedded use requires a supported API or cloud credential. The terminal offers the vendor's own sign-in flow. | [Claude Code for the web](https://claude.ai/code). See [Anthropic's integration terms](https://code.claude.com/docs/en/legal-and-compliance). |
| Google | Antigravity `agy acp` uses the guest's authenticated local CLI | [Antigravity](https://antigravity.google.com/), [Google's ACP integration](https://antigravity.google/docs/ide/extensions/acp). |

The pinned Git submodules carry their original licenses and notices. Initialize them with
`git submodule update --init upstream/codex upstream/grok-build`. A verified source-built executable
can be kept separately at `/opt/orion/source-builds/<agent>/bin/<agent>` in Ubuntu, where `<agent>` is
`codex` or `grok`. The agent's Official apps sheet then offers **Source-built terminal**.

The integrated UI APK `orion-agent-ui-touch-qa.apk` has SHA-256
`a0bb61b5e71b5a347c042785fe1ec375d935d648f88aa5de6d7444da2df2eed9`. It passed 24 JVM tests and
lint reported 0 errors and 9 warnings. On the Magic7 Pro, Enter sent one carriage return with the
keyboard open and closed. Both mouse-tracking modes (1000 and 1003) delivered the tapped cell's
press and release to the running program. Wheel events, text selection, and opening the keyboard
in a mouse-aware program also passed. See `terminal-touch-qa/README.md` in the QA evidence folder.

On the Magic7 Pro, the operator opened three new project chats, typed a different arithmetic
prompt into each Android text field and tapped Send. Codex (`gpt-6.1-terra`, xhigh) returned
85 for 37 + 48. Grok Build (Grok 4.7, High) returned 81 for 54 + 27. Antigravity (Gemini 4
Hydrogen, Low) returned 87 for 63 + 24. See `native-provider-chats-magic7.txt` and
`native-agent-uis-magic7.png`. The emulator also opened all five official web entries, including
both ChatGPT and Codex on the web. Their observed page titles are in `vendor-pages-emulator.json`.

The official Claude Code ARM64 CLI 2.1.333 initialized on the Magic7 Pro. The guest needs an
Anthropic API or supported cloud credential for a live integrated reply. The APK
`orion-agent-ui-final-qa.apk` (`340ba3e4dbbb5685ae6cc8eea9afbc653381b4a548986fc2606e2306407b8ff0`)
passed 25 JVM tests and lint reported 0 errors and 9 warnings. The phone displayed the sign-in
guidance once on that build. The owner selected **Haiku only** for Claude Code testing. With the
owner's subscription subsequently signed in, the unmodified CLI ran `--model haiku` on the
Magic7 Pro and answered 43 for 16 + 27. The provider reported `claude-haiku-5-5` as the sole
model used. See `claude-haiku-terminal-magic7.json`. Select Haiku explicitly before a test
prompt in the vendor web UI as well.

The Magic7 Pro then received `orion-haiku-source-grok-qa.apk`, SHA-256
`06f05cb7e1aa41485cd8cd1b338b76c13f2c9dde8cac39e2f29bdcb5555e1630`. All 26 JVM tests passed.
Lint reported 0 errors and 9 warnings. On the phone, opening the Claude Code project tile and
switching to Terminal started two distinct CLI sessions. Their process arguments contained
`--model haiku` with no fallback model. The integrated chat also passed `--bare`. The official
terminal retained its provider sign-in. Production builds retain the user's Claude model choice.

The installed `orion-haiku-grok-isolated-qa.apk` has SHA-256
`7f335a3f1c695e0b4943ffc3d3cca462627de99b5669e630a1138e44717872d8` and passed the same 26
tests and lint. The source-built Grok runs with automatic updates disabled and a separate
leader socket. Its ARM64 binary is 284,041,328 bytes, SHA-256
`0317c434e238cd7c3dadabfdb3de550b59e11ec988be6440c6119737043ba9df`. The Magic7 reported
`grok 1.0.45 (2bdd1d6a6369)` and displayed the terminal UI. In the QA project the operator
opened **Grok Build → Official apps → Source-built terminal → Chat**, submitted a byte-count
prompt and approved the displayed command with **Yes, proceed**. Grok returned 5 and the chat
became Ready. The existing Grok install remains available at 1.0.97. See
`source-grok-chat-magic7.json` and `arm64-source-builds/grok-1.0.45-2bdd1d6-aarch64-linux-gnu/`.

The Magic7 also ran source-built Codex 0.172.0. Its CLI SHA-256 is
`6bc413028154f60848cb73a26da87a1af99678ca6bb151413fd2c00ad61ce1a6`. File tools use
the matching `codex-code-mode-host`, SHA-256
`438387527d2dc395591daac0a908d6af41c8286cbb9fc5d8156c26c41555bdbd`. The project picker
opened the source terminal and Chat. A fresh GPT-6.1 Terra chat received a QA fixture name.
Its prompt withheld the contents and byte count. Codex could not establish bubblewrap's
app-server socket mount isolation in the stock Android guest. Orion showed a one-time
approval for a filename search and then for the exact `find`/`wc` command. The command
finished and Terra reported 40, matching the independent count. See
`source-codex-file-result-magic7.json` and `source-codex-read-approval-magic7.png`.
The full offline suite passed 27 tests after adding a Codex Stop regression. The APK's runtime
code is unchanged by the test. The [source build instructions](../tools/agents/README.md)
cover both upstream checkouts, the helper programs and their notices.

On the same Magic7 QA install, Android recorded a separate `iAwareR[LowMem](fg-service)`
SIGKILL at 17:40 local time during the PC build. Orion recovered its saved window records and
marked the running jobs interrupted. After the file-tool checks, Orion's window search
reopened Terminal 14 and the operator verified the owner's original Terra process and session
in its original project. The planned unplugged screen-off test remains deferred.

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

`TerminalView` uses `TYPE_TEXT_VARIATION_PASSWORD` with a text-class, multiline, no-suggestions
input connection. The terminal renders its own text and keeps it visible. On the Honor Play,
SwiftKey preserved the first lowercase command and an intentional capital. The code editor also
uses a password-type keyboard. Chat, command, package, file-name and URL fields use `CodeKeyboard`.
The Play chat composer preserved the exact `.txt` name when entering a project-file prompt.
Android's `adb input` can duplicate characters when injecting keys in bursts. Physical Bluetooth
keyboard coverage remains separate from the on-screen keyboard tests above.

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
  link and code, shows them natively, copies the code, and opens the page. On the Magic7 Pro the owner
  completed the Codex flow in Brave. See the engineering check above for the individual provider results.
- **Native chat over ACP** (`AgentChat.kt`, `ChatWindow.kt`, new; Agent Client Protocol = JSON-RPC over the
  agent's stdin/stdout). `agy acp` (Antigravity) and `gemini --experimental-acp` open in Orion's chat window:
  streamed replies, thoughts, tool calls with diff counts, plans, permission cards (`session/request_permission`
  → job **NeedsYou**, answerable from Home/notifications), Stop (`session/cancel`), queued messages, and a
  Chat/Terminal switch. The Magic7 Pro run verified the negotiated Hydrogen model, Low effort, a second
  conversational turn, tool approval from Home and Chat, queued input, and Stop. See the engineering
  check above for the observed issues and the location of the protocol evidence.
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
adb burst typing can double letters (verify real keyboards); project creation leaves "No project" windows
if tools are opened before a project exists.
