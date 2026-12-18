<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ page import="java.util.*" %>
<jsp:include page="/WEB-INF/views/header.jsp"/>
<%!
  /** 安全的 java.util.Date 取值（si_cutoff / due_at 均为 Timestamp）。 */
  private static Date ftDate(Object o) {
    return (o instanceof Date) ? (Date) o : null;
  }

  /** 简单 HTML 转义，用于属性与文本输出。 */
  private static String ftEsc(Object o) {
    if (o == null) return "";
    String s = String.valueOf(o);
    return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
  }

  /** 时间文本（与桌面端一致：按本机时区显示到分钟）。 */
  private static String ftTime(Object o) {
    Date d = ftDate(o);
    if (d == null) return "—";
    return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format(d);
  }

  /** 中文业务类型 → 卡片配色键。 */
  private static String ftBizKey(String biz) {
    if ("危险品柜".equals(biz)) return "danger";
    if ("国内海运".equals(biz)) return "domestic";
    if ("国外海运".equals(biz)) return "international";
    return "regular";
  }

  /** 任务归入看板四列：已完成 → 已逾期 → 待处理 → 进行中。 */
  private static String ftCol(Map<String,Object> t, Date now) {
    String st = String.valueOf(t.get("status"));
    if ("completed".equals(st)) return "completed";
    Date due = ftDate(t.get("si_cutoff"));
    if ("overdue".equals(st) || (due != null && due.before(now))) return "overdue";
    if ("draft".equals(st)) return "draft";
    return "running";
  }

  private static int ftInt(Object o) {
    return (o instanceof Number) ? ((Number) o).intValue() : 0;
  }
%>
<%
  @SuppressWarnings("unchecked")
  List<Map<String,Object>> tasks = (List<Map<String,Object>>) request.getAttribute("tasks");
  if (tasks == null) tasks = new ArrayList<Map<String,Object>>();
  @SuppressWarnings("unchecked")
  Map<String,Integer> counts = (Map<String,Integer>) request.getAttribute("counts");
  @SuppressWarnings("unchecked")
  List<Map<String,Object>> reminders = (List<Map<String,Object>>) request.getAttribute("reminders");
  if (reminders == null) reminders = new ArrayList<Map<String,Object>>();
  String[] tpl = (String[]) request.getAttribute("templates");

  Date now = new Date();
  int cDraft = counts == null ? 0 : ftInt(counts.get("draft"));
  int cRunning = counts == null ? 0 : ftInt(counts.get("running"));
  int cDone = counts == null ? 0 : ftInt(counts.get("completed"));
  int cOverdue = counts == null ? 0 : ftInt(counts.get("overdue"));

  String[][] cols = {
    {"draft", "待处理"},
    {"running", "进行中"},
    {"completed", "已完成"},
    {"overdue", "已逾期"}
  };
%>
<div class="flow-head" style="display:flex;align-items:flex-start;gap:12px;flex-wrap:wrap;margin-bottom:14px">
  <div style="flex:1;min-width:200px">
    <h1 style="margin-bottom:4px">流程清单追踪看板</h1>
    <p class="kv" style="margin:0">与桌面客户端同源 · 共 <%= tasks.size() %> 个任务 · <%= reminders.size() %> 条提醒待办</p>
  </div>
  <a class="btn ghost" href="<%=request.getContextPath()%>/flow">刷新数据</a>
</div>

<div class="stat-grid">
  <div class="stat-card st-draft">
    <div class="stat-label">待处理</div>
    <div class="stat-num"><%= cDraft %></div>
    <div class="stat-hint">draft</div>
  </div>
  <div class="stat-card st-running">
    <div class="stat-label">进行中</div>
    <div class="stat-num"><%= cRunning %></div>
    <div class="stat-hint">running</div>
  </div>
  <div class="stat-card st-completed">
    <div class="stat-label">已完成</div>
    <div class="stat-num"><%= cDone %></div>
    <div class="stat-hint">completed</div>
  </div>
  <div class="stat-card st-overdue">
    <div class="stat-label">已逾期</div>
    <div class="stat-num"><%= cOverdue %></div>
    <div class="stat-hint">截关时间已过且未完成</div>
  </div>
</div>

<div class="biz-tabs" id="biz-tabs">
  <a class="biz-tab active" href="?biz=全部" data-biz="全部">全部</a>
  <a class="biz-tab" href="?biz=普通柜" data-biz="普通柜"><span class="dot"></span>普通柜</a>
  <a class="biz-tab" href="?biz=危险品柜" data-biz="危险品柜"><span class="dot"></span>危险品柜</a>
  <a class="biz-tab" href="?biz=国内海运" data-biz="国内海运"><span class="dot"></span>国内海运</a>
  <a class="biz-tab" href="?biz=国外海运" data-biz="国外海运"><span class="dot"></span>国外海运</a>
</div>

<div class="kanban-board">
<% for (String[] col : cols) {
     String colKey = col[0];
     String colName = col[1];
     int colCount = 0;
     for (Map<String,Object> t : tasks) {
       if (colKey.equals(ftCol(t, now))) colCount++;
     }
%>
  <section class="kanban-col" data-col="<%= colKey %>">
    <div class="kanban-col-header">
      <span><%= colName %></span>
      <span class="badge" data-col-count><%= colCount %></span>
    </div>
    <div class="col-items">
      <% if (colCount == 0) { %><div class="empty-state">暂无任务</div><% } %>
      <% for (Map<String,Object> t : tasks) {
           if (!colKey.equals(ftCol(t, now))) continue;
           String biz = ft.store.flow.FlowValues.bizName(String.valueOf(t.get("biz_type")));
           Date due = ftDate(t.get("si_cutoff"));
           boolean late = due != null && !"completed".equals(String.valueOf(t.get("status"))) && due.before(now);
           int total = ftInt(t.get("node_total"));
           int done = ftInt(t.get("node_done"));
           int pct = total > 0 ? (int) Math.round(done * 100.0 / total) : 0;
           String container = String.valueOf(t.get("mbl_no"));
           if (container == null || container.isEmpty() || "null".equals(container)) container = "—";
      %>
      <article class="task-card" data-biz="<%= ftEsc(biz) %>" data-status="<%= colKey %>"
               title="任务号 <%= ftEsc(t.get("instance_no")) %> · 业务类型 <%= ftEsc(biz) %> · 节点 <%= done %>/<%= total %>">
        <div class="tc-customer"><%= ftEsc(t.get("customer_name")) %></div>
        <div class="tc-container"><%= ftEsc(container) %></div>
        <div class="tc-meta">
          <span class="tc-deadline<%= late ? " urgent" : "" %>"><%= ftTime(t.get("si_cutoff")) %></span>
          <span class="tc-progress">
            <span><%= done %>/<%= total %></span>
            <span class="tc-progress-bar"><span class="tc-progress-fill" style="width:<%= pct %>%"></span></span>
          </span>
        </div>
        <span class="tc-type-tag" data-type="<%= ftBizKey(biz) %>"><%= ftEsc(biz) %></span>
      </article>
      <% } %>
    </div>
  </section>
<% } %>
</div>

<div class="section" id="reminders" style="margin-top:22px">
  <div class="section-head">
    <h2>提醒通知</h2>
    <span class="kv"><%= reminders.size() %> 条待办节点</span>
  </div>
  <div class="reminder-list">
    <% if (reminders.isEmpty()) { %>
      <div class="reminder-item rm-info"><div class="rm-main"><div class="kv">暂无提醒，所有节点都在计划内。</div></div></div>
    <% } %>
    <% for (Map<String,Object> r : reminders) {
         Object dueRaw = r.get("due_at") != null ? r.get("due_at") : r.get("si_cutoff");
         Date due = ftDate(dueRaw);
         String lvl = "info";
         String lvlText = "计划内";
         if (due != null) {
           long diff = due.getTime() - now.getTime();
           if (diff < 0) { lvl = "overdue"; lvlText = "已逾期"; }
           else if (diff <= 86400000L) { lvl = "critical"; lvlText = "24 小时内"; }
           else if (diff <= 259200000L) { lvl = "today"; lvlText = "72 小时内"; }
         }
         String biz = ft.store.flow.FlowValues.bizName(String.valueOf(r.get("biz_type")));
         String container = String.valueOf(r.get("container"));
         if (container == null || container.isEmpty() || "null".equals(container)) container = "—";
    %>
    <div class="reminder-item rm-<%= lvl %>">
      <div class="rm-main">
        <div class="rm-node"><%= ftEsc(r.get("node_name")) %></div>
        <div class="rm-sub"><%= ftEsc(r.get("customer_name")) %> · 柜号 <span class="mono"><%= ftEsc(container) %></span></div>
      </div>
      <div class="rm-side">
        <span class="tc-type-tag" data-type="<%= ftBizKey(biz) %>" style="margin-top:0"><%= ftEsc(biz) %></span>
        <span class="rm-due"><%= ftTime(dueRaw) %></span>
        <span class="rm-urgent"><%= lvlText %></span>
      </div>
    </div>
    <% } %>
  </div>
</div>

<div class="section" id="templates">
  <div class="section-head">
    <h2>流程模板</h2>
    <span class="kv">四种标准业务流程</span>
  </div>
  <div class="template-grid">
    <% if (tpl != null && tpl.length > 0) {
         for (int i = 0; i < tpl.length; i++) {
           String name = tpl[i] == null ? "" : tpl[i];
           String initial = name.isEmpty() ? "?" : name.substring(0, 1);
    %>
    <div class="template-card">
      <div class="tc-icon" data-type="<%= ftBizKey(name) %>"><%= ftEsc(initial) %></div>
      <div>
        <div class="tpl-name"><%= ftEsc(name) %></div>
        <div class="kv">标准流程节点见桌面端「流程模板」可编辑。</div>
      </div>
    </div>
    <%   }
       } else { %>
      <div class="empty-state">暂无流程模板</div>
    <% } %>
  </div>
</div>

<div class="section" id="create">
  <div class="card create-card">
    <h2>新建任务</h2>
    <p>创建任务请在桌面客户端「新建任务」页操作：选择客户、业务类型，填写柜号与截关时间后，系统会按流程模板自动生成节点与提醒。</p>
    <p class="kv" style="margin-bottom:0">Web 端用于查看与跟单，不提供创建表单，避免两端节点规则不一致。</p>
  </div>
</div>

<script>
(function () {
  var tabs = document.querySelectorAll('.biz-tab');
  if (!tabs.length) return;
  var current = '全部';

  function apply() {
    var cols = document.querySelectorAll('.kanban-col');
    for (var i = 0; i < cols.length; i++) {
      var cards = cols[i].querySelectorAll('.task-card');
      var shown = 0;
      for (var j = 0; j < cards.length; j++) {
        var match = current === '全部' || cards[j].getAttribute('data-biz') === current;
        cards[j].style.display = match ? '' : 'none';
        if (match) shown++;
      }
      var badge = cols[i].querySelector('[data-col-count]');
      if (badge) badge.textContent = shown;
      var empty = cols[i].querySelector('.empty-state');
      if (empty) empty.style.display = shown > 0 ? 'none' : '';
    }
  }

  function activate(el) {
    for (var k = 0; k < tabs.length; k++) {
      tabs[k].className = (tabs[k] === el) ? 'biz-tab active' : 'biz-tab';
    }
  }

  for (var n = 0; n < tabs.length; n++) {
    tabs[n].addEventListener('click', function (e) {
      e.preventDefault();
      current = this.getAttribute('data-biz') || '全部';
      activate(this);
      apply();
    });
  }
})();
</script>

<jsp:include page="/WEB-INF/views/footer.jsp"/>
