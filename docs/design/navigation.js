;(() => {
  "use strict"

  // Inline review embeds use their host's navigation. The standalone page owns
  // only same-document entries added after the initial workspace has opened.
  if (window.top !== window || !document.querySelector("#orion-review.or-standalone")) return

  const key = "orionWorkspaceRouteV1"
  let applyRoute, pending

  function route(state) {
    return {
      panes: [...state.panes],
      active: state.active,
      project: state.project,
      sheet: state.sheet || "",
      target: state.target || "",
      pairFrom: state.pairFrom || "",
    }
  }

  function sameWork(a, b) {
    return (
      a.active === b.active &&
      a.project === b.project &&
      a.panes.length === b.panes.length &&
      a.panes.every((id, i) => id === b.panes[i])
    )
  }

  function sameRoute(a, b) {
    return sameWork(a, b) && a.sheet === b.sheet && a.target === b.target && a.pairFrom === b.pairFrom
  }

  function write(method, current, depth = 0, base = null) {
    history[method]({ ...history.state, [key]: { current, depth, base } }, "")
  }

  // A selection from Windows or Attention should return directly to the
  // preceding workspace. Remove its transient panel trail from the Back path.
  function exitPanels(next, entry) {
    const opensWork = !sameWork(entry.base, next)
    if (opensWork && entry.depth === 1) {
      write("replaceState", next)
      return
    }
    pending = { next, opensWork, queued: [] }
    history.go(-entry.depth)
  }

  function record(before, after, action) {
    if (!applyRoute) return
    const prev = route(before),
      next = route(after)
    if (pending) {
      pending.queued.push([prev, next, action])
      return
    }
    const entry = history.state?.[key]
    if (!entry) return
    // Pointer focus inside a split can change the active pane between actions.
    if (!sameRoute(entry.current, prev)) write("replaceState", prev, entry.depth, entry.base)
    if (sameRoute(prev, next)) return
    if (next.sheet) {
      write("pushState", next, entry.depth + 1, entry.base || prev)
    } else if (prev.sheet && entry.depth && entry.base) {
      exitPanels(next, entry)
    } else {
      const samePanes =
        next.panes.length === prev.panes.length && next.panes.every((id) => prev.panes.includes(id))
      write(samePanes ? "replaceState" : "pushState", next)
    }
  }

  function onPop(event) {
    const entry = event.state?.[key]
    if (!entry) return
    if (pending) {
      const { next, opensWork, queued } = pending
      pending = null
      write(opensWork ? "pushState" : "replaceState", next)
      for (const args of queued) record(...args)
      return
    }
    // Only view location is historical. Job state, drafts and preview
    // checkpoints continue to come from the live workspace.
    applyRoute(route(entry.current))
  }

  function init(state, apply) {
    if (applyRoute) return
    applyRoute = apply
    const entry = history.state?.[key]
    if (entry && Array.isArray(entry.current?.panes)) applyRoute(route(entry.current))
    else write("replaceState", route(state))
    window.addEventListener("popstate", onPop)
  }

  window.OrionNavigation = { init, record }
})()
