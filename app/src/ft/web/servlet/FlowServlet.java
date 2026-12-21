package ft.web.servlet;  // 包声明：Web 层

import ft.service.app.FlowService;  // 流程编排服务（Model 层）
import ft.web.support.BaseServlet;  // Servlet 基类：forward/fail
import ft.web.support.Web;  // 会话工具

import java.io.IOException;  // 导入 IOException
import java.util.Map;  // 页面模型

import javax.servlet.ServletException;  // 导入 ServletException
import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse

/** 流程看板 Web 页 Controller：取公司 id → FlowService → 转发 flow.jsp。 */
public class FlowServlet extends BaseServlet {  // 看板控制器：业务下沉 FlowService

    private static final long serialVersionUID = 1L;  // 序列化版本号

    @Override  // 覆写父类 doGet
    protected void doGet(HttpServletRequest req, HttpServletResponse res)  // 查：加载页面模型
            throws ServletException, IOException {  // 声明容器/IO 异常
        try {  // 加载失败统一返回 JSON 错误
            Map<String, Object> data = FlowService.pageData(companyId(req));  // 统计/任务/提醒/模板下沉 Service
            req.setAttribute("tasks", data.get("tasks"));  // 任务列表（全部业务/全部状态）
            req.setAttribute("counts", data.get("counts"));  // 看板四列统计
            req.setAttribute("reminders", data.get("reminders"));  // 待提醒节点
            req.setAttribute("templates", data.get("templates"));  // 四种业务类型（页面下拉用）
            forward(req, res, "flow");  // 转发到 flow.jsp
        } catch (Exception e) {  // 加载异常
            e.printStackTrace();  // 保留排障日志
            fail(res, 500, "流程数据加载失败：" + e.getMessage());  // 返回 500 JSON 错误
        }  // 结束异常分支
    }  // doGet 结束

    private String companyId(HttpServletRequest req) {  // 功能：从会话取公司 id（未登录返回空串）
        Map<String, Object> u = Web.user(req);  // 取当前用户
        return u == null ? "" : String.valueOf(u.get("company_id"));  // null 安全地取 company_id
    }  // 结束 companyId
}  // 结束流程 Servlet
