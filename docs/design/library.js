;(() => {
  "use strict"

  const entries = [
    ["fieldwork-preview", "Rain on tin", "Fieldwork", "Preview", "Ready", "Android recorder"],
    ["fieldwork-agent", "Recorder integration", "Fieldwork", "Claude", "Waiting", "Android debug build"],
    ["fieldwork-waveform", "Waveform rendering", "Fieldwork", "Codex", "Running", "Audio timeline"],
    ["fieldwork-expo", "Expo Audio reference", "Fieldwork", "Browser", "Ready", "docs.expo.dev"],
    ["fieldwork-marks", "Marker storage", "Fieldwork", "Claude", "Running", "Local recording database"],
    ["fieldwork-migration", "Archive migration", "Fieldwork", "Codex", "Interrupted", "Session checkpoint"],
    ["fieldwork-audio", "Android audio guide", "Fieldwork", "Browser", "Ready", "developer.android.com"],
    ["fieldwork-share", "Share sheet", "Fieldwork", "Claude", "Finished", "Audio export"],
    ["fieldwork-convert", "WAV metadata", "Fieldwork", "Codex", "Finished", "Recorder fixtures"],
    ["fieldwork-web", "Capture API", "Fieldwork", "Browser", "Ready", "developer.mozilla.org"],
    ["fieldwork-style", "Recorder controls", "Fieldwork", "Claude", "Running", "Transport button styles"],
    ["fieldwork-a11y", "Focus order", "Fieldwork", "Codex", "Finished", "Recorder accessibility"],
    ["fieldwork-react", "React Native layout", "Fieldwork", "Browser", "Ready", "reactnative.dev"],
    ["atlas-preview", "Trail index", "Atlas", "Preview", "Ready", "Linux ARM64 preview"],
    ["atlas-agent", "Export schema", "Atlas", "Codex", "Waiting", "GeoJSON export"],
    ["atlas-map", "Offline map tiles", "Atlas", "Claude", "Running", "Tile cache"],
    ["atlas-geojson", "GeoJSON specification", "Atlas", "Browser", "Ready", "geojson.org"],
    ["atlas-style", "Contour styles", "Atlas", "Claude", "Finished", "Terrain palette"],
    ["atlas-elev", "Elevation profile", "Atlas", "Codex", "Running", "Route sampling"],
    ["atlas-proj", "Coordinate transforms", "Atlas", "Browser", "Ready", "proj.org"],
    ["atlas-tests", "Route fixtures", "Atlas", "Claude", "Finished", "Offline tests"],
    ["atlas-graph", "Route simplification", "Atlas", "Codex", "Finished", "Path reducer"],
    ["atlas-gtk", "GTK widget reference", "Atlas", "Browser", "Ready", "docs.gtk.org"],
    ["relay-preview", "Queue inspector", "Relay", "Preview", "Ready", "Web service preview"],
    ["relay-backoff", "Retry schedule", "Relay", "Claude", "Running", "Queue worker"],
    ["relay-infer", "Inference adapter", "Relay", "Codex", "Running", "Python runtime"],
    ["relay-fastapi", "FastAPI reference", "Relay", "Browser", "Ready", "fastapi.tiangolo.com"],
    ["relay-api", "Request validation", "Relay", "Claude", "Finished", "API payloads"],
    ["relay-latency", "Latency sampler", "Relay", "Codex", "Finished", "Worker metrics"],
    ["relay-py", "Async task groups", "Relay", "Browser", "Ready", "docs.python.org"],
    ["relay-trace", "Trace retention", "Relay", "Claude", "Finished", "Worker history"],
    ["relay-cache", "Cache pruning", "Relay", "Codex", "Finished", "Local model cache"],
    ["relay-sql", "SQLite transactions", "Relay", "Browser", "Ready", "sqlite.org"],
  ]

  const items = entries.map(([id, title, project, kind, status, detail]) => ({
    id,
    title,
    project,
    kind,
    status,
    detail,
  }))
  const build = {
    id: "fieldwork-build",
    title: "Android debug build",
    project: "Fieldwork",
    kind: "Build",
    status: "Failed",
    detail: "Recorder integration",
  }
  const kindLabel = {
    Claude: "Claude Code",
    Codex: "Codex",
    Preview: "Preview",
    Browser: "Browser",
    Build: "Build",
  }
  const projects = ["Fieldwork", "Atlas", "Relay"]
  const iconNames = {
  "search": "search",
  "filter": "sliders-horizontal",
  "closed": "archive",
  "arrow": "chevron-right",
  "down": "chevron-down",
  "pair": "columns-2",
  "Claude": "asterisk",
  "Codex": "code-xml",
  "Preview": "smartphone",
  "Browser": "globe",
  "Build": "square-terminal",
  "generic": "app-window",
  "check": "check"
}
  const svg = (name, size = 18) => window.OIcon(iconNames[name] || "app-window", size)

  const escape = (value) =>
    String(value ?? "").replace(
      /[&<>"']/g,
      (char) =>
        ({
          "&": "&amp;",
          "<": "&lt;",
          ">": "&gt;",
          '"': "&quot;",
          "'": "&#39;",
        })[char],
    )
  const allItems = (state) => items.concat(state.extraItems ?? [])
  const allProjects = (state) => [...new Set([...projects, ...allItems(state).map((item) => item.project)])]
  const labelOf = (kind) => kindLabel[kind] ?? kind
  const statusOf = (item, state) => state.statuses?.[item.id] ?? item.status
  const isClosed = (item, state) => (state.closed ?? []).includes(item.id)
  const attention = (state) =>
    [build, ...allItems(state).filter((item) => item.id !== build.id)].filter((item) =>
      ["Failed", "Waiting"].includes(statusOf(item, state)),
    )
  const prefs = (state) =>
    (state.library ??= {
      query: "",
      scope: "all",
      project: "",
      kind: "",
      status: "",
      filters: false,
      scrollTop: 0,
      panelTop: 0,
    })
  let savedFocus = ""
  let searchSelection = [0, 0]
  function setKind(state, kind) {
    Object.assign(prefs(state), {
      query: "",
      scope: "all",
      project: "",
      kind,
      status: "",
      filters: Boolean(kind),
      scrollTop: 0,
      panelTop: 0,
    })
    savedFocus = ""
  }
  const filterFields = ["project", "kind", "status"]
  const activeFilters = (p) => filterFields.filter((field) => p[field]).length
  const badge = (kind) =>
    '<span class="ol-icon ol-icon-' +
    escape(kind.toLowerCase()) +
    '">' +
    svg(kind, 20) +
    "</span>"

  function scopeCount(scope, state) {
    const list = allItems(state)
    if (scope === "all") return list.length
    return list.filter((item) => isClosed(item, state) === (scope === "closed")).length
  }

  function includesQuery(item, state, p) {
    const closed = isClosed(item, state)
    const status = statusOf(item, state)
    if ((p.scope === "open" && closed) || (p.scope === "closed" && !closed)) return false
    if (
      (p.project && p.project !== item.project) ||
      (p.kind && p.kind !== item.kind) ||
      (p.status && p.status !== status)
    )
      return false
    const haystack = [
      item.title,
      item.project,
      labelOf(item.kind),
      status,
      item.detail,
      closed ? "closed" : "open",
    ]
      .join(" ")
      .toLowerCase()
    return p.query
      .trim()
      .toLowerCase()
      .split(/\s+/)
      .every((term) => haystack.includes(term))
  }

  function windowRow(item, state) {
    const status = statusOf(item, state)
    const closed = isClosed(item, state)
    const statusTag =
      status === "Ready"
        ? ""
        : '<span class="ol-state ol-state-' + escape(status.toLowerCase()) + '">' + escape(status) + "</span>"
    const label = [closed ? "Reopen" : "Open", item.project, item.title, labelOf(item.kind), status].join(
      ", ",
    )
    return (
      '<button type="button" class="ol-row" data-action="open:' +
      escape(item.id) +
      '" aria-label="' +
      escape(label) +
      '">' +
      badge(item.kind) +
      '<span class="ol-main"><span class="ol-name">' +
      escape(item.title) +
      "</span>" +
      '<span class="ol-sub">' +
      escape(labelOf(item.kind)) +
      (closed ? " · view closed" : "") +
      "</span></span>" +
      statusTag +
      '<span class="ol-chevron">' +
      svg("arrow", 13) +
      "</span></button>"
    )
  }

  function renderResults(state) {
    const p = prefs(state)
    const found = allItems(state).filter((item) => includesQuery(item, state, p))
    let html =
      '<span class="ol-sr">' + found.length + (found.length === 1 ? " window" : " windows") + " found</span>"
    if (!found.length) {
      const onlyClosed = p.scope === "closed" && !p.query && !activeFilters(p)
      return (
        html +
        '<div class="ol-empty">' +
        svg(onlyClosed ? "closed" : "search", 25) +
        "<strong>" +
        (onlyClosed ? "No closed views" : "No matching windows") +
        "</strong>" +
        (onlyClosed
          ? "<span>Closed views can be reopened here.</span>"
          : '<button type="button" class="ol-reset" data-action="lib-reset">Clear search and filters</button>') +
        "</div>"
      )
    }
    for (const project of allProjects(state)) {
      const group = found.filter((item) => item.project === project)
      if (!group.length) continue
      html +=
        '<section class="ol-group"><h3><span>' +
        escape(project) +
        '</span><span class="ol-separator"></span><span class="ol-total">' +
        group.length +
        "</span></h3>" +
        group.map((item) => windowRow(item, state)).join("") +
        "</section>"
    }
    return html
  }

  function filterSelect(field, options, p) {
    const labels = { project: "Project", kind: "Tool", status: "State" }
    return (
      '<label class="ol-select"><span>' +
      labels[field] +
      '</span><select aria-label="Filter by ' +
      labels[field].toLowerCase() +
      '" data-ol-select="' +
      field +
      '">' +
      [
        '<option value="">Any</option>',
        ...options.map(
          (v) =>
            '<option value="' +
            escape(v) +
            '"' +
            (v === p[field] ? " selected" : "") +
            ">" +
            escape(kindLabel[v] || v) +
            "</option>",
        ),
      ].join("") +
      "</select>" +
      svg("down", 12) +
      "</label>"
    )
  }

  function windows(state) {
    const p = prefs(state)
    const count = activeFilters(p)
    const list = allItems(state)
    const scopeNames = { all: "All", open: "Open", closed: "Closed" }
    const segments = Object.entries(scopeNames)
      .map(
        ([key, label]) =>
          '<button type="button" class="ol-scope" data-action="lib-scope:' +
          key +
          '" aria-pressed="' +
          (p.scope === key) +
          '">' +
          label +
          "<span>" +
          scopeCount(key, state) +
          "</span></button>",
      )
      .join("")
    return (
      '<div class="ol-windows"><div class="ol-controls"><div class="ol-searchline"><label class="ol-search">' +
      svg("search", 18) +
      '<input type="search" data-ol-query aria-label="Search windows" placeholder="Search ' +
      list.length +
      ' windows" value="' +
      escape(p.query) +
      '"></label>' +
      '<button type="button" class="ol-filter" aria-label="Window filters' +
      (count ? ", " + count + " active" : "") +
      '" aria-expanded="' +
      Boolean(p.filters) +
      '" data-action="lib-filters">' +
      svg("filter", 16) +
      "<span>Filter" +
      (count ? " · " + count : "") +
      "</span></button></div>" +
      (p.filters
        ? '<div class="ol-filterbar">' +
          filterSelect("project", allProjects(state), p) +
          filterSelect("kind", [...new Set(list.map((item) => item.kind))], p) +
          filterSelect("status", [...new Set(list.map((item) => statusOf(item, state)))], p) +
          "</div>"
        : "") +
      '<div class="ol-scopes" role="group" aria-label="View visibility">' +
      segments +
      "</div></div>" +
      '<div class="ol-results" aria-live="polite" aria-relevant="additions" data-ol-results>' +
      renderResults(state) +
      "</div></div>"
    )
  }

  function attentionView(state) {
    const list = attention(state)
    const agents = list.filter((item) => item.kind !== "Build")
    const hasBuild = list.some((item) => item.id === build.id)
    const buildPanel = hasBuild
      ? '<section class="ol-att-group"><h3>Failed build</h3><div class="ol-fail-box">' +
        '<button type="button" class="ol-att-row" data-action="open:' +
        build.id +
        '">' +
        badge("Build") +
        '<span class="ol-main"><span class="ol-name">' +
        build.title +
        '</span><span class="ol-sub">Fieldwork · MarkerStrip.kt:42</span></span>' +
        '<span class="ol-chevron">' +
        svg("arrow", 15) +
        "</span></button>" +
        '<button type="button" class="ol-pair" data-action="pair-build">' +
        svg("pair", 17) +
        "<span>View logs with agent</span></button></div></section>"
      : ""
    const agentRows = agents
      .map(
        (item) =>
          '<button type="button" class="ol-att-row" data-action="open:' +
          escape(item.id) +
          '">' +
          badge(item.kind) +
          '<span class="ol-main"><span class="ol-name">' +
          escape(item.title) +
          '</span><span class="ol-sub">' +
          escape(item.project) +
          " · " +
          escape(labelOf(item.kind)) +
          (isClosed(item, state) ? " · view closed" : "") +
          '</span></span><span class="ol-chevron">' +
          svg("arrow", 15) +
          "</span></button>",
      )
      .join("")
    return (
      '<div class="ol-attention">' +
      (list.length
        ? buildPanel +
          (agents.length
            ? '<section class="ol-att-group"><h3>Waiting for you <span>' +
              agents.length +
              '</span></h3><div class="ol-agent-list">' +
              agentRows +
              "</div></section>"
            : "")
        : '<div class="ol-empty">' + svg("check", 25) + "<strong>You’re all caught up</strong></div>") +
      "</div>"
    )
  }

  function action(name, state) {
    if (!name.startsWith("lib-")) return false
    const p = prefs(state)
    if (name.startsWith("lib-scope:")) {
      p.scope = name.slice(10)
      p.scrollTop = p.panelTop = 0
    } else if (name === "lib-filters") p.filters = !p.filters
    else if (name === "lib-reset") setKind(state, "")
    else return false
    return true
  }

  function mount(root, state) {
    if (state.sheet !== "windows") {
      savedFocus = ""
      return
    }
    const results = root.querySelector("[data-ol-results]")
    if (!results) return
    const p = prefs(state)
    const panel = results.closest(".ol-windows")
    const search = panel.querySelector("[data-ol-query]")
    const rememberSearchSelection = () => {
      searchSelection = [search.selectionStart, search.selectionEnd]
    }
    const rememberFocus = (el) => {
      if (el === search) {
        savedFocus = "[data-ol-query]"
        rememberSearchSelection()
      } else if (el.dataset.olSelect) {
        savedFocus = '[data-ol-select="' + CSS.escape(el.dataset.olSelect) + '"]'
      } else if (el.dataset.action) {
        savedFocus = '[data-action="' + CSS.escape(el.dataset.action) + '"]'
      }
    }
    panel.addEventListener("focusin", (e) => rememberFocus(e.target))
    panel.addEventListener("focusout", (e) => {
      if (e.relatedTarget && !panel.contains(e.relatedTarget)) savedFocus = ""
    })
    if (savedFocus) {
      const target = panel.querySelector(savedFocus)
      if (target === search) {
        const selection = searchSelection
        search.focus({ preventScroll: true })
        search.setSelectionRange(...selection)
      } else target?.focus({ preventScroll: true })
    }
    panel.scrollTop = p.panelTop || 0
    results.scrollTop = p.scrollTop || 0
    const capturePosition = () => {
      if (!panel.isConnected) return
      p.panelTop = panel.scrollTop
      p.scrollTop = results.scrollTop
    }
    panel.addEventListener("scroll", capturePosition, { capture: true, passive: true })
    panel.addEventListener("click", capturePosition, true)
    panel.addEventListener("keydown", capturePosition, true)
    const updateResults = () => {
      results.innerHTML = renderResults(state)
      p.scrollTop = results.scrollTop = 0
    }
    search.addEventListener("input", () => {
      p.query = search.value
      rememberSearchSelection()
      updateResults()
    })
    search.addEventListener("select", rememberSearchSelection)
    search.addEventListener("keydown", (e) => {
      if (e.isComposing || !["Enter", "ArrowDown"].includes(e.key)) return
      const first = results.querySelector(".ol-row")
      if (!first) return
      e.preventDefault()
      if (e.key === "Enter") first.click()
      else first.focus()
    })
    panel.querySelectorAll("[data-ol-select]").forEach((select) => {
      select.addEventListener("change", () => {
        p[select.dataset.olSelect] = select.value
        const count = activeFilters(p)
        const button = root.querySelector(".ol-filter")
        button.querySelector("span").textContent = count ? "Filter · " + count : "Filter"
        button.setAttribute("aria-label", "Window filters" + (count ? ", " + count + " active" : ""))
        updateResults()
      })
    })
  }

  window.OrionLibrary = {
    items,
    build,
    allItems,
    setKind,
    attention,
    render: (state) => (state.sheet === "attention" ? attentionView(state) : windows(state)),
    action,
    mount,
  }
})()
