# Prompt for ChatGPT / Codex: build the Orion shell UI

Paste everything below the line into Codex (or ChatGPT with access to this repository). If you use ChatGPT without repository access, also attach every PNG in `docs/ui-design/png/` and the file `docs/ui-design/DESIGN-SPEC.md`.

---

You are a senior Android engineer working in the **OrionRebuild** repository on branch `codex/orion-rebuild`. Your job is to replace Orion's current interface with a new, finished design, while keeping every working feature underneath.

## What Orion is

Orion is a sideloaded Android app (`com.legion.orion.rebuild`) that turns an unrooted Android phone, an Honor Magic7 Pro, into a full development computer. It runs an Ubuntu ARM64 workspace through PRoot, a real PTY terminal, Git, build tools and an APK builder. It can also boot Debian and Ubuntu VMs under QEMU. It launches official AI coding agents (Claude Code, Codex, Antigravity, Grok Build) in each project.

The owner wants Orion to feel like a personal desktop OS designed for touch. The owner wants to run many things at once, for example 10 Claude Code sessions, 10 Codex sessions, 10 browser tabs and 2–3 preview windows across several projects, and to find and restore any of them quickly with one hand. The same workspace must also work in landscape with a Bluetooth keyboard and mouse, and on a mirrored desk monitor.

## Read these first, in this order

1. `HANDOFF.md` and `README.md`: what works today, build commands, constraints.
2. `docs/ui-design/DESIGN-SPEC.md`: the design system and every behaviour rule. **This is the contract.**
3. `docs/ui-design/png/*.png`: how all 39 screens look, rendered at 2×.
4. `docs/ui-design/screens/*.dc.html`: the exact source for each screen. CSS px = dp and font px = sp. Read the inline styles for exact sizes, colours, radii, spacing and copy. `support.js` lets you open them in a browser.
5. The current UI code: `app/src/main/java/com/legion/orion/rebuild/ui/` (`Workspace.kt`, `WorkspaceDock.kt`, `WorkspaceModels.kt`, `WorkspaceViewModel.kt`, `DesktopViewer.kt`), `workspace/Projects.kt`, `runtime/*`, and the `:terminal` and `:buildtools` modules.

## Non-negotiable rules

- **Match the design exactly.** That covers colours, type sizes and weights, corner radii, spacing, icon shapes, copy and ordering. When something is ambiguous, choose the option closest to the PNG and note it in your report. Do not fall back to stock Material 3 looks. Use Compose with the custom `OrionTheme` tokens from the spec.
- **Keep every working feature.** That covers projects, the Linux runtime, terminals, Files, Git, Build & Run, APK build and install, agent setup, the VMs and the desktop viewer. Re-house them in the new shell. Do not delete them.
- **No mock data in the app.** The names in the designs (tally-app, Claude 4, Build #14 and so on) are examples. Wire every screen to real state. Where a backend does not exist yet, build the UI against an interface and show the designed empty state. Never show invented content.
- **Do not change** the application ID, the signing setup, runtime assets, `targetSdk 28` (it is needed for the current executable model), or the checksum and restore tooling.
- `minSdk` is 28. Background blur (`RenderEffect`) only exists on API 31+, so fall back to the solid `glass` colour below that.
- **Fonts:** bundle Inter and JetBrains Mono (both under the OFL licence) in `res/font`. Use no brand logos for agent tools; use the monograms from the spec.
- Do not commit secrets, keystores, VM images or runtime archives. Commit in small, reviewable steps on this branch. Do not push or open a pull request unless the owner asks.
- After every stage, `./gradlew :app:assembleDebug :app:lintDebug` must pass with no new lint errors.

## Architecture to build

1. **Design system** (`ui/theme/`). Add `OrionTheme`, `OrionColors`, `OrionType` and `OrionShapes`, plus `OrionIcons` (`ImageVector`s converted from the SVG paths in the screen files). Add the reusable parts:
   - `StatusGlyph` for the five job states, with the exact shapes;
   - `ProjectTile`, `GlassSurface`, `PillButton`, `SegmentedControl`, `OrionSheet`, `OrionContextMenu`, `KeyBar`, `SectionHeader`, `ListCard` and `Row`.
2. **Window and job model** (`shell/`).
   - A `JobRegistry` holds every running process: agent session, build, server, terminal process or VM. Each job has a state (Running, NeedsYou, Finished, Failed, Interrupted), its project, a title, a summary and timestamps.
   - A `WindowManager` holds open windows (type, project, linked job IDs, scroll and UI state), recent order, pinned windows, split layout and the **return point**.
   - Closing a window and stopping a job are separate operations.
   - Persist the window list, return point, pins and job metadata to app storage, so a restart can rebuild the workspace and mark jobs that died as Interrupted.
3. **Background running.** Add a foreground service with one ongoing notification while any job runs. This keeps jobs alive when Orion is in the background. Post separate actionable notifications for Needs you (Allow / Deny, or direct reply) and Failed.
4. **Shell UI.**
   - Home and Home on the desk.
   - The bottom shelf: swipe left or right to switch windows, swipe up for Home, return chip, attention capsule.
   - The left rail in landscape.
   - Overview, the attention sheet, the window menu, the launcher and recovery.
   - Split view with a draggable divider.
   - Keyboard behaviour through `WindowInsets.ime`: hide the shelf, collapse the other pane to a strip, show the tool-specific `KeyBar`.
5. **Window types.** Wrap the existing features as window types: Terminal, Editor, Files, Git, Build & Run, Agent session, Preview / Browser (WebView), Linux desktop, VM console, Settings and the other screens in the index.

## Stages: do them in order, and stop after each one for review

For every stage, report:

- what changed (files);
- build and lint results;
- device screenshots of the affected screens next to the matching design PNG;
- every deviation from the design and why;
- open questions.

**Stage 1: Design system and gallery.**
- Build the theme, fonts, icons and components.
- Add a debug-only "Design gallery" screen that renders each component in every state, so they can be checked against the PNGs.
- Done when: the gallery visually matches the spec's tokens and the status glyphs match `Overview.png`.

**Stage 2: Model and shell.**
- Build `JobRegistry`, `WindowManager`, persistence, the foreground service, Home, the bottom shelf, Overview, the attention sheet, the window menu, the launcher and recovery.
- Wrap the existing panels as windows, so every current feature is reachable through the launcher and Overview.
- Done when, on the phone:
  - you can open more than 10 windows across 2 projects, find any of them through Overview search and filters, and switch with a shelf swipe;
  - closing a window leaves its job running, it shows under Background, and you can restore it;
  - Stop is separate and asks for confirmation;
  - force-stopping Orion and relaunching shows Recovery with those jobs marked Interrupted;
  - a jump from the attention sheet creates a return chip that restores the exact window and scroll position.

**Stage 3: Split, keyboard and landscape.**
- Build portrait split (two panes, snapping divider), the keyboard-up behaviour and `KeyBar` for each tool, the landscape rail with up to three panes, hardware keyboard shortcuts (`Ctrl 1–9` to focus a pane, `Ctrl K` to search, `Ctrl .` for attention, `Esc` to close sheets), and mouse right-click menus.
- Done when: `Split.png`, `Keyboard.png`, `TerminalKeys.png` and `Landscape.png` are matched on the device, in portrait and landscape, with and without the on-screen keyboard.

**Stage 4: Tool screens.**
- Restyle and extend Terminal, Editor, Files, Git and Build & Run to match screens 11–20 and 29.
- **Terminal command blocks** need shell integration: OSC 133 prompt marks, or an equivalent in the Ubuntu bash config. Fall back to a plain terminal grid for full-screen programs.
- **Agent branches** use `git worktree` for each agent session. Make this a per-project setting that is on by default.
- Done when: a failed command block offers "Send to agent", files show change badges and Git status, and the Git screens show your edits and agent branches with merge and conflict resolution.

**Stage 5: Agents.**
- Build the agent list, the session view with a **Chat / Terminal** switch, agent tools (version, sign-in, separate automatic updates for each tool), and the sign-in flow (the tool runs its own sign-in; Orion only opens the browser and relays the localhost callback).
- Investigate, tool by tool, how to tell when an agent is waiting for input or approval: structured or JSON output modes, hooks, or patterns in the terminal output. Report what is reliable before relying on it. Do not fake Needs you detection.
- Build the Orion Agent settings screen as UI over an interface. Keys go in the Android Keystore.

**Stage 6: Desk and displays.**
- Build Display and desk settings. Detect an external display with `DisplayManager`.
- Desk layout renders the wide layout (`Desk.png`, `HomeDesk.png`) at a user-chosen scale of 100–175 % on the mirrored image.
- Offer a separate second screen through `Presentation` or a launch display ID only when Android reports a usable secondary display.
- Offer the phone as a touchpad and keyboard while at the desk.

**Stage 7: The remaining screens.**
- Build the browser and tabs, the device test session (launch the APK in split screen, logcat filtered by package), the Linux desktop overlay controls, the remote x86 PC (SSH, send code, run, view screen), Install, Projects, New project and Settings.

## Things to flag rather than guess

- Anything in the design that Android, an unrooted phone or `targetSdk 28` makes impossible. Propose the closest alternative.
- Performance limits, such as how many jobs can actively run at once on the Magic7 Pro before thermals or memory degrade. Measure them and report. Do not hard-code a limit.
- Any place where wiring real data would need a larger backend change than the stage implies.

Start with Stage 1. Before writing code, reply with a short plan for Stage 1 and a map of where each existing feature will live in the new window model.
