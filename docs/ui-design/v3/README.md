# Orion v3 · Simple

This redesign follows the Honor Play UX review (`../reviews/honor-play-ux-review.png`). It replaces the window and job launcher model with one that has three levels: **Home → Project → Tool**.

The source files are in `screens/*.dc.html`, rendered to `png/`. The live canvas is the "Orion v3 · Simple" page of the Orion design artifact.

## Rules

1. **Home shows projects first.** Each card says in plain words what is happening ("Claude is writing tests · 3 of 4", "Codex asked: …"). Below the cards are four apps (Files, App Store, Linux apps, Settings), plus one Ask Orion bar and the bell.
2. **Every project has the same five tabs:** Chat, Files, Terminal, Changes, Run. The header is always `‹ Home · project · status`.
3. **Agents live inside a project's Chat.** The chip at the top picks the agent. Setting an agent up happens in a sheet, so you never leave the screen you are on.
4. **Ask Orion is the only global AI.** It acts across projects and asks before anything that can't be undone.
5. **Use Android's own Back and Home**, with no custom gesture handle. Back moves up one level.
6. **Use plain words.** "Save" instead of "commit"; "Changes" instead of "git status"; "Quick / Normal / Deep" instead of model effort IDs.
7. **Split and Desk are optional.** Hold a tab and choose "Open beside" to split. On a monitor, Desk shows the same project with a sidebar and panes.

## Screens

| # | File | What it shows |
|---|------|---------------|
| 0 | V3-Map | The whole model on one page |
| 1 | V3-Home | Projects, apps, Ask Orion, bell |
| 2 | V3-NewProject | One sheet: name, start from (describe / clone / empty), agent |
| 3 | V3-Activity | Needs you · Running · Earlier |
| 4 | V3-Assistant | Ask Orion overlay, with a confirmation for destructive actions |
| 5 | V3-Chat | Agent chip, plan/tool card, approval card, stop |
| 6 | V3-AgentPicker | Ready vs not set up, thinking level |
| 7 | V3-Files | Search, breadcrumb, who-changed tags |
| 8 | V3-Terminal | Sessions as chips, extra keys row |
| 9 | V3-Changes | Grouped by who changed them, suggested message, Save / Save & upload |
| 10 | V3-Run | Targets (web / this phone / tests), live preview, output |
| 11 | V3-Split | Two tabs stacked, plus the hold-tab menu |
| 12 | V3-Desk | 1440×900 monitor layout |
