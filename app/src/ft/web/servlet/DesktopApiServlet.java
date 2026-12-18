package ft.web.servlet;  // 包声明：Web 层

import ft.web.listener.OnlineSessionListener;

import ft.web.support.Web;

import ft.web.support.BaseServlet;

import java.io.IOException;  // 导入 IOException
import java.util.ArrayList;  // 导入 ArrayList：模板列表
import java.util.LinkedHashMap;  // 导入 LinkedHashMap：有序 JSON 结果
import java.util.List;  // 导入 List
import java.util.Map;  // 导入 Map

import javax.servlet.ServletException;  // 导入 ServletException
import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse
import javax.servlet.http.HttpSession;  // 导入 HttpSession：登录会话

import ft.app.Config;  // 导入 Config：标题/版本号
import ft.store.system.ConfigStore;  // 导入 ConfigStore：字典
import ft.store.customer.ContactStore;  // 导入 ContactStore：联系人
import ft.store.customer.CustomerStore;  // 导入 CustomerStore：客户
import ft.store.system.UserStore;  // 导入 UserStore：账号
import ft.db.Db;  // 导入 Db：直接 SQL 统计
import ft.db.Migrator;  // 导入 Migrator：迁移版本
import ft.service.core.Bootstrap;  // 导入 Bootstrap：引导服务
import ft.service.security.Password;  // 导入 Password：口令校验

/**
 * 桌面客户端 JSON API。
 *
 * 这是「纯桌面原生界面」与「课程 Web 技术栈」之间的桥：
 *   - 界面是 Swing 原生窗口（见 ft.app.ui.DesktopApp），不打开系统浏览器；
 *   - 所有数据仍由 Servlet + JDBC + Session 处理，完整保留课程要求的
 *     Servlet / JDBC / Filter / Listener / Session 技术点。
 *
 * 接口统一为 POST /api/desktop?op=xxx，返回 application/json。
 * 登录成功后沿用 Web 端同一份 Session 语义（Web.SESSION_USER / PERMS）。
 */
public final class DesktopApiServlet extends BaseServlet {  // 类：桌面客户端 JSON API（Swing ↔ Servlet/JDBC/Session 的桥）

    private static final long serialVersionUID = 1L;  // 序列化版本号

    @Override  // 覆写父类 doPost
    protected void doPost(HttpServletRequest req, HttpServletResponse res)  // 功能：POST /api/desktop 统一入口（支持写操作）
            throws ServletException, IOException {  // 声明容器/IO 异常
        String op = Web.param(req, "op", "");  // 取操作名 op
        // CSRF 纵深防御：所有写操作必须来自同源请求。
        // 桌面客户端用 HttpURLConnection 直接调用，不发送 Origin/Referer，
        // 因此这里对"缺失"放行、对"存在但跨域"拒绝——既挡浏览器跨站触发，又不影响桌面端。
        if (isWriteOp(op) && !isSameOrigin(req)) {  // 写操作必须同源（CSRF 纵深防御）
            fail(res, 403, "跨站请求被拒绝");  // 跨站请求拒绝
            return;  // 结束请求
        }  // 同源校验结束
        try {  // 统一异常处理
            dispatch(req, res, op);  // 按 op 分发
        } catch (IllegalArgumentException e) {  // 业务校验异常
            fail(res, 400, e.getMessage());  // 返回 400
        } catch (IllegalStateException e) {  // 业务状态异常（如稍后提醒达上限）
            fail(res, 409, e.getMessage());  // 返回 409，不打堆栈
        } catch (Exception e) {  // 系统异常
            // 不回显 e.getMessage()（可能含 SQL/路径），也不打完整堆栈到日志
            System.err.println("[api] 系统异常 op=" + op + " type=" + e.getClass().getSimpleName());
            fail(res, 500, "服务器内部错误，请稍后重试或联系管理员");
        }  // 异常处理结束
    }  // doPost 结束

    /**
     * GET 只允许只读操作。此前 doGet 直接转 doPost，导致
     * <img src="...?op=customer_delete&id=..."> 可静默删除数据（CSRF 高危）。
     */
    @Override  // 覆写父类 doGet
    protected void doGet(HttpServletRequest req, HttpServletResponse res)  // 功能：GET /api/desktop（只允许只读操作）
            throws ServletException, IOException {  // 声明容器/IO 异常
        String op = Web.param(req, "op", "");  // 取操作名 op
        if (isWriteOp(op) || "login".equals(op) || "logout".equals(op)) {  // 写操作、登录、登出禁止走 GET
            fail(res, 405, "该操作必须使用 POST");  // 返回 405
            return;  // 结束请求
        }  // GET 白名单判断结束
        try {  // 统一异常处理
            dispatch(req, res, op);  // 按 op 分发
        } catch (IllegalArgumentException e) {  // 业务校验异常
            fail(res, 400, e.getMessage());  // 返回 400
        } catch (IllegalStateException e) {  // 业务状态异常
            fail(res, 409, e.getMessage());
        } catch (Exception e) {  // 系统异常
            System.err.println("[api] 系统异常(GET) op=" + op + " type=" + e.getClass().getSimpleName());
            fail(res, 500, "服务器内部错误，请稍后重试或联系管理员");
        }  // 异常处理结束
    }  // doGet 结束

    private void dispatch(HttpServletRequest req, HttpServletResponse res, String op) throws Exception {  // 功能：按 op 分发处理器
        if ("login".equals(op)) { login(req, res); return; }  // 登录：无需会话即可访问
        if ("logout".equals(op)) { logout(req, res); return; }  // 登出：无需会话即可访问

        // 以下接口都需要已登录会话
        if (Web.user(req) == null) { fail(res, 401, "未登录或会话已过期"); return; }  // 其余接口必须已登录

        if ("whoami".equals(op)) { whoami(req, res); return; }  // 当前用户与权限
        if ("dashboard".equals(op)) { dashboard(req, res); return; }  // 概览数据
        if ("customer_list".equals(op)) { customerList(req, res); return; }  // 客户列表
        if ("customer_save".equals(op)) { customerSave(req, res); return; }  // 客户保存
        if ("customer_delete".equals(op)) { customerDelete(req, res); return; }  // 客户删除
        if ("contact_list".equals(op)) { contactList(req, res); return; }  // 联系人列表
        if ("contact_save".equals(op)) { contactSave(req, res); return; }  // 联系人保存
        if ("contact_delete".equals(op)) { contactDelete(req, res); return; }  // 联系人删除
        if ("dictionaries".equals(op)) { dictionaries(req, res); return; }  // 字典表
        if ("config".equals(op)) { config(req, res); return; }  // 桌面端配置

        // 流程清单追踪提醒（PRD 四模块）
        if ("flow_summary".equals(op)) { flowSummary(req, res); return; }  // 看板统计
        if ("flow_templates".equals(op)) { flowTemplates(req, res); return; }  // 模板与节点
        if ("flow_tasks".equals(op)) { flowTasks(req, res); return; }  // 任务列表
        if ("flow_task_create".equals(op)) { flowTaskCreate(req, res); return; }  // 创建任务
        if ("flow_task_update".equals(op)) { flowTaskUpdate(req, res); return; }  // 编辑任务
        if ("flow_task_nodes".equals(op)) { flowTaskNodes(req, res); return; }  // 任务节点清单
        if ("flow_node_set".equals(op)) { flowNodeSet(req, res); return; }  // 节点状态
        if ("flow_node_plan".equals(op)) { flowNodePlan(req, res); return; }  // 节点改期
        if ("flow_customers".equals(op)) { flowCustomers(req, res); return; }  // 客户联想
        if ("flow_reminders".equals(op)) { flowReminders(req, res); return; }  // 提醒列表
        if ("flow_snooze".equals(op)) { flowSnooze(req, res); return; }  // 稍后提醒
        if ("flow_notification_read".equals(op)) { flowNotificationRead(req, res); return; }  // 通知已读
        if ("flow_reminder_scan".equals(op)) { flowReminderScan(req, res); return; }  // 提醒扫描
        // 流程模板节点管理 + 流转审计（模块三高级功能）
        if ("flow_tpl_node_add".equals(op)) { flowTplNodeAdd(req, res); return; }  // 模板节点新增
        if ("flow_tpl_node_update".equals(op)) { flowTplNodeUpdate(req, res); return; }  // 模板节点编辑
        if ("flow_tpl_node_move".equals(op)) { flowTplNodeMove(req, res); return; }  // 模板节点上移/下移
        if ("flow_tpl_node_delete".equals(op)) { flowTplNodeDelete(req, res); return; }  // 模板节点删除
        if ("flow_tpl_node_restore".equals(op)) { flowTplNodeRestore(req, res); return; }  // 恢复内置模板
        if ("flow_transitions".equals(op)) { flowTransitions(req, res); return; }  // 流转历史
        // 自定义流程模式：模式可自主新增，节点按「距任务启动小时数」正向排期
        if ("flow_modes".equals(op)) { flowModes(req, res); return; }  // 模式列表
        if ("flow_mode_create".equals(op)) { flowModeCreate(req, res); return; }  // 新增模式
        if ("flow_mode_update".equals(op)) { flowModeUpdate(req, res); return; }  // 编辑模式
        if ("flow_mode_delete".equals(op)) { flowModeDelete(req, res); return; }  // 删除模式
        if ("flow_mode_nodes".equals(op)) { flowModeNodes(req, res); return; }  // 模式节点
        if ("flow_mode_node_add".equals(op)) { flowModeNodeAdd(req, res); return; }  // 新增模式节点
        if ("flow_mode_node_update".equals(op)) { flowModeNodeUpdate(req, res); return; }  // 编辑模式节点
        if ("flow_mode_node_delete".equals(op)) { flowModeNodeDelete(req, res); return; }  // 删除模式节点
        if ("flow_task_from_mode".equals(op)) { flowTaskFromMode(req, res); return; }  // 按自定义模式建任务

        fail(res, 400, "未知操作: " + op);  // 未知操作返回 400
    }  // dispatch 结束

    private static boolean isWriteOp(String op) {  // 功能：判断是否写操作（用于 CSRF 与 GET 拦截）
        return "login".equals(op) || "logout".equals(op)  // 登录/登出
                || "customer_save".equals(op) || "customer_delete".equals(op)  // 客户写
                || "contact_save".equals(op) || "contact_delete".equals(op)  // 联系人写
                || "flow_task_create".equals(op) || "flow_task_update".equals(op)  // 任务创建/编辑
                || "flow_node_set".equals(op) || "flow_node_plan".equals(op)  // 节点状态/改期
                || "flow_snooze".equals(op) || "flow_notification_read".equals(op)  // 稍后提醒/已读
                || "flow_reminder_scan".equals(op)  // 提醒扫描
                || "flow_tpl_node_add".equals(op) || "flow_tpl_node_update".equals(op)  // 模板节点新增/编辑
                || "flow_tpl_node_move".equals(op) || "flow_tpl_node_delete".equals(op)  // 模板节点移动/删除
                || "flow_tpl_node_restore".equals(op)  // 恢复内置模板
                || "flow_mode_create".equals(op) || "flow_mode_update".equals(op)  // 自定义模式增改
                || "flow_mode_delete".equals(op)  // 自定义模式删除
                || "flow_mode_node_add".equals(op) || "flow_mode_node_update".equals(op)  // 模式节点增改
                || "flow_mode_node_delete".equals(op)  // 模式节点删除
                || "flow_task_from_mode".equals(op);  // 按自定义模式建任务
    }  // 写操作判断结束

    /** Origin/Referer 存在时必须与本机同源；桌面客户端不带这两个头，视为可信。 */
    private static boolean isSameOrigin(HttpServletRequest req) {  // 功能：Origin/Referer 存在时必须本机同源
        String origin = req.getHeader("Origin");  // 读 Origin
        if (origin != null && !origin.isEmpty()) {  // 有 Origin 就只认它
            return isLocalOrigin(origin);  // 校验 Origin 是否本机
        }  // Origin 分支结束
        String ref = req.getHeader("Referer");  // 读 Referer
        if (ref != null && !ref.isEmpty()) {  // 有 Referer 就校验它
            return isLocalOrigin(ref);  // 校验 Referer 是否本机
        }  // Referer 分支结束
        return true;   // 桌面客户端（非浏览器）不带来源头
    }  // 结束 isSameOrigin

    private static boolean isLocalOrigin(String url) {  // 功能：判断 URL 主机是否本机
        try {  // 解析失败按非本机处理
            java.net.URI u = new java.net.URI(url);  // 解析 URL
            String h = u.getHost();  // 取主机名
            return "127.0.0.1".equals(h) || "localhost".equals(h) || "[::1]".equals(h);  // 本机三种写法
        } catch (Exception e) {  // URL 非法
            return false;  // 非法来源一律拒绝
        }  // 异常分支结束
    }  // 方法结束

    // ---------------- 会话 ----------------

    private void login(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 功能：桌面端登录（与 Web 端同一 Session 语义）
        String username = Web.param(req, "username", "");  // 读用户名
        String password = req.getParameter("password");  // 读口令
        if (username.isEmpty() || password == null) { fail(res, 400, "请输入用户名与口令"); return; }  // 用户名或口令为空

        Map<String, Object> u = UserStore.findByUsername(username);  // 按用户名查账号
        if (u == null) { fail(res, 401, "用户名或口令错误"); return; }  // 账号不存在
        if (!"active".equals(u.get("status"))) { fail(res, 403, "账号状态异常：" + u.get("status")); return; }  // 账号状态必须 active
        if (UserStore.isLocked(u)) { fail(res, 403, "账号已锁定，请 15 分钟后重试"); return; }  // 是否处于锁定期
        if (!Password.verify(password, String.valueOf(u.get("password_hash")))) {  // 校验口令
            UserStore.onLoginFailed(String.valueOf(u.get("id")));  // 失败计数 +1
            fail(res, 401, "用户名或口令错误");  // 返回 401
            return;  // 结束请求
        }  // 口令校验结束

        UserStore.onLoginSuccess(String.valueOf(u.get("id")), Web.ip(req));  // 重置失败计数并记录登录时间/IP
        HttpSession old = req.getSession(false);  // 旧会话
        if (old != null) old.invalidate();  // 销毁旧会话，防会话固定
        HttpSession s = req.getSession(true);  // 创建新会话
        s.setMaxInactiveInterval(30 * 60);  // 30 分钟无操作超时

        Map<String, Object> su = new LinkedHashMap<String, Object>();  // 登录用户信息
        su.put("id", u.get("id"));  // 用户 id
        su.put("company_id", u.get("company_id"));  // 公司 id
        su.put("username", u.get("username"));  // 登录名
        su.put("display_name", u.get("display_name"));  // 显示名
        s.setAttribute(Web.SESSION_USER, su);  // 用户放入会话
        s.setAttribute(Web.SESSION_COMPANY, u.get("company_id"));  // 公司 id 放入会话

        java.util.Set<String> perms = new java.util.HashSet<String>();  // 权限集合
        perms.add("customer:read"); perms.add("customer:write");  // 客户读写权限
        perms.add("contact:read"); perms.add("contact:write");  // 联系人读写权限
        if ("admin".equalsIgnoreCase(username)) perms.add("system:manage");  // admin 额外拥有管理权限
        s.setAttribute(Web.SESSION_PERMS, perms);  // 权限放入会话

        ok(res, "登录成功");  // 返回登录成功
    }  // login 结束

    private void logout(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 功能：桌面端登出
        HttpSession s = req.getSession(false);  // 取现有会话
        if (s != null) s.invalidate();  // 存在则销毁
        ok(res, "已退出");  // 返回已退出
    }  // logout 结束

    private void whoami(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 功能：返回当前用户与权限
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        m.put("user", Web.user(req));  // 当前用户
        m.put("perms", Web.perms(req));  // 权限集合
        json(res, m);  // 输出 JSON
    }  // whoami 结束

    // ---------------- 概览 ----------------

    private void dashboard(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 功能：桌面端概览数据
        String cid = Web.companyId(req);  // 当前公司 id
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        m.put("title", Config.get("ui.title", Config.APP_NAME));  // 页面标题
        m.put("version", Config.VERSION);  // 版本号
        m.put("customers", CustomerStore.count(cid, null));  // 客户总数
        m.put("contacts", Db.queryInt("SELECT COUNT(*) FROM core.customer_contacts WHERE deleted_at IS NULL"));  // 联系人总数
        m.put("users", UserStore.countUsers());  // 系统用户数
        m.put("schema", Migrator.applied());  // 已应用迁移
        m.put("online", OnlineSessionListener.onlineUsers());  // 在线用户数
        m.put("sessions", OnlineSessionListener.onlineSessions());  // 在线会话数
        json(res, m);  // 输出 JSON
    }  // dashboard 结束

    // ---------------- 客户 ----------------

    private void customerList(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 查：客户列表处理器（op=customer_list）
        String kw = Web.param(req, "kw", null);  // 搜索关键词
        int offset = parseInt(Web.param(req, "offset", "0"), 0);  // 偏移量（默认 0）
        int limit = parseInt(Web.param(req, "limit", "100"), 100);  // 每页条数（默认 100）
        String cid = Web.companyId(req);  // 当前公司 id
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        m.put("total", CustomerStore.count(cid, kw));  // 查：客户总数
        m.put("items", CustomerStore.list(cid, kw, offset, limit));  // 查：客户分页列表 → CustomerStore.list
        json(res, m);  // 输出 JSON
    }  // customerList 结束

    private void customerSave(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 增改：客户保存处理器（op=customer_save）
        Map<String, String> f = fields(req, "code", "name", "short_name", "status",  // 按白名单收集客户表单字段
                "country_code", "tax_no", "settle_type", "address", "remark");  // 其余可选字段
        String id = Web.param(req, "id", null);  // 编辑时非空，新增为 null
        String uid = userId(req);  // 当前用户 id
        if (f.get("code") == null || f.get("code").isEmpty()  // 必填校验
                || f.get("name") == null || f.get("name").isEmpty()) {  // 编码/名称都不能为空
            throw new IllegalArgumentException("客户编号与名称必填");  // 抛出业务异常 → 400
        }  // 必填校验结束
        if (id == null || id.isEmpty()) {  // id 为空 → 新增
            id = CustomerStore.insert(Web.companyId(req), f, uid);  // 增：落库 → CustomerStore.insert
        } else {  // 否则为编辑
            long rv = Long.parseLong(Web.param(req, "row_version", "0"));  // 解析乐观锁版本号
            if (!CustomerStore.update(id, f, rv, uid)) {  // 改：乐观锁更新 → CustomerStore.update
                fail(res, 409, "记录已被他人修改，请刷新后重试");  // 0 行 → 409 冲突
                return;  // 结束请求
            }  // 冲突分支结束
        }  // 新增/编辑分支结束
        ok(res, "已保存客户 " + id);  // 返回保存结果
    }  // customerSave 结束

    private void customerDelete(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 删：客户删除处理器（op=customer_delete）
        CustomerStore.softDelete(Web.param(req, "id", ""), userId(req));  // 删：软删除 → CustomerStore.softDelete
        ok(res, "已删除");  // 返回删除结果
    }  // customerDelete 结束

    // ---------------- 联系人 ----------------

    private void contactList(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 功能：联系人列表（解密后返回明文给桌面端）
        String customerId = Web.param(req, "customer_id", null);  // 按客户筛选
        int offset = parseInt(Web.param(req, "offset", "0"), 0);  // 偏移量
        int limit = parseInt(Web.param(req, "limit", "100"), 100);  // 每页条数
        String cid = Web.companyId(req);  // 当前公司 id
        List<Map<String, Object>> rows = ContactStore.list(cid, customerId, offset, limit);  // 查：联系人分页列表
        List<Map<String, Object>> view = new java.util.ArrayList<Map<String, Object>>();  // 解密后的列表
        for (Map<String, Object> r : rows) {  // 遍历查询结果
            Map<String, Object> v = new LinkedHashMap<String, Object>(r);  // 复制一行
            String mobile = ft.service.security.FieldCrypto.decrypt((String) r.get("mobile_enc"));  // 解密手机号
            String email = ft.service.security.FieldCrypto.decrypt((String) r.get("email_enc"));  // 解密邮箱
            v.put("mobile", mobile);  // 覆盖为明文手机
            v.put("email", email);  // 覆盖为明文邮箱
            view.add(v);  // 加入结果
        }  // 行遍历结束
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        m.put("total", ContactStore.count(cid, customerId));  // 查：联系人总数
        m.put("items", view);  // 数据
        json(res, m);  // 输出 JSON
    }  // contactList 结束

    private void contactSave(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 功能：联系人新增/编辑（手机/邮箱字段级加密）
        String cid = Web.companyId(req);  // 当前公司 id
        Map<String, String> f = new LinkedHashMap<String, String>();  // 表单字段
        f.put("customer_id", Web.param(req, "customer_id", ""));  // 所属客户
        f.put("name", Web.param(req, "name", ""));  // 姓名
        f.put("role_type", Web.param(req, "role_type", "other"));  // 角色类型
        f.put("is_default", Web.param(req, "is_default", "0"));  // 是否默认联系人
        if (f.get("customer_id").isEmpty() || f.get("name").isEmpty()) {  // 必填校验
            throw new IllegalArgumentException("所属客户与姓名必填");  // 缺少客户或姓名
        }  // 校验分支结束
        // 手机号/邮箱字段级加密，密文 kid 需先登记字段密钥（与 Web 端 ContactServlet 一致）
        ft.service.security.FieldCrypto.ensureRegistered(cid);  // 先登记字段密钥（kid 外键需要）
        String mobile = Web.param(req, "mobile", null);  // 明文手机号
        String email = Web.param(req, "email", null);  // 明文邮箱
        String mobileEnc = ft.service.security.FieldCrypto.encrypt(mobile);  // 加密手机号
        String emailEnc = ft.service.security.FieldCrypto.encrypt(email);  // 加密邮箱
        String mobileKid = mobileEnc == null ? null : ft.service.security.FieldCrypto.kid();  // 手机号密钥版本
        String emailKid = emailEnc == null ? null : ft.service.security.FieldCrypto.kid();  // 邮箱密钥版本

        String id = Web.param(req, "id", null);  // 编辑时非空
        String uid = userId(req);  // 当前用户 id
        if (id == null || id.isEmpty()) {  // id 为空 → 新增
            id = ContactStore.insert(cid, f, mobileEnc, emailEnc, mobileKid, emailKid, uid);  // 增：落库（密文）→ ContactStore.insert
        } else {  // 否则为编辑
            long rv = Long.parseLong(Web.param(req, "row_version", "0"));  // 解析乐观锁版本号
            if (!ContactStore.update(id, f, mobileEnc, emailEnc, mobileKid, emailKid, rv, uid)) {  // 改：乐观锁 → ContactStore.update
                fail(res, 409, "记录已被他人修改，请刷新后重试");  // 冲突返回 409
                return;  // 结束请求
            }  // 冲突分支结束
        }  // 新增/编辑分支结束
        ok(res, "已保存联系人 " + id);  // 返回保存结果
    }  // contactSave 结束

    private void contactDelete(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 功能：联系人软删除
        ContactStore.softDelete(Web.param(req, "id", ""), userId(req));  // 删：软删除
        ok(res, "已删除");  // 返回删除结果
    }  // contactDelete 结束

    // ---------------- 其他 ----------------

    private void dictionaries(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 功能：字典表列表（桌面端下拉用）
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        m.put("items", ConfigStore.dictionaries(Web.companyId(req)));  // 字典数据
        json(res, m);  // 输出 JSON
    }  // dictionaries 结束

    private void config(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 功能：桌面端配置信息
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        m.put("title", Config.get("ui.title", Config.APP_NAME));  // 页面标题
        m.put("version", Config.VERSION);  // 版本号
        json(res, m);  // 输出 JSON
    }  // config 结束

    // ---------------- 流程清单追踪提醒 ----------------

    private String companyId(HttpServletRequest req) {  // 功能：从会话取公司 id（未登录空串）
        Map<String, Object> u = Web.user(req);  // 当前用户
        return u == null ? "" : String.valueOf(u.get("company_id"));  // null 安全取 company_id
    }  // 方法结束

    /** 看板统计：按业务类型返回四状态计数、任务总数与提醒数。 */
    private void flowSummary(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 查：看板统计处理器（op=flow_summary）
        String cid = companyId(req);  // 当前公司 id
        String biz = Web.param(req, "biz", "全部");  // 业务类型筛选（默认全部）
        ft.store.flow.FlowTemplateStore.ensureTemplates(cid);  // 兜底：确保四套标准模板存在
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        m.put("counts", ft.store.flow.FlowBoardStore.counts(cid, biz));  // 查：四列统计 → FlowBoardStore.counts
        m.put("tasks", ft.store.flow.FlowBoardStore.tasks(cid, biz, "全部").size());  // 查：任务总数
        m.put("reminders", ft.store.flow.FlowNodeStore.reminders(cid).size());  // 查：待提醒数量
        json(res, m);  // 输出 JSON
    }  // flowSummary 结束

    /** 四种业务类型的标准模板与节点。 */
    private void flowTemplates(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 查：模板节点处理器（op=flow_templates）
        String cid = companyId(req);  // 当前公司 id
        ft.store.flow.FlowTemplateStore.ensureTemplates(cid);  // 兜底确保标准模板存在
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        List<Object> all = new ArrayList<Object>();  // 四种业务类型的结果列表
        for (int i = 0; i < ft.store.flow.FlowValues.BIZ_TYPES.length; i++) {  // 遍历四种业务类型
            String biz = ft.store.flow.FlowValues.BIZ_TYPES[i];  // 当前业务类型（中文）
            Map<String, Object> t = new LinkedHashMap<String, Object>();  // 单个业务类型结果
            t.put("biz_type", biz);  // 业务类型
            t.put("template_index", i);  // 模板序号（0-3）
            // 模板管理界面必须按序号取节点：普通柜与国外海运同为 sea_export_fcl，
            // 用 biz_type 查询会把两份模板的节点混在一起。
            t.put("nodes", ft.store.flow.FlowTemplateStore.templateNodesByIndex(cid, i));  // 查：按模板序号读节点
            all.add(t);  // 加入结果列表
        }  // 循环结束
        m.put("templates", all);  // 四种模板结果
        json(res, m);  // 输出 JSON
    }  // flowTemplates 结束

    /** 任务列表，可按业务类型/状态筛选。 */
    private void flowTasks(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 查：任务列表处理器（op=flow_tasks）
        String cid = companyId(req);  // 当前公司 id
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        m.put("tasks", ft.store.flow.FlowBoardStore.tasks(cid, Web.param(req, "biz", "全部"), Web.param(req, "status", "全部")));  // 查：任务列表（业务/状态筛选）
        json(res, m);  // 输出 JSON
    }  // flowTasks 结束

    /** 创建任务并绑定模板节点。 */
    private void flowTaskCreate(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 增：创建任务入口（op=flow_task_create）
        String cid = companyId(req);  // 当前公司 id
        String customerId = Web.param(req, "customer_id", "");  // 客户 id（可为空）
        String customerName = Web.param(req, "customer_name", "");  // 客户名称（可输入新客户）
        String biz = Web.param(req, "biz", ft.store.flow.FlowValues.BIZ_TYPES[0]);  // 业务类型
        String container = Web.param(req, "container", "");  // 柜号/订单号
        String cutoff = Web.param(req, "cutoff", "");  // 截关时间
        String startDate = Web.param(req, "start_date", "");  // 开始日期（排节点用）
        String remark = Web.param(req, "remark", "");  // 备注
        if (customerName.trim().isEmpty()) throw new IllegalArgumentException("客户名称不能为空");  // 校验：客户名称必填
        if (container.trim().isEmpty()) throw new IllegalArgumentException("柜号不能为空");  // 柜号必填
        String id = ft.store.flow.FlowTaskStore.createTask(cid, customerId, customerName, biz, container, cutoff,  // 增：落库 → FlowTaskStore.createTask
                startDate, remark, userId(req));  // 创建任务并返回新 id
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 返回：组装 {ok,id}
        m.put("ok", true);  // 成功标记
        m.put("id", id);  // 新任务 id
        json(res, m);  // 输出 JSON
    }  // flowTaskCreate 结束

    /** 任务节点清单。 */
    private void flowTaskNodes(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 查：节点清单处理器（op=flow_task_nodes）
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        m.put("nodes", ft.store.flow.FlowNodeStore.nodes(companyId(req), Web.param(req, "id", "")));  // 查：节点清单 → FlowNodeStore.nodes
        json(res, m);  // 输出 JSON
    }  // flowTaskNodes 结束

    /** 完成/重开节点，同步任务状态。 */
    private void flowNodeSet(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 改：节点状态入口（op=flow_node_set）
        String nodeId = Web.param(req, "node_id", "");  // 节点 id
        ft.store.flow.FlowNodeStore.setNodeStatus(companyId(req), nodeId,  // 改：落库 → FlowNodeStore.setNodeStatus
                Web.param(req, "status", "DONE"), userId(req));  // 节点状态（桌面端默认 DONE）
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        json(res, m);  // 输出 JSON
    }  // flowNodeSet 结束

    /** 编辑任务：客户 / 柜号 / 截关时间 / 业务类型 / 开始日期。 */
    private void flowTaskUpdate(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 改：编辑任务入口
        String id = Web.param(req, "id", "");  // 任务 id
        if (id.isEmpty()) throw new IllegalArgumentException("任务 ID 不能为空");  // 任务 id 必填
        ft.store.flow.FlowTaskStore.updateTask(id, Web.param(req, "customer_id", ""),  // 改：落库 → FlowTaskStore.updateTask
                Web.param(req, "customer_name", ""), Web.param(req, "container", ""),  // 客户名称
                Web.param(req, "cutoff", ""), Web.param(req, "biz", ""),  // 截关/业务类型
                Web.param(req, "start_date", ""), userId(req));  // 开始日期/操作人
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        json(res, m);  // 输出 JSON
    }  // flowTaskUpdate 结束

    /** 节点改期：planned_start_at 改期，不影响完成状态。 */
    private void flowNodePlan(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 改：节点改期入口
        String nodeId = Web.param(req, "node_id", "");  // 节点 id
        ft.store.flow.FlowNodeStore.setNodePlanned(companyId(req), nodeId,  // 改：落库 → FlowNodeStore.setNodePlanned
                Web.param(req, "planned_at", ""), userId(req));  // 新计划时间/操作人
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        json(res, m);  // 输出 JSON
    }  // flowNodePlan 结束

    /** 客户下拉联想数据。 */
    private void flowCustomers(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 功能：客户下拉联想数据（flow_customers）
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        m.put("customers", ft.store.customer.CustomerStore.allCustomers(companyId(req)));  // 客户联想数据
        json(res, m);  // 输出 JSON
    }  // flowCustomers 结束

    /** 提醒待办列表（含紧急度、稍后次数、最新通知 ID 与逾期角标统计）。 */
    private void flowReminders(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 功能：提醒待办列表（flow_reminders）
        String cid = companyId(req);  // 当前公司 id
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        m.put("reminders", ft.store.flow.FlowNodeStore.reminders(cid));  // 提醒待办列表
        m.put("counts", ft.store.flow.FlowNodeStore.notificationCounts(cid));  // 逾期/未读统计
        json(res, m);  // 输出 JSON
    }  // flowReminders 结束

    /** 稍后提醒：node_id + minutes（30/60），最多 3 次。 */
    private void flowSnooze(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 改：稍后提醒处理器（op=flow_snooze）
        int minutes = parseInt(Web.param(req, "minutes", "30"), 30);  // 稍后分钟数（默认 30）
        String nodeId = Web.param(req, "node_id", "");  // 节点 id
        ft.store.flow.FlowNodeStore.snoozeNode(companyId(req), nodeId, minutes);  // 改：稍后提醒落库
        ok(res, "已设置稍后提醒");  // 返回设置结果
    }  // flowSnooze 结束

    /** 标记通知已读（兼容 notification_id / id 两种参数名）。 */
    private void flowNotificationRead(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 改：通知已读处理器（op=flow_notification_read）
        String nid = Web.param(req, "notification_id", Web.param(req, "id", ""));  // 通知 id（兼容两种参数名）
        ft.service.core.ReminderEngine.markRead(companyId(req), nid);  // 改：通知已读落库
        ok(res, "已标记为已读");  // 返回已读结果
    }  // flowNotificationRead 结束

    /** 立即执行一次提醒扫描，返回新增条数与最新统计。 */
    private void flowReminderScan(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 增：提醒扫描处理器（op=flow_reminder_scan）
        String cid = companyId(req);  // 当前公司 id
        int added = ft.service.core.ReminderEngine.scan(cid);  // 增：提醒扫描 → ReminderEngine.scan
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        m.put("added", added);  // 本次新增通知数
        m.put("counts", ft.store.flow.FlowNodeStore.notificationCounts(cid));  // 最新统计
        json(res, m);  // 输出 JSON
    }  // flowReminderScan 结束

    // ---------------- 流程模板节点管理 / 流转审计 ----------------

    /** 新增模板节点。biz 传中文业务类型，name 不能为空，offset_hours 为建议提前小时。 */
    private void flowTplNodeAdd(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 增：模板节点新增入口
        String biz = Web.param(req, "biz", ft.store.flow.FlowValues.BIZ_TYPES[0]);  // 业务类型
        String name = Web.param(req, "name", "");  // 节点名称
        int hours = parseInt(Web.param(req, "offset_hours", "24"), 24);  // 建议提前小时
        boolean reminder = !"0".equals(Web.param(req, "reminder", "1"))  // 提醒开关（默认开）
                && !"false".equalsIgnoreCase(Web.param(req, "reminder", "1"));  // 显式 false/0 视为关闭
        ft.store.flow.FlowTemplateNodeStore.addTemplateNode(companyId(req), biz, name, hours, reminder, userId(req));  // 增：落库 → addTemplateNode
        ok(res, "节点已新增");  // 返回新增结果
    }  // flowTplNodeAdd 结束

    /** 编辑节点名称 / 提前小时 / 提醒开关。 */
    private void flowTplNodeUpdate(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 改：模板节点编辑入口
        String nodeId = Web.param(req, "node_id", "");  // 节点 id
        ft.store.flow.FlowTemplateNodeStore.updateTemplateNode(companyId(req), nodeId,  // 改：落库 → updateTemplateNode
                Web.param(req, "name", ""), parseInt(Web.param(req, "offset_hours", "0"), 0),  // 新名称/提前小时
                !"0".equals(Web.param(req, "reminder", "0")));  // 提醒开关
        ok(res, "节点已更新");  // 返回更新结果
    }  // flowTplNodeUpdate 结束

    /** 上移/下移节点，direction 取 up / down。 */
    private void flowTplNodeMove(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 改：模板节点上移/下移入口
        ft.store.flow.FlowTemplateNodeStore.moveTemplateNode(companyId(req), Web.param(req, "node_id", ""),  // 改：事务换序 → moveTemplateNode
                Web.param(req, "direction", "up"));  // 方向：up/down
        ok(res, "节点顺序已调整");  // 返回调整结果
    }  // flowTplNodeMove 结束

    /** 删除模板节点（内置模板节点由前端二次确认后调用）。 */
    private void flowTplNodeDelete(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 删：模板节点删除入口
        String nodeId = Web.param(req, "node_id", "");  // 节点 id
        ft.store.flow.FlowTemplateNodeStore.deleteTemplateNode(companyId(req), nodeId);  // 删：软删除 → deleteTemplateNode
        ok(res, "节点已删除");  // 返回删除结果
    }  // flowTplNodeDelete 结束

    /** 恢复内置标准模板节点。 */
    private void flowTplNodeRestore(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 恢复：内置模板恢复入口
        ft.store.flow.FlowTemplateNodeStore.restoreDefaultTemplate(companyId(req), Web.param(req, "biz", ft.store.flow.FlowValues.BIZ_TYPES[0]));  // 恢复：落库 → restoreDefaultTemplate
        ok(res, "已恢复内置模板");  // 返回恢复结果
    }  // flowTplNodeRestore 结束

    /** 读取某流程实例的全量流转审计（节点详情面板用）。 */
    private void flowTransitions(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 查：流转历史入口
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        m.put("transitions", ft.store.flow.FlowNodeStore.nodeTransitions(companyId(req), Web.param(req, "instance_id", "")));  // 查：只读 → nodeTransitions
        json(res, m);  // 输出 JSON
    }  // flowTransitions 结束

    // ---------------- 自定义流程模式 ----------------

    /** 自定义模式列表（含节点数）。 */
    private void flowModes(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 查：模式列表
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        m.put("modes", ft.store.flow.FlowModeStore.listModes(companyId(req)));  // 查：模式列表
        json(res, m);  // 输出 JSON
    }  // flowModes 结束

    /** 新增自定义模式。 */
    private void flowModeCreate(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 增：模式新增
        String id = ft.store.flow.FlowModeStore.createMode(companyId(req),  // 增：落库
                Web.param(req, "code", ""), Web.param(req, "name", ""),
                Web.param(req, "biz_type", ft.store.flow.FlowValues.BIZ_TYPES[0]),
                Web.param(req, "scope", "global"), Web.param(req, "status", "draft"),
                Web.param(req, "description", ""), userId(req));
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        m.put("id", id);  // 新模式 id
        json(res, m);  // 输出 JSON
    }  // flowModeCreate 结束

    /** 编辑自定义模式。 */
    private void flowModeUpdate(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 改：模式编辑
        ft.store.flow.FlowModeStore.updateMode(companyId(req), Web.param(req, "id", ""),  // 改：落库
                Web.param(req, "code", ""), Web.param(req, "name", ""),
                Web.param(req, "biz_type", ft.store.flow.FlowValues.BIZ_TYPES[0]),
                Web.param(req, "scope", "global"), Web.param(req, "status", "draft"),
                Web.param(req, "description", ""), userId(req));
        ok(res, "模式已更新");  // 返回更新结果
    }  // flowModeUpdate 结束

    /** 软删除自定义模式及其节点。 */
    private void flowModeDelete(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 删：模式删除
        ft.store.flow.FlowModeStore.deleteMode(companyId(req), Web.param(req, "id", ""), userId(req));  // 删：落库
        ok(res, "模式已删除");  // 返回删除结果
    }  // flowModeDelete 结束

    /** 模式节点列表：offset_from_start_hours 为距任务启动小时数。 */
    private void flowModeNodes(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 查：模式节点
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        m.put("nodes", ft.store.flow.FlowModeStore.modeNodes(companyId(req), Web.param(req, "mode_id", "")));  // 查：节点列表
        json(res, m);  // 输出 JSON
    }  // flowModeNodes 结束

    /** 新增模式节点，offset_hours=距启动小时数（首节点填 0）。 */
    private void flowModeNodeAdd(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 增：模式节点新增
        ft.store.flow.FlowModeStore.addModeNode(companyId(req), Web.param(req, "mode_id", ""),  // 增：落库
                Web.param(req, "node_key", ""), Web.param(req, "name", ""),
                parseInt(Web.param(req, "offset_hours", "0"), 0),
                parseInt(Web.param(req, "duration_minutes", "30"), 30),
                parseBool(Web.param(req, "reminder", "1"), true), userId(req));
        ok(res, "节点已新增");  // 返回新增结果
    }  // flowModeNodeAdd 结束

    /** 编辑模式节点名称 / 距启动小时数 / 耗时 / 提醒。 */
    private void flowModeNodeUpdate(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 改：模式节点编辑
        ft.store.flow.FlowModeStore.updateModeNode(companyId(req), Web.param(req, "node_id", ""),  // 改：落库
                Web.param(req, "name", ""),
                parseInt(Web.param(req, "offset_hours", "0"), 0),
                parseInt(Web.param(req, "duration_minutes", "30"), 30),
                parseBool(Web.param(req, "reminder", "1"), true), userId(req));
        ok(res, "节点已更新");  // 返回更新结果
    }  // flowModeNodeUpdate 结束

    /** 软删除模式节点。 */
    private void flowModeNodeDelete(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 删：模式节点删除
        ft.store.flow.FlowModeStore.deleteModeNode(companyId(req), Web.param(req, "node_id", ""), userId(req));  // 删：落库
        ok(res, "节点已删除");  // 返回删除结果
    }  // flowModeNodeDelete 结束

    /** 按自定义模式创建任务：节点计划时间从 start_date 正向推算。 */
    private void flowTaskFromMode(HttpServletRequest req, HttpServletResponse res) throws Exception {  // 增：按模式建任务
        String cid = companyId(req);  // 当前公司 id
        String modeId = Web.param(req, "mode_id", "");  // 模式 id
        if (modeId.isEmpty()) throw new IllegalArgumentException("模式 ID 不能为空");  // 必填校验
        String customerName = Web.param(req, "customer_name", "");  // 客户名称
        String container = Web.param(req, "container", "");  // 柜号
        if (customerName.trim().isEmpty()) throw new IllegalArgumentException("客户名称不能为空");  // 必填校验
        if (container.trim().isEmpty()) throw new IllegalArgumentException("柜号不能为空");  // 必填校验
        String id = ft.store.flow.FlowModeStore.createTaskFromMode(cid, modeId,  // 增：落库
                Web.param(req, "customer_id", ""), customerName, container,
                Web.param(req, "cutoff", ""), Web.param(req, "start_date", ""),
                Web.param(req, "remark", ""), userId(req));
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 成功标记
        m.put("id", id);  // 新任务 id
        json(res, m);  // 输出 JSON
    }  // flowTaskFromMode 结束

    // ---------------- 工具 ----------------

    private static String userId(HttpServletRequest req) {  // 功能：从会话取用户 id（未登录空串）
        Map<String, Object> u = Web.user(req);  // 当前用户
        return u == null ? "" : String.valueOf(u.get("id"));  // null 安全取 id
    }  // 方法结束

    private static int parseInt(String s, int def) {  // 功能：解析整数（非法回退默认值）
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }  // 解析失败用默认值
    }  // 方法结束

    private static boolean parseBool(String s, boolean def) {  // 功能：解析布尔（1/true 为真，0/false 为假）
        if (s == null || s.trim().isEmpty()) return def;  // 空值用默认值
        String v = s.trim().toLowerCase();  // 统一小写
        if ("1".equals(v) || "true".equals(v) || "yes".equals(v)) return true;  // 真值
        if ("0".equals(v) || "false".equals(v) || "no".equals(v)) return false;  // 假值
        return def;  // 其他值用默认值
    }  // 方法结束

    private static Map<String, String> fields(HttpServletRequest req, String... names) {  // 功能：按白名单收集请求参数
        Map<String, String> f = new LinkedHashMap<String, String>();  // 参数 Map
        for (String n : names) {  // 遍历白名单字段
            String v = req.getParameter(n);  // 读原始值
            if (v != null) f.put(n, v);  // 只保留非 null 值
        }  // 循环结束
        return f;  // 返回收集结果
    }  // 方法结束
}  // 结束桌面 API Servlet
