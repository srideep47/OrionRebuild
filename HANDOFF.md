# Orion Rebuild handoff

Orion is the separate native Android project for an ARM64 Linux development workspace. The phone runs the editor, terminal, Git, toolchains, and agent CLIs. A PC is used to build and sideload Orion itself and to drive device tests over ADB.

Use the private [srideep47/OrionRebuild repository](https://github.com/srideep47/OrionRebuild) on branch `codex/orion-rebuild`. The tested app source is commit `018f9198e217400a380268d479d59657f5a8749b`. The original `OrionAndroid` project is a separate checkout.

## Before moving to the new PC

1. **Transfer the known-good Orion debug APK.** On the current PC it is at `D:\Work\LegionStudios\ProjectOrion\OrionRebuild\app\build\outputs\apk\debug\app-debug.apk`. It is about 543 MB. The SHA-256 of this exact tested copy is `093418f50c51a8210f568c07040d87c410021ae4234571cf94258fb0a56c0643`. The eight runtime archives are stored inside this APK and verified separately by the restore script.
2. **Keep signing continuity if updating the same phone.** Android requires the same signing certificate for an in-place update. Run `.\gradlew.bat :app:signingReport` on the original checkout to locate Orion’s debug keystore. Transfer that keystore privately if appropriate, or use a separate device for builds signed by the new PC. Compare both APKs with `apksigner verify --print-certs` before updating. The starter APK has its own on-device signing key. Android app backup is disabled, so export phone projects before any uninstall. Orion’s project ZIP export contains source files. Use Git to preserve and move repository history.
3. Set up GitHub access to the private repository on the new PC. Authenticate independently for cloud agents when testing them. Keep GitHub tokens, CLI credentials, keystores, and runtime archives out of Git.

If you have the Magic7 Pro with Orion still installed, you can retrieve the APK with ADB. Enable USB debugging, approve the new PC on the phone, and replace `PHONE_SERIAL` with the phone identifier from `adb devices -l`. If Android blocks the pull, use the saved APK from the original PC.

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

## What works and how to check it

- **Workspace and Linux.** On the Magic7 Pro (Android 17, 4 KiB pages), create one Android starter and one C starter. Open each terminal, run `uname -m`, `pwd`, and `git status`, and switch between projects. Create a file in the shell, edit it in Files, then stage and commit it in Git. Refresh APT in Linux packages and run `make -j4 run` in the C starter after installing `gcc`, `make`, and `libc6-dev`.
- **Build and launch.** Use **Build APK**, **Save APK**, and **Launch app** in the Android starter. The warm build took 2.25 seconds on the Magic7 Pro. The verified sample was installed through ADB after Honor App Lock requested owner authentication during the Orion install flow. It displayed “Built on this phone” when launched from Orion.
- **Debian VM.** Use **Linux VM** and boot or import the pinned Debian 13 ARM64 disk. This 432 MB image is a separate download. `LinuxVm.kt` defines its URL and SHA-512. After boot, use **Open project**, confirm `/projects` is a 9p mount, and confirm a file created in Debian appears in the selected workspace. Debian APT, an offline Docker ARM64 container with CPU and RAM limits, and Orion’s shutdown control passed. Ubuntu built zlib in 3.72 seconds and Debian under QEMU took 50.37 seconds on the same phone.
- **Agent-first workflow.** The setup screens successfully installed Claude Code, Codex CLI, Grok Build, Gemini CLI, and Antigravity CLI. The custom command ran inside the selected project. Provider authentication and a live edit/test loop remain to be verified. Keep local LLMs off until the project owner changes that scope.

The full [Magic7 Pro verification report](docs/magic7-pro-verification.md) records timings and fixes. The [README](README.md) explains the runtime assets and modules.

## Where to continue

1. **Make onboarding reproducible.** Add a versioned, checksum-verified way to provision the runtime inputs on a clean machine. Use redistributable sources or documented local install steps. Keep APK restoring as the current bootstrap path.
2. **Verify the core agent workflow.** With a developer-owned provider account and a disposable project, verify that an agent can open the selected project, edit a file, run tests, and leave a diff for review. Verify switching projects while a session is active. Then finish Orion’s own install-and-launch check with the device owner approving the Honor prompt.
3. **Expand device coverage.** Keep Ubuntu as the default for everyday builds and Debian QEMU for workloads that need a separate kernel, systemd, or containers. Replace 4 KiB-aligned bundled Android build tools such as `aapt2` and `zipalign`, then test terminal, VM, and on-device Android builds on a real 16 KiB device or emulator. Measure responsiveness, memory, thermal behavior, and build scaling on both low- and high-end phones before changing resource defaults.
4. **Add update support.** Define independent update paths for the app, the runtime assets, and provider CLIs. Keep projects and VM data intact across updates. This build is a sideloaded debug build that uses legacy private executable behavior. A production distribution path still needs a supported runtime design and release signing.

The Compose workspace and project state are in `:app` (`Workspace.kt`, `WorkspaceViewModel.kt`, and `Projects.kt`). `LinuxRuntime.kt` runs Ubuntu via PRoot and `LinuxVm.kt` boots Debian under QEMU. `:terminal` contains the native PTY and xterm.js bridge. `:buildtools` contains the Android SDK setup, offline APK builder, Gradle runner, and package installer.

The longer-term goal is a touch-first alternative to an ARM Linux development PC, with several projects and agent-led development. Android’s app sandbox sets the current access boundaries. Desktop Linux compatibility and GPU workloads still need device-specific validation. The custom MNN and peer-to-peer model harnesses are deferred while local-model work is paused.
