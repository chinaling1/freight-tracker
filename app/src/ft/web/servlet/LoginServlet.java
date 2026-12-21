package ft.web.servlet;  // 包声明：Web 层

import ft.service.app.SystemService;  // 登录校验与权限编排（Model 层）
import ft.web.support.Web;  // 会话/参数/Flash 工具
import ft.web.support.BaseServlet;  // Servlet 基类

import java.io.IOException;  // 导入 IOException
import java.util.LinkedHashMap;  // 登录用户信息
import java.util.Map;  // Map 类型
import java.util.Set;  // 权限集合

import javax.servlet.ServletException;  // 导入 ServletException
import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse
import javax.servlet.http.HttpSession;  // 导入 HttpSession：会话

/** 登录 Controller：口令校验下沉 SystemService，Controller 只管理 Session 与跳转。 */
public final class LoginServlet extends BaseServlet {  // 登录控制器：不直接访问 Store/Password

    private static final long serialVersionUID = 1L;  // 序列化版本号

    protected void doGet(HttpServletRequest req, HttpServletResponse res)  // 功能：GET /login 显示登录页
            throws ServletException, IOException {  // 声明容器/IO 异常
        req.setAttribute("title", title());  // 页面标题
        forward(req, res, "login");  // 转发到 login.jsp
    }  // 结束 doGet

    protected void doPost(HttpServletRequest req, HttpServletResponse res)  // 查改：登录入口（POST /login）
            throws ServletException, IOException {  // 声明容器/IO 异常
        String username = Web.param(req, "username", "");  // 读用户名
        String password = req.getParameter("password");  // 读口令（保留原样，不 trim）
        if (username.isEmpty() || password == null || password.isEmpty()) {  // 用户名或口令为空
            Web.flash(req, "error", "请输入用户名与口令");  // 提示必填
            redirect(req, res, "/login");  // 回登录页
            return;  // 结束请求
        }  // 必填校验结束
        try {  // 开始登录流程
            Map<String, Object> r = SystemService.login(username, password, Web.ip(req));  // 校验下沉 Service
            String code = String.valueOf(r.get("result"));  // ok/bad/status/locked
            if ("bad".equals(code)) {  // 凭据错误
                Web.flash(req, "error", "用户名或口令错误");  // 统一提示，避免暴露用户名是否存在
                redirect(req, res, "/login"); return;  // 回登录页
            }  // 凭据分支结束
            if ("status".equals(code)) {  // 账号状态异常
                Web.flash(req, "error", "账号状态异常：" + r.get("status"));  // 原样回传状态
                redirect(req, res, "/login"); return;  // 回登录页
            }  // 状态分支结束
            if ("locked".equals(code)) {  // 锁定期
                Web.flash(req, "error", "连续登录失败次数过多，账号已锁定 15 分钟");  // 原提示不变
                redirect(req, res, "/login"); return;  // 回登录页
            }  // 锁定分支结束

            HttpSession old = req.getSession(false);  // 取旧会话（如有）
            if (old != null) old.invalidate();  // 销毁旧会话，防会话固定攻击
            HttpSession s = req.getSession(true);  // 创建新会话
            s.setMaxInactiveInterval(30 * 60);  // 会话 30 分钟无操作超时
            @SuppressWarnings("unchecked")  // Service 返回 Map<String,Object>，强转安全
            Map<String, Object> su = (Map<String, Object>) r.get("user");  // 仅含必要字段
            s.setAttribute(Web.SESSION_USER, su);  // 会话：写入登录用户
            s.setAttribute(Web.SESSION_COMPANY, su.get("company_id"));  // 公司 id 单独写入，便于数据隔离
            Set<String> perms = SystemService.permissions(String.valueOf(r.get("storedUsername")));  // 按库内登录名授权
            s.setAttribute(Web.SESSION_PERMS, perms);  // 会话：写入权限集合
            redirect(req, res, "/");  // 登录成功回首页
        } catch (Exception e) {  // 登录过程异常
            e.printStackTrace();  // 打印堆栈便于排查
            Web.flash(req, "error", "登录失败：" + e.getMessage());  // 提示登录失败原因
            redirect(req, res, "/login");  // 回登录页
        }  // 异常处理结束
    }  // doPost 结束
}  // 结束登录 Servlet
