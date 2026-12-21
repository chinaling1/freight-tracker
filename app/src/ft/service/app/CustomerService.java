package ft.service.app;  // 应用服务层：面向 Controller 的业务编排

import ft.store.customer.CustomFieldStore;  // 自定义字段定义与值
import ft.store.customer.CustomerStore;  // 客户主表存取

import java.util.ArrayList;  // 可见字段列表
import java.util.HashMap;  // 新增时空字段值
import java.util.LinkedHashMap;  // 有序模型
import java.util.List;  // 字段/行集合
import java.util.Map;  // 普通 Java 值，不依赖 Servlet API

/**
 * 客户业务编排服务（Model 层）。
 *
 * <p><b>职责</b>：客户列表分页（含自定义字段可见列与字段值）、编辑回显、
 * 新增/编辑（含乐观锁与自定义字段值）、软删除。校验失败抛
 * {@link IllegalArgumentException}，乐观锁冲突抛 {@link ConflictException}，
 * 由 Controller 映射为 400/409。</p>
 *
 * <p><b>与其他层的关系</b>：供 {@code ft.web.servlet.CustomerServlet} 与
 * {@code ft.web.servlet.DesktopApiServlet} 调用；内部调用
 * {@link CustomerStore}、{@link CustomFieldStore}；不接触 HttpServletRequest、
 * HttpServletResponse、HttpSession，也不 import javax.servlet.*。</p>
 *
 * <p><b>调用链</b>：Controller 取参 → CustomerService.list/save/softDelete →
 * Store → 返回 Map/id → Controller 输出 JSON 或转发 JSP。</p>
 */
public final class CustomerService {  // 客户编排服务：把 Web/桌面两端的客户流程统一到 Service

    private CustomerService() {}  // 工具类禁止实例化

    /** 乐观锁冲突信号：桌面端映射 409，Web 端转成带说明的业务异常。 */
    public static final class ConflictException extends IllegalStateException {  // 0 行更新=记录已被他人修改
        private static final long serialVersionUID = 1L;  // 序列化版本号

        public ConflictException() { super("记录已被他人修改，请刷新后重试"); }  // 固定中文提示
    }  // 冲突异常结束

    /** 客户列表：返回 ok/total/items，键名与桌面 API 原响应一致。 */
    public static Map<String, Object> list(String companyId, String kw, int offset, int limit) throws Exception {  // 查：分页列表
        Map<String, Object> m = ok();  // 结果 Map
        m.put("total", CustomerStore.count(companyId, kw));  // 总数
        m.put("items", CustomerStore.list(companyId, kw, offset, limit));  // 当前页数据
        return m;  // 返回
    }  // list 结束

    /**
     * 客户新增/编辑。id 为空新增，非空按 row_version（从 fields 中取）乐观锁更新；
     * fields 可额外携带 row_version，值集合由 Store 按白名单读取。
     */
    public static String save(String companyId, String id, Map<String, String> fields, String userId) throws Exception {  // 增改：统一入口
        String code = fields.get("code");  // 客户编码
        String name = fields.get("name");  // 客户名称
        if (code == null || code.isEmpty() || name == null || name.isEmpty()) {  // 必填校验
            throw new IllegalArgumentException("客户编码与名称必填");  // Web 端沿用原提示
        }  // 校验结束
        if (id == null || id.isEmpty()) {  // 新增分支
            return CustomerStore.insert(companyId, fields, userId);  // 落库并返回新 id
        }  // 新增结束
        long rv = parseLong(fields.get("row_version"), 0L);  // 乐观锁版本号
        if (!CustomerStore.update(id, fields, rv, userId)) {  // 更新 0 行=版本冲突
            throw new ConflictException();  // 抛冲突信号，Controller 映射 409
        }  // 冲突分支结束
        return id;  // 编辑返回原 id
    }  // save 结束

    /** Web 表单保存：在 save 基础上同步保存 cf_* 自定义字段值。 */
    public static String saveWithCustomFields(String companyId, String id, Map<String, String> fields,  // 增改：含自定义字段
                                              Map<String, String> posted, String userId) throws Exception {
        List<Map<String, Object>> defs = CustomFieldStore.listFields(companyId, CustomerStore.ENTITY);  // 字段定义
        String savedId = save(companyId, id, fields, userId);  // 先写主表（冲突时不会写自定义值）
        CustomFieldStore.saveValues(companyId, CustomerStore.ENTITY, savedId, defs, posted);  // 再写自定义字段值
        return savedId;  // 返回客户 id
    }  // saveWithCustomFields 结束

    /** 自定义字段定义列表（Web 表单按它收集 cf_* 值）。 */
    public static List<Map<String, Object>> fieldDefinitions(String companyId) throws Exception {  // 查：字段定义
        return CustomFieldStore.listFields(companyId, CustomerStore.ENTITY);  // 按公司隔离
    }  // fieldDefinitions 结束

    /** 编辑回显模型：row（空 Map 表示新增）、fields（字段定义）、values（自定义字段值）。 */
    public static Map<String, Object> form(String companyId, String id) throws Exception {  // 查：表单回显数据
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果
        m.put("row", id == null ? new LinkedHashMap<String, Object>() : CustomerStore.find(id));  // 主表数据
        m.put("fields", CustomFieldStore.listFields(companyId, CustomerStore.ENTITY));  // 字段定义
        m.put("values", id == null ? new HashMap<String, Object>()  // 新增：空值
                : CustomFieldStore.values(companyId, CustomerStore.ENTITY, id));  // 编辑：已有值
        return m;  // 返回
    }  // form 结束

    /** 列表页数据：rows（已补 cfv）、total、fields（仅可见列），页面标题/Flash 由 Controller 装配。 */
    public static Map<String, Object> page(String companyId, String kw, int page, int size) throws Exception {  // 查：Web 列表页数据
        int total = CustomerStore.count(companyId, kw);  // 总条数
        List<Map<String, Object>> rows = CustomerStore.list(companyId, kw, (page - 1) * size, size);  // 当前页
        List<Map<String, Object>> fields = CustomFieldStore.listFields(companyId, CustomerStore.ENTITY);  // 全部字段
        List<Map<String, Object>> shown = new ArrayList<Map<String, Object>>();  // 可见列
        for (Map<String, Object> f : fields) if (Boolean.TRUE.equals(f.get("is_listed"))) shown.add(f);  // 只保留 is_listed
        if (!shown.isEmpty()) {  // 有可见列才补值
            for (Map<String, Object> r : rows) {  // 逐行
                r.put("cfv", CustomFieldStore.values(companyId, CustomerStore.ENTITY, String.valueOf(r.get("id"))));  // 自定义字段值
            }  // 行循环结束
        }  // 补值结束
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果
        m.put("rows", rows);  // 数据行
        m.put("total", total);  // 总数
        m.put("fields", shown);  // 可见列
        return m;  // 返回
    }  // page 结束

    /** 软删除：只写 deleted_at/deleted_by，保留历史数据。 */
    public static void softDelete(String id, String userId) throws Exception {  // 删：软删除
        CustomerStore.softDelete(id, userId);  // 落库
    }  // softDelete 结束

    private static Map<String, Object> ok() {  // 构造成功骨架
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 有序结果
        m.put("ok", true);  // 桌面 API 成功标记
        return m;  // 返回
    }  // ok 结束

    private static long parseLong(String s, long def) {  // 解析版本号，非法回退默认
        try { return Long.parseLong(s); } catch (Exception e) { return def; }  // 解析失败用默认值
    }  // parseLong 结束
}  // 类结束
