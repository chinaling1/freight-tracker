package ft.store.flow;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import ft.db.Db;
import ft.store.customer.CustomerStore;
import ft.service.core.FlowSchedule;
import ft.util.Codec;

/**
 * 任务存储（FlowTaskStore）：任务实例的创建与编辑。
 *
 * <p>数据表：core.process_instances（任务主表）与 core.instance_nodes（写入节点）。</p>
 *
 * <p>职责边界：</p>
 * <ul>
 *   <li>创建任务（实例 + 按模板或客户节点生成 instance_nodes）与编辑任务（重算计划时间）；</li>
 *   <li>客户查找/建档委托 {@link ft.store.customer.CustomerStore}；任务列表与看板计数在 {@link FlowBoardStore}；</li>
 *   <li>不修改模板定义、不处理节点状态流转与提醒。</li>
 * </ul>
 *
 * <p>典型调用链：DesktopApiServlet → 本类；
 * FlowModeStore.createTaskFromMode → 本类 insertInstance / insertNodes。</p>
 */
public final class FlowTaskStore {

    private FlowTaskStore() {}

    /** 兼容旧调用：未指定开始日期时节点计划时间留空。 */
    public static String createTask(String companyId, String customerId, String customerName,
            String bizType, String containerNo, String cutoff, String remark, String operator) throws Exception {
        return createTask(companyId, customerId, customerName, bizType, containerNo, cutoff, null, remark, operator);
    }

    /**
     * 创建任务并绑定流程节点。
     * startDate 为流程开始日期（写入 process_instances.start_at），
     * 每个节点的 planned_start_at = startDate + 节点 offset，便于提醒扫描。
     */
    public static String createTask(String companyId, String customerId, String customerName,
            String bizType, String containerNo, String cutoff, String startDate,
            String remark, String operator) throws Exception {
        String id = Codec.ulid();
        String no = "FT-" + System.currentTimeMillis();
        FlowTemplateStore.ensureTemplates(companyId);
        try (Connection c = Db.get()) {
            // 客户联想建档：customer_id 为空或库中不存在时，按名称自动创建客户
            customerId = CustomerStore.resolveCustomer(c, companyId, customerId, customerName, operator);
            // 客户自定义节点优先于业务类型模板
            List<Map<String, Object>> nodes = FlowTemplateStore.templateNodes(c, companyId, bizType, customerId);
            // process_instances.template_id / template_version_id 均非空，先取模板头。
            // 必须按模板序号（TPL-1..TPL-4）定位：普通柜与国外海运的 biz_type 同为
            // sea_export_fcl，按业务类型查询会串模板。
            String[] tpl = FlowTemplateStore.templateIds(c, companyId, FlowValues.templateIndex(bizType));
            insertInstance(c, companyId, id, no, tpl[0], tpl[1], FlowValues.bizCode(bizType), customerId,
                    customerName, containerNo, cutoff, startDate, remark, operator);
            insertNodes(c, companyId, id, nodes, startDate, operator);
        }
        return id;
    }


    /** 写任务主表；si_cutoff 只作业务字段保存，绝不参与节点排期。 */
    static void insertInstance(Connection c, String companyId, String id, String no,
            String templateId, String versionId, String biz, String customerId, String customerName,
            String containerNo, String cutoff, String startDate, String remark, String operator) throws Exception {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO core.process_instances(id,company_id,instance_no,template_id,template_version_id,"
              + "biz_type,title,customer_id,customer_name,mbl_no,status,si_cutoff,start_at,cargo_desc,created_by) "
              + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
            ps.setString(1, id);
            ps.setString(2, companyId);
            ps.setString(3, no);
            ps.setString(4, templateId);
            ps.setString(5, versionId);
            ps.setString(6, biz);
            ps.setString(7, customerName + " · " + containerNo);
            ps.setString(8, customerId);
            ps.setString(9, customerName);
            ps.setString(10, containerNo);
            ps.setString(11, FlowValues.ST_PENDING);
            ps.setTimestamp(12, FlowValues.ts(cutoff));
            ps.setTimestamp(13, FlowValues.ts(startDate));
            ps.setString(14, remark);
            ps.setString(15, operator);
            ps.executeUpdate();
        }
    }

    /**
     * 写实例节点：用 FlowSchedule 从 start_at 正向推算 planned_start_at / planned_end_at。
     * planned_anchor_at 记录推算锚点，便于 UI 解释「这个时间怎么来的」。
     */
    static void insertNodes(Connection c, String companyId, String instanceId,
            List<Map<String, Object>> nodes, String startDate, String operator) throws Exception {
        List<FlowSchedule.PlannedNode> plan = FlowSchedule.computePlan(
                FlowValues.ts(startDate), FlowValues.toNodeDefs(nodes));
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO core.instance_nodes(id,company_id,instance_id,node_key,name,node_type,status,sort_no,"
              + "planned_start_at,planned_end_at,planned_anchor_type,planned_anchor_at,planned_anchor_field_key,"
              + "planned_duration_minutes,sla_minutes,reminder_enabled,created_by) "
              + "VALUES(?,?,?,?,?,'task','pending',?,?,?,'field_date',?,'start_at',?,?,?,?)")) {
            for (int i = 0; i < nodes.size() && i < plan.size(); i++) {
                Map<String, Object> nd = nodes.get(i);
                FlowSchedule.PlannedNode p = plan.get(i);
                double hours = p.def.offsetFromStartHours;
                ps.setString(1, Codec.ulid());
                ps.setString(2, companyId);
                ps.setString(3, instanceId);
                ps.setString(4, String.valueOf(nd.get("node_key")));
                ps.setString(5, p.def.name);
                ps.setInt(6, nd.get("sort_no") instanceof Number
                        ? ((Number) nd.get("sort_no")).intValue() : p.sortNo);
                ps.setTimestamp(7, FlowValues.toTs(p.plannedStartAt));
                ps.setTimestamp(8, FlowValues.toTs(p.plannedEndAt));
                ps.setTimestamp(9, FlowValues.ts(startDate));
                ps.setInt(10, p.def.durationMinutes);
                ps.setInt(11, (int) Math.round(hours * 60));
                ps.setBoolean(12, p.def.reminderEnabled);
                ps.setString(13, operator);
                ps.executeUpdate();
            }
        }
    }

    /** 兼容旧调用，未传客户名称时按 customer_id 查档案。 */
    public static void updateTask(String id, String customerId, String container,
            String cutoff, String biz, String startDate) throws Exception {
        updateTask(id, customerId, null, container, cutoff, biz, startDate, "system");
    }

    /**
     * 编辑任务：客户 / 柜号 / 截关时间 / 业务类型 / 开始日期。
     * 开始日期变化后按当前生效节点定义（客户自定义优先）重算全部 planned_start_at。
     */
    public static void updateTask(String id, String customerId, String customerName, String container,
            String cutoff, String biz, String startDate, String operator) throws Exception {
        try (Connection c = Db.get()) {
            String companyId = "", oldCustomerName = "", oldBiz = "";
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT company_id, customer_name, biz_type FROM core.process_instances "
                  + "WHERE id=? AND deleted_at IS NULL")) {
                ps.setString(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new IllegalArgumentException("任务不存在或已被删除");
                    companyId = rs.getString(1);
                    oldCustomerName = rs.getString(2) == null ? "" : rs.getString(2);
                    oldBiz = rs.getString(3);
                }
            }
            String resolvedName = customerName == null || customerName.trim().isEmpty()
                    ? oldCustomerName : customerName.trim();
            if (customerId == null || customerId.trim().isEmpty()) {
                customerId = CustomerStore.ensureCustomer(c, companyId, resolvedName, operator);
            } else {
                int exists = 0;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT COUNT(*) FROM core.customers WHERE id=? AND deleted_at IS NULL")) {
                    ps.setString(1, customerId);
                    try (ResultSet rs = ps.executeQuery()) { if (rs.next()) exists = rs.getInt(1); }
                }
                if (exists == 0) customerId = CustomerStore.ensureCustomer(c, companyId, resolvedName, operator);
            }
            String code = biz == null || biz.trim().isEmpty() ? oldBiz : FlowValues.bizCode(biz);
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE core.process_instances SET customer_id=?, customer_name=?, mbl_no=?, biz_type=?, "
                  + "title=?, si_cutoff=?, start_at=?, updated_at=SYSUTCDATETIME(), updated_by=? "
                  + "WHERE id=? AND deleted_at IS NULL")) {
                ps.setString(1, customerId);
                ps.setString(2, resolvedName);
                ps.setString(3, container);
                ps.setString(4, code);
                ps.setString(5, resolvedName + " · " + container);
                ps.setTimestamp(6, FlowValues.ts(cutoff));
                ps.setTimestamp(7, FlowValues.ts(startDate));
                ps.setString(8, operator);
                ps.setString(9, id);
                ps.executeUpdate();
            }
            List<Map<String, Object>> defs = nodeDefsForUpdate(c, companyId, id, code, customerId);
            List<FlowSchedule.PlannedNode> plan = FlowSchedule.computePlan(
                    FlowValues.ts(startDate), FlowValues.toNodeDefs(defs));
            if (FlowValues.ts(startDate) == null) {
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE core.instance_nodes SET planned_start_at=NULL, planned_end_at=NULL, planned_anchor_at=NULL, "
                      + "updated_at=SYSUTCDATETIME(), "
                      + "updated_by=? WHERE instance_id=? AND deleted_at IS NULL")) {
                    ps.setString(1, operator); ps.setString(2, id); ps.executeUpdate();
                }
            } else {
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE core.instance_nodes SET planned_start_at=?, planned_end_at=?, sla_minutes=?, "
                      + "planned_duration_minutes=?, planned_anchor_type='field_date', planned_anchor_at=?, "
                      + "planned_anchor_field_key='start_at', updated_at=SYSUTCDATETIME(), updated_by=? "
                      + "WHERE instance_id=? AND sort_no=? AND deleted_at IS NULL")) {
                    for (int i = 0; i < defs.size() && i < plan.size(); i++) {
                        FlowSchedule.PlannedNode p = plan.get(i);
                        Object sn = defs.get(i).get("sort_no");
                        int sortNo = sn instanceof Number ? ((Number) sn).intValue() : p.sortNo;
                        ps.setTimestamp(1, FlowValues.toTs(p.plannedStartAt));
                        ps.setTimestamp(2, FlowValues.toTs(p.plannedEndAt));
                        ps.setInt(3, (int) Math.round(p.def.offsetFromStartHours * 60));
                        ps.setInt(4, p.def.durationMinutes);
                        ps.setTimestamp(5, FlowValues.ts(startDate));
                        ps.setString(6, operator);
                        ps.setString(7, id);
                        ps.setInt(8, sortNo);
                        ps.executeUpdate();
                    }
                }
            }
        }
    }

    /**
     * 编辑任务时选取节点定义：标准模板任务用当前模板定义；
     * 自定义模式创建的任务（节点 key 与模板不一致）用实例节点快照，避免改期后被标准模板覆盖。
     */
    private static List<Map<String, Object>> nodeDefsForUpdate(Connection c, String companyId,
            String instanceId, String biz, String customerId) throws Exception {
        List<Map<String, Object>> existing = new ArrayList<Map<String, Object>>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT node_key, name, sort_no, planned_duration_minutes, sla_minutes, reminder_enabled "
              + "FROM core.instance_nodes WHERE instance_id=? AND deleted_at IS NULL ORDER BY sort_no")) {
            ps.setString(1, instanceId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("node_key", rs.getString("node_key"));
                    m.put("name", rs.getString("name"));
                    m.put("sort_no", Integer.valueOf(rs.getInt("sort_no")));
                    Object dm = rs.getObject("planned_duration_minutes");
                    m.put("duration_minutes", Integer.valueOf(FlowSchedule.defaultDurationMinutes(
                            dm == null ? null : Integer.valueOf(rs.getInt("planned_duration_minutes")))));
                    m.put("offset_hours", Double.valueOf(rs.getInt("sla_minutes") / 60.0));
                    m.put("reminder", Boolean.valueOf(rs.getBoolean("reminder_enabled")));
                    existing.add(m);
                }
            }
        }
        List<Map<String, Object>> tpl = FlowTemplateStore.templateNodes(c, companyId, biz, customerId);
        if (existing.isEmpty()) return tpl;
        if (!tpl.isEmpty()) {
            Set<String> keys = new HashSet<String>();
            for (Map<String, Object> n : existing) keys.add(String.valueOf(n.get("node_key")));
            boolean same = true;
            for (Map<String, Object> n : tpl) {
                if (!keys.contains(String.valueOf(n.get("node_key")))) { same = false; break; }
            }
            if (same) return tpl;
        }
        return existing;
    }

}
