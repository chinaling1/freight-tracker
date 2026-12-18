package ft.store.flow;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import ft.db.Db;
import ft.store.customer.CustomerStore;
import ft.util.Codec;

/**
 * 自定义模式存储（FlowModeStore）：core.flow_modes / core.flow_mode_nodes 的读写。
 *
 * <p>职责边界：</p>
 * <ul>
 *   <li>模式头（编码唯一校验、biz/scope/status 枚举校验）与模式节点的增删改查；</li>
 *   <li>createTaskFromMode 读取模式节点后，复用 FlowTaskStore 的实例/节点写入与 FlowTemplateStore 的模板头；</li>
 *   <li>不读写标准模板节点、不处理节点状态流转与提醒。</li>
 * </ul>
 *
 * <p>典型调用链：DesktopApiServlet / FlowModePanel → 本类；
 * createTaskFromMode → modeRow + modeNodes → FlowTemplateStore / FlowTaskStore / CustomerStore。</p>
 */
public final class FlowModeStore {

    private FlowModeStore() {}


    /** 自定义模式列表（含节点数），按公司隔离。 */
    public static List<Map<String, Object>> listModes(String companyId) throws Exception {
        String sql = "SELECT m.id, m.code, m.name, m.biz_type, m.scope, m.status, m.description, "
                   + "m.created_at, m.created_by, m.updated_at, "
                   + "(SELECT COUNT(*) FROM core.flow_mode_nodes n WHERE n.mode_id=m.id AND n.deleted_at IS NULL) AS node_count "
                   + "FROM core.flow_modes m WHERE m.company_id=? AND m.deleted_at IS NULL "
                   + "ORDER BY m.created_at DESC, m.code";
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("id", rs.getString("id"));
                    m.put("code", rs.getString("code"));
                    m.put("name", rs.getString("name"));
                    m.put("biz_type", rs.getString("biz_type"));
                    m.put("biz_name", FlowValues.bizName(rs.getString("biz_type")));
                    m.put("scope", rs.getString("scope"));
                    m.put("status", rs.getString("status"));
                    m.put("description", rs.getString("description"));
                    m.put("node_count", rs.getInt("node_count"));
                    m.put("created_at", rs.getTimestamp("created_at"));
                    m.put("created_by", rs.getString("created_by"));
                    m.put("updated_at", rs.getTimestamp("updated_at"));
                    out.add(m);
                }
            }
        }
        return out;
    }

    /** 按 id 取模式（含 company_id 校验）；不存在返回 null。 */
    private static Map<String, Object> modeRow(Connection c, String companyId, String modeId) throws Exception {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id, company_id, code, name, biz_type, scope, status, description "
              + "FROM core.flow_modes WHERE id=? AND company_id=? AND deleted_at IS NULL")) {
            ps.setString(1, modeId == null ? "" : modeId);
            ps.setString(2, companyId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                Map<String, Object> m = new LinkedHashMap<String, Object>();
                m.put("id", rs.getString("id"));
                m.put("company_id", rs.getString("company_id"));
                m.put("code", rs.getString("code"));
                m.put("name", rs.getString("name"));
                m.put("biz_type", rs.getString("biz_type"));
                m.put("scope", rs.getString("scope"));
                m.put("status", rs.getString("status"));
                m.put("description", rs.getString("description"));
                return m;
            }
        }
    }

    private static boolean modeCodeExists(Connection c, String companyId, String code, String exceptId) throws Exception {
        String sql = "SELECT COUNT(*) FROM core.flow_modes WHERE company_id=? AND code=? AND deleted_at IS NULL"
                   + (exceptId == null ? "" : " AND id<>?");
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId); ps.setString(2, code);
            if (exceptId != null) ps.setString(3, exceptId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() && rs.getInt(1) > 0; }
        }
    }

    /** 新增自定义模式，返回新 id；UX_fm_code 保证同公司 code 唯一。 */
    public static String createMode(String companyId, String code, String name, String bizType,
            String scope, String status, String description, String operator) throws Exception {
        if (code == null || code.trim().isEmpty()) throw new IllegalArgumentException("模式编码不能为空");
        if (name == null || name.trim().isEmpty()) throw new IllegalArgumentException("模式名称不能为空");
        String c = code.trim();
        String b = FlowValues.modeBiz(bizType);
        String sc = FlowValues.modeScope(scope);
        String st = FlowValues.modeStatus(status);
        String op = operator == null || operator.isEmpty() ? "system" : operator;
        try (Connection conn = Db.get()) {
            if (modeCodeExists(conn, companyId, c, null))
                throw new IllegalArgumentException("模式编码已存在: " + c);
            String id = Codec.ulid();
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO core.flow_modes(id,company_id,code,name,biz_type,scope,status,description,created_by) "
                  + "VALUES(?,?,?,?,?,?,?,?,?)")) {
                ps.setString(1, id); ps.setString(2, companyId); ps.setString(3, c);
                ps.setString(4, name.trim()); ps.setString(5, b); ps.setString(6, sc);
                ps.setString(7, st); ps.setString(8, description); ps.setString(9, op);
                ps.executeUpdate();
            }
            return id;
        }
    }

    /** 编辑自定义模式。 */
    public static void updateMode(String companyId, String modeId, String code, String name,
            String bizType, String scope, String status, String description, String operator) throws Exception {
        if (code == null || code.trim().isEmpty()) throw new IllegalArgumentException("模式编码不能为空");
        if (name == null || name.trim().isEmpty()) throw new IllegalArgumentException("模式名称不能为空");
        String c = code.trim();
        String b = FlowValues.modeBiz(bizType);
        String sc = FlowValues.modeScope(scope);
        String st = FlowValues.modeStatus(status);
        try (Connection conn = Db.get()) {
            if (modeRow(conn, companyId, modeId) == null) throw new IllegalArgumentException("模式不存在或已被删除");
            if (modeCodeExists(conn, companyId, c, modeId)) throw new IllegalArgumentException("模式编码已存在: " + c);
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE core.flow_modes SET code=?, name=?, biz_type=?, scope=?, status=?, description=?, "
                  + "updated_at=SYSUTCDATETIME(), updated_by=? WHERE id=? AND company_id=? AND deleted_at IS NULL")) {
                ps.setString(1, c); ps.setString(2, name.trim()); ps.setString(3, b);
                ps.setString(4, sc); ps.setString(5, st); ps.setString(6, description);
                ps.setString(7, operator == null || operator.isEmpty() ? "system" : operator);
                ps.setString(8, modeId); ps.setString(9, companyId);
                ps.executeUpdate();
            }
        }
    }

    /** 软删除模式及其节点（保留历史任务，不做级联物理删除）。 */
    public static void deleteMode(String companyId, String modeId, String operator) throws Exception {
        Connection conn = Db.get();
        try {
            conn.setAutoCommit(false);
            String op = operator == null || operator.isEmpty() ? "system" : operator;
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE core.flow_modes SET deleted_at=SYSUTCDATETIME(), deleted_by=?, updated_at=SYSUTCDATETIME(), updated_by=? "
                  + "WHERE id=? AND company_id=? AND deleted_at IS NULL")) {
                ps.setString(1, op); ps.setString(2, op); ps.setString(3, modeId); ps.setString(4, companyId);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE core.flow_mode_nodes SET deleted_at=SYSUTCDATETIME(), deleted_by=?, updated_at=SYSUTCDATETIME(), updated_by=? "
                  + "WHERE mode_id=? AND company_id=? AND deleted_at IS NULL")) {
                ps.setString(1, op); ps.setString(2, op); ps.setString(3, modeId); ps.setString(4, companyId);
                ps.executeUpdate();
            }
            conn.commit();
        } catch (Exception e) {
            conn.rollback();
            throw e;
        } finally {
            try { conn.setAutoCommit(true); } catch (Exception ignore) { }
            conn.close();
        }
    }

    /** 某模式的节点定义，offset_hours 语义为「距任务启动小时数」。 */
    public static List<Map<String, Object>> modeNodes(String companyId, String modeId) throws Exception {
        String sql = "SELECT id, node_key, name, offset_from_start_hours, duration_minutes, reminder_enabled, sort_no "
                   + "FROM core.flow_mode_nodes WHERE company_id=? AND mode_id=? AND deleted_at IS NULL ORDER BY sort_no";
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId); ps.setString(2, modeId == null ? "" : modeId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    double hours = rs.getInt("offset_from_start_hours");
                    m.put("id", rs.getString("id"));
                    m.put("node_key", rs.getString("node_key"));
                    m.put("name", rs.getString("name"));
                    m.put("offset_hours", Double.valueOf(hours));                  // 兼容旧字段名
                    m.put("offset_from_start_hours", Double.valueOf(hours));      // 正向语义
                    m.put("duration_minutes", Integer.valueOf(rs.getInt("duration_minutes")));
                    m.put("reminder", Boolean.valueOf(rs.getBoolean("reminder_enabled")));
                    m.put("sort_no", Integer.valueOf(rs.getInt("sort_no")));
                    out.add(m);
                }
            }
        }
        return out;
    }

    /** 模式新增节点；nodeKey 为空时自动生成，避免与已有 key 冲突。 */
    public static void addModeNode(String companyId, String modeId, String nodeKey, String name,
            int offsetHours, int durationMinutes, boolean reminder, String operator) throws Exception {
        if (name == null || name.trim().isEmpty()) throw new IllegalArgumentException("节点名称不能为空");
        if (offsetHours < 0 || durationMinutes < 0) throw new IllegalArgumentException("小时数与耗时不能为负");
        try (Connection c = Db.get()) {
            if (modeRow(c, companyId, modeId) == null) throw new IllegalArgumentException("模式不存在或已被删除");
            int max = 0;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT ISNULL(MAX(sort_no),0) FROM core.flow_mode_nodes WHERE mode_id=? AND deleted_at IS NULL")) {
                ps.setString(1, modeId);
                try (ResultSet rs = ps.executeQuery()) { if (rs.next()) max = rs.getInt(1); }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO core.flow_mode_nodes(id,company_id,mode_id,node_key,name,offset_from_start_hours,"
                  + "duration_minutes,reminder_enabled,sort_no,created_by) VALUES(?,?,?,?,?,?,?,?,?,?)")) {
                ps.setString(1, Codec.ulid()); ps.setString(2, companyId); ps.setString(3, modeId);
                ps.setString(4, nodeKey == null || nodeKey.trim().isEmpty() ? "n-" + Codec.ulid() : nodeKey.trim());
                ps.setString(5, name.trim()); ps.setInt(6, offsetHours); ps.setInt(7, durationMinutes);
                ps.setBoolean(8, reminder); ps.setInt(9, max + 1);
                ps.setString(10, operator == null || operator.isEmpty() ? "system" : operator);
                ps.executeUpdate();
            }
        }
    }

    /** 编辑模式节点（不改 node_key，避免唯一索引冲突）。 */
    public static void updateModeNode(String companyId, String nodeId, String name,
            int offsetHours, int durationMinutes, boolean reminder, String operator) throws Exception {
        if (name == null || name.trim().isEmpty()) throw new IllegalArgumentException("节点名称不能为空");
        if (offsetHours < 0 || durationMinutes < 0) throw new IllegalArgumentException("小时数与耗时不能为负");
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(
                "UPDATE core.flow_mode_nodes SET name=?, offset_from_start_hours=?, duration_minutes=?, "
              + "reminder_enabled=?, updated_at=SYSUTCDATETIME(), updated_by=? "
              + "WHERE id=? AND company_id=? AND deleted_at IS NULL")) {
            ps.setString(1, name.trim()); ps.setInt(2, offsetHours); ps.setInt(3, durationMinutes);
            ps.setBoolean(4, reminder);
            ps.setString(5, operator == null || operator.isEmpty() ? "system" : operator);
            ps.setString(6, nodeId); ps.setString(7, companyId);
            ps.executeUpdate();
        }
    }

    /** 软删除模式节点。 */
    public static void deleteModeNode(String companyId, String nodeId, String operator) throws Exception {
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(
                "UPDATE core.flow_mode_nodes SET deleted_at=SYSUTCDATETIME(), deleted_by=?, updated_at=SYSUTCDATETIME(), updated_by=? "
              + "WHERE id=? AND company_id=? AND deleted_at IS NULL")) {
            String op = operator == null || operator.isEmpty() ? "system" : operator;
            ps.setString(1, op); ps.setString(2, op); ps.setString(3, nodeId); ps.setString(4, companyId);
            ps.executeUpdate();
        }
    }

    /**
     * 从自定义模式创建任务：节点来自 core.flow_mode_nodes，计划时间同样按 start_at 正向推算。
     * template_id / template_version_id 仍复用标准模板头，满足 process_instances 的非空外键约束。
     */
    public static String createTaskFromMode(String companyId, String modeId, String customerId,
            String customerName, String containerNo, String cutoff, String startDate,
            String remark, String operator) throws Exception {
        try (Connection c = Db.get()) {
            Map<String, Object> mode = modeRow(c, companyId, modeId);
            if (mode == null) throw new IllegalArgumentException("模式不存在或已被删除");
            List<Map<String, Object>> nodes = modeNodes(companyId, modeId);
            if (nodes.isEmpty()) throw new IllegalArgumentException("该模式尚未配置节点，请先添加节点");
            FlowTemplateStore.ensureTemplates(companyId);
            customerId = CustomerStore.resolveCustomer(c, companyId, customerId, customerName, operator);
            String[] tpl = FlowTemplateStore.templateIds(c, companyId,
                    FlowValues.templateIndex(String.valueOf(mode.get("biz_type"))));
            String id = Codec.ulid();
            FlowTaskStore.insertInstance(c, companyId, id, "FT-" + System.currentTimeMillis(), tpl[0], tpl[1],
                    String.valueOf(mode.get("biz_type")), customerId, customerName, containerNo,
                    cutoff, startDate, remark, operator);
            FlowTaskStore.insertNodes(c, companyId, id, nodes, startDate, operator);
            return id;
        }
    }
}
