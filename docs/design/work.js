;(() => {
  "use strict"

  const buildId = "fieldwork-build"
  const agentId = "fieldwork-agent"
  const originalLine = "val time = formatTime(marker.timeMs)"
  const fixedLine = "val time = formatTime(marker.positionMs)"
  const fileSource = [
    "package studio.fieldwork.recorder",
    "",
    "import androidx.compose.foundation.layout.Row",
    "import androidx.compose.foundation.layout.Spacer",
    "import androidx.compose.foundation.layout.width",
    "import androidx.compose.material3.Text",
    "import androidx.compose.runtime.Composable",
    "import androidx.compose.ui.Modifier",
    "import androidx.compose.ui.unit.dp",
    "",
    "data class Marker(",
    "    val label: String,",
    "    val positionMs: Long",
    ")",
    "",
    "private fun formatTime(positionMs: Long): String {",
    "    val minutes = positionMs / 60_000",
    "    val seconds = positionMs / 1_000 % 60",
    "    val tenths = positionMs / 100 % 10",
    '    return "%02d:%02d.%d".format(minutes, seconds, tenths)',
    "}",
    "",
    "@Composable",
    "fun MarkerStrip(",
    "    markers: List<Marker>,",
    "    modifier: Modifier = Modifier",
    ") {",
    "    Row(modifier) {",
    "        markers.forEach { marker ->",
    "            MarkerLabel(marker)",
    "            Spacer(Modifier.width(8.dp))",
    "        }",
    "    }",
    "}",
    "",
    "/** One timestamp and label in the recording marker strip. */",
    "@Composable",
    "private fun MarkerLabel(",
    "    marker: Marker",
    ") {",
    "    // Use the position stored with the recording.",
    "    " + originalLine,
    '    Text("$time · ${marker.label}")',
    "}",
  ].join("\n")

  const iconNames = {
  "branch": "git-branch",
  "split": "columns-2",
  "file": "file-code-2",
  "arrow": "arrow-up",
  "check": "check",
  "retry": "rotate-ccw",
  "clock": "clock-3",
  "chevron": "chevron-right",
  "stop": "square",
  "terminal": "square-terminal",
  "diff": "diff",
  "web": "globe"
}
  const icon = (name, size = 16) => window.OIcon(iconNames[name] || "app-window", size)

  const escape = (value) =>
    String(value ?? "").replace(
      /[&<>"']/g,
      (char) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[char],
    )
  const button = (action, label, glyph, cls = "") =>
    `<button type="button" class="ow-btn ${cls}" data-action="${escape(action)}">${glyph ? icon(glyph) : ""}${escape(label)}</button>`
  const findItem = (id, state) =>
    [...(window.OrionLibrary?.items || []), ...(state.extraItems || [])].find((item) => item.id === id)
  function model(state) {
    state.statuses ||= {}
    const work = (state.work ||= {})
    work.sessions ||= {}
    work.source ??= fileSource
    return work
  }
  function session(id, state) {
    const sessions = model(state).sessions
    return (sessions[id] ||= { messages: [], draft: "" })
  }
  function statusFor(id, state, fallback) {
    return state.statuses[id] || findItem(id, state)?.status || fallback
  }
  const paused = (status) => status === "Stopped" || status === "Interrupted"
  function finishBuild(state) {
    const work = model(state)
    if (!work.buildDue || work.buildDue > Date.now()) return
    if (state.statuses[buildId] === "Running") {
      state.statuses[buildId] = work.buildPasses ? "Finished" : "Failed"
    }
    delete work.buildDue
  }
  function runBuild(state) {
    const work = model(state)
    work.attempt = (work.attempt || 1) + 1
    work.buildPasses = !work.source.includes("marker.timeMs")
    work.buildDue = Date.now() + 1600
    state.statuses[buildId] = "Running"
  }
  function resumeNote(id, status) {
    if (!paused(status)) return ""
    const reason = status === "Stopped" ? "You stopped this job." : "Android ended this workspace process."
    return `<section class="ow-recovery"><div><strong>${escape(status)}</strong><p>${reason} Your last output is available below.</p></div>${button("work-resume:" + id, id === buildId ? "Retry build" : "Resume session", "retry")}</section>`
  }
  function diff(before, after) {
    return `<div class="ow-diff" aria-label="Proposed code change"><div class="ow-diff-head">${icon("file")} <b>MarkerStrip.kt</b><span>line 42</span></div><div class="ow-code-change"><code class="ow-minus">− ${escape(before)}</code><code class="ow-plus">+ ${escape(after)}</code></div></div>`
  }
  function build(state) {
    const work = model(state)
    const status = statusFor(buildId, state, "Failed")
    const issue = status === "Failed",
      passed = status === "Finished"
    const paired = state.panes?.includes(buildId) && state.panes?.includes(agentId)
    const headline = issue
      ? "Compilation failed"
      : passed
        ? "Build succeeded"
        : status === "Running"
          ? "Building debug APK"
          : "Build paused"
    const tag = `<span class="ow-state ow-state--${escape(status.toLowerCase())}"><i></i>${escape(status)}</span>`
    const line = (sign, msg, type = "") =>
      `<div class="ow-logline ${type}"><span aria-hidden="true">${sign}</span><code>${escape(msg)}</code></div>`
    const output = [
      line("$", "./gradlew :app:assembleDebug", "ow-command"),
      line("✓", ":app:preBuild UP-TO-DATE"),
      line("✓", ":app:mergeDebugResources"),
      line(
        issue ? "×" : passed ? "✓" : "›",
        ":app:compileDebugKotlin" + (issue ? " FAILED" : ""),
        issue ? "ow-log-error" : "",
      ),
      issue ? line("e:", "MarkerStrip.kt:42:34 Unresolved reference 'timeMs'.", "ow-log-error") : "",
      passed ? line("✓", ":app:packageDebug") + line("✓", "BUILD SUCCESSFUL in 6s", "ow-log-ok") : "",
      issue ? line("×", "BUILD FAILED in 8s", "ow-log-error") : "",
    ].join("")
    if (paired) {
      const tail = issue
        ? line("×", ":app:compileDebugKotlin FAILED", "ow-log-error") +
          line("e:", "MarkerStrip.kt:42:34 Unresolved reference 'timeMs'.", "ow-log-error")
        : line(
            passed ? "✓" : "›",
            passed
              ? "BUILD SUCCESSFUL in 6s"
              : status === "Running"
                ? ":app:compileDebugKotlin"
                : "Last task: :app:compileDebugKotlin",
            passed ? "ow-log-ok" : "",
          )
      return `<section class="ow-surface" data-work-id="${buildId}"><div class="ow-flow ow-paired-log">${resumeNote(buildId, status)}
        <div class="ow-meta"><span>Android debug · Attempt ${String(work.attempt || 1).padStart(2, "0")}</span>${tag}</div>
        <div class="ow-log">${work.fullLog ? output : tail}</div>
        <div class="ow-actions">${button("work-log:" + buildId, work.fullLog ? "Show last task" : "Show full log", "terminal", "ow-text-btn")}${issue ? button("open:fieldwork-files", "Open file", "file", "ow-text-btn") : ""}</div></div></section>`
    }
    return `<section class="ow-surface" data-work-id="${buildId}"><div class="ow-flow">${resumeNote(buildId, status)}
      <div class="ow-meta"><span>${icon("branch", 14)} Fieldwork / main</span>${tag}</div>
      <h2>${headline}</h2>
      <p class="ow-sub">Android debug · Attempt ${String(work.attempt || 1).padStart(2, "0")}</p>
      <div class="ow-log"><div class="ow-log-head">${icon("terminal")} Gradle output</div>${output}</div>
      ${issue ? button("open:fieldwork-files", "Open MarkerStrip.kt", "file", "ow-text-btn") : ""}
      <div class="ow-actions">${button("pair-build", "Pair with Claude", "split", "ow-primary")}
      ${!paused(status) && status !== "Running" ? button("work-retry:" + buildId, "Retry build", "retry") : ""}</div>
    </div></section>`
  }
  function messageList(record) {
    return record.messages
      .map(
        (m) =>
          `<div class="ow-msg ${m.role === "You" ? "ow-user-msg" : ""}"><strong>${escape(m.role)}</strong><p>${escape(m.text)}</p></div>`,
      )
      .join("")
  }
  function composer(id, record, label, locked = false) {
    return `<div class="ow-compose-wrap"><div class="ow-composer"><textarea rows="1" data-work-input="${escape(id)}" aria-label="${escape(label)}" placeholder="${escape(label)}" ${locked ? "disabled" : ""}>${escape(record.draft || "")}</textarea>
      <button type="button" class="ow-send" data-action="work-send:${escape(id)}" aria-label="Send" ${locked || !record.draft.trim() ? "disabled" : ""}>${icon("arrow", 18)}</button></div></div>`
  }
  function agent(id, item, state) {
    const record = session(id, state),
      work = model(state)
    const primary = id === agentId,
      status = statusFor(id, state, "Ready")
    const pairedFix = primary && state.panes?.includes(buildId) && state.panes.includes(agentId)
    const atlas = item?.project === "Atlas" && /export/i.test(item?.title || "")
    const migration = id === "fieldwork-migration"
    const who = item?.kind === "Claude" || primary ? "Claude Code" : item?.kind || "Agent"
    const interrupted = paused(status)
    let lead,
      sub,
      change = ""
    if (primary) {
      const applied = !work.source.includes("marker.timeMs")
      lead = applied ? "Marker timestamp updated" : "Update the marker timestamp?"
      sub = applied
        ? "The marker strip now reads the position stored with each recording."
        : "The recorder writes positionMs. The marker strip still reads the old field, so the Android build stops at line 42."
      change =
        diff(originalLine, fixedLine) +
        `<div class="ow-actions">${applied ? button("open:fieldwork-build", "View build output", "terminal", "ow-primary") : interrupted ? "" : button("work-apply:" + id, "Apply & retry build", "check", "ow-primary")}${button("open:fieldwork-files", "Open file", "file")}</div>`
    } else if (atlas) {
      lead = record.messages.length ? "Coordinate format selected" : "Choose the export format"
      sub = record.messages.length
        ? "Your export decision is in the session transcript."
        : "Should exported waypoints use GeoJSON longitude–latitude pairs or named coordinate fields?"
      if (!interrupted && !record.messages.length)
        change = `<div class="ow-actions">${button("work-geo:" + id, "GeoJSON pairs", "check", "ow-primary")}${button("work-named:" + id, "Named fields")}</div>`
    } else if (migration) {
      lead = "Archive migration"
      sub = "Add saved marker positions to recordings from older versions of Fieldwork."
      change = `<div class="ow-checkpoint"><strong>Last checkpoint</strong><p>${icon("check")}Read archive index</p><p>${icon("check")}Prepare schema changes</p><p>${icon("clock")}Verify 12 recording fixtures</p></div>`
    } else {
      lead = item?.title || "New session"
      sub = item?.detail || "Send a task to this project session."
    }
    const statusTag = `<span class="ow-state ow-state--${escape(status.toLowerCase())}"><i></i>${escape(status)}</span>`
    const prompt = pairedFix
      ? `<div class="ow-pair-prompt"><h2>${work.source.includes("marker.timeMs") ? "Use the saved position?" : "Marker position updated"}</h2>${statusTag}</div>`
      : `<div class="ow-meta"><span>${icon("branch", 14)} ${escape(item?.project || "Fieldwork")} / main</span>${statusTag}</div><div class="ow-agent-name"><i></i>${escape(who)}</div><h2>${escape(lead)}</h2><p class="ow-body">${escape(sub)}</p>`
    return `<section class="ow-surface ow-agent${pairedFix ? " ow-paired-agent" : ""}" data-work-id="${escape(id)}"><div class="ow-flow" data-work-scroll="${escape(id)}">${resumeNote(id, status)}${prompt}${change}
      ${messageList(record)}</div>${composer(id, record, "Reply to " + who + "…", interrupted)}</section>`
  }
  function editor(state) {
    const work = model(state),
      edited = work.editor != null && work.editor !== work.source
    return `<section class="ow-surface"><div class="ow-flow"><div class="ow-meta"><span>${icon("branch", 14)} Fieldwork / main</span></div><h2>MarkerStrip.kt</h2>
      <p class="ow-sub ow-path">app/src/main/java/studio/fieldwork/recorder</p>
      <div class="ow-editor-head"><span>Kotlin · line 42</span><span data-work-edit-status>${edited ? "Unsaved changes" : "Saved"}</span></div>
      <textarea class="ow-editor" data-work-editor aria-label="MarkerStrip.kt editor" autocapitalize="off" spellcheck="false" wrap="off">${escape(work.editor ?? work.source)}</textarea>
      <div class="ow-actions">${button("work-save", "Save file", "check", "ow-primary")}${button("open:fieldwork-git", "View changes", "diff")}${button("open:fieldwork-agent", "Back to Claude", "chevron")}</div></div></section>`
  }
  function git(state) {
    const work = model(state),
      isClean = work.source === fileSource
    const fileView = () => {
      const prev = fileSource.split("\n"),
        next = work.source.split("\n")
      let start = 0,
        endA = prev.length,
        endB = next.length
      while (start < endA && start < endB && prev[start] === next[start]) start++
      while (endA > start && endB > start && prev[endA - 1] === next[endB - 1]) {
        endA--
        endB--
      }
      return `<div class="ow-diff"><div class="ow-diff-head">${icon("diff")} <b>MarkerStrip.kt</b><span>line ${start + 1}</span></div><div class="ow-code-change">${prev
        .slice(start, endA)
        .map((l) => '<code class="ow-minus">− ' + escape(l) + "</code>")
        .join("")}${next
        .slice(start, endB)
        .map((l) => '<code class="ow-plus">+ ' + escape(l) + "</code>")
        .join("")}</div></div>`
    }
    return `<section class="ow-surface"><div class="ow-flow"><div class="ow-meta"><span>${icon("branch", 14)} Fieldwork / main</span></div><h2>Working tree</h2><p class="ow-sub">${isClean ? "No local changes" : "1 modified file"}</p>${isClean ? "" : fileView()}<div class="ow-actions">${button("open:fieldwork-files", "Open MarkerStrip.kt", "file")}${button("open:fieldwork-agent", "Return to Claude", "chevron")}</div></div></section>`
  }
  const projectSources = {
    Atlas: {
      "trails.py":
        'import json\nfrom pathlib import Path\n\n\ndef load_trails(path: Path) -> list[dict]:\n    return json.loads(path.read_text())["trails"]\n',
      "routes.json":
        '{\n  "trails": [\n    {"name": "Marayoor loop", "distance_km": 8.4},\n    {"name": "Top Station", "distance_km": 5.8}\n  ]\n}\n',
    },
    Relay: {
      "worker.py":
        "from asyncio import Queue\n\n\nasync def next_job(queue: Queue):\n    job = await queue.get()\n    return job\n",
      "config.json": '{\n  "workers": 2,\n  "max_retries": 3,\n  "queue": "local"\n}\n',
    },
  }
  function projectStore(project, state) {
    const work = model(state)
    work.projects ||= {}
    return (work.projects[project] ||= { files: { ...projectSources[project] }, drafts: {} })
  }
  function projectChanges(project, state) {
    const store = projectStore(project, state)
    return Object.keys(store.files).filter((name) => store.files[name] !== projectSources[project]?.[name])
  }
  function projectTool(item, id, state) {
    const project = item.project,
      store = projectStore(project, state)
    const record = session(id, state),
      files = Object.keys(store.files)
    const changed = projectChanges(project, state)
    const header = `<div class="ow-meta"><span>${icon("branch", 14)} ${escape(project)} / main</span></div>`
    let body
    if (item.kind === "Git") {
      body =
        `<h2>Working tree</h2><p class="ow-sub">${changed.length ? changed.length + " modified" : "No local changes"}</p>` +
        changed
          .map(
            (name) =>
              `<div class="ow-diff"><div class="ow-diff-head">${icon("file")}${escape(name)}</div><div class="ow-code-change"><code class="ow-minus">− ${escape(projectSources[project][name])}</code><code class="ow-plus">+ ${escape(store.files[name])}</code></div></div>`,
          )
          .join("")
    } else if (record.filename && files.includes(record.filename)) {
      const name = record.filename,
        edited = store.drafts[name] != null && store.drafts[name] !== store.files[name]
      body = `<h2>${escape(name)}</h2><div class="ow-editor-head"><span>${name.endsWith("py") ? "Python" : "JSON"}</span><span data-work-edit-status>${edited ? "Unsaved changes" : "Saved"}</span></div>
        <textarea class="ow-editor" data-project-editor="${escape(id)}" aria-label="${escape(name)} editor" autocapitalize="off" spellcheck="false" wrap="off">${escape(store.drafts[name] ?? store.files[name])}</textarea>
        <div class="ow-actions">${button("work-saveproject:" + id, "Save file", "check", "ow-primary")}${button("work-filelist:" + id, "All files", "file")}</div>`
    } else {
      body = `<h2>Project files</h2><p class="ow-sub">/workspace/${escape(project.toLowerCase())}</p><div class="ow-record-list">${files.map((name, index) => `<button type="button" data-action="work-file${index}:${escape(id)}">${icon("file")}<strong>${escape(name)}</strong><span>${changed.includes(name) ? "Modified" : ""}</span>${icon("chevron", 14)}</button>`).join("")}</div>`
    }
    return `<section class="ow-surface"><div class="ow-flow">${header}${body}</div></section>`
  }
  function terminal(id, state) {
    const record = session(id, state),
      status = statusFor(id, state, "Running")
    record.commands ||= []
    return `<section class="ow-surface"><div class="ow-flow" data-work-scroll="${escape(id)}">${resumeNote(id, status)}<div class="ow-meta"><span>${icon("terminal", 14)} ${escape(findItem(id, state)?.project || "Fieldwork")} / bash</span></div><h2>Project shell</h2><p class="ow-sub">Prototype commands · type help</p><div class="ow-terminal">${record.commands.map((run) => `<p><b>❯</b> ${escape(run[0])}</p><pre>${escape(run[1])}</pre>`).join("")}</div></div>${composer(id, record, "Enter a command…", paused(status))}</section>`
  }
  function runCommand(command, state, project) {
    const work = model(state),
      fieldwork = project === "Fieldwork"
    switch (command.trim()) {
      case "help":
        return "pwd · ls · git status · " + (fieldwork ? "./gradlew assembleDebug · " : "") + "clear"
      case "pwd":
        return "/workspace/" + project.toLowerCase()
      case "ls":
        return fieldwork
          ? "app/   gradle/   build.gradle.kts   gradlew"
          : Object.keys(projectStore(project, state).files).join("   ")
      case "git status": {
        const changed = fieldwork
          ? work.source === fileSource
            ? []
            : ["app/…/MarkerStrip.kt"]
          : projectChanges(project, state)
        return (
          "On branch main\n" +
          (changed.length ? changed.map((name) => "Modified: " + name).join("\n") : "Working tree clean")
        )
      }
      case "./gradlew assembleDebug":
      case "./gradlew :app:assembleDebug":
        if (!fieldwork) return "gradlew: no such file in this project"
        runBuild(state)
        return "Android debug build started. Open the build output to inspect it."
      default:
        return "This prototype supports the commands listed by help."
    }
  }
  const readings = {
    "fieldwork-expo": [
      "Audio playback",
      "Keep the player attached to the current recording while the marker list changes.",
      "Test seeking to a marker after the transport is paused.",
    ],
    "fieldwork-audio": [
      "Audio capture",
      "Request microphone access before opening a new recording.",
      "Check permission recovery after Android interrupts the app.",
    ],
    "fieldwork-web": [
      "Media capture",
      "The browser test surface needs a microphone selection step.",
      "Keep the previous device selected when it is still available.",
    ],
    "fieldwork-react": [
      "Recorder layout",
      "Let the waveform grow into the space between the header and transport.",
      "Check narrow portrait and short landscape viewports.",
    ],
    "atlas-geojson": [
      "Waypoint coordinates",
      "The export schema needs an explicit coordinate order.",
      "Compare a known trailhead in the fixture file after export.",
    ],
    "atlas-proj": [
      "Coordinate transforms",
      "The source grid and the exported route use different coordinate systems.",
      "Keep the source coordinates alongside the test fixtures.",
    ],
    "atlas-gtk": [
      "Trail list widgets",
      "Keep the selected trail visible when filtering the index.",
      "Test pointer and keyboard selection on the ARM64 build.",
    ],
    "relay-fastapi": [
      "Request validation",
      "Queue submissions need a stable request identifier.",
      "Cover invalid submissions in the API tests.",
    ],
    "relay-py": [
      "Worker lifetimes",
      "Keep related worker tasks in the same lifecycle.",
      "Exercise cancellation while a job is waiting.",
    ],
    "relay-sql": [
      "Queue writes",
      "Update the job state and its history entry together.",
      "Test recovery when a worker disconnects mid-update.",
    ],
  }
  const secondaryRows = {
    "atlas-preview": [
      ["Marayoor loop", "8.4 km", "Trail · 410 m ascent", "Shola forest to the eastern ridge."],
      ["Top Station", "5.8 km", "Trail · 285 m ascent", "Tea terraces above the valley floor."],
      ["Anamudi foothills", "12.1 km", "Trail · 620 m ascent", "Grassland traverse below the summit."],
    ],
    "relay-preview": [
      [
        "Summarize archive",
        "Running",
        "Worker 02 · attempt 1",
        "Preparing a summary of the latest recording batch.",
      ],
      ["Index transcripts", "Queued", "Worker pending · attempt 1", "Waiting for an available text worker."],
      [
        "Render thumbnails",
        "Finished",
        "Worker 01 · attempt 1",
        "12 preview images written to the project cache.",
      ],
    ],
  }
  function secondaryPreview(item, id, state) {
    const record = session(id, state),
      rows = secondaryRows[id]
    const row = rows[record.selected ?? -1]
    const atlas = id === "atlas-preview"
    return `<section class="ow-surface ow-secondary ${atlas ? "ow-atlas" : "ow-relay"}"><div class="ow-flow">
      <div class="ow-meta"><span>${icon(atlas ? "branch" : "terminal", 14)}${escape(item.project)}</span></div>
      <h2>${escape(row ? row[0] : item.title)}</h2><p class="ow-sub">${row ? escape(row[2]) : atlas ? "Munnar · 3 saved routes" : "Local workers · 3 jobs"}</p>
      ${
        row
          ? `<p class="ow-body">${escape(row[3])}</p>${button("work-list:" + id, atlas ? "All trails" : "All jobs", "chevron")}`
          : `<div class="ow-record-list">${rows.map(([title, summary], i) => `<button type="button" data-action="work-row${i}:${id}"><strong>${escape(title)}</strong><span>${escape(summary)}</span>${icon("chevron", 14)}</button>`).join("")}</div>`
      }
    </div></section>`
  }
  function other(item, id, state) {
    const record = session(id, state),
      project = item?.project || "Fieldwork"
    if (secondaryRows[id]) return secondaryPreview(item, id, state)
    const preview = item?.kind === "Preview"
    const reading = readings[id] || [
      "Workspace page",
      "This page belongs to " + project + ".",
      "Your selected reading position is saved with this window.",
    ]
    return `<section class="ow-surface"><div class="ow-flow"><div class="ow-meta"><span>${icon(preview ? "file" : "web", 14)} ${escape(project)} / ${preview ? "preview" : "browser"}</span></div>
      <h2>${escape(item?.title || "Workspace view")}</h2><p class="ow-sub">${escape(item?.detail || "Workspace reference")}</p>
      <div class="ow-tabbar">${button("work-overview:" + id, "Project notes", null, !record.detail ? "ow-picked" : "")}${button("work-detail:" + id, "Session details", null, record.detail ? "ow-picked" : "")}</div>
      ${record.detail ? `<dl class="ow-facts"><dt>Window</dt><dd>${escape(item?.title || id)}</dd><dt>Project</dt><dd>${escape(project)}</dd><dt>State</dt><dd>${escape(statusFor(id, state, "Ready"))}</dd></dl>` : `<h3 class="ow-reading">${escape(reading[0])}</h3><p class="ow-body">${escape(reading[1])}</p><p class="ow-body">${escape(reading[2])}</p>`}</div></section>`
  }
  function render(id, state) {
    finishBuild(state)
    const item = findItem(id, state)
    if (id === buildId) return build(state)
    if (id === "fieldwork-files") return editor(state)
    if (id === "fieldwork-git") return git(state)
    if (id === "fieldwork-terminal" || item?.kind === "Terminal") return terminal(id, state)
    if (item?.kind === "Files" || item?.kind === "Git") return projectTool(item, id, state)
    if (
      id === agentId ||
      ["Claude", "Codex", "Antigravity", "Grok Build", "Custom agent"].includes(item?.kind)
    )
      return agent(id, item, state)
    return other(item, id, state)
  }
  function action(actionName, state, activeId) {
    if (!actionName.startsWith("work-")) return false
    const [name, encodedId] = actionName.slice(5).split(":")
    const id = encodedId || activeId,
      work = model(state),
      record = session(id, state)
    const item = findItem(id, state)
    switch (name) {
      case "resume":
        if (id === buildId) runBuild(state)
        else {
          const previousStatus =
            id === agentId ? (work.source.includes("marker.timeMs") ? "Waiting" : "Finished") : item?.status
          state.statuses[id] =
            !previousStatus || paused(previousStatus) || item?.kind === "Terminal"
              ? "Running"
              : previousStatus
          if (id === "fieldwork-migration")
            record.messages.push({
              role: "Codex",
              text: "Restored the migration checkpoint. Continuing with the 12 recording fixtures.",
            })
        }
        break
      case "retry":
        runBuild(state)
        break
      case "log":
        work.fullLog = !work.fullLog
        break
      case "apply":
        if (paused(statusFor(agentId, state, "Waiting"))) break
        work.source = work.source.replace("marker.timeMs", "marker.positionMs")
        if (work.editor === fileSource) delete work.editor
        record.messages.push({
          role: "Claude Code",
          text: "Updated MarkerStrip.kt and started the Android debug build.",
        })
        state.statuses[agentId] = "Finished"
        runBuild(state)
        break
      case "save":
        if (work.editor != null) {
          work.source = work.editor
          delete work.editor
        }
        break
      case "geo":
      case "named":
      case "send": {
        const msg = (
          name === "geo"
            ? "Use GeoJSON pairs."
            : name === "named"
              ? "Use named coordinate fields."
              : record.draft
        ).trim()
        if (!msg || paused(statusFor(id, state, "Ready"))) break
        record.draft = ""
        if (id === "fieldwork-terminal" || item?.kind === "Terminal") {
          record.commands ||= []
          if (msg === "clear") record.commands = []
          else record.commands.push([msg, runCommand(msg, state, item?.project || "Fieldwork")])
        } else {
          record.messages.push({ role: "You", text: msg })
          const who = id === agentId || item?.kind === "Claude" ? "Claude Code" : item?.kind || "Agent"
          if (id === agentId && work.source.includes("marker.timeMs")) {
            record.messages.push({
              role: who,
              text: "I’ve kept the one-line change above for your review. Apply it to retry the debug build.",
            })
            state.statuses[id] = "Waiting"
          } else if (name === "geo" || name === "named") {
            const format = name === "geo" ? "GeoJSON longitude–latitude pairs" : "named coordinate fields"
            record.messages.push({ role: who, text: "I’ll use " + format + " for the waypoint export." })
            state.statuses[id] = "Finished"
          } else state.statuses[id] = "Running"
        }
        record.scrollEnd = true
        break
      }
      case "overview":
        record.detail = false
        break
      case "detail":
        record.detail = true
        break
      case "list":
        delete record.selected
        break
      case "row0":
      case "row1":
      case "row2":
        record.selected = Number(name.slice(-1))
        break
      case "file0":
      case "file1":
        record.filename = Object.keys(projectStore(item.project, state).files)[Number(name.slice(-1))]
        break
      case "filelist":
        delete record.filename
        break
      case "saveproject": {
        const store = projectStore(item.project, state)
        if (record.filename in store.drafts) {
          store.files[record.filename] = store.drafts[record.filename]
          delete store.drafts[record.filename]
        }
        break
      }
      default:
        return false
    }
    return true
  }
  let buildTimer
  function mount(root, state, rerender) {
    const work = model(state)
    clearTimeout(buildTimer)
    if (work.buildDue && state.statuses[buildId] === "Running") {
      buildTimer = setTimeout(
        () => {
          const field = document.activeElement
          const control = field?.dataset.workInput
          const selection = control ? [field.selectionStart, field.selectionEnd] : null
          finishBuild(state)
          rerender()
          root.dispatchEvent(new CustomEvent("orion-work-change", { bubbles: true }))
          if (selection) {
            const restored = Array.from(root.querySelectorAll("[data-work-input]")).find(
              (el) => el.dataset.workInput === control,
            )
            restored?.focus({ preventScroll: true })
            restored?.setSelectionRange(...selection)
          }
        },
        Math.max(20, work.buildDue - Date.now() + 12),
      )
    }
    const changed = (el) => el.dispatchEvent(new CustomEvent("orion-work-change", { bubbles: true }))
    root.querySelectorAll("[data-work-input]").forEach((input) => {
      if (input.dataset.workBound) return
      input.dataset.workBound = "true"
      const id = input.dataset.workInput,
        record = session(id, state)
      input.addEventListener("input", () => {
        record.draft = input.value
        input.closest(".ow-composer").querySelector(".ow-send").disabled = !input.value.trim()
        changed(input)
      })
      input.addEventListener("keydown", (evt) => {
        if (evt.key === "Enter" && !evt.shiftKey && !evt.isComposing) {
          evt.preventDefault()
          input.closest(".ow-composer").querySelector(".ow-send").click()
        }
      })
    })
    root.querySelectorAll("[data-work-editor]").forEach((editorEl) => {
      if (editorEl.dataset.workBound) return
      editorEl.dataset.workBound = "true"
      editorEl.scrollTop = work.editorScroll ?? editorEl.scrollHeight
      editorEl.addEventListener("scroll", () => {
        work.editorScroll = editorEl.scrollTop
      })
      editorEl.addEventListener("input", () => {
        work.editor = editorEl.value
        editorEl.previousElementSibling.querySelector("[data-work-edit-status]").textContent =
          work.editor === work.source ? "Saved" : "Unsaved changes"
        changed(editorEl)
      })
    })
    root.querySelectorAll("[data-project-editor]").forEach((editorEl) => {
      if (editorEl.dataset.workBound) return
      editorEl.dataset.workBound = "true"
      const id = editorEl.dataset.projectEditor,
        name = session(id, state).filename
      const store = projectStore(findItem(id, state).project, state)
      editorEl.addEventListener("input", () => {
        store.drafts[name] = editorEl.value
        editorEl.previousElementSibling.querySelector("[data-work-edit-status]").textContent =
          store.files[name] === editorEl.value ? "Saved" : "Unsaved changes"
        changed(editorEl)
      })
    })
    root.querySelectorAll("[data-pane] .ow-flow:not([data-work-scroll])").forEach((flow) => {
      flow.dataset.workScroll = flow.closest("[data-pane]").dataset.pane
    })
    root.querySelectorAll("[data-work-scroll]").forEach((flow) => {
      if (flow.dataset.workBound) return
      flow.dataset.workBound = "true"
      const record = session(flow.dataset.workScroll, state)
      flow.scrollTop = record.scrollEnd ? flow.scrollHeight : record.scrollTop || 0
      delete record.scrollEnd
      flow.addEventListener(
        "scroll",
        () => {
          record.scrollTop = flow.scrollTop
        },
        { passive: true },
      )
    })
  }
  window.OrionWork = { render, action, mount }
})()
