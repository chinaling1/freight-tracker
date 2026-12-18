package ft.web.filter;  // 包声明：Web 层

import ft.web.support.Web;

import java.io.IOException;  // 导入 IOException：放行时可能抛出

import javax.servlet.Filter;  // 导入 Filter 接口
import javax.servlet.FilterChain;  // 导入 FilterChain：放行
import javax.servlet.FilterConfig;  // 导入 FilterConfig：初始化参数
import javax.servlet.ServletException;  // 导入 ServletException
import javax.servlet.ServletRequest;  // 导入 ServletRequest
import javax.servlet.ServletResponse;  // 导入 ServletResponse
import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse：设置安全响应头

/** 统一 UTF-8 编码，并关闭响应缓存。 */
public final class EncodingFilter implements Filter {  // 类：统一 UTF-8 编码 + 基础安全响应头

    public void init(FilterConfig cfg) { }  // 初始化：无需参数

    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)  // 功能：设置请求/响应编码与安全头后放行
            throws IOException, ServletException {  // 声明 IO/容器异常
        req.setCharacterEncoding("UTF-8");  // 请求体按 UTF-8 解析，中文表单不乱码
        res.setCharacterEncoding("UTF-8");  // 响应体按 UTF-8 输出
        if (res instanceof HttpServletResponse) {  // 只有 HTTP 响应才设置响应头
            HttpServletResponse p = (HttpServletResponse) res;  // 强转为 HTTP 响应
            p.setHeader("X-Content-Type-Options", "nosniff");  // 禁止浏览器猜测 MIME 类型
            p.setHeader("X-Frame-Options", "SAMEORIGIN");  // 禁止被第三方站点 iframe 嵌套
            p.setHeader("Referrer-Policy", "same-origin");  // 同源请求才发送 Referer
            // 纵深防御：限制脚本来源并禁止被第三方页面嵌套。
            // 现有页面样式为内联 <style>，故 style-src 保留 'unsafe-inline'。
            p.setHeader("Content-Security-Policy",  // 内容安全策略：限制资源来源
                    "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "  // 默认/脚本只允许同源
                    + "img-src 'self' data:; frame-ancestors 'self'; base-uri 'self'");  // 图片允许 data:；禁止被嵌套；限制 base 标签
        }  // 结束安全响应头分支
        chain.doFilter(req, res);  // 放行到后续 Filter / Servlet
    }  // 结束 doFilter

    public void destroy() { }  // 销毁：无需清理
}  // 结束 EncodingFilter
