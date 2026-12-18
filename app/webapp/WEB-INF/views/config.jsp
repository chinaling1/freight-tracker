<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ page import="java.util.*" %>
<jsp:include page="/WEB-INF/views/header.jsp"/>
<%
  Map<String,Object> m = (Map<String,Object>) request.getAttribute("m");
  String tab = String.valueOf(m.get("tab"));
  String entity = String.valueOf(m.get("entity"));
  String[] fl = (String[]) m.get("flash");
  String ctx = request.getContextPath();
  String[][] tabs = {
    {"fields","自定义字段"},{"dict","数据字典"},{"views","列表视图"},
    {"forms","表单布局"},{"print","打印模板"},{"alerts","提醒规则"}
  };
  List<Map<String,Object>> fields = (List<Map<String,Object>>) m.get("fields");
  List<Map<String,Object>> dicts = (List<Map<String,Object>>) m.get("dicts");
  List<Map<String,Object>> items = (List<Map<String,Object>>) m.get("items");
  List<Map<String,Object>> views = (List<Map<String,Object>>) m.get("views");
  List<Map<String,Object>> forms = (List<Map<String,Object>>) m.get("forms");
  List<Map<String,Object>> templates = (List<Map<String,Object>>) m.get("templates");
  List<Map<String,Object>> rules = (List<Map<String,Object>>) m.get("rules");
%>
<% if (fl != null) { %><div class="flash <%= fl[0] %>"><%= fl[1] %></div><% } %>

<h1>自定义配置</h1>

<div class="card" style="display:flex;gap:10px;align-items:center;flex-wrap:wrap">
  <% for (String[] t : tabs) { %>
    <a class="btn <%= t[0].equals(tab)?"":"ghost" %>"
       href="<%=ctx%>/admin/config?tab=<%=t[0]%>&entity=<%=entity%>"><%= t[1] %></a>
  <% } %>
  <span style="flex:1"></span>
  <span class="kv">作用实体</span>
  <select onchange="location='<%=ctx%>/admin/config?tab=<%=tab%>&entity='+this.value" style="width:auto">
    <option value="core.customers" <%= "core.customers".equals(entity)?"selected":"" %>>core.customers（客户）</option>
    <option value="core.customer_contacts" <%= "core.customer_contacts".equals(entity)?"selected":"" %>>core.customer_contacts（联系人）</option>
  </select>
</div>

<% if ("fields".equals(tab)) { %>
<div class="card">
  <h2>已定义字段</h2>
  <table>
    <tr><th>编码</th><th>显示名</th><th>类型</th><th>必填</th><th>唯一</th><th>可筛选</th><th>列表可见</th><th>默认值</th><th>排序</th><th>操作</th></tr>
    <% if (fields != null) for (Map<String,Object> f : fields) { %>
    <tr>
      <td><code><%= f.get("code") %></code></td>
      <td><%= f.get("label") %></td>
      <td><span class="tag"><%= f.get("field_type") %></span></td>
      <td><%= Boolean.TRUE.equals(f.get("is_required"))?"是":"—" %></td>
      <td><%= Boolean.TRUE.equals(f.get("is_unique"))?"是":"—" %></td>
      <td><%= Boolean.TRUE.equals(f.get("is_filterable"))?"是":"—" %></td>
      <td><%= Boolean.TRUE.equals(f.get("is_listed"))?"是":"—" %></td>
      <td class="kv"><%= f.get("default_value")==null?"":f.get("default_value") %></td>
      <td class="kv"><%= f.get("sort_no") %></td>
      <td>
        <form method="post" action="<%=ctx%>/admin/config" style="display:inline" onsubmit="return confirm('停用后该字段不再显示，历史值保留。确认停用？')">
          <input type="hidden" name="act" value="field_disable">
          <input type="hidden" name="tab" value="fields">
          <input type="hidden" name="entity" value="<%=entity%>">
          <input type="hidden" name="id" value="<%= f.get("id") %>">
          <button class="btn danger" style="padding:3px 9px">停用</button>
        </form>
      </td>
    </tr>
    <% } %>
    <% if (fields == null || fields.isEmpty()) { %><tr><td colspan="99" class="kv">暂无自定义字段</td></tr><% } %>
  </table>
</div>

<div class="card">
  <h2>新增字段</h2>
  <form method="post" action="<%=ctx%>/admin/config">
    <input type="hidden" name="act" value="field_add">
    <input type="hidden" name="tab" value="fields">
    <input type="hidden" name="entity" value="<%=entity%>">
    <div class="grid">
      <div><label class="kv">字段编码 *（小写字母开头，下划线命名）</label><input name="code" required pattern="[a-z][a-z0-9_]{1,63}" placeholder="credit_level"></div>
      <div><label class="kv">显示名 *</label><input name="label" required placeholder="信用等级"></div>
      <div>
        <label class="kv">类型</label>
        <select name="field_type">
          <option value="text">text 单行文本</option>
          <option value="textarea">textarea 多行文本</option>
          <option value="number">number 数字</option>
          <option value="date">date 日期</option>
          <option value="select">select 下拉单选</option>
          <option value="multiselect">multiselect 下拉多选</option>
          <option value="boolean">boolean 布尔</option>
        </select>
      </div>
      <div><label class="kv">默认值</label><input name="default_value"></div>
      <div><label class="kv">排序号</label><input name="sort_no" type="number" value="10"></div>
      <div>
        <label class="kv">约束</label>
        <div style="display:flex;gap:12px;padding-top:6px">
          <label><input type="checkbox" name="is_required" value="1" style="width:auto"> 必填</label>
          <label><input type="checkbox" name="is_unique" value="1" style="width:auto"> 唯一</label>
          <label><input type="checkbox" name="is_filterable" value="1" checked style="width:auto"> 可筛选</label>
          <label><input type="checkbox" name="is_listed" value="1" checked style="width:auto"> 列表可见</label>
        </div>
      </div>
    </div>
    <div class="grid" style="margin-top:12px">
      <div><label class="kv">选项 JSON（select/multiselect 必填）</label><input name="options_json" placeholder='["A","B","C"]'></div>
      <div><label class="kv">校验规则 JSON</label><input name="validation_json" placeholder='{"maxLength":50}'></div>
      <div><label class="kv">填写提示</label><input name="help_text"></div>
    </div>
    <div style="margin-top:14px"><button type="submit">新增字段</button></div>
  </form>
</div>
<% } %>

<% if ("dict".equals(tab)) { %>
<div class="card">
  <h2>字典</h2>
  <div style="display:flex;gap:8px;flex-wrap:wrap">
    <% if (dicts != null) for (Map<String,Object> d : dicts) { %>
      <a class="btn <%= String.valueOf(d.get("code")).equals(String.valueOf(m.get("dict")))?"":"ghost" %>"
         href="<%=ctx%>/admin/config?tab=dict&entity=<%=entity%>&dict=<%= d.get("code") %>"><%= d.get("name") %>（<%= d.get("code") %>）</a>
    <% } %>
  </div>
</div>
<div class="card">
  <h2>字典项：<%= m.get("dict") %></h2>
  <table>
    <tr><th>编码</th><th>显示名</th><th>排序</th></tr>
    <% if (items != null) for (Map<String,Object> i : items) { %>
      <tr><td><code><%= i.get("code") %></code></td><td><%= i.get("label") %></td><td class="kv"><%= i.get("sort_no") %></td></tr>
    <% } %>
    <% if (items == null || items.isEmpty()) { %><tr><td colspan="99" class="kv">暂无字典项</td></tr><% } %>
  </table>
  <form method="post" action="<%=ctx%>/admin/config" style="margin-top:14px">
    <input type="hidden" name="act" value="dict_item_add">
    <input type="hidden" name="tab" value="dict">
    <input type="hidden" name="entity" value="<%=entity%>">
    <input type="hidden" name="dict" value="<%= m.get("dict") %>">
    <div class="grid">
      <div><label class="kv">编码 *</label><input name="code" required></div>
      <div><label class="kv">显示名 *</label><input name="label" required></div>
      <div><label class="kv">排序号</label><input name="sort_no" type="number" value="10"></div>
    </div>
    <div style="margin-top:12px"><button type="submit">新增字典项</button></div>
  </form>
</div>
<% } %>

<% if ("views".equals(tab)) { %>
<div class="card">
  <h2>列表视图</h2>
  <table>
    <tr><th>名称</th><th>列配置</th><th>筛选</th><th>排序</th><th>每页</th><th>默认</th></tr>
    <% if (views != null) for (Map<String,Object> v : views) { %>
      <tr>
        <td><%= v.get("name") %></td>
        <td class="kv"><%= v.get("columns_json") %></td>
        <td class="kv"><%= v.get("filters_json")==null?"—":v.get("filters_json") %></td>
        <td class="kv"><%= v.get("sort_json")==null?"—":v.get("sort_json") %></td>
        <td class="kv"><%= v.get("page_size") %></td>
        <td><%= Boolean.TRUE.equals(v.get("is_default"))?"是":"—" %></td>
      </tr>
    <% } %>
    <% if (views == null || views.isEmpty()) { %><tr><td colspan="99" class="kv">暂无视图</td></tr><% } %>
  </table>
  <form method="post" action="<%=ctx%>/admin/config" style="margin-top:14px">
    <input type="hidden" name="act" value="view_add">
    <input type="hidden" name="tab" value="views">
    <input type="hidden" name="entity" value="<%=entity%>">
    <div class="grid">
      <div><label class="kv">视图名称 *</label><input name="name" required placeholder="我的客户视图"></div>
      <div><label class="kv">列 JSON *</label><input name="columns_json" required value='["code","name","status"]'></div>
      <div><label class="kv">筛选 JSON</label><input name="filters_json" placeholder='{"status":"active"}'></div>
      <div><label class="kv">排序 JSON</label><input name="sort_json" placeholder='[{"field":"name","dir":"asc"}]'></div>
      <div><label class="kv">每页条数</label><input name="page_size" type="number" value="20"></div>
      <div style="padding-top:22px"><label><input type="checkbox" name="is_default" value="1" style="width:auto"> 设为默认视图</label></div>
    </div>
    <div style="margin-top:12px"><button type="submit">新增视图</button></div>
  </form>
</div>
<% } %>

<% if ("forms".equals(tab)) { %>
<div class="card">
  <h2>表单布局</h2>
  <table>
    <tr><th>名称</th><th>布局 JSON</th><th>默认</th></tr>
    <% if (forms != null) for (Map<String,Object> f : forms) { %>
      <tr>
        <td><%= f.get("name") %></td>
        <td class="kv"><%= f.get("layout_json") %></td>
        <td><%= Boolean.TRUE.equals(f.get("is_default"))?"是":"—" %></td>
      </tr>
    <% } %>
    <% if (forms == null || forms.isEmpty()) { %><tr><td colspan="99" class="kv">暂无表单布局（使用系统默认分组）</td></tr><% } %>
  </table>
  <div class="kv" style="margin-top:10px">表单布局以 JSON 描述分区与字段顺序：<code>{"sections":[{"title":"基本信息","fields":["code","name"]}]}</code>，由客户编辑页按此渲染；未配置时按字段排序号平铺。</div>
</div>
<% } %>

<% if ("print".equals(tab)) { %>
<div class="card">
  <h2>打印模板</h2>
  <table>
    <tr><th>名称</th><th>纸张</th><th>方向</th><th>模板 HTML</th><th>默认</th></tr>
    <% if (templates != null) for (Map<String,Object> t : templates) { %>
      <tr>
        <td><%= t.get("name") %></td>
        <td><%= t.get("paper") %></td>
        <td><%= t.get("orientation") %></td>
        <td class="kv"><%= t.get("template_html") %></td>
        <td><%= Boolean.TRUE.equals(t.get("is_default"))?"是":"—" %></td>
      </tr>
    <% } %>
    <% if (templates == null || templates.isEmpty()) { %><tr><td colspan="99" class="kv">暂无打印模板</td></tr><% } %>
  </table>
  <form method="post" action="<%=ctx%>/admin/config" style="margin-top:14px">
    <input type="hidden" name="act" value="print_add">
    <input type="hidden" name="tab" value="print">
    <input type="hidden" name="entity" value="<%=entity%>">
    <div class="grid">
      <div><label class="kv">模板名称 *</label><input name="name" required placeholder="客户资料单"></div>
      <div>
        <label class="kv">纸张</label>
        <select name="paper"><option>A4</option><option>A5</option><option>Letter</option></select>
      </div>
      <div>
        <label class="kv">方向</label>
        <select name="orientation"><option value="portrait">纵向</option><option value="landscape">横向</option></select>
      </div>
      <div style="padding-top:22px"><label><input type="checkbox" name="is_default" value="1" style="width:auto"> 设为默认</label></div>
    </div>
    <div style="margin-top:12px">
      <label class="kv">模板 HTML（用 ${字段名} 占位）</label>
      <textarea name="template_html" rows="4">&lt;h1&gt;${name}&lt;/h1&gt;&lt;p&gt;编码：${code}&lt;/p&gt;</textarea>
    </div>
    <div style="margin-top:12px"><button type="submit">新增模板</button></div>
  </form>
</div>
<% } %>

<% if ("alerts".equals(tab)) { %>
<div class="card">
  <h2>提醒规则</h2>
  <table>
    <tr><th>名称</th><th>实体</th><th>触发条件</th><th>提前量(分钟)</th><th>渠道</th><th>启用</th><th>上次触发</th><th>操作</th></tr>
    <% if (rules != null) for (Map<String,Object> r : rules) { %>
      <tr>
        <td><%= r.get("name") %></td>
        <td class="kv"><%= r.get("entity") %></td>
        <td class="kv"><%= r.get("trigger_expr") %></td>
        <td class="kv"><%= r.get("offset_minutes") %></td>
        <td><span class="tag"><%= r.get("channel") %></span></td>
        <td><%= Boolean.TRUE.equals(r.get("is_active"))?"启用":"停用" %></td>
        <td class="kv"><%= r.get("last_fired_at")==null?"—":r.get("last_fired_at") %></td>
        <td>
          <form method="post" action="<%=ctx%>/admin/config" style="display:inline">
            <input type="hidden" name="act" value="alert_toggle">
            <input type="hidden" name="tab" value="alerts">
            <input type="hidden" name="entity" value="<%=entity%>">
            <input type="hidden" name="id" value="<%= r.get("id") %>">
            <input type="hidden" name="active" value="<%= Boolean.TRUE.equals(r.get("is_active"))?"0":"1" %>">
            <button class="btn ghost" style="padding:3px 9px"><%= Boolean.TRUE.equals(r.get("is_active"))?"停用":"启用" %></button>
          </form>
        </td>
      </tr>
    <% } %>
    <% if (rules == null || rules.isEmpty()) { %><tr><td colspan="99" class="kv">暂无提醒规则</td></tr><% } %>
  </table>
  <form method="post" action="<%=ctx%>/admin/config" style="margin-top:14px">
    <input type="hidden" name="act" value="alert_add">
    <input type="hidden" name="tab" value="alerts">
    <input type="hidden" name="entity" value="<%=entity%>">
    <div class="grid">
      <div><label class="kv">规则名称 *</label><input name="name" required placeholder="客户资料待补全"></div>
      <div><label class="kv">触发条件表达式 *</label><input name="trigger_expr" required value="status='potential'"></div>
      <div><label class="kv">提前量（分钟）</label><input name="offset_minutes" type="number" value="0"></div>
      <div>
        <label class="kv">通知渠道</label>
        <select name="channel"><option value="inbox">inbox 站内信</option><option value="email">email 邮件</option><option value="share">share 共享给同事</option></select>
      </div>
      <div><label class="kv">接收人 JSON</label><input name="recipients_json" placeholder='["user_id_1"]'></div>
    </div>
    <div style="margin-top:12px"><button type="submit">新增规则</button></div>
  </form>
</div>
<% } %>

<jsp:include page="/WEB-INF/views/footer.jsp"/>
