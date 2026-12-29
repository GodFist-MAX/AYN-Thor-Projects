'use strict';
/* Drives the quick menu's brightness slider the way a finger does, and prints the value it shows
   after the drag has lasted past the 60ms apply. Needs the jsdom package on NODE_PATH. */

const fs = require('fs');
const path = require('path');

let JSDOM, VirtualConsole;
try {
  ({ JSDOM, VirtualConsole } = require('jsdom'));
} catch (e) {
  console.error('slider_drag_check needs the jsdom package');
  process.exit(2);
}

const root = process.argv[2] || path.join(__dirname, '..');
const quick = path.join(root, 'app/assets/www/js/quickpanel.js');
const TRACK = 200;
const DOWN = 80;
const MOVE = 90;
const HOLD_MS = 120;
const target = Math.round(MOVE / TRACK * 100);

const virtualConsole = new VirtualConsole();
virtualConsole.sendTo(console);
const dom = new JSDOM('<!doctype html><html><body></body></html>', {
  url: 'http://127.0.0.1/app/index.html',
  runScripts: 'dangerously',
  virtualConsole,
});
const { window } = dom;
window.Native = {
  quick(id, v) {
    const n = Number(v);
    return JSON.stringify({
      brightness: id === 'brightness' ? n : 0.5,
      volume: id === 'volume' ? n : 0.5,
    });
  },
};

function script(code) {
  const s = window.document.createElement('script');
  s.textContent = code;
  window.document.body.appendChild(s);
}

script(`
  function $(s, root) { return (root || document).querySelector(s); }
  function esc(s) { return String(s == null ? '' : s); }
  function clamp(v, a, b) { return Math.max(a, Math.min(b, v)); }
  function miniGlyph() { return ''; }
  function wifiSvg() { return ''; }
  function batterySvg() { return ''; }
  function el(tag, cls) { var e = document.createElement(tag); if (cls) e.className = cls; return e; }
  var Fmt = { clock: function () { return '12:00'; }, ago: function () { return ''; } };
  var Theme = { s: { clock24: false } };
  var Sound = { play: function () {} };
  var PAGE = 'top';
`);
script(fs.readFileSync(quick, 'utf8') + '\nwindow.QuickPanel = QuickPanel;\n');
script(`
  const zero = { x: 0, y: 0, left: 0, top: 0, right: 0, bottom: 0, width: 0, height: 0 };
  const box = { x: 0, y: 0, left: 0, top: 0, right: ${TRACK}, bottom: 20, width: ${TRACK}, height: 20 };
  Element.prototype.getBoundingClientRect = function () { return this.isConnected ? box : zero; };
  const host = document.createElement('div');
  document.body.appendChild(host);
  window.__host = host;
  var panel = window.QuickPanel;
  panel.el = host;
  panel.nat = window.Native;
  panel.state = { brightness: 0.5, volume: 0.5, wifi: false, bt: false, battery: 80 };
  panel.open = true;
  panel.render();
  const knob = host.querySelector('.qs[data-act=brightness] .knob');
  function point(type, x, node) {
    const ev = new MouseEvent(type, { bubbles: true, cancelable: true, clientX: x, clientY: 10 });
    if (ev.clientX !== x) throw new Error('pointer event dropped clientX');
    node.dispatchEvent(ev);
  }
  point('pointerdown', ${DOWN}, knob);
  window.__move = () => {
    point('pointermove', ${MOVE}, host);
    return host.querySelector('.qs[data-act=brightness] .qv').textContent;
  };
`);

setTimeout(() => {
  const shown = window.__move();
  const kept = shown === target + '%';
  console.log('drag_ms=' + HOLD_MS);
  console.log('target=' + target + '%');
  console.log('shown=' + shown);
  console.log('kept=' + kept);
  process.exit(kept ? 0 : 1);
}, HOLD_MS);
