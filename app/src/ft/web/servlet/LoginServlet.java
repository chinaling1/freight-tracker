package ft.web.servlet;  // 包声明：Web 层

import ft.web.support.Web;

import ft.web.support.BaseServlet;

import java.io.IOException;  // 导入 IOException
import java.util.HashSet;  // 导入 HashSet：权限集合实现
import java.util.LinkedHashMap;  // 导入 LinkedHashMap：登录用户信息
import java.util.Map;  // 导入 Map
import java.util.Set;  // 导入 Set：权限集合

import javax.servlet.ServletException;  // 导入 ServletException
import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse
import javax.servlet.http.HttpSession;  // 导入 HttpSession：会话

import ft.store.system.UserStore;  // 导入 UserStore：账号查询/登录计数
import ft.service.security.Password;  // 导入 Password：口令校验

/** 登录 / 登出（Session 状态管理）。 */
public final class LoginServlet extends BaseServlet {  // 类：登录与登出（Session 状态管理）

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
            Map<String, Object> u = UserStore.findByUsername(username);  // 查：按用户名取账号 → UserStore.findByUsername
            if (u == null) {  // 账号不存在
                Web.flash(req, "error", "用户名或口令错误");  // 统一提示，避免暴露用户名是否存在
                redirect(req, res, "/login");  // 回登录页
                return;  // 结束请求
            }  // 账号不存在分支结束
            if (!"active".equals(u.get("status"))) {  // 账号状态必须是 active
                Web.flash(req, "error", "账号状态异常：" + u.get("status"));  // 提示账号状态异常
                redirect(req, res, "/login");  // 回登录页
                return;  // 结束请求
            }  // 状态校验结束
            if (UserStore.isLocked(u)) {  // 是否处于锁定期
                Web.flash(req, "error", "连续登录失败次数过多，账号已锁定 15 分钟");  // 提示已锁定 15 分钟
                redirect(req, res, "/login");  // 回登录页
                return;  // 结束请求
            }  // 锁定校验结束
            if (!Password.verify(password, String.valueOf(u.get("password_hash")))) {  // 校验口令哈希
                UserStore.onLoginFailed(String.valueOf(u.get("id")));  // 改：失败计数 +1（5 次锁 15 分钟）
                Web.flash(req, "error", "用户名或口令错误");  // 提示用户名或口令错误
                redirect(req, res, "/login");  // 回登录页
                return;  // 结束请求
            }  // 口令校验结束

            UserStore.onLoginSuccess(String.valueOf(u.get("id")), Web.ip(req));  // 改：重置失败计数并记录登录时间/IP

            HttpSession old = req.getSession(false);  // 取旧会话（如有）
            if (old != null) old.invalidate();  // 销毁旧会话，防会话固定攻击
            HttpSession s = req.getSession(true);  // 创建新会话
            s.setMaxInactiveInterval(30 * 60);  // 会话 30 分钟无操作超时

            Map<String, Object> su = new LinkedHashMap<String, Object>();  // 登录用户信息（只放必要字段）
            su.put("id", u.get("id"));  // 用户 id
            su.put("company_id", u.get("company_id"));  // 所属公司 id
            su.put("username", u.get("username"));  // 登录名
            su.put("display_name", u.get("display_name"));  // 显示名
            s.setAttribute(Web.SESSION_USER, su);  // 会话：写入登录用户
            s.setAttribute(Web.SESSION_COMPANY, u.get("company_id"));  // 公司 id 单独写入会话，便于数据隔离

            Set<String> perms = new HashSet<String>();  // 权限集合
            perms.add("customer:read");  // 客户读权限
            perms.add("customer:write");  // 客户写权限
            perms.add("contact:read");  // 联系人读权限
            perms.add("contact:write");  // 联系人写权限
            if ("admin".equalsIgnoreCase(String.valueOf(u.get("username")))) {  // admin 账号额外拥有管理权限
                perms.add("system:manage");  // 系统管理权限
            }  // 管理员分支结束
            s.setAttribute(Web.SESSION_PERMS, perms);  // 会话：写入权限集合

            redirect(req, res, "/");  // 登录成功回首页
        } catch (Exception e) {  // 登录过程异常
            e.printStackTrace();  // 打印堆栈便于排查
            Web.flash(req, "error", "登录失败：" + e.getMessage());  // 提示登录失败原因
            redirect(req, res, "/login");  // 回登录页
        }  // 异常处理结束
    }  // doPost 结束
}  // 结束登录 Servlet
