package ft.service.app;  // 应用服务层：面向 Controller 的业务编排

import ft.service.core.ReminderEngine;  // 提醒扫描与已读
import ft.store.customer.CustomerStore;  // 客户联想数据
import ft.store.flow.FlowBoardStore;  // 看板统计与任务列表
import ft.store.flow.FlowModeStore;  // 自定义模式与模式节点
import ft.store.flow.FlowNodeStore;  // 任务节点、提醒、流转审计
import ft.store.flow.FlowTaskStore;  // 任务创建/编辑
import ft.store.flow.FlowTemplateNodeStore;  // 模板节点增改移动删除
import ft.store.flow.FlowTemplateStore;  // 标准模板兜底与按序号取节点
import ft.store.flow.FlowValues;  // 业务类型常量

import java.util.ArrayList;  // 模板结果列表
import java.util.LinkedHashMap;  // 有序结果 Map
import java.util.List;  // 集合类型
import java.util.Map;  // 普通 Java 值，不依赖 Servlet API

/**
 * 流程清单追踪应用服务（Model 层）。
 *
 * <p><b>职责</b>：看板统计、模板、任务、节点、提醒、自定义模式、流转审计与
 * 按模式建任务的全部业务编排。Controller 只负责取参与输出，业务判断集中在本服务。</p>
 *
 * <p><b>与其他层的关系</b>：供 {@code ft.web.servlet.FlowServlet} 与
 * {@code ft.web.servlet.DesktopApiServlet} 调用；内部调用
 * {@link FlowBoardStore}、{@link FlowTaskStore}、{@link FlowNodeStore}、
 * {@link FlowTemplateStore}、{@link FlowTemplateNodeStore}、{@link FlowModeStore}、
 * {@link ReminderEngine}；不接触 Servlet API，不 import javax.servlet.*。</p>
 *
 * <p><b>调用链</b>：Controller(Web.param/companyId/userId) → FlowService → Store/core →
 * 返回 Map/boolean → Controller json()/forward()。契约 1.3 中省略 companyId 的签名
 * 以重载方式保留（单参委托空公司 id），Web 端实际调用带 companyId 的重载以维持数据隔离。</p>
 */
public final class FlowService {  // 流程编排服务：看板/模板/任务/节点/提醒/模式统一入口

    private FlowService() {}  // 工具类禁止实例化

    /** 看板统计：ensureTemplates 兜底后返回 counts/tasks/reminders。 */
    public static Map<String, Object> summary(String companyId, String biz) throws Exception {  // 查：看板统计
        FlowTemplateStore.ensureTemplates(companyId);  // 兜底：确保四套标准模板存在
        Map<String, Object> m = ok();  // 结果
        m.put("counts", FlowBoardStore.counts(companyId, biz));  // 四列统计
        m.put("tasks", FlowBoardStore.tasks(companyId, biz, "全部").size());  // 任务总数
        m.put("reminders", FlowNodeStore.reminders(companyId).size());  // 待提醒数量
        return m;  // 返回
    }  // summary 结束

    /** 四种业务类型的标准模板节点（按模板序号查询，避免同名模板节点混淆）。 */
    public static Map<String, Object> templates(String companyId) throws Exception {  // 查：模板与节点
        FlowTemplateStore.ensureTemplates(companyId);  // 兜底确保标准模板存在
        List<Object> all = new ArrayList<Object>();  // 四种业务类型结果
        for (int i = 0; i < FlowValues.BIZ_TYPES.length; i++) {  // 遍历业务类型
            String biz = FlowValues.BIZ_TYPES[i];  // 中文业务类型
            Map<String, Object> t = new LinkedHashMap<String, Object>();  // 单类型结果
            t.put("biz_type", biz);  // 业务类型
            t.put("template_index", i);  // 模板序号
            // 模板管理界面必须按序号取节点：普通柜与国外海运同为 sea_export_fcl，
            // 用 biz_type 查询会把两份模板的节点混在一起。
            t.put("nodes", FlowTemplateStore.templateNodesByIndex(companyId, i));  // 按序号读节点
            all.add(t);  // 加入结果
        }  // 循环结束
        Map<String, Object> m = ok();  // 结果
        m.put("templates", all);  // 模板集合
        return m;  // 返回
    }  // templates 结束

    /** 契约签名：任务列表（全部状态）。 */
    public static Map<String, Object> tasks(String companyId, String biz) throws Exception {  // 查：任务列表
        return tasks(companyId, biz, "全部");  // 委托带状态重载
    }  // tasks 结束

    /** 任务列表，可按业务类型/状态筛选。 */
    public static Map<String, Object> tasks(String companyId, String biz, String status) throws Exception {  // 查：任务列表（含状态）
        Map<String, Object> m = ok();  // 结果
        m.put("tasks", FlowBoardStore.tasks(companyId, biz, status));  // 查库
        return m;  // 返回
    }  // tasks 结束

    /** Web 看板页数据：tasks/counts/reminders/templates（页面下拉用业务类型数组）。 */
    public static Map<String, Object> pageData(String companyId) throws Exception {  // 查：Web flow.jsp 模型
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 页面数据
        m.put("tasks", FlowBoardStore.tasks(companyId, "全部", "全部"));  // 全部任务
        m.put("counts", FlowBoardStore.counts(companyId, "全部"));  // 四列统计
        m.put("reminders", FlowNodeStore.reminders(companyId));  // 待提醒节点
        FlowTemplateStore.ensureTemplates(companyId);  // 兜底：确保模板存在
        m.put("templates", FlowValues.BIZ_TYPES);  // 业务类型下拉
        return m;  // 返回
    }  // pageData 结束

    /** 创建任务并绑定模板节点；fields 取 customer_id/customer_name/biz/container/cutoff/start_date/remark。 */
    public static Map<String, Object> createTask(String companyId, Map<String, String> fields, String userId) throws Exception {  // 增：创建任务
        String customerName = str(fields, "customer_name");  // 客户名称
        String container = str(fields, "container");  // 柜号/订单号
        if (customerName.trim().isEmpty()) throw new IllegalArgumentException("客户名称不能为空");  // 必填
        if (container.trim().isEmpty()) throw new IllegalArgumentException("柜号不能为空");  // 必填
        String id = FlowTaskStore.createTask(companyId, str(fields, "customer_id"), customerName,  // 落库
                str(fields, "biz", FlowValues.BIZ_TYPES[0]), container, str(fields, "cutoff"),
                str(fields, "start_date"), str(fields, "remark"), userId);  // 创建并返回新 id
        Map<String, Object> m = ok();  // 结果
        m.put("id", id);  // 新任务 id
        return m;  // 返回
    }  // createTask 结束

    /** 编辑任务（客户/柜号/截关/业务类型/开始日期）；返回 true 表示已落库。 */
    public static boolean updateTask(String companyId, String id, Map<String, String> fields, String userId) throws Exception {  // 改：编辑任务
        if (id == null || id.isEmpty()) throw new IllegalArgumentException("任务 ID 不能为空");  // 任务 id 必填
        FlowTaskStore.updateTask(id, str(fields, "customer_id"), str(fields, "customer_name"),  // 落库
                str(fields, "container"), str(fields, "cutoff"), str(fields, "biz"),
                str(fields, "start_date"), userId);  // 操作人
        return true;  // 完成
    }  // updateTask 结束

    /** 契约签名：节点清单（不隔离公司，仅供 Model 层单测/桌面兼容调用）。 */
    public static Map<String, Object> nodes(String taskId) throws Exception {  // 查：节点清单（兼容签名）
        return nodes("", taskId);  // 委托带公司 id 重载
    }  // nodes 结束

    /** Web/桌面实际使用：按公司隔离读取任务节点。 */
    public static Map<String, Object> nodes(String companyId, String taskId) throws Exception {  // 查：节点清单
        Map<String, Object> m = ok();  // 结果
        m.put("nodes", FlowNodeStore.nodes(companyId, taskId));  // 查库
        return m;  // 返回
    }  // nodes 结束

    /** 契约签名：完成/重开节点（兼容签名）。 */
    public static void setNodeStatus(String nodeId, String status, String userId) throws Exception {  // 改：节点状态（兼容签名）
        setNodeStatus("", nodeId, status, userId);  // 委托重载
    }  // setNodeStatus 结束

    /** 完成/重开节点，并联动任务状态。 */
    public static void setNodeStatus(String companyId, String nodeId, String status, String userId) throws Exception {  // 改：节点状态
        FlowNodeStore.setNodeStatus(companyId, nodeId, status, userId);  // 落库
    }  // setNodeStatus 结束

    /** 契约签名：节点改期（兼容签名）。 */
    public static void rescheduleNode(String nodeId, String plannedAt, String userId) throws Exception {  // 改：节点改期（兼容签名）
        rescheduleNode("", nodeId, plannedAt, userId);  // 委托重载
    }  // rescheduleNode 结束

    /** 节点改期：planned_start_at 变更，不影响完成状态。 */
    public static void rescheduleNode(String companyId, String nodeId, String plannedAt, String userId) throws Exception {  // 改：节点改期
        FlowNodeStore.setNodePlanned(companyId, nodeId, plannedAt, userId);  // 落库
    }  // rescheduleNode 结束

    /** 客户下拉联想数据（kw 为预留筛选参数，沿用原行为不过滤）。 */
    public static Map<String, Object> customers(String companyId, String kw) throws Exception {  // 查：客户联想
        Map<String, Object> m = ok();  // 结果
        m.put("customers", CustomerStore.allCustomers(companyId));  // 全部客户（按公司隔离）
        return m;  // 返回
    }  // customers 结束

    /** 提醒待办列表（含 urgency 预留参数，原行为为返回全部）+ 逾期/未读统计。 */
    public static Map<String, Object> reminders(String companyId, String urgency) throws Exception {  // 查：提醒列表
        Map<String, Object> m = ok();  // 结果
        m.put("reminders", FlowNodeStore.reminders(companyId));  // 待办
        m.put("counts", FlowNodeStore.notificationCounts(companyId));  // 统计
        return m;  // 返回
    }  // reminders 结束

    /** 标记通知已读。 */
    public static void notificationRead(String companyId, String id) throws Exception {  // 改：通知已读
        ReminderEngine.markRead(companyId, id);  // 落库
    }  // notificationRead 结束

    /** 契约签名：稍后提醒（兼容签名）。 */
    public static void snooze(String nodeId, int minutes) throws Exception {  // 改：稍后提醒（兼容签名）
        snooze("", nodeId, minutes);  // 委托重载
    }  // snooze 结束

    /** 稍后提醒：node_id + minutes（30/60），最多 3 次（校验在 Store）。 */
    public static void snooze(String companyId, String nodeId, int minutes) throws Exception {  // 改：稍后提醒
        FlowNodeStore.snoozeNode(companyId, nodeId, minutes);  // 落库
    }  // snooze 结束

    /** 立即执行一次提醒扫描，返回 added 与最新 counts。 */
    public static Map<String, Object> scanReminders(String companyId) throws Exception {  // 增：提醒扫描
        int added = ReminderEngine.scan(companyId);  // 扫描（幂等）
        Map<String, Object> m = ok();  // 结果
        m.put("added", added);  // 新增通知数
        m.put("counts", FlowNodeStore.notificationCounts(companyId));  // 最新统计
        return m;  // 返回
    }  // scanReminders 结束

    /** 模板节点新增：biz 中文业务类型，offsetHours 为建议提前小时。 */
    public static void tplNodeAdd(String companyId, String biz, String name, int offsetHours,  // 增：模板节点
                                  boolean reminder, String userId) throws Exception {
        FlowTemplateNodeStore.addTemplateNode(companyId, biz, name, offsetHours, reminder, userId);  // 落库
    }  // tplNodeAdd 结束

    /** 模板节点编辑：名称 / 提前小时 / 提醒开关。 */
    public static void tplNodeUpdate(String companyId, String nodeId, String name,  // 改：模板节点
                                     int offsetHours, boolean reminder) throws Exception {
        FlowTemplateNodeStore.updateTemplateNode(companyId, nodeId, name, offsetHours, reminder);  // 落库
    }  // tplNodeUpdate 结束

    /** 模板节点上移/下移：direction 取 up/down。 */
    public static void tplNodeMove(String companyId, String nodeId, String direction) throws Exception {  // 改：事务换序
        FlowTemplateNodeStore.moveTemplateNode(companyId, nodeId, direction);  // 落库
    }  // tplNodeMove 结束

    /** 模板节点删除（软删除）。 */
    public static void tplNodeDelete(String companyId, String nodeId) throws Exception {  // 删：模板节点
        FlowTemplateNodeStore.deleteTemplateNode(companyId, nodeId);  // 落库
    }  // tplNodeDelete 结束

    /** 恢复内置标准模板节点。 */
    public static void tplNodeRestore(String companyId, String biz) throws Exception {  // 恢复：内置模板
        FlowTemplateNodeStore.restoreDefaultTemplate(companyId, biz);  // 落库
    }  // tplNodeRestore 结束

    /** 某流程实例的全量流转审计（节点详情面板用）。 */
    public static Map<String, Object> transitions(String companyId, String instanceId) throws Exception {  // 查：流转历史
        Map<String, Object> m = ok();  // 结果
        m.put("transitions", FlowNodeStore.nodeTransitions(companyId, instanceId));  // 查库
        return m;  // 返回
    }  // transitions 结束

    /** 自定义模式列表（含节点数）。 */
    public static Map<String, Object> modes(String companyId) throws Exception {  // 查：模式列表
        Map<String, Object> m = ok();  // 结果
        m.put("modes", FlowModeStore.listModes(companyId));  // 查库
        return m;  // 返回
    }  // modes 结束

    /** 新增自定义模式：fields 取 code/name/biz_type/scope/status/description。 */
    public static Map<String, Object> modeCreate(String companyId, Map<String, String> fields, String userId) throws Exception {  // 增：模式
        String id = FlowModeStore.createMode(companyId, str(fields, "code"), str(fields, "name"),  // 落库
                str(fields, "biz_type", FlowValues.BIZ_TYPES[0]), str(fields, "scope", "global"),
                str(fields, "status", "draft"), str(fields, "description"), userId);  // 操作人
        Map<String, Object> m = ok();  // 结果
        m.put("id", id);  // 新模式 id
        return m;  // 返回
    }  // modeCreate 结束

    /** 编辑自定义模式。 */
    public static void modeUpdate(String companyId, Map<String, String> fields, String userId) throws Exception {  // 改：模式
        FlowModeStore.updateMode(companyId, str(fields, "id"), str(fields, "code"), str(fields, "name"),  // 落库
                str(fields, "biz_type", FlowValues.BIZ_TYPES[0]), str(fields, "scope", "global"),
                str(fields, "status", "draft"), str(fields, "description"), userId);  // 操作人
    }  // modeUpdate 结束

    /** 软删除自定义模式及其节点。 */
    public static void modeDelete(String companyId, String id, String userId) throws Exception {  // 删：模式
        FlowModeStore.deleteMode(companyId, id, userId);  // 落库
    }  // modeDelete 结束

    /** 模式节点列表：offset_from_start_hours 为距任务启动小时数。 */
    public static Map<String, Object> modeNodes(String companyId, String modeId) throws Exception {  // 查：模式节点
        Map<String, Object> m = ok();  // 结果
        m.put("nodes", FlowModeStore.modeNodes(companyId, modeId));  // 查库
        return m;  // 返回
    }  // modeNodes 结束

    /** 新增模式节点：offset_hours=距启动小时数（首节点填 0）。 */
    public static void modeNodeAdd(String companyId, Map<String, String> fields, String userId) throws Exception {  // 增：模式节点
        FlowModeStore.addModeNode(companyId, str(fields, "mode_id"), str(fields, "node_key"),  // 落库
                str(fields, "name"), parseInt(str(fields, "offset_hours"), 0),
                parseInt(str(fields, "duration_minutes"), 30),
                parseBool(str(fields, "reminder"), true), userId);  // 操作人
    }  // modeNodeAdd 结束

    /** 编辑模式节点：名称 / 距启动小时数 / 耗时 / 提醒。 */
    public static void modeNodeUpdate(String companyId, Map<String, String> fields, String userId) throws Exception {  // 改：模式节点
        FlowModeStore.updateModeNode(companyId, str(fields, "node_id"), str(fields, "name"),  // 落库
                parseInt(str(fields, "offset_hours"), 0), parseInt(str(fields, "duration_minutes"), 30),
                parseBool(str(fields, "reminder"), true), userId);  // 操作人
    }  // modeNodeUpdate 结束

    /** 软删除模式节点。 */
    public static void modeNodeDelete(String companyId, String nodeId, String userId) throws Exception {  // 删：模式节点
        FlowModeStore.deleteModeNode(companyId, nodeId, userId);  // 落库
    }  // modeNodeDelete 结束

    /** 按自定义模式创建任务：节点计划时间从 start_date 正向推算。 */
    public static Map<String, Object> taskFromMode(String companyId, Map<String, String> fields, String userId) throws Exception {  // 增：按模式建任务
        String modeId = str(fields, "mode_id");  // 模式 id
        if (modeId.isEmpty()) throw new IllegalArgumentException("模式 ID 不能为空");  // 必填
        String customerName = str(fields, "customer_name");  // 客户名称
        String container = str(fields, "container");  // 柜号
        if (customerName.trim().isEmpty()) throw new IllegalArgumentException("客户名称不能为空");  // 必填
        if (container.trim().isEmpty()) throw new IllegalArgumentException("柜号不能为空");  // 必填
        String id = FlowModeStore.createTaskFromMode(companyId, modeId, str(fields, "customer_id"),  // 落库
                customerName, container, str(fields, "cutoff"), str(fields, "start_date"),
                str(fields, "remark"), userId);  // 操作人
        Map<String, Object> m = ok();  // 结果
        m.put("id", id);  // 新任务 id
        return m;  // 返回
    }  // taskFromMode 结束

    private static Map<String, Object> ok() {  // 构造成功骨架
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 有序结果
        m.put("ok", true);  // 桌面 API 成功标记
        return m;  // 返回
    }  // ok 结束

    private static String str(Map<String, String> f, String key) {  // 取字段，缺失按空串
        String v = f.get(key);  // 取值
        return v == null ? "" : v;  // null 安全
    }  // str 结束

    private static String str(Map<String, String> f, String key, String def) {  // 取字段，缺失用默认值
        String v = f.get(key);  // 取值
        return (v == null || v.isEmpty()) ? def : v;  // 空值回退
    }  // str 结束

    private static int parseInt(String s, int def) {  // 解析整数，非法回退默认值
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }  // 解析失败用默认值
    }  // parseInt 结束

    private static boolean parseBool(String s, boolean def) {  // 解析布尔（1/true 为真，0/false 为假）
        if (s == null || s.trim().isEmpty()) return def;  // 空值用默认值
        String v = s.trim().toLowerCase();  // 统一小写
        if ("1".equals(v) || "true".equals(v) || "yes".equals(v)) return true;  // 真值
        if ("0".equals(v) || "false".equals(v) || "no".equals(v)) return false;  // 假值
        return def;  // 其他值用默认值
    }  // parseBool 结束
}  // 类结束
