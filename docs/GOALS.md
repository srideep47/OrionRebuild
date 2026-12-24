# Orion goals and targets

Everything the owner has asked for in the redesign, as one checklist. Started 22 December 2026.
Update it whenever a goal is added or its state changes. The redesign is finished only when every line is `Done`.

| State | Meaning |
|---|---|
| **Done** | Built and checked. The last column says how. |
| **Built** | The code is there and compiles, but it has not been fully checked on a phone. |
| **Started** | Partly built. |
| **Open** | Not started. |

## 1. Direction

| # | Goal | State | How it was checked, or what is left |
|---|---|---|---|
| 1.1 | A supreme mobile replacement for PC development | Started | Linux programs, Android and web work run on the phone. Open: real daily use by the owner |
| 1.2 | Understand the whole project, its code and the earlier ChatGPT session | Done | Read before the redesign began |
| 1.3 | A new UI and UX from scratch, not a restyle | Done | Home, agent apps, chat, Ask Orion, tools, accounts and settings rebuilt and seen on the Redmi. Git accounts and the first-start setup were not opened in the final build. The owner judges the look |
| 1.4 | The original Orion desktop Home back, and improved to the best possible UX | Done | Redmi, portrait and both landscape sides: wallpaper, sections, Continue cards, Ask Orion bar and dock |
| 1.5 | Desktop-level experience, control and flexibility: floating and split windows, taskbar, menu bar | Built | Split, floating windows and edge taskbar on the Redmi. The wide desktop with menu bar, widgets and dock was seen on a simulated 1080p monitor, not a real one |
| 1.7 | Every AI agent is its own app | Done | All four agents and Orion Agent opened as apps on the Redmi |
| 1.8 | Keep "Who should do it?" as a quick way to start work | Built | The picker opens on the Redmi with everyone in it. Starting work through it was not tried |
| 1.6 | Keep every existing feature and option | Built | Compared 418 button and menu labels with the version before the redesign: 58 were gone or reworded, and were matched to current actions by reading the code, not by using each one. No model function was removed |

## 2. How it should feel

| # | Goal | State | How it was checked, or what is left |
|---|---|---|---|
| 2.1 | Calm: two or three visible actions per screen, the rest behind one menu | Done | Seen on every main screen on the Redmi |
| 2.2 | Deadly fast and smooth | Done | Optimised build on the Redmi: cold start 289 to 427 ms over four starts, 0.5 to 0.8% late frames over 2,254 frames while recording the screen |
| 2.3 | As light as possible | Built | Idle CPU 0 to 0.3%, about 200 MB memory. The APK is 522 MB because it carries Linux and the Android build tools |
| 2.4 | The best animation: messages, sending and transitions like the Claude app | Built | Sending, replies, menus and sheets recorded. The owner judges the feel |
| 2.5 | Composer moves with the keyboard, and the keyboard drops on send | Done | Portrait and landscape on the Redmi |
| 2.6 | Intuitive and different ways to interact | Done | Long-press menus, edge taskbar, holding a title for its layout |
| 2.7 | Organised, professional, extremely good looking | Built | Waits for the owner's judgement |

## 3. AI agents

| # | Goal | State | How it was checked, or what is left |
|---|---|---|---|
| 3.1 | Agent apps feel like the Claude Code and Codex desktop apps | Done | Codex: real turns, folded steps, approval, tables, file cards, Changes, Files, Terminal, Preview and Apps on the Redmi |
| 3.10 | The old settings with dropdowns back in the agent apps | Done | Checked in Codex on the Redmi |
| 3.11 | Every Orion tool reachable from inside an agent app | Done | Checked in Codex on the Redmi |
| 3.12 | Agents can use Orion's browser: open, read, click and type | Done | Redmi, 24 December: Codex served a page, typed a name, clicked the button and read the answer in Orion's browser |
| 3.2 | Claude Code works from Orion | Done | Signed in by the owner with a subscription, answered on Haiku with low effort in its own screen. Orion's own chat view for Claude needs an API key |
| 3.3 | Codex works from Orion | Done | Full turns, a file written and run, and saved chats that wake on the next message |
| 3.4 | Antigravity works from Orion | Open | Installed. Orion cannot see its sign-in; needs the owner and a recorded session |
| 3.5 | Grok Build and the custom Orion Agent work in the new design | Started | Grok has no saved sign-in, and its page now says so. The custom model needs a connection |
| 3.6 | Orion Agent looks and behaves like Gemini Live | Built | New call screen; a real call is tested only together with the owner |
| 3.7 | Orion Agent is "our Jarvis": knows the work, speaks up, acts | Built | Listed windows, opened and closed Settings on request by typing. Speaking up needs a real call |
| 3.8 | Live continues outside the app, like Gemini | Built | Notification with End call and Mute, optional floating button, ends after three quiet minutes. Not run yet |
| 3.9 | The chat box turns into the Live bar | Built | The bar grows into the call and folds back, recorded on the emulator with invented sound. Not seen in a real call |

### Orion Agent, from the earlier ChatGPT session

| # | Goal | State | How it was checked, or what is left |
|---|---|---|---|
| 3.20 | One assistant called Orion, whichever model powers it, by typing or talking | Built | Typing works on the Redmi with Codex behind it. A spoken test needs the owner |
| 3.21 | Full command-line control instead of tapping the screen, for everything in the app | Built | On the Redmi: windows, apps, projects, files, jobs and plans by typing. Settings, sessions and phone commands are not all tried |
| 3.22 | That control is secure | Done | `orionctl app status` from an ordinary terminal on the Redmi was refused |
| 3.23 | Controls are on by default | Built | Check on a fresh install |
| 3.24 | Resize or move a window by exactly one pixel | Built | Check by chat and by voice |
| 3.25 | Open an app, press a named button, use the browser | Built | Check by chat and by voice |
| 3.26 | Create, open, search, change and delete files | Started | Create, change and terminal are there; deleting by voice needs a check |
| 3.27 | Create and run projects, and hand work to the other agents | Done | Redmi, 24 December: Orion gave Codex a task, said when Codex needed approval, and reported 4 of 4 tests passed |
| 3.28 | Knows what is happening in the app | Built | Window list and count were right on the Redmi |
| 3.29 | Sees the screen or camera and acts while talking | Built | Needs a real call with the owner |
| 3.30 | Reaches Android outside Orion | Built | Orion can open, read, press, type and scroll in other apps. Six checks passed on the emulator. The owner has not switched it on on the Redmi |
| 3.31 | Floating Live control outside the app | Built | Same as 3.8 |

## 4. Every screen redesigned

| # | Screen | State | What is left |
|---|---|---|---|
| 4.1 | Desktop Home, agent apps and starting a session | Done | Rename starts from the current name, archive has a way back, opened sessions count as read |
| 4.2 | Agent chat | Done | Checked in Codex on the Redmi |
| 4.3 | Live call | Built | Real call with the owner |
| 4.4 | Browser and preview | Built | Start page and an agent visit checked. File upload in pages was not tested |
| 4.5 | Terminal | Done | Local time zone, key row and refusal check on the Redmi |
| 4.6 | Linux desktop | Done | Geany on the Redmi: opens, takes typing, resizes with the keyboard. Two-finger scrolling and zoom were not tried |
| 4.7 | Files, Editor, Git and Build | Done | Opened on the Redmi |
| 4.8 | Settings and Controls | Done | All three pages opened on the Redmi |
| 4.9 | App Store, agents and plugins | Done | Discover and Linux tabs seen on the Redmi |
| 4.10 | Agent sign-in, model and key screens | Built | Accounts come first; setup sheet and custom model page seen. A complete sign-in is done by the owner |
| 4.11 | Activity, All windows and Task Manager | Done | Opened on the Redmi |
| 4.12 | First-time setup | Open | Needs a fresh install, which would mean clearing the test copy |

## 5. Testing

| # | Goal | State | How it was checked, or what is left |
|---|---|---|---|
| 5.1 | Learn from the Claude, ChatGPT and Gemini apps on the phone | Done | All three recorded on video, Gemini Live also outside its app |
| 5.2 | Tap every button in Orion, checked on video | Started | Main paths on every screen. Not every button |
| 5.3 | Every screen in every orientation | Built | Home and chat in portrait and both landscape sides on the Redmi, and the wide desktop on a simulated monitor. Not every tool in landscape |
| 5.4 | Unit tests and lint pass | Done | 581 tests, 0 failures, lint clean on 22 December. The device tests compile but were not run |
| 5.5 | Honest results from the real phone, no invented numbers | Started | Applies to every line here |

## 6. Rules that always apply

- Install only the side-by-side test copy. Never remove, clear or overwrite the real Orion app.
- The owner signs in. Nobody types passwords or keys for them.
- Claude Code tests use Haiku, ChatGPT tests use GPT-6 Luna, Gemini tests use a small model.
- Ask before committing, pushing, deleting, downloading tools or changing phone settings.
- No AI co-author lines in commits or pull requests.
- Live tests that use the paid API need the owner's yes.

## 7. From the ChatGPT session

What the owner asked for there, 30 November to 21 December 2026, where it was missing or not spelled out above.

| # | Goal | State | How it was checked, or what is left |
|---|---|---|---|
| 7.1 | A PC inside an unrooted phone: anything that runs on Linux ARM | Started | Terminals, languages and agents work. A desktop program runs too, see 7.2. Not everything was tried |
| 7.2 | Linux apps on Orion's Home with their own icons, whoever installs them | Done | Redmi, 24 December: Geany came from the App Store with one tap, set up the display, appeared on Home with its own icon, opened and took typing. The other nine were not tried |
| 7.3 | Orion does things on the phone outside Orion, like computer use on a PC | Built | Same as 3.30 |
| 7.4 | Useful on a big monitor, with mouse and keyboard | Built | Move to the monitor and back, 14 shortcuts and right-click, on the emulator. A real monitor was not tried; the Redmi has no video output over USB |
| 7.5 | Ten Claude, ten ChatGPT and ten browser windows at once | Built | 29 mixed windows were open on the Redmi in December. That exact mix was not tried |
| 7.6 | Long work goes on after a restart without repeating itself | Done | Redmi, 24 December: Orion was closed in step 2 of 3, kept step 1, restarted only the interrupted job and finished |
| 7.7 | Agents can run servers and watchers like on a PC | Done | `orionctl jobs.start`. On the Redmi, 24 December, Codex started a web server with it and used the page |
| 7.8 | A queued message can be edited or sent now | Built | A queued message showed Edit and Send now on the Redmi. The buttons themselves were not pressed |
| 7.9 | A chat continues between chat view and terminal view | Built | On the Redmi a whole Codex chat continued in its terminal. The way back now has one button, not tried yet |
| 7.10 | Everything an agent needs installs by itself on first start | Built | The setup screen was seen on the emulator. A real first start needs a fresh install |
| 7.11 | Blender on the phone's GPU, used by agents | Built | Rendered on the Redmi and the HONOR in December ([results](GPU-AND-FRAME-PACING.md)). Not repeated in this redesign |
| 7.12 | Tuned for the HONOR Magic7 Pro and the Redmi | Built | Separate profiles exist ([profiles](DEVICE-PROFILES.md)). This redesign was tested on the Redmi only |
| 7.13 | Work stays alive in the background | Built | Tested by the earlier agent. Not repeated in this redesign. On 24 December Android closed Orion for memory while it was idle in the background; the lists and windows came back |
| 7.14 | Gemini Live works with the owner's key, without typing it in | Built | The key is stored encrypted on the Redmi. A real call is still to be made together |
| 7.15 | The assistant is quick: no help pages, no needless questions | Done | "Open codex with random project selected" took ten commands and was stopped. It now finishes in under 30 seconds with no question |
| 7.16 | Agents can work with full access, without asking | Done | Redmi, 24 December, with Codex: chosen once, kept in the next new chats, and no question during two app builds |
| 7.17 | Android apps are made on the phone by its agents | Done | Redmi, 24 December: Codex wrote a counter app, fixed its own failed build and produced an APK in 9 seconds, then added a dark theme and saved the count. The APK was not installed |

## Final check

24 December 2026: 32 lines Done, 33 Built, 6 Started, 2 Open, of 73. Not finished by this file's own rule.

What needs the owner:

- Switch on phone control on the Redmi: Orion Settings, Orion & AI, Use other apps (3.30, 7.3).
- A real Live call together (3.6 to 3.9, 3.20, 3.29, 3.31, 7.14).
- Sign in to Antigravity and Grok Build (3.4, 3.5).
- A real monitor, and a fresh install (1.5, 4.12, 7.4, 7.10).
