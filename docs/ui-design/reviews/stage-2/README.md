# Stage 2 · Background jobs and the workstation shell

Start at **Home**. Tap a project to open its launcher. In a window, tap the grid for **Overview**, swipe the window title left or right to switch windows, or swipe up from the shelf to go Home. Long-press a card in Overview for its window menu.

**Close window** leaves its job running. Open the card under **Background** to reconnect. **Stop job…** asks for confirmation. Orion keeps an ongoing Android notification while work is active. In **Settings → Battery and background**, the CPU switch controls whether running jobs keep the processor awake while the screen is off. It defaults on and can increase battery use. Orion releases the lock when all jobs finish or wait for input.

## What runs in the background

The application owns PTY sessions and user-started work. The Activity and its composables attach to that work. The foreground service observes the registry and updates one notification as jobs start and finish. The registry tracks Ubuntu and Android terminals, agents, build and run commands, APK builds, package operations and VMs. A terminal remains active while its shell is open. Orion also supplies a plain Android shell from the Terminal toolbar.

The workspace stores window IDs, project links, recent order, pins, scroll positions, return points and job metadata. It keeps bounded terminal output in app-private storage. If Android ends Orion, the next launch marks previously live work **Interrupted**. Restart creates a new process. A build needs explicit confirmation before it runs again. Provider sessions open through their own CLIs.

Run development servers in the foreground of their terminal command so Orion can supervise the shell and its children. A program that deliberately creates a new Linux session can outlive that terminal’s Stop action.

The browser and preview wrappers retain a live page while switching windows in the same Activity. They save the address and scroll position for reopening. If Android ends the web renderer, the preview offers **Reload page** and a terminal offers **Reconnect terminal display**. Android controls WebView execution and resource reclamation.

## Emulator review

The reference viewport was **412 × 915 dp** on Android 16 (API 36). The x86_64 emulator loads the app through ARM translation. Its translator reported `Unsupported guest syscall number in PR_SET_SECCOMP` when starting the bundled Ubuntu PRoot terminal. That job exited with status 134. Background tests used a real Android PTY under Orion’s app UID. Physical Honor performance, provider sign-in, APK builds and QEMU guest workloads were outside this run.

| Action | Observed result |
| --- | --- |
| Press Android Home | The running shell script advanced from heartbeat 1 to 3 with the same child PID. |
| Turn the screen off | The script advanced from heartbeat 3 to 7. Android reported Orion’s partial wake lock. |
| Close the Orion terminal window | The script advanced from heartbeat 41 to 43. Overview listed the window under Background. |
| Remove Orion’s task from Recents | The script advanced from heartbeat 75 to 77. The foreground service and wake lock remained active. |
| Reopen the Background window | The same child continued from heartbeat 114 to 117. |
| Toggle the CPU setting | Disabling it released the lock while the process and foreground service continued. Enabling it reacquired the lock. |
| Confirm Stop on a shell with a separate long-running child | The heartbeat stopped, both test PIDs disappeared, and the last-job notification, foreground service and wake lock were removed. The first test build left a child alive. The corrected implementation terminates the PTY’s process groups and session members. |
| Force-stop Orion and relaunch | The process and service stopped. Recovery showed the interrupted job. Explicit Restart produced a fresh job ID. |
| Open tools in two projects | Overview listed 13 open windows belonging to the two test projects. Searching by window title and applying the Running filter returned the expected matches. |
| Jump from Files to a job in Activity and tap the return chip | The same Files window returned with identical visible filenames and identical pixel bounds for every visible row in a 90-file directory. |
| Swipe the shelf | A horizontal swipe focused another window. An upward swipe opened Home. |
| Search for an open file and close its edited window | Overview found the correct editor by filename. **Keep editing** restored its draft. **Discard and close** closed the window and preserved the original file on disk. |
| Install the final APK over the test build | All open-window IDs and the pinned Files window survived the update. Searching for a phrase that appeared only in the Ubuntu launch transcript found the terminal that produced it. |
| Switch away from a live localhost preview | A tap changed the test page’s button text. After opening Settings and finding the same Preview in Overview, the button still showed the changed text, with an identical rendered image region. |
| End the terminal’s WebView renderer | On the final APK the terminal displayed output written while on Android Home. After terminating only its renderer, **Reconnect terminal display** replayed the output and accepted a fresh command on the original shell PID 14071. Exiting the shell left zero active jobs, ongoing notifications and job wake locks, and stopped the foreground service. |

Android’s notification permission controls visibility in the drawer. On this upgraded emulator, the system initially kept notifications off. Enabling them through Orion’s Notifications shortcut showed one ongoing notification. Foreground work can continue with notifications disabled. [Android notification permission](https://developer.android.com/develop/ui/compose/notifications/notification-permission)

The debug APK assembled, release Kotlin compiled, and debug lint finished with 0 errors and the same 7 warnings as Stage 1. All eight packaged Ubuntu, VM and Android toolchain assets passed their checksum checks.

## Honor Play screen-off test

On 30 November 2026, the physical Honor Play (COR-AL00, Android 9, API 28) ran the new Stage 2 build **Orion Rebuild (Test)** alongside the existing installation. The installed test package was `com.legion.orion.rebuild.honorqa`. Its SHA-256 matched the host test APK, `82e4e346812b0da756b7eca043b20480598f6b47a66847fa3fae90a4544a825e`.

A script started from Orion’s bundled Ubuntu terminal wrote its PID, sequence number and timestamp into the QA project. On Android Home it advanced from tick 1 to 16. With the app still in the background and the display fully off, it advanced from tick 17 to 189 in 180 seconds. PID 17275 and the Orion job ID stayed the same. The largest gap between recorded timestamps in that interval was two seconds.

Orion held its foreground service and CPU wake lock during the screen-off test. The job exited normally after 190 timestamps. The test app then had zero active jobs and released the service and wake lock. The phone was charging over USB throughout. Longer battery-only operation remains unverified.

The same build was used to test the editor, source control, terminal, localhost preview and Android build and install workflows. [Core workstation test results](honor-play-core.md)

## Screen comparisons

Each pair shows the emulator on the left and the supplied design on the right.

- [Home, Overview and Launcher](shell-review.png) show the final installed APK with the two test projects and a pinned Files window.
- [Activity, window menu and shelf](jobs-review.png) show a real job result, the menu for a running terminal and the return chip back to Files. The shelf comparison uses the job output opened during the return-position test.
- [Recovery](recovery-review.png) shows the interrupted shell after an Android force-stop. The final APK corrects the singular wording for one interrupted job.

## Implementation

| Source | Responsibility |
| --- | --- |
| [Shell model and service](../../../../app/src/main/java/com/legion/orion/rebuild/shell) | Atomic workspace snapshot, window navigation, process callbacks, job recovery, wake lock, foreground and actionable notifications. |
| [Compose shell](../../../../app/src/main/java/com/legion/orion/rebuild/ui/shell) | Home, shelf, Overview search and filters, project launcher, attention sheet, window actions and Recovery. |
| [Workspace host](../../../../app/src/main/java/com/legion/orion/rebuild/ui/ShellWorkspace.kt), [tool panels](../../../../app/src/main/java/com/legion/orion/rebuild/ui/Workspace.kt), [page previews](../../../../app/src/main/java/com/legion/orion/rebuild/ui/PreviewWindow.kt) | Route tools into project windows, track view state, and retain the original project, file, Git, agent, build, package and VM operations. |
| [Workspace runtime](../../../../app/src/main/java/com/legion/orion/rebuild/ui/WorkspaceViewModel.kt), [PTY](../../../../terminal/src/main), [build tools](../../../../buildtools/src/main/java/com/legion/orion/runtime/buildtools) | Own processes independently of Activities, reconnect terminals, capture output, cancel work and report actual exit results. |

## Scope and design decisions

- The shell renders actual projects, counts, permissions and output. Empty lists, fewer rows and shorter titles change the appearance from the populated design samples. Continue uses a captured pane thumbnail when available and a tool icon otherwise.
- Emulator captures include Android’s status and gesture bars. The supplied design images show only the Orion surface. The launcher height also varies with the available tools and the current project’s recent files.
- Each tool retains its existing working panel inside the shell. Stage 3 covers the new split and IME layouts. Stage 4 covers the visual overhaul of the development tools. The previous wide-screen side terminal remains available.
- The launcher offers full screen and background placement. Split placement belongs with Stage 3. Installed tools include the existing Gemini CLI and VM controls. The Orion Agent entry links to the existing custom CLI option while the integrated provider harness awaits Stage 5.
- Allow, Deny and direct reply require a genuine pending input request from the job. The notification and response interfaces support those actions. Provider-specific detection remains a Stage 5 integration. A failed job has an actionable link to its saved output.
- Stock Android can end an app, and device battery policies vary. The foreground service covers ordinary background use. Recovery handles process loss. The open hardware question is how many concurrent workloads the Magic7 Pro can sustain under its normal battery and thermal settings.
