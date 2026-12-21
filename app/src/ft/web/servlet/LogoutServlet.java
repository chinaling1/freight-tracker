package ft.web.servlet;  // 包声明：Web 层

import ft.web.support.BaseServlet;  // Servlet 基类：redirect

import java.io.IOException;  // 导入 IOException

import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse
import javax.servlet.http.HttpSession;  // 导入 HttpSession：待销毁的会话

/**
 * 登出 Controller。
 *
 * <p>仅销毁 HTTP Session（Web 层语义），无数据库/领域规则可下沉，
 * 因此不需要调用 Service；与桌面端 {@code op=logout} 的会话处理保持一致。</p>
 */
public final class LogoutServlet extends BaseServlet {  // 登出控制器：只处理 Session

    private static final long serialVersionUID = 1L;  // 序列化版本号

    protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {  // 功能：GET 登出（销毁会话后回登录页）
        HttpSession s = req.getSession(false);  // 取现有会话
        if (s != null) s.invalidate();  // 存在则销毁
        redirect(req, res, "/login");  // 302 回登录页
    }  // 结束 doGet

    protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {  // 功能：POST 登出（表单提交兼容）
        doGet(req, res);  // 复用 GET 逻辑
    }  // 结束 doPost
}  // 结束登出 Servlet
