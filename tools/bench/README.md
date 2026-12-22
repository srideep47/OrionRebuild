# Android performance checks

Use `orion-adb.py` with Python 3.10+ and Android Platform Tools. Install each APK normally and use the same phone, Orion workspace, display settings, temperature, network, and app workload on both runs.

```sh
python tools/bench/orion-adb.py --serial SERIAL measure --cold-runs 5 --output before.json
python tools/bench/orion-adb.py --serial SERIAL measure --cold-runs 5 --output after.json
python tools/bench/orion-adb.py compare before.json after.json
```

Use `--package` for a different application ID and `measure --component PACKAGE/ACTIVITY` for a nonstandard entry point. Measurement restarts Orion without clearing its data. It refuses to restart while persisted jobs or editor windows are open. For an installed release that denies `run-as`, verify that the app has no active work, then explicitly pass `measure --allow-unverified-state`. Use `--overview-cycles 3` on both runs for an optional Recent Apps frame sample. `TotalTime` is Android's first-draw time and PSS covers the Android package processes.

For a screen-off battery check, open the same Orion scene before each run. Choose the same duration and interval. Thirty minutes is the default. Short runs can provide a current median even when the phone's charge counter does not change.

```sh
python tools/bench/orion-adb.py --serial SERIAL battery-start --name before
# Physically unplug, keep the screen off, and reconnect only after the displayed interval.
python tools/bench/orion-adb.py --serial SERIAL battery-read --name before --output before-battery.json
```

Repeat with `after` and pass `--before-battery before-battery.json --after-battery after-battery.json` to `compare`. A unique name identifies each on-device probe. The probe uses the real charging state and never changes Android battery state. It reports a charge-counter-derived average and, when available, a separate median of instantaneous current samples. These measure the whole phone. The sampling itself adds a small, repeated workload.

When the USB driver stops the probe on disconnect, `battery-read --history-fallback` looks for the same physical unplug interval in Android battery history. Turn off the screen before unplugging for this fallback. History must contain the off-screen interval and measured charge samples near both ends. Compare recordings that use the same measurement method.

## Local regression checks

Run the following from the repository root using the Android SDK and JDK 17. Set DEVICE to the intended serial. Use a matching installed debug APK for the encrypted backup probe. It compiles the small Java fixture, loads the installed classes under Android ART, checks an encrypted round trip and removes the temporary data. It never opens a working project.

    python tools/bench/backup-smoke.py --serial DEVICE

Build the separate profileable package using the Gradle :app:assembleBenchmark task. Install app/build/outputs/apk/benchmark/app-benchmark.apk on a test device. Keep the device unlocked and run the following command. It only force-stops the benchmark package. The fixture draws the production Recent Apps composable over a plain surface without live jobs. It does not measure the full desktop, agent sessions or first-run setup.

    python tools/bench/overview-profile.py --serial DEVICE --output grid.json

The fixture defaults to 16, 1 and 33 windows, with two warmups and ten measured open/close cycles. Use `--windows 16 --modes retained reuse cold` to check order effects. The modes retain an offscreen layer, omit placement or recreate the grid. Compare the absolute late count over the same number of cycles and show frame counts too. Stage durations include signed input IDs and flagged rows. The timing buffer can be shorter than the aggregate histogram. PSS is a single post-run sample.

To check real guest tooling, copy `tools/bench/guest-smoke.py` into a disposable workspace and run `python3 guest-smoke.py` inside an Orion terminal. Use normal Python with assertions enabled. Requires Node, Git, Python and the current orionctl. Java compilation is included when a JDK is available. It uses a temporary subdirectory under ORION_WORKSPACE and an ephemeral loopback HTTP port. No project dependencies are installed.

See [GPU and frame pacing](../../docs/GPU-AND-FRAME-PACING.md) for the retained versus texture benchmark and the offline lamp comparison. The lamp comparison never opens a phone session. It reads previously captured run folders only.

## Stop one Ask Orion job on the emulator

Use an idle synthetic x86_64 OrionDesk36 emulator only. In Preview desktop UI run the Orbit web demo once, then Show desktop. Leave no visible windows or active jobs. Instrumentation restarts the debug app.

```powershell
.\gradlew.bat --offline -PorionJobFixture :app:assembleDebug :app:assembleDebugAndroidTest testDebugUnitTest --max-workers=4
adb -s emulator-5580 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5580 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5580 shell am instrument -w com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture
```

Within four minutes choose Preview desktop UI, Ctrl+Shift+A, Stop job, Fixture Beta and Cancel. Enter `stop one job`, select Fixture Alpha and confirm Stop job. Expect the Alpha stopped once and Beta remained active result and instrumentation code -1. These are local callbacks. No provider runs. The runner removes its two jobs and windows in cleanup.

### Voice draft handoff

Use the same idle emulator, opt-in build and two APK installs as above. Choose the voice variant instead of the default runner command.

```powershell
adb -s emulator-5580 shell am instrument -w -e voice true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture
```

1. Select Preview desktop UI within two minutes. The fixture supplies synthetic Gemini input events without a connection or microphone. The real shared transcript component appears above the desktop.
2. Tap **End & review in Ask Orion**. Verify the composer contains exactly **swap panes** and no swap runs. Dismiss the keyboard and sheet with Back.
3. Tap the same button for **stop one job**. Check the conflict guidance and tap Cancel. Use Ctrl+Shift+A to verify **swap panes** remains editable and unchanged.
4. Dismiss the keyboard. Tap **Clear text** in the assistant and dismiss its sheet. Tap **Clear** on the synthetic transcript within three minutes of the overlay appearing. Check the runner reports a single handoff, unchanged job list and window IDs, and result code -1.

For terminal cancellation, use `-e terminal true` instead of `-e voice true` and follow the two-job scenario. Alpha owns an Android sleep process through Orion's production PTY. Verify the terminal warning and a nonzero PTY exit after confirming stop.

### Compact live controls

Use the same idle synthetic emulator with the voice runner argument changed to `-e voice compact`. Rotate before starting instrumentation. This mode renders the production panel and supplies local callbacks for all media controls.

1. After Preview desktop UI, press Ctrl+Shift+L and Enter to mute. Enter again unmutes. Select Share Orion, then Stop sharing.
2. Transfer the first draft. Confirm the composer contains exactly `swap panes`, then dismiss keyboard and sheet. Expand the long second transcript, scroll and attempt the same transfer. Verify the conflict guidance appears and tap Cancel. Confirm the original draft is unchanged with Ctrl+Shift+A, then dismiss the assistant.
3. Choose Clear in the panel. Press Ctrl+Shift+L, Tab and Enter to end. Expect `mute, unmute, Screen, Off, clear, end`, one transfer, unchanged jobs and window IDs and result code -1. No microphone, camera, network or screen capture runs.
4. Restore the original display size and orientation if changed for this run.

### Two independent voice drafts

Use the same synthetic emulator with `-e voice pair`. Allow up to five minutes from first overlay to final Clear.

1. Transfer the first request, verify `swap panes`, and dismiss the keyboard and sheet.
2. Request review of the second transcript. Choose Cancel and confirm it remains available. Request review again. Before choosing Keep both, use Ctrl+Shift+A to edit the original draft and dismiss the assistant. Keep both should now require another review.
3. Review again and confirm Keep both. Verify the second editor contains `stop one job`. Tap Switch drafts to verify your edit remains intact. Dismiss the keyboard and sheet.
4. Review the third transcript. Verify the capacity warning, then tap Clear on the transcript. The runner recreates the activity and verifies that both editors retained distinct text in order. Require two transfers, unchanged jobs and window IDs, and code -1.

### Custom model saved draft

Use the same idle synthetic emulator with the opt-in test APK installed and a prior Orbit web demo. Run the following command.

```powershell
adb -s emulator-5580 shell am instrument -w -e customDraft true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture
```

1. Select Preview desktop UI. The fixture checks Ask Orion against the real unconfigured, chat-only and Orbit editor identities using an in-memory configuration. It uses a separate temporary directory for encrypted draft writes.
2. Tap **Preview saved draft**. Verify **Existing private draft** remains in the editor and **Unassigned example** is readable in the sheet. Move must be absent. Tap **Close**.
3. Tap **Switch workspace**, then **Bring saved draft into this chat**. Check the Test model and Orbit destination. Tap **Close** and verify the composer remains empty. Repeat and choose **Move draft**. Verify the previously unassigned text appears in Orbit.
4. Switch back. Verify the original chat-only text remains and tap **Verify transfer**. Require both destination and storage checks, unchanged jobs and windows, and code -1. No provider or network access is involved.

### Live sheet controls fixture

On an idle synthetic workspace with the opt-in orionJobFixture debug and androidTest APKs installed, run
`adb -s emulator-5580 shell am instrument -w -e voice controls com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture`.
Open Preview desktop UI, press Ctrl+Shift+A, type a draft and press Ctrl+Shift+L then Enter. Tap Unmute then Stop sharing. Verify the draft survives. Press Ctrl+Shift+L, Tab and Enter. Expect mute, unmute, Off, end in order, zero staged drafts and no new jobs or windows. Repeat in compact landscape with the keyboard visible. This uses synthetic call state without audio or network.

The controls run also reports `pausedAtStop=true` when Stop sharing is pressed inside Ask Orion after the desktop gained focus. This checks that the original synthetic capture was revoked by the actual Android window focus change before the stop action.

For repeated focus testing, dismiss Ask Orion twice with Escape and reopen with Ctrl+Shift+A each time before the controls sequence. On a stable portrait emulator the expected result is three focusEpochs and pausedAtStop=true. A focus epoch is one continuous interval of focused sharing.

For a local command check with `-e voice true`, review the first draft. Select all, replace it with `list projects`, and check the text before pressing Run. Verify the project picker opens. Cancel, open Conversations, choose the already selected synthetic chat, press Escape, then Ctrl+Shift+A. Check that the same workspace and Resume button appear. Do not press Resume in this offline test. Dismiss Ask Orion and clear the second synthetic transcript. Expect one transfer and unchanged jobs and window IDs.

### Offline saved chat

On the idle synthetic Orbit emulator with the opt-in fixture APKs, run
`adb -s emulator-5580 shell am instrument -w -e voice reader com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture`.
The reader opens directly. Expand the nine-line draft, check Draft tail, collapse it, then tap Latest and Top. Find needle should show only Final Needle answer. Append x and expect No matching messages. Tap Done, then Invalid sample. Verify the original-file warning and tap Finish test within three minutes. Expect code -1. The test uses its own temporary directory, checks the encrypted sample and verifies the damaged file before cleanup.

### Offline provider binding check

With the opt-in APKs installed on idle OrionDesk36, run
`adb -s emulator-5580 shell am instrument -w -e voice bindings com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture`.
Expect code -1 and four provider results. The test uses synthetic UUIDs and disposable Android preferences. It checks legacy reads, scoped binding updates, resume arguments and stale results. No CLI or model starts. Live provider continuation requires separate validation.

### Delayed terminal switch

On the idle synthetic Orbit emulator with the opt-in fixture APKs, run
`adb -s emulator-5580 shell am instrument -w -e voice handoff com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture`.
Tap **Cancel switch** once. The fixture checks that its Android shell still runs, simulates a replacement job, then starts a fresh wait. Tap **Exit test CLI** within 150 seconds. Expect code -1, PTY still running after cancellation, stale wait dropped and ready after code 0. The Android PTY is real. The job list is isolated, and no provider runs.

### Custom client loopback interruptions

On idle OrionDesk36 with the opt-in fixture APKs run
`adb -s emulator-5580 shell am instrument -w -e voice loopback com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture`.
A temporary loopback server checks for six requests without Authorization headers. The fixture cancels a pending decision, offers the same tool again, tries a stale approval, changes workspace ownership, approves one synthetic read, truncates the following stream, then cancels a stalled response and completes a fresh turn. Expect code -1, cancelMs below 3000, the synthetic file value on just one request, and only the final turn in saved history. Timing covers cancelAndJoin after partial output, excluding model and network latency.

### Interactive custom model review and recovery

On idle OrionDesk36 with the opt-in APKs run
`adb -s emulator-5580 shell am instrument -w -e voice review com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture`.
Use a fixed orientation per run. Tap Stop on the first synthetic read. Check Orbit, note.txt and the loopback host on the second review, then tap Allow once. Verify that Newer text and the previous request read coexist. Tap Recreate panel, Empty test draft, Restore request and Verify recovery. The fixture recreates the composition, checks the encrypted editor file and verifies six local requests within 180 seconds. It does not simulate process death.

### Keyboard tool review

Run `adb -s emulator-5580 shell am instrument -w -e voice keyboard com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture` on idle OrionDesk36 with the opt-in APKs. Check that the long synthetic command opens on the heading. Try Page Down, Home and End. The last line is End of long review. Tab once and press Enter to deny. For each of two identical read requests, check that the heading regains focus, then Tab and Enter to deny. The fixture checks that the original Stop is invalid and the loopback continuation contains no synthetic file contents. Expect code -1. The long command is display-only.

### Workspace review navigation

Run `adb -s emulator-5580 shell am instrument -w -e voice routes com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture` on idle OrionDesk36. The isolated shell state represents a minimized Orbit chat. Select Review action in Activity and verify note.txt before tapping Deny. In Recent tasks filter by Needs you, select Review and deny the second request. Expect code -1, no file contents in loopback requests and no remaining Needs you marker. Repeat in compact landscape, rotating before the run.

### Interrupted request fixture

Use an idle x86 OrionDesk36 with the synthetic Orbit workspace minimized and the JobFixture build installed. Generate a fresh UUID in PowerShell with [guid]::NewGuid(). Run both commands with the same UUID in place of UUID.

    adb -s emulator-5580 shell am instrument -w -e recoverDraft UUID -e voice seed com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture
    adb -s emulator-5580 shell am instrument -w -e recoverDraft UUID com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

Seed writes an isolated pending shell snapshot and three encrypted texts. Wait for code -1 before starting the second command. Open Review interrupted request. Confirm Move draft is absent. Close, select Next (1/2), review again and choose Keep one copy. Confirm the editor still shows Newer Orbit draft and Next disappears. Select Empty test editor, review again, Move draft and Verify recovery within 135 seconds. Expect different process IDs and code -1 twice. This simulates saved state after interruption. It does not kill an active model request.

### Custom agent window scope changes

On idle synthetic OrionDesk36 with the JobFixture build, run the following command.

    adb -s emulator-5580 shell am instrument -w -e voice scopes com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

Tap Switch in 10 seconds and immediately open Review interrupted request. Leave the sheet open. Alpha / Orbit should disappear when Beta appears. Confirm Beta history and Beta draft are visible. Tap Model settings to return to Alpha. Use Change workspace to pick Lunar. Check Lunar history and Lunar draft, then return to Orbit. Review the interrupted request again, Move draft and check Recover Orbit appears in the editor. Tap Verify scopes within three minutes. Expect code -1. This exercises the production conversation window with synthetic projects and encrypted storage. Settings switches the test model directly and sending is disabled.

### Compact agent with two recoverable drafts

Run on idle synthetic OrionDesk36 with the JobFixture build.

    adb -s emulator-5580 shell am instrument -w -e voice compactChat com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

In the 300 × 216 dp window, confirm Orbit history, Message Orion Agent and disabled Send message are visible. Focus the editor and verify Android reports mInputShown=true. Tap Drafts. Open Bring saved draft into this chat, confirm Intake request and close. Open Review interrupted request, confirm Recover Orbit and close. Do not move either draft. Press Back to leave Chat options and tap Verify compact. Expect code -1. The fixture checks that both stored texts and the empty composer remain unchanged.

### Live controls inside compact chat dialogs

On idle OrionDesk36 with the JobFixture build run

    adb -s emulator-5580 shell am instrument -w -e voice liveChat com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

Open Drafts, Change workspace. Type lun into the filter. Confirm Lunar is the only project result. With filter focus, press Ctrl+Shift+L and Enter. Check Mic muted and cancel the picker. Open Drafts, Review interrupted request. Tap Unmute, then Stop sharing. Close the review. In Chat options press Ctrl+Shift+L, Tab, Enter. Confirm the call bar disappears. Press Back and Verify compact. Expect mute, unmute, stop, end in order and result -1. Only a local display controller is installed. No capture, account or network runs.

### Live controls during sensitive dialogs

On idle synthetic OrionDesk36 run the JobFixture build with

    adb -s emulator-5580 shell am instrument -w -e voice liveDialogs com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

The four dialogs advance on dismissal. Press Ctrl+Shift+L then Enter to mute on Forget this connection. Cancel, tap Unmute on Choose a project and cancel again. Focus Passphrase without entering text and tap Stop sharing. Dismiss the keyboard and cancel the sheet. Focus New project name and press Ctrl+Shift+L, Tab, Enter to hang up. Cancel and tap Verify cancellations. Scroll the form or use Escape to dismiss a sheet if needed. Expect code -1 and mute, unmute, stop, end in order. The fixture has no credentials, file picker, backup service or capture device. Confirmations fail the test.

### Connection replacement while removal is open

On idle synthetic OrionDesk36 with the JobFixture build, run

    adb -s emulator-5580 shell am instrument -w -e voice connections com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

Tap Replace in 12 seconds and immediately open Forget model settings. Confirm the sheet names Alpha. Wait for Beta. The Alpha confirmation must disappear. Open the action again, confirm it names Beta, cancel and tap Verify replacement. Expect code -1. The fixture uses UUID-scoped test preferences, blank credentials and no HTTP client. It rejects an old removal after a round trip to identical settings, races two synthetic saves, checks a delayed removal and reopens the stored replacement.

### Delayed custom sends

The no-key JobFixture loopback scenario also exercises a delayed custom send. A second preferences reader switches models and then switches back before the request starts. The expected result is no additional POST, unchanged encrypted draft and rejection of mismatched model and synthetic credential values. The fixture also blocks writes while two readers overlap, cancels a hanging response and verifies the connection can be saved again.

    adb -s emulator-5580 shell am instrument -w -e voice loopback com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

### Handoff across a same-model replacement

Run on idle OrionDesk36 with JobFixture.

    adb -s emulator-5580 shell am instrument -w -e voice handoffRevision com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

Choose Orion (Alpha), Use project and Use saved draft. Verify Create draft is enabled. Tap Replace connection. The endpoint and model remain the same. Verify Create draft is disabled. Tap Review new connection, select Orion (Alpha) again and check Keep Orbit edits remains while the workspace choice has reset. Tap Create draft. The synthetic callback checks text and destination without opening a window, starting a job or sending anything. Expect code -1. The connections fixture separately verifies stale drafts across independent readers and a round trip to the original model.

### Custom model exchange handoff

On idle synthetic OrionDesk36 run the JobFixture build with

    adb -s emulator-5580 shell am instrument -w -e voice customExchange com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

Choose Codex under Choose a new conversation in the handoff panel. Tap Last exchange. Confirm the editor contains only the Check Orbit question and Orbit passed answer. Leave the project unchecked and tap Create draft. The synthetic callback verifies the exact text and unchanged jobs and windows. Expect code -1. A second chat-only transcript, an interrupted request, hidden reasoning and a tool notice are present in the fixture to catch accidental inclusion. No real chat or provider is opened.

### Oversized handoff and keyboard traversal

Run the JobFixture build on idle OrionDesk36.

    adb -s emulator-5580 shell am instrument -w -e voice longExchange com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

Choose Codex and Last exchange. The 320 × 460 dp sheet starts at 12,395 characters. Answer only is 12,363. Both are too long to stage. Tab to Question only, press Enter and confirm the count becomes 11. Tab through Answer only and the editor to Create draft. Shift+Tab should traverse backward without editing the question. Return to Create draft with Tab and press Enter. Expect code -1. The callback checks that only the exact question was staged and no job or window was created. Repeat customExchange to check Answer only and Both on a short pair.

### Retain a handoff through activity recreation

Run JobFixture on idle synthetic OrionDesk36.

    adb -s emulator-5580 shell am instrument -w -e voice rotateHandoff com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

Choose Orion (Alpha), Use project and Use saved draft. Append Z at the end of OrbitReview99. Hide the keyboard and tap Recreate activity. Verify that the chooser reappears with no destination selected. Select Orion (Alpha) again. Verify OrbitReview99Z and Choose workspace later, then tap Cancel. Expect code -1. This fixture recreates MainActivity, checks the synthetic marker against the saved-state parcel and mounts the production review on the new activity. It does not test provider submission or process death.

### Ask Orion keyboard focus race

On OrionDesk36 use a synthetic desktop with an empty Ask Orion draft. Close the panel, then send both commands in the same Android shell invocation from PowerShell.

```powershell
adb -s emulator-5580 shell 'input keycombination 113 59 29; input text show%spending%sreviews'
```

Do not wait between opening and typing. Inspect the focused editor before pressing Enter. Expect exactly `show pending reviews`. If any letters are missing, stop before submitting. Otherwise press Enter, verify the Needs you list, and tap Back to check that the empty composer receives focus. Repeat after a cold launch and under build load. Keep this check separate from IME dictation and real hardware qualification.

In the routes fixture, deny the first review from Activity. The second screen should show one task with two chats. From Search recent tasks, use Tab to reach All, then five more Tabs to reach Finished. Press Enter to change the filter. Verify Linked moves to the Orion Agent row. Tab to that row, press Enter and deny the second review. Expect instrumentation code -1.

For the shortcut regression also use the zero-delay sequence with Alpha, delta, Orbit42 and a single Q. Compare the focused field with each exact input without submitting. Clear only the synthetic text, press Escape, and repeat after the panel closes. With OrbitQA selected over its final two letters, an immediate EDIT on reopen should yield OrbitEDIT.

### Restored draft boundaries

    adb -s emulator-5580 shell am instrument -w -e voice restoreDraft com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

Expect code -1. Four Android saved-state registry and parcel round trips create fresh ViewModel stores. The last two verify exact restoration at 32,768 UTF-16 units and omission of a million-unit draft with a warning. Only the typed prompt returns after the first round. Neither destination is trusted. After synthetic dictation the mixed draft is excluded altogether. Pair this with the interactive pair fixture for activity recreation. This does not simulate system process termination.

### Large Ask Orion editor

    adb -s emulator-5580 shell am instrument -w -e voice largeComposer com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

Tap Preview desktop UI. The fixture places synthetic text ending in an emoji in the real composer. Verify the memory-only warning at 32,769 units. Tap Clear text. At 400,001 units verify Run, Add draft and Project draft are disabled. Check the clickable parents rather than their nested labels. Clear again and require code -1. The fixture compares the full strings internally since accessibility exports can shorten large text.

### Recover a failed agent draft save

    adb -s emulator-5580 shell am instrument -w -e voice retryDraft com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

The isolated Orbit chat forces one encryption failure. Check the visible Latest Orbit text and warning about the previous version. Tap Retry save. Expect code -1. The fixture checks Earlier Orbit remained readable before retry and a new draft manager loads Latest Orbit afterward. It uses a temporary AES key and no provider.

### Retry an encrypted draft read

    adb -s emulator-5580 shell am instrument -w -e voice retryRead com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

An isolated Orbit chat simulates a key failure and an edit during loading. Choose Retry beside Chat draft, then Compare. Check Earlier Orbit, switch to Current edits and check Latest Orbit. Cancel, verify Latest Orbit is still visible and compare again. Select Current edits and choose Keep current edits. Expect code -1 after a fresh manager reads the chosen text. No provider runs.

### Compact draft conflicts

Repeat the retryRead command with **multiRead**. In the 300 × 216 dp window open Drafts. Retry Interrupted request and Incoming draft independently. Check both preview actions, return to the editor, retry Chat draft and choose Compare. Tab to Current edits and press Enter. Cancel and reopen. Scroll the current version, then choose Keep current edits. Expect the new copy to reload with the two other saved records unchanged.

Use **shortCompare** to check only the comparison body in a 300 × 180 dp area. Select Current edits, scroll, Tab to Keep current edits and press Enter. Require code -1 for each fixture.

The bindings fixture also exercises a synthetic native chat. The first attachment offer is refused. The second succeeds. A stale connected frame after close must not cause a third offer. Expect the acceptance result and code -1 without launching any provider.

### Edit while a queue advances

Run the bindings fixture command with **queuedEdit** in place of bindings. The isolated sheet starts with Orbit and Save edit. Tap the field, press End and type Z. The fake queue advances when the text changes. Confirm the sheet still says Edit queued message, shows OrbitZ and offers Use as draft. Send revision must stay absent. Choose Use as draft and expect code -1 with zero adapter calls.

### Queue promotion under repeated taps

Run the bindings fixture command with **promote**. Double-tap Send now for Orbit third. Confirm the third bubble says Up next and the second still says Queued. Both Send now controls should be disabled in their original positions. Tap Verify queue. The synthetic queue checks a single promotion, rejection of a stale tap after turn replacement, and preservation of the second message. Expect code -1.

Run JobFixture with `-e voice recover` on the idle synthetic Orbit emulator. Tap Recover text, verify Recover unsent text offers no send or queue action, then tap Use as draft. Expect queuedEdit to report exact local draft and zero adapter calls with code -1. This exercises the card and editor with an in-memory stage callback, without a provider or disk persistence.

Run JobFixture twice with the same fresh UUID in `-e recoverDraft <uuid>`, first with `-e voice queueSeed` and then `-e voice queueRead`. Expect different process IDs and code -1 both times. Only synthetic cache files are used. The second process checks exact recovery, scope isolation and removal after dismissal.

For the interactive cross-process check use `queueSeed` then `queueReview` with the same fresh UUID as `recoverDraft`. Tap Recover text and Use as draft. Verify the warning about replacing a draft, then tap Cancel and Dismiss. The fixture verifies that the newer composer draft remains intact on disk after backup dismissal. Both runs should return -1.

On the idle synthetic emulator use JobFixture with `-e voice interrupted`. Verify Review Orbit is the only transcribed text. Tap Review in Ask Orion once to simulate a busy composer, then again to accept. Discard the second sample. Expect code -1, two review attempts and no jobs. The fixture supplies a local review callback and never starts a call.

Use JobFixture with `-e voice interruptedEditor` on the idle synthetic emulator. Open Preview desktop UI. Tap Review in Ask Orion and Keep both. The fixture supplies a different first window, so expect the changed-destination warning. Repeat both actions and verify the actual editor opens. Tap Switch drafts twice, pausing briefly between taps. Expect code -1 and no new jobs or windows.

The default non-terminal JobFixture also checks that a same-title replacement cannot inherit an old Stop confirmation. Two synthetic approval requests verify that settling a stale token cannot clear the current prompt and settlement invokes no response handler. With `-e stopVoice true`, choose Preview desktop UI and wait for the temporary voice draft. Tap Run, select Beta, Back, Alpha and double-tap Stop job. Expect Alpha stopped once and Beta still active. No capture or provider connection is used.

Use JobFixture with `-e voice approvalScope` on the idle synthetic emulator. Check the long persistent option begins with Always allow and there is no Allow once button. Tap Deny once. Expect code -1 and no job. The default job fixture also invokes JobResponseReceiver locally with a stale token and a chat-only request and verifies neither calls a handler. For Ask Orion use `input keycombination 113 59 29`. The chord ending in 40 focuses Live controls.

For synthetic persistent decisions use `-e voice approvalReview` on OrionDesk36. In the 268 dp card open More approval options, press Enter, then Escape. Reopen, press Enter, Tab to Cancel and Tab to Always allow. Enter confirms only the simulated option. Deny once on the second card. In `approvalScope` tap the persistent option, Cancel, then Deny once. Both must return -1 and leave the job list unchanged.

### Workspace startup and recreation

On the idle OrionDesk36 synthetic Orbit workspace with no active jobs and all windows minimized, install both debug APKs built with -PorionJobFixture. Run the following in PowerShell and tap Preview desktop UI within 100 seconds.

```powershell
adb -s emulator-5580 shell am instrument -w -e voice startup com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture
```

Expect code -1 and a shared model across eight loads. This recreates the activity and checks a temporary typed draft, project IDs, windows and jobs. For timing, use a separate cold launch outside instrumentation with am start -W. Record ActivityTaskManager Displayed and Fully drawn separately. The first can be a loading screen. Full draw signals workspace composition, not Linux readiness. Keep post-install setup separate from restored desktop launches.

For a second pass, start in portrait with Auto layout and desktop widgets visible on OrionDesk36. Replace startup with wideStartup in the command above. Tap Preview desktop UI once. The test requests landscape and portrait on the activity only. It observes the resource sampler without subscribing, checks the rail starts and stops across rotation, and checks the same draft, projects and workspace survive. Expect rail width and result code -1.

### Ask Orion project continuity

Use the startup command with projectContinuity instead of startup on the idle OrionDesk36 Orbit workspace. Tap Preview desktop UI and wait for the synthetic voice draft. Tap Project draft, focus the filter and type Orbit. After recreation type another lowercase t without tapping, verify no matches, backspace once and tap an Orbit row. After the second recreation verify New project draft and the original provider. Tap Cancel, type uppercase X without tapping the field, then tap Switch drafts. Expect result -1 with no window or job changes. The separate restoreDraft mode checks that Android saved state excludes the temporary filter and voice text.

### Confirm one local project draft on a disposable clone

Use an independent -read-only OrionDesk36 process with the idle synthetic Orbit desktop and Claude selected. The test creates a real encrypted local draft, briefly changes provider selection and returns it to Claude. Never run it against the persistent workspace. Install both APKs built with -PorionJobFixture in that process. Use the startup command with -e voice projectStage -e disposable true.

Tap Preview desktop UI. The fixture opens the assistant with synthetic speech and a separate typed note. Select Project draft and enter Orbit into the filter. After recreation, background Orion and bring the same activity back. Select an Orbit row. Do not tap Create draft manually. The fixture sends two accessibility actions to the same semantic control to avoid a stray second tap landing in the new chat. A pass requires one newly selected window with exactly the reviewed text, encrypted readback, no additional job, no original window changes and the typed note still available. Stop only the disposable emulator after verification.

After projectStage exits, confirm the old app process ended and launch MainActivity again. On the x86 preview, tap Preview desktop UI and Ask Orion. Preview may minimize every window. Check that the selected conversation matches the reviewed project, tap Resume and verify Unsent draft contains the original synthetic Review Orbit history text. Confirm one additional window, unchanged jobs and no prompt in shell metadata. Shut down only the disposable clone.

### Ordinary chat staging and recovery

Use the same disposable Orbit clone instructions as projectStage with -e voice chatStage -e disposable true and Claude selected. Tap Preview desktop UI. The fixture creates one empty synthetic conversation and opens Ask Orion. Tap Add draft for Review Orbit changes. It reopens Ask Orion with Explain Orbit layout. Verify Add draft is disabled and Run indicates a new chat. Tap Run. Code -1 requires both encrypted texts to be recoverable separately with no new jobs. Cold launch again and use Ask Orion, Conversations and Resume to check both prompts are visible as unsent before choosing a folder. Test Saved chat and Back to folders without starting provider tools. Dispose of only the read-only emulator clone.

### Durable provider handoff

On a disposable read-only OrionDesk36 clone use the chatStage command with handoffStage instead. Complete Add draft and Run. When Ask Orion reopens, tap Hand off, choose Codex, tap Use saved draft, then replace the entire editor with OrbitHandoff131. Tap Create draft. The fixture verifies independent encrypted readback of three drafts, an unchanged job list, provider selection and the task link. It also exercises a second preference writer on the disposable desktop. Expect code -1.

Immediately cold launch MainActivity, tap Preview desktop UI and Ask Orion. Verify the new Codex destination is already selected, shows two linked chats and Resume displays the unsent OrbitHandoff131. A link alone does not prove the selection persisted. Never submit the draft. Close only the disposable process.

### Selection ordering and cold Resume

On the disposable synthetic clone, run chatStage, projectStage and handoffStage separately. After each instrumentation exit, cold launch the debug activity and wait for Preview desktop UI before tapping. Check Ask Orion has the expected selected chat and Resume displays the correct unsent text. Show desktop before starting the next fixture. The chat fixture also checks that a second preferences reader can switch away and back without reviving old pending selections.

After handoffStage, choose the Claude source through 2 linked chats. Background the idle app, restart its cached process on the disposable clone and confirm Ask Orion still selects that source. Use Recent tasks to switch back to Codex, then verify the original task link, destination text and unchanged job count. Do not send either draft.

On a fresh disposable OrionDesk36 Orbit clone run the chatStage command with voice mode selectionStage and disposable true. Enter Preview desktop UI. A second preferences reader selects Codex and delivers simulated speech from Claude. Check the two labels, tap Run, Cancel and verify show desktop remains. Tap Run and Run now. Expect instrumentation code -1, the single fixture source window and unchanged jobs. Cold launch, type OrbitReview133 into Ask Orion, change Codex to Claude Code, then Run and Run now. Verify Unsent draft and the exact text. Do not send it.

Use a fresh disposable OrionDesk36 Orbit clone with the job fixture build. Use the same instrumentation command as chatStage, with disposable true and voice saveFailure. Enter Preview desktop UI, check Save unconfirmed and Orbit storage recovery, choose Check destination chat, minimize the focused agent window, reopen Ask Orion and type one character. Expect -1. Voice mode stopBatch creates only counter jobs. Enter Preview desktop UI, tap Run, Cancel, Run. While the review is visible signal a replacement with `adb -s emulator-5580 shell run-as com.legion.orion.rebuild touch cache/orbit-stop-replace` on that clone only. Check that Stop 2 jobs is disabled. Cancel, Run, check the replaced short ID, then tap Stop 2 jobs. Expect -1, no active jobs. Use a fresh clone for each stopBatch run.

On a fresh disposable Orbit clone run voice mode activityRequest with disposable true. Preview the desktop and press Run for activity. Verify Orbit first request is visible without expanding Details. Signal the fixture with ADB shell command "run-as com.legion.orion.rebuild touch cache/orbit-new-question" on the disposable emulator only. Verify Orbit replacement request appears. Deny it. Select Reply, type Orbit135, tap Send reply and confirm the rejection leaves the text intact. Tap Send reply again. Expect instrumentation -1. These are synthetic callback counters. Use a fresh clone for every activityRequest run.

Voice mode liveOrigin requires disposable true on a fresh read-only OrionDesk36 Orbit clone. Enter Preview desktop UI. End & review in Ask Orion transfers synthetic show desktop after a simulated delay and provider switch. Verify the original and current providers differ. Run must open Review command. Cancel, Run, Run now. Expect code -1, no added jobs or windows and the original provider restored. No microphone or account is used. For interruptedEditor, verify the initial Grok Build origin survives the stale Codex choice and the subsequent Claude selection. In pair use Back to hide the keyboard then Back to dismiss the sheet. The scrim bounds cover the IME.

On OrionDesk36 Preview desktop UI with the unsupported ARM runtime, open Ask Orion and the provider picker. Verify Selected is independent of Ubuntu unavailable, each CLI row shows the runtime failure and the custom agent has its own configuration status. Open App Store then AI Agents and compare. In handoffStage verify readiness on both the destination list and review. After the test, cold-launch and Resume the numbered chat. Confirm Close, Minimize and the title agree with the conversation picker. Repeat on the linked source. No provider sign-in or message is required.

On a fresh read-only OrionDesk36 clone with Orbit projects use disposable true and voice projectAgents. Enter Preview desktop UI. In Orbit source choose Window layout, Project agents, Codex. Verify two minimized chats and no Other Orbit. Open Agent setup and use Back without installing anything. Select Orbit beta. From that window open the same picker and choose Codex then New chat. Expect code -1. Cold-launch and minimize all visible windows before the next test.

On that same clone use disposable true and voice pickerRestore. Enter Preview desktop UI and open Window layout, Project agents, Codex, Agent setup. Signal the fixture on emulator-5580 with ADB shell command "run-as com.legion.orion.rebuild touch cache/orbit-picker-recreate". After activity recreation verify the same setup panel. Back returns to the three Codex sessions. Choose Orbit beta and expect -1. Test focus and minimize using the displayed eight-character ID after the word window. Verify no extra jobs or windows.

On a disposable read-only OrionDesk36 clone with Orbit projects and no visible windows run JobFixture with disposable true and voice focusedChat. Enter Preview desktop UI. Verify Claude Code Orbit prior is selected and Use focused chat identifies Codex Orbit focused. Choose it, tap Run, check both destinations and cancel. Switch drafts twice. Expect -1 with two stale targets rejected. Cold launch and Resume Orbit focused. Switch via Project agents to Orbit prior and verify Ask Orion still selects Codex until you choose Use focused chat.

On a fresh read-only OrionDesk36 clone with Orbit projects and no visible windows use JobFixture with disposable true and voice lookupRestore. Enter Preview desktop UI and open Conversations. Search for Code Review and append the second result's eight-character ID. Expect only Review orbit 2. Signal recreation with adb -s emulator-5580 shell run-as com.legion.orion.rebuild touch cache/orbit-lookup-recreate. Verify the same filter, select Review orbit 2 and expect -1. Cold launch, check Recent tasks with the same ID and compare All with Running. Resume should open Review orbit 2.

For direct task search on the fresh disposable clone, run lookupRestore and type Find running tasks matching Review in the Ask Orion editor. Tap Run and expect no matches. Send the same orbit-lookup-recreate signal. Verify Running and Review survived, then choose All for two results. Header Back must retain the original draft. Run again, choose All, then Review orbit 2. Expect -1.

For spokenLookup with disposable true on OrionDesk36, enter Preview desktop UI, tap Run, cancel, tap Run again and choose Search tasks. Verify SyntheticSpeech141 is the query. Send adb -s emulator-5580 shell run-as com.legion.orion.rebuild touch cache/orbit-speech-recreate. Verify the draft returns with its original destination, then signal cache/orbit-speech-checked the same way. Expect -1 after the fixture confirms the speech marker is absent from the saved activity parcel and the sessions and jobs are unchanged. Use a fresh temporary clone for each repeat.

On an idle disposable read-only OrionDesk36 clone run JobFixture with disposable true and voice staleRoutes. A temporary Orbit workspace and a loopback model simulate two requests to read note.txt. First choose Review action in Activity. Verify the unavailable notice and retry. Deny the first review. In Recent tasks type Orbit into Search recent tasks and select Review. The first tap uses an earlier generation of the same token. Verify the changed request notice, retained filter and linked Codex row. Retry, check route 2 and deny. Expect -1. Repeat voice routes without stale injection and expect each first tap to open the exact review.

On an idle read-only OrionDesk36 clone run JobFixture with disposable true and voice providerRoutes. The fixture uses an in-memory Codex request with two identically titled windows. In each of Activity, filtered Recent tasks, compact Activity and compact Recent tasks tap Review in chat twice. The first tap should identify a changed request and keep the row visible. The second should advance to the next check. The fixture uses a 360 dp compact configuration and constrained timeline. Expect code -1 with four stale taps blocked, four exact owners and no decisions. No provider or approval handler is connected.

On idle disposable OrionDesk36 run JobFixture with disposable true and voice alertRoutes. The fixture registers unique synthetic immutable activity PendingIntents and cancels only those tokens. It never sends them or posts notifications. Check for result -1. Same-request refreshes must reuse their token, a new generation must get a different one, legacy job-only intents must resolve only failures, and missing, stopped or replaced requests must not navigate. The store should consume a stale action once without changing its shell snapshot.

On an idle disposable OrionDesk36 clone run JobFixture with disposable true and voice liveKeyRevision. Use only the synthetic dialog this fixture displays. Start voice simulates a delayed permission result and another window replacing the key. Expect only the changed-key message and Done. Choose Done, then Remove key and Confirm removal. Verify the error and absence of Start voice. Retry removal and confirm. Enter Fixture145, hide the keyboard, save, and tap Start voice. Expect -1 after the fake start callback receives that fixture string. No real key storage, network, permissions or media capture are used. Never enter personal credentials in a fixture.

On a read-only idle OrionDesk36 clone run JobFixture with disposable true and voice liveRevoke. No interaction is needed. The fixture injects a fake socket factory and a cancellable coroutine for audio. It replaces the key during connection, simulates a failed removal while streaming and removes a recovered key. Expect -1 with three single cancellations, released audio, no extra frames or queued transcript fragments and the original draft origin retained. Use interrupted and liveKeyRevision separately to verify UI behavior. No personal keys, network, permissions or media capture are needed.

On a disposable idle read-only OrionDesk36 clone run JobFixture with disposable true and voice livePlayback. The fixture uses synthetic PCM, a fake socket and no hardware. Expect -1 after a full 192,000-byte queue, simulated interruption, refill, rejection of a further packet, oversized binary rejection, a healthy subsequent session and byte-exact partial writes. Replay liveRevoke and interrupted for teardown and draft review coverage. This does not measure audio hardware latency.

Use JobFixture with disposable true and voice liveUplink on a read-only OrionDesk36 clone. No interaction is needed. In-memory random pixels exercise both screen compression and large camera JPEG fallback. A fake socket simulates queue pressure, rejected sends and disconnect. Check the byte counts, skipped video, intact audio reserve, stale capture rejection and discarded partial speech. Expect -1. Replay livePlayback, liveRevoke and interrupted. No physical media, credentials or outbound connections are needed.

Run JobFixture with disposable true and voice liveIndicator on read-only OrionDesk36. The 320 dp synthetic call panel and compact sheet start with Screen waiting for frame. Tap Next sample five times. Verify both indicators show screen queued, network slowdown, pause, rear camera waiting, then rear camera queued. Stop sharing from one surface, confirm both indicators disappear, then end the call from the other. Expect -1. The liveUplink fixture also checks ten blocked capture opportunities per simulated backlog, then recovery. The controls fixture verifies real dialog focus loss with synthetic media only.

### Offline clone review

On a fresh disposable OrionDesk36 with the fixture APK, run `adb -s emulator-5580 shell am instrument -w -e voice cloneReview -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture`. Enter https://code.example/team/orbit.git in the optional Git field. Tap Review clone, verify Wrong host is absent and select Orbit personal. Within four minutes run `adb -s emulator-5580 shell run-as com.legion.orion.rebuild touch cache/orbit-clone-change`. Check that Clone project no longer submits. Choose Orbit work, leave Remember on and confirm within two minutes. Expect instrumentation code -1 for exactly one captured request. The fixture never calls Git or saves accounts. Use a fresh disposable instance for each run.

### Offline Git credential isolation

Run GitNetworkTest with Git on PATH. It creates a temporary repository, checks Git URL expansion and push destinations, and sends synthetic requests to git credential fill with system and user configuration disabled. It never fetches or pushes. For the Android shell check on the disposable OrionDesk36 fixture use adb -s emulator-5580 shell am instrument -w -e voice gitCredential -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture. Expect code -1 after protocol, overlapping account, stale handle, failed allocation, native command and empty-cache checks. The gitLeaseExit variant intentionally holds an open synthetic descriptor until the instrumentation process exits. Confirm the reported owner PID disappears and the fixture cache directory remains empty, then repeat gitCredential and gitStop. This tests shell compatibility separately from Ubuntu Git.

### Git account review fixture

Run adb -s emulator-5580 shell am instrument -w -e voice gitReview -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture on the disposable OrionDesk36 fixture. At 840 by 1450 pixels and 420 dpi, expand Review details, scroll through 15 push destinations to the masked URL and check the fetch URL is absent. Press Android Back and choose Orbit personal. Within four minutes run adb -s emulator-5580 shell run-as com.legion.orion.rebuild touch cache/orbit-review-change. Verify the stale choice cannot submit. Scroll to Add account, choose Orbit added and confirm Use account within two minutes. The synthetic callback expects one submission with Remember off and code -1. This fixture exercises the review UI only. It replaces persistence, account editing and Git execution with in-memory callbacks.

### Concurrent Git prompt fixture

On the disposable OrionDesk36 fixture run adb -s emulator-5580 shell am instrument -w -e voice gitQueue -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture. Within three minutes confirm Orbit test on Orbit 1 with two requests waiting. Orbit 2 was stopped in the queue. On Orbit 3 check that Use account cannot submit without selection, then press Cancel. Choose Local config and confirm Use local config on Orbit 4. Expect instrumentation code -1, three rejected stale or premature replies and an empty queue. No credentials are saved and no Git commands run.

### Stopping a captured Git process

Run adb -s emulator-5580 shell am instrument -w -e voice gitStop -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture with the disposable fixture APK. The synthetic Android shell test exercises the same command runner as Git. It checks cancelled queue admission, a sleeping child, a grandchild inheriting output, closed output with a live process, a successful sibling returning its expected nonzero code, raw stdout and stderr, EOF on stdin, 650,000 bytes of output and release of a synthetic credential descriptor. A delayed marker catches surviving descendants. Expect code -1 and three stop timings. Repeat the handoff fixture after changes to the shared native launcher. This does not verify Android hardware performance or PRoot behavior.

### Gemini Live startup ordering

On disposable OrionDesk36 with the opt-in fixture installed, run adb -s emulator-5580 shell am instrument -w -e voice liveStartup -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture. Expect code -1 for six cases. The injected factory sends duplicate setup callbacks before returning its socket. Cases include early failure, hang-up during creation, malformed transcription, oversized binary and invalid UTF-8. Check liveRevoke, livePlayback and liveUplink in the same way. liveOrigin covers the user-facing review path. These use synthetic audio and transport only.

### Live audio focus fixture

Run adb -s emulator-5580 shell am instrument -w -e voice liveFocus -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture on the disposable emulator. The fixture injects a fake focus owner, audio coroutine and socket. It never registers a real receiver or requests focus, recording, permissions or network. Expect code -1 across nine scenarios covering denial, noisy-route interruption during grant, pending hang-up, permanent and transient loss, duck request, output disconnect, normal end and connection failure. Check liveStartup, liveRevoke, livePlayback, liveUplink and controls as regressions. Real Android audio routing still needs device validation.

### Live camera lifecycle

Run adb -s emulator-5580 shell am instrument -w -e voice liveCameraCycle -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture. The fixture uses synthetic frame callbacks, an Android Handler and a fake Gemini socket. It never opens a camera or microphone. Expect code -1 after a real five-second timeout, 100 rejected duplicate requests, stale frame and failure rejection, and a synthetic speech packet after video stops. LiveCameraCycleTest covers both setup deadlines and closure at every phase. Repeat liveIndicator to check the compact UI.

### Synthetic screen copy lifecycle

On disposable OrionDesk36 run adb -s emulator-5580 shell am instrument -w -e voice liveScreenCopy -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture. The fixture supplies generated bitmaps and callbacks directly, with a 200 ms copy timeout and 10 ms interval. It never calls PixelCopy or accesses a real screen, camera, microphone or service. Expect code -1 after cancellation, timeout, delayed writes, duplicate callback, third allocation rejection, bounded failures, simulated protection, resize and voice recovery. Repeat controls for the real dialog focus transition with synthetic media.

### Live screen upload volume

On a disposable x86 OrionDesk36 emulator with the job fixture installed, run

    adb -s emulator-5580 shell am instrument -w -e voice liveStaticScreen -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

This draws two synthetic editor images, advances a fake clock and counts serialized JSON bytes on a fake socket. Expect 60 unchanged frames to become 12, all 60 alternating frames to pass, and recovery, speech and focus checks to succeed. Counts exclude transport overhead. This measures neither capture cost nor a physical network.

### Archive during draft review

Use a fresh read-only OrionDesk36 with the job fixture, synthetic Orbit workspace and no active jobs. Start the following in one console and choose Preview desktop UI.

    adb -s emulator-5580 shell am instrument -w -e voice archiveReview -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

Tap Add draft for the voice draft. While Review destination is visible, signal the fixture from a second console.

    adb -s emulator-5580 shell run-as com.legion.orion.rebuild touch cache/orbit-archive-review

Open draft should now be disabled. Tap it to check, cancel, append A to the voice text and switch drafts. Tap Add draft again and verify Archived and the conversation change warning. Cancel and append B to the typed text. Expect code -1 with no reopen and no job. Discard the temporary emulator after testing.

### Provider replacement during draft review

Repeat the archive review steps with the instrumentation mode bindingReview and the signal file cache/orbit-binding-review. This changes only the synthetic window's provider binding and challenges it with an older callback. The stale Open draft action must remain disabled, and the next typed review must show a session change warning with no Archived label or provider identifier. Append A and B as before. Run the separate bindings fixture to check revision changes across preference readers for all four agents, including a return to the original ID.

### Draft destination change during storage

On a fresh disposable OrionDesk36 with a synthetic Orbit workspace and Claude selected, run

    adb -s emulator-5580 shell am instrument -w -e voice stageChanged -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

Choose Preview desktop UI. The fixture changes a synthetic binding in the same main-thread turn as staging, before storage can complete. Check that the saved-but-changed warning appears, Orbit staging stays selected and Orbit receipt is identified as the original destination. Append A to the retained text. Expect code -1 and the original encrypted draft unchanged. Then run chatStage using Add draft followed by Run for the two synthetic prompts. No provider should start.

### Selection changes during preferences commits

On a disposable x86 OrionDesk36 emulator with the job fixture installed, run

    adb -s emulator-5580 shell am instrument -w -e voice selectionCommit -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

The fixture uses isolated preferences and pauses a worker after Android writes a selection and before it returns. It invalidates a draft, removes a conversation, simulates a failed return and supersedes another write with a manual choice. Expect -1 with both live and freshly initialized selection caches matching the underlying preferences. This does not simulate a process kill between the write and compensating commit.

### Interrupted batch in Activity

Run on a disposable OrionDesk36 with the job fixture installed.

    adb -s emulator-5580 shell am instrument -w -e voice recoveryBatch -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

Tap Restart for Orbit shell. The simulated callback tests a replaced workspace and never starts a process. Tap Dismiss 1 interrupted. Check Orbit late remains under Attention and Orbit shell is under History. Return to Attention and dismiss the remaining row. Expect code -1. The fixture uses in-memory jobs only. Timestamps near the Unix epoch are intentional fixture data.

### Asynchronous agent recovery

On disposable OrionDesk36 with the job fixture, run

    adb -s emulator-5580 shell am instrument -w -e voice agentRecovery -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

This uses synthetic chat state flows on Android Main, a 200 ms test deadline and no credentials. Expect code -1 and exactly one ready callback for 100 concurrent recovery requests for each of the four agent types after cancellation, timeout and disconnect. Run recoveryBatch separately for the actual Activity controls. The JVM suite checks terminal job identity, owner, state, cancellation and project changes. No real PTY or provider is started.

### Terminal and launcher startup

On disposable OrionDesk36 with the job fixture installed, run

    adb -s emulator-5580 shell am instrument -w -e voice sessionRecovery -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

Expect code -1. The fixture uses in-memory job snapshots for one extra tab and a primary shell that fails once and retries. It challenges each registration with 100 duplicate attempts, checks stale and cross-tab readiness, simulates the display socket probe and tests loopback address parsing. No shell, graphical application or web server runs. Use recoveryBatch to check Activity controls separately.

### Interrupted retry across processes

On a disposable OrionDesk36 with the job fixture installed, use one fresh UUID across these three instrumentation calls.

    $token = [guid]::NewGuid().ToString()
    foreach ($phase in 'restartSeed','restartAgain','restartVerify') {
        adb -s emulator-5580 shell am instrument -w -e voice $phase -e recoverDraft $token -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture
    }

Expect three distinct process IDs, three -1 results, seven preserved records and two pending interruptions before dismissal. The fixture uses its own preference file, simulated jobs and real ShellPersistence serialization. No actual command or live job is interrupted.

### Ask Orion interruption lookup

Use the disposable OrionDesk36 snapshot with Orbit projects, no pending interruptions, and the job fixture installed. Start the following command.

    adb -s emulator-5580 shell am instrument -w -e voice jobLookup -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

Choose Preview desktop UI. Run the seeded typed command. Check the zero count and empty message, choose Back, verify the original text and use Clear text. Run the injected dictation, confirm Show jobs and use Android Back. Append A, remove it, run again, confirm and tap Open Activity. After verifying Activity, signal from a second console.

    adb -s emulator-5580 shell run-as com.legion.orion.rebuild touch cache/orbit-activity-observed-interrupted

Expect -1. Run the same instrumentation with jobLookupNarrow instead of jobLookup. Scroll the synthetic 24-job list inside the 280 by 300 dp panel. Check that Back and Open Activity stay accessible, then tap Back. No network, microphone or actual interrupted jobs are needed.

### Running and failed jobs in Ask Orion

Repeat the interruption lookup flow with runningLookup and failedLookup on disposable OrionDesk36. Use cache/orbit-activity-observed-running or cache/orbit-activity-observed-failed after checking the actual Activity page. On the idle Orbit snapshot expect Running with no running tasks or History with the existing finished entry. No new jobs should start.

Run runningNarrow and failedNarrow separately. Each renders a synthetic mixed snapshot at 280 by 300 dp. Verify the two relevant rows, scroll to see the second status and tap Open Activity. These fixtures verify the requested tab via a local callback. Running includes Waiting for input and Running. Failed shows Needs review and Reviewed and targets Attention. No provider or actual failed job is required.

### Workspace job filters

Run dynamicJobFilter on the disposable fixture build. In Search jobs, type **orbit server**. Expect one of two jobs. Signal the fake completion from another console.

    adb -s emulator-5580 shell run-as com.legion.orion.rebuild touch cache/orbit-job-update

Expect zero of one with the filter retained. Clear it, verify Orbit build and tap Back. In jobLookupNarrow, search **j24** to match the single server in a list of 24.

For typedJobFilter, open Preview desktop UI, run the seeded lookup and append Meta to the filter. Signal cache/orbit-typed-jobs-recreate using the touch command above. Check OrbitMeta survives recreation, Android Back clears the filter and header Back restores the original command. Signal cache/orbit-typed-jobs-checked. Repeat with spokenJobFilter, confirm Show jobs and use cache/orbit-spoken-jobs-recreate and cache/orbit-spoken-jobs-checked. The voice editor should return and the marker must be absent from the Android saved-state parcel. Use fresh disposable clones for repeats.

### Inspecting synthetic jobs on OrionDesk36

Use a disposable emulator with the Orbit fixture workspace and no active jobs. With the orionJobFixture test APK installed, run each mode separately, for example

    adb -s emulator-5580 shell am instrument -w -e voice jobLookupNarrow -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

- jobLookupNarrow — search j24, tap Orbit job 24, check Attention and Job j24. Switch to Running, tap Orbit build and check Job active. Back to jobs should still show j24. Tap Back.
- failedNarrow — search old and inspect Orbit old in History. Return, clear, then inspect Orbit new in Attention. Return and use Open Activity.
- dynamicJobFilter — search server, inspect Orbit review in Running. In a fresh clone signal completion once with adb -s emulator-5580 shell run-as com.legion.orion.rebuild touch cache/orbit-job-update. Expect a changed-job notice. Android Back should retain server and show zero of one. Tap Open Activity. Each fixture checks persisted shell state on exit.

### Offline count reader

On a fresh disposable OrionDesk36 Orbit fixture, use the same instrumentation command as jobLookupNarrow with mode jobReadout. The reader is synthetic and asserts six exact phrases and six releases. Complete within three minutes.

1. Tap Read counts. Search server and close the keyboard. Confirm Read counts returns.
2. Read counts again. Signal completion with adb -s emulator-5580 shell run-as com.legion.orion.rebuild touch cache/orbit-count-update. Confirm zero of one with playback stopped.
3. Read counts and tap Stop reading. Clear the search.
4. Read counts and inspect Orbit build. Return to jobs.
5. Read counts and press Home. Return to the existing task via Recents and check that playback stopped.
6. Read counts and use Open Activity. Expect released=6 and instrumentation code -1.

### Voice conflict between synthetic panels

Use the OrionDesk36 disposable job fixture with mode readingConflict. Tap Narrate in the left column and Try voice in the right. Keep reading should leave Releases and Starts at 0. Repeat Try voice and choose Stop reading. Verify Releases 1 and Starts 0. Tap Try voice again, verify Starts 1 and choose Finish test. Expect code -1. This uses the real activity dialog with fake playback and a request counter. No microphone, permission request or provider is involved.

### Synthetic readout interruptions

Run the OrionDesk36 disposable job fixture with mode readingRoute. Tap Narrate, Disconnect and Gain. Expect Idle, Releases 1, Abandoned 1 and Starts 0. Tap Narrate, Duck and Gain. Expect Idle, Releases 2, Abandoned 2 and Starts 0. Finish test expects code -1. This exercises the focus event handler and reader with fake audio. Physical routing and Android TTS require separate verification.

### Live draft capacity on a narrow display

On disposable OrionDesk36 run fixture mode liveCapacity and open Preview desktop UI if needed. The test uses local synthetic text only. In the 280 dp panel check the 1024 warning, expand the transcript and scroll. Fill should show the limit warning above the scroller. Add should disable transfer and show the overflow message. Clear, Refill, then End & review in Ask Orion. Tap Add while Keep both is shown. Expect a changed-draft notice with 1023 left. Review again and tap Keep both. Code -1 requires a separate updated temporary draft, the original typed text intact, and unchanged jobs and windows.

### Synthetic landscape call

Run the disposable OrionDesk36 job fixture in liveLandscape mode and choose Preview desktop UI if offered. Its 600 by 180 dp container uses 1.3x text and a simulated throttled screen. Expand and scroll the long transcript. Tap Mute, Unmute and End & review in Ask Orion. Check Keep both is visible, then tap Append fragment. The old choice should disappear and the warning should show 1023 left. Tap Stop sharing, Clear and End call. Code -1 verifies the action sequence, original typed draft, windows and jobs. No media or real sharing is involved.

### Live review while resizing

Use disposable OrionDesk36 fixture liveResize. Open Preview desktop UI if offered. Expand the synthetic transcript and tap Narrow. Check that text still fills the scroll area. Tap End & review in Ask Orion, Wide, then Narrow. Keep both must survive both transitions. Tap Append fragment and confirm Keep both disappears and the count changes to 1023. Tap Wide, verify the changed-draft warning, then Clear and End call. Code -1 requires the original typed draft, no secondary editor, unchanged jobs and windows. These are in-place layout changes with a simulated call.

### Live review to local model

Use the disposable OrionDesk36 job fixture with mode voiceLoop. Leave the setup screen underneath the fixture alone. The synthetic speech and typed marker are held in memory. Choose End & review in Ask Orion, Keep both, then place the cursor at the end of Orbit request and append a space and edited. Tap Add draft for Orbit voice. Check the staged text before tapping Send reviewed. Expect Orbit answer. Choose Close and reopen and check Restored Orbit answer. Tap Start follow-up, Cancel turn and Retry turn. Expect instrumentation code -1.

The test uses the production Live review, Ask Orion sheet, custom HTTP client and transcript store. Draft transfer is acknowledged by an in-memory test callback. Send, session reconstruction and cancellation buttons are fixture controls. Reopening constructs a new session with the same conversation key. It does not restart Android or exercise the actual agent window. The server binds only to 127.0.0.1, rejects authorization headers and holds the follow-up stream open until cancelled. No provider or microphone is required.

### Production custom panel and Ask Orion staging

Run voicePanel on an idle disposable OrionDesk36 with the Orbit project. Use the same initial Live review steps as voiceLoop and verify the exact text Orbit request edited before Add draft. The production panel must show the synthetic Orbit project and a 127.0.0.1 endpoint. Tap Send message, wait for Orbit answer, then use the fixture Hide chat and Reopen chat controls. The reply should remain. Enter Followup and send. Once partial appears, tap Stop response. Confirm that Followup returns to the editor. Send it again. Expect code -1 and the baseline shell snapshot restored.

This mode uses an isolated DesktopPrefs connection, a fresh chat ID, the production stageAssistantDraft and CustomModelPanel, job registry, HTTP client and encrypted transcript store. It deliberately attempts a second stage into the occupied editor and requires rejection. It checks the three request bodies and two durable turns. It does not activate Ubuntu, execute tools, use real voice or test Android process death. The synthetic thread belongs only on a disposable emulator.

### Project tool availability

Run the disposable OrionDesk36 job fixture in toolAccess mode. Check the initial Tools off status, Chat in Orbit title and workspace picker. Dismiss the picker. Toggle Ready to see project suggestions and approval guidance, then Offline to hide them. Enter Orbit and tap Send message. Tap Ready and Send message again. Tap Offline and Resize, verify Tools off / Orbit and Chat options, close the sheet, then tap Send message and Finish. The synthetic sender records false, true and false with the same draft and session. It never opens a connection or invokes a tool.

Run voicePanel separately in emulator preview. All three HTTP requests must omit tools and tool_choice, including the retry. The ready-state simulation does not establish ARM Ubuntu compatibility.

### Unexpected tools and revoked approval

Run the opt-in fixture on a disposable OrionDesk36 clone with adb -s emulator-5580 shell am instrument -w -e voice toolRevocation -e disposable true com.legion.orion.rebuild.test/com.legion.orion.rebuild.JobFixture

The loopback server saves a baseline conversation and challenges two chat-only turns with an unexpected tool. One reply is JSON and the other is a stream left open after the first tool fragment. Both must fail in under three seconds without opening a review. The next request loses simulated workspace availability while waiting. A retry reuses the same tool ID, receives a stale approval for the earlier object and then a fresh denial. Expect six HTTP requests, a single tool response containing only the denial, zero fixture file contents, a retryable prompt after each failure, and two completed turns in history. No commands are executed. Timings are local test latencies only.

### Streaming response boundaries

Run the opt-in toolRevocation fixture command with mode streamEdges on a disposable OrionDesk36. No taps are needed. A local server splits a four-byte emoji across writes with a deliberate 60 ms pause, emits a final stop marker and keeps the connection open. The first turn must finish in under three seconds. The test then checks premature EOF, length truncation, invalid JSON, corrupt UTF-8 and a two-tool batch with incomplete second arguments. No review may appear. Finally it cancels a partial reply and retries. Expect code -1, eight requests, only two completed turns in history and no file contents. Timings cover synthetic loopback requests only.

### Long replies in the custom model panel

Run streamScroll in the disposable OrionDesk36 job fixture. The loopback server pauses after groups of 45 numbered lines. Confirm line 45 is visible and tap More to follow to 90. Scroll up within the response. Tap More to append through 135, then More again to finish. The lines in view should stay put. Tap Jump to latest, Size and Reopen. Check End of Orbit and Read reply in the short panel. Tap Follow up, scroll up, jump back down, then Stop response. Verify the cancel draft is back before tapping Finish. Expected code -1 requires two requests and only the completed turn in history. The numbered stream and transport controls are synthetic.

### timelineFollow

Use JobFixture with -e disposable true -e voice timelineFollow on an idle disposable x86 Orbit snapshot. The synthetic LazyColumn exercises the production TimelineFollow controller and UnsentMessage rows at full size and 310 by 240 dp. Checks tall reply growth, a search jump, recovery and unsent rows, explicit follow off, a single jump, another append and re-enabling. No agent process or network. Use streamScroll for the interactive custom panel gesture regression.

### nativeTimeline

Run JobFixture -e disposable true -e voice nativeTimeline on a read-only x86 Orbit clone. Each run creates a background synthetic window in that clone. The production AgentChatContent receives synthetic frames and no client. From Conversation actions find Nebula, select the match below grouped activity, tap More and Size and check the match stays at the top. Tap Jump to latest in the header. Open Agent controls, Display, turn auto-scroll off and tap Done. Tap End and check Read reply is clear. Jump again to reveal Recover text. Finish should return -1 and follow=off. Stop the disposable clone after testing.

### Long native transcript matches

In nativeTimeline tap More to reach 65 lines. Search for beacon (heading on line 39) and quasar (offscreen to the right inside the line 49 code block). Verify the whole word is visible and highlighted. Repeat at Size 310 by 380 dp. More and End must preserve the reading position. Jump to latest should still show Recover text. Finish returns follow=default if Display preferences were untouched.

### largeTimeline

Run the disposable nativeTimeline workflow with voice=largeTimeline. It adds 6,000 synthetic replies. Tap More, then use Find in thread. Search history (6,000 rows), narrow to history 5999 (one) and compare search field bounds. Replace sample with quasar immediately and check that only the code hit remains. Check jumps to history 5999 and to quasar at compact Size. End, Jump to latest and Finish should show Recover text and return -1 with unchanged follow preference.

### Custom model Find in thread

Use the existing streamScroll loopback fixture on an idle disposable Orbit clone. Tap More to get 90 lines. Open Find in thread from the full panel, search for line 34, tap its result and check the highlight. Tap More twice to complete the response while reading above the end. Tap Size and Reopen, then Chat options and Find in thread. Search for line 78 in the stored response, select it, and check Jump to latest. End the test with Follow up, Stop response and Finish. Each loopback page has a 90-second server timeout.

### liveSearch

On a disposable idle Orbit snapshot, run JobFixture with voice=liveSearch and disposable=true. It exercises the production live search across 30 frame updates of a 20,000-character synthetic reply, checks committed matches for flicker, switches to a new query at the tail, then replaces the message key. Expect code -1 and at least 20 verified frames. streamScroll independently checks the real loopback response key from first partial to completion and cancellation after reopening. Saved transcript keys are local to the restored snapshot.

### assistantFind

Use voice=assistantFind with disposable=true on a read-only OrionDesk36 clone only. The fixture writes a random synthetic transcript in the clone and uses isolated preferences and a synthetic Codex window. Wait for the sheet to settle. Tap Find in chat with Typed marker present. Search Orbit. Expect two hits, Orbit question and Orbit answer from history. A hidden thought also contains Orbit and must never appear. Open the answer, verify the highlight and Assistant label, tap Back and dismiss the main sheet. Expect -1, unchanged draft, jobs and windows, and no agent client.

### findSwitch

Disposable idle x86 Orbit clones only. This automated variant of assistantFind opens the production sheet with a typed marker and a separate simulated voice marker. It locates controls inside the target app via instrumentation, searches Orbit and waits for the fixture answer before each change. A project remap, a provider swap on the same window and a custom endpoint revision must each dismiss the previous results and restore the voice marker. The typed marker must survive switching drafts. The two loopback URLs only identify synthetic local transcripts. Neither is contacted. Expect endpoint stage and code -1.
