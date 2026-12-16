(function () {
  'use strict';

  var ADB_PORT = 5555, HTTP_PORT = 8080;
  var DEFAULT_TOKEN = '4119961e';              // must match TOKEN in TVHttpService.java
  var IME_ID = 'com.local.tvserver/com.local.tvserver.TVIme';

  var $ = function (id) { return document.getElementById(id); };
  function ip()    { return localStorage.getItem('tv_ip') || ''; }
  function token() { return localStorage.getItem('tv_token') || DEFAULT_TOKEN; }

  function haptic(ms) {
    try { if (navigator.vibrate) navigator.vibrate(ms || 12); } catch (e) {}
  }

  function say(t, ok, ms) {
    var el = $('status');
    el.textContent = t;
    el.classList.toggle('err', ok === false);
    clearTimeout(say._t);
    say._t = setTimeout(function () {
      el.textContent = '';
      el.classList.remove('err');
    }, ms || 2500);
  }
  function needIp() { if (!ip()) { say('set TV IP first', false); return true; } return false; }

  // ---------- ADB (keys, power, link, keyboard setup) ----------
  function key(code) {
    if (needIp()) return;
    haptic(12);
    TvAdb.sendKey(ip(), ADB_PORT, code,
      function () { say('ok', true, 600); },
      function (e) { say('fail: ' + e, false, 5000); });
  }
  function adbShell(cmd, okMsg) {
    if (needIp()) return;
    haptic(15);
    TvAdb.shell(ip(), ADB_PORT, cmd,
      function () { say(okMsg, true); },
      function (e) { say('fail: ' + e, false, 5000); });
  }

  // ---------- HTTP to the TV server (typing, files) ----------
  function req(method, path, body, opts) {
    opts = opts || {};
    return new Promise(function (resolve, reject) {
      var x = new XMLHttpRequest();
      x.open(method, 'http://' + ip() + ':' + HTTP_PORT + path +
             (path.indexOf('?') < 0 ? '?' : '&') + 'token=' + encodeURIComponent(token()));
      x.timeout = opts.timeout != null ? opts.timeout : 8000;
      if (opts.onProgress) x.upload.onprogress = opts.onProgress;
      x.onload    = function () { resolve({ status: x.status, text: x.responseText }); };
      x.onerror   = function () { reject('cannot reach TV server (is the TVServer app running?)'); };
      x.ontimeout = function () { reject('timeout'); };
      x.send(body == null ? null : body);
    });
  }
  function explain(r) {
    switch (r.status) {
      case 200: return null;
      case 403: return 'wrong token';
      case 412: return 'keyboard not enabled - tap "Enable TV Keyboard"';
      case 409: return 'click a text box on the TV first';
      case 501: return 'no app on TV can open this';
      case 507: return 'TV storage full';
      default:  return 'error ' + r.status + ' ' + r.text;
    }
  }

  // ---------- tabs ----------
  function wireTabs() {
    document.querySelectorAll('.tab').forEach(function (t) {
      t.addEventListener('click', function () {
        haptic(8);
        document.querySelectorAll('.tab').forEach(function (x) {
          x.classList.remove('on');
          x.setAttribute('aria-selected', 'false');
        });
        document.querySelectorAll('.pane').forEach(function (x) { x.classList.remove('on'); });
        t.classList.add('on');
        t.setAttribute('aria-selected', 'true');
        $(t.getAttribute('data-pane')).classList.add('on');
      });
    });
  }

  // ---------- keyboard ----------
  var q = Promise.resolve();
  function enqueue(fn) { q = q.then(fn).catch(function () {}); }
  function kbCall(method, path, body) {
    enqueue(function () {
      return req(method, path, body).then(function (r) {
        var m = explain(r); if (m) say(m, false, 4000);
      }, function (e) { say(e, false, 4000); });
    });
  }
  function wireKeyboard() {
    var ta = $('kb'), prev = '';
    ta.addEventListener('input', function () {
      if (needIp()) return;
      var now = ta.value, l = 0, max = Math.min(prev.length, now.length);
      while (l < max && prev.charAt(l) === now.charAt(l)) l++;
      for (var i = prev.length - l; i > 0; i--) kbCall('GET', '/ime?action=backspace');
      var add = now.slice(l);
      if (add) kbCall('POST', '/text', add);
      prev = now;
    });
    $('kbBack').addEventListener('click',  function () { kbCall('GET', '/ime?action=backspace'); if (ta.value) { ta.value = ta.value.slice(0, -1); prev = ta.value; } });
    $('kbEnter').addEventListener('click', function () { kbCall('GET', '/ime?action=enter'); });
    $('kbClear').addEventListener('click', function () { kbCall('GET', '/ime?action=clear'); ta.value = ''; prev = ''; });
    $('kbEnable').addEventListener('click', function () {
      adbShell('ime enable ' + IME_ID + '; ime set ' + IME_ID, 'keyboard enabled');
    });
    $('kbReset').addEventListener('click', function () { adbShell('ime reset', 'normal keyboard restored'); });
  }

  // ---------- link ----------
  function wireLink() {
    $('openUrl').addEventListener('click', function () {
      var u = $('url').value.trim();
      if (!u) { say('enter a link', false); return; }
      if (!/^[a-z][a-z0-9+.-]*:/i.test(u)) u = 'https://' + u;
      if (needIp()) return;
      TvAdb.openUrl(ip(), ADB_PORT, u,
        function () { say('sent to TV', true); },
        function (e) { say('fail: ' + e, false, 5000); });
    });
    $('paste').addEventListener('click', function () {
      if (navigator.clipboard && navigator.clipboard.readText) {
        navigator.clipboard.readText().then(function (t) { $('url').value = t; },
          function () { say('paste not allowed - long-press the box', false); });
      } else { say('long-press the box to paste', false); }
    });
  }

  // ---------- files ----------
  function addRow(name) {
    var d = document.createElement('div');
    d.className = 'item';
    d.innerHTML = '<div class="nm"></div><div class="bar"><i></i></div>';
    d.querySelector('.nm').textContent = name + ' - waiting';
    $('list').insertBefore(d, $('list').firstChild);
    return d;
  }
  function upload(file, row, open) {
    var nm = row.querySelector('.nm'), bar = row.querySelector('i');
    nm.textContent = file.name + ' - sending';
    return req('POST', '/upload?name=' + encodeURIComponent(file.name) + '&open=' + (open ? 1 : 0), file, {
      timeout: 0,
      onProgress: function (e) {
        if (e.lengthComputable) {
          var p = Math.round(e.loaded * 100 / e.total);
          bar.style.width = p + '%'; nm.textContent = file.name + ' - ' + p + '%';
        }
      }
    }).then(function (r) {
      var m = explain(r);
      if (m) { row.classList.add('fail'); nm.textContent = file.name + ' - ' + m; }
      else   { row.classList.add('done'); bar.style.width = '100%'; nm.textContent = file.name + ' - sent'; }
    }, function (e) { row.classList.add('fail'); nm.textContent = file.name + ' - ' + e; });
  }
  function wireFiles() {
    $('pick').addEventListener('change', function () {
      if (needIp()) return;
      var files = [].slice.call(this.files), open = $('openAfter').checked, chain = Promise.resolve();
      files.forEach(function (f, i) {
        var row = addRow(f.name);
        chain = chain.then(function () { return upload(f, row, open && i === files.length - 1); });
      });
      this.value = '';
    });
  }

  // ---------- init ----------
  document.addEventListener('deviceready', function () {
    $('ip').value = ip();
    $('token').value = token();
    $('save').addEventListener('click', function () {
      var v = $('ip').value.trim();
      if (!/^\d{1,3}(\.\d{1,3}){3}$/.test(v)) { say('bad ip', false); return; }
      localStorage.setItem('tv_ip', v);
      localStorage.setItem('tv_token', $('token').value.trim() || DEFAULT_TOKEN);
      say('saved', true);
    });
    $('test').addEventListener('click', function () {
      if (needIp()) return;
      say('testing... (accept prompt on TV if shown)', true, 20000);
      TvAdb.shell(ip(), ADB_PORT, 'echo hi', function () {
        req('GET', '/ping', null, { timeout: 4000 }).then(
          function (r) { say(r.text === 'TVSERVER' ? 'ADB ok + TV server ok' : 'ADB ok, server odd reply', true, 4000); },
          function ()  { say('ADB ok, TV server NOT reachable (files/keyboard off)', false, 6000); });
      }, function (e) { say('ADB fail: ' + e, false, 6000); });
    });
    document.querySelectorAll('[data-key]').forEach(function (b) {
      b.addEventListener('click', function () { key(parseInt(b.getAttribute('data-key'), 10)); });
    });
    wireTabs(); wireKeyboard(); wireLink(); wireFiles();
  }, false);
})();