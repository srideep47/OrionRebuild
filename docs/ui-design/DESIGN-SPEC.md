# Orion shell design spec

This spec turns the Orion design canvas into rules an engineer can implement. The screen files in `screens/` are the exact source for layout, sizes, colours and copy. The PNGs in `png/` show how each file renders. This document explains the system behind them and the behaviour the static files cannot show.

When this spec and a screen file disagree on a measurement or colour, the screen file wins. When they disagree on behaviour, this spec wins.

## 1. How to read the screen files

Each `screens/<Name>.dc.html` is one self-contained screen.

- **Units.** CSS `px` in the files equals Android `dp`. Font sizes in `px` equal `sp`. The phone frame is 412 × 915 dp with a 32 dp top inset for the Android status bar and about 22 dp at the bottom for the gesture bar. Landscape frames are 915 × 412. Desk frames are 1440 × 900.
- **Reference size, not a fixed size.** The Honor Magic7 Pro is wider than 412 dp in practice. Lay everything out fluidly (weights, `fillMaxWidth`, flexible spacers). Never hard-code the 412 or 915 values.
- **Styles.** Inline `style="…"` holds each element's exact values. The `<helmet><style>` block at the top defines shared classes such as `.tile`, `.glass`, `.pbtn` and `.sec`. Read both.
- **Templates.** `{{ name }}`, `<sc-for>` and `<sc-if>` are template syntax. The `<script data-dc-script>` block at the bottom holds the mock data and the small interactions, such as filter chips. Treat that data as example content only.
- **Links.** `<a href="Other.dc.html">` shows navigation between screens. It is the intended flow, not a web link.
- **Viewing.** Open any file in a browser. The `support.js` file next to the screens renders it offline. Fonts load from Google Fonts.

## 2. Screen index

| # | File | What it shows |
|---|---|---|
| 0 | `Home.dc.html` | Phone Home: Needs you, Continue, Running, Projects, Pinned, search, dock |
| 0b | `HomeDesk.dc.html` | Home on a desk monitor |
| 1 | `Main.dc.html` | A window in use (Preview of Tally) with the bottom shelf |
| 2 | `Attention.dc.html` | Attention sheet opened from the shelf capsule |
| 3 | `Split.dc.html` | Two windows split top and bottom, return chip in the shelf |
| 4 | `Keyboard.dc.html` | Agent reply with the on-screen keyboard up |
| 5 | `Overview.dc.html` | Every window, grouped by project, with filters and search |
| 6 | `WindowMenu.dc.html` | Long-press menu: close window vs stop job |
| 7 | `Launcher.dc.html` | Open something new |
| 8 | `Recovery.dc.html` | Restore after Android stopped Orion |
| 9 | `Landscape.dc.html` | Landscape with Bluetooth keyboard and mouse, three panes, left rail |
| 10 | `Desk.dc.html` | Desk layout on a monitor |
| 11 | `Terminal.dc.html` | Terminal with command blocks |
| 12 | `TerminalKeys.dc.html` | Terminal with the keyboard up and the key bar |
| 13 | `Editor.dc.html` | Code editor, reading and selecting |
| 14 | `EditorKeys.dc.html` | Code editor while typing |
| 15 | `DiffReview.dc.html` | Review an agent's diff and hand it back |
| 16 | `Files.dc.html` | File browser |
| 17 | `FileActions.dc.html` | Multi-select and the send-to-agent sheet |
| 18 | `GitChanges.dc.html` | Git changes, commit, agent branches |
| 19 | `GitHistory.dc.html` | Git history graph |
| 20 | `GitConflict.dc.html` | Merge conflict resolver |
| 21 | `Agents.dc.html` | All agent sessions |
| 22 | `AgentChat.dc.html` | Inside an agent session |
| 23 | `AgentSignIn.dc.html` | Codex sign-in with a ChatGPT account |
| 24 | `AgentAccounts.dc.html` | Agent tools, versions, sign-ins, updates |
| 25 | `OrionAgent.dc.html` | Orion's own agent with API models |
| 26 | `Browser.dc.html` | Internal browser |
| 27 | `BrowserTabs.dc.html` | Browser tabs by project |
| 28 | `DeviceTest.dc.html` | Testing an installed APK in Android split screen |
| 29 | `BuildRun.dc.html` | Build & Run targets |
| 30 | `PhoneNotifs.dc.html` | Orion's Android notifications |
| 31 | `LinuxDesktop.dc.html` | Ubuntu desktop VM window |
| 32 | `RemotePC.dc.html` | x86 test PC over SSH |
| 33 | `InstallTool.dc.html` | Install a tool |
| 34 | `Projects.dc.html` | Projects |
| 35 | `NewProject.dc.html` | New project |
| 36 | `Settings.dc.html` | Settings |
| 37 | `DeskSettings.dc.html` | Display and desk setup |

## 3. Design tokens

### Colours (dark theme, the only theme for now)

| Token | Value | Use |
|---|---|---|
| `bg` | `#000000` | App background |
| `surface1` | `#1C1C1E` | Cards, panes, sheets |
| `surface2` | `#2C2C2E` | Rows inside cards, inputs, chips |
| `surface3` | `#3A3A3C` | Buttons, keys, tiles |
| `surface4` | `#48484A` | Sheet grabber |
| `segmentSelected` | `#636366` | Selected segment in a segmented control on `surface2` |
| `glass` | `rgba(44,44,46,0.86)` with a 24 dp background blur | Shelf, dock, rail |
| `separator` | `rgba(84,84,88,0.6)`, 0.5 dp | Row dividers |
| `label` | `#FFFFFF` | Primary text |
| `secondaryLabel` | `rgba(235,235,245,0.62)` | Secondary text. Do not go lower than 0.62 alpha |
| `accent` | `#0A84FF` | Primary buttons, links, selection, focus |
| `accentText` | `#64B5FF` | Accent text on tinted accent backgrounds |
| `accentTint` | `rgba(10,132,255,0.2)` | Tinted accent chips |
| `running` | `#0A84FF` | Job state |
| `needsYou` | `#FF9F0A`, text `#FFB340` | Job state |
| `finished` | `#30D158` | Job state |
| `failed` | `#FF453A`, text `#FF6961` | Job state |
| `interrupted` | `#8E8E93` | Job state |
| `agentChange` | `#5E5CE6`, text `#A7A6FF` | Lines and files changed by an agent |
| `deskBg` | `#0B0B0C` | Desk and Home backgrounds |

**Project colours** are user-chosen from a set: `#64D2FF`, `#BF5AF2`, `#FFD60A`, `#30D158`, `#FF9F0A`, `#FF6482`, `#5E5CE6`. Text on a project tile is `#000000`.

**Syntax colours** in code: keyword `#FF7AB2`, string `#FC6A5D`, function `#67B7A4`, type `#5DD8FF`, decorator `#D0BF69`, comment `#7F8C98`. Diff added line background `rgba(48,209,88,0.16)`, removed `rgba(255,69,58,0.16)`.

Content that the user is testing, such as the Tally app preview, keeps its own light colours (`#F2F2F7` background). That keeps Orion's interface clearly separate from the app under test.

### Type

- UI font: **Inter** (400, 500, 600, 700). Bundle it in `res/font` under its OFL licence.
- Code font: **JetBrains Mono** (400, 500). Bundle it the same way.
- Letter spacing `-0.01em` everywhere, and `-0.02em` on large titles.

| Style | Size / weight |
|---|---|
| Large title | 28–32 sp / 700 |
| Sheet title | 20–24 sp / 700 |
| Window and row title | 15–16 sp / 600 |
| Body | 14–15 sp / 400 |
| Secondary | 12–13 sp / 400–500, `secondaryLabel` |
| Section header | 13 sp / 600, uppercase, `0.03em` tracking, `secondaryLabel` |
| Code | 12–12.5 sp, line height 20–21 dp |
| Terminal output | 11.5 sp, line height 1.55 |

### Shape

| Element | Corner radius |
|---|---|
| Window or pane inside the phone frame | 20–22 dp |
| Sheets (top corners) | 28 dp |
| Cards and widgets | 16–22 dp |
| Shelf pill, capsule and buttons | 16 dp |
| Pill buttons | height ÷ 2 |
| Project tile (24 dp) | 7 dp |
| Mini project tile (16 dp) | 4 dp |
| Home project icon (62 dp) | 17 dp |
| Dock icon (54 dp) | 15 dp |

### Spacing and touch

- Screen side gutter: 6 dp around windows and 10–12 dp around cards.
- Gap between stacked cards: 8–12 dp.
- Minimum touch target: 44 × 44 dp. Shelf controls are 44–48 dp tall.

## 4. Icons

Icons are outline glyphs in the Apple style: 1.8 dp stroke, round caps and joins. Each screen file has the exact SVG path data inline. Convert those paths to Compose `ImageVector`s in one `OrionIcons` object.

Use no brand logos for agent tools. Show a two-letter monogram on a `surface3` tile: CC for Claude Code, CX for Codex, AG for Antigravity and GB for Grok Build. Orion Agent is an "O" on an `accent` tile.

### Status glyphs (required, never colour alone)

Each job state has a different shape as well as a colour:

| State | Glyph |
|---|---|
| Running | Blue ring with a gap: circle r = 6, dash 26/12, 2 dp stroke. Animate a slow rotation, and switch the animation off when the system asks for reduced motion |
| Needs you | Orange filled circle with a black "!" |
| Finished | Green filled circle with a black check |
| Failed | Red filled circle with a black ✕ |
| Interrupted | Grey filled circle with a black ‖ |

The exact paths are in `Overview.dc.html`.

## 5. Core model

### Window and job

A **Window** is a view. A **Job** is work that runs: an agent session, a build, a dev server, a terminal process or a VM. They have separate lifetimes.

- A window can show one job (Build #14), several jobs (a terminal with tabs), or none (Files).
- **Close window** removes the view. The job keeps running. A closed window whose job is still running stays listed in Overview under "Background" until the job ends.
- **Stop job** ends the process. It is always a separate, red action and asks for confirmation if work would be lost.
- **Job states:** Running, Needs you, Finished, Failed, Interrupted. Idle is a sub-state of Finished for agent sessions with no task.
- **Interrupted** means Android or a crash ended the process. Its saved data, such as the conversation and log, is kept and offers Resume, Re-run or Restart.

### Project

Every window belongs to exactly one project, or to "No project". A project has a name, colour, letter and root folder.

### Attention

The attention list is every job in Needs you or Failed, newest first, plus Finished jobs the user has not looked at yet. The shelf capsule shows the Needs you count with the orange glyph and the Failed count with the red glyph. A zero count is hidden.

Approvals, such as letting a command run, can be answered from the attention sheet, from Home and from Android notifications, without opening the window.

### Return point

When the user jumps from window A to deal with something (from the attention sheet, a notification or a link), Orion saves a **return point** for A: its window and scroll position. While a return point exists, the shelf shows a **↩ <A's short name>** chip that restores A exactly. The keyboard bar shows the same chip when the keyboard is up. A new jump replaces the return point. Returning clears it.

### Agent branches

By default each agent session works on its own Git branch and worktree (`claude/<task>`, `codex/<task>`). The user's own edits happen on the project's checked-out branch. Git screens show agent branches as items to merge. A setting can turn this off for each project.

## 6. Shell components

### Bottom shelf (portrait phone, keyboard hidden)

Order from left to right, 6 dp gaps, 8 dp side padding:

1. **Overview button.** 44 dp square, glass, grid icon. Tap opens Overview.
2. **Return chip.** Shown only when a return point exists. Glass, accent text, ↩ icon and the window's short name.
3. **Window pill.** Fills the remaining width, 48 dp tall, glass, 16 dp radius. It holds the project tile, the window title (15 sp/600), a secondary line (12 sp) naming the project and the neighbouring windows, and the state glyph. **Swipe left or right on the pill** to go to the previous or next window in recent order. Tap opens Overview.
4. **+ button.** 44 dp. Opens the launcher. Hidden while a return chip is shown, so the pill keeps its width.
5. **Attention capsule.** 48 dp tall, glass. Tap opens the attention sheet.

**Swipe up** from the shelf goes to Home. Orion uses no edge swipes, because Android's Back and Home gestures use the screen edges. The shelf sits above the Android gesture area.

### Landscape rail

In landscape the shelf becomes a 48 dp-wide vertical glass rail on the left (`Landscape.dc.html`). From top to bottom: Overview, a divider, project tiles (the current one highlighted, with an orange dot when it needs you), a spacer, the attention count, and +.

### Window chrome

A window on the phone is a rounded `surface1` pane with 6 dp side margins. An optional 40–44 dp toolbar belongs to the window's own content, such as the URL field in Preview. Orion adds no title bar on the phone; the title lives in the shelf. In split, landscape and desk layouts each pane gets a 30–40 dp header with its icon, title, state glyph and an options menu. Desk panes also show a shortcut hint such as `Ctrl 2`.

### Split view (portrait)

Two panes stacked vertically with an 18 dp drag handle (44 × 5 dp, `#636366`). Drag to resize; the handle snaps at 30, 50 and 70 percent. At most two panes in portrait. Open a split from the window menu ("Open beside current"), from the launcher ("Beside Preview"), or from an action such as "Open log beside Claude 4".

### Keyboard up

When the on-screen keyboard (IME) is visible:

- The shelf hides.
- In a split, the pane that has focus takes the space. The other pane shrinks to a one-line, 40 dp strip with its glyph, title, a one-line summary and "Expand" (`Keyboard.dc.html`).
- A **keyboard bar** sits on top of the keyboard. From left to right: the return chip (if any), a window chip (opens a compact switcher), the current tool's keys, and Hide keyboard. The tool keys are:
  - **Agent chat:** `@` file, `/` command, attach.
  - **Terminal:** a suggestion row from history, then `Esc Tab Ctrl Alt ↑ ↓ ← → | ~`. Ctrl and Alt stay on until the next key.
  - **Editor:** `Tab`, undo, `( ) : = "`, `← →`.
- Use `WindowInsets.ime` with `adjustResize`, which is already set in the manifest.

### Sheets

Bottom sheets have a `surface1` background, 28 dp top corners, a 36 × 5 dp grabber, and a 45 % black scrim behind. Drag down or tap the scrim to dismiss.

### Segmented control

A `surface2` track (or `surface1` on a `surface1` page) with 2 dp padding, 10 dp radius, 30–32 dp tall segments, and the selected segment filled with `#636366` or `surface3`.

### Context menu

`rgba(44,44,46,0.96)`, 16 dp radius, 46 dp rows, with an 8 dp group gap between groups. Destructive rows use `failed` text (`WindowMenu.dc.html`). With a mouse, right-click opens the compact desktop menu (`Landscape.dc.html`).

## 7. Screens: behaviour notes

- **Home (0, 0b).** Shown at cold start and on swipe-up from the shelf. It shows:
  - the top three items from the attention list, with inline Allow / Open / Reply;
  - Continue (the last window, with a thumbnail);
  - the number of running jobs;
  - project icons with a needs-you badge;
  - windows the user pinned;
  - search;
  - a dock of six: Claude Code, Codex, Terminal, Browser, Files, and Overview with the window count.

  If Orion was interrupted, a Recovery card goes above Needs you. The desk version adds Recent windows and a centred dock with running dots.
- **Attention sheet (2).** Segments: Attention, Running, Finished. The footer shows the saved return point.
- **Overview (5).** Grouped by project. Within a group, cards sort Needs you and Failed first, then Interrupted, Running, Finished and Idle. Cards that need you or failed get a 1.5 dp outline in their state colour. Filter chips: All, Needs you, Running, then one chip for each window type with counts. Search covers window titles, file names and log text. Long-press a card for the window menu (6).
- **Launcher (7).** It has:
  - a project picker;
  - agent tiles with a sign-in dot (green when signed in, blue when an update is ready);
  - tool tiles;
  - a placement choice: Full screen, Beside current, or In background;
  - recent files;
  - a search field that accepts a file, a command, a URL or `pip install …`.
- **Recovery (8).** Lists interrupted jobs with one action each. "Resume all" resumes agent sessions and restarts servers. It never re-runs builds without asking.
- **Terminal (11, 12).** Each command plus its output is a block card showing the folder, branch, exit status and duration. Long output is folded. A failed block gets a red outline and the actions "Send to <agent>", "Open file" and "Re-run". A running block shows "Open :port in Preview" and Stop. Full-screen terminal programs (vim, htop, less, Claude Code's own interface) switch the pane to a plain terminal grid.
- **Editor (13, 14).** Word wrap is on in portrait and off in landscape and desk. Lines changed by an agent get a 3 dp `agentChange` bar in the margin; lines changed by the user get a `finished` bar. Selection shows an iPhone-style menu: Copy, Ask <agent>, Explain, Find refs. Diagnostics and test failures pin to their line.
- **Diff review (15).** Changes are shown one above the other, never side by side on the phone. Each change has Keep, Revert hunk, Edit in file, and a note on a line. "Hand back to <agent> · N notes" sends the notes as one message.
- **Files (16, 17).** Badges show the last change author (agent or "you") and the Git status letter. Locations: the project, phone storage (through the Android document picker), and the Linux home. Delete moves files to Orion's trash for 30 days.
- **Git (18–20).** The checked-out branch shows the user's edits, and staging happens per file. The commit message is suggested from the diff. Agent branches show Merge, the running state, or Resolve when they conflict. The conflict resolver shows both sides stacked, with: Use main, Use <agent>, Use both, Edit by hand, and Ask <agent> to combine. Nothing is committed until the user taps Finish merge.
- **Agents (21–25).** Sessions are grouped by state, with a filter by tool. A session shows a native chat view by default, with a **Chat / Terminal** switch to the tool's real interface. Use structured output where the tool offers it and fall back to the terminal view where it doesn't. Sign-in is always run by the tool itself; Orion opens the browser and relays the callback and never handles passwords. Tool updates are separate for each tool, with an automatic-update switch, and wait for that tool's running sessions to finish.
- **Browser (26, 27).** The address bar is at the bottom and swipes between windows like the shelf pill. A console strip shows errors and requests. Tabs are grouped by project.
- **Device test (28).** An installed APK cannot be shown inside Orion. Orion launches it in Android split screen (or freeform where available) and shows a test-session window with Reinstall, Restart app, Screenshot → agent, and logcat filtered to that package.
- **Notifications (30).** One ongoing notification while jobs run (needed for the foreground service), plus separate notifications for Needs you (with Allow / Deny or a direct reply) and Failed. Finished jobs are grouped silently.
- **Linux desktop (31).** The VM display has floating controls: Touch direct or Trackpad, Keyboard, Scale, Clipboard.
- **Desk (10, 37).** Choices are Mirror phone, Desk layout, or Separate second screen. Separate second screen is shown only when Android reports a usable secondary display. Desk layout renders the wide layout at the chosen text scale (100–175 %), with a project sidebar, tiled panes and floating windows. The phone can act as a touchpad and keyboard, an attention list, or have its screen off.

## 8. Motion

Use short, calm transitions, 200–250 ms with standard easing:

- Sheets slide up.
- The shelf pill cross-fades its title on swipe.
- Split resize follows the finger.

There are no decorative animations. When reduced motion is on, use cross-fades only.

## 9. Accessibility

- Every icon-only button has a content description. The screen files list them as `aria-label`.
- Text contrast is at least 4.5:1. `secondaryLabel` at 0.62 alpha is the floor.
- States always use glyph shape as well as colour.
- Everything works with a hardware keyboard: arrow keys and Tab move focus, Enter activates, Esc closes sheets.
