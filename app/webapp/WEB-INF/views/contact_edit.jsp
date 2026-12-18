<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ page import="java.util.*" %>
<jsp:include page="/WEB-INF/views/header.jsp"/>
<%
  Map<String,Object> row = (Map<String,Object>) request.getAttribute("row");
  List<Map<String,Object>> customers = (List<Map<String,Object>>) request.getAttribute("customers");
  String ctx = request.getContextPath();
  boolean isNew = row == null || row.get("id") == null;
  String curCustomer = row == null || row.get("customer_id") == null ? "" : String.valueOf(row.get("customer_id"));
  String curRole = row == null || row.get("role_type") == null ? "other" : String.valueOf(row.get("role_type"));
%>
<h1><%= isNew ? "新增联系人" : "编辑联系人" %></h1>
<div class="card">
<form method="post" action="<%=ctx%>/contacts">
  <input type="hidden" name="id" value="<%= isNew?"":row.get("id") %>">
  <input type="hidden" name="row_version" value="<%= isNew?"0":row.get("row_version") %>">
  <div class="grid">
    <div>
      <label class="kv">所属客户 *</label>
      <select name="customer_id" required>
        <option value="">— 请选择 —</option>
        <% for (Map<String,Object> c : customers) {
             String cid = String.valueOf(c.get("id")); %>
          <option value="<%=cid%>" <%= cid.equals(curCustomer)?"selected":"" %>><%= c.get("code") %> · <%= c.get("name") %></option>
        <% } %>
      </select>
    </div>
    <div><label class="kv">姓名 *</label><input name="name" required value="<%= row==null||row.get("name")==null?"":row.get("name") %>"></div>
    <div>
      <label class="kv">角色（取值受 CK_cc_role 约束）</label>
      <select name="role_type">
        <% String[][] roles = {{"sales","销售"},{"settle","结算"},{"notify","通知"},{"consignee","收货人"},{"other","其他"}};
           for (String[] r : roles) { %>
          <option value="<%=r[0]%>" <%= r[0].equals(curRole)?"selected":"" %>><%=r[1]%></option>
        <% } %>
      </select>
    </div>
    <div>
      <label class="kv">是否默认联系人</label>
      <select name="is_default">
        <option value="0" <%= (row!=null && Boolean.TRUE.equals(row.get("is_default")))?"":"selected" %>>否</option>
        <option value="1" <%= (row!=null && Boolean.TRUE.equals(row.get("is_default")))?"selected":"" %>>是</option>
      </select>
    </div>
    <div><label class="kv">手机号（加密存储）</label><input name="mobile" value="<%= row==null||row.get("mobile")==null?"":row.get("mobile") %>"></div>
    <div><label class="kv">邮箱（加密存储）</label><input name="email" type="email" value="<%= row==null||row.get("email")==null?"":row.get("email") %>"></div>
  </div>
  <div class="kv" style="margin-top:10px">手机号与邮箱使用本机密钥派生的字段密钥做 AES-256-GCM 信封加密后落库，并生成盲索引以便精确查询；明文不落库、不入日志。</div>
  <div style="margin-top:18px">
    <button type="submit">保存</button>
    <a class="btn ghost" href="<%=ctx%>/contacts">返回</a>
  </div>
</form>
</div>
<jsp:include page="/WEB-INF/views/footer.jsp"/>
