package ft.web.support;  // 包声明：Web 层

import java.io.IOException;  // 导入 IOException
import java.util.LinkedHashMap;  // 导入 LinkedHashMap：有序结果 Map
import java.util.Map;  // 导入 Map

import javax.servlet.ServletException;  // 导入 ServletException
import javax.servlet.http.HttpServlet;  // 导入 HttpServlet：Servlet 基类
import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse

import ft.app.Config;  // 导入 Config：页面标题

/** Servlet 基类：统一 JSP 转发、JSON 输出与异常处理。 */
public abstract class BaseServlet extends HttpServlet {  // 抽象基类：统一 JSP 转发、JSON 输出与异常处理

    private static final long serialVersionUID = 1L;  // 序列化版本号

    protected void forward(HttpServletRequest req, HttpServletResponse res, String view)  // 功能：转发到 /WEB-INF/views/<view>.jsp（URL 不变）
            throws ServletException, IOException {  // 声明容器/IO 异常
        req.getRequestDispatcher("/WEB-INF/views/" + view + ".jsp").forward(req, res);  // 内部转发，浏览器地址保持不变
    }  // 结束 forward

    protected void redirect(HttpServletRequest req, HttpServletResponse res, String path) throws IOException {  // 功能：302 跳转，自动补上下文路径
        res.sendRedirect(req.getContextPath() + path);  // 发送重定向
    }  // 结束 redirect

    protected void json(HttpServletResponse res, Map<String, Object> m) throws IOException {  // 功能：输出 JSON 响应（UTF-8）
        res.setContentType("application/json; charset=UTF-8");  // 响应类型 application/json
        // 用递归序列化：Map/List 必须输出真正的 JSON 结构，
        // 否则桌面客户端拿到的会是 Java toString（形如 [{id=..., name=...}]）而无法解析。
        res.getWriter().write(ft.util.Json.write(m));  // 递归序列化 Map/List，保证桌面端能解析
    }  // 结束 json

    protected void ok(HttpServletResponse res, String note) throws IOException {  // 功能：输出 {ok:true, note?}
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        if (note != null) m.put("note", note);  // 可选提示信息
        json(res, m);  // 统一输出
    }  // 结束 ok

    protected void fail(HttpServletResponse res, int status, String err) throws IOException {  // 功能：输出 {ok:false, err} 并设置 HTTP 状态码
        res.setStatus(status);  // 设置状态码
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", false);  // 失败标记
        m.put("err", err);  // 错误信息
        json(res, m);  // 统一输出
    }  // 结束 fail

    /** 统一异常处理：业务异常 400，系统异常 500 并记录。 */
    protected void handle(HttpServletRequest req, HttpServletResponse res, HttpServletRequest r, Action a)  // 功能：统一执行业务动作，业务异常 400 语义、系统异常记日志
            throws IOException {  // 只抛 IO 异常
        try {  // 开始执行
            a.run();  // 运行业务动作
        } catch (IllegalArgumentException e) {  // 业务校验失败
            Web.flash(req, "error", e.getMessage());  // 写一次性错误提示
            redirect(req, res, backTo(req));  // 回到来源页
        } catch (Exception e) {  // 系统异常
            e.printStackTrace();  // 打印堆栈便于排查
            Web.flash(req, "error", "操作失败：" + e.getMessage());  // 提示操作失败
            redirect(req, res, backTo(req));  // 回到来源页
        }  // 结束系统异常分支
    }  // 结束 handle

    /** 只接受本站相对路径，防止 Referer 被构造成外部 URL 形成开放重定向。 */
    protected String backTo(HttpServletRequest req) {  // 功能：安全取回来路（只允许本站路径，防开放重定向）
        String ref = req.getHeader("Referer");  // 读 Referer
        if (ref == null) return "/";  // 没有来源回首页
        try {  // 解析失败一律回首页
            java.net.URI u = new java.net.URI(ref);  // 解析 Referer
            String host = u.getHost();  // 取主机名
            boolean local = host == null || "127.0.0.1".equals(host)  // 只允许本机地址或相对地址
                    || "localhost".equals(host) || "[::1]".equals(host);  // localhost / IPv6 回环
            if (!local) return "/";  // 外部地址一律回首页
            String path = u.getPath();  // 取路径部分
            if (path == null || !path.startsWith("/")) return "/";  // 路径非法则回首页
            String ctx = req.getContextPath();  // 取上下文路径
            if (ctx != null && !ctx.isEmpty()) {  // 存在上下文路径时校验前缀
                if (!path.startsWith(ctx + "/") && !path.equals(ctx)) return "/";  // 不在本站范围内则回首页
                path = path.substring(ctx.length());  // 去掉上下文前缀
            }  // 结束上下文前缀处理
            // 禁止 "//evil.com" 这类协议相对 URL
            if (path.startsWith("//")) return "/";
            return path.isEmpty() ? "/" : path;  // 返回站内相对路径
        } catch (Exception e) {  // 解析异常
            return "/";  // 异常时回首页
        }  // 结束 backTo 异常分支
    }  // 结束 backTo

    protected String title() { return Config.get("ui.title", Config.APP_NAME); }  // 功能：页面标题（配置优先，缺省用应用名）

    public interface Action { void run() throws Exception; }  // 业务动作回调接口：允许抛受检异常
}  // 结束基类
