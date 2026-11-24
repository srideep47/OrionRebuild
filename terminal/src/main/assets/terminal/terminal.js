'use strict';

const terminal = new Terminal({
  fontFamily: 'monospace',
  fontSize: 13,
  lineHeight: 1.1,
  cursorBlink: true,
  scrollback: 2500,
  theme: {
    background: '#10151d',
    foreground: '#e1e9f2',
    cursor: '#8af0cd',
    selectionBackground: '#2d5360',
  },
});

const fit = new FitAddon.FitAddon();
terminal.loadAddon(fit);
terminal.loadAddon(new WebLinksAddon.WebLinksAddon((_event, uri) => OrionPty.openLink(uri)));
terminal.open(document.getElementById('terminal'));
let replaying = false;
terminal.onData((data) => {
  if (!replaying) OrionPty.send(data);
});
terminal.onResize(({ rows, cols }) => OrionPty.resize(rows, cols));

function decode(base64) {
  const binary = atob(base64);
  return Uint8Array.from(binary, (character) => character.charCodeAt(0));
}

window.orionWrite = (base64) => terminal.write(decode(base64));
window.orionPaste = (base64) => terminal.paste(new TextDecoder().decode(decode(base64)));
window.orionReplay = (base64, reset) => {
  // Start replay after any queued live output, and suppress replies to historical terminal queries.
  terminal.write('', () => {
    if (reset) {
      terminal.reset();
      terminal.clear();
      OrionPty.resize(terminal.rows, terminal.cols);
    }
    replaying = true;
  });
  terminal.write(decode(base64), () => { replaying = false; });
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
