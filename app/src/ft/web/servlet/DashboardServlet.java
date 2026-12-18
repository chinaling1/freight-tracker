package ft.web.servlet;  // 包声明：Web 层

import ft.web.listener.OnlineSessionListener;

import ft.web.support.Web;

import ft.web.support.BaseServlet;

import java.io.IOException;  // 导入 IOException
import java.util.LinkedHashMap;  // 导入 LinkedHashMap：有序页面模型
import java.util.Map;  // 导入 Map

import javax.servlet.ServletException;  // 导入 ServletException
import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse

import ft.app.Config;  // 导入 Config：版本号
import ft.store.customer.CustomerStore;  // 导入 CustomerStore：客户总数
import ft.store.system.UserStore;  // 导入 UserStore：用户总数
import ft.db.Db;  // 导入 Db：直接 SQL 统计联系人
import ft.db.Migrator;  // 导入 Migrator：已应用迁移

/** 首页：概览 + 在线用户与数据库迁移状态。 */
public final class DashboardServlet extends BaseServlet {  // 类：首页概览（客户/联系人/用户/在线数/数据库结构）

    private static final long serialVersionUID = 1L;  // 序列化版本号

    protected void doGet(HttpServletRequest req, HttpServletResponse res)  // 功能：汇总首页所有指标并转发 dashboard.jsp
            throws ServletException, IOException {  // 声明容器/IO 异常
        try {  // 数据加载异常统一进 error 页
            String cid = Web.companyId(req);  // 当前公司 id（数据隔离）
            Map<String, Object> m = new LinkedHashMap<String, Object>();  // 页面模型
            m.put("title", title());  // 页面标题
            m.put("version", Config.VERSION);  // 应用版本
            m.put("customers", CustomerStore.count(cid, null));  // 客户总数
            m.put("contacts", Db.queryInt("SELECT COUNT(*) FROM core.customer_contacts WHERE deleted_at IS NULL"));  // 联系人总数（直接 SQL 统计）
            m.put("users", UserStore.countUsers());  // 系统用户数
            m.put("schema", Migrator.applied());  // 已应用的迁移版本
            m.put("online", OnlineSessionListener.onlineUsers());  // 当前在线用户数
            m.put("sessions", OnlineSessionListener.onlineSessions());  // 当前在线会话数
            m.put("flash", Web.takeFlash(req));  // 取出一次性提示（读完即删）
            req.setAttribute("m", m);  // 模型放入 request
            forward(req, res, "dashboard");  // 转发到 dashboard.jsp
        } catch (Exception e) {  // 数据加载异常
            e.printStackTrace();  // 打印堆栈
            req.setAttribute("error", e.getMessage());  // 错误信息放入 request
            forward(req, res, "error");  // 转发到 error.jsp
        }  // 异常分支结束
    }  // 结束 doGet
}  // 结束首页 Servlet
