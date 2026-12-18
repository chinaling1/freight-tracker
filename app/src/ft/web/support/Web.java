package ft.web.support;  // 包声明：Web 层通用工具

import java.util.HashSet;  // 导入 HashSet：用于返回空权限集合
import java.util.Set;  // 导入 Set：权限集合类型

import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest：读取参数/Session
import javax.servlet.http.HttpSession;  // 导入 HttpSession：会话对象

import ft.app.Config;  // 导入 Config：读取默认公司配置

/** 会话与权限小工具。 */
public final class Web {  // 类：Session、权限、参数、IP、Flash 的静态工具

    public static final String SESSION_USER = "ft.user";  // Session 键：登录用户 Map
    public static final String SESSION_PERMS = "ft.perms";  // Session 键：权限集合
    public static final String SESSION_COMPANY = "ft.company";  // Session 键：公司 id（数据隔离键）

    private Web() {}  // 工具类禁止实例化

    @SuppressWarnings("unchecked")  // 抑制泛型强转警告
    public static java.util.Map<String, Object> user(HttpServletRequest req) {  // 功能：取当前登录用户；未登录返回 null
        HttpSession s = req.getSession(false);  // 不新建会话，拿不到说明未登录
        if (s == null) return null;  // 无会话直接返回 null
        Object o = s.getAttribute(SESSION_USER);  // 从 Session 读用户对象
        return o instanceof java.util.Map ? (java.util.Map<String, Object>) o : null;  // 类型匹配才返回，否则按未登录处理
    }  // 结束 user

    @SuppressWarnings("unchecked")  // 抑制泛型强转警告
    public static Set<String> perms(HttpServletRequest req) {  // 功能：取当前用户权限集合
        HttpSession s = req.getSession(false);  // 不新建会话
        if (s == null) return new HashSet<String>();  // 无会话返回空集合（最小权限）
        Object o = s.getAttribute(SESSION_PERMS);  // 读权限集合对象
        return o instanceof Set ? (Set<String>) o : new HashSet<String>();  // 强转为 Set；类型不符时回退空集合
    }  // 结束 perms

    public static String userId(HttpServletRequest req) {  // 功能：取当前用户 id；未登录返回 null
        java.util.Map<String, Object> u = user(req);  // 复用 user() 取用户
        return u == null ? null : String.valueOf(u.get("id"));  // null 安全地取 id 字段
    }  // 结束 userId

    public static String companyId(HttpServletRequest req) {  // 功能：取公司 id（列表/写入都按它隔离）
        java.util.Map<String, Object> u = user(req);  // 取登录用户
        if (u != null) return String.valueOf(u.get("company_id"));  // 已登录：使用用户所属公司
        return Config.get("company.id", "01COMPANY00000000000000001");  // 未登录：回退配置文件里的默认公司
    }  // 结束 companyId

    public static String ip(HttpServletRequest req) {  // 功能：取客户端 IP（兼容反向代理）
        String x = req.getHeader("X-Forwarded-For");  // 优先读 X-Forwarded-For
        if (x != null && !x.isEmpty()) return x.split(",")[0].trim();  // 取第一个地址并去空格
        return req.getRemoteAddr();  // 无代理头时用 socket 地址
    }  // 结束 ip

    public static String param(HttpServletRequest req, String k, String def) {  // 功能：读请求参数；空值回退默认值
        String v = req.getParameter(k);  // 读取原始参数
        return (v == null || v.isEmpty()) ? def : v.trim();  // null/空串→默认值，否则去首尾空格
    }  // 结束 param

    public static int paramInt(HttpServletRequest req, String k, int def) {  // 功能：读整数参数；非法值回退默认值
        try { return Integer.parseInt(req.getParameter(k)); } catch (Exception e) { return def; }  // 解析失败不抛错，直接用默认值
    }  // 结束 paramInt

    public static void flash(HttpServletRequest req, String type, String msg) {  // 功能：写一次性提示（type|msg）
        req.getSession().setAttribute("ft.flash", type + "|" + msg);  // 存进 Session，读取后立即删除
    }  // 结束 flash

    public static String[] takeFlash(HttpServletRequest req) {  // 功能：取出并清除一次性提示
        HttpSession s = req.getSession(false);  // 不新建会话
        if (s == null) return null;  // 无会话说明没有提示
        Object o = s.getAttribute("ft.flash");  // 读提示字符串
        if (o == null) return null;  // 没有提示则返回 null
        s.removeAttribute("ft.flash");  // 读完立刻删除，保证只显示一次
        String v = String.valueOf(o);  // 转成字符串
        int i = v.indexOf('|');  // 按首个 | 拆出类型与内容
        return i < 0 ? new String[] { "info", v } : new String[] { v.substring(0, i), v.substring(i + 1) };  // 无分隔符时按 info 类型处理
    }  // 结束 takeFlash
}  // 结束 Web 工具类
