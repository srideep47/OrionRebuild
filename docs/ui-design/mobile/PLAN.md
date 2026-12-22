# Orion on a phone

**Design proposal for review · No Android changes.** Primary phone is the Honor Magic7 Pro. The Redmi Note 14 Pro is our development phone. The first release should improve touch use while keeping the desktop, floating windows, Linux apps, keyboard, mouse and monitor layouts. The personal Orion Agent, Live interface, provider entitlements and permissions stay as they are. Standalone coding apps are in scope.

[Walk through the six phone sketches](index.html) · [Original interaction brief](../ANTIGRAVITY-REDESIGN-BRIEF.md) · [Desktop decisions](../../HANDOFF-ORION-OS.md) · [Test history](../../DEVELOPMENT-DIARY.md)

## What should feel different

Imagine testing Search past winners in StevieIntel. Two coding sessions need input and a build fails. You should be able to read the failure beside the right Codex conversation, then return to the same results, scroll position and partially typed query. You should never have to remember whether it was “Codex 2” or “Codex 7”.

The phone opens on the desktop. Every app stays there, including installed Linux apps. A compact **Continue** row brings back the exact window or split. **Windows** answers “Where was I?” and **Activity** answers “What needs me?” **Task Manager** explains resource use. **Search** finds a named item. None of these actions requires talking to an assistant or choosing a project first.

### Evidence behind the plan

These are references to the pre-redesign source in `app/src/main/java/com/legion/orion/rebuild/ui/` and prior Redmi QA captures. They are not new measurements.

| What gets in the way | Where it happens | Proposed change |
| --- | --- | --- |
| Opening Git or Build from Home can leave you at the drive root. Agent apps ask for a folder separately. | `shell/Desktop.kt:397–413`, `ShellWorkspace.kt:77–92,190–256` | Offer an explicit project shortcut. Label the working folder before every launch that can change files. |
| Continue falls below the grid and disappears on short screens. | `shell/Desktop.kt:550–555,1346–1362`, `shell/HomeLauncher.kt:130–155` | Put one useful return point ahead of the apps. Use a side rail on short screens. |
| Similar overview cards repeat names and statuses. At high counts a small close target sits beside each title. | `shell/ShellOverview.kt:105–107,153–165,463–515`, prior 25-window capture | Use searchable rows on phones, retain preview cards as a choice. Separate selection from dismissal. |
| A return control can displace Windows. Pairing offers few choices. | `shell/Desktop.kt:1649–1664,1701–1726,1884–1888` | Reserve Windows, offer a searchable second-window picker, show Return near the thumb. |
| The model can replace the project name. Sending a queued message immediately can interrupt work. | `ChatWindow.kt:784–856,1323–1328`, `AgentChat.kt:508–513` | Keep project and thread visible. Label the interruption explicitly. |
| Multi-select, editor actions, terminal tabs and APK actions compete for horizontal space. | `ToolWindowsFilesEditor.kt:575–604,1092–1140`, `ToolWindows.kt:270–316,777–810` | Keep the likely action visible. Put the rest in a labelled sheet. Never require a horizontal hunt for Install, Save or New. |
| Settings requires scrolling a long page. Browser suggestions show preset ports without proving a server is listening. | `ShellWorkspace.kt:799–918`, `PreviewWindow.kt:207–211` | Search settings by purpose. Distinguish verified running servers from manually entered URLs. |

## One set of navigation rules

1. **Home.** On first boot show real preparation progress, what's usable, and retry for a failed tool. On an empty desktop offer Open folder, New, Clone and Import from one “Start work” entry. Once work exists show Continue with the task, project, app and state. Keep app labels, a compact four-tool dock on Home and access to Ask Orion. Support pinning and reordering later without moving existing shortcuts on upgrade.
2. **Open or resume.** A named result always resumes its exact ID. A running app icon focuses its single session or opens a short list of sessions with **New**. A cold icon opens the app. Files and Terminal keep whole-drive access. A new provider session starts with recent folders or Browse. Never silently start a second conversation or shell. Expose New directly in the running app and its menu.
3. **Work in a folder.** Tapping the visible path opens project actions for that folder, including Files, Terminal, Git, Build, Preview and coding apps. Show the full path for ambiguous names. Picking a project for a new window cannot retarget another window or its queue. Whole drive is an explicit option separate from recent projects. Never infer write authority from the most recent window.
4. **Inside an app.** Use one compact header with Home, task name, project, Windows and More. Preserve the app's own Back path. Home minimizes, Close dismisses a view, Stop ends work, and unsaved edits are guarded. Keep float, split, maximize, move and close visible in a single window menu. Provide pinned split pairs, quick toggles and return through the movable edge taskbar. No permanent global bottom navigation or competing system-wide swipes.
5. **Find work.** Search across open windows, projects, files, apps and recent sessions. Rank exact local matches first. Keep results in meaningful groups with parent paths. Search text is local until the user deliberately sends it to a service. Show running jobs without open windows in Activity, separately linked from Windows. Count windows, browser tabs and processes separately.
6. **Handle interruptions.** Activity groups Needs you, Failed, Running, Interrupted and History. Tapping a row opens the exact job or review. Offer “View with Codex” only for a known related thread. Otherwise offer a project-filtered chooser. Never attach logs or send a prompt automatically. Return restores the original task, selection, pane ratio and focus. If it closed, identify that and offer an explicit reopen. Never rerun failed work automatically.
7. **Back and keyboard.** Back dismisses the keyboard, then the top modal, then navigates within the app, then minimizes. Escape mirrors dismissal. Preserve native browser and terminal key behavior. Keep actions above the keyboard. Collapse an inactive split pane to a labelled strip when necessary, restoring it when the keyboard closes. Don't reflow the desktop underneath a dialog.

## Complete screen coverage

| Area | Main interaction on a phone | Acceptance example |
| --- | --- | --- |
| First boot, updates, account setup | Progress per component, offline and low-space help, Retry only failed step. Distinguish Installed, Signed in, Update available and Error. | Start offline, resume online, sign in once. Recover an unsent prompt in the original project. |
| Home, search, taskbar, quick controls | All apps on desktop, recent work above them. Search and Windows stay available. Tap or drag only on the movable handle. | Open a terminal immediately at the root. Reopen an existing split after rotating. |
| Windows, floating, split | Recent list with title, project, app, status, filter and optional preview. Pair by search, drag divider, swap and separate. Keep touch and keyboard alternatives. | Select the right one of ten Codex sessions. Undo closing an idle window. No close on scroll. |
| Projects, Files, backups | Folder path and breadcrumbs, search, sort, select, copy or move, Trash and restore. Keep New, Clone, Import, Backup and Share distinct. | Open either of two identically named folders. Open Terminal here. Restore a backup separately without overwriting the original. |
| Editor, document readers | Show filename, unsaved state, Save and tab list. Find, replace, recovery, open beside Files and diff in context. | Edit two files, rotate with keyboard up, return to the same caret, recover a conflicting draft without overwriting a newer file. |
| Git and accounts | Branch, repo and active account together. Full-width diff, stage, commit and history. Put destructive actions behind a separate review. | Inspect the agent's changes. Stage one file, switch projects, come back and verify the staged set. |
| Terminal and VM console | Current path, tab picker and New stay accessible. Enter, Ctrl, arrows, Esc and Paste available above the keyboard. | Run a literal command, select text, switch tabs, reopen the same shell. Keep shell input distinct from VM controls. |
| Build & Run, APK, SSH | Show selected project, target and next action. Follow output or jump to first error. Keep artifacts, install and launch together. Distinguish local and remote. | Start a build, read its failure, fix it, rerun manually. Verify the resulting APK identity before Android confirmation. |
| Browser, tabs, local preview | Address, tab count and back near the hand. Show known project servers with run state, manual URL and retry. Preserve forms when possible. | Revisit an edited field among ten tabs. Show a precise recovery state if Android reclaimed the page. |
| Codex, Claude Code, Grok Build, Antigravity | Recent chats and folders first. Keep model, reasoning and access discoverable near a compact composer. Show tools, changed files, approvals and queued count. Preserve provider differences. | Queue three messages, edit one, interrupt once. Verify no duplicate send. Resume Chat → CLI → Chat by actual thread ID where supported. |
| Custom model client | Reuse the chat layout, separate endpoint configuration, account and tool scope. Expose only supported operations. | Cancel streaming, rotate and resume history. No unavailable CLI or provider controls. |
| Approval, sign-in, recovery sheets | Show the action, path and consequence. Keep decision buttons in reach. Expand long details separately. Provide readable link, Copy and Open for login. | Accept or decline a long command at narrow width without scrolling to reach the buttons. Block a stale approval. |
| Store, Linux apps, VM desktop, Blender | Separate installed apps, discovery and updates. Show origin, version, readiness and repair. Keep the desktop launcher, input controls and a route back from external apps. | Launch a real app, rotate, return to Orion, tell which session is running. Blender's own workspace is a separate product surface. |
| Activity, notifications, Task Manager | Common job detail with output and recovery. Lead with Open, place Stop separately. Show measured CPU, RAM and temperature in Task Manager with units and provenance. | Close a build view, recover logs, stop only that job. Distinguish an interrupted task from a saved window. |
| Settings, accessibility and display | Searchable categories with current values, focused detail pages and reversible previews. Account links open the right provider. | Find text size, adjust and undo it. Return to the same settings row without a scroll jump. |

### Interaction and visual rules

- Use the existing Orion identity, licensed app icons, Inter and JetBrains Mono. Deep ink surfaces, light text and one blue action color. Reserve amber for attention, red for failures and green for success. Always pair state color with text or a symbol. Keep wallpaper out of editors, logs and reading surfaces.
- Start from 4 dp spacing increments, 16 dp page margins, 48 dp touch areas and 16 sp main text. Shorten wording before shrinking type. Use 12–14 sp secondary labels sparingly. Target 4.5:1 contrast for normal text and 3:1 for large text and meaningful controls. Check TalkBack order, keyboard focus, reduced motion and large text.
- Fit to **available pane space** after insets and scaling. Start with three or four icon columns, a single detail view on narrow panes, list and detail when both fit. Stack a portrait split and use side-by-side in landscape when legible. Keep all destinations on short screens with a rail or scrolling content. Include an explicit Desk choice for mirroring.
- Use 120–180 ms feedback and 180–240 ms transitions as starting points. Keep gestures interruptible. Restore the real selected window first. Avoid full live miniature app trees and continuous off-screen rendering. Measure before adding blur or preview layers.
- Every view needs meaningful empty, loading, ready, failed, unavailable, offline and interrupted treatments where applicable. Preserve entered text on failure. Hide secrets in previews and recents. Mark an unavailable feature with a reason and a next step.

## Delivery sequence

| Step | Scope | Evidence to advance |
| --- | --- | --- |
| 0 · Review | This plan and the linked phone storyboard. Decide whether Continue belongs above the apps, whether busy Windows should default to rows, and whether an app icon should resume existing sessions. | Walk through the failure and return journey. Record changes to the proposed defaults. |
| 1 · Baseline | Inventory existing actions per screen. Capture the same journeys on Redmi QA. Keep a recoverable source and APK baseline, including untracked work. | Screenshots with synthetic content, tap counts, timing, memory, accessibility and failure cases. No personal projects in fixtures. |
| 2 · Shell | Prototype narrow portrait, landscape with keyboard and desk variants. Implement shared controls, Home, window header, taskbar, search, Windows, split and Return incrementally. | Compare old and new on the same workload. Preserve IDs, pins, pairs, window actions and saved state. |
| 3 · Project workflow | Folder context, Files, Editor, Git, Terminal, Build, Preview and recovery. | Clone A, edit, serve, switch to B, return and stage only A. No wrong-folder actions, lost drafts or unexpected shell launches. |
| 4 · Coding apps | Project choice, sign-in, chats, composer, tools, queue, approvals and terminal handoff. | Test each adapter separately with available accounts and label unsupported capabilities. Verify model and thread continuity. |
| 5 · System | Onboarding, Settings, Activity, Task Manager, Store, Linux/VM and companion entry points. | Fresh install and upgrade simulations, offline setup, failed updates, job closure, restart and permission denial. |
| 6 · Qualification | Redmi then Magic7 Pro QA. Touch first, keyboard, mouse, landscape and monitor where available. | Record regressions and rollback decisions. Two-hour mixed run followed by an ordinary working day. Do not infer sustained capacity from idle windows. |

Keep the Kotlin/Compose runtime, existing project and job stores, provider sessions and resource policies. Introduce shared UI components in the existing theme and shell, then migrate one journey at a time behind a reversible QA switch. Preserve the old layout until the new path passes. Never migrate user data simply to change the presentation.

### Measurement and pass criteria

| Check | Proposed target |
| --- | --- |
| Effort | One tap to Continue. Two taps to switch to a visible recent window from an app. At most three taps from a preview to related logs beside the correct agent when the relationship is known. One tap to return. Count text entry separately. |
| Safety | Zero wrong-project actions, duplicate submissions, unintended stops or silently lost drafts. Never claim a restored process when only its window was restored. |
| Usability | Usable at 320, 360 and 430 dp widths, short landscape, 100%, 150% and 200% text, keyboard up and down. Primary decisions remain reachable. No clipped essential labels or tap-only unlabeled controls. |
| Performance | Profile a non-debuggable build at 1, 16, 25 and 33 windows with matched devices and workloads. Measure cold and warm separately. At 60 Hz target p95 frame time under 33 ms and under 5% jank. Also report tap-to-usable time, memory, temperature and actual refresh rate. Aim for sub-second cold first draw and under 120 MiB idle Home PSS. |
| Endurance | Measure 33 saved windows separately from 10 Claude sessions, 10 Codex sessions, 10 browser tabs and three previews. Record actual live jobs, resource pressure, background suspensions, battery and recovery. Use safe fixtures before real provider work. |

The previous Redmi debug sample recorded p95 frame times of 14 ms in Settings, 34 ms in Windows and 101 ms during switching. Many agent windows were idle at project selection. Repeat the baseline on the same build variant before judging a change. Save results in the [development diary](../../DEVELOPMENT-DIARY.md).
