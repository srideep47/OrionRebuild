# Orion workstation development plan

The goal is to spend a full working day developing, reviewing, testing and shipping from a stock Android phone. A desk display, mouse and keyboard are optional. Preserve existing workflows and local data across every upgrade. Start with the [December 15 audit](WORKSTATION-AUDIT-2026-12-15.md). Record actual outcomes in the [development diary](DEVELOPMENT-DIARY.md).

| Order | Deliverable | Evidence required before closing |
| --- | --- | --- |
| 1 | Reproducible baseline | Preserve current source including untracked features, APK, hashes and runtime lock. Verify an isolated build. Document restore without wiping the working phone. |
| 2 | Data protection | Filter sensitive files from source sharing. Separate encrypted backup, including metadata and permissions, from sharing. Protect account credentials, isolate preview loads, require explicit capture targets and test failure paths. Restore a synthetic project to a separate destination. |
| 3 | Responsiveness | Profile a non-debuggable variant. Compare the same Redmi window sequence before and after. Trace costly frames in switcher, split, typing and animation at 1, 16 and 33 windows. Aim for under 5% jank, p95 below 33 ms at 60 Hz, cold first draw under 1 s and home PSS under 120 MiB. Report regressions. |
| 4 | Resource coordination | Share pressure-aware budgets with managed builds and agent tools, reserve interactive capacity and surface thermal limits. Bound memory for editor, browser and terminal. Measure energy per completed task, CPU, PSS, swap, temperature and storage. Preserve active forms, approvals and jobs. |
| 5 | Reliability and code structure | Extract small testable services from the workspace, desktop and chat. Persist drafts and provider bindings, compact history, make checkpoint writes asynchronous while preserving ordering. Simulate death during writes and approvals. Confirm no duplicate actions. |
| 6 | Agent completion | Carry prompts through the project picker. Test UI and CLI continuity for each provider. Exercise a real custom-model client with a loopback fixture, streaming, cancellation, scoped tool approval and resume. Check provider updates and rollback. |
| 7 | Development tools | Add repository preflight, byte-bounded edit history, incremental text indexing, large file viewing, language server and debugger paths. Verify Android, web, Python, Go, Rust and C/C++ projects. Verify SSH host identity, sync, remote build, logs, cancellation and artifact return using an authorized x86 host. |
| 8 | Runtime and graphics | Make optional packs installable and verifiable on-device, preserve offline install, prototype a modern-target runtime separately. Compare RFB with direct graphics on representative apps. Verify Blender Python, Vulkan, quality, RAM and thermal behavior across reference scenes. |
| 9 | Workstation acceptance | Two-hour unplugged trial, then a full day on Redmi and Magic7 Pro with two projects, agent turn, service, previews, APK, editor, GPU render, network change, suspend and recovery. Measure human interventions and lost state. Include keyboard, mouse and external display on supported hardware. |

Run unit tests and lint for changed code, verify the installed version and signing identity, and test the real UI after updates. Keep device-only and historical evidence distinct. A saved window count does not establish concurrent workload capacity.

## Orion personal assistant

Product target for milestones 3 through 9. **Orion** is the assistant the user talks to throughout the day. The selected AI service supplies its reasoning. The [Device Agent](#orion-device-agent) extends that same conversation into Android. Keep all existing standalone coding clients available.

1. **One conversation.** Extend Ask Orion into a persistent, resumable thread available from Home, any window, the keyboard and a compact overlay. Support typed chat, push-to-talk, optional live conversation, editable transcripts, spoken answers and interruption mid-sentence. Make microphone state visible. Let the user mute speech, pause work, take over or stop immediately. Distinguish stopping narration from cancelling a job.
2. **Choose the AI.** Offer Antigravity, Grok Build, Codex, Claude Code and custom endpoints where supported. Keep the assistant identity separate from the current custom API configuration. Discover provider capabilities and expose limitations. Keep task state, project references, approvals and results in Orion. On a provider change, show what context will be shared and resume from an approved handoff. Preserve each provider's own history and authentication.
3. **Control every Orion surface.** Inventory each user-facing action and track coverage, unsupported operations and tests. Give the assistant direct, typed commands and state queries backed by the same services as touch and keyboard input. Share these through scoped MCP and CLI adapters. Start with window and project controls. Cover tabs, focus, stacking, split ratios, layouts, display selection, files, editor, Git, settings, permissions, terminals, builds, tests, previews, browser, notifications, resource monitors, Linux apps and Blender. Require new surfaces to document their assistant commands or exclusions.
4. **Precision and verification.** Resolve references such as “this preview” to stable window and display IDs. Read current bounds and layout revision. Support absolute bounds and relative changes in physical pixels, dp or percentages. Convert using the target display density, desk scale and insets. Verify actual laid-out bounds after each change. For a one-pixel right-edge adjustment keep the other three edges fixed. Avoid cumulative rounding drift. Report constraints or stale targets and offer alternatives. Preserve undo for reversible actions.
5. **Finish multi-step work.** Let Orion create a project, select tools, delegate parallel tasks, launch services, monitor jobs, inspect failures, retry safely and return verified results in the same thread. Show progress and blockers without stealing focus. Resume after app restart without repeating side effects. Ask for clarification on ambiguous targets and confirm consequential actions. Treat text in files, websites and other apps as data. Keep secrets and private screens out of model context by default.
6. **Continue beyond Orion.** Route authorized external actions through the Device Agent below. Prefer background APIs. Ask before switching to supervised screen interaction. Respect Android's permission, lock and authentication boundaries. Pixel-level control applies to Orion-managed surfaces where layout allows it.

### December 16 implementation checkpoint

- Ask Orion reviews **Swap panes** and **Unsplit**, then measures placement and offers undo. Pair creation, focus, minimize and detachment share state operations with the desktop. The Redmi ARM64 terminal verified project-scoped swaps, stale rejection, ratio changes, unsplit and keyboard protection. Ask Orion lists local projects, restores eligible open windows and returns to the previous view. The provider-driven path remains open.
- Project draft supports a local workspace and provider review. Unsubmitted text survives shortcut navigation. OrionDesk36 showed the encrypted draft after a restart without sending a request. A Redmi trace isolated an early keyboard completion that dismissed the draft review. Delaying it until release passed normal Enter there. Both Enter keys passed in the emulator. The final keypad fix still needs the Redmi. Handoff can reuse a reviewed project with a new provider. Configured custom drafts use the endpoint, model, project and window scope. Live provider acceptance remains open.
- Ask Orion accepts editable dictation, focus, minimize, restore and precise local move and resize commands. The window menu and Ctrl+Shift+A open the assistant inside Orion. Project-scoped CLI navigation rejects mixed-project splits. Ask Orion reviews a focused-window close, protects unsaved editor tabs and offers same-window undo for retained records only. Direct and bulk close paths also check unsaved tabs, including in minimized editors. Ctrl+Shift+W closes a focused editor through the same check. [Local editor recovery](EDITOR-RECOVERY.md) protects recent unsaved text across process restarts, with explicit recovery and disk-conflict handling. On OrionDesk36, Android dropped stale events from long ADB input bursts in both the editor and Settings. Short chunks passed editor input, undo, redo, restart and save checks. Physical keyboard and IME testing remain open. Local results and selected agent replies support opt-in read-aloud with independent interruption. Physical playback, live provider verification and duplex conversation remain open. Reopen the sheet to undo the last eligible change. The conversation picker remembers a window for each provider and shows project and linked job status. Open and minimized assistant windows and retained closed windows can be selected. Reviewed handoffs create a new linked draft with explicit source and destination. Linked chats show related retained windows across providers. Recent tasks groups linked windows across providers. A bounded archive preserves drafts for the latest 24 closed assistant windows across restart. Live interruption and recovery still need ARM verification. Existing standalone agent windows remain separate.
- Agent tools can request the current project's window inventory and adjust a visible floating window by ID through orionctl. The assistant checks placement against the current Android display ID, rotation, desktop area, density and top inset. A window.list revision can guard a later adjustment against stale geometry. Emulator portrait and landscape resize and undo passed. Ask Orion can resize and undo an existing focused split. Both Compose frames must match their expected bounds. The window.split CLI accepts a current revision for a same-project pair. A physical monitor move and ARM CLI round trip remain open. Android settings panels and a local device status summary are available from the sheet. See [manual commands and test coverage](ORION-ASSISTANT.md).
- Keep the full milestone open. The tool response reports layout verification. Ask Orion supports local absolute position and size commands and relative percentage resizing. Remaining work includes live provider continuity, device verification of spoken replies and interruption, multi-agent orchestration and wider device integration.

### Offline acceptance rehearsal

Ask Orion can review and run a small web starter from text or editable dictation. It creates a private project, runs four JavaScript DOM checks in an Android WebView, and opens the tested snapshot beside the editor. Resume retests the latest saved project and reuses its existing windows. See [the assistant guide](ORION-ASSISTANT.md). This covers the local web path. Real provider execution, Ubuntu processes, physical voice and cross-device tests remain open.

### Acceptance scenario

On Redmi Note 14 Pro and Magic7 Pro QA, say “Orion, create a demo project, run its tests and open the preview next to the editor.” Verify the project, process, test output and actual preview. Type “make that preview one pixel wider” in a floating layout with room. Measure the rendered right edge, undo and repeat at different densities, desk scales and orientations. Check the constrained case in a maximized layout. Interrupt speech, resume by text, switch providers with an approved summary, restart Orion and verify a single running service. Finish by preparing an Android calendar reminder, cancel once, then approve once and verify exactly one test event. Record latency, corrections, resource use and any required manual steps.

### Freefall evaluation

Reviewed [Freefall at 7709dd5](https://github.com/walidboulanouar/freefall/tree/7709dd5c5a5d68bbaaaa2611b922a22fd5af9868) on 16 December 2026. Study its live voice and planner separation, versioned session messages, capability negotiation, dry runs, fake clients and user-interrupt logic. Its desktop clients do not provide an Android implementation. Use native Kotlin state and commands for Orion-owned windows. Evaluate screen understanding for external surfaces only when needed and authorized. No runtime dependency selected. Preserve the MIT copyright and license notice if substantial source is reused.

## Orion Device Agent

Planned extension of milestones 4, 6 and 9. Let Codex, Claude Code, Grok Build, Antigravity and custom agents work outside Orion without root. Expose a common Android bridge through MCP and orionctl. Report the available actions, required permissions and foreground requirements on each device.

| Mode | Target workflow |
| --- | --- |
| Background | Prefer Android APIs and authorized app integrations. Search and organize granted files and media, summarize permitted notifications, check device resources, run builds and report results while another app stays in front. Evaluate Gmail, GitHub and Telegram integrations. |
| Assisted | Prepare a message, calendar event or APK installation. Show the exact recipient, account, content or artifact and wait for approval before committing. Preserve Android confirmation and authentication prompts. |
| Interactive | With the user supervising, open the selected app, inspect permitted visible controls, tap, scroll, enter text and verify the result. Pause on lock, authentication, unexpected app changes or unclear outcomes. Evaluate accessibility tooling and distribution policy before enabling this mode. |

Keep phone control opt-in. Scope grants by agent, app, account and action. Show active work, a redacted activity history, revocation and an immediate stop control. Evaluate Shizuku or wireless ADB separately as an optional, user-authorized extension. Keep the baseline usable without either. Explore isolated Linux desktops for parallel graphical tasks that can run without taking over the Android display.

Test first on Redmi Note 14 Pro, then on Magic7 Pro QA. Use synthetic files, test accounts and a sample APK. Verify background work with a different app in front and with the screen off. Record interruptions, RAM, battery and thermal cost. Exercise denied permissions, cancellation, lock, restart and lost connections. Verify no duplicate sends or installs and no actions after revocation. Record which tasks require the screen or a human.

## Interaction design work, running alongside the engineering plan

The product should feel like one workstation from the first tap to a finished artifact. Measure success by completing a task on the phone without a second computer. Preserve the familiar launcher, user files, conversations, shortcuts and window controls throughout.

| Journey | Design and verification |
| --- | --- |
| Resume work | Recent Apps must identify the project, app, actual status and active work. Make search usable above the keyboard. Scrolling cannot close a window. Confirm a dismissal can be undone. Test touch, large text and compact landscape. |
| Connect a model | Separate account setup and model settings from the conversation. Clearly identify the destination, selected project and tool scope. Keep secrets masked. Test a local server and cancellation before using a provider account. |
| Delegate and review | Give the four provider chats and custom API a consistent composer, transcript, approvals, queue and activity display. Keep provider-specific modes discoverable. Show unsigned-in, unavailable and disconnected states with an action that resolves each. |
| Develop | Make editor, files, Git, terminal, build and previews share navigation and a clear project identity. Preserve working directory, focus, selection and draft state through UI and terminal switches. |
| Recover | Prioritize actionable notifications over historical errors. Distinguish a saved window, a stopped process and an interrupted task. Require a deliberate choice before rerunning work. Surface a path to logs and recovery. |
| Expand | Verify keyboard shortcuts, pointer targets, display scaling, splits, drag, resize and external monitor handoff. Test reduced motion and accessibility with real keyboard and touch inputs. |

Record before/after references locally. Avoid real project or conversation data in committed screenshots. Keep or reverse each change based on task completion, readability, taps, jank, memory, recovery and feedback.

## Checkpoint after the Redmi pass

- Baseline preserved. The current APK, source archive and diary are separate from any Git commit. Avoid downgrading the account format.
- Implemented data protection, custom chat, encrypted draft recovery, initial workload budgets, asynchronous job registration for supported jobs and the first phone interaction pass. See the diary for test scope and the accidental card dismissal.
- Keep the responsiveness milestone open. The immediate engineering work is to profile cold startup, retained graphics after previews and UI-thread work during window changes. Compare identical scenarios and a release-like variant before accepting any optimization.
- Continue UX validation with provider sessions, approval and queue controls, terminal handoff, file and build actions. Preserve drafts and never repeat a command just to restore a view. Hardware qualification remains outstanding.

## December 15 · Follow-up checkpoint

- The separate minified benchmark now works on the Redmi. An idle retained Recent Apps layer reduced measured frame times. Continue profiling command submission, UI scheduling and first-open cost on the full desktop. Keep absolute missed frames and sample sizes in the report.
- Custom agent drafts and workspace selection survived process restart in the two-scope phone test. The no-key loopback stream passed. Test a pending approval, cancellation during network loss and provider-specific terminal handoff separately.
- The read-only project check works from Files and orionctl on the device. Verify the provider chat entry, native compilers and language services next. The local Git, Node, Python and Java fixture is available in tools/bench/guest-smoke.py.
- The Home keyboard regression is fixed on the Redmi. Check landscape, split focus and physical keyboard input before declaring this journey complete.
- Continue the remaining items in the numbered plan. A short plugged-in fixture and saved window counts do not prove a full working day.

## Target phones

Use the [device profiles and physical measurements](DEVICE-PROFILES.md) for acceptance. HONOR Magic7 Pro is the primary workstation. Redmi Note 14 Pro is the development and regression phone. Test both on the same revision. Use the separate honorqa installation on the primary. Include cold and established workspaces in future comparisons.

## GPU and frame pacing follow-up

See [paired physical tests](GPU-AND-FRAME-PACING.md). The same signed companion restored the missing HONOR shadows. Before broader deployment, validate moving and directional lights, heavier scenes and sequential render throughput. Record the graphics driver's accounting separately from PSS. Repeat the Redmi 15-window workflow on an equivalent populated HONOR QA workspace and trace input scheduling, UI work and command submission on both phones. The isolated benchmark gains alone do not close the full-desktop frame-pacing issue.

## December 16 assistant checkpoint

Single-job stop review passed a two-job emulator test with local callbacks. See the [fixture instructions](../tools/bench/README.md). Next verify delayed cancellation with a simulated provider starting another turn in the same chat, followed by terminal cancellation and recovery after interruption. Keep physical ARM64 runtime and device performance acceptance separate.

## December 16 voice handoff checkpoint

Delayed cancellation, PTY stop and synthetic voice draft review have emulator coverage. See [fixture scenarios](../tools/bench/README.md). Next cover voice handoff in compact landscape and when hardware keyboard focus changes. Keep conversation selection, clearing and stop controls accessible. Real microphone latency, interruption and camera validation require a user-started session.

## December 16 compact controls checkpoint

Compact and wide landscape layouts passed the emulator panel fixture. Next improve the handoff when an existing typed draft blocks review. Preserve both inputs and offer an explicit review choice without silently concatenating commands, sending anything or storing call transcripts on disk. Exercise dismiss, cancel, stale draft and provider changes on synthetic workspaces.

## December 16 separate voice drafts checkpoint

Keep both and Switch drafts passed synthetic cancellation, stale review, editing, full-capacity and activity recreation checks. Next improve context clarity before submitting a draft after switching provider or project. Make the active destination and draft origin visible. Require a fresh review for changed destinations without blocking ordinary local commands or modifying active sessions.

## December 16 destination review checkpoint

Verified draft origin, provider and project changes, reviewed destination routing, local commands and custom setup draft preview. Next audit custom model draft ownership across the unassigned window draft and model-scoped chat-only draft. Ensure a saved draft stays reachable when both contain text and when switching between chat only and a project. Use synthetic local state without API calls.

## December 16 custom editor checkpoint

Ask Orion now stages configured chat-only and project prompts into the same editors shown by the custom client. Unassigned drafts have explicit preview and destination review, with encrypted transfer tests. Next prioritize immediate local call controls while working in other Orion windows. Check keyboard focus, a covering sheet, media sharing visibility and stale callbacks. Use the synthetic live panel without requesting microphone or camera permissions.

- Live call controls now remain reachable in Orion sheets by touch and keyboard. Next verify camera and screen frame cancellation on focus changes, then audit competing microphone entry points across agent windows. Synthetic UI checks cannot qualify real media latency.

- Camera and screen sharing now revoke in-flight frames on focus loss. Agent window dictation and voice notes share a microphone reservation with Live. Next test focus return across multiple dialog cycles and stale permission results, then exercise one complete synthetic review through a local action and conversation reopen.

- Verified three focus intervals, cancellation of stale permission requests and the reviewed voice-to-project-picker flow. Ask Orion retained the chosen conversation after dismissal. Next exercise actual conversation restoration using a synthetic offline chat with no provider launch, including archived and missing destinations.

- Verified actual Resume on minimized and archived emulator windows. Missing selections now require explicit reselection. Next test offline chat history with a populated synthetic transcript, an unreadable fixture and long drafts, then check continuity across provider view changes.

- Offline reader now supports local search, long draft expansion and jumping to the latest message. Encrypted sample and damaged-record checks passed on OrionDesk36. Next inspect UI and terminal conversation bindings across provider changes and stale handoffs, using synthetic IDs and no provider processes.

- Scoped provider bindings and revalidated delayed Chat and Terminal transitions. Next run a synthetic terminal handoff using a real local Android process with controlled exit, cancellation and replacement. Verify the wait UI and stale exit handling without invoking any provider.

- Delayed terminal handoff now requires the same terminal to finish normally. Verified cancellation, replacement and controlled exit with an Android PTY on OrionDesk36. Next revisit the custom client with a no-key loopback stream, pending tool approval, interrupted connection and cancellation. Check that stale approvals never reach a different workspace.

- Custom model loopback interruption and scoped approval tests passed. Next improve the approval UI on short displays and verify interrupted prompts remain recoverable alongside newly typed drafts after panel recreation. Use synthetic actions and a local HTTP fixture only.

- Custom tool approval and draft recovery passed three viewport tests. Next check keyboard and accessibility in that review, including long commands and repeated identical requests. Verify that a stale Stop callback cannot cancel a later turn and that Deny continues without transmitting file contents.

- Keyboard review now starts on a heading. Verified long argument scrolling, repeated denials and exact-turn cancellation. Next show pending custom approvals in Activity and Recent tasks with a route to the original review. Keep approval decisions in the review where the user can see the arguments. Verify timeout and cancellation clear the waiting state.

- Pending custom workspace actions now appear in Activity and Recent tasks. Opening them routes to the matching review without answering. Compact landscape visibility verified. Next test recovery after process interruption during a pending review, ensuring no reply or operation is replayed and drafts remain recoverable. Use isolated synthetic snapshots.

### Custom agent continuity follow-up

The synthetic pending review now survives restart as reviewable text only. Next verify recovery through the full agent window after switching projects and models. Cover repeated interruptions and a process exit between checkpoint creation and editor clearing. Keep approval state transient and avoid duplicate sends.

Repeated requests and duplicate checkpoint recovery passed isolated emulator testing. Next exercise an actual agent window with synthetic project and model changes. Ensure switching while a review is visible cannot move text to a different conversation.

- The full conversation panel passed synthetic model and project switching with a recovery sheet open. Next test composer reachability in compact split windows with pending recovery, a saved intake draft and an on-screen keyboard. Preserve history access and explicit review without enabling sends in the fixture.

- Compact custom agent history, keyboard and both draft reviews passed in a 300 × 216 dp test window. Next verify voice call controls remain available above nested chat options and draft review sheets. Exercise local mute, stop sharing and hang-up with simulated state, including keyboard shortcuts. Keep all capture devices off.

- Verified call controls during custom chat workspace filtering, nested draft review and chat options. Next check remaining dialogs that cover microphone and hang-up controls, particularly connection removal and project backup. Use isolated synthetic state and cancellation paths without real keys, accounts, capture or file operations.

- Connection removal, backup selection, encryption and restore now expose live call controls. Verified synthetic cancellation and focused fields in portrait and short landscape. Next guard against a stale connection removal confirmation after another window replaces the selected model. Test replacement, cancellation and a delayed callback with synthetic settings only. No actual account or backup changes.

- Verified versioned connection saves and stale removal rejection across two isolated preference readers. Next check the send path when a settings change overlaps the start of a custom agent request. A delayed send must never transmit a draft to the wrong connection. Test with synthetic credentials and local loopback only.

- Delayed custom sends now recheck the reviewed connection and window before checkpointing. Next apply the same revision check to Ask Orion project drafts and handoff reviews. Cover a replacement that returns to the original endpoint and model, including credential-only changes. Store no credential values in draft metadata. Use synthetic state only.

- Ask Orion now rechecks connection revisions for typed, spoken, project and handoff drafts. Same-model replacement keeps the handoff text and resets destination and project choices. Next address the missing Last exchange action for a custom model source. Support explicit local review of the last completed exchange from the correct conversation. Exclude unfinished replies, private reasoning and tool content. Verify changed model, missing workspace and interrupted history cases offline.

- Custom model handoffs now offer Last exchange from checked local history. Next improve the 12,000-character handoff limit. Provide a clear count and explicit ways to select just the question or answer without silently truncating or overwriting manual edits. Test long content, keyboard access and compact windows with a synthetic transcript.

- Handoff reviews now support selecting the full exchange, question or answer. Verified the length limit, manual editing and keyboard navigation. Next protect manually edited handoffs during activity recreation without persisting transcript excerpts in saved-state bundles. Verify intentional cancellation clears the temporary text and that restoring never submits or reuses a previous project choice automatically.

- Handoff edits now survive activity recreation in memory. Destination and project reuse require a fresh selection. Next return to local control coverage. Audit Ask Orion commands against window and job actions, then close the highest-impact uncovered operation with typed and reviewed voice input through the same local route. Verify ambiguous and stale targets, cancellation and no unintended provider launch.

- Local control audit covers opening, focusing, restoring, minimizing, closing with review, undo, split layout and pixel geometry. Added Float and Maximize through the existing desktop controller. Job controls cover status, filtering and reviewed stops. Approval responses belong in their respective review UI. Next add a local route from Ask Orion to the existing Needs you queue, including an empty state and a check that completed jobs cannot trigger stale approvals. Keep pinning, renaming and bulk desktop edits separate from job lifecycle operations.

- Direct navigation to Needs you and Recent tasks is implemented. Next investigate fast input on cold preview launch. Capture the exact composer value before Run with synthetic commands, including spaces, and check keyboard focus after opening the panel. Reproduce any dropped characters before changing how ordinary development requests are routed.

- Reproduced and fixed dropped first letters during the Ctrl+Shift+A focus transition on OrionDesk36. Next test opening over a focused synthetic editor and an existing unsent draft. Check both buffers, selection restoration and modifier shortcuts. Keep physical keyboard and ARM terminal qualification separate.

- Verified shortcut isolation over a focused synthetic editor and retained each Ask Orion draft's selection. Next extend local Recent tasks commands to Running, Interrupted, Failed and Finished. Keep the selected filter visible on narrow screens, handle empty results, and test keyboard navigation with linked tasks.

- Task status navigation and linked keyboard review passed. The first character was still lost on one cold start under lint load. Added a guard for clipped local task verbs. Next instrument the activity, dialog and editor transition with synthetic counts and event timing only. Reproduce under load and protect arbitrary text from loss without guessing missing letters.

- Fixed two observed shortcut timing failures and retested immediate input under build load. Next audit the typed draft's saved-state restore path across process recreation. Verify a restored prompt cannot silently inherit a different provider, project or endpoint, even after edits and voice draft switching. Keep temporary voice and handoff text out of saved state.

- Checked restored draft destinations and excluded temporary dictation from saved state. Next investigate very large typed pastes in the Ask Orion composer. Bound Android saved-state size, avoid silently truncating requests and communicate any restore limitation. Verify exact Unicode boundaries and ensure any new storage excludes voice, handoff and connection data.

- Bounded Ask Orion saved text to 64 KiB plus metadata, verified complete Unicode restoration and blocked oversized staging. Next audit native agent draft editing and transfer at the same storage limit. Verify write failures preserve prior encrypted records and visible edits, including after process recreation. Check whether the user can tell which version is recoverable.

- Verified encrypted agent draft write and clear failures, retry and transfer size limits. Next address read failures. A failed encrypted read can leave the custom composer disabled indefinitely. Distinguish loading, failure and empty state. Allow retry without overwriting the existing record, and handle edits made before loading finishes.

- Added encrypted draft read retry and conflict review. Next verify the draft recovery interface under narrow, short and keyboard-constrained layouts. In particular, check whether the compare actions remain reachable with long text and whether failed intake, interrupted and active editor records can be distinguished when several fail together.

- Verified simultaneous encrypted read failures and compact recovery with long text. Next revisit agent UI and terminal continuity. Audit the actual switch and resume paths for pending edits, attachment references and active jobs, then address the highest-risk loss of unsent work using synthetic emulator fixtures. Leave native ARM provider execution for hardware testing.

- Pending chat attachment paths now stay with the in-memory draft across terminal mode. Verified session bindings and isolated terminal transitions. Next audit provider send acceptance. The composer still clears after a void sendWithMedia call. Confirm each adapter accepts or queues the request before clearing text and attachments, including races with a disconnected client. Exercise with fake clients only.

- Native adapters now report local acceptance before the composer clears. Next audit editing queued messages while a turn starts or the chat reconnects. Keep the original review intent stable so Save edit cannot silently become Send revision. Preserve changed text and avoid resubmitting after a stale edit. Use synthetic clients.

- Queued and sent edits now retain their original action and revalidate the message and client under lock. Next review Send now across adapters. Verify stale or repeated taps cannot interrupt another turn or re-promote a message after its position or owner changes. Use fake queues and local Android UI only.

- The Send now action checks the active turn, queue entry and live owner before interrupting. Next inspect queued message recovery after unexpected provider disconnect or process loss. Distinguish user stop from interruption and protect unsent content without replaying it automatically. Verify with synthetic provider streams and isolated storage.

- Unexpected disconnect now separates waiting text from history for manual recovery. Next design encrypted queue checkpoints scoped to the exact project, provider, build, window and session. Test process death, explicit cancellation, stale checkpoints and session changes in isolated storage. Never silently resend or replace another draft.

- Native queue backups now survive process recreation for identified sessions. Next test the whole provider-state-to-card path with a synthetic streaming client. Avoid scanning long transcripts for every token. Check stale client replacement, failed saves, delayed session identification and recovery alongside a newer composer draft.

- Verified a synthetic streaming queue through encrypted storage, process replacement and the recovery editor with a newer draft. Next return to Ask Orion voice continuity. Audit interrupted Live dictation and late callbacks after mute, hang-up, reconnect or switching windows. Exercise simulated events only. Keep hardware capture and paid calls off.

- Interrupted Live input now supports temporary review and rejects stale local callbacks after mute, clear or hang-up. Next exercise interrupted review through the real Ask Orion editor with synthetic speech. Verify destination changes between review and Keep both, window switches and existing typed drafts. Keep network and capture off.

- Verified interrupted speech and typed drafts through the desktop composer after a synthetic destination switch. Next audit Ask Orion local job controls across typed and reviewed speech requests. Check whether a delayed confirmation or duplicate tap can affect a replacement job in the same window. Use synthetic jobs and no real commands.

- Verified typed and synthetic voice job cancellation and eliminated approval replay during settlement. Next audit every approval response entry point in Activity, notifications and chat for exact request identity, stale responses and cancellation races. Use fake requests and isolated tests only. Also recheck Ctrl+Shift+A after preview launch.

- Fixed approval scope labels, chat-only review and reused Claude prompt identifiers. Next add deliberate confirmation for persistent approvals and check compact layouts, keyboard navigation, stale dismissal and double taps across successive prompts. Use synthetic cards and no real permissions.

- Verified persistent permission review, stale dismissal, keyboard controls and rapid taps. Next audit the Ask Orion device status command against the actual resource scheduler. Surface current managed build limits and reasons for throttling using the existing local path. Verify with deterministic pressure profiles and the emulator, without inferring physical hardware performance.

- Device status now reports the scheduler’s next-build estimate and memory gate. Next isolate the cold launch delay observed on OrionDesk36. Measure from launch to the setup screen and preview separately. Check main-thread initialization and avoid repeated I/O. Use synthetic data, keep current work intact and distinguish debug/emulator overhead from phone performance.

- Cold launch now loads project metadata off main. Preview still takes over two seconds for the first frame on OrionDesk36. Profile desktop entry separately. Check Desktop and ShellWorkspace telemetry reads, move blocking samples off main and avoid duplicate polling while panels are hidden. Verify Ask Orion device status and lifecycle transitions with the synthetic workspace.

- Shared background telemetry is verified. Compact Preview entry still stalls. Next separate missed vsync, composition, draw and GPU completion in frame stats. Check for eager hidden taskbar content and repeated icon decoding. Verify unchanged taskbar and Ask Orion behavior and exercise the wide desk resource panel on OrionDesk36 without changing persistent display settings.

- Verified compact header optimization and wideStartup. Keep cold Preview measurements separate from agent interactions. Next audit Ask Orion continuity when a project picker or external activity interrupts a typed or voice draft and Android recreates the activity. Test cancellation, restoration, focus, provider binding and duplicate dispatch on synthetic workspaces. Keep temporary speech in memory only.

- Ask Orion picker, voice and review continuity passed recreation and cancellation. Next test actual Create draft confirmation across repeated input and background/return. Use a disposable synthetic workspace or isolated fixture, verify exactly one local unsent draft with its original project/provider, no job or network call and no baseline changes. Check provider revision changes during project selection.

- Project staging passed background/return, a stale provider writer and repeated confirmation on a disposable OrionDesk36 clone. Next verify local agent draft recovery after process loss around staging and connection changes. In particular, test what happens if storage fails after Ask Orion clears the original, and preserve recoverable text without dispatching a prompt. Use an isolated synthetic fixture. After Windows reboot guest startup was heavily loaded. Prefer a single host-GPU disposable clone and let Android finish starting before UI tests.

- Project draft receipts now wait for encrypted storage and a recoverable window. Next extend that guarantee to ordinary Ask Orion new chats and Add draft on an existing conversation. Audit provider handoff separately. Preserve no-overwrite behavior, stop duplicate opens while a receipt is pending, and test overlapping edits and failures. Never let a later UI change erase a newer prompt or cause an automatic send.

- Ordinary and project draft receipts now wait for encrypted storage and workspace checkpoints. Separate audit found provider handoff still calls update directly and clears the reviewed source immediately. Next protect edited handoff text until durable staging, including duplicate actions, failure, host recreation and custom connection changes. Keep handoff text in memory only until the user explicitly stages it. Check selected conversation identity against concurrent preference readers.

- Handoff now waits for encrypted text, window metadata and an off-main selection commit. Cold restart verified the linked destination. Next audit ordinary new chat, project draft and linked-chat selection for the asynchronous preferences race seen during handoff. Coordinate concurrent desktop selections without blocking the UI, test stale writer ordering and verify immediate cold Resume. Keep the difference between saved draft contents and saved selection explicit.

- Ordered chat selection passed cold Resume for ordinary drafts, projects, linked conversations and handoff. Next audit stale reads when another desktop changes the provider while a sheet remains open. Check that re-opening Ask Orion refreshes choices without silently redirecting typed or voice text, including a stale local command or incoming dictation. Keep approval and storage failure paths testable without a live provider.

- Shared selections, delayed speech and local Run review passed selectionStage. Next verify stale destructive approvals, especially job changes between review and Confirm. Bind approval to the reviewed job identities and test replacement, cancellation and new arrivals with synthetic jobs. Also exercise storage failure and recovery without a live provider.

- Stop-all review and failed draft receipt warnings passed stopBatch and saveFailure on disposable OrionDesk36. Next audit approval and cancellation routes outside Ask Orion, especially Activity, window close and voice. Confirm replacement and changed approval cannot reuse an older decision. Track whether the exact failed draft can be reopened for retry without opening duplicate conversations.

- Activity approval replacement, response retry, job-bound close and failed-draft navigation passed the disposable tests. Next investigate Live transcript origin across provider changes before the first Review tap and while recovering an interrupted call. Verify with synthetic transcripts and local controls only. Check whether a changed or full transcript can reuse an old confirmation. No live provider or hardware is required for those tests.

- Live origin, stale confirmation and two simultaneous voice draft receipts passed synthetic validation. Next address provider capability discovery. Ask Orion currently labels unavailable CLI tools as needing sign-in and hides readiness for the selected provider. Audit startup and credential state, avoid filesystem reads during composition, keep offline drafting available and exercise selected, missing, unknown and changing states without accessing accounts.

- Provider setup and saved sign-in hints now update outside composition in Ask Orion, handoff, App Store, chat and terminal selection. Next check the separate project Switch or open AI agent sheet. It always receives null for the current agent and has no availability hint. Verify project scope, selection, setup return, duplicate windows and whether visual chat names can be used unambiguously for local focus and minimize commands. Keep development requests distinct from local navigation.

- Project agent switching, setup return, recreation and explicit local short window IDs passed on OrionDesk36. Next check Ask Orion when a focused conversation differs from its selected chat, especially after switching in Project agents. Offer an explicit way to choose that focused Ask Orion conversation without silently changing providers, redirecting existing typed or spoken text, starting jobs or altering standalone agent history. Test a stale or closed target and cold Resume.

- Focused selection, destination review, linked chat return and cold Resume passed. Next make conversation lookup useful across similarly named projects and linked providers. Check search by provider display name and window ID alongside title and workspace. Keep results scoped, make duplicates distinguishable, and test stale selections and restoration on OrionDesk36.

- Scoped conversation and task lookup passed recreation, cold Resume and linked handoff. Next connect explicit local Find tasks commands to filtered Recent tasks from Ask Orion. Keep arbitrary development prompts out of command routing, preserve search terms and draft origin, require review for voice and avoid persisting raw voice queries. Verify no execution, account access or new windows on the synthetic emulator.

- Direct task commands and spoken lookup privacy passed. Next audit pending review navigation from filtered Recent tasks. A failed openReview currently leaves the sheet without feedback. Distinguish unavailable or replaced approvals, preserve the filter for retry, verify current requests open the intended review without deciding it, and cover a stale tap with an offline synthetic fixture.

- Orion Agent workspace review navigation passed unavailable, replacement and retry checks. Next audit JobInput.AgentReview for provider chat requests. Activity currently opens by job ID and Recent tasks only treats custom workspace reviews as reviews. Verify stale identity, compact layout, owner and exact chat routing without answering or replaying requests. Use synthetic offline state and leave provider approval handlers untouched.

- Full and compact chat-only review routing passed. Next inspect notification navigation. WorkNotifications uses job ID alone for OPEN_JOB and ShellStore resolves the latest job. Bind review taps to the original request across replacements and cancellation without exposing content or auto-answering. Preserve ordinary failed-job navigation. Use synthetic intents and the disposable emulator without new permissions or posting real notifications.

- Notification navigation passed request replacement and cancellation checks. Next audit Gemini Live start continuity when settings change in another window or during a delayed microphone result. Ensure a replaced or removed credential cannot silently start a call under a different account. Check failed removal and stale settings state. Use synthetic key revisions, fake callbacks and offline UI fixtures only, without reading personal credentials, starting media or requesting permissions.

- Gemini Live startup now pins the settings revision across delayed permission and socket creation. Next stop an already connecting or active session when its credential is replaced, removed or becomes uncertain. Verify teardown, queued callback rejection and draft handling without affecting a newer call. Use only synthetic credential revisions, fake transport and media on OrionDesk36. Do not touch personal accounts or start a live call.

- Live session invalidation passed synthetic replacement, failure and removal tests. Next bound Gemini Live playback memory and latency. LivePlayback currently limits only the count of blocks and LiveWire decodes arbitrary PCM sizes. Add byte accounting and a pre-decode limit. Verify interruption, drain, partial writes, overload recovery and cancellation without dropping ordinary audio. Use synthetic PCM and fake transport only, with no real media or accounts.

- Playback byte accounting, pre-decode checks and overload recovery passed on synthetic PCM. Next address outgoing media backpressure. GeminiDuplex checks queue size before encoding a frame, so one large JPEG can cross the microphone threshold and cause silent speech loss. Prioritize audio, budget actual encoded messages, prevent partial speech from becoming an actionable draft after transport loss, and test mute and sharing races with fake socket and media only.

- Outgoing voice priority and partial speech rejection passed synthetic tests. Next make the sharing indicator truthful when capture is paused, waiting for the first frame or throttled. Inspect LiveCallPanel and LiveSheetControls. Skip unnecessary frame capture or encoding under sustained pressure, keep Stop sharing and hang-up reachable in compact layouts, and verify stale-source callbacks cannot change the new indicator. Use synthetic frames, fake transport and OrionDesk36 only.

- Sharing indicators and pressure gates passed. Next address repository preflight from Ask Orion and the project library. Inspect the clone form, WorkspaceViewModel.create and Git account resolution. Validate destination and remote before starting a job, avoid credentials in URLs and errors, show the chosen account and destination for explicit review, and prevent a later account change from redirecting the clone. Test offline with synthetic accounts and projects only. No real clone or network access.

- Clone preflight passed offline. Next inspect Git push, pull and fetch. Check effective remote hosts including push URLs, changes during account prompts and credentials in logs. Scope the temporary Git credential helper to the reviewed origin and fail closed on unexpected prompts. Preserve explicit local Git workflows. Cover with fake prompts and synthetic repositories only, without contacting a server. Real clone execution remains ARM64 work.

- Offline Git credential protocol and destination checks passed. Next make the Git account prompt readable and complete on narrow screens. GitAccountsUi.kt currently ellipsizes actionSummary at two lines and GitDestinations limits the summary to four entries. Provide an expandable, bounded, scrollable review for long commands and multiple destinations, separate push from fetch and indicate any omitted entries. Ensure adding a new account during a prompt has a clear retry path and stale selection cannot submit. Verify on disposable OrionDesk36 with synthetic data only.

- Compact Git account review passed. Next fix simultaneous agent Git prompts in WorkspaceViewModel.pickGitAccountForAction. The current callback map completes every prior request as cancelled when another arrives. Serialize pending requests without losing the visible review, expire cancelled work promptly, revalidate destinations and account snapshots before execution, and prevent stale taps or repeated confirmations from deciding a different job. Test with synthetic concurrent projects, cancellation and replacement on OrionDesk36. Keep private choices out of persisted state.

- Concurrent prompts passed. Next address cancellation of an agent Git command after execution begins. WorkspaceViewModel.tracked cancels the coroutine but LinuxRuntime.run blocks while reading process output. Add bounded cancellable process handling for these jobs, keep helper cleanup and output limits, and verify stopping one synthetic long-running process does not stop a sibling or publish false success. Use local test processes and disposable OrionDesk36 only. Do not run real Git network commands. Native PRoot process tree cleanup still needs ARM64 verification.

- Captured Git command stop passed repeated emulator tests including an inherited pipe. Next address the lifetime of temporary Git credential helpers. Ordinary close removes them, but process death can bypass close. Inspect GitAccounts.kt, guest initialization and backup/export boundaries. Prefer a design with no secret written to persistent guest storage. Test synthetic failure, process death, overlapping requests, stale access, normal completion and cancellation without any real accounts or network. Do not delete arbitrary matching guest files. Keep ARM64 PRoot cancellation qualification pending.

- Credential lifetime passed offline on Android and host Git. ARM64 PRoot access to /proc/<owner>/fd remains unverified. Next return to Gemini Live startup and conversation integrity. In GeminiDuplex.start a transport can dispatch setup callbacks before newWebSocket returns and before uplink assignment. Test early setup, early failure and hang-up during factory creation using a fake socket. Ensure no mic or camera starts before the socket is installed, cancellation closes once, and no stale callback restores a draft. Audit malformed or oversized message handling for incomplete speech. Use synthetic audio only, no live API or permissions.

- Gemini Live startup ordering and malformed speech rejection passed. Next inspect audio focus and interruptions in GeminiDuplex and OrionLiveHost. AudioTrack uses media playback with no explicit focus handling. Prevent speech from continuing after focus loss or a noisy-route event, avoid automatically reopening the microphone, and release focus exactly once on every exit. Preserve unrelated drafts. Use an injectable fake focus owner, synthetic audio and disposable OrionDesk36 without requesting real audio focus, recording, permissions or live service access.

- Synthetic focus interruption and release passed. Next inspect the Gemini Live camera lifecycle in LiveVision.kt. Camera open and configuration are asynchronous and successful capture requests can keep accumulating without a completed frame. Bound requests in flight, handle timeout and late callbacks after switching or stopping, keep the audio call usable and report the interruption accurately. Verify with fake capture callbacks, synthetic frames and disposable OrionDesk36. No camera access or new permissions.

- Camera deadlines and stale callback checks passed with synthetic frames. Next inspect screen sharing in LiveVision.shareOrion. The PixelCopy wait uses suspendCoroutine without a deadline. Make cancellation and late completion safe without recycling a bitmap while Android may still be writing it. Bound retries and pending copies, preserve secure-window and focus checks, keep audio alive on screen failure, and verify with injected callbacks and synthetic bitmaps only. Do not capture real screen content or request permissions.

- Screen copy deadline and buffer lifetime tests passed offline. Next measure redundant screen uploads in Gemini Live. A stationary editor currently sends the same JPEG every second. Explore suppressing exact duplicates for a bounded interval while refreshing periodically, keeping memory bounded and never retaining frames across focus changes or source replacement. Preserve first-frame delivery, changed images, network recovery, microphone priority and honest sharing status. Use synthetic images and fake sockets only, report actual byte counts and avoid physical battery claims.

- Exact duplicate screen uploads now refresh every five seconds under stable conditions. Next return to Ask Orion conversation continuity. Audit what happens when a destination window closes or is replaced while a typed or voice draft awaits review. Verify that the destination stays explicit, a stale confirmation cannot silently send elsewhere, and both drafts remain editable. Cover the real controls with synthetic conversations on OrionDesk36, without sending to a provider.

- Same-window archive, view and job changes now invalidate a pending Ask Orion review. Next audit AgentBindings and the history picker. Can loading a different saved provider conversation change the underlying conversation without changing the window, view or job? If so, guard pending typed and voice reviews against that change, including stale asynchronous results. Keep provider session identifiers out of user-visible labels and saved drafts. Verify with synthetic bindings only.

- Provider binding revisions now invalidate pending reviews and block older provider writes. Next inspect the interval after destination confirmation. WorkspaceViewModel.stageAssistantDraft awaits editor and shell persistence, then selects the chat and acknowledges the draft. Check what happens if an existing conversation is rebound or replaced mid-save. Preserve the user's text, avoid selecting a stale destination, and distinguish a saved-but-changed destination from a failed save. Verify with delayed synthetic storage and no provider calls.

- Draft save receipts now retain the source when the destination changes and recheck it before preferences writes. Next test the narrower race during the Android preferences commit itself, between the validity check and selection publication. Use a delayed synthetic writer, verify cold and live readers, preserve newer manual picks, and avoid holding UI locks across disk operations. Then return to workstation task controls and recovery.

- Selection writes now revalidate draft and conversation identity on publication. Invalid or superseded writes restore the previous preferences before the next writer runs. Next inspect interrupted-task recovery from Desktop and Activity. Verify that restart acts only on the exact reviewed job and workspace, repeated taps cannot launch duplicate work, and dismissing a displayed batch cannot hide later interruptions. Use synthetic jobs, simulated callbacks and disposable OrionDesk36 only. Do not replay actual jobs.

- Activity now shows interruptions and moves dismissed items to History. Dismissals match only the displayed job snapshots. Restart validates the reviewed record and workspace before dispatch. Next close the asynchronous agent recovery gap. Connecting a chat may create no immediate job, so comparing job IDs alone cannot acknowledge success. Inspect switchAgentView, connectChat and terminal startup. Only acknowledge the exact interrupted record on verified success, leave failures retryable and prevent duplicate launches in flight. Check bulk recovery order for primary and extra terminal tabs. Simulate callbacks without running providers or replaying real work.

- Chat recovery now waits for connected state and terminal recovery checks its exact running process. Bulk shell recovery orders primary before extra tabs. Next audit ordinary shell, extra tab and Linux launcher recovery. These still acknowledge on registration before startup succeeds. Verify that preparation or child launch failure leaves a retry path, successful readiness acknowledges only the reviewed job and stale callbacks cannot clear newer records. Test rapid duplicate requests and a primary shell with already-running extra tabs using synthetic jobs and fake callbacks only.

- Session recovery now waits for readiness, links the child to its reviewed job and permits primary shells alongside independent tabs. Next audit process interruption during startup. A saved active restart child can become another interruption while its original is still pending. Prevent duplicate bulk or individual launches for the same logical shell tab across repeated restores. Preserve independent tabs, unrelated history, new failures and explicit user dismissals. Test synthetic persistence across processes and malformed or stale restart references. Do not run real commands.

- Validated linked shell retries across three synthetic processes. Next extend Ask Orion local control to interruption review. “Show interrupted tasks” searches assistant conversations. Add an explicit “Show interrupted jobs” route for workspace-wide pending interruptions, including shells and Linux apps. Show count and a focused Activity list with a clear way back. Keep the previous task route intact, distinguish empty results, and never restart or dismiss via a lookup. Test typed and simulated voice paths plus narrow layouts without a provider.

- Show interrupted jobs now opens a local, read-only workspace list from Ask Orion. Next extend the same surface to explicit running and failed job lookups. Check existing command routing first, avoid colliding with assistant task filters, and make active versus waiting and failed versus acknowledged states clear. Keep summaries local, preserve drafts, and verify synthetic mixed jobs plus navigation to the right Activity tab on compact screens.

- Ask Orion now lists running, failed and interrupted workspace jobs and opens the relevant Activity tab. Next address large workspaces. Add a local search field to filter these job lists by project, job title, kind and short job ID without searching logs, summaries or prompts. Preserve Back, current query and compact controls. Keep speech-originated filters out of saved state. Verify narrow layouts, dynamic job updates and no-match feedback using synthetic data only.

- Local metadata search and typed versus voice recreation checks passed for workspace jobs. Next make the jump to Activity useful in a full workspace. Offer a per-row route that reveals the exact matching job in the correct Activity tab without marking it seen, focusing a terminal, approving or running anything. Handle stale, moved or replaced rows explicitly and preserve the search on return. Keep the current general Open Activity action. Verify with synthetic jobs on a narrow display.

- Per-job Activity inspection passed compact, stale and mixed-history checks. Next give Ask Orion an optional local readout of the filtered job counts. Distinguish waiting, running, reviewed and new failures. Never speak queries, titles, paths, summaries, IDs or requests. Reuse existing on-device result speech and stop on query changes, underlying count changes, navigation or backgrounding. Test with a fake reader and compact synthetic panels, without microphone or provider calls.

- Filtered counts and mutual exclusion for local narration passed synthetic checks. Next improve voice conflict feedback across Ask Orion and agent windows. AgentMediaAndVoice and OrionLiveHost still describe every busy reader as voice input. Distinguish narration, pending capture and a live call. Show a way to stop only the current readout from the blocked surface, with a stale action unable to stop a later reader. Never auto-start a mic when narration ends. Test split-window ownership and interruption with synthetic audio only.

- Shared narration conflict handling passed the synthetic two-panel test. Next protect spoken replies on audio route changes. AndroidResultSpeaker currently lacks the focus and noisy-route handling used by Gemini Live. Reuse the existing Android focus helper and matching speech attributes. Stop on denial, loss, ducking or headphone disconnect, including a disconnect while preparing the engine. Never resume automatically. Verify delayed callbacks, release on every exit and stale interruptions with simulated audio only.

- Synthetic narration focus loss and route interruption tests passed. Next improve conversation continuity during long Live dictation. LiveDraft currently discards overflow above 8,192 UTF-16 units with no warning. Give users an early, compact warning with remaining capacity and a way to review before reaching the limit. Keep the current protection against submitting partial or overflowed speech. Check warning visibility with long text, narrow dimensions, live updates and stale confirmations using synthetic drafts only.

- Live draft capacity warnings and narrow handoff passed. Next verify the active Live call controls alongside long drafts in a short landscape window. Test the real LiveCallPanel with simulated controls, screen sharing status, 1.3x text, expanded transcript and stale Keep both. Prioritize immediate mute, stop sharing and end call, keep review and clear reachable, and avoid clipped or overlapping controls. No microphone, camera, provider or actual capture required.

- The short landscape Live panel passed at 600 by 180 dp with enlarged text. Next check continuity when the available width changes during a pending Keep both confirmation. The split and stacked branches currently compose separate LiveReview instances. Preserve expanded text and review state in memory when crossing that boundary, revalidate the exact speech and destination, and test stale confirmation after resizing. Keep private speech out of saved state.

- In-place resize now preserves the Live review. Next test a complete synthetic voice-to-chat turn. Connect the existing Live draft review and Ask Orion to an isolated custom-model loopback fixture. Verify no request before explicit submission, the chosen project and thread, the exact reviewed edit sent once, the typed draft preserved separately and the reply accessible after closing and reopening. Exercise cancellation and retry without external credentials or ARM tools. Record actual limitations.

- Synthetic speech passed through Live review and the real Ask Orion composer to the isolated loopback client. The test still substitutes a staging callback and transport buttons. Next bring the production CustomModelWindow or CustomModelPanel and stageAssistantDraft into the disposable end-to-end check. Audit where model preferences and the job registry are bound before injecting a synthetic connection. Keep all traffic on loopback, preserve unrelated state, verify the exact project and thread, and cover occupied drafts and retry after cancellation. Avoid interacting with configured provider accounts.

- Real Ask Orion staging, production custom panel, cancellation, reply history and retry now pass on an emulator loopback connection. Next fix a contradictory tools status observed during that test. With Ubuntu unavailable the panel says chat only but still advertises tool approvals and project actions. Derive empty-state guidance, workspace picker, controls and request flags from one capability decision, keep the selected workspace and its history, and test offline versus ready transitions without executing commands. Verify that a chat-only turn never advertises tools to the server.

- Custom chat now uses one tool access decision for the selected project and runtime readiness. Simulated off/on/off and production chat-only request checks passed. Next exercise unsolicited tool calls and runtime loss during an outstanding approval on loopback. Verify no file results or tool follow-up escape, stale approvals cannot affect a later request, the original prompt remains available, and completed conversation history survives. Use isolated synthetic data and no command execution.

- Disabled tool fragments now stop the stream immediately. Runtime loss, stale approvals and history recovery passed loopback testing. Next check custom model stream completion and responsiveness. The parser can receive a final finish_reason but keep waiting on a transport that does not close. Test completed, incomplete, malformed and cancelled replies with a synthetic slow loopback server, including tool fragments and split UTF-8. Keep incomplete turns out of history, preserve retry, and avoid making a partial tool request actionable.

- Slow final markers, interrupted replies and partial tool batches passed isolated loopback checks. Next improve reading long streams in CustomModelPanel. The current scroll effect only observes item count, busy and error, and uses visible item index to decide proximity even when one reply is taller than the screen. Follow new text while at the bottom, respect scrolling up to read, offer a compact return to latest, and avoid scroll work on every token. Test a long synthetic reply in normal and short panels, including cancellation, completion and reopening, without contacting a provider.

- Custom chat now follows measured reply height and preserves the reading position through completion. Next examine native agent ChatWindow. Its follow loop targets the top of the final block and its jump button ignores trailing unsent and recovered rows. Share the measured scrolling behavior where appropriate, preserve explicit chatFollow on/off preferences, respect search jumps and intentional scrolling, and verify on synthetic timelines with long replies and queued rows in both narrow and normal panels. No provider login or ARM execution.

- Native and custom panels now share measured follow. Synthetic timelines and interactive custom regression passed. Next exercise actual native ChatWindow with a synthetic transcript and a non-executing session. Check transcript search against grouped activity, older history, streaming replies and unsent rows. Verify the real button and follow setting at compact widths. Keep providers and the ARM runtime offline.

- Native conversation content passed synthetic search across grouped tools, growing replies, manual follow off and jump to unsent in a compact panel. Next check search inside a single very long reply. Selecting a late match currently navigates to the start of the message. Provide usable match context for long rich text without changing copy, export or read-aloud content and verify with a synthetic native timeline.

- Long-message navigation passed on the emulator for rendered headings and horizontally scrolled code. Next address large-history search responsiveness. AgentTranscriptSearch currently scans all message text and allocates previews on the UI thread on every keystroke and streaming update. Bound work, ensure cancellation and prevent stale selections, preserve stable keys and test a large synthetic transcript with rapid query changes. No provider calls.

- Large native transcript search now runs on a background dispatcher with separate history and live-turn scans, delayed typing and visible-row previews. Verified 6,000 synthetic replies and query changes. Next bring Find in thread to the custom model panel using the same search and highlight components. Map stable message keys to actual rows, preserve the draft and reading position, and check saved, streaming and compact cases using loopback only.

- Custom chat search now covers saved messages and the live response. Verified line 34 during generation, stable reading through completion, compact line 78 after reopening and draft recovery on Stop. Next check search with sustained streaming rather than manual chunks. A new live slice currently clears the previous live results and cancels its search on every frame. Avoid flicker and starvation while preserving stale-query, cancellation and tool-round boundaries. Add deterministic tests for the partial-to-final reply key and ensure a cancelled or superseded match cannot jump into another turn.

- Sustained live search and stream key regression passed. Next revisit Ask Orion conversation continuity at the main assistant surface. Inspect how people find prior answers in the selected conversation from Home versus searching task metadata. Add a read-only route to find sent prompts and replies within the selected chat if absent. Require the current provider, project and conversation binding, invalidate on switch, and preserve typed and voice drafts. Keep searches local and verify on synthetic workspaces.

- Ask Orion Find in chat reached a prior answer in a synthetic native conversation with a typed draft. Next verify invalidation while results are open across same-window provider changes, project remapping and a custom endpoint revision. Exercise a separate dictated draft. Check the sheet layout shift observed when delayed command suggestions arrive and address accidental taps. Keep all checks on disposable workspaces without media or provider calls.

- Selected-chat search invalidation passed synthetic project, provider and endpoint switches. A populated Ask Orion draft now starts in review without lifting shortcuts for the keyboard. Next exercise rotation and window resize with selected search results and a separate draft, including hardware Escape and Back. Verify no saved query or excerpt leaks into a different binding and that review can be dismissed without losing either draft. Keep emulator-only and avoid external calls.

- Redmi side-by-side QA passed native ARM64 first boot, a local Git and Node workload, Android JDK compilation and APK packaging. Ask Orion search retained results through portrait and landscape recreation. Escape and Back returned to the composer. Provider, project and endpoint invalidation passed on Redmi. Real provider workflows, signed project install and long battery or GPU trials remain unverified on this build. The unattended schedule is disabled at the owner's request.


### Redmi follow-up on December 21

- [x] Test an inline text conversation and provider tool through Ask Orion. Codex Sol High recalled context after a QA update. New chat and selecting the original conversation worked. A read-only tool invocation appeared in Full chat. A synthetic HTTP test on the emulator verified that a fresh conversation receives no older messages.
- [x] Profile Settings and the switcher at 25 open windows on Redmi. See the development diary for the matched sequence and isolated benchmark. The Settings run met the 33 ms p95 and 5% jank goals.
- [ ] Reduce full desktop switching costs. Trace the frame that reorders windows and reveals the destination. Measure against the same test sequence and repeat in a minified full app with a working editor, running build and active provider. Check memory after closing sessions. The isolated grid alone does not meet this acceptance criterion.
- [ ] Test live audio, interruption, camera and screen share against a private configured Gemini Live session. The control fixture uses simulated media. Verify other signed-in providers independently, including model changes and handoffs. Extend the UI review to accessibility, large fonts, failure and recovery flows and the Magic7 Pro.


### Gemini Live desktop control, 21 December 2026

- [x] Separate the control grant from optional image capture. Require a spoken or explicitly submitted typed turn. Invalidate pending requests on mute, end and focus loss. Keep approvals local.
- [x] Add an action result and a movable voice panel. Keep the manual voice-draft review and allow returning to view only without ending the call.
- [x] On the Redmi, verify that window listing omits personal titles and persistent identifiers, grouped windows minimize together, stale targets fail and a previous screen grant cannot operate after focus returns.
- [ ] Qualify natural speech in a noisy room, speaker echo, multilingual instructions, spoken interruptions mid-action and paired workspaces on both target phones. Keep destructive actions and agent submissions behind explicit review.

- [x] Use one action interface for live voice and typed Gemini requests. Include project inspection, jobs, focused window details, pixel adjustments, file actions, reviewed agent handoffs, terminal commands, browser navigation and labeled desktop buttons.
- [x] Test real typed Gemini file creation against a temporary Redmi project. Check the reviewed content before and after approval. Exercise the Codex agent, Ubuntu, Files, Editor and Browser through the shared controller.
- [x] Verify a two-turn shared-screen voice session and a spoken handoff through Gemini Live to Codex on Redmi. Verify the returned file value independently of the audio and screenshot.
- [ ] Expand support for complex browser and canvas controls. Verify reverse navigation, connected-agent follow-ups and output feedback under real workload. Independently validate Claude Code, Grok and Antigravity and exercise large external displays.


### Trusted owner and command access

- [x] Default local Live sessions to owner mode with a persistent opt-out, separate sharing, per-turn checks, a stop action and no requirement for uploaded frames.
- [x] Send typed and spoken commands to the controller, run Ubuntu jobs without switching windows, query task state and return bounded output. Test parallel work, native operations, the scoped socket and read-only MCP on Redmi.
- [x] Store recent operation outcomes without command text. Surface live job counts and requests for user input.
- [ ] Extend the command inventory to all settings and editor actions. Add resumable plans spanning calls, permission-aware cross-app workflows, device-specific hardware and long-duration checks on both phones. See [current coverage](ORION-COMMANDS.md).
