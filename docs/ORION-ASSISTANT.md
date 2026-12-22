# Ask Orion

## Conversation and voice

Orion Agent on Home and the Ask Orion bar now open the same assistant. Choose the provider at the top. In a new conversation, **Send** submits ordinary questions to that provider and streams its answer here. Each new CLI conversation starts in `Projects/Orion Assistant`. **Full chat** opens the same agent window for tools, approvals, settings and terminal handoff. **More** reveals history, readout and handoff options. The custom API uses a chat without project tools on this surface. Set its endpoint in Settings under Accounts.

Use **+** beside the provider to start a new conversation with an empty composer. Sending the first message creates the window. Use **Conversations** to return to an older chat. During an active reply **Stop** targets just that turn, including when a newer request starts before the tap completes. The latest answer stays in view until you scroll back. Tap **Latest reply** to catch up. Open **Full chat** for the full transcript, provider settings and tool details. **Review** opens pending approvals in their original conversation.

**Project draft** is the explicit route for work in another folder. Voice drafts, changed destinations and existing project conversations retain their review path. A failed or canceled connection leaves the message available. Check the transcript before resending after a network interruption.

**Gemini Live** is a separate audio session. Tap **Gemini Live** to start when a key is configured. Android may first request microphone permission. The meter responds to microphone input. Minimize the panel to keep working. Muting the microphone leaves an active share running. Stop sharing separately or end the call. Full control of Orion mode can run spoken instructions directly. For manual review, turn it off in Gemini Live settings before the call.

## Local actions

Open **Ask Orion** from the desktop, choose it from the **Window layout** menu or press **Ctrl+Shift+A** while Orion has focus. Some Android devices route Meta+A to their system assistant. Select a provider for open-ended requests. Choose **Actions** for shortcuts, or type a command and press Enter. Use **Dictate** to capture a draft. On Android the selected speech service may process audio remotely. Speech input requires a working recognition service and the microphone grant. Submitting a draft requires a separate action. Choose **Done** to finish dictation and wait for the final transcript, or **Cancel** to discard it. A partial transcript is only a preview. Sending remains disabled until recognition finishes or is cancelled. A stalled start times out after 10 seconds. Listening requests a final result after 90 seconds, and finishing waits up to 6 seconds. Leaving the activity until it stops or closing the sheet cancels pending dictation.

| Example | Result |
| --- | --- |
| Run web demo | Review a new offline counter project, run its checks and open its source beside the tested page. |
| Resume web demo | Review and retest the last demo project saved on this device. |
| List projects | Browse Orion workspaces and recent folders. Filter by name or ID and tap a result. Enter selects a single remaining match. |
| Switch to project NovaQA | Return to an existing editor, Files window or tested demo preview for that project. An exact unique name or full ID switches directly. Partial or ambiguous names open the picker. |
| Focus Claude Code | Brings an existing window forward. If two or more match, choose one by title, project and ID prefix. |
| Set split to 60/40 | In the focused split, give the top pane 60% in portrait or the left pane 60% in landscape. Also accepts **Set split to 60 percent**. |
| Equal panes | Set the focused pair to 50/50. |
| Swap panes | Review the new top and bottom or left and right titles. Confirm to exchange windows while keeping the divider in place. **Undo swap** reverses it. |
| Unsplit | Review which window will fill the desktop. Its partner stays open behind it. **Restore split** puts the two windows back together. |
| Undo window change | Restore the last assistant adjustment on the same desktop. For a resize or swap, focus either pane of the original pair. After unsplitting, keep the same window in front and both windows open and unchanged in layout. |
| Float this window | Switch to a movable, resizable window before requesting a pixel adjustment. Use **Unsplit** first for a paired pane. |
| Maximize Settings | Bring the existing Settings window forward at full size. **Float Settings** returns to its saved floating bounds. |
| Float Orbit | For titles such as Preview · Orbit demo, a partial project prefix of at least three characters opens a chooser even for a single result. Exact window names take priority. Use **Float window Orbit** to keep a missing target local. |
| Minimize this window | Hides the focused window and its split partner while leaving jobs alone. |
| Close this window | Reviews the focused window, active job count and split effects. Confirm, cancel or minimize instead. |
| Undo close | Reopens the same retained window from the last confirmed close in this sheet if it is still available. |
| Restore Settings | Returns the existing Settings window to the foreground. |
| Switch to Files | Focuses Files or asks which Files window to use. |
| Make this window one pixel wider | Moves the right edge of the focused floating window one desktop pixel. |
| Make this editor one pixel wider | Requires the focused window to be an editor. The same rule applies to active, focused and current. |
| Make editor one pixel wider | When several editors are visible, choose one by project, title and ID prefix. The chooser previews the resulting pixel bounds and explains which windows cannot be resized. For a covered window, **Focus** only brings it forward. Request the change again once you can see it. |
| Minimize this preview | Minimizes the active preview and its split partner. Other previews stay where they are. |
| Move window WINDOW_ID one pixel right | Replace WINDOW_ID with the full window UUID. A stale ID cannot fall back to a matching title. If Orion detects a clipped UUID command, correct it in the input field before continuing. |
| Move the terminal 15 pixels to the left | Moves the visible terminal when it is unambiguous. |
| Increase this window’s width by exactly one pixel | Adjusts the focused floating window using the same local operation. |
| Make the preview 4 dp shorter | Applies a display-density-scaled adjustment. |
| Move this window to 24, 56 px | Places the top left corner at x 24 and y 56 on the usable desktop. For dictation try "Move this window to 24 and 56 pixels". |
| Resize this window to 640 by 800 px | Sets width and height together, keeping the top left corner fixed. |
| Make this window 10 percent wider | Adds 10% of the current width, rounded to the nearest pixel. Also accepts narrower, taller or shorter. |
| Undo window change | Restores the last saved geometry if the window and layout still match. |
| Create Project NovaQA | Opens the project form with the name filled in. Review the starter and Git options before creating. |
| Open Task Manager | Opens the native performance and process view. |
| What needs my attention? | Opens Recent tasks with Needs you selected. **Show pending reviews** and **Show pending approvals** open the same list. It includes other requests for input. Select Review to inspect a workspace action. Opening the list never approves it. |
| Show finished tasks | Open Recent tasks filtered by status. Also try **Show failed tasks**, **Show interrupted tasks** or **Show running tasks**. A linked conversation can have a different status and stays visible for context. |
| Show recent tasks | Opens the unfiltered task history. |
| Device status | Reads device RAM, storage, core count, battery and thermal status plus Orion windows and jobs. |
| Open display settings | Opens the Android display panel. Also supports Android, Wi-Fi, Bluetooth and storage settings. Android handles the actual changes. |

Project switching restores a same-project pair together. When no eligible window exists, Orion opens Files. A terminal, agent, Git window or mixed-project pair stays in place. Use explicit window commands to focus those tools. The return arrow in the window title takes you back to the previous window. Project browsing stays local.

Press Enter or keypad Enter to submit. After a window adjustment the field stays focused for the next hardware keyboard command. For local commands, enter both coordinates or both dimensions with one unit at the end. Use integer pixels or dp. Coordinates may start at zero. Relative pixel adjustments also accept the word "one". The percentage form changes the current size, with the top left corner fixed. The project CLI continues to take relative pixel adjustments. The position is relative to the usable desktop. A maximized, minimized or tiled window must first be made visible and floating. Requests that would force another edge to move are rejected. Undo lasts while the desktop controller is alive. Test with the keyboard open, then dismiss the sheet and measure the window itself.

## An offline development task

Type or dictate "Orion, create a demo project, run its tests and open the preview next to the editor." Review the action before choosing **Create, test and open**. Cancel leaves the project library untouched. Stop during creation allows the current file registration to finish and keeps the new project. The task can also finish testing after you dismiss the sheet. Reopen Ask Orion to inspect the result and choose **Open split view**.

The project contains an editable index.html and a tests.js file. Android WebView runs the page locally with network, file and content access disabled. The four checks exercise the initial count, two button clicks and reset. The preview opens only after a passing run and a check that the saved source matches the tested version. On a narrow screen the source appears above the preview. A wider layout places them side by side.

The preview header reports file changes while the tested page remains visible. Unsaved edits block **Retest**. Save your work, tap **Retest** in the preview and choose **Test and open**. This runs the checks against that specific project even when other demos are open. The window switcher shows a short project identifier for each demo split.

To revisit the latest demo from Ask Orion, use **Resume demo** or type "resume web demo". The original test script must be intact. A failed check leaves the project available for fixes. Resume uses the last registered demo on this installation, including after restart. It does not replay previous commands or create another project.

This workflow runs a bundled web starter on the Android side. It makes no AI requests, initializes no Git account, and exercises no Ubuntu shell or package installation.

## Closing and reopening

Ask Orion checks the focused window again when you confirm. A changed target, job state or split can invalidate the request. If the editor contains unsaved changes in any tab, save them first or choose **Minimize instead**. Closing may end a session. The review does not guarantee that unsaved application state survives.

**Undo** is available only for a retained window. It expires when the sheet closes, another close replaces it, or the retained record changes. It never creates a replacement window, replays a job or restores the original split. The assistant review applies to Ask Orion commands. Direct window controls, the dock, the window switcher and Task Manager check unsaved editor tabs when closing. A batch with any dirty file stays open in full. Choose **Review edits** to return to a dirty tab or **Keep open** to cancel. After saving, request the close again. **Ctrl+Shift+W** closes the focused editor window through this check. Tab-level discard remains a separate explicit action. The editor also keeps [encrypted recovery drafts](EDITOR-RECOVERY.md) for text files. A save in progress or typing immediately before termination may still be lost.

## Read a result or an agent reply aloud

Choose **Last reply** in Ask Orion to preview the selected conversation's last visible answer. The reader skips private thinking blocks, tool results and user messages. It will not go back across an unanswered prompt. If a turn is running, check again after it finishes. In a chat, **Read reply** opens the reader for an individual answer. Review the displayed text before selecting **Read aloud**. Spoken content can include anything in that answer, including code or sensitive details.

Opening the reader does not contact a model. For the custom Orion Agent, the saved response belongs to the specific window, endpoint, model and project. The Android HTTP client can run in chat-only mode while Ubuntu is unavailable. Linux tools remain unavailable until setup completes.

Choose **Read aloud** on a local result such as Device status or a completed window adjustment. Orion requests an installed English voice marked as offline by the Android speech engine. If no suitable voice exists the on-screen result stays available. Playback is opt-in for each result. The app sends the displayed result text to the selected Android speech engine. It does not automatically narrate prompts, agent messages or confirmations.

**Stop reading** interrupts only the narration. Dictating, running a new command, leaving the sheet or stopping the activity releases the reader. Long replies play one segment at a time. Startup has a ten-second timeout. Each segment has a ninety-second playback timeout.

## Existing conversations

**Project draft** appears beside Dictate when there is text in the composer. Tap a project, check the provider, workspace ID and full text, then select **Create draft**. If the keyboard is composing a name, finish the word before pressing Enter. Tap the row to select it directly. Orion opens a separate conversation with the unsent text. For CLI providers, connect when ready, edit the draft and send it yourself. The custom Orion Agent uses its configured endpoint and the chosen workspace. Creating a draft does not submit a turn. A setup screen can show the saved draft while the runtime is unavailable.

Using a shortcut such as **Projects** keeps your unsent composer text when you cancel, switch projects or reopen Ask Orion on the same desktop. A successful **Add draft** or **Create draft** clears the composer. Unsaved composer text belongs to the desktop session. Stage it in a conversation for encrypted storage across application restarts.

An open-ended request still stages a draft with the selected agent. Use **Conversations** to choose between Ask Orion windows for the current provider. Each row shows the window name, project when available, linked job status and whether the window is open, minimized, archived or closed. Search by title or workspace. For example, type **Orbit 3** to find a third chat in the Orbit project. Each word can match either field. Search stays within the current provider or the linked task you opened. It reads only window and workspace metadata. Press Done to hide the keyboard, then choose a result to select it without sending anything.

**Stop job** lets you review a single running Ask Orion job. Choose it from the list or type `stop one job` to open the picker. Check the provider, workspace, state and job ID before confirming. A changed approval request or completed job invalidates the review. Cancel leaves work untouched. Confirming a native chat stop clears its queued messages. Stopping a terminal ends the session. A stop request can take time to finish. **Stop reading** only ends narration. **Stop all** still applies to multiple jobs.

**Recent tasks** groups related assistant windows across providers. Search by provider, title, workspace or window ID. Choose **Needs you**, **Running**, **Interrupted**, **Failed** or **Finished** to filter the displayed job status. Scroll the status row sideways to see more choices. **All** resets the status. When a chat has multiple jobs, its highest priority active job takes precedence, followed by its most recent job when idle.

To filter directly from Ask Orion, type **Find tasks: Claude Orbit** or say **Find running tasks matching Orbit**. You can also specify failed, interrupted, finished or completed tasks, or say **Find pending reviews matching Codex**. Use one line of up to 128 search characters. These explicit searches stay local. **Back** in the header returns to the original draft. Choosing a result never runs a job.

Spoken searches require **Search tasks** confirmation. A typed search survives activity recreation. A spoken search returns to the in-memory draft on recreation, so you can review it again. Android saved state excludes the spoken query.

In **Conversations**, **Linked chats** and **Recent tasks**, combine words with the eight-character window ID shown in the row. Full window IDs also work. If two IDs share the same prefix, the list shows their full IDs. Search stays within the current list and ignores message and draft text.

Search terms and the status must match the same chat. Other chats in its task stay visible with a **Linked** label for context. Android Back clears the search, then the status, then returns to Ask Orion. The Back button in the header returns directly. Picking a row selects a conversation for review. Resume reopens it without replaying any request or approving work.

Orion retains encrypted drafts for up to 24 recently closed Ask Orion windows. Closing more expires the oldest entries. A draft-only window drops out of history on expiry. Windows linked to jobs can still appear through the existing job history after their drafts expire. Ordinary agent windows retain their original close behavior. Draft and layout storage use separate asynchronous writes. Abrupt termination during a save can lose the latest edits.

The picker remembers your choice per provider across restarts and leaves ordinary agent windows alone. If no choice remains, the most recent open assistant window is offered. **Resume** focuses the chosen window. A linked job status describes the shell job and may differ from the progress of a single message. **Add draft** allows an explicit handoff of typed text without automatic submission. When the pending draft is occupied, Resume remains available with an empty input. For custom endpoints, review the draft in the destination chat. Provider selection does not copy conversation history across services.

## Hand off work to another provider

With the Ask Orion input empty, select the source conversation and choose **Hand off**. Choose a different provider, then write a short summary, use the saved window draft or request the last available native chat exchange. The excerpt contains the last sent request and the last visible reply text after it when present. Queued prompts, tool records and thoughts are excluded. Custom endpoint session transcripts are separate and need a manual summary. Check the editable text for secrets and shorten it to at most 12,000 characters. Cancelling discards the review copy.

By default, choose the workspace later. If the original project is available, tap **Use project** to reuse it, then check its name and ID. Changing the destination resets this choice. Custom models accept individual folders and projects only. The whole drive is excluded.

**Create draft** opens a fresh linked window with the reviewed text. It does not send a message, move jobs or transfer authentication. A selected workspace becomes the new conversation's working folder. A configured custom model stores its project draft separately for that endpoint, model and project. Review the draft before sending. Existing drafts stay in place. Use **linked chats** to return to the original conversation or inspect related windows and their linked job status. The link lasts while the windows are retained.

## Project command line

The existing local Orion workspace bridge accepts the following operations from a shell with a valid workspace scope while the desktop is resumed.

    orionctl window.list
    orionctl window.focus WINDOW_ID
    orionctl window.minimize WINDOW_ID
    orionctl window.restore WINDOW_ID
    orionctl window.adjust WINDOW_ID wider 1 --revision REVISION
    orionctl window.split FIRST_ID 60 --revision SPLIT_REVISION
    orionctl window.list

Use a full window ID returned by window.list. Focus and restore bring an existing open window forward, including a minimized window. Minimize hides it. Split panes move as a group. A guest request fails if a pane belongs to a different workspace. The reply reports the target's active and minimized flags from shell state. These operations cannot reopen closed sessions. In Ask Orion, use a title, an app label or a full ID such as “focus window UUID”. Local commands also accept the eight hexadecimal characters displayed in the picker, as in “focus window 12ab34cd”. Include the word “window” before the short ID. Multiple matches open a chooser for navigation. When a matching window is minimized and the prefix is ambiguous, use the full ID for resizing. Guest commands still require full IDs.

Check **placementReady** before moving, resizing, swapping or detaching panes. If the keyboard is visible, the desktop can show a temporary layout. Hide the keyboard or wait for a pending measurement to finish, then read window.list again. A placement request rejected because the keyboard is visible leaves the layout unchanged.

For window.split, first check the split object in window.list. It appears only for a focused visible pair with both panes belonging to the current project. Use its first ID, revision and an integer between minimumPercent and maximumPercent. The first pane is always the top or left pane, regardless of focus. A new split revision is required after a ratio, display or partner change. A request outside the limits leaves both panes unchanged. Orion checks the placement of both frames. Exit 3 means placement was uncertain. Inspect the pair before making another request. This command resizes an existing split.

To swap panes or leave a split use the current **split.active** ID and **split.revision** together. Choose one operation for the requested change.

    orionctl window.swap ACTIVE_ID --revision SPLIT_REVISION
    orionctl window.unsplit ACTIVE_ID --revision SPLIT_REVISION

Swap keeps the same pane focused and the divider in place. Unsplit fills the desktop with the active pane and keeps its partner open behind it. A focus change invalidates the previous active ID. Read window.list again after each operation. Exit 3 means the command was accepted but placement could not be verified. Never replay a swap automatically, since a second swap would reverse the first.

For window.adjust, use the ID and revision from the same floating window in window.list. The revision describes the window ID, saved pixel bounds, workspace dimensions, desk mode, effective display density, Android display ID, rotation and desktop top inset. The host compares it again before applying the change. If the check fails, read window.list and reconsider the intended adjustment. Older callers may omit --revision and accept the current geometry. The revision can repeat when geometry returns to its earlier state. The display ID belongs to the current Android display session. The revision grants no project access.

Window.list includes desktop width and height in pixels, density in pixels per desktop dp, displayId, rotation in Android quarter turns and topInsetPx. Positions are relative to the workspace, below the top bar. After rotating or moving the app to another display, let the layout settle and request a new list. An undo cannot cross a display or work area change. Directions are left, right, up, down, wider, narrower, taller and shorter. The integer range is 1 to 100000, subject to tighter layout limits. The workspace must own the window. Check onScreen and adjustable in window.list before changing bounds. A maximized window can cover floating windows behind it, even if it belongs to another project. A covered window must come forward first. Recheck the list after focusing. A covered undo stays available until the window is visible again, subject to the usual placement checks. The list reports saved layout geometry at the current display scale. An adjustment waits up to 2.5 seconds for the visible floating window to report the expected x, y, width and height in the desktop layer. A verified reply sets `layoutVerified` to true. This confirms Compose placement, not final GPU presentation. Exit 3 means the command was accepted but placement is uncertain. The returned dimensions then describe the request only. Check for a keyboard, a covering window or a display change and inspect the window before doing anything else. If a reply is lost, read the layout before considering a retry. Android settings actions are local UI commands and are not exposed through this API.

## QA

Use the application unit tests for geometry, target selection and draft handling. Run `python tools/bench/test_window_cli.py` to validate CLI requests against a test double. For a UI check, open a floating Settings window in Desk mode. Record the accessibility bounds of the window edges. Adjust with the keyboard visible, dismiss Ask Orion, check the change, reopen Ask Orion and undo. Record all four edges again. Test duplicate window titles, no eligible windows and screen limits. Verify provider switching with synthetic drafts only.

On the Android 16 x86_64 emulator, the debug build offers **Preview desktop UI** when runtime setup fails. This opens Compose without setting the completed flag. Its ARM translation did not run the bundled Ubuntu environment. The full Git, real provider and workspace bridge checks require a compatible ARM64 runtime. See the December 16 entry in the [development diary](DEVELOPMENT-DIARY.md).

## Saved replies and recovery

Orion keeps a local reading copy for agent chat and custom model sessions. New copies use authenticated encryption with Android Keystore. Opening a readable older copy upgrades it in place when storage and the key are available. An unsuccessful upgrade leaves the old plaintext file in place for a later retry. The reading copy is bounded to the newest 500 records and 1,200,000 serialized bytes on save. Individual fields have smaller limits. Long histories and tool outputs may be truncated. Provider sessions, exported Markdown, drafts and project files have separate storage rules.

If a saved conversation cannot be opened, keep its original file. Check that storage and the device key are available. In a custom model chat, choose **Retry opening**. If a completed custom reply could not be saved, keep that window open and choose **Retry save**. This only retries the local write. Closing the window or Android ending the process can lose an unsaved answer. If a native agent reports a save failure, export the conversation while it is still visible. Exported Markdown is readable by anyone with access to its destination.

## Gemini Live

Open **Ask Orion → Gemini Live** to talk. A personal build can import a credential encrypted by this installation's Android Keystore. In-place updates preserve it. Another phone, a fresh installation or clearing app data requires separate provisioning. No microphone, camera, screen or network access starts during import.

To replace or remove a credential, tap the provider at the top of Ask Orion, then **Gemini Live settings → Manage key**. Removal disables automatic reimport. An unconfigured installation can also save its own key from [Google AI Studio](https://aistudio.google.com/apikey). Keys are separate from custom text models. Revoke exposed credentials in AI Studio.

If another window replaces or removes the key, reopen Gemini Live before starting voice. A delayed microphone response cannot start a session with a replacement key. If Orion cannot verify a save or removal, replace or remove the key again. Replacing or removing the key ends any connecting or active call that used it, even if the update fails. Speech already received may appear as a temporary interrupted draft for review. Restart voice manually after verifying the key.

The call panel and sheet show the selected camera or screen and its latest state. **Waiting for frame** means no usable frame is available yet. **Frame queued** means the app queued a frame locally. It does not confirm remote delivery. **Paused** appears when focus or screen protection prevents capture. **Slowed by network** means Orion is skipping frames to protect speech. Choose **Stop sharing** to prevent automatic resumption.

During sharing, Orion reduces oversized images and skips frames when the connection is busy to leave room for speech. If microphone audio cannot be queued or the connection fails, the call stops and Orion discards the incomplete voice draft. Repeat the request in a new call. An existing typed draft is unaffected.

If **Playback overloaded** appears, the call ended because incoming audio or a message exceeded the playback limits. Check the temporary draft for incomplete speech before starting a new call. Orion limits buffered playback to 192,000 bytes, equivalent to four seconds of mono 24 kHz PCM16. This limit includes the block currently being written.

The **Gemini Live** shortcut and **Start voice** in settings request microphone access and open a direct Gemini Live connection. Google receives audio and any visual source you enable. Usage may incur charges. **Mute** suppresses microphone transmission while playback continues. **Share Orion** sends the focused Orion activity at up to one frame per second. Front and rear cameras are separate alternatives. Stop sharing before switching sources. Keep private content out of the shared window. **End call** or leaving the activity ends the session. Full control of Orion mode starts with workspace control enabled on this device. The setting applies when opening a new Live or Type to control session. The call has no earlier coding chat history. Treat this as a personal development build. Use a trusted backend to mint short-lived tokens for a distributed service.

### Taking a voice request into Ask Orion

### Control Orion by voice or text

In **Ask Orion**, choose **Gemini Live** for voice or **Type to control** for a text session without recording or playing audio. The text option copies the current prompt into a separate field. Review it and press Send. Regular Ask Orion still uses the selected provider. With **Full control of Orion** enabled, speak or send immediately when the panel reads **Owner mode**. **Share Orion** is optional and sends screen images. The panel shows task activity. Use **Move down** or **Move up** to uncover another part of the screen. Try “Open Task Manager”, “What windows are open?”, “Put Files beside the editor” or “Show Home”. In voice mode, tap **Type** to send a typed follow-up, or tap the orb to expand the panel and review your transcript.

Gemini can bring up Settings, Files, Editor, Browser, Git, Build & Run, Task Manager, Codex, Claude Code, Grok Build and Antigravity. It reuses the most recent matching window. A new coding agent opens its project picker. Gemini can focus, minimize, maximize, float or pair open windows. A list request returns counts of open windows, active jobs and jobs awaiting input, plus up to 80 recent window types, layout states and temporary handles. Shared images may show sensitive information, including the contents of a newly focused window. Keep confidential work off screen.

**Stop control** disables new tool requests. It leaves any audio, sharing and jobs already started running. Stop sharing separately and use Activity to stop specific jobs. Muting suspends the current grant. Unmuting restores control if you left it enabled. After a focus loss use **Enable control** again. Leaving the activity ends Live.

**To opt out**, open the provider menu in Ask Orion, choose Gemini Live settings and turn off **Full control of Orion**. Future calls then start with control off. Tapping Enable control permits reviewed actions. Project processes and MCP clients cannot turn on owner mode.

Use trusted mode only with projects you trust. Workspace tools can send file contents, project metadata, terminal output and agent replies to Gemini. Build scripts, dependencies and coding agents can access files and the network under their own runtime permissions. Automated filtering cannot identify every credential or side effect. Read [the command reference](ORION-COMMANDS.md) before using an unfamiliar project.

#### Workspace actions

Both input modes use the same tools. With control on, Gemini can inspect recent job state, active project, unsaved document count, browser host and loading state, terminal and agent activity and the labels of supported controls. It can list projects, browse directories, search filenames, open files in Editor, and adjust visible floating windows by pixels in Desk layout. Filename search examines at most 4,000 entries and returns up to 40 hits. Say the project name if a project window is not focused.

In owner mode, supported routine tasks run directly. For reviewed actions, **Approve once** authorizes one displayed request. Check the exact target, text and command. Tap **Cancel** to decline. The countdown shows how much of the 45-second review period remains. An operation already launched, such as a command or coding-agent job, can continue after the call. Check Activity before trying again.

- “Create a project called WeatherLab.” This creates an empty folder under Projects. “Open WeatherLab and find files named forecast.”
- “Create forecast.txt in WeatherLab with the text Sunny.” Direct reads send at most 4,000 characters in owner mode. Reviewed mode permits up to 6,000. Replacement rewrites a whole file. Close open editor tabs before replacing or trashing a file. Trash uses Orion’s existing recovery folder. Hidden paths, symbolic links and selected credential files are excluded. These checks cannot identify every secret.
- “Run pwd in WeatherLab.” Each command gets a fresh Ubuntu terminal and a tracked job. Owner mode runs it in the background. From Home the default folder is Projects/Orion Assistant. Commands can access the drive and network. To send a single line to the focused interactive Ubuntu terminal, name that terminal explicitly. Input is refused if output changed during review.
- “Delegate to Codex in WeatherLab. Read forecast.txt and explain the file.” The chosen provider opens a new chat with its existing permissions. Provider approvals still require your review. Orion requests GPT-6.2 Sol High and declines a handoff if that combination is unavailable. In owner mode, ask for the result or send a follow-up in that chat while the same control session is active.
- “Open https://example.com in Browser.” The browser accepts HTTPS and local development URLs. Go back, forward, reload, or scroll the focused page. Check page status separately after navigation.
- “Press Files.” Orion can invoke a unique enabled button by its exact label in the desktop’s Compose UI. The control must retain its identity and position through review. Unlabeled artwork, web page DOM controls, approval sheets and protected actions are outside this path.

In a live call, **Clear** resets the local transcript. Speak a request, then tap **End & review in Ask Orion** to end the call and put the captured words in the regular composer. Review and edit the text before submitting. This never runs a command automatically. Only microphone transcription is included. Gemini replies are excluded. Close open panels before transferring. If a draft already exists, choose **Keep both** to end the call and open a separate voice draft. **Cancel** keeps the call going and leaves the draft untouched. Ordinary **End call** discards the local transcript.

If the call disconnects unexpectedly, the last input transcript can stay on screen as a temporary draft. **Review in Ask Orion** lets you inspect and edit it. **Discard** removes it. Resolve the draft before starting another call. It may be incomplete and is cleared when the activity stops or is recreated. Muting and clearing invalidate pending local transcription callbacks. No speech is submitted automatically. Very long requests require clearing the transcript and repeating the request so truncated instructions cannot be staged.

Use **Switch drafts** in Ask Orion to move between the two editors. Each retains its own edits. Check the selected provider and conversation before submitting. If the draft, transcription or destination changes before confirmation, review the request again. With both editors occupied, clear one before transferring a third request. The two drafts survive activity recreation. Voice drafts are memory-only and are lost on process termination.

Tap the transcript to expand and scroll it, then tap it again to collapse. When a transfer is blocked, guidance appears above the transcript. The call continues until you end it or a transfer succeeds.

During a live call use **Ctrl+Shift+L** to focus **Mute** or **Unmute**. Press Enter to toggle it. From that button, Tab moves to **End call**. The shortcut is active only while a call is live. Wider windows put the sharing and audio controls in the same row. In compact layouts sharing stays above the scrolling transcript so the end, review and clear controls remain accessible.

### Draft destinations

Ask Orion shows where each typed or spoken draft started. If the provider, model, custom endpoint, conversation or workspace changes, review the selected destination before opening an agent draft. **Run** opens a new chat for an open-ended request. **Add draft** targets the selected chat when its composer is empty. **Project draft** has a separate workspace review. Local commands still use their normal controls.

**Cancel** returns to the original text. **Open draft** stages the prompt for editing. If the custom model still needs setup, **Preview draft** shows the unsent text on the setup screen. After connecting, choose **Bring saved draft into this chat**, check the destination and text, then tap **Move draft**. A typed draft restored after process loss requires destination review because its previous selection is unknown.

### Custom model drafts

Each window keeps a separate editor for every combination of endpoint, model and workspace. **Chat only** has its own editor. Ask Orion opens a configured model draft in the corresponding editor. Requests created before setup stay unassigned to a model until you move them.

If the chat already contains text, use **Preview saved draft** to read and select the unassigned text. Both drafts remain separate. You can close the preview, finish editing the current message, or switch workspaces. Move is available only when the destination is empty and idle. Orion keeps the unassigned text until the destination copy is saved. Moving never sends a message.

### Live controls in sheets

During a Gemini Live call, open Ask Orion or another Orion sheet. Use Ctrl+Shift+L to focus Mute, Enter to toggle it, or Tab then Enter to end the call. Stop sharing leaves audio running. Both screen and camera sharing pause when the main Orion window loses focus. Use Stop sharing if you do not want capture to resume when focus returns. Frames already queued for transmission cannot be recalled. A live call, even muted, reserves the microphone across Orion agent windows. Finish any active dictation or voice note before starting a call.

### Restoring a chat during setup

**Resume** restores the selected conversation window. If the selected window is gone, use **Conversations** to choose another one. While a coding agent or Linux is unavailable, a chat window offers **Saved chat**. It shows the unsent draft separately from locally saved messages. Select text to copy it, or use **Back to setup** to return. This view cannot send prompts or start the agent. A chat may have a draft without any saved messages.

In **Saved chat**, use **Find** to filter saved user messages and replies. Search ignores case and excludes unsent drafts, queued messages and hidden reasoning. **Done** restores the conversation. Use **Latest** to jump to the final reply or **Top** to return to the beginning. Long drafts have **Show full draft** and **Collapse draft** controls.

### Chat and Terminal continuity

The session belongs to its provider, window, workspace and installed or source build. Switching views reuses the provider session ID when one is available. Let the current reply finish and handle pending approvals first. If the workspace changes while history loads, open **Conversations** again. Sessions saved by older versions remain readable under their original provider and window key. New writes also record the workspace and build.

If a terminal is still running when you choose **Chat**, finish the current turn and exit the CLI normally. **Cancel switch** keeps the terminal running. Stopping a job, an unexpected exit or a replacement terminal cancels the pending switch. Choose Chat again when you are ready. If Orion cannot identify the session, select it in Conversations.

Unsent attachment selections stay with the Chat draft when switching to Terminal and back in the same running app. Terminal receives no files automatically. The selections are specific to that window, provider, workspace root and build. Select files again after an app process restart. If a selected path is missing or unreadable, Orion keeps the draft and asks you to remove or reattach the file. A matching filename elsewhere in the project cannot substitute for it.

### Custom model requests and approvals

Every tool call needs its own decision, even when two requests look identical. Leaving the original workspace invalidates a pending approval. A cancelled or interrupted turn keeps the previous completed history. The request returns to an empty draft when the panel is available. If you started a different draft, the previous request appears separately for copying. This recovery is held in memory until staged. It cannot survive process death on its own. Check the project before resending because previously approved actions may have completed.

### Review a workspace action

When Orion Agent requests a tool, the review uses the chat window. It shows the project, model, server, arguments and original request. **Deny** declines this call and lets the conversation continue. **Stop** cancels the turn. **Allow once** applies only to the displayed call. On a short landscape screen these controls appear beside the details. Long details scroll independently.

If a request fails while you are writing the next one, **Previous request** keeps the two texts separate. Copy the previous text, or save your newer draft elsewhere and empty the editor to reveal **Restore request**. Restoration does not send anything.

Each new review starts with keyboard focus on its heading. Page Up, Page Down, Home and End move through the details. From the heading, Tab moves through **Deny**, **Stop** and **Allow once**. Shift+Tab moves back. Enter activates a focused button. The next request starts on its own heading even if its arguments match the previous request.

### Finding a pending Orion Agent review

Open Activity and select **Review action**, or open Ask Orion, choose **Recent tasks**, filter by **Needs you** and select **Review**. Either route opens the original workspace action. Opening a review never sends a decision. Check the project and arguments before choosing Deny, Stop or Allow once. Direct Orion Agent windows also appear in Recent tasks while a workspace review is pending.

### Interrupted custom requests

Orion saves the outgoing text in an encrypted file before contacting a custom model. If Android ends the process while a tool decision is pending, return to the original agent window with the same project, endpoint and model. Choose **Review interrupted request**. Check the project for actions that already completed. **Move draft** becomes available when the editor is empty. It moves text only. Review and send manually. Closing the sheet keeps both drafts.

Recovery requires the interrupted job and its saved text to still be present. Ordinary completion, Stop and handled errors retire the checkpoint. Restart clears pending approvals. Orion never repeats a tool call or resumes a pending decision from this file.

When multiple interrupted requests are available, **Next** cycles through them. The counter shows which request will open for review. If Android exited before the editor cleared, **Keep one copy** appears only for an exact text match in the original conversation. It saves the editor before removing the duplicate checkpoint. A different draft, even one with extra whitespace, stays separate.

In short or narrow custom agent windows, use **Drafts** to review interrupted requests and saved text. **Chat options** also contains workspace selection, tool status, model settings and CLI accounts. The editor scrolls after two visible lines in compact mode.

In a custom agent chat, **Change workspace** filters projects by name or ID. Enter selects a single matching project when the filter contains text. During a call, Ctrl+Shift+L focuses the microphone button even from the filter. Press Enter to toggle mute, or Tab then Enter to end the call.

If another window changes a model connection, an open removal confirmation closes. A settings editor that still holds edits for the older connection requires **Reload connection** before saving. Copy any edits you want to keep first. The removal sheet names the saved model and keeps local conversation history.

When sending a custom model request, Orion checks the exact saved connection version and workspace again before starting. A settings change that wins the race leaves the unsent draft in its original conversation. A request that starts first can finish or be stopped before replacing the connection. Other conversations using the same saved connection can still run concurrently.

Ask Orion checks the saved connection version when reviewing typed, spoken and project drafts. Saving the same model again can invalidate an older review. In a handoff, choose **Review new connection** and select the destination again. Your text stays in the editor. Select **Use project** again if the new chat should use the original workspace. Creating a handoff still only stages a draft.

For a handoff from a custom model, choose **Last exchange** to preview the last completed question and answer saved locally for that model, window and workspace. Review and edit the text before creating the linked draft. Orion skips unfinished questions, tool notices and hidden reasoning. An unavailable workspace or changed connection requires returning to the original source or writing your own summary.

After selecting **Last exchange**, use **Both**, **Question only** or **Answer only** to choose the exact text for a handoff. The counter shows how much of the 12,000-character limit is used. If the text exceeds the limit, choose a shorter part or edit the draft. Manual edits hide the part controls to protect your changes. Tab and Shift+Tab move between controls. Enter in the editor still inserts a line break.

During an Android activity restart, an open handoff keeps your edits in memory. Choose the destination again and reselect the project if needed. Cancelling the review clears its temporary text. Android process death discards it. The handoff is not a saved conversation until you create the draft.

**Resume typing** keeps the caret or selection with each unsent typed or voice draft while Orion stays in memory. Select a phrase, dismiss Ask Orion, and reopen it with Ctrl+Shift+A. Typing replaces the selected phrase. Switching between drafts keeps their selections separate. Android process restart can reset the caret.

**Voice draft · memory only** means the unsent draft can survive activity recreation but will be lost if Android ends the process. Adding dictation to typed text makes the entire draft temporary until cleared. This avoids restoring a partial instruction. A separate typed draft kept alongside a Live draft remains eligible for Android restoration. Check its destination before staging it again.

**Large drafts.** Android can restore up to 32,768 UTF-16 units of typed Ask Orion text. Most characters count as one unit and some emoji count as two. A larger draft stays intact in memory. Save a copy before leaving the app. After process loss Orion reports that it could not restore the draft and leaves the field empty. Above the agent storage limit of 400,000 units, shorten the text to enable Run, Add draft and Project draft. Voice drafts remain memory-only at every size.

**Retry save** appears when Orion cannot save an agent draft or clear its encrypted copy. Leave the window open. Retry saves the current edit locally without sending it. If the warning persists, copy your text before closing. Reopening can bring back the last successful save. Above 400,000 UTF-16 units the draft stays in memory. Shorten it to resume saving.

**Retry** next to Chat draft, Incoming draft or Interrupted request reads that encrypted copy again. Compact windows list incoming drafts and interrupted requests under **Drafts**. While a draft is unreadable, new edits stay in memory. If the recovered copy differs, choose **Compare** and switch between **Saved copy** and **Current edits**. The keep button applies to the visible version. Copy any text you want from the other version before choosing **Keep saved copy** or **Keep current edits**. Cancel leaves the choice open. Neither choice sends a message.

**Chat submission.** Orion clears the composer and pending attachments after the local chat adapter accepts or queues the request. Delivery to the remote service can still fail later. If the chat disconnects before acceptance, the composer remains available. A revision that cannot be staged over an existing draft stays open. Editor and error handoffs only target the same project.

**Editing a queued message.** Save edit only changes the original queued message. If the queue advances or the chat changes while you type, Use as draft keeps the new text in an empty composer for review. An existing draft or attachments stay untouched. Edits restored after Android process loss are draft-only. Edits longer than 32,768 UTF-16 units stay in memory only.

**Send now** moves a waiting message to the front and asks the provider to interrupt the current reply. The selected message says **Up next** while the switch is pending. The other messages keep their order. If the reply or message has changed, Orion asks you to check the queue again. The button stays in place while disabled.

If a provider disconnects, check the bottom of the chat for Unsent cards before reconnecting or leaving. Choose Recover text and Use as draft to keep one message in an empty composer. Copy other messages first. Review file references and reattach media manually. Once the provider identifies the session, Orion also saves an encrypted copy of waiting text on this device. Reopen that same chat to see Queue backup cards. Check history first because a sudden exit can leave the last backup behind even after a message started. Recover text stages a draft only. Dismiss removes the backup. Stop clears the current queue and leaves previously recovered cards alone. Backups are asynchronous and limited to 400,000 encoded characters. Before session identification, recovery is in memory only.

If the queue backup cannot be saved, keep the chat open and copy important waiting text first. Use **Retry queue backup** after freeing storage or reducing the queue. Retrying saves the latest local snapshot without sending a message.

Before choosing **Keep both**, check the conversation shown under **Review for**. If the editor, draft, conversation or agent build changes, review again. Use **Switch drafts** in Ask Orion to move between your saved text and temporary voice draft. Each retains its own starting destination.

If multiple Grok or Antigravity approvals arrive together, the job notification tracks the oldest pending one. Answering a different prompt inside chat leaves the first one pending. Stop confirmations expire when the job passes through another approval, even if it returns to Running. Select the job again to review its current state.

When a provider does not offer an unambiguous pair of one-time choices, Activity shows **Review in chat** and the notification only opens the conversation. Check the scope on the chat card. **Always allow** may grant future requests. On narrow windows those options are under **More approval options**. Orion cancels requests with missing or duplicate option IDs.

**Always allow**, **Always deny** and provider-specific approval options open a separate review with the request details. Cancel or press Escape to leave the request unanswered. Tab moves to Cancel before the confirmation button. One-time options remain direct. The next card ignores extra taps during Android’s double-tap interval. In a short window the header shows the current request title and queue position. Use Details to inspect the full request.

Ask **Device status** or **Show build budget** for the current hardware profile and an estimate of worker count and maximum JVM heap for one more managed Gradle build. The estimate includes current jobs and visible previews. If the heap budget falls below 512 MiB, Orion reports the APK memory block. Free RAM and check again. The actual launch resamples conditions. This local check runs no build, changes no limits and does not verify SDK readiness.

## Switch agents in one project

In a project chat, tap the provider or choose **Window layout** and **Project agents**. Select a provider to see existing sessions in that project. Choosing a chat or terminal brings it forward without starting another session. Use **New chat** for a separate conversation. **Agent setup** shows installation and sign-in status. Back returns to the project list of sessions. Switching windows leaves the provider histories separate.

If another Ask Orion conversation is in front, open Ask Orion and choose **Use focused chat** to select it. Check the provider, title, workspace and short ID first. Switching windows alone keeps your previous selection. Existing typed and voice drafts retain their original destination for review. Choosing a chat sends nothing.

## When a workspace review changes

Activity and Recent tasks check that an Orion Agent workspace request still belongs to the same job, chat and workspace. If the request changed, select the current review to read its details. If it is unavailable, check the job status. Recent tasks keeps your search and status filter. Opening a review leaves the decision to you.

When an agent needs a decision that only its own chat supports, choose **Review in chat** in Activity or Recent tasks. Orion checks the current request and opens its owning chat. A standalone chat appears in Recent tasks while it needs this review. Its history remains separate. If the chat switched to Terminal, changed workspace or closed, return to the original chat to check its status.

A notification for a pending request opens only that request. If it has been canceled or replaced, check **Activity** for the current status. Older job-only alerts can still open failed jobs. Tapping a notification to open it does not answer the request.

### Cloning from New project

Open New project from Ask Orion or the project library. Enter a project name and an HTTPS repository URL without embedded credentials, query parameters or fragments. Review the new project name and repository, then select a saved HTTPS account matching the host and port, add one, or explicitly use Ubuntu’s local Git configuration. The local option trusts the guest’s existing configuration and helpers. For SSH use the terminal.

Remember for this project links the reviewed account after success and sets its author details in the clone. Turn it off for a one-time selection. If the selected account changes before submission, select again. If Android recreates the form and discards the URL, paste it again or choose Use a starter instead. No clone starts until you confirm Clone project.

### Saved Git tokens

Orion uses Git’s credential protocol to supply a saved HTTPS token only for the configured host and port. Redirects are disabled when using that token. If the destination moved, use its current URL. A remote or account change during a prompt requires another attempt. Local Git configuration and SSH use their own authentication mechanisms. Orion unlinks an empty private cache file before writing a short-lived token. The helper reads it via a process descriptor and checks the request identifier. No token-bearing script is created in the guest. Normal completion closes the descriptor and process exit releases it automatically. This is file-backed storage and does not guarantee secure erasure. Only use saved accounts with trusted workspace code. The guest does not isolate concurrent processes belonging to the same user.

### Reviewing Git requests

In the Git account sheet, choose Review details to read a long command and scroll through the configured push or fetch destinations. Back returns to account selection. Git can use a subset of these remotes or a destination named directly in the command. The review shows up to 64 configured entries, 2,048 characters per URL and 8,192 command characters. Omitted material is marked. Inspect the full command and git remote -v before proceeding if details are unclear.

Select an account and confirm Use account. Agent prompts start with Remember off. If you add an account, select it when it appears. An account replaced while selected requires a fresh selection. Local config also requires confirmation.

### Concurrent Git reviews

Git account requests appear in arrival order. The header shows how many requests are waiting. Confirm or cancel the current project to move on. Each new sheet starts with its own selection and Remember setting. Stopping a job while it waits removes its request. Pending reviews and answers stay in memory and are never replayed on restart.

### Stopping Git work

Stopping a tracked agent Git command cancels a pending launch or closes its running process session. Other projects keep their own sessions. A stopped job can already have changed files or sent data to a remote. Check repository status and the remote before retrying. Orion does not automatically retry a command when launch status is uncertain.

### Gemini Live connection and speech integrity

Orion waits for the socket and the provider’s setup acknowledgment before starting audio or sharing. If the connection fails, playback overflows, or a speech message is invalid, Orion discards incomplete speech. It does not send the fragment to a coding agent. Your existing composer text remains separate.

### Audio interruptions

Gemini Live waits for Android audio focus before starting the microphone, playback or selected sharing source. If Android denies focus, another app takes it, or Android reports an audio output disconnect, Orion ends the session and drops incomplete speech. Your existing typed draft stays separate. Start a new call when ready. Restoring audio focus alone never reopens the microphone.

### Camera sharing interruptions

Gemini Live requests one camera frame at a time. If opening or configuring the camera exceeds eight seconds per step, or a requested frame takes over five seconds, Orion stops camera sharing and explains why. You can continue speaking and reselect the camera. Network throttling skips new requests without starting a frame timeout.

### Screen sharing interruptions

Orion pauses screen sharing when its window loses focus or is protected. A copy that takes over five seconds or three consecutive copy errors stop screen sharing while voice stays available. Select Screen again to retry. If Android is still finishing two previous copies, Orion waits for capacity by declining additional sharing requests. If neither callback ever arrives, restart Orion after saving your work.

### Static screens during Live calls

When the shared Orion screen stays identical, Orion waits at least five seconds between duplicate uploads. The next changed sample can go out immediately. Even a blinking cursor can change the image. “Screen sharing” indicates that sharing is active and a frame has been queued locally. It does not confirm delivery. Losing focus, switching sources or encountering network pressure clears the previous image. Camera feeds keep their normal cadence.

### Reviewing a chat after it closes

If a conversation closes during review, **Open draft** becomes unavailable. Cancel to keep editing. The selected chat shows **Archived** if you can still reopen it. Check the destination again before adding a draft. A changed chat view or terminal job also requires a fresh review. Renaming, scrolling or minimizing alone does not interrupt review.

### When the provider conversation changes

An agent window can learn or switch its provider conversation while you edit. If this happens during review, cancel and review again, even when the window title stays the same. You can switch drafts to check both texts. The provider session identifier stays out of the review and restored editor text.

### If a chat changes during saving

“Draft saved, but the conversation changed” means Orion confirmed the destination copy and kept the source text in Ask Orion. Check Conversations before staging another copy. Editing the retained text clears the warning and leaves the saved copy alone. “Save unconfirmed” means Orion could not confirm durable storage. Check the destination before retrying in either case. Neither message indicates that a prompt was sent.

### Reviewing interrupted work

Choose **Review** on the desktop to see interrupted jobs in Activity under **Attention**. Use **Open** to inspect one first. Supported jobs offer **Restart** or **Re-run**. This starts fresh work. Orion does not replay a previous prompt. **Dismiss** moves the interrupted jobs counted by that button into **History**. New interruptions remain visible. If Orion reports a changed job or workspace, inspect the latest record before trying again.

### Reconnecting an interrupted agent

Restart opens the agent without sending your previous message. For chat, Orion waits up to a minute for the selected client to report a connection. If the connection ends or times out, the interruption stays available for another attempt. Changing to Terminal cancels the chat recovery check. Terminal recovery checks that the new terminal process is running and belongs to the reviewed project and agent. This cannot verify account sign-in. When restarting multiple shell tabs, Orion starts the main shell first.

### Restarting a shell or Linux launcher

An interrupted shell stays under Attention until its new terminal process is running. You can restore a main shell alongside an existing extra tab. Restarting the same tab again while it starts is blocked. Linux web launchers wait for a local preview address. Graphical launchers wait for the display socket. These checks indicate startup progress and do not guarantee a fully loaded page or rendered desktop. If startup fails, inspect the newer failure before retrying the original interruption.

### If Orion closes again during a restart

When a restored shell or Linux app is interrupted again before it finishes starting, Activity keeps the newest linked interruption under Attention. Earlier interrupted attempts remain in History. Separate tabs and failed attempts stay visible. Restarting a related attempt while one is already running is blocked. Restoring a snapshot never launches the jobs automatically.

### Find interrupted jobs from Ask Orion

Type **Show interrupted jobs** or dictate it and choose **Show jobs** during review. The list includes pending interruptions across all workspaces, including shell tabs and Linux apps. The newest appears first. **Back** keeps your original text available for editing. **Open Activity** takes you to the recovery controls. Looking up the list never sends a message, restarts work or dismisses an interruption. **Show interrupted tasks** still searches assistant conversations.

### Find active work and failures across projects

**Show running jobs** lists active jobs, including those waiting for input or stopping. **Open Activity** goes to Running. **Show failed jobs** lists both new and reviewed failures. Open Activity goes to Attention if any failure needs review, otherwise to History. The list alone does not mark failures seen.

Both commands work locally. Choose **Show jobs** to confirm a dictated lookup. Use **Back** to edit the original text. For assistant conversation history, use **Show running tasks** or **Show failed tasks**.

### Search workspace jobs

Try **Find running jobs matching Orbit server** or **Find failed jobs matching build**. The same syntax works for interrupted jobs. Search by project, title, job kind or the displayed job ID. Words can match separate fields. Search ignores job summaries, logs and prompts. It stays on the device.

The count changes as jobs start and stop. Edit the filter to refine it or clear it to see the full list. With the keyboard hidden, Android Back clears the filter first. The header Back button goes straight to the original draft. A typed filter survives activity recreation. A dictated lookup returns to the memory-only voice editor instead. Open Activity selects the relevant tab and shows its full list.

### Inspect a job from search

Tap a job in Ask Orion to see it first in a read-only Activity tab. A running job awaiting input opens in Running. Unreviewed failures and interruptions open in Attention. Reviewed failures open in History. Switch tabs and tap Details to inspect another job. Back to jobs and Android Back return to your previous search. Open Activity remains the separate route for taking action.

The selection lasts only while inspecting. Progress can update the summary. A changed request, different owner or moved project invalidates the selection. Select again from the refreshed results. Inspection never resumes work, changes focus to a job window or acknowledges a request.

### Hear workload counts

Choose Read counts in a workspace job list to hear the matching totals using an installed offline English voice. Running separates active work, waiting for input and stopping. Failed distinguishes new and reviewed failures. Interrupted includes only pending reviews. Search text, job names and messages stay out of the readout. Stop reading ends narration and leaves the work running. Changing the query or counts, inspecting a job, leaving the list or backgrounding Orion also stops playback.

Ask Orion uses a shared voice control within the activity. Reply, result and count reading wait for you to finish voice input or a Live call. Stop reading before starting a microphone session. Blocked requests do not queue or start later.

### Switching from narration to voice

If Orion is reading in another window when you try voice, choose Keep reading or Stop reading. Stopping affects that readout only. Tap the microphone again when ready. No blocked microphone request is queued. During a pending microphone permission request, dictation or a Live call, Orion explains which activity needs to finish first.

### Audio interruptions

Reading a reply, result or job count requires temporary audio focus. Orion stops reading if Android reports focus loss, requests lower volume for another app, or signals that audio may switch from headphones to the speaker. Reconnecting headphones or regaining focus does not restart playback. Check the output route and tap the read button again when ready.

### Long Live requests

A warning above the transcript shows how much space remains once you reach the last 1,024 of 8,192 UTF-16 units. Some emoji use two units. The warning stays visible while you scroll. At the limit, use **End & review in Ask Orion** before speaking more. If another fragment exceeds the limit, Orion discards the incomplete transcript and disables transfer. Clear and repeat a shorter request. If new words arrive during Keep both, review the updated draft again.

### Short landscape windows

When there is room for two columns in a short window, Live puts call controls and sharing on the left and the transcript and review actions on the right. Scroll the expanded transcript independently. Clearing it returns the panel to the normal control layout. New speech invalidates a pending Keep both confirmation.

While the same Live call is open, resizing between stacked and side-by-side panels keeps an expanded transcript and pending Keep both review in memory. If new speech arrives, review it again. A change of destination also invalidates the previous confirmation on use. Closing the call or recreating the activity may discard this temporary state.

### Custom model chat without Ubuntu

You can keep a project selected for its own chat history and drafts while Ubuntu is unavailable. **Tools off** means the model receives conversation messages without a list of tools. It cannot request new file reads or commands through that turn. Text you include in messages and earlier replies can still be sent. When Ubuntu is ready, a selected project offers tools with approval for each request. Chat only stays separate from project conversations.

### When the model requests an unavailable tool

If a custom model asks for a workspace tool during a chat-only turn, Orion stops reading that response at the first tool request. You can edit or resend the prompt. If the workspace becomes unavailable during approval, Orion withdraws that review. A later request needs its own decision even if the provider repeats the same request ID. Completed turns remain in history.

### Custom model stream completion

A final stop or tool completion marker lets Orion finish processing the response while the provider connection is still open. Unfinished streams, broken UTF-8, and incomplete batches of tool arguments leave the prompt available for retry. Each tool needs a distinct ID within the same response. A malformed later call prevents the earlier calls in that batch from reaching the approval panel. Retrying does not undo actions from previous batches.

### Reading long custom-model replies

While you are at the bottom, the conversation follows the growing reply. Scroll up to read earlier lines without being pulled back down. Tap the down arrow beside the composer, labeled Jump to latest, to return to the end and resume following. This works even when one reply fills more than a screen.

### Reading long replies

Native and custom chats follow the measured bottom of the latest row. Scroll back to read. Jump to latest includes queue backups, unsent drafts and completion rows. Native transcript search pauses following without changing the saved preference. With automatic following off, jumping to the bottom is a one-time action.

### Native chat navigation

Find in thread targets the selected message by key even if transcript positions change. It searches sent messages and replies. Use the down arrow in the conversation header to return to the latest row without covering reply controls. On narrow panels, Git Changes remains in Conversation actions for project chats when counts are hidden.

### Finding text in long messages

Selecting a result brings the first matching rendered text into view and highlights it for six seconds. A wide code block scrolls sideways as needed. The highlight is display-only. Search still returns one result per sent message or reply. Markdown syntax, hidden link destinations and matches spanning separate rendered elements can navigate only to the message.

### Searching during generation

Find in thread waits for a brief typing pause and searches completed messages separately from the active turn. Older results stay available while the reply grows. The search field stays in place as the number of results changes.

### Custom model search

Use the magnifying glass in a custom conversation or open Chat options and choose Find in thread in a compact panel. Search includes the pending answer while text streams. Selecting a match pauses automatic following. The down arrow returns to the end. Search never adds partial text to saved history.

### Find in chat from Ask Orion

Choose Find in chat on the selected conversation card, including when the composer already contains a draft. This searches a local snapshot of prompts and replies and opens a selectable excerpt around the first match. The result identifies the sender. Find again returns to search. Back returns to the composer. The reader does not send messages, activate links, execute commands or start narration. Reopen search to refresh a snapshot while an agent is working.

### Reviewing an existing draft

Ask Orion leaves the on-screen keyboard closed when opened with an existing draft. Tap the field or type a printable hardware key to start editing. New empty prompts still request focus. Switching projects, providers or custom connections closes the old conversation search. Typed and voice drafts remain separate.
