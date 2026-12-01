;(function shell() {
  "use strict"
  const root = document.getElementById("orion-review")
  const lib = window.OrionLibrary
  const work = window.OrionWork
  const preview = window.Fieldwork
  const icon = window.OIcon
  const previewId = "fieldwork-preview"
  const buildId = "fieldwork-build"
  const agentId = "fieldwork-agent"
  const key = "orion-workspace-study-v1"
  const defaults = () => ({
    active: previewId,
    panes: [previewId],
    recent: [previewId, agentId, "atlas-agent"],
    layout: "phone",
    typeSize: 100,
    split: 32,
    acrossSplit: 50,
    sheet: "",
    pairFrom: "",
    target: "",
    closed: [],
    extraItems: [],
    statuses: {},
    project: "Fieldwork",
    lastTest: previewId,
    simKeys: false,
    scroll: {},
  })
  let state = defaults()
  function restore(data) {
    if (data && typeof data === "object" && Array.isArray(data.panes)) {
      state = { ...defaults(), ...data, sheet: "", pairFrom: "", simKeys: false }
    }
  }
  let hydrated = false,
    interacted = false
  try {
    const initial = window.openai?.widgetState?.privateContent?.workspace
    restore(initial || JSON.parse(localStorage.getItem(key)))
    hydrated = !!initial
  } catch {}
  let toast = "",
    toastTimer,
    saveTimer,
    realKeyboard = false,
    pointerResize,
    opener
  const esc = (value) =>
    String(value ?? "").replace(
      /[&<>"']/g,
      (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c],
    )
  const attr = esc
  function save() {
    try {
      localStorage.setItem(key, JSON.stringify(state))
    } catch {}
    const api = window.openai
    if (api?.setWidgetState) {
      const snapshot = JSON.parse(JSON.stringify(state))
      // Large edited drafts remain on the device when the viewer has a smaller state budget.
      if (new TextEncoder().encode(JSON.stringify(snapshot)).length < 14500) {
        Promise.resolve(
          api.setWidgetState({
            modelContent: { layout: state.layout, focusedWindow: state.active },
            privateContent: { workspace: snapshot },
          }),
        ).catch(() => {})
      }
    }
  }
  const deferredSave = () => {
    clearTimeout(saveTimer)
    saveTimer = setTimeout(save, 200)
  }
  const special = {
    "fieldwork-files": { kind: "Files", title: "Project files" },
    "fieldwork-git": { kind: "Git", title: "Working tree" },
    "fieldwork-terminal": { kind: "Terminal", title: "Project shell" },
  }
  const kinds = {
    Claude: "message-square",
    Codex: "code-xml",
    Preview: "audio-lines",
    Browser: "globe",
    Build: "square-terminal",
    Terminal: "terminal",
    Files: "folder-open",
    Git: "git-branch",
    Antigravity: "waypoints",
    "Grok Build": "square-terminal",
    "Custom agent": "bot",
  }
  const providerNames = {
    Claude: "Claude Code",
    Codex: "Codex",
    Browser: "Browser",
    Preview: "App preview",
    Build: "Build output",
  }
  function item(id) {
    if (id === buildId)
      return {
        id,
        project: "Fieldwork",
        title: "Android debug build",
        kind: "Build",
        status: "Failed",
        ...lib.build,
      }
    return (
      state.extraItems.find((x) => x.id === id) ||
      lib.items.find((x) => x.id === id) || { id, project: "Fieldwork", status: "Ready", ...special[id] }
    )
  }
  const all = () => (lib.allItems ? lib.allItems(state) : [...lib.items, ...state.extraItems])
  const status = (id) => state.statuses[id] || item(id).status
  const kindName = (w) => providerNames[w.kind] || w.kind
  const glyph = (w) => kinds[w.kind] || "app-window"
  const current = () => item(state.active)
  const notice = (msg) => {
    toast = msg
    clearTimeout(toastTimer)
    toastTimer = setTimeout(() => {
      toast = ""
      const n = root.querySelector(".or-toast")
      if (n) n.remove()
    }, 2600)
  }
  const ib = (a, ico, label) =>
    `<button type="button" class="or-icon" data-action="${attr(a)}" aria-label="${attr(label)}" title="${attr(label)}">${icon(ico, 20)}</button>`
  const mark = () => '<span aria-hidden="true" class="or-symbol"><i></i><i></i><b></b></span>'
  const projectMark = (p) =>
    `<span class="or-projmark or-mark-${attr(p)}">${icon(p === "Fieldwork" ? "audio-lines" : p === "Atlas" ? "layers-2" : "waypoints", 18)}</span>`
  const row = (a, ico, title, subtitle = "", end = "chevron-right", style = "") =>
    `<button type="button" class="or-row ${style}" data-action="${attr(a)}"><span class="or-row-icon">${icon(ico, 18)}</span><span class="or-row-words"><strong>${esc(title)}</strong>${subtitle ? `<small>${esc(subtitle)}</small>` : ""}</span>${end ? icon(end, 15) : ""}</button>`
  function remember(id) {
    state.recent = [id, ...state.recent.filter((x) => x !== id)].slice(0, 35)
  }
  function dismiss() {
    state.sheet = ""
    state.pairFrom = ""
    state.target = ""
  }
  function registerView(id) {
    if ((special[id] || id === buildId) && !all().some((x) => x.id === id)) {
      state.extraItems.push({ ...item(id), detail: item(id).detail || "Shared project workspace" })
    }
  }
  function open(id, solo = false) {
    if (!item(id).kind) return
    delete state.deskCompanion
    registerView(id)
    const from = state.pairFrom
    if (from && from !== id) state.panes = [from, id]
    else if (!solo && state.panes.includes(id)) {
      /* Keep the pair during focus changes. */
    } else state.panes = [id]
    state.closed = state.closed.filter((x) => !state.panes.includes(x))
    state.active = id
    state.project = item(id).project
    remember(id)
    dismiss()
    state.simKeys = false
    if (item(id).kind === "Preview") state.lastTest = id
  }
  function showSheet(name, target = state.active) {
    state.sheet = name
    state.target = target
    state.simKeys = false
    if (name !== "windows") state.pairFrom = ""
  }
  function deviceModes() {
    return `<div class="or-modes" role="group" aria-label="Display layout">${[
      ["phone", "smartphone", "Phone"],
      ["landscape", "rectangle-horizontal", "Landscape"],
      ["desk", "monitor", "Desk"],
    ]
      .map(
        ([val, i, label]) =>
          `<button data-action="layout:${val}" aria-pressed="${state.layout === val}">${icon(i, 15)}<span>${label}</span></button>`,
      )
      .join("")}</div>`
  }
  function boardHeader() {
    return `<header class="or-board-head"><div class="or-brand">${mark()}<strong>Orion</strong><span class="or-brand-divider"></span><span class="or-brand-sub">Workspace study</span></div>${deviceModes()}</header>`
  }
  function issueMeta(w) {
    if (w.id === buildId)
      return ["triangle-alert", "Android build failed", "Fieldwork · MarkerStrip.kt", "or-fail"]
    if (w.id === agentId) return ["message-square", "Review marker fix", "Fieldwork · Claude Code", "or-wait"]
    return [glyph(w), w.title, `${w.project} · ${kindName(w)}`, "or-wait"]
  }
  function overview() {
    const attention = lib.attention(state)
    const types = [
      ["Claude", "Claude Code"],
      ["Codex", "Codex"],
      ["Browser", "Browser"],
      ["Preview", "Preview"],
    ]
    return `<aside class="or-overview" aria-label="Session overview"><div class="or-caption"><i class="or-tiny-dot"></i> Saved session</div><h1>Session overview</h1><p class="or-summary">${all().length} windows <span>·</span> ${new Set(all().map((x) => x.project)).size} projects</p>
      <section class="or-sect"><div class="or-secthead"><h2>Needs attention</h2><span>${attention.length}</span></div><div class="or-issues">${
        attention
          .slice(0, 4)
          .map((w) => {
            const [i, t, d, c] = issueMeta(w)
            return row("open:" + w.id, i, t, d, "chevron-right", c)
          })
          .join("") || '<p class="or-summary">All caught up</p>'
      }</div></section>
      <section class="or-sect"><div class="or-secthead"><h2>Windows</h2><button class="or-txtbtn" data-action="filter:">View all ${icon("arrow-up-right", 13)}</button></div><div class="or-countgrid">${types.map(([k, label]) => `<button data-action="filter:${k}" aria-label="Show ${attr(label)} windows">${icon(kinds[k], 16)}<span>${label}</span><b>${all().filter((x) => x.kind === k).length}</b></button>`).join("")}</div></section>
      <div class="or-device-note">${icon("smartphone", 16)}<span>Honor Magic7 Pro <i>·</i> Phone layout</span></div></aside>`
  }
  function sidebar() {
    const recent = state.recent.filter((id) => !state.closed.includes(id)).slice(0, 5)
    return `<aside class="or-sidebar"><div class="or-side-brand">${mark()} Orion</div>${row("sheet:windows", "layers-2", "Windows", String(all().length) + " in session", "")}${row("sheet:attention", "bell", "Attention", String(lib.attention(state).length) + " to review", "")}
      <h3>Recent</h3>${recent
        .map((id) => {
          const w = item(id)
          return row("open:" + id, glyph(w), w.title, w.project, "", state.active === id ? "or-current" : "")
        })
        .join(
          "",
        )}<h3>Workspace</h3>${row("sheet:new", "plus", "Open a tool", "", "")}${row("sheet:display", "settings-2", "Display & input", "", "")}</aside>`
  }
  function systemBar() {
    return `<div class="or-system" aria-hidden="true"><span>09:41</span><div>${icon("signal", 12)}${icon("wifi", 12)}${icon("battery-full", 16)}</div></div>`
  }
  function projectHead() {
    const w = current(),
      scoped = state.panes.length > 1 ? "Paired windows" : kindName(w)
    const resume =
      state.layout === "desk" && state.lastTest && !state.panes.includes(state.lastTest)
        ? '<button class="or-resume" data-action="restore-preview" title="Return to ' +
          attr(item(state.lastTest).title) +
          '">' +
          icon("rotate-ccw", 14) +
          "<span>Resume test</span></button>"
        : ""
    return `<header class="or-apphead"><button class="or-projbutton" data-action="sheet:projects">${projectMark(w.project)}<span><strong>${esc(w.project)} ${icon("chevron-down", 12)}</strong><small>${esc(scoped)}</small></span></button><div class="or-head-actions">${resume}${ib("sheet:options", "ellipsis", "Window options")}</div></header>`
  }
  function pane(id) {
    const w = item(id)
    const head =
      state.panes.length > 1
        ? `<div class="or-panehead"><button data-action="focus:${attr(id)}">${icon(glyph(w), 15)}<strong>${esc(w.kind === "Build" ? "Build output" : kindName(w))}</strong><span>${esc(w.project)}</span></button>${ib("options:" + id, "ellipsis", "Options for " + w.title)}</div>`
        : ""
    return `<section class="or-pane ${state.active === id ? "or-active" : ""}" data-pane="${attr(id)}" aria-label="${attr(w.project + " " + w.title)}">${head}<div class="or-content">${id === previewId ? preview.render(state) : work.render(id, state)}</div></section>`
  }
  function horizontalPair() {
    return (
      state.layout !== "phone" ||
      (root.classList.contains("or-standalone") &&
        matchMedia("(orientation:landscape) and (max-width:1000px) and (max-height:540px)").matches)
    )
  }
  const splitKey = () => (horizontalPair() ? "acrossSplit" : "split")
  const splitValue = () => Number(state[splitKey()])
  function splitBar() {
    return `<div class="or-splitter"><input aria-label="Resize paired windows" type="range" min="25" max="75" step="5" value="${splitValue()}"><i></i></div>`
  }
  function dock() {
    const count = lib.attention(state).length
    const back = state.lastTest && !state.panes.includes(state.lastTest)
    const resume = back
      ? '<button data-action="restore-preview" class="or-dock-return" title="Resume last test screen">' +
        icon("rotate-ccw", 18) +
        "<span>Resume test</span></button>"
      : ""
    return `<nav class="or-dock ${back ? "or-has-return" : ""}" aria-label="Workspace"><button data-action="sheet:windows">${icon("panels-top-left", 20)}<span>Windows</span><b>${all().length}</b></button><button data-action="sheet:attention">${icon("bell", 20)}<span>Attention</span>${count ? `<b class="or-urgent">${count}</b>` : ""}</button>${resume}<button class="or-new" data-action="sheet:new" aria-label="Open a new tool">${icon("plus", 22)}</button></nav>`
  }
  function simulatedIme() {
    const rows = ["QWERTYUIOP", "ASDFGHJKL", "ZXCVBNM"]
    return `<div class="or-ime"><div class="or-imehead"><span>Keyboard preview</span><button data-action="keyboard" aria-label="Hide keyboard preview">${icon("chevron-down", 16)}</button></div><div aria-hidden="true" class="or-keyface">${rows.map((line) => `<div>${[...line].map((k) => `<i>${k}</i>`).join("")}</div>`).join("")}<div><i class="or-space">English</i></div></div></div>`
  }
  function menu(title, buttons) {
    return `<div class="or-menulist" aria-label="${attr(title)}">${buttons.join("")}</div>`
  }
  function newPane() {
    const providers = ["Claude", "Codex", "Antigravity", "Grok Build", "Custom agent"]
    const tools = [
      ["Files", "Project files"],
      ["Git", "Git changes"],
      ["Terminal", "Terminal"],
      ["Browser", "Browser tab"],
      ["Preview", "App preview"],
    ]
    return `<div class="or-inset"><div class="or-new-project">${projectMark(state.project)}<span>${esc(state.project)}</span></div><h3 class="or-subheading">Tools</h3><div class="or-launchgrid">${tools.map(([k, l]) => `<button data-action="launch:${k}">${icon(kinds[k], 20)}${esc(l)}</button>`).join("")}</div><h3 class="or-subheading">Agent sessions</h3>${menu(
      "Agent sessions",
      providers.map((k) => row("launch:" + k, kinds[k], kindName({ kind: k }), "", "plus")),
    )}${row("sheet:providers", "settings-2", "Agent accounts & updates", "", "chevron-right")}</div>`
  }
  const sheetTitles = {
    windows: "Windows",
    attention: "Attention",
    projects: "Projects",
    options: "Window options",
    new: "Open a tool",
    display: "Display & input",
    stop: "Stop this job?",
    resize: "Resize panes",
    providers: "Agent accounts & updates",
    interrupt: "Interrupt a session?",
  }
  function contentForSheet() {
    const name = state.sheet,
      id = state.target || state.active,
      w = item(id)
    if (name === "windows" || name === "attention") return lib.render(state)
    if (name === "projects")
      return menu(
        "Projects",
        ["Fieldwork", "Atlas", "Relay"].map((p) =>
          row(
            "project:" + p,
            "folder-git-2",
            p,
            all().filter((x) => x.project === p).length + " windows",
            p === current().project ? "check" : "chevron-right",
          ),
        ),
      )
    if (name === "new") return newPane()
    if (name === "display")
      return `<div class="or-inset"><div class="or-settings-label">Layout</div>${deviceModes()}<div class="or-settings-label">Content text size</div><div class="or-size">${[90, 100, 115].map((n) => `<button data-action="size:${n}" aria-pressed="${state.typeSize === n}">${n}%</button>`).join("")}</div><p class="or-hint">Desk layout can be selected while mirroring. Both screens show this workspace.</p>${row("keyboard", "keyboard", state.simKeys ? "Hide keyboard preview" : "Try the keyboard layout", "Opens the agent composer")}<div class="or-keys"><span>Window finder <kbd>Ctrl K</kbd></span><span>Previous view <kbd>Alt ←</kbd></span><span>Attention <kbd>Alt A</kbd></span><span>Dismiss <kbd>Esc</kbd></span></div></div>`
    if (name === "options") {
      const pair = state.panes.length === 2
      const canStop = ["Running", "Waiting"].includes(status(id))
      return `<div class="or-inset"><div class="or-context">${esc(w.project)} <span>/</span> ${esc(w.title)}</div>${menu(
        "Arrange",
        [
          row("choose-pair:" + id, "columns-2", "Pair with a window…"),
          ...(pair
            ? [
                row("solo:" + id, "maximize-2", "Focus this window"),
                row("swap", "flip-vertical-2", "Swap pane positions"),
                row("sheet:resize", "columns-2", "Resize panes"),
              ]
            : []),
          row("close:" + id, "panel-top-close", "Close view", "Find it again in Windows"),
          ...(canStop
            ? [
                row(
                  "confirm-stop:" + id,
                  "circle-stop",
                  "Stop job…",
                  "Ends this running task",
                  "chevron-right",
                  "or-fail",
                ),
              ]
            : []),
          row("sheet:display", "monitor-smartphone", "Display & input"),
          row("sheet:interrupt", "rotate-ccw", "Try an interruption", "Workspace recovery preview"),
        ],
      )}</div>`
    }
    if (name === "resize")
      return `<div class="or-inset"><p class="or-hint">Space for ${esc(item(state.panes[0]).title)}</p><div class="or-size">${[30, 50, 70].map((n) => `<button data-action="split:${n}" aria-pressed="${Math.abs(splitValue() - n) < 4}">${n}%</button>`).join("")}</div></div>`
    if (name === "interrupt")
      return `<div class="or-inset"><p class="or-hint">Simulate Android reclaiming the Fieldwork agent process. Its transcript and unsent reply will stay in the workspace.</p>${row("interrupt-now", "circle-pause", "Interrupt Fieldwork agent", "", "chevron-right", "or-wait")}</div>`
    if (name === "stop")
      return `<div class="or-inset"><p class="or-hint">${esc(w.title)} will stop in ${esc(w.project)}. Its output will stay available.</p>${row("stop:" + id, "circle-stop", "Stop job", "", "", "or-fail")}${row("dismiss", "arrow-left", "Keep working", "", "")}</div>`
    if (name === "providers")
      return `<div class="or-inset"><p class="or-hint">Each tool owns its account and updates in the shared Linux workspace.</p>${["Claude", "Codex", "Antigravity", "Grok Build", "Custom agent"].map((k) => row("provider:" + k, kinds[k], kindName({ kind: k }), k === "Custom agent" ? "Model endpoint and API settings" : "Account and installed CLI")).join("")}</div>`
    if (name === "provider") {
      const p = state.provider
      return `<div class="or-inset"><p class="or-hint">${p === "Codex" ? "Codex uses its own ChatGPT sign-in." : p === "Custom agent" ? "Configure the endpoint in your private workspace." : esc(kindName({ kind: p })) + " manages its own sign-in."} In the app, setup opens the tool’s terminal in Ubuntu.</p>${row("provider-demo:account", "square-terminal", "Preview account setup")}${row("provider-demo:update", "rotate-ccw", "Preview CLI update")}${state.providerNote ? `<p class="or-hint" role="status">${esc(state.providerNote)}</p>` : ""}</div>`
    }
    return ""
  }
  function sheet() {
    if (!state.sheet) return ""
    const title = state.pairFrom
      ? `Pair with ${item(state.pairFrom).title}`
      : state.sheet === "provider"
        ? kindName({ kind: state.provider })
        : sheetTitles[state.sheet]
    return `<div class="or-overlay"><button class="or-dimmer" data-action="dismiss" aria-label="Dismiss panel" tabindex="-1"></button><section class="or-sheet" role="dialog" aria-modal="true" aria-label="${attr(title)}"><i class="or-handle"></i><header class="or-sheethead"><h2>${esc(title)}</h2>${ib("dismiss", "x", "Close panel")}</header><div class="or-sheetbody">${contentForSheet()}</div></section></div>`
  }
  function device() {
    const paired = state.panes.length === 2,
      typing = state.simKeys || realKeyboard
    return `<div class="or-device ${paired ? "or-paired" : ""} ${typing ? "or-typing" : ""}" style="--or-ratio:${splitValue()}%;--or-scale:${Number(state.typeSize) / 100}">${systemBar()}<div class="or-desktop-grid">${state.layout === "desk" ? sidebar() : ""}<div class="or-workspace">${projectHead()}${typing && paired ? `<div class="or-pairtabs">${state.panes.map((id) => `<button data-action="focus:${attr(id)}" aria-pressed="${id === state.active}">${icon(glyph(item(id)), 14)} ${esc(kindName(item(id)))}</button>`).join("")}</div>` : ""}<div class="or-panes">${state.panes.length ? state.panes.map(pane).join(paired ? splitBar() : "") : '<div class="or-empty"><strong>All views are closed</strong><button data-action="sheet:windows">Reopen a window</button></div>'}</div>${dock()}${state.simKeys ? simulatedIme() : ""}</div></div><div class="or-gesture" aria-hidden="true"><i></i></div>${toast ? `<div class="or-toast" role="status">${esc(toast)}</div>` : ""}${sheet()}</div>`
  }
  const scrollNodes = ".fw-app,.or-sheetbody,.or-content,.ow-scroll,[data-work-scroll],.or-sidebar"
  function scrollKey(el) {
    return (el.closest("[data-pane]")?.dataset.pane || state.sheet || "desk") + ":" + el.classList[0]
  }
  function captureScroll() {
    root.querySelectorAll(scrollNodes).forEach((el) => {
      if (el.scrollHeight > el.clientHeight && el.clientHeight) state.scroll[scrollKey(el)] = el.scrollTop
    })
  }
  function render() {
    const field = document.activeElement
    const editAttr = ["data-work-input", "data-work-editor", "data-project-editor", "data-ol-query"].find(
      (k) => field?.hasAttribute(k),
    )
    const selector = editAttr && "[" + editAttr + '="' + CSS.escape(field.getAttribute(editAttr)) + '"]'
    const selection = selector ? [field.selectionStart, field.selectionEnd] : null
    root.dataset.layout = state.layout
    root.innerHTML = `${boardHeader()}<div class="or-reviewstage">${device()}${state.layout === "phone" ? overview() : ""}</div>`
    root.querySelectorAll(scrollNodes).forEach((el) => {
      const top = state.scroll[scrollKey(el)]
      if (top) el.scrollTop = top
    })
    preview.mount(root, state)
    work.mount(root, state, render)
    lib.mount(root, state, render)
    if (state.sheet) {
      const dialog = root.querySelector(".or-overlay")
      root.querySelector(".or-board-head").inert = true
      const overviewEl = root.querySelector(".or-overview")
      if (overviewEl) overviewEl.inert = true
      dialog.parentElement.querySelectorAll(":scope > :not(.or-overlay)").forEach((el) => (el.inert = true))
    }
    if (selector) {
      const restored = root.querySelector(selector)
      if (restored && !restored.closest("[inert]")) {
        restored.focus({ preventScroll: true })
        if (selection[0] != null) restored.setSelectionRange(...selection)
      }
    }
  }
  function launch(kind) {
    const project = state.project
    const ids = {
      Files: "fieldwork-files",
      Git: "fieldwork-git",
      Terminal: "fieldwork-terminal",
      Preview: previewId,
    }
    const canonical = project === "Fieldwork" && ids[kind]
    if (canonical) {
      registerView(canonical)
      open(canonical, true)
      return
    }
    const id = "session-" + Date.now().toString(36)
    const count = all().filter((x) => x.kind === kind && x.project === project).length + 1
    const title =
      { Files: "Project files", Git: "Working tree", Terminal: "Project shell" }[kind] ||
      `${kindName({ kind })} ${count}`
    state.extraItems.push({
      id,
      title,
      project,
      kind,
      status: ["Browser", "Preview", "Files", "Git"].includes(kind) ? "Ready" : "Running",
      detail: project + " workspace",
    })
    open(id, true)
  }
  function fallback(id) {
    const choices = [...state.panes, ...state.recent, ...all().map((x) => x.id)]
    const next = choices.find((x) => x !== id && !state.closed.includes(x))
    if (next) open(next, true)
    else {
      state.panes = []
      state.sheet = "windows"
      state.pairFrom = ""
    }
  }
  function setLayout(v) {
    if (v === "desk" && state.layout !== "desk" && state.panes.length === 1 && current().kind === "Preview") {
      const related = all().find(
        (w) =>
          w.project === current().project &&
          ["Claude", "Codex"].includes(w.kind) &&
          !state.closed.includes(w.id),
      )
      if (related) {
        state.panes = [state.active, related.id]
        state.deskCompanion = related.id
      }
    } else if (v !== "desk" && state.deskCompanion && state.panes.includes(state.deskCompanion)) {
      state.panes = [state.active]
      delete state.deskCompanion
    }
    state.layout = v
    state.simKeys = false
    dismiss()
  }
  function keyboardPreview() {
    const was = state.simKeys
    if (
      !was &&
      !["Claude", "Codex", "Terminal", "Antigravity", "Grok Build", "Custom agent"].includes(current().kind)
    ) {
      open(agentId)
    }
    dismiss()
    state.simKeys = !was
  }
  const route = () => ({
    active: state.active,
    panes: [...state.panes],
    sheet: state.sheet,
    project: state.project,
    target: state.target,
    pairFrom: state.pairFrom,
  })
  function dispatch(a, id = state.active) {
    const before = route()
    interacted = true
    captureScroll()
    if (a.startsWith("lib-") && lib.action(a, state)) {
    } else if (a.startsWith("fw-") && preview.action(a, state)) {
    } else if (a.startsWith("work-") && work.action(a, state, id)) {
    } else if (a.startsWith("sheet:")) showSheet(a.slice(6))
    else if (a === "dismiss") dismiss()
    else if (a.startsWith("open:")) {
      const dest = a.slice(5)
      if (state.pairFrom === dest) {
        notice("Choose a different window")
      } else open(dest)
    } else if (a.startsWith("layout:")) setLayout(a.slice(7))
    else if (a.startsWith("size:")) state.typeSize = Number(a.slice(5))
    else if (a === "keyboard") keyboardPreview()
    else if (a === "restore-preview") open(state.lastTest || previewId, true)
    else if (a === "pair-build") {
      registerView(buildId)
      state.panes = [buildId, agentId]
      state.active = agentId
      state.closed = state.closed.filter((x) => !state.panes.includes(x))
      state.project = "Fieldwork"
      remember(agentId)
      dismiss()
    } else if (a.startsWith("focus:")) {
      const next = a.slice(6)
      state.active = next
      state.project = item(next).project
      remember(next)
    } else if (a.startsWith("solo:")) open(a.slice(5), true)
    else if (a.startsWith("split:")) {
      state[splitKey()] = Number(a.slice(6))
      dismiss()
    } else if (a === "swap") {
      state.panes.reverse()
      dismiss()
    } else if (a.startsWith("choose-pair:")) {
      state.pairFrom = a.slice(12)
      showSheet("windows")
    } else if (a.startsWith("options:")) showSheet("options", a.slice(8))
    else if (a.startsWith("close:")) {
      const dest = a.slice(6)
      if (!state.closed.includes(dest)) state.closed.push(dest)
      fallback(dest)
      notice("View closed · saved in Windows")
    } else if (a.startsWith("confirm-stop:")) showSheet("stop", a.slice(13))
    else if (a.startsWith("stop:")) {
      const dest = a.slice(5)
      state.statuses[dest] = "Stopped"
      dismiss()
      notice("Job stopped · output retained")
    } else if (a === "interrupt-now") {
      state.statuses[agentId] = "Interrupted"
      open(agentId, true)
      notice("Agent interrupted · session restored")
    } else if (a.startsWith("launch:")) launch(a.slice(7))
    else if (a.startsWith("project:")) {
      const p = a.slice(8),
        dest = [...state.recent, ...all().map((x) => x.id)].find(
          (x) => item(x).project === p && !state.closed.includes(x),
        )
      if (dest) open(dest, true)
      else {
        state.project = p
        showSheet("new")
      }
    } else if (a.startsWith("filter:")) {
      showSheet("windows")
      lib.setKind?.(state, a.slice(7))
    } else if (a.startsWith("provider:")) {
      state.provider = a.slice(9)
      state.providerNote = ""
      showSheet("provider")
    } else if (a.startsWith("provider-demo:"))
      state.providerNote = a.endsWith("account")
        ? "Example session · the provider opens its own sign-in or configuration flow here."
        : "Example session · the Linux installer checks the CLI version independently of the Orion app."
    else return
    render()
    save()
    window.OrionNavigation?.record(before, route(), a)
  }
  root.addEventListener("click", (e) => {
    const btn = e.target.closest("[data-action]")
    if (!btn || !root.contains(btn)) return
    const a = btn.dataset.action,
      wasSheet = state.sheet,
      paneId = btn.closest("[data-pane]")?.dataset.pane
    if (!wasSheet) opener = a
    if (paneId) {
      state.active = paneId
      state.project = item(paneId).project
    }
    dispatch(a, paneId || state.active)
    if (!wasSheet && state.sheet) root.querySelector(".or-sheethead .or-icon")?.focus({ preventScroll: true })
    if (wasSheet && !state.sheet) {
      const target = [...root.querySelectorAll("[data-action]")].find(
        (b) => b.dataset.action === opener && b.getClientRects().length,
      )
      ;(target || root.querySelector(".or-projbutton"))?.focus({ preventScroll: true })
    }
  })
  root.addEventListener("focusin", (e) => {
    const id = e.target.closest("[data-pane]")?.dataset.pane
    if (id && id !== state.active) {
      state.active = id
      state.project = item(id).project
      const header = root.querySelector(".or-apphead")
      if (header) header.outerHTML = projectHead()
      root
        .querySelectorAll("[data-pane]")
        .forEach((el) => el.classList.toggle("or-active", el.dataset.pane === id))
      deferredSave()
    }
  })
  root.addEventListener("contextmenu", (e) => {
    const p = e.target.closest("[data-pane]")
    if (!p || e.target.closest("input,textarea,pre,code") || getSelection()?.toString()) return
    e.preventDefault()
    dispatch("options:" + p.dataset.pane)
  })
  root.addEventListener("orion-work-change", deferredSave)
  root.addEventListener("input", (e) => {
    interacted = true
    if (e.target.matches(".or-splitter input")) {
      state[splitKey()] = Number(e.target.value)
      root.querySelector(".or-device").style.setProperty("--or-ratio", splitValue() + "%")
    }
    deferredSave()
  })
  root.addEventListener("pointerdown", (e) => {
    const bar = e.target.closest(".or-splitter")
    if (!bar) return
    e.preventDefault()
    bar.querySelector("input").focus({ preventScroll: true })
    pointerResize = bar
    bar.setPointerCapture(e.pointerId)
  })
  root.addEventListener("pointermove", (e) => {
    if (!pointerResize) return
    const p = pointerResize.parentElement
    const r = p.getBoundingClientRect(),
      vertical = getComputedStyle(p).flexDirection === "column"
    state[splitKey()] = Math.max(
      25,
      Math.min(
        75,
        Math.round(100 * (vertical ? (e.clientY - r.top) / r.height : (e.clientX - r.left) / r.width)),
      ),
    )
    root.querySelector(".or-device").style.setProperty("--or-ratio", splitValue() + "%")
    pointerResize.querySelector("input").value = splitValue()
  })
  root.addEventListener("pointerup", () => {
    if (pointerResize) {
      pointerResize = null
      save()
    }
  })
  root.addEventListener("pointercancel", () => {
    pointerResize = null
  })
  document.addEventListener("keydown", (e) => {
    if (e.isComposing || e.defaultPrevented) return
    const editable = e.target.closest?.("input:not([type=range]),textarea,[contenteditable=true]")
    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "k") {
      e.preventDefault()
      dispatch("sheet:windows")
      root.querySelector(".or-sheet input[type=search],.or-sheet input[type=text]")?.focus()
    } else if (e.key === "Escape" && (state.sheet || state.simKeys)) {
      e.preventDefault()
      if (state.sheet) dispatch("dismiss")
      else dispatch("keyboard")
      root.querySelector(".or-projbutton")?.focus()
    } else if (e.altKey && e.key.toLowerCase() === "a") {
      e.preventDefault()
      dispatch("sheet:attention")
    } else if (e.altKey && e.key === "ArrowLeft" && !editable) {
      e.preventDefault()
      const prev = state.recent.find((x) => x !== state.active && !state.closed.includes(x))
      if (prev) dispatch("open:" + prev)
    } else if (e.key === "Tab" && state.sheet) {
      const nodes = [
        ...root.querySelectorAll(".or-sheet :is(button,input,select,textarea):not([disabled])"),
      ].filter((n) => n.getClientRects().length)
      if (!nodes.length) return
      const first = nodes[0],
        last = nodes[nodes.length - 1]
      if (
        !nodes.includes(document.activeElement) ||
        (e.shiftKey && document.activeElement === first) ||
        (!e.shiftKey && document.activeElement === last)
      ) {
        e.preventDefault()
        ;(e.shiftKey ? last : first).focus()
      }
    }
  })
  const vv = window.visualViewport
  let maxViewport = innerHeight,
    oldWidth = innerWidth
  function onViewport() {
    if (Math.abs(innerWidth - oldWidth) > 60) {
      maxViewport = innerHeight
      oldWidth = innerWidth
    }
    maxViewport = Math.max(maxViewport, innerHeight)
    const deviceEl = root.querySelector(".or-device")
    deviceEl?.style.setProperty("--or-ratio", splitValue() + "%")
    const edit = document.activeElement?.matches("input:not([type=range]),textarea,[contenteditable=true]")
    const now = !!edit && maxViewport - (vv?.height || innerHeight) > 120
    if (root.classList.contains("or-standalone"))
      root.style.setProperty("--or-device-height", `${Math.round(vv?.height || innerHeight)}px`)
    if (realKeyboard !== now) {
      realKeyboard = now
      const d = root.querySelector(".or-device")
      d?.classList.toggle("or-typing", now || state.simKeys)
      if (state.panes.length === 2 && d) {
        let tabs = d.querySelector(".or-pairtabs")
        if (now && !tabs) {
          tabs = document.createElement("div")
          tabs.className = "or-pairtabs"
          tabs.innerHTML = state.panes
            .map(
              (id) =>
                `<button data-action="focus:${attr(id)}" aria-pressed="${id === state.active}">${esc(kindName(item(id)))}</button>`,
            )
            .join("")
          d.querySelector(".or-apphead").after(tabs)
        }
        if (!now && !state.simKeys) tabs?.remove()
      }
    }
  }
  vv?.addEventListener("resize", onViewport)
  window.addEventListener("resize", onViewport)
  window.addEventListener("pagehide", () => {
    captureScroll()
    save()
  })
  window.addEventListener("openai:set_globals", (e) => {
    const saved = e.detail?.globals?.widgetState?.privateContent?.workspace
    if (saved && !interacted && !hydrated) {
      hydrated = true
      restore(saved)
      render()
    }
  })
  render()
  onViewport()
  window.OrionNavigation?.init(route(), (restored) => {
    Object.assign(state, restored, { simKeys: false })
    state.closed = state.closed.filter((id) => !state.panes.includes(id))
    if (state.panes.includes(state.active)) {
      remember(state.active)
      if (current().kind === "Preview") state.lastTest = state.active
    }
    render()
    save()
  })
})()
