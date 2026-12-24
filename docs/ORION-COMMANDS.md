# Orion commands and trusted owner mode

Open **Ask Orion → Gemini Live** to speak or **Ask Orion → Type to control** to work silently. Wait for **Owner mode**. No screen or camera feed is required. The regular provider chat retains its original account and permissions.

## What to try

- “Check available memory, battery temperature and recommended build workers.”
- “Create a project called Orbit and make a README.md containing our test plan.”
- “In Orbit, run pwd and tell me the result.”
- “Ask Codex in Orbit to read README.md. When it finishes, tell me what it found.” Then ask for a follow-up in the same chat.
- “Show my current tasks.” “Open Terminal.” “Put Files and Editor side by side.”

## Current coverage

| Surface | Operations | Constraints |
| --- | --- | --- |
| Windows | List, open, focus, minimize, maximize, float, split, adjust in pixels, close, show Home | Changes that require a particular layout depend on the display. Close checks active jobs and unsaved editors and asks for review. |
| Projects | List, create, open, inspect, query prerequisites | Name the project if it is ambiguous. Terminal and delegate use Projects/Orion Assistant from Home. |
| Files | List, search filenames, read, create, replace, open in Editor, Trash | Whole-file writes. No symlinks or hidden path components. Close an editor before changing an open file. Trash and empty replacement require review. |
| Ubuntu | Single-line terminal and multiline Bash, job output, input to an interactive terminal | A fresh PTY runs in the background. Input into an existing shell always requires review. Each command has its own environment. |
| Agents | New chat, background handoff, task state, result, follow-up to latest unmodified chat | Supported adapters are Codex, Claude Code, Grok Build and Antigravity. Each needs a working installation and provider account. Provider approvals remain separate. |
| Android development | Project doctor, android.build, build job output | Installation and launch use existing orionctl commands and Android confirmation. |
| Linux and Blender | Discover and launch Linux apps, Blender status and scene inspection | A launch or scene inspection asks for review. Inspection needs the Blender plugin. Scripts use the existing Blender CLI. |
| Browser | Open HTTPS or loopback, scroll, back, forward and reload | No arbitrary DOM scripting. Test page load independently. |
| Desktop controls | Discover enabled labels and press a unique match after review | No arbitrary coordinate taps. Approvals, protected fields and Android dialogs stay manual. |
| Device | RAM, processor count, thermal state, storage, battery level and temperature, recommended build budget | Temperature is the battery sensor where available. It is not the CPU temperature. |
| Android panels | Wi-Fi, Bluetooth, Battery Saver and Orion app settings | The user reviews before switching out of Orion. Leaving the app ends Live. These shortcuts do not modify settings. |
| History | Recent actions, open jobs, live counts, needs-input state | Up to 32 local operation receipts record time, operation name and dispatch outcome. No command text or captured output is stored in those receipts. |

## Whole app and phone

Orion's assistant has one direct tool for everything in `orionctl app help`: windows, projects, files, sessions, jobs, settings, plans, Linux apps and the phone. Several commands can go in one call and stop at the first failure. Ordinary projects never get it.

- **Plans.** `plan "Goal | step | step"`, then `plan.start N` and `plan.done N`. The plan is saved before each step. After a restart Home offers **Carry on**.
- **Other apps.** `phone.open`, `phone.screen`, `phone.tap`, `phone.hold`, `phone.type`, `phone.scroll`, `phone.key`, `phone.wait`, `phone.picture`. Off until the owner turns on **Orion phone control** in Android's accessibility settings. Orion asks once per app and again before a press that sends, spends, agrees or deletes. System dialogs, permission screens, payment apps, password managers and password fields are always closed, and one-time codes are hidden. **Stop** stays on screen and holds until the owner writes something new. What is read goes to the chosen AI provider.
- **Servers.** Any agent can run `orionctl jobs.start "COMMAND"`. It asks for approval like other commands and shows as a job that can be stopped.

## Codex preference

New Codex threads prefer GPT-6.2 Sol with high reasoning. Fresh Codex terminal launches receive an explicit model and reasoning option. Owner handoffs check both catalog choices and the actual selected settings before sending. Missing choices stop the submission. Ordinary conversation resume retains its saved model. Manually selecting a different model in a standalone chat remains possible.

## Trust and data

**Full control of Orion** defaults to on in Gemini Live settings on this personal build. Stop control pauses new commands. Ending a call or revoking control does not cancel launched work. Use Activity to stop those jobs. The assistant can request a reviewed cancellation of its own job. A new grant requires fresh speech with a transcript or an explicitly submitted typed request.

Orion automatically runs project actions and common developer commands such as pwd, git status, npm test and ./gradlew assembleDebug. Arbitrary Bash is available through the command review, including scripts, pipes and redirects. Review timed requests on the phone. Never assume a project is safe because a build tool is familiar. Project code and delegated providers have their own permissions. Command classification is not a sandbox. Only use owner mode with trusted workspaces.

Gemini can receive project names, paths, tool results and sensitive file contents even without images. Recent output is bounded. Basic masking can miss secrets. Project jobs and provider chat history retain their normal records. The assistant receives no previous conversation automatically. Task handles, follow-ups and output requests are limited to the current grant. Read provider history or Activity after reconnecting. A grant ending does not replay requests.

## Interfaces

The in-process tools are `orion_control` and `orion_workspace`. They invoke Kotlin services directly. Linux uses `orionctl` over an Android local socket with a peer UID check and a workspace token. A process in that workspace can inherit the token. Do not expose the token to another app or treat it as an identity for a particular AI. No TCP listener is added.

```sh
orionctl capabilities
orionctl system.status
orionctl workspace.status
orionctl jobs.list
orionctl window.list
orionctl doctor
```

For an MCP client inside an Orion workspace, configure the command `/usr/local/bin/orionctl` with the single argument `mcp`. It implements the [stdio transport](https://modelcontextprotocol.io/specification/2025-06-18/basic/transports) and [initialization handshake](https://modelcontextprotocol.io/specification/2025-06-18/basic/lifecycle) for version 2025-06-18. It exports five read-only tools covering resources, workspace, jobs, windows and doctor. No owner, arbitrary shell or credential operations are offered over MCP.
