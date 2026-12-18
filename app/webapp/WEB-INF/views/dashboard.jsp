<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ page import="java.util.*" %>
<jsp:include page="/WEB-INF/views/header.jsp"/>
<%
  Map<String,Object> m = (Map<String,Object>) request.getAttribute("m");
  String[] fl = (String[]) m.get("flash");
%>
<% if (fl != null) { %><div class="flash <%= fl[0] %>"><%= fl[1] %></div><% } %>

<h1>概览</h1>

<div class="grid">
  <div class="card"><h2>客户</h2><div style="font-size:26px;font-weight:600"><%= m.get("customers") %></div><div class="kv">core.customers</div></div>
  <div class="card"><h2>联系人</h2><div style="font-size:26px;font-weight:600"><%= m.get("contacts") %></div><div class="kv">core.customer_contacts</div></div>
  <div class="card"><h2>系统用户</h2><div style="font-size:26px;font-weight:600"><%= m.get("users") %></div><div class="kv">core.users</div></div>
  <div class="card"><h2>在线用户</h2><div style="font-size:26px;font-weight:600"><%= m.get("online") %></div><div class="kv">在线会话 <%= m.get("sessions") %> 个</div></div>
</div>

<div class="card">
  <h2>运行状态</h2>
  <table>
    <tr><th style="width:180px">运行模式</th><td><span class="tag">独立本地版</span> 数据仅保存在本机 SQL Server LocalDB，不连接任何远端服务</td></tr>
    <tr><th>数据库迁移</th><td><%= m.get("schema") %></td></tr>
    <tr><th>在线用户 / 会话</th><td><%= m.get("online") %> 人 / <%= m.get("sessions") %> 个会话（Listener 实时统计）</td></tr>
  </table>
</div>

<div class="card">
  <h2>快捷操作</h2>
  <p>
    <a class="btn" href="<%=request.getContextPath()%>/customers?act=new">新增客户</a>
    <a class="btn ghost" href="<%=request.getContextPath()%>/contacts?act=new">新增联系人</a>
    <a class="btn ghost" href="<%=request.getContextPath()%>/admin/config">自定义字段与模板</a>
    <a class="btn ghost" href="<%=request.getContextPath()%>/flow">任务看板</a>
  </p>
</div>

<jsp:include page="/WEB-INF/views/footer.jsp"/>
