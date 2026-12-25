# Orion

Orion is a native Android workspace for development on ARM64 phones. The app runs its Linux tools and Android builds on the phone. A PC can install the debug build and collect test results over ADB.

The [workstation roadmap](docs/workstation-roadmap.md) tracks the desktop workflows and device tests still ahead.

## Install Orion on Android

[Download Orion 0.1.0 for ARM64](https://github.com/srideep47/OrionRebuild/releases/download/v0.1.0/Orion-0.1.0-arm64.apk) or see the [release notes and checksums](https://github.com/srideep47/OrionRebuild/releases/tag/v0.1.0).

Open the APK on an ARM64 phone running Android 9 or newer and approve installation. Allow space for the APK and the unpacked Ubuntu filesystem. On first launch, wait for Ubuntu and Git setup, then open the workspace. In Terminal, run `git --version` to check the installation.

The compact release includes Ubuntu, PRoot, Git, the editor, terminal and agent setup. It installs as `com.legion.orion.rebuild.compact` with its own project storage. Android APK compilation and virtual machines require a developer build. Only debug builds support staging packs with ADB.

## Workspace

- **Agents** opens Claude Code, Codex, Grok Build, Gemini CLI, Antigravity CLI, or a custom cloud command in the selected project. Each provider manages its own sign-in and permissions. The setup action installs or updates the vendor CLI in the shared Ubuntu installation.
- **Files** browses and edits project files, imports Android documents, and exports project source ZIPs. The editor detects changes on disk before saving, including edits from an agent.
- **Terminal** connects a touch-friendly terminal and hardware keyboard to a Linux PTY. Each project has its own persistent working directory and shell for the lifetime of the Android workspace.
- **Git** shows real status and diffs and stages and commits changes. Use the terminal for branches, remotes, and Git identity settings.
- **Build** saves a Build command and a Run command for each project. Both run in a Linux terminal from the project root, with live output, exit status, and a Stop button. Android projects can also use the Gradle or offline **Build APK** workflow and install, launch, or save the APK from the same screen.
- **Linux packages** runs APT in Ubuntu. Use the terminal to work with other trusted ARM64 tool distributions.
- **Linux VM** boots a headless Debian 13 ARM64 guest or imports a bootable Ubuntu ARM64 desktop. Debian has a persistent 16 GiB virtual disk and accepts the pinned image from disk or a checksum-verified download. Both guests can mount the Android workspace directory at `/projects`.

There is no bundled local inference runtime or local model. Cloud agents need a network connection and a provider account. Sessions use a stable project path so CLI context stays with the project.

## Build and install

### Rebuild the public APK

Use Python 3, JDK 17, Android SDK 35, NDK 27.2.12479018 and CMake 3.22.1. Download the compact APK above to the project root. The restore script checks both Linux archives against [the pinned hashes](tools/runtime_assets.sha256).

```powershell
python tools/restore_runtime_assets.py --compact Orion-0.1.0-arm64.apk
.\gradlew.bat :app:assembleRelease -Porion.slimRuntime=true
```

Sign `app/build/slim-runtime/outputs/apk/release/app-release-unsigned.apk` with your own Android signing key before installing. For a locally signed debug build, use `:app:assembleDebug` with the same property.

### Full developer build

Use JDK 17, Android SDK 35, NDK 27.2.12479018, CMake 3.22.1, and the checked-in Gradle wrapper. The Git repository contains the source and checksums for the eight runtime assets. On a fresh checkout, use Python 3 and a matching local Orion Rebuild APK to restore Ubuntu, PRoot, the Debian VM boot files and QEMU, and the on-device Android toolchain. The restore script verifies every asset before replacing any files in the checkout.

```powershell
python tools/restore_runtime_assets.py C:\path\to\known-good-orion-rebuild.apk
.\gradlew.bat :app:assembleDebug
adb -s DEVICE_SERIAL install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk
```

If these assets are already present in your checkout, run the Gradle command directly. After a successful build, keep a local copy of the APK for future checkouts.

Open Orion Rebuild and create an Android app project. Use the Build screen to produce the starter APK. Android controls installation and may require the device owner's approval. A second C project lets you check independent files, Git status, terminal sessions, and agent history.

### Compact developer build

The default build above includes Ubuntu, the Android build kit, and the VM runtime. For a smaller debug APK, use the compact build. It includes Ubuntu and tools such as the terminal, editor, Git, and AI agent setup. Android builds and virtual machines use matching runtime packs.

With the runtime assets restored in the checkout, build the compact APK and create the packs you want to install.

```powershell
.\gradlew.bat :app:assembleDebug -Porion.slimRuntime=true
adb -s DEVICE_SERIAL install -r app/build/slim-runtime/outputs/apk/debug/app-debug.apk
python tools/runtime_packs.py create android-kit app/build/orion-android-kit-v1.zip
python tools/runtime_packs.py create vm app/build/orion-vm-v1.zip
```

Stage either pack on the debuggable Orion installation before opening that feature. If Orion is already open, retry setup after staging the Android kit. The stage command checks the pack and transferred files against this checkout’s pinned SHA-256 hashes. The app verifies each staged archive against its embedded lock before unpacking it.

```powershell
python tools/runtime_packs.py stage app/build/orion-android-kit-v1.zip --serial DEVICE_SERIAL
python tools/runtime_packs.py stage app/build/orion-vm-v1.zip --serial DEVICE_SERIAL
```

## License

Orion's original code is licensed under the [Apache License, Version 2.0](LICENSE). Bundled libraries, runtime packages, fonts, logos and upstream projects retain their own licenses. See [third-party notices and sources](THIRD_PARTY.md).

## Runtime details

`:app` manages projects, Compose screens, and the Ubuntu and Debian launchers. `:terminal` contains the PTY and local xterm.js renderer. `:buildtools` contains the Android toolchain and APK build and install paths. The scripts in `tools` reproduce the guest boot files and the development image from a test device.

Ubuntu ARM64 uses PRoot on the Android kernel for Orion’s editor, Git, and terminal. The Debian and Ubuntu VM profiles use separate kernels under QEMU software emulation. The guest needs more memory and takes longer to start, especially on older phones. The VM uses a 9p mount for projects. The separate Linux kernel enables testing of workloads that require systemd or containers. APT updates packages inside each Linux environment. Updated Debian boot files ship in Orion APK updates. Ubuntu uses the matching kernel and initramfs from its imported image. Android's app sandbox applies to Orion and its subprocesses. The debug APK targets the legacy private-data execution behavior needed by this sideload build.

### Ubuntu desktop images

Use **Linux VM → Import Ubuntu desktop ZIP** to import a prepared ARM64 Ubuntu guest. Put `ubuntu.qcow2`, `vmlinuz`, and `initrd` at the ZIP root, with `seed.iso` optional for NoCloud configuration. The QCOW2 disk must be self-contained and boot from `/dev/vda1` with the included kernel. Prepare the display server and desktop session inside the guest and use a kernel with VirtIO GPU support. Orion carries the desktop display and input over an app-private Unix socket. The **Console** control switches to the guest’s serial terminal. Once imported, **Boot Ubuntu desktop** starts the same persistent guest.

xterm.js and FitAddon include their license files in the terminal assets. The Ubuntu, OpenJDK, Android SDK, and AndroidIDE build tools were carried over from OrionAndroid's device runtime. The QEMU bundle uses Termux's ARM64 headless packages. The Debian kernel and initramfs come from the same pinned Debian cloud image used for the VM.

- [Termux package sources](https://github.com/termux/termux-packages)
- [QEMU documentation](https://www.qemu.org/docs/master/)
- [Debian 13 ARM64 image release](https://cloud.debian.org/images/cloud/trixie/20261123-2671/)
