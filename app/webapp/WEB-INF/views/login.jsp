<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>登录 · <%= application.getAttribute("ftTitle") %></title>
<style>
body{margin:0;height:100vh;display:flex;align-items:center;justify-content:center;
     font:14px/1.6 "Microsoft YaHei",system-ui,sans-serif;background:#111827;color:#1f2329}
.box{width:340px;background:#fff;border-radius:10px;padding:26px}
h1{font-size:18px;margin:0 0 6px}
p.sub{color:#374151;font-size:13px;font-weight:600;margin:0 0 18px}
label{display:block;font-size:13px;color:#1f2937;font-weight:600;margin:10px 0 4px}
input{width:100%;padding:9px 10px;border:1px solid #e3e6ea;border-radius:6px;font:inherit}
button{width:100%;margin-top:16px;background:#1a56db;color:#fff;border:0;border-radius:6px;padding:10px;font:inherit;cursor:pointer}
.flash{padding:9px 10px;border-radius:6px;margin-bottom:12px;font-size:13px}
.flash.error{background:#fdecea;border:1px solid #f5c2c0;color:#b42318}
.flash.info{background:#e8f3ff;border:1px solid #b6d4fe}
</style>
</head>
<body>
<div class="box">
  <h1><%= application.getAttribute("ftTitle") %></h1>
  <p class="sub">版本 <%= application.getAttribute("ftVersion") %> · 本地离线可办公</p>
  <%
    String[] fl = ft.web.support.Web.takeFlash(request);
    if (fl != null) {
  %>
    <div class="flash <%= fl[0] %>"><%= fl[1] %></div>
  <% } %>
  <form method="post" action="<%= request.getContextPath() %>/login">
    <label>用户名</label>
    <input type="text" name="username" autocomplete="username" required autofocus>
    <label>口令</label>
    <input type="password" name="password" autocomplete="current-password" required>
    <button type="submit">登录</button>
  </form>
</div>
</body>
</html>
