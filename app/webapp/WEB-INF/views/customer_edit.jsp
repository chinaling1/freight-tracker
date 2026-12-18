<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ page import="java.util.*" %>
<jsp:include page="/WEB-INF/views/header.jsp"/>
<%
  Map<String,Object> row = (Map<String,Object>) request.getAttribute("row");
  List<Map<String,Object>> fields = (List<Map<String,Object>>) request.getAttribute("fields");
  Map<String,Object> values = (Map<String,Object>) request.getAttribute("values");
  String ctx = request.getContextPath();
  boolean isNew = row.get("id") == null;
%>
<h1><%= isNew ? "新增客户" : "编辑客户" %></h1>
<div class="card">
<form method="post" action="<%=ctx%>/customers">
  <input type="hidden" name="id" value="<%= isNew?"":row.get("id") %>">
  <input type="hidden" name="row_version" value="<%= isNew?"0":row.get("row_version") %>">
  <div class="grid">
    <div><label class="kv">客户编码 *</label><input name="code" required value="<%= row.get("code")==null?"":row.get("code") %>"></div>
    <div><label class="kv">客户名称 *</label><input name="name" required value="<%= row.get("name")==null?"":row.get("name") %>"></div>
    <div><label class="kv">简称</label><input name="short_name" value="<%= row.get("short_name")==null?"":row.get("short_name") %>"></div>
    <div><label class="kv">税号</label><input name="tax_no" value="<%= row.get("tax_no")==null?"":row.get("tax_no") %>"></div>
    <div><label class="kv">状态</label>
      <select name="status">
        <% String st = row.get("status")==null?"potential":String.valueOf(row.get("status"));
           for (String s : new String[]{"potential","active","suspended","closed"}) { %>
          <option value="<%=s%>" <%= s.equals(st)?"selected":"" %>><%=s%></option>
        <% } %>
      </select>
    </div>
    <div><label class="kv">结算方式</label><input name="settle_type" value="<%= row.get("settle_type")==null?"":row.get("settle_type") %>"></div>
    <div><label class="kv">国家代码</label><input name="country_code" maxlength="2" value="<%= row.get("country_code")==null?"":row.get("country_code") %>"></div>
  </div>
  <div style="margin-top:12px"><label class="kv">地址</label><input name="address" value="<%= row.get("address")==null?"":row.get("address") %>"></div>
  <div style="margin-top:12px"><label class="kv">备注</label><textarea name="remark" rows="3"><%= row.get("remark")==null?"":row.get("remark") %></textarea></div>

  <% if (!fields.isEmpty()) { %>
    <h2 style="margin-top:18px">自定义字段</h2>
    <div class="grid">
    <% for (Map<String,Object> f : fields) {
         String code = String.valueOf(f.get("code"));
         String type = String.valueOf(f.get("field_type"));
         Object v = values.get(code);
         String val = v == null ? "" : String.valueOf(v);
         boolean req = Boolean.TRUE.equals(f.get("is_required"));
    %>
      <div>
        <label class="kv"><%= f.get("label") %><%= req?" *":"" %></label>
        <% if ("textarea".equals(type)) { %>
          <textarea name="cf_<%=code%>" rows="2" <%= req?"required":"" %>><%= val %></textarea>
        <% } else if ("select".equals(type) || "multiselect".equals(type)) { %>
          <select name="cf_<%=code%>" <%= req?"required":"" %>>
            <option value="">— 请选择 —</option>
            <% String opts = String.valueOf(f.get("options_json"));
               if (opts != null && opts.startsWith("[")) {
                 for (Object o : ft.util.Json.arr(ft.util.Json.obj("{\"a\":"+opts+"}"), "a")) {
                   String s = String.valueOf(o).replace("\"",""); %>
                   <option value="<%=s%>" <%= s.equals(val)?"selected":"" %>><%=s%></option>
                 <% } } %>
          </select>
        <% } else if ("boolean".equals(type)) { %>
          <select name="cf_<%=code%>">
            <option value="0" <%= "0".equals(val)?"selected":"" %>>否</option>
            <option value="1" <%= "1".equals(val)?"selected":"" %>>是</option>
          </select>
        <% } else { %>
          <input type="<%= "number".equals(type)?"number":("date".equals(type)?"date":"text") %>"
                 name="cf_<%=code%>" value="<%= val %>" <%= req?"required":"" %>>
        <% } %>
        <% if (f.get("help_text") != null) { %><div class="kv"><%= f.get("help_text") %></div><% } %>
      </div>
    <% } %>
    </div>
  <% } %>

  <div style="margin-top:18px">
    <button type="submit">保存</button>
    <a class="btn ghost" href="<%=ctx%>/customers">返回</a>
  </div>
</form>
</div>
<jsp:include page="/WEB-INF/views/footer.jsp"/>
