'use strict';

const terminal = new Terminal({
  // OSC 8 hyperlinks (used by Codex, Grok and other CLIs for sign-in links) open in the Android browser.
  linkHandler: { activate: (_event, uri) => OrionPty.openLink(uri), allowNonHttpProtocols: false },
  fontFamily: 'monospace',
  fontSize: 13,
  lineHeight: 1.1,
  cursorBlink: true,
  scrollback: 2500,
  // Orion's dark palette: surface1 background and the system colours used across the app.
  theme: {
    background: '#1c1c1e',
    foreground: '#f2f2f7',
    cursor: '#0a84ff',
    cursorAccent: '#1c1c1e',
    selectionBackground: 'rgba(10, 132, 255, 0.35)',
    black: '#1c1c1e', brightBlack: '#8e8e93',
    red: '#ff453a', brightRed: '#ff6961',
    green: '#30d158', brightGreen: '#4cd964',
    yellow: '#ffd60a', brightYellow: '#ffe066',
    blue: '#0a84ff', brightBlue: '#64b5ff',
    magenta: '#bf5af2', brightMagenta: '#da8fff',
    cyan: '#64d2ff', brightCyan: '#8fe0ff',
    white: '#e5e5ea', brightWhite: '#ffffff',
  },
});

const fit = new FitAddon.FitAddon();
terminal.loadAddon(fit);
terminal.loadAddon(new WebLinksAddon.WebLinksAddon((_event, uri) => OrionPty.openLink(uri)));
// Orion's xdg-open inside Linux writes OSC 7777 with a URL; open it on Android without a tap.
terminal.parser.registerOscHandler(7777, (data) => {
  if (!replaying && data.startsWith('open;')) OrionPty.openLink(data.slice(5));
  return true;
});
terminal.open(document.getElementById('terminal'));
let replaying = false;
let restored = false;
let generation = 0;
terminal.onScroll(() => {
  if (!restored || replaying) return;
  const buffer = terminal.buffer.active;
  OrionPty.viewport(buffer.viewportY === buffer.baseY ? -1 : buffer.viewportY, generation);
});
terminal.onData((data) => {
  if (!replaying) OrionPty.send(data);
});
terminal.onResize(({ rows, cols }) => OrionPty.resize(rows, cols));

function decode(base64) {
  const binary = atob(base64);
  return Uint8Array.from(binary, (character) => character.charCodeAt(0));
}

window.orionWrite = (base64, batch) => terminal.write(decode(base64), () => OrionPty.rendered(batch));
window.orionPaste = (base64) => terminal.paste(new TextDecoder().decode(decode(base64)));
window.orionReplay = (base64, reset, viewportLine, sourceGeneration, batch) => {
  // Start replay after any queued live output, and suppress replies to historical terminal queries.
  terminal.write('', () => {
    replaying = true;
    generation = sourceGeneration;
    if (reset) {
      terminal.reset();
      terminal.clear();
      OrionPty.resize(terminal.rows, terminal.cols);
    }
  });
  terminal.write(decode(base64), () => {
    if (viewportLine >= 0) terminal.scrollToLine(viewportLine);
    replaying = false;
    restored = true;
    OrionPty.rendered(batch);
  });
};

let frame;
function fitTerminal() {
  cancelAnimationFrame(frame);
  frame = requestAnimationFrame(() => fit.fit());
}

new ResizeObserver(fitTerminal).observe(document.getElementById('terminal'));
window.addEventListener('resize', fitTerminal);
fitTerminal();
OrionPty.ready();
