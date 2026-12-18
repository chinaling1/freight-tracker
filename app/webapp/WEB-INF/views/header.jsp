<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" session="true" %>
<%
  String ctx = request.getContextPath();

  String appTitle = (String) application.getAttribute("ftTitle");
  if (appTitle == null) appTitle = "FreightTracker";

  Object onlineObj = application.getAttribute("ftOnlineCount");
  int online = (onlineObj instanceof Number) ? ((Number) onlineObj).intValue() : 0;

  Object verObj = application.getAttribute("ftVersion");
  String version = (verObj == null || String.valueOf(verObj).isEmpty()) ? "v1.0.0" : String.valueOf(verObj);

  String uri = request.getRequestURI() == null ? "" : request.getRequestURI();
  String path = uri.startsWith(ctx) ? uri.substring(ctx.length()) : uri;
  if (path.isEmpty()) path = "/";

  String pageTitle;
  String pageKey;
  if (path.startsWith("/flow")) { pageTitle = "任务看板"; pageKey = "flow"; }
  else if (path.startsWith("/customers")) { pageTitle = "客户档案"; pageKey = "customers"; }
  else if (path.startsWith("/contacts")) { pageTitle = "联系人"; pageKey = "contacts"; }
  else if (path.startsWith("/admin")) { pageTitle = "自定义配置"; pageKey = "config"; }
  else { pageTitle = "概览"; pageKey = "home"; }
%>
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title><%= appTitle %></title>
<script>
/* 尽早应用主题，避免深色模式下闪白 */
(function () {
  try {
    var t = localStorage.getItem('ft-theme');
    if (t === 'dark') { document.documentElement.setAttribute('data-theme', 'dark'); }
  } catch (e) {}
})();
</script>
<style>
/* ===================== 设计系统 ===================== */
:root {
  --bg:#f4f6f9; --bg2:#eef2f7; --bg3:#e2e8f0; --card:#ffffff;
  --ink:#1e293b; --muted:#64748b; --rule:#e2e8f0;
  --accent:#1e3a5f; --accent-soft:#2d5a8c; --accent-fg:#1e3a5f; --accent2:#d97706;
  --success:#059669; --success-fg:#0f7b3f;
  --danger:#dc2626; --danger-fg:#b42318;
  --info:#3b82f6; --info-fg:#1a56db;
  --warning:#f59e0b; --warning-fg:#b45309;
  --link:#1a56db;
  --sb:#1e3a5f; --sb-hover:#2b5580; --sb-active:#35618f;
  --sb-ink:#ffffff; --sb-muted:rgba(255,255,255,.72); --sb-faint:rgba(255,255,255,.42);
  --info-bg:#e8f3ff; --info-rule:#b6d4fe; --info-ink:#10457e;
  --err-bg:#fdecea; --err-rule:#f5c2c0;
  --t-regular-bg:#dbeafe; --t-regular-fg:#1e40af;
  --t-danger-bg:#fee2e2;  --t-danger-fg:#991b1b;
  --t-domestic-bg:#d1fae5;--t-domestic-fg:#065f46;
  --t-intl-bg:#dbeafe;    --t-intl-fg:#1e3a5f;
  --t-warning-bg:#ffedd5; --t-warning-fg:#b45309;
  --t-note-bg:#fef9c3;    --t-note-fg:#854d0e;
  --font:'PingFang SC','Microsoft YaHei','Hiragino Sans GB',system-ui,-apple-system,sans-serif;
  --mono:'Consolas','Courier New',ui-monospace,monospace;
  --shadow:0 1px 3px rgba(15,23,42,.08), 0 1px 2px rgba(15,23,42,.04);
  --shadow-md:0 4px 10px -2px rgba(15,23,42,.12), 0 2px 4px -2px rgba(15,23,42,.06);
}

/* ===================== 深色模式 ===================== */
html[data-theme="dark"] {
  --bg:#0f141c; --bg2:#151b26; --bg3:#1f2937; --card:#1a2230;
  --ink:#e6eaf2; --muted:#9aa7bb; --rule:#26303f;
  --accent:#2f5f96; --accent-soft:#3b6fa0; --accent-fg:#93bde9; --accent2:#f0a92c;
  --success:#0f766e; --success-fg:#4ade80;
  --danger:#b3302f; --danger-fg:#ff8b84;
  --info:#2563eb; --info-fg:#7db4f7;
  --warning:#b45309; --warning-fg:#fbbf24;
  --link:#6aa8f0;
  --sb:#16263b; --sb-hover:#22364f; --sb-active:#2c4763;
  --sb-ink:#ffffff; --sb-muted:rgba(255,255,255,.72); --sb-faint:rgba(255,255,255,.45);
  --info-bg:#122738; --info-rule:#1f4a6e; --info-ink:#a8cdf0;
  --err-bg:#2a1618; --err-rule:#5d2427;
  --t-regular-bg:rgba(59,130,246,.18); --t-regular-fg:#93c5fd;
  --t-danger-bg:rgba(239,68,68,.18);   --t-danger-fg:#fca5a5;
  --t-domestic-bg:rgba(16,185,129,.18);--t-domestic-fg:#6ee7b7;
  --t-intl-bg:rgba(96,165,250,.16);    --t-intl-fg:#a8c9ef;
  --t-warning-bg:rgba(245,158,11,.20); --t-warning-fg:#fbbf24;
  --t-note-bg:rgba(234,179,8,.18);     --t-note-fg:#fde047;
  --shadow:0 1px 3px rgba(0,0,0,.4);
  --shadow-md:0 6px 16px -6px rgba(0,0,0,.55);
}

/* ===================== 基础 ===================== */
*, *::before, *::after { box-sizing: border-box; }
html { font-size: 15px; color-scheme: light; }
html[data-theme="dark"] { color-scheme: dark; }
body {
  margin: 0; height: 100vh; overflow: hidden;
  font: 15px/1.65 var(--font);
  background: var(--bg2); color: var(--ink);
  -webkit-font-smoothing: antialiased;
}
a { color: var(--link); text-decoration: none; }
a:hover { text-decoration: underline; }
p { margin: 0 0 10px; }
h1 { font-size: 21px; line-height: 1.4; font-weight: 600; margin: 0 0 14px; color: var(--ink); }
h2 { font-size: 15px; font-weight: 600; margin: 0 0 10px; color: var(--ink); }
code {
  font-family: var(--mono); font-size: .86em; padding: 1px 5px; border-radius: 4px;
  background: var(--bg3); color: var(--ink);
}
summary { color: var(--muted) !important; cursor: pointer; }
hr { border: 0; border-top: 1px solid var(--rule); margin: 14px 0; }

/* ===================== 布局 ===================== */
.app { display: flex; height: 100vh; overflow: hidden; }
.main { flex: 1; min-width: 0; display: flex; flex-direction: column; overflow: hidden; }
.topbar {
  display: flex; align-items: center; gap: 12px;
  padding: 12px 24px; background: var(--card);
  border-bottom: 1px solid var(--rule); box-shadow: var(--shadow);
  flex-shrink: 0;
}
.page-title { flex: 1; font-size: 16px; font-weight: 600; margin: 0; color: var(--accent-fg); }
.topbar-actions { display: flex; align-items: center; gap: 10px; }
.online-pill {
  font-size: 12px; color: var(--muted); background: var(--bg2);
  border: 1px solid var(--rule); border-radius: 999px; padding: 3px 11px; white-space: nowrap;
}
.online-pill b { color: var(--ink); font-weight: 600; }
.theme-toggle {
  width: 34px; height: 32px; padding: 0; border-radius: 8px; cursor: pointer;
  border: 1px solid var(--rule); background: var(--bg2); color: var(--ink);
  font-size: 15px; line-height: 1; display: inline-flex; align-items: center; justify-content: center;
  transition: border-color .15s, color .15s, background .15s;
}
.theme-toggle:hover { border-color: var(--accent-fg); color: var(--accent-fg); background: var(--card); }
.view-container { flex: 1; overflow-y: auto; padding: 22px 24px 8px; }

/* ===================== 侧边栏 ===================== */
.sidebar {
  width: 224px; flex: 0 0 224px; background: var(--sb); color: var(--sb-ink);
  display: flex; flex-direction: column; transition: width .2s; z-index: 20;
}
.sidebar-logo {
  display: flex; align-items: center; gap: 10px; padding: 18px 16px;
  border-bottom: 1px solid rgba(255,255,255,.12); flex-shrink: 0;
}
.logo-icon {
  width: 36px; height: 36px; border-radius: 9px; flex: 0 0 36px;
  background: var(--accent2); color: #fff; font-size: 18px; font-weight: 700;
  display: flex; align-items: center; justify-content: center;
}
.logo-text { font-size: 15px; font-weight: 600; color: var(--sb-ink); white-space: nowrap; }
.sidebar-nav { flex: 1; overflow-y: auto; padding: 8px 0; }
.sidebar-nav a.nav-item {
  display: flex; align-items: center; gap: 10px;
  padding: 9px 16px; font-size: 13.5px; text-decoration: none;
  color: var(--sb-muted); border-left: 3px solid transparent;
  transition: background .15s, color .15s;
}
.sidebar-nav a.nav-item:hover { background: var(--sb-hover); color: var(--sb-ink); text-decoration: none; }
.sidebar-nav a.nav-item.active {
  background: var(--sb-active); color: var(--sb-ink);
  border-left-color: var(--accent2); font-weight: 600;
}
.nav-icon {
  width: 18px; height: 18px; flex: 0 0 18px;
  color: inherit; opacity: .95;
}
.nav-label { flex: 1; white-space: nowrap; }
.sidebar-footer {
  flex-shrink: 0; padding: 12px 16px 14px;
  border-top: 1px solid rgba(255,255,255,.12);
  font-size: 11.5px; color: var(--sb-faint);
}
.sidebar-footer .sf-row { display: flex; justify-content: space-between; gap: 8px; color: var(--sb-muted); }
.sidebar-footer .sf-row b { color: var(--sb-ink); font-weight: 600; }
.sidebar-footer a.logout {
  display: inline-block; margin-top: 10px; padding: 5px 10px; border-radius: 6px;
  font-size: 12px; color: #ffc2c2; text-decoration: none;
  border: 1px solid rgba(255,255,255,.18);
}
.sidebar-footer a.logout:hover { background: rgba(255,255,255,.12); color: #fff; text-decoration: none; }

/* ===================== 通用组件（其他页面复用） ===================== */
.card {
  background: var(--card); border: 1px solid var(--rule); border-radius: 10px;
  padding: 16px 18px; margin-bottom: 16px; box-shadow: var(--shadow);
}
.grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 12px; }
.kv { font-size: 12.5px; color: var(--muted); line-height: 1.6; }
.tag {
  display: inline-block; padding: 2px 9px; border-radius: 999px;
  background: var(--bg3); color: var(--ink); font-size: 12px; white-space: nowrap;
}
.btn, button {
  background: var(--accent); color: #fff; border: 0; border-radius: 6px;
  padding: 7px 15px; font: inherit; font-size: 13.5px; font-weight: 500;
  cursor: pointer; text-decoration: none;
  display: inline-flex; align-items: center; gap: 6px;
  transition: background .15s, opacity .15s, border-color .15s;
}
.btn:hover, button:hover { background: var(--accent-soft); color: #fff; text-decoration: none; }
.btn.ghost { background: transparent; color: var(--accent-fg); border: 1px solid var(--rule); }
.btn.ghost:hover { background: var(--bg2); border-color: var(--accent-fg); color: var(--accent-fg); }
.btn.danger { background: var(--danger); color: #fff; border-color: transparent; }
.btn.danger:hover { background: var(--danger); opacity: .88; color: #fff; }
.flash { padding: 10px 14px; border-radius: 8px; margin-bottom: 14px; font-size: 13.5px; }
.flash.info { background: var(--info-bg); border: 1px solid var(--info-rule); color: var(--info-ink); }
.flash.error { background: var(--err-bg); border: 1px solid var(--err-rule); color: var(--danger-fg); }
.pager { margin-top: 10px; font-size: 13px; display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.pager a { margin-right: 4px; }
table { width: 100%; border-collapse: collapse; }
th, td { border-bottom: 1px solid var(--rule); padding: 9px 10px; text-align: left; vertical-align: top; }
th { background: var(--bg2); font-weight: 600; white-space: nowrap; color: var(--ink); }
tr:hover > td { background: var(--bg2); }
input:not([type="hidden"]):not([type="checkbox"]):not([type="radio"]),
select, textarea {
  width: 100%; padding: 7px 10px; border: 1px solid var(--rule); border-radius: 6px;
  font: inherit; font-size: 13.5px; background: var(--card); color: var(--ink);
}
input:not([type="hidden"]):focus, select:focus, textarea:focus {
  outline: none; border-color: var(--accent-fg);
  box-shadow: 0 0 0 3px rgba(59,130,246,.16);
}
input[type="checkbox"], input[type="radio"] { accent-color: var(--accent-soft); }
textarea { resize: vertical; }
label { color: var(--ink); }
.mono { font-family: var(--mono); }

/* 深色模式下修正既有页面里写死的浅底内联色（仅文字色，不动带背景的标签） */
html[data-theme="dark"] [style*="#b42318"]:not([style*="background"]) { color: var(--danger-fg) !important; }
html[data-theme="dark"] [style*="#667085"]:not([style*="background"]) { color: var(--muted) !important; }

/* ===================== 标签页 / 统计卡 ===================== */
.stat-grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 12px; margin-bottom: 16px; }
.stat-card {
  background: var(--card); border: 1px solid var(--rule); border-radius: 10px;
  padding: 14px 16px; box-shadow: var(--shadow); border-top: 3px solid var(--rule);
}
.stat-label { font-size: 12.5px; color: var(--muted); }
.stat-num { font-size: 30px; font-weight: 700; line-height: 1.25; color: var(--ink); }
.stat-hint { font-size: 11px; color: var(--muted); font-family: var(--mono); opacity: .8; }
.stat-card.st-draft { border-top-color: var(--muted); }
.stat-card.st-running { border-top-color: var(--info); }
.stat-card.st-completed { border-top-color: var(--success); }
.stat-card.st-overdue { border-top-color: var(--danger); }

.biz-tabs { display: flex; gap: 8px; flex-wrap: wrap; margin-bottom: 14px; }
.biz-tab {
  display: inline-flex; align-items: center; gap: 6px;
  padding: 5px 14px; border-radius: 999px; font-size: 13px;
  border: 1px solid var(--rule); background: var(--card); color: var(--muted);
  text-decoration: none; cursor: pointer; transition: all .15s;
}
.biz-tab:hover { border-color: var(--accent-fg); color: var(--accent-fg); text-decoration: none; }
.biz-tab.active { background: var(--accent); border-color: var(--accent); color: #fff; font-weight: 600; }
.biz-tab .dot { width: 7px; height: 7px; border-radius: 50%; background: currentColor; display: inline-block; }
.biz-tab.active .dot { background: #fff; }

/* ===================== 看板 ===================== */
.kanban-board { display: grid; grid-template-columns: repeat(4, 1fr); gap: 12px; align-items: start; }
.kanban-col {
  background: var(--bg2); border: 1px solid var(--rule); border-radius: 10px;
  padding: 10px; min-height: 220px;
}
.kanban-col-header {
  display: flex; align-items: center; justify-content: space-between; gap: 8px;
  font-size: 13px; font-weight: 600; color: var(--ink);
  padding-bottom: 8px; margin-bottom: 8px; border-bottom: 2px solid var(--rule);
}
.kanban-col-header .badge {
  font-size: 11px; font-weight: 600; padding: 1px 8px; border-radius: 999px;
  background: var(--bg3); color: var(--ink); min-width: 22px; text-align: center;
}
.kanban-col[data-col="draft"] .kanban-col-header { border-bottom-color: var(--muted); }
.kanban-col[data-col="running"] .kanban-col-header { border-bottom-color: var(--info); }
.kanban-col[data-col="completed"] .kanban-col-header { border-bottom-color: var(--success); }
.kanban-col[data-col="overdue"] .kanban-col-header { border-bottom-color: var(--danger); }
.col-items { min-height: 40px; }

.task-card {
  background: var(--card); border: 1px solid var(--rule);
  border-left: 3px solid var(--rule); border-radius: 8px;
  padding: 10px 11px; margin-bottom: 8px; box-shadow: var(--shadow);
  transition: transform .1s, box-shadow .1s;
}
.task-card:hover { transform: translateY(-1px); box-shadow: var(--shadow-md); }
.task-card[data-biz="普通柜"] { border-left-color: var(--info); }
.task-card[data-biz="危险品柜"] { border-left-color: var(--danger); }
.task-card[data-biz="国内海运"] { border-left-color: var(--success); }
.task-card[data-biz="国外海运"] { border-left-color: var(--accent); }
.tc-customer { font-size: 13.5px; font-weight: 600; color: var(--ink); margin-bottom: 2px; word-break: break-all; }
.tc-container { font-size: 12px; color: var(--muted); font-family: var(--mono); margin-bottom: 6px; }
.tc-meta {
  display: flex; align-items: center; justify-content: space-between; gap: 8px;
  font-size: 11.5px; color: var(--muted);
}
.tc-deadline { white-space: nowrap; }
.tc-deadline.urgent { color: var(--danger-fg); font-weight: 600; }
.tc-progress { display: inline-flex; align-items: center; gap: 5px; white-space: nowrap; }
.tc-progress-bar {
  width: 42px; height: 4px; border-radius: 2px; overflow: hidden; background: var(--bg3);
  display: inline-block; vertical-align: middle;
}
.tc-progress-fill { display: block; height: 100%; background: var(--accent-soft); border-radius: 2px; }
.tc-type-tag {
  display: inline-block; margin-top: 7px; padding: 1px 7px; border-radius: 4px;
  font-size: 11px; font-weight: 500;
}
.tc-type-tag[data-type="regular"] { background: var(--t-regular-bg); color: var(--t-regular-fg); }
.tc-type-tag[data-type="danger"] { background: var(--t-danger-bg); color: var(--t-danger-fg); }
.tc-type-tag[data-type="domestic"] { background: var(--t-domestic-bg); color: var(--t-domestic-fg); }
.tc-type-tag[data-type="international"] { background: var(--t-intl-bg); color: var(--t-intl-fg); }
.empty-state { text-align: center; padding: 18px 10px; color: var(--muted); font-size: 12.5px; }

/* ===================== 区块 / 提醒 / 模板 ===================== */
.section { margin-bottom: 22px; scroll-margin-top: 14px; }
.section-head { display: flex; align-items: baseline; justify-content: space-between; gap: 10px; margin-bottom: 10px; }
.section-head h2 { margin: 0; font-size: 15.5px; }

.reminder-list { display: flex; flex-direction: column; gap: 8px; }
.reminder-item {
  display: flex; align-items: center; gap: 12px; flex-wrap: wrap;
  background: var(--card); border: 1px solid var(--rule);
  border-left: 4px solid var(--rule); border-radius: 8px;
  padding: 10px 14px; box-shadow: var(--shadow);
}
.reminder-item.rm-overdue { border-left-color: var(--danger); }
.reminder-item.rm-critical { border-left-color: var(--warning); }
.reminder-item.rm-today { border-left-color: #eab308; }
.reminder-item.rm-info { border-left-color: var(--info); }
.rm-main { flex: 1; min-width: 200px; }
.rm-node { font-size: 13.5px; font-weight: 600; color: var(--ink); }
.rm-sub { font-size: 12px; color: var(--muted); }
.rm-side { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; font-size: 12px; color: var(--muted); }
.rm-due { font-family: var(--mono); white-space: nowrap; }
.rm-urgent { font-size: 11px; padding: 1px 8px; border-radius: 999px; white-space: nowrap; }
.rm-overdue .rm-urgent { background: var(--t-danger-bg); color: var(--t-danger-fg); }
.rm-critical .rm-urgent { background: var(--t-warning-bg); color: var(--t-warning-fg); }
.rm-today .rm-urgent { background: var(--t-note-bg); color: var(--t-note-fg); }
.rm-info .rm-urgent { background: var(--t-intl-bg); color: var(--t-intl-fg); }

.template-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(230px, 1fr)); gap: 12px; }
.template-card {
  display: flex; align-items: flex-start; gap: 12px;
  background: var(--card); border: 1px solid var(--rule); border-radius: 10px;
  padding: 14px; box-shadow: var(--shadow); transition: box-shadow .15s, border-color .15s;
}
.template-card:hover { box-shadow: var(--shadow-md); border-color: var(--accent-fg); }
.tc-icon {
  width: 34px; height: 34px; flex: 0 0 34px; border-radius: 8px;
  display: flex; align-items: center; justify-content: center;
  font-size: 15px; font-weight: 700;
}
.tc-icon[data-type="regular"] { background: var(--t-regular-bg); color: var(--t-regular-fg); }
.tc-icon[data-type="danger"] { background: var(--t-danger-bg); color: var(--t-danger-fg); }
.tc-icon[data-type="domestic"] { background: var(--t-domestic-bg); color: var(--t-domestic-fg); }
.tc-icon[data-type="international"] { background: var(--t-intl-bg); color: var(--t-intl-fg); }
.tpl-name { font-size: 14px; font-weight: 600; color: var(--ink); margin-bottom: 2px; }

.create-card h2 { margin-top: 0; }

/* ===================== 页脚 ===================== */
.ft-foot {
  padding: 16px 2px 22px; font-size: 11.5px; color: var(--muted);
  border-top: 1px solid var(--rule); margin-top: 8px;
}

/* ===================== 响应式 ===================== */
@media (max-width: 1100px) {
  .kanban-board { grid-template-columns: repeat(2, 1fr); }
  .stat-grid { grid-template-columns: repeat(2, 1fr); }
}
@media (max-width: 860px) {
  .sidebar { width: 64px; flex: 0 0 64px; }
  .sidebar-logo { padding: 16px 12px; justify-content: center; }
  .logo-text, .nav-label, .sidebar-footer .sf-row span { display: none; }
  .sidebar-nav a.nav-item { padding: 11px 0; justify-content: center; gap: 0; }
  .sidebar-footer { padding: 10px 8px; text-align: center; }
  .sidebar-footer a.logout { padding: 4px 6px; font-size: 11px; }
  .view-container { padding: 16px 14px 6px; }
}
@media (max-width: 620px) {
  .kanban-board { grid-template-columns: 1fr; }
  .stat-grid { grid-template-columns: 1fr 1fr; }
  .topbar { padding: 10px 14px; }
}
</style>
</head>
<body data-page="<%= pageKey %>">
<div class="app">
  <aside class="sidebar">
    <div class="sidebar-logo">
      <span class="logo-icon">F</span>
      <span class="logo-text">FreightTracker</span>
    </div>
    <nav class="sidebar-nav">
      <a class="nav-item<%= "flow".equals(pageKey) ? " active" : "" %>" href="<%=ctx%>/flow">
        <svg class="nav-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><rect x="3" y="4" width="7" height="16" rx="1.5"/><rect x="14" y="4" width="7" height="9" rx="1.5"/></svg>
        <span class="nav-label">任务看板</span>
      </a>
      <a class="nav-item" href="<%=ctx%>/flow#create">
        <svg class="nav-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M12 5v14M5 12h14"/></svg>
        <span class="nav-label">新建任务</span>
      </a>
      <a class="nav-item" href="<%=ctx%>/flow#templates">
        <svg class="nav-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01"/></svg>
        <span class="nav-label">流程模板</span>
      </a>
      <a class="nav-item" href="<%=ctx%>/flow#reminders">
        <svg class="nav-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M18 8a6 6 0 1 0-12 0c0 7-3 8-3 8h18s-3-1-3-8"/><path d="M13.7 21a2 2 0 0 1-3.4 0"/></svg>
        <span class="nav-label">提醒通知</span>
      </a>
      <a class="nav-item<%= "customers".equals(pageKey) ? " active" : "" %>" href="<%=ctx%>/customers">
        <svg class="nav-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M17 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9.5" cy="7" r="4"/><path d="M21 21v-2a4 4 0 0 0-3-3.87"/></svg>
        <span class="nav-label">客户档案</span>
      </a>
      <a class="nav-item<%= "contacts".equals(pageKey) ? " active" : "" %>" href="<%=ctx%>/contacts">
        <svg class="nav-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2"/><circle cx="12" cy="7" r="4"/></svg>
        <span class="nav-label">联系人</span>
      </a>
      <a class="nav-item<%= "config".equals(pageKey) ? " active" : "" %>" href="<%=ctx%>/admin/config">
        <svg class="nav-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M4 6h9M17 6h3M4 12h3M11 12h9M4 18h7M15 18h5"/><circle cx="15" cy="6" r="2"/><circle cx="9" cy="12" r="2"/><circle cx="13" cy="18" r="2"/></svg>
        <span class="nav-label">自定义配置</span>
      </a>
      <a class="nav-item<%= "home".equals(pageKey) ? " active" : "" %>" href="<%=ctx%>/">
        <svg class="nav-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><rect x="3" y="3" width="7" height="7" rx="1.5"/><rect x="14" y="3" width="7" height="7" rx="1.5"/><rect x="3" y="14" width="7" height="7" rx="1.5"/><rect x="14" y="14" width="7" height="7" rx="1.5"/></svg>
        <span class="nav-label">概览</span>
      </a>
    </nav>
    <div class="sidebar-footer">
      <div class="sf-row"><span>版本</span><b><%= version %></b></div>
      <div class="sf-row"><span>在线</span><b><%= online %> 人</b></div>
      <a class="logout" href="<%=ctx%>/logout">退出登录</a>
    </div>
  </aside>
  <main class="main">
    <header class="topbar">
      <h1 class="page-title"><%= pageTitle %></h1>
      <div class="topbar-actions">
        <span class="online-pill">在线 <b><%= online %></b> 人</span>
        <button class="theme-toggle" id="ft-theme-toggle" type="button" title="切换深色模式" aria-label="切换深色模式">🌙</button>
      </div>
    </header>
    <div class="view-container">
<script>
(function () {
  var root = document.documentElement;
  var btn = document.getElementById('ft-theme-toggle');
  function refreshToggle() {
    if (!btn) return;
    var dark = root.getAttribute('data-theme') === 'dark';
    btn.textContent = dark ? '☀' : '🌙';
    btn.title = dark ? '切换到浅色模式' : '切换到深色模式';
    btn.setAttribute('aria-label', btn.title);
  }
  if (btn) {
    btn.addEventListener('click', function () {
      var dark = root.getAttribute('data-theme') === 'dark';
      if (dark) { root.removeAttribute('data-theme'); }
      else { root.setAttribute('data-theme', 'dark'); }
      try { localStorage.setItem('ft-theme', dark ? 'light' : 'dark'); } catch (e) {}
      refreshToggle();
    });
  }
  refreshToggle();
})();
</script>
