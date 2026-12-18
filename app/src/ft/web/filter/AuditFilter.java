package ft.web.filter;  // 包声明：Web 层

import ft.web.support.Web;

import java.io.File;  // 导入 File：日志目录/文件
import java.io.FileWriter;  // 导入 FileWriter：追加写文件
import java.io.PrintWriter;  // 导入 PrintWriter：按行输出
import java.text.SimpleDateFormat;  // 导入 SimpleDateFormat：日期格式
import java.util.Date;  // 导入 Date：当前时间

import javax.servlet.Filter;  // 导入 Filter 接口
import javax.servlet.FilterChain;  // 导入 FilterChain：放行请求
import javax.servlet.FilterConfig;  // 导入 FilterConfig：初始化参数
import javax.servlet.ServletException;  // 导入 ServletException
import javax.servlet.ServletRequest;  // 导入 ServletRequest
import javax.servlet.ServletResponse;  // 导入 ServletResponse
import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest：取 URI/方法
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse：取状态码

import ft.app.Config;  // 导入 Config：定位 %APPDATA% 目录

/**
 * 访问日志侦听（Filter 实现）：记录每个请求的耗时、状态与用户。
 * 日志写入 %APPDATA%\FreightTracker\logs\access.log，按天轮转。
 */
public final class AuditFilter implements Filter {  // 类：访问日志 Filter，记录耗时/状态/用户/IP

    private static final SimpleDateFormat DAY = new SimpleDateFormat("yyyyMMdd");  // 日期格式：用于按天生成日志文件名
    private static final SimpleDateFormat TS = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");  // 时间戳格式：每条日志的行首时间
    private File logDir;  // 日志目录：%APPDATA%/FreightTracker/logs

    public void init(FilterConfig cfg) throws ServletException {  // 功能：初始化日志目录
        logDir = new File(Config.home(), "logs");  // 拼出 logs 目录
        if (!logDir.exists() && !logDir.mkdirs()) throw new ServletException("cannot create " + logDir);  // 目录不存在则创建；失败让容器启动报错
    }  // 结束 init

    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)  // 功能：包裹请求，统计耗时后写访问日志
            throws java.io.IOException, ServletException {  // 声明 IO/容器异常
        HttpServletRequest r = (HttpServletRequest) req;  // 强转为 HTTP 请求
        HttpServletResponse p = (HttpServletResponse) res;  // 强转为 HTTP 响应
        long t0 = System.currentTimeMillis();  // 记录起始时间戳
        String user = Web.userId(r);  // 提前取用户 id（业务放行后 Session 可能变化）
        try {  // 开始放行请求
            chain.doFilter(req, res);  // 交给后续 Filter / Servlet 处理
        } finally {  // 无论成功或异常都要写日志
            long ms = System.currentTimeMillis() - t0;  // 计算本次请求耗时（毫秒）
            write(r, p, user, ms);  // 落一行访问日志
        }  // 结束 finally（日志必定写入）
    }  // 结束 doFilter

    private synchronized void write(HttpServletRequest r, HttpServletResponse p, String user, long ms) {  // 功能：同步追加一行日志（synchronized 防并发串行）
        try {  // 日志异常不影响业务
            File f = new File(logDir, "access-" + DAY.format(new Date()) + ".log");  // 当天文件：access-yyyyMMdd.log
            try (PrintWriter w = new PrintWriter(new FileWriter(f, true))) {  // 追加模式打开，自动关闭
                w.println(TS.format(new Date())  // 行首：时间戳
                        + " " + r.getMethod()  // HTTP 方法
                        + " " + r.getRequestURI()  // 请求路径
                        + (r.getQueryString() == null ? "" : "?" + r.getQueryString())  // 查询串；无则空
                        + " status=" + p.getStatus()  // 响应状态码
                        + " ms=" + ms  // 耗时毫秒
                        + " user=" + (user == null ? "-" : user)  // 用户 id；匿名用 -
                        + " ip=" + Web.ip(r));  // 客户端 IP
            }  // 结束日志写入 try
        } catch (Exception ignore) {  // 吞掉异常：日志失败不算业务失败
            // 日志失败不影响业务
        }  // 结束异常捕获
    }  // 结束 write

    public void destroy() { }  // 生命周期结束：无资源需释放
}  // 结束 AuditFilter
