<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ page import="java.util.*" %>
<jsp:include page="/WEB-INF/views/header.jsp"/>
<%
  Map<String,Object> m = (Map<String,Object>) request.getAttribute("m");
  List<Map<String,Object>> rows = (List<Map<String,Object>>) m.get("rows");
  List<Map<String,Object>> fields = (List<Map<String,Object>>) m.get("fields");
  String[] fl = (String[]) m.get("flash");
  String ctx = request.getContextPath();
%>
<% if (fl != null) { %><div class="flash <%= fl[0] %>"><%= fl[1] %></div><% } %>

<h1>客户管理</h1>
<div class="card">
  <form method="get" action="<%=ctx%>/customers" style="display:flex;gap:8px">
    <input type="text" name="q" value="<%= m.get("q")==null?"":m.get("q") %>" placeholder="按编码或名称搜索" style="max-width:320px">
    <button type="submit">查询</button>
    <a class="btn ghost" href="<%=ctx%>/customers">重置</a>
    <span style="flex:1"></span>
    <a class="btn" href="<%=ctx%>/customers?act=new">新增客户</a>
  </form>
</div>

<div class="card">
  <table>
    <tr>
      <th>编码</th><th>名称</th><th>状态</th><th>结算方式</th>
      <% for (Map<String,Object> f : fields) { %><th><%= f.get("label") %></th><% } %>
      <th>操作</th>
    </tr>
    <% for (Map<String,Object> r : rows) { %>
    <tr>
      <td><%= r.get("code") %></td>
      <td><%= r.get("name") %></td>
      <td><span class="tag"><%= r.get("status") %></span></td>
      <td><%= r.get("settle_type")==null?"":r.get("settle_type") %></td>
      <% for (Map<String,Object> f : fields) {
           String fc = String.valueOf(f.get("code"));
           Map<String,Object> cfv = (Map<String,Object>) r.get("cfv");
           Object cv = cfv == null ? null : cfv.get(fc); %>
        <td class="kv"><%= cv == null ? "—" : String.valueOf(cv) %></td>
      <% } %>
      <td>
        <a href="<%=ctx%>/customers?act=edit&id=<%= r.get("id") %>">编辑</a>
        <form method="post" action="<%=ctx%>/customers" style="display:inline" onsubmit="return confirm('确认删除？')">
          <input type="hidden" name="act" value="delete">
          <input type="hidden" name="id" value="<%= r.get("id") %>">
          <button class="btn danger" style="padding:3px 9px">删除</button>
        </form>
      </td>
    </tr>
    <% } %>
    <% if (rows.isEmpty()) { %><tr><td colspan="99" class="kv">暂无数据</td></tr><% } %>
  </table>
  <div class="pager" style="margin-top:12px">
    <span class="kv">共 <%= m.get("total") %> 条，第 <%= m.get("page") %> / <%= m.get("pages") %> 页</span>
    <% int pg = (Integer) m.get("page"); int pages = (Integer) m.get("pages");
       if (pg > 1) { %><a href="<%=ctx%>/customers?page=<%=pg-1%>&q=<%= m.get("q")==null?"":m.get("q") %>">上一页</a><% }
       if (pg < pages) { %><a href="<%=ctx%>/customers?page=<%=pg+1%>&q=<%= m.get("q")==null?"":m.get("q") %>">下一页</a><% } %>
  </div>
</div>
<jsp:include page="/WEB-INF/views/footer.jsp"/>
