# Orion

Orion is a native Android workspace for development on ARM64 phones. The app runs its Linux tools and Android builds on the phone. A PC can install the debug build and collect test results over ADB.

## Workspace

- **Agents** opens Claude Code, Codex, Grok Build, Gemini CLI, Antigravity CLI, or a custom cloud command in the selected project. Each provider manages its own sign-in and permissions. The setup action installs or updates the vendor CLI in the shared Ubuntu installation.
- **Files** browses and edits project files, imports Android documents, and exports project source ZIPs. The editor detects changes on disk before saving, including edits from an agent.
- **Terminal** connects a touch-friendly terminal and hardware keyboard to a Linux PTY. Each project has its own persistent working directory and shell for the lifetime of the Android workspace.
- **Git** shows real status and diffs and stages and commits changes. Use the terminal for branches, remotes, and Git identity settings.
- **Build** runs the workspace's Gradle wrapper or builds the Java Android starter offline with an ARM64 JDK and Android SDK. The APK can be installed, launched, or saved from the same screen.
- **Linux packages** runs APT in Ubuntu. Use the terminal to work with other trusted ARM64 tool distributions.
- **Linux VM** boots a headless Debian 13 ARM64 guest with a persistent 16 GiB virtual disk and shares the Android workspace directory at `/projects`. The setup accepts the pinned Debian image from disk or downloads it and checks SHA-512.

There is no bundled local inference runtime or local model. Cloud agents need a network connection and a provider account. Sessions use a stable project path so CLI context stays with the project.

## Build and install

Use JDK 17, Android SDK 35, NDK 27.2.12479018, CMake 3.22.1, and the checked-in Gradle wrapper. The Git repository contains the source and checksums for the eight runtime assets. On a fresh checkout, use Python 3 and a matching local Orion Rebuild APK to restore Ubuntu, PRoot, the Debian VM boot files and QEMU, and the on-device Android toolchain. The restore script verifies every asset before replacing any files in the checkout.

```powershell
python tools/restore_runtime_assets.py C:\path\to\known-good-orion-rebuild.apk
.\gradlew.bat :app:assembleDebug
adb -s DEVICE_SERIAL install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk
```

If these assets are already present in your checkout, run the Gradle command directly. After a successful build, keep a local copy of the APK for future checkouts.

Open Orion Rebuild and create an Android app project. Use the Build screen to produce the starter APK. Android controls installation and may require the device owner's approval. A second C project lets you check independent files, Git status, terminal sessions, and agent history.

## Runtime details

`:app` manages projects, Compose screens, and the Ubuntu and Debian launchers. `:terminal` contains the PTY and local xterm.js renderer. `:buildtools` contains the Android toolchain and APK build and install paths. The scripts in `tools` reproduce the guest boot files and the development image from a test device.

Ubuntu ARM64 uses PRoot on the Android kernel. It shares project files directly with the editor and Git. Debian runs a separate kernel under QEMU software emulation. The guest needs more memory and takes longer to start, especially on older phones. The VM uses a 9p mount for projects. The separate Linux kernel enables testing of workloads that require systemd or containers. APT updates packages inside each Linux environment. Updating the VM's boot kernel and initramfs requires an updated Orion APK. Android's app sandbox applies to Orion and its subprocesses. The debug APK targets the legacy private-data execution behavior needed by this sideload build.

xterm.js and FitAddon include their license files in the terminal assets. The Ubuntu, OpenJDK, Android SDK, and AndroidIDE build tools were carried over from OrionAndroid's device runtime. The QEMU bundle uses Termux's ARM64 headless packages. The Debian kernel and initramfs come from the same pinned Debian cloud image used for the VM.

- [Termux package sources](https://github.com/termux/termux-packages)
- [QEMU documentation](https://www.qemu.org/docs/master/)
- [Debian 13 ARM64 image release](https://cloud.debian.org/images/cloud/trixie/20261123-2671/)
