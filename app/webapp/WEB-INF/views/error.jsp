<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<jsp:include page="/WEB-INF/views/header.jsp"/>
<div class="card">
  <h1>出错了</h1>
  <p>请求无法完成，请稍后重试或联系管理员。详细原因已记录到系统日志。</p>
  <p><a class="btn ghost" href="<%= request.getContextPath() %>/">返回首页</a></p>
</div>
<jsp:include page="/WEB-INF/views/footer.jsp"/>
