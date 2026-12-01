;(() => {
  "use strict"

  const recordings = [
    {
      id: "rain",
      title: "Rain on tin",
      place: "Munnar, Kerala",
      duration: 48,
      seed: 4,
      markers: [
        ["First drops", 4.2],
        ["Roofline", 18.4],
        ["Downpour", 32.7],
      ],
    },
    {
      id: "river",
      title: "River bend",
      place: "Devikulam, Kerala",
      duration: 72,
      seed: 7,
      markers: [
        ["Riverbank", 9.5],
        ["Crossing", 44.2],
      ],
    },
    {
      id: "birds",
      title: "Before sunrise",
      place: "Marayoor, Kerala",
      duration: 36,
      seed: 11,
      markers: [
        ["First call", 7.2],
        ["Canopy", 22.4],
      ],
    },
  ]

  const defaults = { recording: "rain", view: "detail", position: 18.4, selected: 1, playingSince: 0 }
  const activeMounts = new WeakMap()
  const iconNames = {
  "archive": "list-music",
  "back": "chevron-left",
  "location": "map-pin",
  "play": "play",
  "pause": "pause",
  "previous": "skip-back",
  "next": "skip-forward",
  "plus": "plus",
  "marker": "flag",
  "file": "audio-lines",
  "arrow": "chevron-right"
}
  const icon = (name, size = 20) => window.OIcon(iconNames[name] || "app-window", size)

  function time(seconds, tenths = true) {
    const units = Math.round(seconds * 10)
    const minutes = Math.floor(units / 600)
    const whole = Math.floor(units / 10) % 60
    return (
      String(minutes).padStart(2, "0") +
      ":" +
      String(whole).padStart(2, "0") +
      (tenths ? "." + (units % 10) : "")
    )
  }

  function previewState(state) {
    if (!state.preview) state.preview = { ...defaults }
    const p = state.preview
    for (const [key, value] of Object.entries(defaults)) {
      if (p[key] === undefined) p[key] = value
    }
    if (!p.notes) p.notes = {}
    return p
  }

  function recordingFor(p) {
    return recordings.find((item) => item.id === p.recording) || recordings[0]
  }

  function markersFor(p, recording) {
    return p.notes[recording.id] || recording.markers
  }

  function position(p, recording) {
    const elapsed = p.playingSince ? Math.max(0, Date.now() - p.playingSince) / 1000 : 0
    return Math.min(recording.duration, p.position + elapsed)
  }

  function seek(p, recording, value) {
    p.position = Math.max(0, Math.min(recording.duration, value))
    if (p.playingSince) p.playingSince = p.position < recording.duration ? Date.now() : 0
  }

  function wordmark() {
    return '<div class="fw-wordmark"><svg aria-hidden="true" viewBox="0 0 25 24" width="25" height="24" fill="none" stroke="currentColor" stroke-width="2.7" stroke-linecap="round"><path d="M2 10v4m5-8v12m5-16v20m5-17v12m5-9v5"/></svg><span>Fieldwork</span></div>'
  }

  const wavePaths = new Map()
  function waveform(seed) {
    if (wavePaths.has(seed)) return wavePaths.get(seed)
    let randomState = seed * 7531
    function next() {
      randomState = (1664525 * randomState + 1013904223) >>> 0
      return randomState / 4294967296
    }
    const bars = []
    for (let i = 0; i < 217; i++) {
      const x = i / 216
      const body = Math.pow(Math.abs(Math.sin(x * 19 + seed) * Math.cos(x * 7 - 1.6)), 1.4)
      const attack = Math.pow(Math.max(0, Math.cos(x * 74 + seed * 0.7)), 6)
      const taper = Math.min(1, x * 22, (1 - x) * 14)
      const height = (3 + (11 + 21 * body + 12 * attack) * (0.31 + 0.69 * next())) * (0.18 + 0.82 * taper)
      const top = (50 - height * (0.68 + 0.4 * next())).toFixed(1)
      const bottom = (50 + height * (0.69 + 0.4 * next())).toFixed(1)
      bars.push("M" + (i * 2 + 1) + " " + top + "V" + bottom)
    }
    const result = bars.join("")
    wavePaths.set(seed, result)
    return result
  }

  function chart(p, rec, at) {
    const path = waveform(rec.seed)
    const markers = markersFor(p, rec)
    return (
      '<div class="fw-chart" data-fw-chart style="--fw-pos:' +
      (at / rec.duration) * 100 +
      '%">' +
      '<div class="fw-waveplot"><svg class="fw-wave" aria-hidden="true" viewBox="0 0 434 100" preserveAspectRatio="none"><path d="' +
      path +
      '"/></svg>' +
      '<svg class="fw-wave fw-played" aria-hidden="true" viewBox="0 0 434 100" preserveAspectRatio="none"><path d="' +
      path +
      '"/></svg>' +
      markers
        .map(
          ([, seconds]) =>
            '<i class="fw-mark-tick" style="left:' + (seconds / rec.duration) * 100 + '%"></i>',
        )
        .join("") +
      '<i class="fw-needle" aria-hidden="true"></i>' +
      '<input type="range" class="fw-seek" data-fw-seek aria-label="Recording playhead" aria-valuetext="' +
      time(at) +
      '" min="0" max="' +
      rec.duration +
      '" step="0.1" value="' +
      at.toFixed(1) +
      '">' +
      '</div><div class="fw-ruler" aria-hidden="true">' +
      [0, 1, 2, 3, 4].map((i) => "<span>" + time((rec.duration * i) / 4, false) + "</span>").join("") +
      "</div></div>"
    )
  }

  function detail(p, rec) {
    const at = position(p, rec)
    const marks = markersFor(p, rec)
    return (
      '<div class="fw-rec-heading"><div class="fw-place">' +
      icon("location", 14) +
      rec.place +
      "</div>" +
      "<h2>" +
      rec.title +
      "</h2></div>" +
      chart(p, rec, at) +
      '<div class="fw-transport"><div class="fw-clock"><strong data-fw-clock>' +
      time(at) +
      "</strong><small> / " +
      time(rec.duration, false) +
      "</small></div>" +
      '<div class="fw-transport-btns"><button type="button" data-action="fw-previous" aria-label="Previous marker">' +
      icon("previous", 18) +
      "</button>" +
      '<button type="button" class="fw-play" data-action="fw-play" aria-label="' +
      (p.playingSince ? "Pause" : "Play") +
      ' recording">' +
      icon(p.playingSince ? "pause" : "play", 23) +
      "</button>" +
      '<button type="button" data-action="fw-next" aria-label="Next marker">' +
      icon("next", 18) +
      "</button></div></div>" +
      '<section class="fw-markers" aria-label="Recording markers"><div class="fw-mark-head"><h3>Markers</h3>' +
      '<button type="button" class="fw-add" data-action="fw-add" aria-label="Add marker at playhead">' +
      icon("plus", 17) +
      "</button></div>" +
      marks
        .map(
          ([name, seconds], i) =>
            '<button type="button" data-action="fw-marker-' +
            i +
            '" aria-pressed="' +
            (i === p.selected) +
            '" class="fw-marker' +
            (i === p.selected ? " fw-selected" : "") +
            '"><span class="fw-marker-icon">' +
            icon("marker", 16) +
            "</span><span>" +
            name +
            "</span><time>" +
            time(seconds) +
            "</time></button>",
        )
        .join("") +
      '</section><div class="fw-format">WAV <i></i> 48 kHz <i></i> 24-bit stereo</div>'
    )
  }

  function library(p) {
    return (
      '<div class="fw-rec-heading fw-library-title"><h2>Recordings</h2></div>' +
      '<div class="fw-library">' +
      recordings
        .map(
          (rec) =>
            '<button type="button" data-action="fw-open-' +
            rec.id +
            '" class="fw-library-row"><span class="fw-file-icon">' +
            icon("file", 23) +
            '</span><span class="fw-library-text"><strong>' +
            rec.title +
            "</strong><small>" +
            rec.place +
            "</small></span><time>" +
            time(rec.duration, false) +
            "</time>" +
            icon("arrow", 15) +
            "</button>",
        )
        .join("") +
      "</div>"
    )
  }

  function render(state) {
    const p = previewState(state)
    const rec = recordingFor(p)
    const isLibrary = p.view === "library"
    return (
      '<section class="fw-app" aria-label="Fieldwork audio recorder"><div class="fw-inner"><header class="fw-top">' +
      wordmark() +
      '<button type="button" class="fw-library-btn" data-action="' +
      (isLibrary ? "fw-back" : "fw-library") +
      '">' +
      icon(isLibrary ? "back" : "archive", 17) +
      (isLibrary ? "Recording" : "Library") +
      "</button></header>" +
      (isLibrary ? library(p) : detail(p, rec)) +
      "</div></section>"
    )
  }

  function action(id, state) {
    if (!id.startsWith("fw-")) return false
    const p = previewState(state)
    const rec = recordingFor(p)
    const at = position(p, rec)
    const marks = markersFor(p, rec)

    if (id === "fw-library") p.view = "library"
    else if (id === "fw-back") p.view = "detail"
    else if (id === "fw-play") {
      const shouldPlay = !p.playingSince || at >= rec.duration
      p.position = at >= rec.duration ? 0 : at
      p.playingSince = shouldPlay ? Date.now() : 0
    } else if (id.startsWith("fw-open-")) {
      const next = recordings.find((item) => item.id === id.slice(8))
      if (!next) return false
      if (next.id !== p.recording)
        Object.assign(p, { recording: next.id, position: 0, selected: -1, playingSince: 0 })
      p.view = "detail"
    } else if (id === "fw-add") {
      const seconds = Math.round(at * 10) / 10
      const same = marks.findIndex((row) => row[1] === seconds)
      if (same >= 0) p.selected = same
      else {
        const added = ["Marker " + (marks.length + 1), seconds]
        const sorted = [...marks, added].sort((a, b) => a[1] - b[1])
        p.notes[rec.id] = sorted
        p.selected = sorted.indexOf(added)
      }
    } else if (id === "fw-previous" || id === "fw-next" || id.startsWith("fw-marker-")) {
      let index
      if (id === "fw-previous") {
        index = marks.reduce((prev, mark, i) => (mark[1] < at - 0.1 ? i : prev), -1)
      } else if (id === "fw-next") {
        index = marks.findIndex((mark) => mark[1] > at + 0.1)
      } else {
        index = Number(id.slice(10))
        if (!Number.isInteger(index) || !marks[index]) return false
      }
      p.selected = index
      seek(p, rec, index < 0 ? (id === "fw-next" ? rec.duration : 0) : marks[index][1])
    } else return false
    return true
  }

  function mount(root, state) {
    const apps = root.matches?.(".fw-app") ? [root] : root.querySelectorAll(".fw-app")
    for (const app of apps) {
      const p = previewState(state)
      const rec = recordingFor(p)
      if (activeMounts.has(app)) continue
      activeMounts.set(app, true)
      const scrollKey = p.view === "library" ? "library" : rec.id
      if (!p.scrollOffsets) p.scrollOffsets = {}
      app.scrollTop = p.scrollOffsets[scrollKey] || 0
      app.addEventListener(
        "scroll",
        () => {
          p.scrollOffsets[scrollKey] = app.scrollTop
        },
        { passive: true },
      )
      const input = app.querySelector("[data-fw-seek]")
      if (!input) continue
      const chart = app.querySelector("[data-fw-chart]")
      const clock = app.querySelector("[data-fw-clock]")
      function update() {
        const at = position(p, rec)
        clock.textContent = time(at)
        chart.style.setProperty("--fw-pos", (at / rec.duration) * 100 + "%")
        input.value = at.toFixed(1)
        input.setAttribute("aria-valuetext", time(at))
        if (at >= rec.duration && p.playingSince) {
          p.position = rec.duration
          p.playingSince = 0
          const play = app.querySelector('[data-action="fw-play"]')
          play.innerHTML = icon("play", 23)
          play.setAttribute("aria-label", "Play recording")
        }
      }
      input.addEventListener("input", () => {
        seek(p, rec, Number(input.value))
        update()
      })
      if (p.playingSince) {
        update()
        const timer = setInterval(() => {
          if (!app.isConnected || !p.playingSince) clearInterval(timer)
          else update()
        }, 100)
      }
    }
  }

  window.Fieldwork = { render, action, mount }
})()
