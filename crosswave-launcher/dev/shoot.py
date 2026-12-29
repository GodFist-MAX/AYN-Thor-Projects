#!/usr/bin/env python3
"""Screenshots of the desktop preview (dev/preview.py) in headless Chrome, with stand-ins for the Android bridges.

  python3 dev/shoot.py top|bottom OUT.png [STEP ...]

Steps run in order: key:NAME (as the controller: up, down, left, right, ok, back, options, select, start, l1, r1),
tap:X,Y, drag:X1,Y1,X2,Y2[,MS], long:X,Y, eval:JS, wait:SECONDS. Page errors and console lines are printed.
The top page's bottom-screen messages are posted to the preview server, where the bottom page reads them.
"""
import base64
import json
import os
import subprocess
import sys
import tempfile
import time
import urllib.request

import websocket

CHROME = os.environ.get('CHROME', '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome')
BASE = os.environ.get('CW_PREVIEW', 'http://127.0.0.1:8765')
PORT = 9339

MOCK_TOP = r"""
window.__calls = [];
window.Native = new Proxy({}, { get: (_, fn) => (...a) => {
  window.__calls.push([fn, ...a]);
  if (fn === 'bottom') { const x = new XMLHttpRequest(); x.open('POST', '/dev/vm', false); x.send(a[0]); return ''; }
  if (fn === 'bottomEvent') return true;
  if (fn === 'hasBottomScreen') return true;
  if (fn === 'quick') { const x = new XMLHttpRequest(); x.open('GET', '/api/quick', false); x.send(); return x.responseText; }
  if (fn === 'shortcuts') return '[]';
  console.log('[native] ' + fn + ' ' + JSON.stringify(a));
  return '';
}});
"""
MOCK_BOTTOM = r"""
window.__calls = [];
window.NativeB = new Proxy({}, { get: (_, fn) => (...a) => {
  window.__calls.push([fn, ...a]);
  if (fn === 'state') { const x = new XMLHttpRequest(); x.open('GET', '/dev/vm', false); x.send(); return x.responseText; }
  if (fn === 'topVisible') return true;
  if (fn === 'lastOpened') return '';
  if (fn === 'quick') { const x = new XMLHttpRequest(); x.open('GET', '/api/quick', false); x.send(); return x.responseText; }
  console.log('[nativeB] ' + fn + ' ' + JSON.stringify(a));
  return '';
}});
"""


class CDP:
    def __init__(self, url):
        self.ws = websocket.create_connection(url, suppress_origin=True, timeout=60)
        self.n = 0
        self.events = []

    def call(self, method, **params):
        self.n += 1
        self.ws.send(json.dumps({'id': self.n, 'method': method, 'params': params}))
        while True:
            m = json.loads(self.ws.recv())
            if m.get('id') == self.n:
                if 'error' in m:
                    raise RuntimeError(m['error'])
                return m.get('result', {})
            self.events.append(m)

    def drain(self):
        out = []
        for m in self.events:
            if m.get('method') == 'Runtime.consoleAPICalled':
                out.append('console: ' + ' '.join(str(a.get('value', a.get('description', ''))) for a in m['params']['args']))
            elif m.get('method') == 'Runtime.exceptionThrown':
                d = m['params']['exceptionDetails']
                out.append('EXCEPTION: ' + (d.get('exception', {}).get('description') or d.get('text', '')))
        self.events = []
        return out


def main():
    which, out = sys.argv[1], sys.argv[2]
    steps = sys.argv[3:]
    w, h = (1920, 1080) if which == 'top' else (1240, 1080)
    prof = tempfile.mkdtemp(prefix='cwchrome')
    proc = subprocess.Popen([CHROME, '--headless=new', '--disable-gpu', '--hide-scrollbars', '--remote-debugging-port=%d' % PORT,
                             '--user-data-dir=' + prof, '--window-size=%d,%d' % (w, h), '--autoplay-policy=no-user-gesture-required', 'about:blank'],
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        for _ in range(60):
            try:
                tabs = json.load(urllib.request.urlopen('http://127.0.0.1:%d/json' % PORT, timeout=1))
                page = next(t for t in tabs if t['type'] == 'page')
                break
            except Exception:
                time.sleep(0.2)
        c = CDP(page['webSocketDebuggerUrl'])
        c.call('Runtime.enable')
        c.call('Page.enable')
        c.call('Emulation.setDeviceMetricsOverride', width=w, height=h, deviceScaleFactor=1, mobile=False)
        c.call('Page.addScriptToEvaluateOnNewDocument', source=MOCK_TOP if which == 'top' else MOCK_BOTTOM)
        c.call('Page.navigate', url=BASE + '/app/' + ('index.html' if which == 'top' else 'bottom.html'))
        time.sleep(2.2)
        for s in steps:
            kind, _, arg = s.partition(':')
            if kind == 'key':
                c.call('Runtime.evaluate', expression="CB.key(%s,false)" % json.dumps(arg))
                time.sleep(0.35)
            elif kind == 'wait':
                time.sleep(float(arg))
            elif kind == 'eval':
                r = c.call('Runtime.evaluate', expression=arg, awaitPromise=True, returnByValue=True)
                print('eval:', json.dumps(r.get('result', {}).get('value'))[:2000])
            elif kind in ('tap', 'long'):
                x, y = map(float, arg.split(','))
                c.call('Input.dispatchMouseEvent', type='mousePressed', x=x, y=y, button='left', clickCount=1)
                time.sleep(0.7 if kind == 'long' else 0.06)
                c.call('Input.dispatchMouseEvent', type='mouseReleased', x=x, y=y, button='left', clickCount=1)
                time.sleep(0.45)
            elif kind == 'drag':
                v = list(map(float, arg.split(',')))
                x1, y1, x2, y2 = v[:4]
                ms = v[4] if len(v) > 4 else 300
                c.call('Input.dispatchMouseEvent', type='mousePressed', x=x1, y=y1, button='left', clickCount=1)
                n = 12
                for i in range(1, n + 1):
                    c.call('Input.dispatchMouseEvent', type='mouseMoved', x=x1 + (x2 - x1) * i / n, y=y1 + (y2 - y1) * i / n, button='left', buttons=1)
                    time.sleep(ms / 1000 / n)
                c.call('Input.dispatchMouseEvent', type='mouseReleased', x=x2, y=y2, button='left', clickCount=1)
                time.sleep(0.8)
        time.sleep(0.6)
        shot = c.call('Page.captureScreenshot', format='png')
        with open(out, 'wb') as f:
            f.write(base64.b64decode(shot['data']))
        calls = c.call('Runtime.evaluate', expression='JSON.stringify(window.__calls.filter(c => c[0] !== "bottom" && c[0] !== "quick" && c[0] !== "hasBottomScreen").slice(-12))', returnByValue=True)
        for line in c.drain():
            print(line)
        print('calls:', calls.get('result', {}).get('value'))
        print(out)
    finally:
        proc.terminate()
        try:
            proc.wait(5)
        except Exception:
            proc.kill()


if __name__ == '__main__':
    main()
