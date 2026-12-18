package ft.web.filter;  // 包声明：Web 层

import ft.web.support.Web;

import java.io.IOException;  // 导入 IOException：重定向时可能抛出
import java.util.Set;  // 导入 Set：权限集合

import javax.servlet.Filter;  // 导入 Filter 接口
import javax.servlet.FilterChain;  // 导入 FilterChain：放行
import javax.servlet.FilterConfig;  // 导入 FilterConfig：初始化参数
import javax.servlet.ServletException;  // 导入 ServletException
import javax.servlet.ServletRequest;  // 导入 ServletRequest
import javax.servlet.ServletResponse;  // 导入 ServletResponse
import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse：302/403

/**
 * 权限拦截（Filter 实现，加分项）。
 *
 * 规则：
 *   1. 白名单路径（登录页、静态资源、健康检查）直接放行；
 *   2. 未登录 → 302 到 /login；
 *   3. 已登录但缺少所需权限（URL 以 /admin 开头需 system:manage）→ 403。
 */
public final class AuthFilter implements Filter {  // 类：登录态与权限拦截 Filter

    private static final String[] ALLOW = {  // 白名单：这些路径不校验登录
            "/login", "/login.jsp", "/logout", "/health", "/assets/", "/favicon.ico",  // 登录页/登出/健康检查/静态资源
            "/api/desktop"   // 桌面客户端 API：由 DesktopApiServlet 自己校验 Session
    };  // 白名单数组结束

    public void init(FilterConfig cfg) { }  // 初始化：无需参数

    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)  // 功能：白名单放行 → 未登录跳登录 → /admin 校验权限
            throws IOException, ServletException {  // 声明 IO/容器异常
        HttpServletRequest r = (HttpServletRequest) req;  // 强转为 HTTP 请求
        HttpServletResponse p = (HttpServletResponse) res;  // 强转为 HTTP 响应

        String path = r.getRequestURI();  // 取完整请求路径
        String ctx = r.getContextPath();  // 取上下文路径（可能为空串）
        if (ctx != null && !ctx.isEmpty() && path.startsWith(ctx)) path = path.substring(ctx.length());  // 去掉上下文前缀，得到站内路径

        for (String a : ALLOW) {  // 逐个比对白名单
            if (path.equals(a) || path.startsWith(a)) { chain.doFilter(req, res); return; }  // 命中白名单：直接放行并结束
        }  // 结束白名单循环

        if (Web.user(r) == null) {  // 未登录判断
            p.sendRedirect(r.getContextPath() + "/login");  // 302 跳转到登录页
            return;  // 已重定向，结束请求
        }  // 结束未登录分支

        if (path.startsWith("/admin")) {  // 管理页面需要管理权限
            Set<String> perms = Web.perms(r);  // 读当前用户权限集合
            if (!perms.contains("system:manage")) {  // 缺少 system:manage 则拒绝
                p.sendError(HttpServletResponse.SC_FORBIDDEN, "缺少 system:manage 权限");  // 返回 403 并给出原因
                return;  // 已返回 403，结束请求
            }  // 结束权限校验分支
        }  // 结束 /admin 分支
        chain.doFilter(req, res);  // 校验通过：放行到 Servlet
    }  // 结束 doFilter

    public void destroy() { }  // 销毁：无需清理
}  // 结束 AuthFilter
