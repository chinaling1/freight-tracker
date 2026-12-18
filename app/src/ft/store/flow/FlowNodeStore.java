package ft.store.flow;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import ft.db.Db;

/**
 * 节点存储（FlowNodeStore）：实例节点的状态、计划时间、稍后提醒与流转审计。
 *
 * <p>数据表：core.instance_nodes（状态/计划/稍后提醒），只读 log.instance_node_transitions。</p>
 *
 * <p>职责边界：</p>
 * <ul>
 *   <li>节点清单、完成/重开/跳过并派生任务状态、单节点手工改期、snooze；</li>
 *   <li>提醒待办（reminders）与通知统计（notificationCounts）由本类派生；</li>
 *   <li>不创建/编辑任务主表，不改模板定义，也不写自定义模式。</li>
 * </ul>
 *
 * <p>典型调用链：DesktopApiServlet / FlowPanels → 本类；
 * ReminderEngine → FlowNodeStore.snoozeNode。</p>
 */
public final class FlowNodeStore {

    private FlowNodeStore() {}

    /**
     * 读取实例节点流转审计（只增表 log.instance_node_transitions）。
     * action 受 CK_int_action 约束：enter/complete/skip/reject/rollback/reassign/reschedule。
     */
    public static List<Map<String, Object>> nodeTransitions(String companyId, String instanceId) throws Exception {
        String sql = "SELECT id, from_node_key, to_node_key, action, operator_id, reason, created_at "
                   + "FROM log.instance_node_transitions WHERE company_id=? AND instance_id=? "
                   + "ORDER BY created_at, id";
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId);
            ps.setString(2, instanceId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("id", rs.getString("id"));
                    m.put("from_node_key", rs.getString("from_node_key"));
                    m.put("to_node_key", rs.getString("to_node_key"));
                    m.put("action", rs.getString("action"));
                    m.put("operator_id", rs.getString("operator_id"));
                    m.put("reason", rs.getString("reason"));
                    m.put("created_at", rs.getTimestamp("created_at"));
                    out.add(m);
                }
            }
        }
        return out;
    }

    /** 兼容旧调用：仅按节点 ID 改期。 */
    public static void setNodePlanned(String nodeId, String plannedAt) throws Exception {
        setNodePlanned(null, nodeId, plannedAt, "system");
    }

    /** 节点改期：写 planned_start_at 并记录锚点来源，companyId 非空时做数据隔离。 */
    public static void setNodePlanned(String companyId, String nodeId, String plannedAt, String operator) throws Exception {
        String sql = "UPDATE core.instance_nodes SET planned_start_at=?, "
                   + "planned_end_at=DATEADD(minute, ISNULL(planned_duration_minutes,0), ?), planned_anchor_at=?, "
                   + "planned_anchor_type='field_date', planned_anchor_field_key='manual', "
                   + "updated_at=SYSUTCDATETIME(), updated_by=? "
                   + "WHERE id=? AND deleted_at IS NULL"
                   + (companyId == null || companyId.isEmpty() ? "" : " AND company_id=?");
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            Timestamp t = FlowValues.ts(plannedAt);
            ps.setTimestamp(1, t);
            ps.setTimestamp(2, t);
            ps.setTimestamp(3, t);
            ps.setString(4, operator);
            ps.setString(5, nodeId);
            if (companyId != null && !companyId.isEmpty()) ps.setString(6, companyId);
            ps.executeUpdate();
        }
    }

    /** 取任务的节点清单。 */
    public static List<Map<String, Object>> nodes(String companyId, String instanceId) throws Exception {
        String sql = "SELECT id, node_key, name, status, planned_start_at, planned_end_at, planned_anchor_at, "
                   + "planned_duration_minutes, sla_minutes, actual_end_at, blocked_reason "
                   + "FROM core.instance_nodes WHERE company_id=? AND instance_id=? AND deleted_at IS NULL ORDER BY sort_no";
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId); ps.setString(2, instanceId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("id", rs.getString("id"));
                    m.put("node_key", rs.getString("node_key"));
                    m.put("name", rs.getString("name"));
                    m.put("status", rs.getString("status"));
                    m.put("planned_start_at", rs.getTimestamp("planned_start_at"));
                    m.put("planned_end_at", rs.getTimestamp("planned_end_at"));
                    m.put("planned_anchor_at", rs.getTimestamp("planned_anchor_at"));
                    m.put("planned_duration_minutes", rs.getInt("planned_duration_minutes"));
                    m.put("offset_from_start_hours", Double.valueOf(rs.getInt("sla_minutes") / 60.0));
                    m.put("completed_at", rs.getTimestamp("actual_end_at"));
                    out.add(m);
                }
            }
        }
        return out;
    }

    /** UI 传入 DONE/completed 等写法统一映射为 CK_in_status 允许的小写枚举。 */
    private static String nodeStatus(String s) {
        if (s == null) return "pending";
        String v = s.trim().toLowerCase();
        if ("done".equals(v) || "completed".equals(v)) return "done";
        if ("running".equals(v)) return "running";
        if ("waiting".equals(v)) return "waiting";
        if ("skipped".equals(v)) return "skipped";
        if ("overdue".equals(v)) return "overdue";
        if ("terminated".equals(v)) return "terminated";
        return "pending";
    }

    /** 完成/重开节点，并联动更新任务状态（completed 时必须写 completed_at，满足 CK_pi_completed）。 */
    public static void setNodeStatus(String companyId, String nodeId, String status, String operator) throws Exception {
        String st = nodeStatus(status);
        String total = "(SELECT COUNT(*) FROM core.instance_nodes n WHERE n.instance_id=core.process_instances.id "
                     + "AND n.deleted_at IS NULL)";
        String done = "(SELECT COUNT(*) FROM core.instance_nodes n WHERE n.instance_id=core.process_instances.id "
                     + "AND n.status='done' AND n.deleted_at IS NULL)";
        try (Connection c = Db.get()) {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE core.instance_nodes SET status=?, actual_end_at=CASE WHEN ? IN ('done','skipped') THEN SYSUTCDATETIME() ELSE NULL END, "
                  + "updated_at=SYSUTCDATETIME(), updated_by=? WHERE id=? AND company_id=?")) {
                ps.setString(1, st); ps.setString(2, st); ps.setString(3, operator);
                ps.setString(4, nodeId); ps.setString(5, companyId);
                ps.executeUpdate();
            }
            // 根据节点完成情况刷新任务状态；全部完成时写 completed_at，避免违反 CK_pi_completed。
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE core.process_instances SET status=CASE "
                  + "WHEN " + total + "=0 THEN 'draft' "
                  + "WHEN " + done + "=" + total + " THEN 'completed' ELSE 'running' END, "
                  + "completed_at=CASE WHEN " + total + ">0 AND " + done + "=" + total
                  + " THEN SYSUTCDATETIME() ELSE NULL END, "
                  + "updated_at=SYSUTCDATETIME(), updated_by=? "
                  + "WHERE id=(SELECT instance_id FROM core.instance_nodes WHERE id=? AND company_id=?)")) {
                ps.setString(1, operator); ps.setString(2, nodeId); ps.setString(3, companyId);
                ps.executeUpdate();
            }
        }
    }

    /**
     * 提醒待办：从实例节点派生，按截止时间紧急程度排序。
     * 扩展返回 urgency（与 notification_logs.urgency 同码）、snooze_count、snooze_until、
     * notification_id（该节点最新未读通知）。节点状态枚举见 CK_in_status，done/skipped/terminated 均视为完成。
     */
    public static List<Map<String, Object>> reminders(String companyId) throws Exception {
        String due = "COALESCE(n.planned_start_at, i.si_cutoff)";
        String sql = "SELECT n.id AS node_id, n.name AS node_name, " + due + " AS due_at, "
                   + "n.snooze_until, n.snooze_count, "
                   + "CASE WHEN " + due + " < SYSUTCDATETIME() THEN 'overdue' "
                   + "     WHEN DATEDIFF(minute, SYSUTCDATETIME(), " + due + ") <= 240 THEN 'critical' "
                   + "     WHEN DATEDIFF(minute, SYSUTCDATETIME(), " + due + ") <= 1440 THEN 'today' "
                   + "     WHEN DATEDIFF(hour, SYSUTCDATETIME(), " + due + ") <= 48 THEN 'upcoming' "
                   + "     ELSE 'info' END AS urgency, "
                   + "(SELECT TOP 1 nl.id FROM log.notification_logs nl "
                   + " WHERE nl.instance_node_id=n.id AND nl.company_id=n.company_id AND nl.read_at IS NULL "
                   + " ORDER BY nl.created_at DESC) AS notification_id, "
                   + "i.id AS instance_id, i.instance_no, i.customer_name, i.mbl_no, i.biz_type, i.si_cutoff "
                   + "FROM core.instance_nodes n JOIN core.process_instances i ON i.id=n.instance_id "
                   + "WHERE n.company_id=? AND n.deleted_at IS NULL AND i.deleted_at IS NULL "
                   + "AND n.status NOT IN ('done','skipped','terminated') "
                   + "AND (n.planned_start_at IS NOT NULL OR i.si_cutoff IS NOT NULL) "
                   + "ORDER BY " + due + " ASC";
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("node_id", rs.getString("node_id"));
                    m.put("node_name", rs.getString("node_name"));
                    m.put("due_at", rs.getTimestamp("due_at"));
                    m.put("instance_id", rs.getString("instance_id"));
                    m.put("instance_no", rs.getString("instance_no"));
                    m.put("customer_name", rs.getString("customer_name"));
                    m.put("container", rs.getString("mbl_no"));
                    m.put("biz_type", rs.getString("biz_type"));
                    m.put("si_cutoff", rs.getTimestamp("si_cutoff"));
                    m.put("urgency", rs.getString("urgency"));
                    m.put("snooze_count", rs.getInt("snooze_count"));
                    m.put("snooze_until", rs.getTimestamp("snooze_until"));
                    m.put("notification_id", rs.getString("notification_id"));
                    out.add(m);
                }
            }
        }
        return out;
    }

    /**
     * 稍后提醒：写 snooze_until = now + minutes，snooze_count+1。
     * 上限取节点绑定规则的 max_snooze_count（CK_rr_snooze 保证 >=3 且 snooze_minutes>0，缺省 3）。
     * minutes<=0 时按规则 snooze_minutes（默认 30）处理。
     */
    public static void snoozeNode(String companyId, String nodeId, int minutes) throws Exception {
        try (Connection c = Db.get()) {
            int exists = 0, count = 0, max = 3, step = 30;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT n.snooze_count, ISNULL(r.max_snooze_count,3), ISNULL(r.snooze_minutes,30) "
                  + "FROM core.instance_nodes n LEFT JOIN core.reminder_rules r ON r.id=n.reminder_rule_id "
                  + "WHERE n.id=? AND n.company_id=? AND n.deleted_at IS NULL")) {
                ps.setString(1, nodeId); ps.setString(2, companyId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        exists = 1; count = rs.getInt(1); max = rs.getInt(2); step = rs.getInt(3);
                    }
                }
            }
            if (exists == 0) throw new IllegalArgumentException("节点不存在或无权操作");
            if (count >= max) throw new IllegalStateException("稍后提醒次数已达上限（最多 " + max + " 次），请先处理该节点");
            if (minutes <= 0) minutes = step;
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE core.instance_nodes SET snooze_until=DATEADD(minute,?,SYSUTCDATETIME()), "
                  + "snooze_count=snooze_count+1, updated_at=SYSUTCDATETIME() WHERE id=? AND company_id=?")) {
                ps.setInt(1, minutes); ps.setString(2, nodeId); ps.setString(3, companyId);
                ps.executeUpdate();
            }
        }
    }

    /** 通知统计：供提醒页逾期角标与扫描结果使用。 */
    public static Map<String, Integer> notificationCounts(String companyId) throws Exception {
        Map<String, Integer> out = new LinkedHashMap<String, Integer>();
        String[] keys = { "total", "unread", "overdue", "today", "pending", "sent", "failed" };
        for (String k : keys) out.put(k, 0);
        String sql = "SELECT COUNT(*) AS total, "
                   + "SUM(CASE WHEN read_at IS NULL THEN 1 ELSE 0 END) AS unread, "
                   + "SUM(CASE WHEN urgency='overdue' AND read_at IS NULL THEN 1 ELSE 0 END) AS overdue, "
                   + "SUM(CASE WHEN urgency IN ('today','critical') AND read_at IS NULL THEN 1 ELSE 0 END) AS today, "
                   + "SUM(CASE WHEN status='pending' THEN 1 ELSE 0 END) AS pending, "
                   + "SUM(CASE WHEN status='sent' THEN 1 ELSE 0 END) AS sent, "
                   + "SUM(CASE WHEN status='failed' THEN 1 ELSE 0 END) AS failed "
                   + "FROM log.notification_logs WHERE company_id=?";
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    for (String k : keys) {
                        int v = rs.getInt(k);
                        out.put(k, rs.wasNull() ? 0 : v);
                    }
                }
            }
        }
        return out;
    }
}
