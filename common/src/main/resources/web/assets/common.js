(function () {
  'use strict';
  var TOKEN_KEY = 'plag_token';
  var token = localStorage.getItem(TOKEN_KEY) || '';
  var state = null;
  var toastTimer = null;
  var stopFn = null;
  var currentInit = null;
  var bound = false;

  function $(s) { return document.querySelector(s); }

  function el(tag, cls, text) {
    var e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text !== undefined && text !== null) e.textContent = text;
    return e;
  }

  function toast(msg) {
    var t = $('#toast');
    if (!t) return;
    t.textContent = msg;
    t.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { t.hidden = true; }, 2200);
  }

  function getToken() { return token; }

  function setToken(v) {
    token = v || '';
    if (token) localStorage.setItem(TOKEN_KEY, token);
    else localStorage.removeItem(TOKEN_KEY);
  }

  function setState(s) { state = s; updateHeader(); }

  function numberOrZero(v) {
    var n = Number(v);
    return isFinite(n) ? Math.round(n) : 0;
  }

  function buildField(label, value, placeholder, min, max) {
    var wrap = el('label', 'field');
    wrap.appendChild(el('span', 'label', label));
    var input = document.createElement('input');
    input.type = 'number';
    input.min = String(min);
    input.step = '1';
    if (max !== undefined && max !== null) input.max = String(max);
    if (value !== undefined && value !== null) input.value = String(value);
    if (placeholder !== undefined && placeholder !== null) input.placeholder = String(placeholder);
    wrap.appendChild(input);
    return wrap;
  }

  function updateHeader() {
    var info = $('#serverInfo');
    if (!info || !state) return;
    var port = state.port > 0 ? state.port : '未开放';
    info.textContent = 'MC ' + state.serverVersion + ' · 端口 ' + port + ' · 模组 ' + state.version;
  }

  function showAuth(msg) {
    if (bound && stopFn) {
      try { stopFn(); } catch (e) {}
    }
    var auth = $('#authPanel');
    var app = $('#app');
    if (auth) auth.hidden = false;
    if (app) app.hidden = true;
    ['#refreshBtn', '#reloadBtn', '#logoutBtn'].forEach(function (sel) {
      var e = $(sel);
      if (e) e.hidden = true;
    });
    var am = $('#authMsg');
    if (am) am.textContent = msg || '';
    var ti = $('#tokenInput');
    if (ti) ti.value = token;
  }

  function showApp() {
    var auth = $('#authPanel');
    var app = $('#app');
    if (auth) auth.hidden = true;
    if (app) app.hidden = false;
    ['#refreshBtn', '#reloadBtn', '#logoutBtn'].forEach(function (sel) {
      var e = $(sel);
      if (e) e.hidden = false;
    });
  }

  async function api(path, opts) {
    opts = opts || {};
    var headers = {};
    if (token) headers['X-Token'] = token;
    if (opts.body) headers['Content-Type'] = 'application/json';
    var res = await fetch(path, { method: opts.method || 'GET', headers: headers, body: opts.body, cache: 'no-store' });
    var data = null;
    try { data = await res.json(); } catch (e) { data = null; }
    if (res.status === 401) {
      showAuth((data && data.error) || '令牌无效或未填写');
      throw new Error('unauthorized');
    }
    if (!res.ok || (data && data.ok === false)) {
      throw new Error((data && data.error) || ('HTTP ' + res.status));
    }
    return data;
  }

  async function refresh(notify) {
    setState(await api('/api/state'));
    showApp();
    if (currentInit) await currentInit(state);
    if (notify) toast('已刷新');
  }

  async function run(init) {
    if (!token) { showAuth(''); return; }
    try {
      currentInit = init;
      await refresh(false);
    } catch (e) {
      if (e.message !== 'unauthorized') showAuth('连接失败: ' + e.message);
    }
  }

  function bindHandlers() {
    if (bound) return;
    bound = true;
    var connect = $('#connectBtn');
    if (connect) connect.addEventListener('click', function () {
      setToken(($('#tokenInput') && $('#tokenInput').value || '').trim());
      run(currentInit);
    });
    var ti = $('#tokenInput');
    if (ti) ti.addEventListener('keydown', function (e) {
      if (e.key === 'Enter') {
        e.preventDefault();
        var c = $('#connectBtn');
        if (c) c.click();
      }
    });
    var logout = $('#logoutBtn');
    if (logout) logout.addEventListener('click', function () {
      if (stopFn) try { stopFn(); } catch (e) {}
      setToken('');
      location.href = '/';
    });
    var refreshBtn = $('#refreshBtn');
    if (refreshBtn) refreshBtn.addEventListener('click', async function () {
      try { await refresh(true); } catch (e) { if (e.message !== 'unauthorized') toast('刷新失败: ' + e.message); }
    });
    var reloadBtn = $('#reloadBtn');
    if (reloadBtn) reloadBtn.addEventListener('click', async function () {
      try {
        await api('/api/reload', { method: 'POST' });
        await refresh(false);
        toast('配置已重载');
      } catch (e) {
        if (e.message !== 'unauthorized') toast('重载失败: ' + e.message);
      }
    });
  }

  async function download(path, filename) {
    var headers = {};
    if (token) headers['X-Token'] = token;
    var res = await fetch(path, { headers: headers, cache: 'no-store' });
    if (res.status === 401) {
      showAuth('令牌无效或会话已过期');
      throw new Error('unauthorized');
    }
    if (!res.ok) {
      var msg = 'HTTP ' + res.status;
      try { var d = await res.json(); if (d && d.error) msg = d.error; } catch (e) {}
      throw new Error(msg);
    }
    var blob = await res.blob();
    var url = URL.createObjectURL(blob);
    var a = document.createElement('a');
    a.href = url;
    a.download = filename || 'download.txt';
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    setTimeout(function () { URL.revokeObjectURL(url); }, 1000);
  }

  function boot(init) {
    currentInit = init;
    bindHandlers();
    run(init);
  }

  window.KXC = {
    $: $,
    el: el,
    toast: toast,
    api: api,
    boot: boot,
    refresh: refresh,
    download: download,
    setStop: function (fn) { stopFn = fn; },
    getToken: getToken,
    setToken: setToken,
    setState: setState,
    getState: function () { return state; },
    numberOrZero: numberOrZero,
    buildField: buildField
  };
})();
