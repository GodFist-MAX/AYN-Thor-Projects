// What forms alone can't do: progress, dropping files and folders, pictures on top of the page. Written for old browsers too.
(function () {
  'use strict';
  function $(id) { return document.getElementById(id); }
  function each(list, f) { Array.prototype.forEach.call(list, f); }
  function make(tag, text, kind) {
    var e = document.createElement(tag);
    if (text) e.textContent = text;
    if (kind) e.className = kind;
    return e;
  }
  document.documentElement.className = 'js';

  // The QR code puts the code behind the "#". The browser sends that part nowhere, and it doesn't stay in the address.
  var given = /^#(\d{6})$/.exec(location.hash);
  if (given) history.replaceState(null, '', location.pathname + location.search);
  if ($('enter')) {
    if (given) {
      $('code').value = given[1];
      $('enter').submit();
    }
    return;
  }
  var key = document.body.getAttribute('data-t');
  if (!key) return;

  // --- How long the sharing goes on

  var left = $('left'), gone = false;
  function minutes(n) { return n === 1 ? 'a minute' : n + ' minutes'; }
  function ask() {
    var x = new XMLHttpRequest();
    x.open('GET', '/left');
    x.timeout = 15000;
    x.onload = function () {
      var s = x.status === 200 ? JSON.parse(x.responseText).left : -1;
      if (s < 0) return over();
      gone = false;
      left.textContent = 'Ends in ' + minutes(Math.max(1, Math.round(s / 60))) + ' without use';
      setTimeout(ask, 20000);
    };
    x.onerror = x.ontimeout = function () {
      if (gone) return over();
      gone = true;
      setTimeout(ask, 3000);
    };
    x.send();
  }
  function over() {
    left.textContent = 'The sharing has ended';
    left.style.display = 'inline';
  }
  setTimeout(ask, 20000);

  // --- Choosing

  var files = $('files'), rows = files ? files.querySelectorAll('tbody tr') : [], all = $('all');
  function boxes() { return files.querySelectorAll('tbody input[type=checkbox]'); }
  function count() {
    var n = 0, seen = 0;
    each(rows, function (r) {
      var b = r.querySelector('input');
      r.className = b.checked ? 'on' : '';
      if (b.checked) n++;
      if (!r.hidden) seen++;
    });
    $('count').textContent = n + ' chosen';
    $('chosen').className = n ? 'chosen some' : 'chosen';
    each(files.querySelectorAll('.needs'), function (b) {
      b.disabled = n === 0 || n > 1 && / one/.test(b.className);
    });
    all.checked = n > 0 && n >= seen;
    all.indeterminate = n > 0 && n < seen;
  }
  if (rows.length) {
    all.hidden = false;
    all.onchange = function () {
      each(rows, function (r) { r.querySelector('input').checked = all.checked && !r.hidden; });
      count();
    };
    var last = -1;
    each(boxes(), function (b, i) {
      b.onclick = function (e) {
        // With the shift key, everything from the last one to this one.
        if (e.shiftKey && last >= 0) {
          for (var k = Math.min(i, last); k <= Math.max(i, last); k++) if (!rows[k].hidden) boxes()[k].checked = b.checked;
        }
        last = i;
        count();
      };
    });
    count();
  }

  // --- Finding, while all files are on this page

  var find = $('find');
  if (find && rows.length && !document.querySelector('.pages') && !/[?&]find=./.test(location.search)) {
    find.form.onsubmit = function () { return false; };
    find.oninput = function () {
      var want = find.value.toLowerCase();
      each(rows, function (r) {
        r.hidden = r.querySelector('b').textContent.toLowerCase().indexOf(want) < 0;
        if (r.hidden) r.querySelector('input').checked = false;
      });
      count();
    };
  }

  // --- Pictures

  var pictures = Array.prototype.slice.call(document.querySelectorAll('a[data-image]')), at = 0, show = null;
  function open(i) {
    at = (i + pictures.length) % pictures.length;
    if (!show) {
      show = make('div');
      show.id = 'show';
      show.setAttribute('role', 'dialog');
      var bar = make('p');
      show.name = make('span');
      bar.appendChild(show.name);
      if (pictures.length > 1) {
        button(bar, 'Back', function () { open(at - 1); });
        button(bar, 'Next', function () { open(at + 1); });
      }
      show.save = make('a', 'Download', 'button');
      bar.appendChild(show.save);
      button(bar, 'Close', close).id = 'close';
      show.picture = make('img');
      show.appendChild(bar);
      show.appendChild(show.picture);
      document.body.appendChild(show);
      $('close').focus();
    }
    var a = pictures[at], name = a.querySelector('b').textContent;
    show.setAttribute('aria-label', name);
    show.name.textContent = name;
    show.picture.alt = name;
    show.picture.src = a.href;
    show.save.href = a.href.replace(/\?show$/, '');
  }
  function button(into, text, run) {
    var b = make('button', text);
    b.type = 'button';
    b.onclick = run;
    into.appendChild(b);
    return b;
  }
  function close() {
    document.body.removeChild(show);
    show = null;
    pictures[at].focus();
  }
  each(pictures, function (a, i) {
    a.onclick = function (e) {
      if (e.ctrlKey || e.metaKey || e.shiftKey) return;
      e.preventDefault();
      open(i);
    };
  });
  document.addEventListener('keydown', function (e) {
    if (!show) return;
    if (e.key === 'Escape') close();
    else if (e.key === 'ArrowRight') open(at + 1);
    else if (e.key === 'ArrowLeft') open(at - 1);
  });

  // --- Uploads

  var up = $('up');
  if (!up) return;
  var way = $('way'), waiting = [], running = [], failed = [], sent = 0, total = 0, done = 0, number = 0, list = null, painted = 0;
  var MOST = 3;

  function size(n) {
    var units = ['B', 'kB', 'MB', 'GB', 'TB'], u = 0;
    while (n >= 1000 && u < 4) { n /= 1000; u++; }
    return (u === 0 || n >= 100 ? Math.round(n) : n.toFixed(1)) + ' ' + units[u];
  }
  function add(file, folder) {
    // What a Mac puts into every folder.
    if (file.name === '.DS_Store') return;
    waiting.push({ file: file, path: folder + file.name, loaded: 0 });
    total += file.size;
    number++;
  }
  function next() {
    while (running.length < MOST && waiting.length) send(waiting.shift());
    paint(true);
    if (!running.length && !waiting.length && number) finish();
  }
  function send(item) {
    var x = new XMLHttpRequest(), path = item.path.split('/').map(encodeURIComponent).join('/');
    item.x = x;
    running.push(item);
    x.open('PUT', '/f' + files.getAttribute('data-path') + '/' + path + '?make');
    x.setRequestHeader('X-Token', key);
    if (item.file.lastModified) x.setRequestHeader('X-Modified', String(item.file.lastModified));
    x.upload.onprogress = function (e) {
      item.loaded = Math.min(e.loaded, item.file.size);
      paint(false);
    };
    x.onload = function () { end(item, x.status === 201 ? null : x.responseText.trim() || 'The device refused it.'); };
    x.onerror = function () { end(item, 'The connection broke.'); };
    x.onabort = function () { end(item, 'Stopped.'); };
    x.send(item.file);
  }
  function end(item, problem) {
    running.splice(running.indexOf(item), 1);
    item.loaded = 0;
    if (problem) {
      item.problem = problem;
      failed.push(item);
      total -= item.file.size;
    } else {
      sent += item.file.size;
      done++;
    }
    next();
  }
  function paint(now) {
    var time = Date.now();
    if (!now && time - painted < 150) return;
    painted = time;
    if (!number) return;
    if (!list) {
      way.hidden = false;
      way.textContent = '';
      list = { text: make('span'), bar: make('progress') };
      way.appendChild(list.text);
      way.appendChild(list.bar);
      button(way, 'Stop', function () {
        waiting.forEach(function (i) { i.problem = 'Stopped.'; failed.push(i); });
        waiting = [];
        running.slice().forEach(function (i) { i.x.abort(); });
      });
    }
    var bytes = sent;
    running.forEach(function (i) { bytes += i.loaded; });
    list.bar.max = total || 1;
    list.bar.value = bytes;
    list.text.textContent = 'Uploading ' + (running.length ? running[0].path : '') + ' – ' + done + ' of ' + number + ' files, ' + size(bytes) + ' of ' + size(total);
  }
  function finish() {
    var bad = failed;
    var text = done + (done === 1 ? ' file has' : ' files have') + ' arrived.';
    list = null;
    way.textContent = '';
    if (!bad.length) {
      try { sessionStorage.setItem('said', text); } catch (e) { /* Then it isn't said. */ }
      location.reload();
      return;
    }
    way.appendChild(make('p', text + ' ' + bad.length + (bad.length === 1 ? ' has' : ' have') + ' not:', 'bad'));
    var ul = make('ul');
    bad.slice(0, 20).forEach(function (i) { ul.appendChild(make('li', i.path + ': ' + i.problem)); });
    if (bad.length > 20) ul.appendChild(make('li', 'and ' + (bad.length - 20) + ' more'));
    way.appendChild(ul);
    waiting = []; failed = []; sent = total = done = number = 0;
    button(way, 'Try these again', function () {
      bad.forEach(function (i) { waiting.push(i); total += i.file.size; number++; });
      next();
    });
    way.appendChild(document.createTextNode(' '));
    button(way, 'Done', function () { location.reload(); });
  }
  try {
    var said = sessionStorage.getItem('said');
    if (said) {
      sessionStorage.removeItem('said');
      var note = make('p', said, 'note');
      note.setAttribute('role', 'status');
      document.querySelector('main').insertBefore(note, document.querySelector('main').firstChild);
    }
  } catch (e) { /* A browser that keeps nothing. */ }
  window.addEventListener('beforeunload', function (e) {
    if (!running.length) return;
    e.preventDefault();
    e.returnValue = '';
  });

  $('pick').onchange = function () {
    each(this.files, function (f) { add(f, ''); });
    this.value = '';
    next();
  };
  if (window.matchMedia && matchMedia('(hover: hover)').matches) $('drop').insertBefore(document.createTextNode('Or drop files and folders here. '), $('drop').firstChild);

  var near = 0, box = $('add');
  function carries(e) { return e.dataTransfer && Array.prototype.indexOf.call(e.dataTransfer.types || [], 'Files') >= 0; }
  document.addEventListener('dragenter', function (e) {
    if (!carries(e)) return;
    near++;
    box.className = 'near';
  });
  document.addEventListener('dragleave', function (e) {
    if (carries(e) && --near <= 0) box.className = '';
  });
  document.addEventListener('dragover', function (e) { if (carries(e)) e.preventDefault(); });
  document.addEventListener('drop', function (e) {
    if (!carries(e)) return;
    e.preventDefault();
    near = 0;
    box.className = '';
    var items = e.dataTransfer.items, entries = [], reading = 1;
    each(items || [], function (i) {
      var entry = i.webkitGetAsEntry && i.webkitGetAsEntry();
      if (entry) entries.push(entry);
    });
    function ready() { if (--reading === 0) next(); }
    function walk(entry, folder) {
      reading++;
      if (entry.isFile) {
        entry.file(function (f) { add(f, folder); ready(); }, ready);
        return;
      }
      var reader = entry.createReader();
      (function more() {
        // It hands over a hundred at a time.
        reader.readEntries(function (some) {
          if (!some.length) return ready();
          some.forEach(function (s) { walk(s, folder + entry.name + '/'); });
          more();
        }, ready);
      })();
    }
    if (entries.length) entries.forEach(function (x) { walk(x, ''); });
    else each(e.dataTransfer.files, function (f) { add(f, ''); });
    ready();
  });
})();
