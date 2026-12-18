package ft.web.servlet;  // 包声明：Web 层

import ft.web.support.Web;

import ft.web.support.BaseServlet;

import java.io.IOException;  // 导入 IOException
import java.util.Map;  // 导入 Map

import javax.servlet.ServletException;  // 导入 ServletException
import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse

/** 流程看板 Web 页：展示任务、模板节点与提醒，数据与桌面端同源。 */
public class FlowServlet extends BaseServlet {  // 类：流程看板 Web 页（数据与桌面端同源）

    private static final long serialVersionUID = 1L;  // 序列化版本号

    @Override  // 覆写父类 doGet
    protected void doGet(HttpServletRequest req, HttpServletResponse res)  // 功能：加载任务/统计/提醒/模板后转发 flow.jsp
            throws ServletException, IOException {  // 声明容器/IO 异常
        try {  // 加载失败统一返回 JSON 错误
            String cid = companyId(req);  // 当前公司 id
            req.setAttribute("tasks", ft.store.flow.FlowBoardStore.tasks(cid, "全部", "全部"));  // 任务列表（全部业务/全部状态）
            req.setAttribute("counts", ft.store.flow.FlowBoardStore.counts(cid, "全部"));  // 看板四列统计
            req.setAttribute("reminders", ft.store.flow.FlowNodeStore.reminders(cid));  // 待提醒节点
            ft.store.flow.FlowTemplateStore.ensureTemplates(cid);  // 兜底：确保四套标准模板存在
            req.setAttribute("templates", ft.store.flow.FlowValues.BIZ_TYPES);  // 四种业务类型（页面下拉用）
            forward(req, res, "flow");  // 转发到 flow.jsp
        } catch (Exception e) {  // 加载异常
            e.printStackTrace();  // 打印堆栈
            fail(res, 500, "流程数据加载失败：" + e.getMessage());  // 返回 500 JSON 错误
        }  // 结束异常分支
    }  // doGet 结束

    private String companyId(HttpServletRequest req) {  // 功能：从会话取公司 id（未登录返回空串）
        Map<String, Object> u = Web.user(req);  // 取当前用户
        return u == null ? "" : String.valueOf(u.get("company_id"));  // null 安全地取 company_id
    }  // 结束 companyId
}  // 结束流程 Servlet
