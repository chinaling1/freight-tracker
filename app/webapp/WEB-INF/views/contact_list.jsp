<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ page import="java.util.*" %>
<jsp:include page="/WEB-INF/views/header.jsp"/>
<%
  Map<String,Object> m = (Map<String,Object>) request.getAttribute("m");
  List<Map<String,Object>> rows = (List<Map<String,Object>>) m.get("rows");
  String[] fl = (String[]) m.get("flash");
  String ctx = request.getContextPath();
  int pg = (Integer) m.get("page");
  int pages = (Integer) m.get("pages");
  String custId = (String) m.get("customer_id");
%>
<% if (fl != null) { %><div class="flash <%= fl[0] %>"><%= fl[1] %></div><% } %>

<h1>联系人管理</h1>
<div class="card">
  <form method="get" action="<%=ctx%>/contacts" style="display:flex;gap:8px;align-items:center">
    <input type="hidden" name="customer_id" value="<%= custId==null?"":custId %>">
    <span class="kv">手机号与邮箱在库中为字段级密文，列表仅显示脱敏值。</span>
    <span style="flex:1"></span>
    <a class="btn" href="<%=ctx%>/contacts?act=new">新增联系人</a>
  </form>
</div>

<div class="card">
  <table>
    <tr>
      <th>姓名</th><th>角色</th><th>手机（脱敏）</th><th>邮箱（脱敏）</th><th>默认</th><th>更新时间</th><th>操作</th>
    </tr>
    <% for (Map<String,Object> r : rows) { %>
    <tr>
      <td><%= r.get("name") %></td>
      <td><span class="tag"><%= r.get("role_type") %></span></td>
      <td class="kv"><%= r.get("mobile") %></td>
      <td class="kv"><%= r.get("email") %></td>
      <td><%= Boolean.TRUE.equals(r.get("is_default")) ? "是" : "—" %></td>
      <td class="kv"><%= r.get("updated_at") != null ? r.get("updated_at")
            : (r.get("created_at") != null ? r.get("created_at") : "—") %></td>
      <td>
        <a href="<%=ctx%>/contacts?act=edit&id=<%= r.get("id") %>">编辑</a>
        <form method="post" action="<%=ctx%>/contacts" style="display:inline" onsubmit="return confirm('确认删除？')">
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
    <span class="kv">共 <%= m.get("total") %> 条，第 <%= pg %> / <%= pages %> 页</span>
    <% if (pg > 1) { %><a href="<%=ctx%>/contacts?page=<%=pg-1%>&customer_id=<%= custId==null?"":custId %>">上一页</a><% }
       if (pg < pages) { %><a href="<%=ctx%>/contacts?page=<%=pg+1%>&customer_id=<%= custId==null?"":custId %>">下一页</a><% } %>
  </div>
</div>
<jsp:include page="/WEB-INF/views/footer.jsp"/>
