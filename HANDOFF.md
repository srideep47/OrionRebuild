# Orion Rebuild handoff

Orion is the separate native Android project for an ARM64 Linux development workspace. The phone runs the editor, terminal, Git, toolchains, and cloud agent CLIs. A PC builds and sideloads Orion itself, prepares VM test images, and collects device results over ADB.

Use branch `codex/orion-rebuild` in the private rebuild repository. The original `OrionAndroid` project is a separate checkout. [srideep47/OrionRebuild](https://github.com/srideep47/OrionRebuild)

## Before moving to the new PC

1. **Transfer the bootstrap APK.** The current standard debug build is at `D:\Work\LegionStudios\ProjectOrion\OrionRebuild\app\build\outputs\apk\debug\app-debug.apk` and is about 544 MB. Its SHA-256 is `0020ebac3c7f9192fd09aaa56df89fcc640526902e29aae1732f7d3c2d1fc512`. All eight embedded runtime assets were checked against `tools/runtime_assets.sha256`. The restore script checks them again on the new PC.
2. **Keep signing continuity if updating the same phone.** Android requires the same signing certificate for an in-place update. Run `.\gradlew.bat :app:signingReport` on the original checkout to locate Orion’s debug keystore. Transfer that keystore privately if appropriate, or use a separate device for builds signed by the new PC. Compare both APKs with `apksigner verify --print-certs` before updating. The starter APK has its own on-device signing key. Android app backup is disabled, so export phone projects before any uninstall. Orion’s project ZIP export contains source files. Use Git to preserve and move repository history.
3. Set up GitHub access on the new PC. Sign in independently to any cloud agent you test. Keep GitHub tokens, CLI credentials, keystores, runtime archives, and VM images out of Git. Copy the separate Ubuntu desktop fixtures below if you plan to repeat that test.

You can also retrieve an installed Orion APK for asset recovery if Android permits the pull. The Honor Play was left with the desktop diagnostic APK. Use the saved standard build to match the bootstrap checksum above. Enable USB debugging, approve the new PC on the phone, and replace `PHONE_SERIAL` with the phone identifier from `adb devices -l`.

```powershell
adb devices -l
$phone = 'PHONE_SERIAL'
$packagePath = adb -s $phone shell pm path --user 0 com.legion.orion.rebuild |
    Where-Object { $_.Trim() -match '^package:.*/base\.apk$' } | Select-Object -First 1
if (!$packagePath) { throw 'Orion base APK not found on the selected phone.' }
adb -s $phone pull ($packagePath.Trim() -replace '^package:', '') .\orion-known-good.apk
```

## Build on the new PC

Install Git, Python 3, JDK 17, and Android Studio or the Android command-line SDK tools. Set `JAVA_HOME` to JDK 17. Install Android platform 35, platform-tools, NDK `27.2.12479018`, and CMake `3.22.1`. Set `ANDROID_HOME` to the SDK directory or let Android Studio create `local.properties`. The checked-in wrapper provides Gradle 8.9 and downloads its dependencies on the first build.

```powershell
git clone --branch codex/orion-rebuild https://github.com/srideep47/OrionRebuild.git
cd OrionRebuild
python tools/restore_runtime_assets.py C:\path\to\orion-known-good.apk
.\gradlew.bat :app:assembleDebug :app:lintDebug
adb devices -l
$phone = 'PHONE_SERIAL'
adb -s $phone install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk
```

Use `python3` and `./gradlew` on Linux or macOS. The restore command should report **8 runtime assets**. The output APK is `app/build/outputs/apk/debug/app-debug.apk`. The application ID is `com.legion.orion.rebuild`. Use a real ARM64 phone or an ARM64 emulator for runtime tests. The existing x86_64 emulator cannot exercise this ARM64-only APK.

The current standard build passed `:app:assembleDebug` and `:app:lintDebug` with zero lint errors and six warnings.

## What works and how to check it

- **Touch workspace and Linux.** Create two projects. Run `uname -m`, `pwd`, and `git status` in each terminal. Switch back to the first project to check its shell and working directory. Create a file in the shell, edit it in Files, then stage and commit it in Git. On the Honor Play, the dock moved from the bottom to the left in landscape and the pinned terminal kept its shell.
- **Project-defined Build and Run.** Set the commands on each project’s Build screen. They execute from the project root and report live output and exit status in Orion. C and Node.js projects exercised this workflow on the Honor Play. For the C starter, install `gcc`, `make`, and `libc6-dev` through Ubuntu APT, then try `make -j4` and `make run`.
- **Build and launch.** Use **Build APK**, **Save APK**, and **Launch app** in the Android starter. The warm build took 2.25 seconds on the Magic7 Pro. The verified sample was installed through ADB after Honor App Lock requested owner authentication during the Orion install flow. It displayed “Built on this phone” when launched from Orion.
- **Debian VM.** Use **Linux VM** and boot or import the pinned Debian 13 ARM64 disk. This 432 MB image is a separate download. `LinuxVm.kt` defines its URL and SHA-512. After boot, use **Open project**, confirm `/projects` is a 9p mount, and confirm a file created in Debian appears in the selected workspace. Debian APT, an offline Docker ARM64 container with CPU and RAM limits, and Orion’s shutdown control passed. Ubuntu built zlib in 3.72 seconds and Debian under QEMU took 50.37 seconds on the same phone.
- **Cloud agents.** On the Honor Play, Grok 4.7 Medium in YOLO mode edited a disposable C project, followed by Build, Run, and a Git diff. The other supported cloud CLIs passed setup and version checks. A custom command ran in the selected project. Keep local LLMs off until the project owner changes that scope.

The full [Magic7 Pro verification report](docs/magic7-pro-verification.md) records timings and fixes. The [README](README.md) explains the runtime assets and modules.

## Ubuntu ARM64 desktop test

**Linux VM → Import Ubuntu desktop ZIP** accepts a self-contained `ubuntu.qcow2` with its matching `vmlinuz` and `initrd` at the ZIP root. The guest boots its own Linux kernel and uses VirtIO graphics. Orion’s **Desktop** and **Console** controls switch between the private graphical display and serial console. The phone trials staged the prepared files through ADB under Orion’s debug UID. Import through the Android document picker still needs a clean-device test.

- **Honor Play, Android 9.** Ubuntu 24.04.5 ARM64 reached systemd on kernel `6.8.0-147-generic`. A separate 2D diagnostic boot used a virtual Cortex-A76, two vCPUs, 1,899 MiB of RAM, and Xorg with glamor disabled. Orion showed a 1024×768 test frame after roughly seven minutes. At 31 minutes, Xfce was still starting and Firefox’s localhost load and both GUI builds remained unverified. The phone used QEMU software CPU emulation. The test VM was stopped and the diagnostic APK and guest were left installed.
- **Computer control test.** The same Ubuntu disk ran Xfce in host QEMU. Firefox opened `http://127.0.0.1:8765/` and the server logged HTTP 200. The guest built an ARM64 GTK3 program from source, opened its window, and changed its label after a pointer click. Local LLMs stayed off in both tests.

Transfer the following files from the original Windows PC’s `%TEMP%\orion-ubuntu-desktop` directory before clearing it. Use the stock ZIP and standard APK for the ordinary systemd path. To recreate the 2D diagnostic profile, use the diagnostic APK and replace the `initrd` entry in a copy of the ZIP with `initrd-phone-graphics-2d`. Keep the entry name `initrd`. That profile uses Bash as PID 1. Device logs and screenshots are under `app/build/reports/honor-play` and the computer control screenshots are under `app/build/reports/ubuntu-host`.

| File | SHA-256 |
| --- | --- |
| `orion-ubuntu-xfce-arm64.zip` | `1d069cc85d5c71b7a89264bed68e98c0e5ef47e576d964e116f7904ee63d1638` |
| `initrd-phone-graphics-2d` | `b0a58bcffde254bd476a6cd182e677f5f6ebb9d0c4fea18c97cfb4cc8a74802b` |
| `orion-a76-dual-debug.apk` | `960c9402d69e5a884f1f4a9a0dd2be522eee16dae423067b416e49dd8c3cbd34` |

## Where to continue

1. **Retest the desktop on the Magic7 Pro.** Start with the stock Ubuntu desktop ZIP and test Android picker import. Time cold boot to a usable Xfce desktop. From an Xfce terminal, run `sh ~/orion-qa/run-browser.sh` to serve the loopback site and open it in Firefox. In another terminal, run `sh ~/orion-qa/build-gui.sh` to compile and launch `orion-smoke.c`, then verify the **Test touch** button. Record each milestone, guest RAM, and device thermal behavior.
2. **Make onboarding reproducible.** Add a versioned, checksum-verified way to provision the runtime assets and desktop image on a clean machine. The APK restore command is the current bootstrap path.
3. **Expand device and agent coverage.** Repeat the project-switching and edit/build/diff checks with the other cloud providers. Replace 4 KiB-aligned bundled Android tools such as `aapt2` and `zipalign` and test on a real 16 KiB device or emulator. Keep the Ubuntu workspace available for everyday builds and measure VM performance by device before changing resource defaults.
4. **Add update support.** Define independent update paths for the app, the runtime assets, and provider CLIs. Keep projects and VM data intact across updates. This build is a sideloaded debug build that uses legacy private executable behavior. A production distribution path still needs a supported runtime design and release signing.

The Compose workspace and project state are in `:app` (`Workspace.kt`, `WorkspaceViewModel.kt`, and `Projects.kt`). `LinuxRuntime.kt` runs the Ubuntu workspace via PRoot. `LinuxVm.kt` boots the Debian and Ubuntu guests under QEMU, and `DesktopViewer.kt` handles display and input. `:terminal` contains the native PTY and xterm.js bridge. `:buildtools` contains the Android SDK setup, offline APK builder, Gradle runner, and package installer.

The longer-term goal is a touch-first alternative to an ARM Linux development PC, with several projects and agent-led development. Android’s app sandbox sets the current access boundaries. Desktop Linux compatibility and GPU workloads still need device-specific validation. The custom MNN and peer-to-peer model harnesses are deferred while local-model work is paused.
