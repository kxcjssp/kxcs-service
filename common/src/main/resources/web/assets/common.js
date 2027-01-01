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

  // ---------------- 中英文界面切换（静态界面文本精确匹配翻译，动态内容保持服务端原文） ----------------
  var LANG_KEY = 'plag_lang';
  var lang = localStorage.getItem(LANG_KEY) || 'zh';
  var EN = {
    "状态": "Status",
    "延迟管理": "Latency",
    "玩家操作": "Player Actions",
    "权限管理": "Permissions",
    "游戏配置": "Game Rules",
    "服务器配置": "Server Config",
    "服务端终端": "Server Console",
    "模组管理": "Mods",
    "性能监控": "Performance",
    "备份恢复": "Backups",
    "审计日志": "Audit Log",
    "本模组设置": "Settings",
    "刷新": "Refresh",
    "重载配置": "Reload Config",
    "更换令牌": "Change Token",
    "输入访问令牌": "Enter access token",
    "连接": "Connect",
    "KXC's service 控制台": "KXC's service Console",
    "令牌在服务器启动日志里打印，也可在 config/player-latency.json 的 webToken 查看。": "The token is printed in the server startup log and stored in webToken of config/player-latency.json.",
    "与游戏共用端口 · 正在读取状态…": "Shared port with the game · loading status…",
    "服务器状态": "Server Status",
    "快捷入口": "Quick Links",
    "在线与玩家配置": "Online Players & Configurations",
    "进入 →": "Open →",
    "当前没有在线玩家，也没有已保存的延迟配置。": "No players online and no saved latency profiles.",
    "自动备份": "Auto Backup",
    "世界备份": "World Backups",
    "zip 打包": "zip archive",
    "立即备份世界": "Back up world now",
    "刷新列表": "Refresh list",
    "查看差异": "View diff",
    "恢复": "Restore",
    "删除": "Delete",
    "关闭": "Close",
    "类型": "Type",
    "全部": "All",
    "模组配置": "Mod config",
    "搜索目标文件": "Search target file",
    "输入文件名关键字筛选": "Filter by file name",
    "时间": "Time",
    "目标文件": "Target file",
    "大小": "Size",
    "操作": "Actions",
    "文件名": "File name",
    "操作历史": "Action History",
    "执行结果": "Result",
    "清空历史": "Clear history",
    "撤销": "Undo",
    "已撤销": "Undone",
    "不可撤销": "Not reversible",
    "不支持撤销": "Unsupported",
    "快捷指令": "Quick actions",
    "添加": "Add",
    "按命令精确控制": "Per-command control",
    "权限等级模板": "Level Templates",
    "玩家权限分配": "Player Permissions",
    "最近权限操作记录": "Recent Permission Actions",
    "重载权限配置": "Reload permissions",
    "刷新命令列表": "Refresh commands",
    "导出模板": "Export templates",
    "导入模板": "Import templates",
    "复制玩家权限": "Copy player permissions",
    "批量套用等级模板": "Batch apply level template",
    "恢复默认模板": "Reset default templates",
    "可见命令允许": "Allow visible",
    "可见命令禁止": "Deny visible",
    "可见命令恢复默认": "Inherit visible",
    "保存此等级模板": "Save level template",
    "移除记录": "Remove record",
    "保存玩家设置": "Save player settings",
    "预设方案": "Presets",
    "可复用": "Reusable",
    "保存预设": "Save preset",
    "按时间 / 世界自动切换": "Time / World Schedule",
    "每秒评估": "Evaluated every second",
    "保存规则": "Save rule",
    "规则名称": "Rule name",
    "开始时间 (HH:mm)": "Start time (HH:mm)",
    "结束时间 (HH:mm)": "End time (HH:mm)",
    "优先级（-100 ~ 100）": "Priority (-100 ~ 100)",
    "星期（1=周一…7=周日，逗号分隔，空=每天）": "Days (1=Mon…7=Sun, comma separated, empty=daily)",
    "维度（留空=全部世界）": "Dimension (empty=all worlds)",
    "模式": "Mode",
    "名称": "Name",
    "延迟 (ms)": "Delay (ms)",
    "抖动 (ms)": "Jitter (ms)",
    "真实延迟": "Real latency",
    "仅显示 ping": "Display ping only",
    "真实 + 显示": "Real + display",
    "编辑": "Edit",
    "禁用": "Disable",
    "启用": "Enable",
    "取消": "Cancel",
    "保存": "Save",
    "会话与访问令牌": "Session & Access Token",
    "定时重启与自动世界备份": "Scheduled Restart & Auto World Backup",
    "实验性功能": "Experimental",
    "Web 控制台与终端": "Web Console & Terminal",
    "延迟功能": "Latency",
    "重新读取": "Reload",
    "保存设置": "Save settings",
    "启用延迟功能": "Enable latency",
    "启用 Web 控制台": "Enable web console",
    "启用网页服务端终端": "Enable web terminal",
    "允许非本机远程管理": "Allow remote management",
    "开启实验性功能": "Enable experimental features",
    "启用定时重启": "Enable scheduled restart",
    "启用自动世界备份": "Enable automatic world backup",
    "立即重启（倒计时 10 秒）": "Restart now (10s countdown)",
    "取消重启倒计时": "Cancel restart countdown",
    "重启时间点（HH:mm，多个用英文逗号分隔，最多 24 个）": "Restart times (HH:mm, comma separated, max 24)",
    "到点后广播倒计时（分钟，1 ~ 60）": "Countdown broadcast (minutes, 1-60)",
    "备份间隔（分钟，5 ~ 1440）": "Backup interval (minutes, 5-1440)",
    "保留最近备份数量（1 ~ 50）": "Backups to keep (1-50)",
    "会话空闲超时（分钟，0 表示不过期；默认 120）": "Session idle timeout (minutes, 0=never, default 120)",
    "玩家": "Player",
    "目标": "Target",
    "命令": "Command",
    "模组配置编辑": "Mod Config Editor",
    "检查更新": "Check updates",
    "上传并安装": "Upload & install",
    "保存配置": "Save config",
    "查看该配置的备份历史": "Show backup history",
    "变更需重启": "Restart required",
    "对比": "Diff",
    "恢复此备份": "Restore this backup"
  };
  var origText = new WeakMap();
  var origAttr = new WeakMap();
  var translateTimer = null;
  var SKIP = 'script,style,textarea,code,pre,.no-i18n,[id*="log"],[id*="Log"],[class*="log"],[class*="Log"],.diff-view,#configInfo';

  function translateNode(n) {
    var parent = n.parentElement;
    if (!parent || parent.closest(SKIP)) return;
    var t = n.nodeValue || '';
    var key = t.trim();
    if (!key) return;
    var st = origText.get(n);
    if (st && t !== st.applied && t !== st.orig) { origText.delete(n); st = null; }
    if (lang === 'en') {
      if (!st && EN[key]) {
        var applied = t.replace(key, EN[key]);
        origText.set(n, { orig: t, key: key, applied: applied });
        n.nodeValue = applied;
      } else if (st && t !== st.applied) {
        n.nodeValue = st.applied;
      }
    } else if (st) {
      if (t !== st.orig) n.nodeValue = st.orig;
      origText.delete(n);
    }
  }

  function translateAttr(e, name) {
    var v = e.getAttribute(name);
    if (!v) return;
    var key = v.trim();
    var store = origAttr.get(e);
    if (!store) { store = {}; origAttr.set(e, store); }
    if (lang === 'en') {
      if (store[name] === undefined) store[name] = v;
      if (EN[key] && v !== EN[key]) e.setAttribute(name, EN[key]);
    } else if (store[name] !== undefined && v !== store[name]) {
      e.setAttribute(name, store[name]);
    }
  }

  function applyLang() {
    document.documentElement.lang = lang === 'en' ? 'en' : 'zh-CN';
    if (!document.body) return;
    var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null);
    var nodes = [];
    while (walker.nextNode()) nodes.push(walker.currentNode);
    for (var i = 0; i < nodes.length; i++) translateNode(nodes[i]);
    document.querySelectorAll('[placeholder],[title]').forEach(function (e) {
      if (e.closest(SKIP)) return;
      if (e.hasAttribute('placeholder')) translateAttr(e, 'placeholder');
      if (e.hasAttribute('title')) translateAttr(e, 'title');
    });
    var lb = document.getElementById('langBtn');
    if (lb) lb.textContent = lang === 'en' ? '中文' : 'EN';
  }

  function initLang() {
    var actions = document.querySelector('.top-actions');
    if (actions && !document.getElementById('langBtn')) {
      var b = document.createElement('button');
      b.id = 'langBtn';
      b.type = 'button';
      b.title = '切换界面语言 / Switch language';
      b.addEventListener('click', function () {
        lang = lang === 'en' ? 'zh' : 'en';
        try { localStorage.setItem(LANG_KEY, lang); } catch (e) {}
        applyLang();
      });
      actions.insertBefore(b, actions.firstChild);
    }
    applyLang();
    if (document.body && window.MutationObserver) {
      new MutationObserver(function () {
        clearTimeout(translateTimer);
        translateTimer = setTimeout(applyLang, 40);
      }).observe(document.body, { childList: true, subtree: true, characterData: true });
    }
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
    buildField: buildField,
    lang: function () { return lang; }
  };
  initLang();
})();
