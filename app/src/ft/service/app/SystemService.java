package ft.service.app;  // 应用服务层：面向 Controller 的业务编排

import ft.app.Config;  // 页面标题/版本
import ft.service.security.Password;  // Argon2id 口令校验
import ft.store.customer.CustomFieldStore;  // 自定义字段定义
import ft.store.system.ConfigStore;  // 字典/视图/表单/打印/提醒规则
import ft.store.system.UserStore;  // 账号查询与失败计数

import java.util.HashMap;  // 字段定义表单
import java.util.HashSet;  // 权限集合
import java.util.LinkedHashMap;  // 有序结果
import java.util.Map;  // 普通 Java 值，不依赖 Servlet API
import java.util.Set;  // 权限类型

/**
 * 系统能力应用服务（Model 层）。
 *
 * <p><b>职责</b>：登录校验（账号状态/锁定/口令/失败计数）、权限集合生成、
 * whoami、字典/配置读取、自定义能力管理页的数据装配与写操作编排。</p>
 *
 * <p><b>与其他层的关系</b>：供 {@code LoginServlet}、{@code DesktopApiServlet}、
 * {@code AdminConfigServlet} 调用；内部调用 {@link UserStore}、{@link Password}、
 * {@link ConfigStore}、{@link CustomFieldStore}；Session 写入与 Flash 仍由 Controller 负责，
 * 本服务不 import javax.servlet.*。</p>
 *
 * <p><b>调用链</b>：Controller 取参 → SystemService.login/configPage/configWrite →
 * Store/security → 返回 Map/提示 → Controller 写 Session 或转发/输出 JSON。</p>
 */
public final class SystemService {  // 系统服务：登录、权限、字典与自定义配置编排

    private SystemService() {}  // 工具类禁止实例化

    /** 登录结果码：ok/bad/status/locked，Web 与桌面端各自映射为原中文提示。 */
    public static Map<String, Object> login(String username, String password, String ip) throws Exception {  // 查改：登录校验
        Map<String, Object> r = new LinkedHashMap<String, Object>();  // 结果
        if (username == null || username.isEmpty() || password == null) {  // 必填（空口令仍交verify计数，保持桌面端原行为）
            r.put("result", "bad");  // 统一按凭据错误处理
            return r;  // 返回
        }  // 校验结束
        Map<String, Object> u = UserStore.findByUsername(username);  // 按用户名查账号
        if (u == null) {  // 账号不存在
            r.put("result", "bad");  // 不暴露用户名是否存在
            return r;  // 返回
        }  // 账号分支结束
        String status = String.valueOf(u.get("status"));  // 账号状态
        if (!"active".equals(status)) {  // 状态必须 active
            r.put("result", "status");  // 状态异常
            r.put("status", status);  // 原样回传状态值
            return r;  // 返回
        }  // 状态分支结束
        if (UserStore.isLocked(u)) {  // 连续失败锁定期
            r.put("result", "locked");  // 已锁定
            return r;  // 返回
        }  // 锁定分支结束
        String uid = String.valueOf(u.get("id"));  // 用户 id
        if (!Password.verify(password, String.valueOf(u.get("password_hash")))) {  // 校验口令
            UserStore.onLoginFailed(uid);  // 失败计数 +1（5 次锁 15 分钟）
            r.put("result", "bad");  // 凭据错误
            return r;  // 返回
        }  // 口令分支结束
        UserStore.onLoginSuccess(uid, ip);  // 重置失败计数并记录登录时间/IP
        Map<String, Object> su = new LinkedHashMap<String, Object>();  // 只放必要的会话字段
        su.put("id", u.get("id"));  // 用户 id
        su.put("company_id", u.get("company_id"));  // 所属公司
        su.put("username", u.get("username"));  // 登录名
        su.put("display_name", u.get("display_name"));  // 显示名
        r.put("result", "ok");  // 成功
        r.put("user", su);  // 会话用户数据
        r.put("inputUsername", username);  // 桌面端按输入名判断 admin（沿用原行为）
        r.put("storedUsername", String.valueOf(u.get("username")));  // Web 端按库内名判断 admin
        return r;  // 返回
    }  // login 结束

    /** 权限集合：四个基础权限 + admin 的 system:manage。 */
    public static Set<String> permissions(String username) {  // 生成权限
        Set<String> perms = new HashSet<String>();  // 权限集合
        perms.add("customer:read"); perms.add("customer:write");  // 客户读写
        perms.add("contact:read"); perms.add("contact:write");  // 联系人读写
        if ("admin".equalsIgnoreCase(username)) perms.add("system:manage");  // 管理员
        return perms;  // 返回
    }  // permissions 结束

    /** whoami：返回当前用户与权限，键名与桌面 API 原响应一致。 */
    public static Map<String, Object> whoami(Map<String, Object> user, Set<String> perms) {  // 查：当前身份
        Map<String, Object> m = ok();  // 结果
        m.put("user", user);  // 会话用户
        m.put("perms", perms);  // 权限集合
        return m;  // 返回
    }  // whoami 结束

    /** 桌面端配置：标题与版本。 */
    public static Map<String, Object> config() {  // 查：桌面配置
        Map<String, Object> m = ok();  // 结果
        m.put("title", Config.get("ui.title", Config.APP_NAME));  // 标题
        m.put("version", Config.VERSION);  // 版本
        return m;  // 返回
    }  // config 结束

    /** 字典表列表（桌面下拉用）。 */
    public static Map<String, Object> dictionaries(String companyId) throws Exception {  // 查：字典
        Map<String, Object> m = ok();  // 结果
        m.put("items", ConfigStore.dictionaries(companyId));  // 字典数据
        return m;  // 返回
    }  // dictionaries 结束

    /** 自定义能力管理页模型（不含 title 之外的页面装饰与 Flash，由 Controller 补）。 */
    public static Map<String, Object> configPage(String companyId, String tab, String entity, String dict) throws Exception {  // 查：配置页
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 页面模型
        m.put("title", Config.get("ui.title", Config.APP_NAME));  // 页面标题
        m.put("tab", tab);  // 当前选项卡
        m.put("entity", entity);  // 当前实体
        if ("fields".equals(tab)) {  // 自定义字段
            m.put("fields", CustomFieldStore.listFields(companyId, entity));  // 字段定义
        } else if ("dict".equals(tab)) {  // 数据字典
            m.put("dicts", ConfigStore.dictionaries(companyId));  // 字典表
            m.put("items", ConfigStore.dictItems(dict, companyId));  // 字典项
            m.put("dict", dict);  // 当前字典编码
        } else if ("views".equals(tab)) {  // 列表视图
            m.put("views", ConfigStore.listViews(companyId, entity));  // 视图列表
        } else if ("forms".equals(tab)) {  // 表单布局
            m.put("forms", ConfigStore.formLayouts(companyId, entity));  // 布局列表
        } else if ("print".equals(tab)) {  // 打印模板
            m.put("templates", ConfigStore.printTemplates(companyId, entity));  // 模板列表
        } else if ("alerts".equals(tab)) {  // 提醒规则
            m.put("rules", ConfigStore.alertRules(companyId));  // 规则列表
        }  // 选项卡分支结束
        return m;  // 返回
    }  // configPage 结束

    /** 配置写操作：返回用于 Flash 的中文提示；未知动作抛 IllegalArgumentException（400）。 */
    public static String configWrite(String companyId, String userId, String act, String entity,  // 增改：配置写入
                                     Map<String, String> p) throws Exception {
        if ("field_add".equals(act)) {  // 新增自定义字段
            Map<String, String> f = new HashMap<String, String>();  // 字段定义表单
            f.put("entity", entity);  // 所属实体
            f.put("code", str(p, "code"));  // 字段编码
            f.put("label", str(p, "label"));  // 显示名
            f.put("field_type", str(p, "field_type", "text"));  // 类型
            f.put("is_required", str(p, "is_required", "0"));  // 必填
            f.put("is_unique", str(p, "is_unique", "0"));  // 唯一
            f.put("is_filterable", str(p, "is_filterable", "1"));  // 可筛选
            f.put("is_listed", str(p, "is_listed", "1"));  // 列表显示
            f.put("default_value", nullable(p, "default_value", null));  // 默认值
            f.put("options_json", nullable(p, "options_json", null));  // 选项 JSON
            f.put("validation_json", nullable(p, "validation_json", null));  // 校验 JSON
            f.put("help_text", nullable(p, "help_text", null));  // 帮助说明
            f.put("sort_no", str(p, "sort_no", "0"));  // 排序号
            if (f.get("code").isEmpty() || f.get("label").isEmpty()) {  // 必填校验
                throw new IllegalArgumentException("字段编码与显示名必填");  // 业务异常
            }  // 校验结束
            if (!f.get("code").matches("[a-z][a-z0-9_]{1,63}")) {  // lower_snake 命名
                throw new IllegalArgumentException("字段编码需为小写字母开头的下划线命名");  // 命名异常
            }  // 命名结束
            CustomFieldStore.insertField(companyId, f, userId);  // 落库
            return "已新增自定义字段";  // 提示
        }  // 字段分支结束
        if ("field_disable".equals(act)) {  // 停用字段
            CustomFieldStore.disableField(str(p, "id"), companyId, userId);  // 落库
            return "已停用字段";  // 提示
        }  // 停用分支结束
        if ("dict_item_add".equals(act)) {  // 新增字典项
            ConfigStore.addDictItem(str(p, "dict", "CUSTOMER_STATUS"), companyId,  // 落库
                    str(p, "code"), str(p, "label"), parseInt(str(p, "sort_no"), 10));  // 编码/显示名/排序
            return "已新增字典项";  // 提示
        }  // 字典项分支结束
        if ("view_add".equals(act)) {  // 新增列表视图
            ConfigStore.saveListView(companyId, entity, str(p, "name", "未命名视图"),  // 落库
                    str(p, "columns_json", "[]"), nullable(p, "filters_json", null),
                    nullable(p, "sort_json", null), parseInt(str(p, "page_size"), 20),
                    "1".equals(str(p, "is_default", "0")));  // 默认视图
            return "已新增列表视图";  // 提示
        }  // 视图分支结束
        if ("print_add".equals(act)) {  // 新增打印模板
            ConfigStore.savePrintTemplate(companyId, entity, str(p, "name", "未命名模板"),  // 落库
                    str(p, "paper", "A4"), str(p, "orientation", "portrait"),
                    str(p, "template_html", "<p>${name}</p>"), "1".equals(str(p, "is_default", "0")));  // 默认模板
            return "已新增打印模板";  // 提示
        }  // 打印分支结束
        if ("alert_add".equals(act)) {  // 新增提醒规则
            ConfigStore.saveAlertRule(companyId, entity, str(p, "name", "未命名规则"),  // 落库
                    str(p, "trigger_expr", "1=1"), parseInt(str(p, "offset_minutes"), 0),
                    str(p, "channel", "inbox"), nullable(p, "recipients_json", null));  // 接收人
            return "已新增提醒规则";  // 提示
        }  // 提醒分支结束
        if ("alert_toggle".equals(act)) {  // 启停提醒规则
            ConfigStore.toggleAlertRule(str(p, "id"), companyId, "1".equals(str(p, "active", "0")));  // 落库
            return "已更新提醒规则";  // 提示
        }  // 启停分支结束
        throw new IllegalArgumentException("未知操作: " + act);  // 未知动作
    }  // configWrite 结束

    private static Map<String, Object> ok() {  // 构造成功骨架
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 有序结果
        m.put("ok", true);  // 桌面 API 成功标记
        return m;  // 返回
    }  // ok 结束

    private static String str(Map<String, String> p, String key) {  // 取字段，缺失空串
        String v = p.get(key);  // 取值
        return v == null ? "" : v;  // null 安全
    }  // str 结束

    private static String str(Map<String, String> p, String key, String def) {  // 取字段，缺失默认值
        String v = p.get(key);  // 取值
        return (v == null || v.isEmpty()) ? def : v;  // 空值回退
    }  // str 结束

    private static String nullable(Map<String, String> p, String key, String def) {  // 保留 null 语义的可选字段
        String v = p.get(key);  // 取值
        return (v == null || v.isEmpty()) ? def : v;  // 空值回退（可为 null）
    }  // nullable 结束

    private static int parseInt(String s, int def) {  // 解析整数，非法回退默认值
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }  // 解析失败用默认值
    }  // parseInt 结束
}  // 类结束
