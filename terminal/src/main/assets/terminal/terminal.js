'use strict';

const terminal = new Terminal({
  fontFamily: 'monospace',
  fontSize: 13,
  lineHeight: 1.1,
  cursorBlink: true,
  scrollback: 2500,
  theme: {
    background: '#1b1420',
    foreground: '#f5eaf3',
    cursor: '#ffad8c',
    selectionBackground: '#53394f',
  },
});

const fit = new FitAddon.FitAddon();
terminal.loadAddon(fit);
terminal.loadAddon(new WebLinksAddon.WebLinksAddon((_event, uri) => OrionPty.openLink(uri)));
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
