# Core workstation tests on the Honor Play

Tested on 30 November 2026 on the physical Honor Play (COR-AL00, Android 9, API 28). The installed package was `com.legion.orion.rebuild.honorqa`, labeled **Orion Rebuild (Test)**. The APK SHA-256 was `82e4e346812b0da756b7eca043b20480598f6b47a66847fa3fae90a4544a825e`. The phone was connected to the PC for debugging. The earlier battery-only test was stopped before USB was disconnected.

| Workflow | Observation |
| --- | --- |
| Create an Android project | Created **Honor Core QA** through Orion with the Android starter and Git initialization selected. The project had a `main` branch and its own generated Android package name. |
| Run Linux tools | The project terminal ran ARM64 Ubuntu, Python 3.12.3 and Git 2.43.0. A Python calculation returned the expected result of 14. |
| Edit and save | Created a text file through Files, saved typed text, and checked its exact on-disk contents. Closing and reopening the document in the editor restored the same text. |
| Navigate and resume | A shelf swipe switched tools. Overview found the original Files window by its open filename. Pressing Android Home and launching Orion again restored the window ID, file and saved text. |
| Preview a local server | A Python HTTP server ran in the project’s Ubuntu terminal while other windows were open. Orion Preview fetched the page over the phone’s loopback interface. Both the server request and the rendered HTML heading were verified. |
| Use source control | The Git panel showed the new project files, staged them and created commit `7e1dc11b1461` in the phone’s QA repository. Refresh showed a clean `main` branch. |
| Launch a custom agent command | **Agent tools → Run a custom cloud agent** launched a local test command, captured its exact output and recorded a successful job. This exercised command launching without signing in to a provider. |
| Inspect Ubuntu packages | **Install tool → Installed** listed the guest’s real Bash and Git packages. **Refresh** fetched and processed package indexes from the configured Ubuntu repositories. |
| Install a compiler and run a native binary | Orion’s package installer downloaded 11.3 MB and installed TinyCC and development headers. In the project terminal, TinyCC 0.9.27 built `honor-core-check.c` as a 64-bit AArch64 ELF executable. It ran on the phone and printed `Honor ARM build OK`. The Ubuntu test environment retains the compiler. All core QA jobs finished. |
| Configure project commands | With literal text saved in both fields, **Build** ran `python3 -m zipfile -c /tmp/honor0657405b.zip app/src` and **Run** listed the archive. The run output included the project’s `AndroidManifest.xml`. |
| Build an Android APK | From **Build & Run → Build APK**, the first build extracted the offline Android tools, compiled Java, produced DEX, aligned and signed the starter APK in 98.409 seconds. The phone continued accepting editor and window input during the build. |
| Verify the APK | The 8,589-byte artifact passed independent ZIP, DEX, alignment and Android 9 signature checks. Its generated package was `com.legion.orion.sample.p0657405b73224cd592683351a976cf9d`, with a launcher activity and minimum SDK 28. SHA-256 was `c3eb3a7538279958322bb0ca969d5071d5e8dfe5452b9be19a0ce77f7e190728`. |
| Install and launch | Orion’s **Install APK** opened Android’s installer. Android recorded Orion as the installer, and the installed APK matched the verified file byte for byte. **Launch app** opened the generated activity and displayed **Built on this phone**. The previously installed sample retained its own package. |

The owner approved leaving **Install unknown apps** enabled for **Orion Rebuild (Test)**. [Screenshot of the generated app running on the Honor Play](honor-core-app-launched.png)

## Command entry on the Honor keyboard

With SwiftKey active, ADB-simulated typing into **Build & Run → Commands** changed `python3 -m zipfile` into `Python - m zip file`. Orion saved the changed text. The Build job ran that text and exited 127 because Bash could not find `Python`. A package-name field also changed a typed token before submission. This observation covers the simulated typing path on this device. For the retest, Android’s accessibility test API set the exact command strings in the same fields. After pressing **Save**, both the saved strings and their successful execution were verified.

## Coverage limits

The fresh Ubuntu environment had no `cc`, `gcc` or `clang` on its command path before the TinyCC install. Node.js and the Claude Code, Codex, Grok and Antigravity command-line programs were also absent. Provider sign-in, model responses, a Gradle-wrapper build and the separate Debian desktop VM were outside this run.
