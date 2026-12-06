# Orion Workstation Desktop — Complete UI/UX Redesign Specification

**Status:** Proposed for Owner Review (No Android code modified yet)  
**Target Branch:** `codex/orion-rebuild` (baseline `f026ea6`)  
**Devices:** Honor Play (`COR-AL00`, Android 9 / API 28, `360 × 780 dp`), Honor Magic7 Pro (`PTP-N49`, Android 17 / API 37, `~430 × 941 dp` portrait / `~941 × 430 dp` landscape), External Monitors (`1280 × 720 dp` to `2560 × 1440 dp` scaled `100%–175%`).

---

## 1. Design Authority & Non-Negotiable Exclusions

1. **Desktop OS inside Android**: Desktop surface holding every app; Orion Drive (`~` = `/root`) managed in Files like PC `C:`; every app opens in a window (`close`, `minimise`, `floating`, `split`, `full screen`); multiple instances per AI app and 33+ open windows/tabs at once.
2. **Thin Movable Edge Taskbar**: Auto-hiding pill card movable to any screen edge (`Left`, `Right`, `Top`, `Bottom`), opens on tap or inward drag on the card, holds Search, Ask Orion, Show Desktop, Split Combinations (persisting until separated/closed), Running Windows / Grouped Stacks, Pinned Apps, Quick Toggles, and Activity badge. Pins open as a Dock on wide monitors.
3. **Never Brought Back (Rejected Patterns)**:
   - No app drawer (all apps live on the desktop; Workbench CLI utilities sit cleanly in a Desktop folder instead of flooding the root grid).
   - No Android-style edge/bottom swipe navigation gestures (Android Back closes top overlay first, then minimises active window; never stops work).
   - No fixed bottom bar.
   - No mandatory project before working; no `Home → Project → Tool` 5-tab funnel.
   - No unlabelled controls, hidden long-press-only actions, or nested tabs.
   - **No Apple assets**: Never ship SF Pro, SF Symbols, or Apple UI kit artwork. Visual parity is achieved strictly using **Inter** (OFL), **JetBrains Mono** (OFL), **Ionicons 7.4.0** (MIT), and **Orion-drawn 24×24 SVG vectors**.

---

## 2. Visual System, Contrast Fixes & Responsive Tokens

### 2.1 Color System (Dark Workstation Theme)

| Token | Value | Contrast / Usage |
|---|---|---|
| `bg` | `#000000` | Window interior canvas (OLED black) |
| `deskBg` | `#0B0B0C` | Desktop wallpaper backdrop base (subtle radial indigo-slate glow on Magic7/Monitor; flat gradient on Honor Play) |
| `surface1` | `#1C1C1E` | Cards, panes, sheets, unfocused title bar |
| `surface2` | `#2C2C2E` | Rows inside cards, inputs, chips, focused title bar (`#28282B`) |
| `surface3` | `#3A3A3C` | Buttons, key caps, compact context menus |
| `surface4` | `#48484A` | Sheet grabbers, secondary dividers |
| `glassBlur` | `rgba(36,36,39,0.84)` + `24dp` blur | **API 31+ (Magic7 Pro / Monitor)**: `OrionGlass` backdrop blur + `0.5dp` top specular border `rgba(255,255,255,0.16)` |
| `glassSolid` | `#242427` (`96%` alpha) | **API 28 Fallback (Honor Play)**: Crisp solid fill with `0.5dp` `rgba(255,255,255,0.14)` border, zero blur lag |
| `label` | `#FFFFFF` | Primary text (`21:1` on `bg`, `16.9:1` on `surface1`) |
| `secondaryLabel` | `rgba(235,235,245,0.68)` | Raised from `0.62` to `0.68` for Honor Play LCD clarity (`≥ 5.8:1` on `surface2`) |
| `accentFill` | `#006CE0` | **FIXED Primary Blue Button Fill** (`4.93:1` contrast with `#FFFFFF`, fixing the `3.65:1` `#0A84FF` button failure) |
| `accentText` | `#64B5FF` | **FIXED Accent Text / Links / Alert Actions** (`6.85:1` on `surface2`, `8.29:1` on `surface1`, `10.3:1` on `bg`) |
| `accentRing` | `#0A84FF` | Focus outlines, progress rings, running status ring, switch/selection strokes |
| `accentTint` | `rgba(10,132,255,0.20)` | Tinted action pills (paired with `accentText` `#64B5FF`) |
| `needsYou` / `needsYouText` | `#FF9F0A` / `#FFB340` | Needs-you ring/badge (`#000` ink inside solid `#FF9F0A` = `10.1:1`) and amber text |
| `finished` | `#30D158` | Finished glyph, active switch track, diff additions (`16%` tint) |
| `failed` / `failedText` | `#FF453A` / `#FF6961` | Failed badge/border; always use `failedText` `#FF6961` for destructive labels on `surface2`/`surface3` (`5.4:1`) |
| `interrupted` / `interruptedText` | `#8E8E93` / `#AEAEB2` | Interrupted badge and text |
| `agentChange` / `agentChangeText` | `#5E5CE6` / `#A7A6FF` | Agent-authored editor margin bar and branch indicator |
| `trafficLights` | `#FF5F57`, `#FEBC2E`, `#28C840` | Close, Minimise, Full Screen/Restore (`#4A4A4E` when unfocused) |

### 2.2 Typography (`Inter` + `JetBrains Mono`)
- Tracking `-0.01em` default, `-0.02em` large titles, `font-variant-numeric: tabular-nums` on timers, RAM/CPU readouts, and counts.
- `largeTitle`: `28–32sp` Bold · `sheetTitle`: `21–24sp` Bold · `windowTitle`: `13.5–14sp` SemiBold · `rowTitle`: `15sp` SemiBold · `body`: `14–15sp` Regular · `secondary`: `12.5–13sp` · `section`: `12sp` SemiBold uppercase (`0.04em` tracking) · `code`: `12.5–13.5sp` (`20–21dp` line height) · `terminal`: `11.5sp` (`1.55` line height).

### 2.3 Shape, Spacing & Touch Ergonomics
- **App Squircle**: `22.5%` corner radius (`54dp → 12.2dp` on Honor Play, `60dp → 13.5dp` on Magic7 Pro, `64dp → 14.4dp` on Monitor) + subtle top inner gloss border (`0.5dp` `rgba(255,255,255,0.18)`).
- **Window Corners**: `0dp` when `max` on phone (maximizing scarce pixels), `14dp` when `floating` or `split` on wide/desk, `12dp` on phone `split`/`floating`.
- **Touch Target Floor**: Every interactive button (`TrafficLight`, `WindowLayout`, `EdgeCard`, `KeyBar` keys, `QuickToggles`) guarantees a minimum **`44 × 44 dp`** hit box even when the visible glyph is compact (`14dp` traffic light or `34dp` key cap).

### 2.4 Motion Specs (Respecting Reduced Motion)
- **Open / Restore window**: `210ms` `FastOutSlowIn` scale `0.94 → 1.0` + fade `0 → 1` originating toward Edge Taskbar edge.
- **Minimise to Edge Taskbar**: `175ms` `FastOutLinearIn` scale `1.0 → 0.90` + translate toward Edge Card position + fade.
- **Snap / Mode Change (`float ↔ max ↔ split`)**: Only `graphicsLayer` transforms interpolate (`220ms`) — **never resize guest VNC/WebView framebuffers mid-animation** (resize once after settle!).
- **Edge Taskbar Expand**: `185ms` spring-like `LinearOutSlowIn` slide from active edge.
- **Reduced Motion (`ValueAnimator.areAnimatorsEnabled() == false`)**: Cross-fade `120ms` or `snap()`, rotating status ring pauses.

---

## 3. Adaptive Geometry Across the 3 Target Displays

| Property | Honor Play (`360 × 780 dp`, API 28) | Magic7 Pro Portrait (`430 × 941 dp`, API 37) | Magic7 Landscape (`941 × 430 dp`) | External Monitor (`1280 × 720 dp` @ `100–175%`) |
|---|---|---|---|---|
| **Visual Material** | Solid `#222226` / `#2C2C2E` (no blur) | Hardware `24dp` `BlurEffect` glass | Hardware `24dp` `BlurEffect` glass | Hardware `24dp` `BlurEffect` glass |
| **Desktop Grid** | `4 cols` (`52dp` icons), compact header (`44dp`) | `4 cols` (`60dp` icons) + optional compact widget strip | `6 cols` (`56dp` icons) + side widget strip | `30dp` top menu bar + left widget rail + free desktop canvas |
| **Default Window Mode** | `max` (full screen) | `max` (full screen) | `float` or `split` side-by-side | `float` (`620×480dp` default) + multi-pane snap (`2/3/4` panes) |
| **Split Orientation** | Stacked Top / Bottom (`min 184dp` pane) | Stacked Top / Bottom (`min 184dp` pane) | Side-by-Side (`min 260dp` pane) | Side-by-Side / Grid (`2–4` panes, `min 260dp`) |
| **Edge Taskbar** | Auto-hidden `8×60dp` edge card (`28dp` hit zone), opens on tap/swipe-in | Auto-hidden `8×64dp` edge card, opens to frosted drawer | Auto-hidden edge card (or left dock if pinned) | **Pinned Dock** on chosen edge (with `Auto-hide` toggle) |
| **Keyboard-Up Split** | Focused pane fills available height; partner collapses to `42dp` summary strip | Focused pane fills; partner collapses to `42dp` strip | Side-by-side kept if pane height `>= 180dp`, else top `42dp` strip | Side-by-side unaffected (hardware KB) or `IME` strip |

---

## 4. Current-State Audit & Feature Migration Map

Mapping every existing capability in `app/src/main/java/com/legion/orion/rebuild/` into the redesigned workstation:

| Existing Feature & File | Current Live Status & Gaps | Target Redesign Placement & Upgrade |
|---|---|---|
| **Desktop & Icons** (`ui/shell/Desktop.kt`) | Live apps + 16 identical Workbench globes crowding desktop; recovery banner can show 17 stale items; no Search/Assistant bar on desktop. | Core apps + `Editor`, `Git`, `Build & Run`, `Orion Agent` + agent-built apps (`Atlas Foundry`, `Blender`) on desktop; 16 Workbench tools inside `Workbench · 16` desktop folder; compact 1-line recovery card with `Review`, `Restart safe`, `Dismiss all`; top `Orion (C:)` + `Ask Orion` + `Search` + `Activity` strip. |
| **Edge Taskbar & Control Center** (`Desktop.kt`) | Movable card works; Control Center in separate sheet; linear icon list breaks down at 33 windows; `OrionGlass` unused. | Wire `OrionGlass` on API 31+; inline **Quick Toggles** inside taskbar; **Smart Hybrid list** (Attention + Split Combos + Recent + Grouped App Stacks + `All 33` Switcher trigger); pinned Dock mode on monitors. |
| **Window Chrome & Splits** (`Desktop.kt`, `DesktopGeometry.kt`) | `LocalProjectFrame` hides `ToolTitle`; `Ready` wraps in narrow chat header; traffic lights `30dp` (< 44dp touch floor); split pairing works. | Remove `LocalProjectFrame` suppression; unified `40dp` window bar (`44dp` touch targets for traffic lights, non-wrapping status pill, explicit `Open beside` button, `↩ Return` pill when active). |
| **Window Switcher / Overview** (`ShellOverview.kt`) | **Dead code**; `requestOverview()` is a no-op; `ShellOverview` already supports log-text search and 2-col project cards! | **Revive & wire** `ShellOverview` as the **`All 33 Windows`** Switcher reachable from Edge Taskbar, `KeyBar`, `WorkNotifications`, and `Alt+Tab` / `Ctrl+Shift+W`. Add `By project` / `By app` / `Recent` grouping and Browser tab rows. |
| **AI Apps & Chat** (`ChatWindow.kt`, `AgentChat.kt`, `CodexAppChat.kt`, `ClaudeCliChat.kt`) | Launches Folder Picker (`ShellWorkspace.kt`); Chat/Terminal switch leaks background client; **new messages push unanswered approval cards off-screen**; `CodeKeyboard` disables autocorrect; `KeyBar(Agent)` unused; `chats` lost on process death. | **Pin unanswered `PermissionItem` above composer**; restore standard text keyboard + wire `KeyBar(Agent)` (`@`, `/`, `Attach`); add model/effort selector in header; clean view-switch lifecycle; persist conversation history preview on restart. |
| **Agent Tools & Custom Models** (`ToolWindows.kt`, `AgentSignIn.kt`, `OfficialAgentApps.kt`) | `AgentsWindow` setup/sign-in sheets work; `Orion Agent` custom API screen is stubbed (`No model is connected`). | Elevate **`Agent Accounts & Orion Agent`** into Settings + App Store (`Agents` tab) + unconfigured window setup; implement full custom-endpoint/Keystore/per-role model config UI. |
| **Files & Orion Drive** (`ToolWindows.kt:FilesWindow`, `WorkspaceViewModel.kt`) | `~/Projects`, `~/Documents`, `~/Downloads` exist; breadcrumbs & SAF import work; **conflated with Editor**; lacks copy/move/compress/extract/Trash/preview/Android export (`AgentGuide.kt:122` promises export!). | True Ubuntu-grade **Files** with places sidebar (`Orion (C:)`, `Projects`, `Documents`, `Downloads`, `Recent`, `★ Starred`, `Trash`, `Phone Storage`), Grid/List, multi-select (`Copy`, `Move`, `Compress`, `Extract`, `Share/Export`, `Trash`), image/PDF/MD preview, and `"Open folder in Terminal / Editor / Agent"`. |
| **Editor** (`ToolWindows.kt:EditorWindow`) | Works inside `FilesWindow`; single file only; lacks Redo, Find/Replace, diff gutter, agent handoff. | **Independent `Editor` app** with multi-file tabs, `agentChange` (`#5E5CE6`) & `finished` (`#30D158`) margin bars, `Find & Replace`, `Redo`, `Wrap` toggle, `"Ask <Agent>"` selection pill, and `"Open diff"` action. |
| **Terminal** (`ToolWindows.kt:TerminalWindow`, `OrionKeyBar.kt`) | Real Termux PTY + sticky `Ctrl`/`Alt`; `Enter` can scroll off; `"+"` spawns new window instead of tab; `requestOverview()` broken. | In-window **tabs** (`+ Linux`, `+ Android`) + multi-window; **Command-Block view** with auto fallback to raw grid; **Enter always pinned** in `KeyBar`; history suggestion chips wired; fixed window-switcher button. |
| **Git** (`ToolWindows.kt:GitWindow`) | Status, stage/unstage, commit, pull/push work; **`gitDiff` is fetched and never shown**; History/Branches read-only. | Wire `gitDiff` into **stacked hunk Diff Review** (`Keep`, `Revert hunk`, `Edit`, `Note -> Hand back to Agent`); interactive branch switch/create & conflict resolver; explicit `"Init Git"` empty state. |
| **Build & Run + Device Test** (`ToolWindows.kt:BuildWindow`) | Managed build slot, APK build/install/launch/export work; recent build rows unclickable; no Android split-screen test console. | Clickable recent build logs + highlighted error **`Open log beside <Agent>`**; **Remote x86 PC** target section; dedicated **`Device Test`** session card (filtered `logcat`, `Reinstall`, `Restart`, `Screenshot → Agent`) during Android split-screen testing. |
| **Browser & Previews** (`PreviewWindow.kt`) | WebView cache + scroll restore work; progress bar missing for non-official URLs; no tab groups or console strip. | Grouped tabs drawer (`10+` tabs by project); progress bar for all sites; Forward + Copy/Share URL + DevTools Console strip for local dev previews; honest HTTPS/localhost rule prompt. |
| **Linux Apps & VMs** (`DesktopViewer.kt`, `Workspace.kt:VmPanel`) | RFB/VNC + TigerVNC graphical apps (`Blender`, `Atlas Foundry`) work; bottom pill bar overlaps Edge Card; custom Debian disk rejected silently by SHA check. | Clean compact viewer controls with auto-hide/dock toggle + clipboard sync + pinch zoom; honest disk-image compatibility message in VM setup. |
| **Activity & Notifications** (`ShellActivity.kt`, `WorkNotifications.kt`) | Live `ActivitySheet` & notifications; `Overview` notification intent broken; no `"Dismiss all"` for interrupted sessions. | Fix `OVERVIEW` intent -> Switcher; inline `Allow once` / `Deny` / `Reply…` / **`Open log beside <Agent>`**; persistent `↩ Return` point; `"Dismiss all"` in Recovery. |
| **App Store, Assistant, Settings** | Store has 2 placeholder rows; Assistant not yet wired (`R8`); Settings only shows Battery/Linux status. | Full tabbed **App Store** (`Discover`, `Agents`, `Linux`, `Updates`); **Orion Assistant** drawer/window (`orion-os` tool preview + Undo + confirmation); full **Settings** (`Displays & Desk`, `Assistant`, `Agents & Accounts`, `Appearance & Desktop`, `Drive & Storage`, `Battery & Background`, `Linux`, `About`). |

---

## 5. Full Screen Map & All Required States

Every screen in the workstation defines 5 states (**Normal**, **Loading**, **Empty**, **Error**, **Unavailable**) so no device edge-case or capability limit is hidden:

1. **Desktop & Icons** (`Normal`: Core apps + `Workbench · 16` folder + agent-built apps + optional widgets + compact recovery pill · `Loading`: Preparing Ubuntu runtime bar · `Empty`: Minimal fresh install state before first project · `Error`: Linux prepare failed with `Retry` & diagnostic log · `Unavailable`: Blur disabled on API 28 -> solid dark fallback).
2. **Edge Taskbar** (`Closed`: `8×64dp` edge card + attention badge · `Open`: Search, Ask Orion, Show Desktop, Attention banner, Saved Splits, Running/Grouped Windows, Pinned Apps, Inline Toggles · `Moving`: Live drag preview snapping to nearest edge · `Pinned Dock`: Persistent monitor bar · `Empty`: No windows open -> shows Pinned Apps + Quick Toggles).
3. **Spotlight Search** (`Normal`: Apps, Open Windows, Drive Folders, Files, Actions, `"Ask Orion: <query>"` · `Loading`: Indexing drive content · `Empty`: Recent searches & quick actions · `Error`: Drive read permission error · `Unavailable`: File content grep unavailable while Ubuntu is preparing).
4. **Window Chrome, Floating & Split** (`Normal`: Traffic lights, icon, title, non-wrapping job state, `Layout` menu, `···` menu, visible resize corner · `Split`: Paired panes + `16dp` draggable divider `30/50/70%` snap · `Keyboard Up`: Focused pane expands, partner collapses to `42dp` strip).
5. **Window Switcher (`All 33`)** (`Normal`: Project/App/Recent groups, filter chips, live log/title/URL search · `Loading`: Debounced log search spinner · `Empty`: `"All windows closed — Open an app"` · `Error`: Stale job warning · `Unavailable`: Background process terminated -> switches to Interrupted badge).
6. **AI App Folder Picker** (`Normal`: Create `~/Projects/<name>`, Recent folders, Drive tree, Earlier projects · `Loading`: Scanning drive folders · `Empty`: First launch -> highlights `"Create your first project"` · `Error`: Invalid folder name / write denied · `Unavailable`: Ubuntu drive preparing).
7. **Agent Chat & Terminal** (`Normal`: Streaming plan/tools/diffs, **pinned approval dock**, `Chat/Terminal` switch, `Official apps`, `KeyBar(Agent)` · `Loading`: `"Starting <Agent>…"` · `Empty`: `"What should <Agent> work on?"` + device summary · `Error`: CLI exit/disconnect + Retry/CLI fallback · `Unavailable`: CLI not installed / not signed in -> guided setup card).
8. **Agent Accounts & Orion Agent (Custom API)** (`Normal`: Per-provider version, auto-update, sign-in state; Keystore API keys & role models · `Loading`: Checking CLI versions/sign-in · `Empty`: No custom providers configured · `Error`: Auth code timeout/rejected · `Unavailable`: Sign-in status unreadable for opaque credentials -> `"Open terminal to verify"`).
9. **System Assistant ("Ask Orion")** (`Normal`: Model chip, cross-OS action cards with `Undo`, preview/confirmation cards, `"Build me an app"` · `Loading`: Executing OS step · `Empty`: Prompt suggestions (`Organize screenshots`, `Split Claude & Build`, `Make a focus timer`) · `Error`: Action failed + rollback · `Unavailable`: No signed-in model -> link to Accounts).
10. **Files (`Orion C:`)** (`Normal`: Places rail, breadcrumbs, Grid/List, multi-select, `"Open folder in…"`, Trash · `Loading`: Scanning large directory · `Empty`: `"Folder is empty"` + Create/Import CTAs · `Error`: Unreadable/binary file notice · `Unavailable`: Phone `/sdcard` direct Linux access blocked by Android -> `"Import via Android picker"`).
11. **New Project** (`Normal`: Name -> `~/Projects/<name>`, Empty / Starter / Clone HTTPS / Describe with AI · `Loading`: Cloning/extracting · `Empty`: Blank validation prompt · `Error`: HTTPS clone failed / invalid URL · `Unavailable`: SSH URL requires Terminal `git clone`).
12. **Editor** (`Normal`: Multi-file tabs, line numbers, agent/user gutter bars, Find/Replace, `Ask <Agent>`, `KeyBar(Editor)` · `Loading`: Reading large file · `Empty`: `"Open a file from Files or create one"` · `Error`: External file conflict / save error · `Unavailable`: Binary / `> 1 MB` file -> `"Open hex/external"`).
13. **Terminal** (`Normal`: Tabs, command-block cards, raw PTY fallback, pinned `Enter` + `KeyBar` · `Loading`: Starting PRoot bash · `Empty`: Fresh prompt `~ $` · `Error`: Failed command block with `Send to Agent` · `Unavailable`: PRoot unsupported on non-ARM64 emulator).
14. **Git & Diffs** (`Normal`: Changes, stacked Diff Review + inline notes, History, Branches, Conflict resolver · `Loading`: `git status/diff` snapshot · `Empty`: Clean working tree · `Error`: Merge conflict / HTTPS auth failure · `Unavailable`: Non-Git folder -> `"Initialize Git"`).
15. **Build & Run + Device Test** (`Normal`: Linux ARM64, Android APK, Remote x86 PC targets, live output, `Open log beside <Agent>`, `Device Test` logcat split · `Loading`: Active build with worker/RAM budget · `Empty`: No Build/Run commands set · `Error`: Build failure with highlighted line + `Send to Agent` · `Unavailable`: Unknown-sources install blocked -> link to Android Install permission; Remote PC offline).
16. **Browser & Previews** (`Normal`: Grouped tabs (`10+`), bottom/top address bar, progress bar, local console strip · `Loading`: Progress bar · `Empty`: Quick localhost ports (`:8081`, `:5173`, `:3000`) & docs bookmarks · `Error`: `localhost` connection refused / WebView renderer crashed -> `Reload` · `Unavailable`: Cleartext non-local HTTP blocked -> `"Open in Android browser"`).
17. **Linux Apps & VMs** (`Normal`: Graphical VNC viewport, dynamic resize, floating touch/orbit/KB bar, QEMU Debian/Ubuntu · `Loading`: Starting TigerVNC / booting QEMU · `Empty`: No graphical apps installed -> Store link · `Error`: X11 socket lost / VNC disconnect · `Unavailable`: Software OpenGL (`llvmpipe`) notice; custom disk size mismatch).
18. **App Store** (`Normal`: `Discover`, `AI Agents`, `Linux & Tools`, `Updates (N)`, auto-update waits for active sessions · `Loading`: Fetching apt/npm index · `Empty`: All up to date · `Error`: Network/package rollback notice · `Unavailable`: Update deferred while session runs).
19. **Widgets** (`Normal`: Secondary Desktop / Desk rail widgets: `Agents`, `Builds`, `Servers`, `System`, `Limits`, `To-do` · `Loading`: Initial metric sample · `Empty`: Actionable `"Start a server or agent"` · `Error`: Telemetry read error · `Unavailable`: CPU thermal API unavailable below Android 10 / API 29).
20. **Activity & Notifications** (`Normal`: `Attention`, `Running`, `Finished`, inline `Allow once`/`Deny`/`Reply`, **`Open log beside <Agent>`**, `↩ Return` footer · `Loading`: Streaming summary · `Empty`: `"Nothing needs you right now"` · `Error`: Failed job card · `Unavailable`: Android notification permission denied -> `"Enable in Android Settings"`).
21. **Recovery** (`Normal`: Compact banner on Desktop -> expandable sheet with `Resume/Restart` safe jobs, `Re-run` confirm for builds, `Dismiss all` · `Empty`: Hidden when 0 interrupted · `Error`: Failed restart notice · `Unavailable`: Unrestorable custom terminal commands prompt manual restart).
22. **Control Center & Settings** (`Normal`: Quick toggles, Display & Desk (`Mirror / Desk / 2nd Screen`, `100–175%` scale, Phone Trackpad), Assistant, Agents, Storage, Battery & Background, About · `Loading`: Reading Android phantom-process & battery status · `Unavailable`: Wi-Fi/BT direct toggle restricted on Android 10+ -> opens system Settings panel; Separate 2nd screen disabled when Android mirrors; Phantom-process monitor N/A on Android 9).

---

## 6. Ratified Architectural Decisions (Owner-Approved)

1. **Edge Taskbar Card vs. Android Edge Back Gesture**: **Decided — Tap-first + inward swipe with `4dp` visual inset + `systemGestureExclusionRects` (`<= 200dp`)** on Left/Right edges so swiping in opens Orion's taskbar cleanly instead of triggering Android Back.
2. **Workbench 16 CLI Launchers on Desktop**: **Decided — Grouped inside `Workbench · N` Desktop folder** with per-tool `"Pin to Desktop"` support, keeping Core Apps + Agent-Built Apps (`Atlas Foundry`) + GUI Linux apps (`Blender`) clean on the root Desktop grid.
3. **Taskbar Behavior at 33+ Windows**: **Decided — Smart Hybrid Taskbar** (Pinned Attention + Persistent Split Combos + Active/Recent 3 + Grouped App Stacks `Claude Code (10)` + 1-tap `All Windows` opening the searchable `ShellOverview` Switcher).
4. **Decoupling Editor from Files**: **Decided — Independent multi-tab `Editor` app** on the Desktop (tapping code in `Files` opens/focuses `Editor`, plus `"Open beside Files"` split support).
5. **External Display Mirroring Fallback**: **Decided — Automatic wide layout PLUS explicit `Desk Layout` manual override toggle** (`Auto` / `Mirror` / `Desk 100%–175%` + monitor/2nd-screen controls) usable even over stock Android screen mirroring.
6. **Return Point (`↩ Preview · Tally`) Prominence**: **Decided — Dual placement** in both the active triage window/split titlebar (instant 1-tap return) AND inside Edge Taskbar / Activity / `KeyBar`.
