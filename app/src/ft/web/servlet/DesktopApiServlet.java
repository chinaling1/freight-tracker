package ft.web.servlet;  // 包声明：Web 层

import ft.service.app.CustomerService;  // 客户编排
import ft.service.app.ContactService;  // 联系人编排
import ft.service.app.DashboardService;  // 概览编排
import ft.service.app.FlowService;  // 流程编排
import ft.service.app.SystemService;  // 登录/字典/配置/权限编排
import ft.store.flow.FlowValues;  // 业务类型默认值
import ft.web.listener.OnlineSessionListener;  // 在线统计（HTTP 会话语义）
import ft.web.support.BaseServlet;  // JSON 输出基类
import ft.web.support.Web;  // 取参/会话工具

import java.io.IOException;  // 导入 IOException
import java.util.LinkedHashMap;  // 有序结果 Map
import java.util.Map;  // 结果类型

import javax.servlet.ServletException;  // 导入 ServletException
import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse
import javax.servlet.http.HttpSession;  // 导入 HttpSession

/**
 * 桌面客户端 JSON API Controller（Swing ↔ Servlet/JDBC/Session 的桥）。
 *
 * <p><b>职责</b>：只做取参、CSRF/GET 白名单校验、调用应用服务、输出 JSON；
 * 所有业务规则已下沉至 {@code ft.service.app.*}，本类不访问任何 Store/Db。</p>
 *
 * <p><b>与其他层的关系</b>：界面是 Swing 原生窗口（见 ft.app.ui.DesktopApp），
 * 数据仍经 Servlet + JDBC + Session 处理，完整保留课程要求的 Servlet/JDBC/Filter/Listener/Session；
 * 登录沿用 Web 端同一份 Session 语义（Web.SESSION_USER / PERMS）。</p>
 *
 * <p><b>调用链</b>：POST /api/desktop?op=xxx → doPost（同源校验）→ execute →
 * DashboardService/CustomerService/ContactService/FlowService/SystemService → json()。</p>
 */
public final class DesktopApiServlet extends BaseServlet {  // 桌面 API 控制器：薄 Controller

    private static final long serialVersionUID = 1L;  // 序列化版本号

    @Override  // 覆写父类 doPost
    protected void doPost(HttpServletRequest req, HttpServletResponse res)  // 功能：POST 统一入口
            throws ServletException, IOException {  // 声明容器/IO 异常
        String op = Web.param(req, "op", "");  // 取操作名
        // CSRF 纵深防御：所有写操作必须来自同源请求。桌面客户端不发送 Origin/Referer，
        // 因此这里对"缺失"放行、对"存在但跨域"拒绝——既挡浏览器跨站触发，又不影响桌面端。
        if (isWriteOp(op) && !isSameOrigin(req)) {  // 写操作同源校验
            fail(res, 403, "跨站请求被拒绝"); return;  // 拒绝跨域
        }  // 同源校验结束
        try {  // 统一异常处理
            json(res, execute(req, op));  // 调 Service 并输出 JSON
        } catch (ApiException e) {  // 需要指定 HTTP 状态的业务失败
            fail(res, e.status, e.getMessage());  // 401/403 等
        } catch (IllegalArgumentException e) {  // 业务校验异常
            fail(res, 400, e.getMessage());  // 400
        } catch (IllegalStateException e) {  // 状态冲突（如乐观锁）
            fail(res, 409, e.getMessage());  // 409，不打堆栈
        } catch (Exception e) {  // 系统异常
            // 不回显 e.getMessage()（可能含 SQL/路径），也不打完整堆栈到日志
            System.err.println("[api] 系统异常 op=" + op + " type=" + e.getClass().getSimpleName());
            fail(res, 500, "服务器内部错误，请稍后重试或联系管理员");  // 500
        }  // 异常处理结束
    }  // doPost 结束

    /** GET 只允许只读操作：此前 doGet 直接转 doPost，导致 img 标签可静默删除数据（CSRF 高危）。 */
    @Override  // 覆写父类 doGet
    protected void doGet(HttpServletRequest req, HttpServletResponse res)  // 功能：GET 只读入口
            throws ServletException, IOException {  // 声明容器/IO 异常
        String op = Web.param(req, "op", "");  // 取操作名
        if (isWriteOp(op) || "login".equals(op) || "logout".equals(op)) {  // 写操作/登录/登出禁止 GET
            fail(res, 405, "该操作必须使用 POST"); return;  // 405
        }  // GET 白名单结束
        try {  // 统一异常处理
            json(res, execute(req, op));  // 调 Service 并输出 JSON
        } catch (ApiException e) {  // 指定状态失败
            fail(res, e.status, e.getMessage());  // 401/403
        } catch (IllegalArgumentException e) {  // 业务校验
            fail(res, 400, e.getMessage());  // 400
        } catch (IllegalStateException e) {  // 状态冲突
            fail(res, 409, e.getMessage());  // 409
        } catch (Exception e) {  // 系统异常
            System.err.println("[api] 系统异常(GET) op=" + op + " type=" + e.getClass().getSimpleName());
            fail(res, 500, "服务器内部错误，请稍后重试或联系管理员");  // 500
        }  // 异常处理结束
    }  // doGet 结束

    /** op 分发：登录/登出无需会话，其余接口先校验会话，再按 op 调对应 Service。 */
    private Map<String, Object> execute(HttpServletRequest req, String op) throws Exception {  // 分发：取参→调 Service
        if ("login".equals(op)) return login(req);  // 登录（无需会话）
        if ("logout".equals(op)) return logout(req);  // 登出（无需会话）
        if (Web.user(req) == null) throw new ApiException(401, "未登录或会话已过期");  // 其余需登录
        String cid = companyId(req);  // 公司 id（数据隔离）
        String uid = userId(req);  // 操作人 id

        if ("whoami".equals(op)) return SystemService.whoami(Web.user(req), Web.perms(req));  // 当前身份
        if ("dashboard".equals(op)) return DashboardService.overview(cid,  // 概览
                OnlineSessionListener.onlineUsers(), OnlineSessionListener.onlineSessions());  // 在线统计
        if ("customer_list".equals(op)) return CustomerService.list(cid, p(req, "kw", null),  // 客户列表
                pi(req, "offset", 0), pi(req, "limit", 100));  // 分页
        if ("customer_save".equals(op)) return customerSave(req, cid, uid);  // 客户保存
        if ("customer_delete".equals(op)) {  // 客户软删除
            CustomerService.softDelete(p(req, "id", ""), uid); return note("已删除");  // 落库
        }  // 客户删除结束
        if ("contact_list".equals(op)) return ContactService.list(cid, p(req, "customer_id", null),  // 联系人列表
                pi(req, "offset", 0), pi(req, "limit", 100));  // 分页
        if ("contact_save".equals(op)) return contactSave(req, cid, uid);  // 联系人保存
        if ("contact_delete".equals(op)) {  // 联系人软删除
            ContactService.softDelete(p(req, "id", ""), uid); return note("已删除");  // 落库
        }  // 联系人删除结束
        if ("dictionaries".equals(op)) return SystemService.dictionaries(cid);  // 字典
        if ("config".equals(op)) return SystemService.config();  // 桌面配置

        if ("flow_summary".equals(op)) return FlowService.summary(cid, p(req, "biz", "全部"));  // 看板统计
        if ("flow_templates".equals(op)) return FlowService.templates(cid);  // 模板与节点
        if ("flow_tasks".equals(op)) return FlowService.tasks(cid, p(req, "biz", "全部"),  // 任务列表
                p(req, "status", "全部"));  // 状态筛选
        if ("flow_task_create".equals(op)) return FlowService.createTask(cid,  // 创建任务
                params(req, "customer_id", "customer_name", "biz", "container", "cutoff", "start_date", "remark"), uid);
        if ("flow_task_update".equals(op)) {  // 编辑任务
            FlowService.updateTask(cid, p(req, "id", ""),  // 任务 id
                    params(req, "customer_id", "customer_name", "container", "cutoff", "biz", "start_date"), uid);
            return ok();  // 成功
        }  // 编辑任务结束
        if ("flow_task_nodes".equals(op)) return FlowService.nodes(cid, p(req, "id", ""));  // 节点清单
        if ("flow_node_set".equals(op)) {  // 节点状态
            FlowService.setNodeStatus(cid, p(req, "node_id", ""), p(req, "status", "DONE"), uid);
            return ok();  // 成功
        }  // 节点状态结束
        if ("flow_node_plan".equals(op)) {  // 节点改期
            FlowService.rescheduleNode(cid, p(req, "node_id", ""), p(req, "planned_at", ""), uid);
            return ok();  // 成功
        }  // 节点改期结束
        if ("flow_customers".equals(op)) return FlowService.customers(cid, p(req, "kw", null));  // 客户联想
        if ("flow_reminders".equals(op)) return FlowService.reminders(cid, p(req, "urgency", ""));  // 提醒列表
        if ("flow_snooze".equals(op)) {  // 稍后提醒
            FlowService.snooze(cid, p(req, "node_id", ""), pi(req, "minutes", 30));
            return note("已设置稍后提醒");  // 提示
        }  // 稍后提醒结束
        if ("flow_notification_read".equals(op)) {  // 通知已读（兼容 notification_id / id）
            FlowService.notificationRead(cid, p(req, "notification_id", p(req, "id", "")));
            return note("已标记为已读");  // 提示
        }  // 已读结束
        if ("flow_reminder_scan".equals(op)) return FlowService.scanReminders(cid);  // 提醒扫描

        if ("flow_tpl_node_add".equals(op)) {  // 模板节点新增
            String reminder = p(req, "reminder", "1");  // 提醒开关
            boolean on = !"0".equals(reminder) && !"false".equalsIgnoreCase(reminder);  // 显式 0/false 关闭
            FlowService.tplNodeAdd(cid, p(req, "biz", FlowValues.BIZ_TYPES[0]), p(req, "name", ""),
                    pi(req, "offset_hours", 24), on, uid);  // 落库
            return note("节点已新增");  // 提示
        }  // 模板节点新增结束
        if ("flow_tpl_node_update".equals(op)) {  // 模板节点编辑
            FlowService.tplNodeUpdate(cid, p(req, "node_id", ""), p(req, "name", ""),
                    pi(req, "offset_hours", 0), !"0".equals(p(req, "reminder", "0")));  // 落库
            return note("节点已更新");  // 提示
        }  // 模板节点编辑结束
        if ("flow_tpl_node_move".equals(op)) {  // 模板节点上移/下移
            FlowService.tplNodeMove(cid, p(req, "node_id", ""), p(req, "direction", "up"));  // 事务换序
            return note("节点顺序已调整");  // 提示
        }  // 模板节点移动结束
        if ("flow_tpl_node_delete".equals(op)) {  // 模板节点删除
            FlowService.tplNodeDelete(cid, p(req, "node_id", ""));  // 软删除
            return note("节点已删除");  // 提示
        }  // 模板节点删除结束
        if ("flow_tpl_node_restore".equals(op)) {  // 恢复内置模板
            FlowService.tplNodeRestore(cid, p(req, "biz", FlowValues.BIZ_TYPES[0]));  // 落库
            return note("已恢复内置模板");  // 提示
        }  // 恢复结束
        if ("flow_transitions".equals(op)) return FlowService.transitions(cid, p(req, "instance_id", ""));  // 流转审计

        if ("flow_modes".equals(op)) return FlowService.modes(cid);  // 模式列表
        if ("flow_mode_create".equals(op)) return FlowService.modeCreate(cid,  // 新增模式
                params(req, "code", "name", "biz_type", "scope", "status", "description"), uid);  // 取参
        if ("flow_mode_update".equals(op)) {  // 编辑模式
            FlowService.modeUpdate(cid, params(req, "id", "code", "name", "biz_type", "scope", "status", "description"), uid);
            return note("模式已更新");  // 提示
        }  // 编辑模式结束
        if ("flow_mode_delete".equals(op)) {  // 删除模式
            FlowService.modeDelete(cid, p(req, "id", ""), uid); return note("模式已删除");  // 落库
        }  // 删除模式结束
        if ("flow_mode_nodes".equals(op)) return FlowService.modeNodes(cid, p(req, "mode_id", ""));  // 模式节点
        if ("flow_mode_node_add".equals(op)) {  // 新增模式节点
            FlowService.modeNodeAdd(cid, params(req, "mode_id", "node_key", "name", "offset_hours",
                    "duration_minutes", "reminder"), uid);  // 落库（offset_hours 为距启动小时数）
            return note("节点已新增");  // 提示
        }  // 模式节点新增结束
        if ("flow_mode_node_update".equals(op)) {  // 编辑模式节点
            FlowService.modeNodeUpdate(cid, params(req, "node_id", "name", "offset_hours",
                    "duration_minutes", "reminder"), uid);  // 落库
            return note("节点已更新");  // 提示
        }  // 模式节点编辑结束
        if ("flow_mode_node_delete".equals(op)) {  // 删除模式节点
            FlowService.modeNodeDelete(cid, p(req, "node_id", ""), uid); return note("节点已删除");  // 落库
        }  // 模式节点删除结束
        if ("flow_task_from_mode".equals(op)) return FlowService.taskFromMode(cid,  // 按模式建任务
                params(req, "mode_id", "customer_id", "customer_name", "container", "cutoff", "start_date", "remark"), uid);
        throw new IllegalArgumentException("未知操作: " + op);  // 未知操作 400
    }  // execute 结束

    /** 客户保存：桌面端必填提示与 Web 端不同，校验留在 Controller，其余交 Service。 */
    private Map<String, Object> customerSave(HttpServletRequest req, String cid, String uid) throws Exception {  // 客户增改
        Map<String, String> f = fields(req, "code", "name", "short_name", "status",  // 白名单取参（保留 null 语义）
                "country_code", "tax_no", "settle_type", "address", "remark");  // 可选字段
        f.put("row_version", p(req, "row_version", "0"));  // 乐观锁版本号
        if (f.get("code") == null || f.get("code").isEmpty()  // 必填校验
                || f.get("name") == null || f.get("name").isEmpty()) {  // 编码/名称不能为空
            throw new IllegalArgumentException("客户编号与名称必填");  // 400
        }  // 校验结束
        String id = CustomerService.save(cid, p(req, "id", null), f, uid);  // 增改：Service 编排
        return note("已保存客户 " + id);  // 提示
    }  // customerSave 结束

    /** 联系人保存：明文手机/邮箱交 Service 完成字段级加密与乐观锁。 */
    private Map<String, Object> contactSave(HttpServletRequest req, String cid, String uid) throws Exception {  // 联系人增改
        Map<String, String> f = new LinkedHashMap<String, String>();  // 表单字段
        f.put("customer_id", p(req, "customer_id", ""));  // 所属客户
        f.put("name", p(req, "name", ""));  // 姓名
        f.put("role_type", p(req, "role_type", "other"));  // 角色类型
        f.put("is_default", p(req, "is_default", "0"));  // 默认联系人
        f.put("row_version", p(req, "row_version", "0"));  // 乐观锁版本号
        String id = ContactService.save(cid, p(req, "id", null), f,  // 增改：Service 编排（含必填校验）
                p(req, "mobile", null), p(req, "email", null), uid);  // 明文交 Service 加密
        return note("已保存联系人 " + id);  // 提示
    }  // contactSave 结束

    /** 桌面端登录：Service 校验账号/口令，Controller 写 Session（与 Web 同一语义）。 */
    private Map<String, Object> login(HttpServletRequest req) throws Exception {  // 登录
        String username = Web.param(req, "username", "");  // 用户名
        String password = req.getParameter("password");  // 口令（不 trim）
        if (username.isEmpty() || password == null) throw new ApiException(400, "请输入用户名与口令");  // 必填
        Map<String, Object> r = SystemService.login(username, password, Web.ip(req));  // 校验下沉 Service
        String code = String.valueOf(r.get("result"));  // ok/bad/status/locked
        if ("bad".equals(code)) throw new ApiException(401, "用户名或口令错误");  // 凭据错误
        if ("status".equals(code)) throw new ApiException(403, "账号状态异常：" + r.get("status"));  // 状态异常
        if ("locked".equals(code)) throw new ApiException(403, "账号已锁定，请 15 分钟后重试");  // 锁定期
        HttpSession old = req.getSession(false);  // 旧会话
        if (old != null) old.invalidate();  // 防会话固定
        HttpSession s = req.getSession(true);  // 新会话
        s.setMaxInactiveInterval(30 * 60);  // 30 分钟超时
        @SuppressWarnings("unchecked")  // Service 返回 Map<String,Object>，强转安全
        Map<String, Object> su = (Map<String, Object>) r.get("user");  // 会话用户
        s.setAttribute(Web.SESSION_USER, su);  // 写入用户
        s.setAttribute(Web.SESSION_COMPANY, su.get("company_id"));  // 写入公司 id
        s.setAttribute(Web.SESSION_PERMS, SystemService.permissions(String.valueOf(r.get("inputUsername"))));  // 按输入名授权（沿用原行为）
        return note("登录成功");  // 成功
    }  // login 结束

    /** 桌面端登出：销毁 Session，与 Web LogoutServlet 一致。 */
    private Map<String, Object> logout(HttpServletRequest req) {  // 登出
        HttpSession s = req.getSession(false);  // 取现有会话
        if (s != null) s.invalidate();  // 存在则销毁
        return note("已退出");  // 成功
    }  // logout 结束

    /** 带 HTTP 状态码的失败信号（401/403），避免 Controller 直接拼 JSON 错误。 */
    private static final class ApiException extends Exception {  // 状态异常信号
        private static final long serialVersionUID = 1L;  // 序列化版本号
        private final int status;  // HTTP 状态码

        ApiException(int status, String message) { super(message); this.status = status; }  // 构造
    }  // ApiException 结束

    /** 写操作清单：CSRF 校验与 GET 拦截共用，与重构前完全一致。 */
    private static boolean isWriteOp(String op) {  // 判断是否写操作
        return "login".equals(op) || "logout".equals(op)  // 登录/登出
                || "customer_save".equals(op) || "customer_delete".equals(op)  // 客户写
                || "contact_save".equals(op) || "contact_delete".equals(op)  // 联系人写
                || "flow_task_create".equals(op) || "flow_task_update".equals(op)  // 任务写
                || "flow_node_set".equals(op) || "flow_node_plan".equals(op)  // 节点写
                || "flow_snooze".equals(op) || "flow_notification_read".equals(op)  // 提醒写
                || "flow_reminder_scan".equals(op)  // 提醒扫描
                || "flow_tpl_node_add".equals(op) || "flow_tpl_node_update".equals(op)  // 模板节点写
                || "flow_tpl_node_move".equals(op) || "flow_tpl_node_delete".equals(op)  // 模板节点写
                || "flow_tpl_node_restore".equals(op)  // 恢复模板
                || "flow_mode_create".equals(op) || "flow_mode_update".equals(op)  // 模式写
                || "flow_mode_delete".equals(op)  // 模式删除
                || "flow_mode_node_add".equals(op) || "flow_mode_node_update".equals(op)  // 模式节点写
                || "flow_mode_node_delete".equals(op)  // 模式节点删除
                || "flow_task_from_mode".equals(op);  // 按模式建任务
    }  // 写操作判断结束

    /** Origin/Referer 存在时必须本机同源；桌面客户端不带来源头，视为可信。 */
    private static boolean isSameOrigin(HttpServletRequest req) {  // 同源校验
        String origin = req.getHeader("Origin");  // 读 Origin
        if (origin != null && !origin.isEmpty()) return isLocalOrigin(origin);  // 有 Origin 只认它
        String ref = req.getHeader("Referer");  // 读 Referer
        if (ref != null && !ref.isEmpty()) return isLocalOrigin(ref);  // 有 Referer 校验它
        return true;  // 桌面客户端（非浏览器）不带来源头
    }  // isSameOrigin 结束

    private static boolean isLocalOrigin(String url) {  // 判断 URL 主机是否本机
        try {  // 解析失败按非本机处理
            java.net.URI u = new java.net.URI(url);  // 解析 URL
            String h = u.getHost();  // 取主机名
            return "127.0.0.1".equals(h) || "localhost".equals(h) || "[::1]".equals(h);  // 本机三种写法
        } catch (Exception e) {  // URL 非法
            return false;  // 非法来源一律拒绝
        }  // 异常分支结束
    }  // isLocalOrigin 结束

    private static String companyId(HttpServletRequest req) {  // 会话取公司 id（execute 已校验登录）
        return String.valueOf(Web.user(req).get("company_id"));  // null 安全由外层保证
    }  // companyId 结束

    private static String userId(HttpServletRequest req) {  // 会话取用户 id
        return String.valueOf(Web.user(req).get("id"));  // null 安全由外层保证
    }  // userId 结束

    private static String p(HttpServletRequest req, String key, String def) {  // Web.param 简写
        return Web.param(req, key, def);  // 空值回退默认并 trim
    }  // p 结束

    private static int pi(HttpServletRequest req, String key, int def) {  // 整数参数，非法回退默认
        try { return Integer.parseInt(req.getParameter(key)); } catch (Exception e) { return def; }  // 解析失败用默认值
    }  // pi 结束

    private static Map<String, String> params(HttpServletRequest req, String... names) {  // 按白名单取参（空串默认）
        Map<String, String> f = new LinkedHashMap<String, String>();  // 参数 Map
        for (String n : names) f.put(n, Web.param(req, n, ""));  // 空值用空串，Service 再套默认值
        return f;  // 返回
    }  // params 结束

    private static Map<String, String> fields(HttpServletRequest req, String... names) {  // 按白名单收集原始参数
        Map<String, String> f = new LinkedHashMap<String, String>();  // 参数 Map
        for (String n : names) {  // 遍历白名单
            String v = req.getParameter(n);  // 读原始值
            if (v != null) f.put(n, v);  // 只保留非 null 值（与重构前一致）
        }  // 循环结束
        return f;  // 返回
    }  // fields 结束

    private static Map<String, Object> ok() {  // {ok:true}
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果
        m.put("ok", true);  // 成功标记
        return m;  // 返回
    }  // ok 结束

    private static Map<String, Object> note(String note) {  // {ok:true,note}
        Map<String, Object> m = ok();  // 成功骨架
        m.put("note", note);  // 提示
        return m;  // 返回
    }  // note 结束
}  // 结束桌面 API Servlet
