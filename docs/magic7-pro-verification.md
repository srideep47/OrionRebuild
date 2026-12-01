# Honor Magic7 Pro verification

Orion Rebuild 0.1.0 ran on a physical Honor Magic7 Pro with Android 17 (API 37), ARM64, and 4 KiB memory pages. ADB installed the debug app and drove the test. Ubuntu, the Android and C builds, the Debian guest, and Docker ran on the phone.

## Workspace

| Check | Result |
| --- | --- |
| Terminal | Ubuntu prepared from a clean install. The real PTY resized to the touch layout, `uname -m` reported `aarch64`, and `dpkg --audit` reported no incomplete packages. |
| Projects | Created separate Android and C projects. Each opened a different Linux working directory and Git repository. Switching back restored the first shell and its file. |
| Editor and Git | Opened a terminal-created file in Files, edited it, and saved it. Staged the file and committed it in Orion’s Git panel. Verified the edited contents and commit from Git 2.43.0. |
| Ubuntu APT | Refreshed the Ubuntu repositories from the Linux packages panel and installed GCC 13.3, libc development headers, and Make in the terminal. |
| Native C | Built and ran the C starter in 0.28 seconds with `make -j4 run`. Built zlib 1.3.1 in 3.72 seconds with `make -j4` and passed its self-tests. |
| Android build | Built the starter in 52.773 seconds with initial toolchain and signing setup. A warm rebuild took 2.251 seconds. Exported the signed APK from Orion and verified its SHA-256. The APK installed through ADB and displayed “Built on this phone” when launched from Orion. |

Honor App Lock asked the owner to authenticate during the in-app install. The test verified the signed APK with the device package manager over ADB. The in-app install approval remains unverified on this phone.

## Cloud CLIs

For Claude model tests, the `.honorqa` package starts both the interactive Claude Code terminal and the native chat with `--model haiku`. In Claude's official web interface, verify **Haiku** is selected before sending a QA prompt. If that interface does not offer Haiku, stop at the sign-in or navigation check.

Orion's native Claude chat uses the official CLI's `--bare` mode, which accepts an Anthropic API key or a supported cloud provider's credentials and skips Claude subscription credentials. The official terminal UI retains its own sign-in flow. [Anthropic's bare-mode authentication documentation](https://code.claude.com/docs/en/headless#start-faster-with-bare-mode)

The Agents panel installed Claude Code 2.1.331, Codex CLI 0.172.0, Grok Build 1.0.92, Gemini CLI 0.71.1, and Antigravity CLI 1.5.16. Each installer exited successfully and reported its version. The custom agent entry ran `pwd` in the selected project. Provider sign-in and model requests were outside this test. Local inference stayed off.

## Debian and Docker

Orion imported the pinned Debian 13 disk and verified its SHA-512. The VM ran with eight virtual CPUs and 3,307 MiB of guest RAM. A console check 157 seconds after starting the VM confirmed that cloud-init had finished. The guest reported `aarch64`, kernel `6.12.118+deb13-arm64`, and `systemd` as PID 1. The Open project button mounted `/projects` over 9p and the guest wrote a file that Orion’s Ubuntu workspace could read.

Debian APT refreshed directly from the configured repositories and installed GCC 14.2, Make, and libc development headers. Docker Engine 28.5.2 ran a locally imported ARM64 image using `overlay2` and cgroup v2. The container verified `memory.max=134217728` and `cpu.max=50000 100000`, equivalent to a 128 MiB limit and half a CPU. This test uses a local image with networking disabled.

The same zlib 1.3.1 source built in 50.37 seconds with `make -j4` in Debian, and its self-tests passed. On this phone, the Ubuntu build was about 13.5 times as fast for this workload. The runs used each distribution’s packaged compiler and excluded configure time.

Orion’s Shut down button powered down Debian and the QEMU process exited.

## Fixes from this run

- The Android starter builder now stores and aligns `resources.arsc` before signing. Android 17 accepted the rebuilt sample.
- The VM now scales guest memory to what Android can spare, while retaining Android’s low-memory reserve.
- Terminal reattachment replays existing output without injecting historical terminal replies into the live shell.
- The PTY library now links with 16 KiB alignment. The app’s native libraries passed ELF and APK alignment checks. Full 16 KiB device coverage still needs a device with that page size and updated on-device binaries including `aapt2` and `zipalign`.

Gradle build and lint passed with zero errors and six warnings for library updates and the ARM64-only ChromeOS ABI check.
