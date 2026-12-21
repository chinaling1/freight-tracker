package ft.web.servlet;  // 包声明：Web 层

import ft.service.app.DashboardService;  // 概览聚合应用服务（Model 层）
import ft.web.listener.OnlineSessionListener;  // 在线用户/会话统计
import ft.web.support.Web;  // 会话/Flash 工具

import ft.web.support.BaseServlet;  // Servlet 基类：forward/error

import java.io.IOException;  // 导入 IOException
import java.util.Map;  // 页面模型

import javax.servlet.ServletException;  // 导入 ServletException
import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse

/** 首页：概览 + 在线用户与数据库迁移状态（Controller 只取参并转发）。 */
public final class DashboardServlet extends BaseServlet {  // 首页控制器：调 DashboardService 渲染 dashboard.jsp

    private static final long serialVersionUID = 1L;  // 序列化版本号

    protected void doGet(HttpServletRequest req, HttpServletResponse res)  // 查：加载概览模型并转发
            throws ServletException, IOException {  // 声明容器/IO 异常
        try {  // 数据加载异常统一进 error 页
            Map<String, Object> m = DashboardService.overview(Web.companyId(req),  // 业务指标下沉 Service
                    OnlineSessionListener.onlineUsers(), OnlineSessionListener.onlineSessions());  // 在线数据来自 HTTP 会话监听
            m.put("flash", Web.takeFlash(req));  // 一次性提示（Controller 负责 Web 语义）
            req.setAttribute("m", m);  // 模型放入 request，供 JSP 只读渲染
            forward(req, res, "dashboard");  // 转发到 dashboard.jsp
        } catch (Exception e) {  // 数据加载异常
            e.printStackTrace();  // 保留原排障日志
            req.setAttribute("error", e.getMessage());  // 错误信息放入 request
            forward(req, res, "error");  // 转发到 error.jsp
        }  // 异常分支结束
    }  // 结束 doGet
}  // 结束首页 Servlet
