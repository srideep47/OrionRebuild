# Orion desktop redesign brief for Antigravity

You are the product designer for **OrionRebuild**. Redesign the complete Orion interface and show how its screens
and interactions work together. The working copy is `C:/Work/legionStudio/OrionRebuild`. Start with design and an
interactive prototype. **The owner reviews the direction before any change to the Android app.**

How to read this brief:

- **Section 1 is the owner's own words**, collected from every design conversation (30 November to 2 December 2026).
  It is the authority. When anything else in this brief or in the older designs disagrees with it, section 1 wins,
  and the most recent statement wins over an earlier one.
- Section 2 records what changed over time and what was rejected, so you do not bring it back.
- Sections 3 to 6 turn those words into concrete requirements.
- Sections 7 to 9 cover the lessons from earlier designs, what to deliver, and the source material.

---

## 1. The owner's requirements, in their own words

Quotes are verbatim (typos kept). Each is followed by what it means for the design.

### 1.1 What Orion is for (30 November, the original brief)

> "Orion should make my Honor Magic7 Pro feel like my primary development computer. I want to leave my laptop
> switched off and do a full day's work from my phone. Today I might build an Android app with Expo or React
> Native. Tomorrow I might develop an AI tool in Python. The day after, I might build a Linux desktop app, test the
> ARM64 version on the phone, and send the same code to a real x86 PC for testing."

> "The phone runs stock Android and will stay unrooted. Orion is an Android app with a Linux development
> workspace. Inside the app, I want the experience of a personal desktop OS, with the flexibility I associate with
> Ubuntu and an interface designed specifically for touch."

> "Most of the time, I'll direct AI agents. I want Claude Code, OpenAI Codex using my ChatGPT account, Google
> Antigravity, Grok Build, and eventually our own coding agent for custom API models. Each official tool should
> support its own sign-in and updates independently of Orion releases."

> "The agents, editor, file explorer, Git tools, terminals, and previews all work on the same real project files.
> If an agent changes something, I should be able to inspect its diff, edit the file myself, run the app, see the
> result, and hand the task back. I also want to open a terminal and install a tool whenever my work calls for it."

### 1.2 Multitasking is the centre of the design

> "Design around this example: I have 10 Claude Code sessions, 10 Codex sessions, 10 internal browser tabs, and 2
> or 3 test or preview windows open across several projects."

> "Imagine two agents need my input, a build has failed, and I'm currently testing an app. With just the phone in
> one hand, how do I find the failed build, see which project it belongs to, inspect its logs beside the relevant
> agent, and get back to the exact test screen I left? That sequence matters more to me than how impressive an
> empty desktop looks."

> "A window and the work inside it have separate lifetimes. Switching away from a build should leave it running
> when Android allows. I need to distinguish running, waiting for me, finished, and interrupted. Make closing a view
> and stopping its job distinct actions. All 33 items should be easy to find and restore."

**Design consequence:** the one-hand triage sequence above is a required prototype journey (section 8). Window
finding at 33+ windows must be fast, not just possible.

### 1.3 Three ways of working

> "1. Phone only. This is the primary experience. Every essential action must work with touch and the on-screen
> keyboard, in portrait and landscape. Pay particular attention to what happens when the keyboard covers half the
> screen.
> 2. Phone with Bluetooth keyboard and mouse. I want fast switching, shortcuts, precise selection, right-click
> actions, and the ability to arrange and resize my work.
> 3. Phone mirrored to a big monitor. Mirroring can simply show the same picture on both screens, so I need a way to
> deliberately choose a layout and text size that work at a desk. An independent second-screen layout is an
> additional option where the device supports it."

> "The Ui should be Like PC super flexible for multitasking too ( if i ever to screenmirroing to a big monitor it
> should be usefull ). if i use mouse and keyboard ( bluettoth ) i should be able to leverage them, And without any
> external display or the tools with only phone and the UI we should be able to properly use the app and do
> everything super efficient"

> "we need a pc grade flexible Ui but optimized for Mobile."

> "So basically Our app should be different OS which should be like Linux Ubuntu UI version but properly Phone
> Optimized ( i am asking to make the Ui like a seperate OS on the android inside our app )."

> "Start with the physical experience on the Honor. Then show how the same session expands on a monitor. Carry one
> realistic project through your screens so I can follow the work. Show how I open something, find it again among
> 33 windows, put two things beside each other, respond to an agent, and recover after an interruption."

### 1.4 Look: Apple design language, efficient use of the screen

> "we need to properly use the sscreen realstate efficently on android phone while looking really good, ( just a
> note : i like apple UI Design language - just the icons, texts, colors, shapres)."

> "why the UI is not like the design files? why no Apple UI like feel?"

> "also the UI should be dead close to Apple we are loosing the desing similatrity. the UI should proeprly scale for
> all the displays even the honor play"

The owner asked to download Apple's UI resources; that was declined because Apple's fonts, SF Symbols and UI kits
are licensed only for Apple platforms. The owner then approved: **"use the closest resources now"**. So: Apple
look and feel, built from Inter, JetBrains Mono, Ionicons (MIT) and Orion-drawn icons. **Never ship Apple assets.**

**Design consequence:** the visual language is Apple-like (macOS for windows and desktop, iOS for touch controls,
sheets and lists). The *behaviour* is a flexible PC desktop (Windows/Ubuntu-style windows and taskbar). Do not mix
these up: Apple visuals, desktop behaviour.

### 1.5 A whole OS inside Android (1 December)

> "we need to have a direct Desktop similar approch to make things easy and keep things simpl"

> "our app should be like a different version of linux, we should be able to make our own custom apps, UI and all as
> we need, just like simply we do in Ubuntu or other Linux, we will open the app we will loginto desktop, this should
> be a whole new OS inside android, the desktop should hold all the apps ( like a android phone ), we will have the AI
> agent apps as the native apps, the app store will have these apps and we will be able to update them and all, we
> will have settings and all apps [...] we need a file explorer that is as good as the ubuntu file explorer, we should
> be able to customize any thing in our app on the flow with AI ( Ai should be deeply intigrated into our app ) like
> in the whole our os we should have a AI agent ( we can choose the model in it as required ) but this model is like
> siri for our os - this should be able to contole things, organize and find files for us, create and intiate
> projects, open apps and close apps, controll all the things that happen in the os."

> "we need a Perfectly Crafted UI UX - the user expirence flow should be as smooth and as efficient as possible, while
> completly supporting multiwindow workflows, and all."

> "i do not like a app drawer theme i like things to be on home screen - also we will be having full list of widgets
> for different purposes on screen - we will be tracking many things"

> "also make sure there is a proper navigation system in here"

> "we willl do all the things you mentioned no matter what it takes, we need the best version possible at any cost (
> without root )."

**Design consequence:** all apps live on the desktop (no app drawer). The AI agents are native apps. There is an App
Store for agents and other apps, with updates. Files must be as capable as Ubuntu's Files (Nautilus). A system
assistant ("Siri for Orion", model selectable) can control the OS: open and close apps, find and organise files,
create and start projects, change settings, with confirmation for anything destructive. Users can build their own
apps with AI and they appear on the desktop. Widgets exist for tracking work, but stay secondary to the desktop.

### 1.6 "Too complicated" (1 December, evening)

> "i am still not satisfied with the UI UX it is too complicated and it is not intitute. we need to make it have a
> well tought professional user expirence"

**Design consequence:** fewer concepts, familiar desktop vocabulary, every action labelled and discoverable, no
hidden gestures, no nested navigation. If a first-time user cannot guess how to open an app, find a window or put
two windows side by side, the design has failed.

### 1.7 The current direction: a real desktop (1–2 December) — this is the target

> "i do not feel the UI is like Desktop. the apps should be at a place, it should be like we open the desktop - there
> will be apps - all ai apps, file exploreer, settings and all."

> "we open file explorer to create and manage projects, there will be a root folder which contains all the folders as
> we need, the folders can hold anything any file they just like a windows pc."

> "we can just simple open our app from desktop or the simple system bottom bar ( search the app and open it - bottom
> bar also contains some action buttons like wifi, bluetooth and all ). we will open the ai apps and direclty choose
> the path in there, choose the projects we want, create the projects we want. when we open any app it should open in
> a window ( win the options to close, minimize and small floating window / split screen option ). we should be able
> to run multiple windows at a time."

> "lets make the UI like this. the terminal will be a app too. first lets give our os a Root Path and things wll be in
> that root path just like androids drive ( when we open terminal it opens in c drive like that and if we want we can
> open the terminal from a certain folder in file explorer same features ). lets do things like this it will be clear
> and have better UX"

> "we should be able to run multiple instances of ai apps too"

> "just like the windows we should show the opened apps on bottom bar, the bottom bar should hid automatically to
> increase the screen realstate. also we will avoid andorid similar swipe guesters navigation as it is messing up with
> the system guesters. also lets not put the bottom bar at bottm lets put on side and it should appear as a small thin
> card on any side and it should be moveable when we swipe in on it it hsould open and show us the things"

> "when we do combinations of split screens of some apps those shoudl be avalaibel to open in that split screen
> combination from the side bar until we close them"

> (2 December, for this redesign) "we need it better with a proper Desktop like flow and flexibility."

### 1.8 Agents must know where they are

> "anytime i ask the model what device are we on they are not aware of what hardware it is what enviornemtn it is.
> give it every possible detail, and every possible instructions about what system it is how to use it proeprly where
> to put things and how, hwo to use the orion and build proeprly. so that they can work more efficiently"

This is implemented (`runtime/AgentGuide.kt`). The design should make the environment visible to the user too:
which folder, which device, which model, what the agent can and cannot do there.

---

## 2. How the direction evolved, and what was rejected

| Date | Direction | Status |
|---|---|---|
| 30 Nov | **Shell v1** (`docs/ui-design/screens`, `png/`, `DESIGN-SPEC.md`): window/job model, Home, Overview, split, desk, terminal and editor key bars, Files, Git, agents, browser, build & run, device test, recovery. | Components and states are still useful. Global navigation replaced. |
| 1 Dec | **Orion OS** (`docs/ui-design/os/`): lock screen, iOS-style Home pages with apps and widgets, widget gallery, pull-down search, Notification and Control Center, switcher, Assistant, App Store, Files, Settings, build-your-own-app, desk mode, swipe navigation. | Content ideas still valid (widgets, Assistant, Store, build-app). Swipe navigation rejected. |
| 1 Dec | **v3 "simple"** (`docs/ui-design/v3/`): Home → Project → five tabs (Chat, Files, Terminal, Changes, Run). | **Rejected**: "not like Desktop". |
| 1–2 Dec | **Windowed desktop** (implemented baseline in `f026ea6` and the working tree): desktop icons, Orion Drive, windows with traffic lights, floating and split, edge taskbar card, Spotlight, Control Center. | **Current target.** Redesign it properly, do not replace it with something else. |

**Do not bring back:**

- an app drawer (everything is on the desktop);
- Android-style swipe navigation gestures (swipe up for Home, swipe along the bar, pull down from corners);
- a fixed bottom bar (the taskbar is a movable thin card on any edge that auto-hides);
- a mandatory project before you can do anything, or the Home → Project → Tool hierarchy;
- unlabelled controls, hidden long-press-only features, or nested tabs;
- Apple's own fonts, icons or UI kit artwork.

---

## 3. Desktop, windows and navigation

- **Desktop.** Land on a desktop with clearly labelled apps and search: Files, Terminal, Editor, Browser,
  Git/Changes, Build & Run, Activity, Settings, Linux Apps, App Store, and the AI apps (Claude Code, Codex,
  Antigravity, Gemini, Grok Build), plus installed Linux apps and apps the user built with AI. Users can work without
  first picking a project. The desktop may also hold widgets (agents, jobs, builds, servers, system, to-dos), as
  optional, secondary items that never crowd out apps. Allow arranging icons and folders on the desktop.
- **Windows.** Every app opens in a real Orion window: open, focus, minimise, restore, close, full screen, floating,
  snap, split. Apple-style traffic-light controls (close, minimise, zoom) plus a window menu for layout. Floating
  windows move by their title bar and resize from a visible handle. Give each window a useful title (folder, file,
  provider, site). Show clearly which window is active. Preserve state, scroll position and drafts when switching.
- **Many windows and instances.** Multiple windows of the same app, including several AI app instances in different
  folders. Stress-design for **10 Claude Code, 10 Codex, 10 browser tabs and 2–3 preview windows** (33+ items):
  searchable window and tab views, recent order, grouping by app and by folder/project, meaningful titles, status
  badges. CPU, memory and provider session limits are separate measurements, not design limits.
- **Edge taskbar.** A **small, thin, movable card on any screen edge**, hidden by default to maximise screen space.
  Tap it or swipe inward from the card itself to open it. Drag it to move it to another edge or position; save the
  position. The open panel is labelled and contains: search, Show Desktop, running windows, saved split
  combinations, pinned apps, Activity/attention badge, and quick toggles (Wi-Fi, Bluetooth, torch, battery, and so
  on). Make grouping and dismissal obvious. On a monitor or a wide screen it may stay pinned open like a dock.
- **No swipe navigation.** Keep Android's own system gestures working; Orion adds none of its own for navigation.
  Android Back closes the top overlay first, then minimises the active window. It never closes or stops work.
- **Split combinations.** Pair windows through the window menu, the taskbar, or a clearly labelled **Open beside**
  action. A combination stays in the taskbar as one item (and can be reopened as that combination) until it is
  separated or one of its windows is closed. Stack panes on tall screens, side by side on wide ones. Draggable
  divider that preserves its ratio across size changes. Consider combinations of more than two windows on large
  displays. The on-screen keyboard may shrink pane height but must not flip the split direction.
- **Close vs Stop.** Closing or minimising a window never stops its job; the job stays in Activity and can be
  reopened. Stop is a separate, explicit action that explains what will be lost.
- **Search (Spotlight).** One search for apps, windows, folders, files, projects, actions and settings, and an
  "Ask Orion" entry to the system assistant.

## 4. Responsive layout, displays and input

- Use the **actual usable bounds of each window**. Home, window chrome, toolbars, content, menus and dialogs reflow
  on size changes. Use adaptive columns, collapsible sections, overflow actions, scrolling and content priorities so
  nothing is clipped. On large screens use the extra room for more windows, inspectors or readable columns.
- Cover: the **Honor Play** (720 × 1560 px, 320 dpi, old and slow, no blur), the **Magic7 Pro** (1280 × 2800 px,
  476 dpi), narrow and tall portrait, landscape, very short panes, tablets, ultrawide monitors, the on-screen
  keyboard covering half the screen, Android multi-window, display cutouts and larger system text. Preserve floating
  windows' relative position and size when the display changes. Recover any window that would end up off screen.
- Touch targets at least 44 × 44 dp even when the visible control is smaller. Clear pressed, focused and selected
  states, visible handles, usable text selection and context menus.
- **Keyboard and mouse:** Tab and arrow focus, Enter, Esc, hover, wheel scrolling, right-click menus, precise
  selection, drag to arrange and resize. Shortcuts for app switching (Alt+Tab), search (Meta+Space), snapping
  (Meta+arrows), new window, close window, where Android and the focused tool allow.
- **Terminal:** a visible Enter key, Esc, Tab, sticky Ctrl and Alt, arrows, paste and a keyboard toggle. Distinguish
  touch scrolling, selection, links and mouse input for full-screen terminal programs. Fix the earlier crowded key
  bar (for example a scrollable key row with Enter always in reach). **Editor:** cursor keys, selection,
  indentation, undo, coding symbols.
- **External displays:** native wide layouts and independent text and UI scale. Offer Mirror, Desk layout, and a
  separate display where the device supports it. The phone can act as trackpad and keyboard where supported.
- For a full-screen or tiled **Linux GUI app**, the guest display follows the pane's usable size (no fixed
  framebuffer ratio). Keep optional keyboard and pointer controls reachable.

## 5. Apps and the work they do

### AI apps

- Discoverable app entries for **Claude Code, Codex, Grok Build, Antigravity** and Gemini, with Orion-native chat.
- **On launch, choose or create the working folder** (recent folders, drive folders, new project). Keep the provider,
  folder path, model, effort and session status visible. Starting a second session in another folder is one step.
- A clear **Chat / Terminal** switch to the vendor's own CLI in the same folder, and links to the official web apps.
  Distinguish Orion's chat, the vendor terminal and the vendor web app. Show installed and source-built variants.
- Chat for real work: streaming replies, plans, tool calls and results, diffs, attachments, errors, reconnection,
  queued messages, Stop, resume. **Pending approvals must stay visible while the conversation scrolls** (a real
  defect seen on the phone: new messages pushed an unanswered approval out of view). Show the exact command or file
  action, folder and permission scope, with **Allow once** and **Deny** reachable from the chat, the taskbar badge,
  Activity and Android notifications.
- Accounts and agent tools: readiness, setup, version, updates, sign-in state and errors per provider.
  Provider-owned sign-in pages. Updates arrive independently; show when a running session delays an update.
- Orion's own AI harness for custom API models (model and endpoint setup, permissions, diagnostics).
- **The system Assistant ("Siri for Orion")**: choose its model from any signed-in agent; it can open, close and
  arrange windows, find and organise files, create and start projects, install apps, change settings and build
  apps. Show a preview, a confirmation for destructive actions, the outcome, and Undo where possible.
- **Build your own apps with AI**: an app built by an agent appears on the desktop with its name and icon (this
  already works for Linux apps: see `docs/HANDOFF-2026-12-02.md`, Atlas Foundry).

### Orion Drive and Files

- **Orion Drive** is the root, like a PC's C: drive (the Linux home folder `/root`, with Projects, Documents and
  Downloads). Files opens the drive, or the folder the user asked for. Recent documents are a separate Resume route.
- Files as good as Ubuntu's Files: breadcrumbs, places sidebar, search by name and content, list and grid,
  multi-select, create, rename, copy, move, compress and extract, Trash with restore, previews, Git badges,
  import/export/share through Android storage, drag between windows on large screens.
- **New Project**: empty, from a starter, clone a Git repo, or use an existing folder.
- **Open any folder in Terminal, Editor or an AI app** (and "Open in new window").

### Tools

- **Terminal**: an app; opens at the drive root, or in a folder from Files. Tabs or multiple windows.
- **Editor**: code, diagnostics, diff review, hand-off to an agent.
- **Git**: changes, staging, history, branches, conflicts, reversible actions, unambiguous Commit and Push labels,
  agent branches and worktrees.
- **Build & Run**: jobs, logs, web previews, test targets, APK output, install, launch, device debugging; Android's
  own test flow when an installed APK opens outside Orion; a route to a real Linux or x86 PC for remote testing.
- **Browser**: tabs (grouped by project), previews of local servers, open in Android's browser when needed.
- **Linux apps**: installed and agent-built Linux apps on the desktop and in Search with real names and icons (from
  Ubuntu desktop entries); graphical, terminal and web apps; launch progress and recoverable errors.
- **App Store / Linux Apps**: agents, Linux packages and Orion apps; versions, install, update, remove, auto-update
  that waits for running sessions.
- **Activity and notifications**: one definition of attention. **Running, Needs you, Finished, Failed,
  Interrupted** as distinct states with label, glyph and colour. Real job output and progress. Approvals reachable
  even when their window is hidden. A return point to the previous window after handling an interruption.
- **Recovery**: open at the desktop with one compact summary when Android interrupted work, with resume/restart and
  dismiss-all.
- **Control Center** (from the taskbar): Wi-Fi, Bluetooth, torch, Do Not Disturb, keep awake, display and text
  size, Linux status, assistant model.
- **Settings**: displays and desk mode, background work and battery, accounts, agents, appearance, drive and
  storage, Linux, about.

## 6. Visual system and motion

- **Apple-like** in icons, type, colours and shapes ("dead close to Apple"), dark by default. Inter for UI text,
  JetBrains Mono for code and terminal, Ionicons or Orion-drawn icons, provider monograms for AI apps, real app icons
  for Linux apps. A coherent desktop identity (wallpaper, window chrome, edge card, panels). Solid fallbacks where
  blur is unavailable or expensive (Honor Play, API 28).
- Current tokens to start from (improve them if needed and say why): background `#000`; surfaces `#1C1C1E`,
  `#2C2C2E`, `#3A3A3C`; accent `#0A84FF`; secondary label `rgba(235,235,245,.6)`; green `#30D158`; orange `#FF9F0A`;
  red `#FF453A`; traffic lights `#FF5F57`, `#FEBC2E`, `#28C840`. Fix the earlier blue-button contrast issue.
- One system for window chrome, icons, typography, spacing, surfaces, focus, disabled, loading, empty and error
  states. Give exact tokens and sizes so the Compose implementation can match at every size.
- Motion: short, purposeful animations for open, close, minimise to the taskbar card, restore, snap, maximise,
  focus changes, the edge card opening, menus, dialogs and press feedback. Dragging and resizing stay under the
  finger or pointer. Respect Android's animation scale and reduced motion. Avoid expensive redraws and guest display
  renegotiation during animations.
- Accessibility: at least 4.5:1 text contrast, accessible names on icon buttons, visible focus, status not by colour
  alone, plain language and familiar desktop terms.

## 7. Lessons from earlier designs to carry forward

| What the Honor Play review showed | What the redesign should do |
|---|---|
| Startup was a wall of recovery cards | One compact recovery summary, expand on demand. |
| Home had missing labels and an empty widget | Label launchers. Widgets have content, an actionable empty state, or can be hidden. |
| Tapping a project opened an 18-tile drawer | Open the project's Files or last work. Tool choice behind an explicit action. |
| Agent chat worked well, but Orion silently selected a project | Keep the clean chat. Always show and let the user change the working folder. |
| Holding the bottom bar opened an unexplained list | Name every control. Use the edge taskbar for window navigation. |
| The Files icon opened an old file | Open the expected drive or folder. Restoring a document is its own action. |
| (2 Dec) A new chat message pushed a pending approval out of view | Pin pending approvals; surface them in the taskbar and Activity. |

Also keep from the earlier designs: consistent sheets and context menus, distinct status glyphs, actionable
attention cards, a return point after an interruption, tool-specific key bars, compact pointer menus with larger
touch targets, responsive split and desk layouts, grouped browser tabs, stacked diffs on phones, project
breadcrumbs, agent-attributed changes, a command-block terminal view with a classic option, clear empty and failure
states, optional widgets (projects, agents, system, servers, builds), and the Assistant flow that publishes a
finished app with a name and icon.

## 8. What to deliver

1. **Current-state audit and inventory.** How every existing feature maps into the redesigned desktop. Dead ends,
   hidden actions, layout failures, and UI that depends on capabilities still being built.
2. **Desktop direction and design system.** The phone (Honor Play and Magic7 Pro) and a wide desktop shown
   together. Component states, touch and pointer variants, density, accessibility, keyboard focus, motion specs,
   and concrete layout rules for each window width and height.
3. **Full screen map** covering: desktop and icons, Search, edge taskbar (closed, open, moving, on each edge),
   window chrome and menus, floating windows, split and saved combinations, window switcher for 33+ windows, Files
   and the drive, New Project, Terminal, Editor, Git and diffs, Build & Run and device testing, Browser and previews,
   Linux apps, AI app folder picker, Agent Chat and Terminal, approvals, agent setup and accounts, custom models, the
   Assistant, widgets, Activity and notifications, recovery, Control Center, App Store, Settings (including displays
   and background work). Loading, empty, error and unavailable states for each major flow.
4. **Interactive prototype** with these walkthroughs:
   - **Main journey:** desktop → open an AI app → choose or create a folder → the agent works → an approval appears
     and is answered → open a build or preview **beside** the agent → **resize the split** → minimise and restore the
     combination from the edge taskbar → launch the finished app **from the desktop (Home)**.
   - **One-hand triage** (section 1.2): two agents need input, a build failed, the user is testing an app; find the
     failed build, see its project, view logs beside the agent, return to the exact test screen.
   - Finding one window among 33; switching browser tabs; moving the edge card to another edge; interrupted-work
     recovery; touch-only terminal input with the keyboard covering half the screen; the same session on a monitor.
5. **Implementation notes and acceptance checks.** Map the design to reusable Compose components and the current
   window, job and app models (section 9). Label prototype fixtures and planned capabilities. Specify start, end and
   reduced-motion behaviour, keyboard-up splits and large-font tests. Provide reference images for the Honor Play,
   the Magic7 Pro and a wide or short viewport.

For the first response: present the desktop direction, the full screen map, the current feature map, and the main
journey as an interactive walkthrough. Bring substantive trade-offs to the owner before implementation. **Do not
change the Android app until the owner approves the design.**

## 9. Source material and constraints

| Reference | What to use |
|---|---|
| `docs/HANDOFF-ORION-OS.md` | The engineering handoff: desktop model, window state, drive, agents, devices, constraints. |
| `docs/HANDOFF-2026-12-02.md` | Linux apps on the desktop, agent-built apps (Atlas Foundry), approvals, current tests. |
| `docs/ui-design/reviews/honor-play-ux-review.png` | The Honor Play review findings in section 7, on the real phone. |
| `docs/ui-design/DESIGN-SPEC.md`, `docs/ui-design/CODEX-PROMPT.md` | Shell v1 component, state, interaction and screen specs. |
| `docs/ui-design/png/`, `docs/ui-design/os/`, `docs/ui-design/v3/` | Earlier screens. Reuse components and content; not their navigation. |
| `C:/Users/sride/Downloads/Orion Shell UI.html` | The owner's original design export (also extracted in the repo). |

Live baseline: the installed **Orion Rebuild (Test)** app (`com.legion.orion.rebuild.honorqa`) and the working copy.
Start with `ui/shell/Desktop.kt`, `ui/shell/DesktopGeometry.kt`, `ui/ShellWorkspace.kt`, `ui/theme/`,
`ui/ChatWindow.kt`, `ui/ToolWindows.kt`, `ui/PreviewWindow.kt` and `ui/DesktopViewer.kt` under
`app/src/main/java/com/legion/orion/rebuild/`.

Constraints the design must respect:

- **No root**; stock Android permissions; sideloaded app (targetSdk 28 on purpose). Show only capabilities the device
  actually exposes, and design an honest "unavailable" state for the rest.
- Keep compatibility with the Compose shell, the Ubuntu (PRoot) runtime, the native terminal, guest displays, app
  data, and background jobs that outlive their windows.
- **Never ship Apple assets.** Use licensed resources only.
- Never invent data in screens presented as real: label sample data as such.
- For live provider tests: **Claude Code uses Haiku only**; Antigravity uses **Hydrogen on Low**; Codex uses **Terra**.
- On phones: use only the side-by-side `com.legion.orion.rebuild.honorqa` package; never uninstall or overwrite the
  real `com.legion.orion.rebuild`; never type passwords or PINs or sign in for the owner; ask before changing phone
  settings or installing on the Magic7 Pro.
- Ask the owner before committing or pushing. Commits and PRs never contain AI co-author or "Generated with" lines.
