package ft.store.flow;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import ft.db.Db;
import ft.util.Codec;

/**
 * 流程模板存储（FlowTemplateStore）：流程模板「定义层」的读取与初始化。
 *
 * <p>数据表：core.templates / core.template_versions / core.template_nodes，
 * 以及客户级覆盖 core.customer_steps 的读取。</p>
 *
 * <p>职责边界：</p>
 * <ul>
 *   <li>预置四套标准模板（ensureTemplates）与按业务类型或模板序号读取节点；</li>
 *   <li>对外提供模板头与已发布版本 ID，供任务落库解析外键；</li>
 *   <li>模板节点的增/改/移/删/恢复在 {@link FlowTemplateNodeStore}，不在本类。</li>
 * </ul>
 *
 * <p>典型调用链：DesktopApiServlet / FlowPanels → 本类；
 * FlowTaskStore.createTask / FlowModeStore.createTaskFromMode → ensureTemplates + templateIds + templateNodes。</p>
 */
public final class FlowTemplateStore {

    /** 四套标准流程节点（PRD 模块三预置内容）。 */
    static final String[][] STANDARD_NODES = {
        { "接收委托", "订舱", "确认S/O", "安排拖车提柜", "装柜还柜", "报关申报", "提单确认", "费用结算与放货" },
        { "接收委托并审核DG资料", "准备MSDS及危包证", "DG订舱申报", "确认S/O", "安排DG拖车",
          "装柜并张贴DG标识", "DG报关申报", "提单确认（含DG条款）", "VGM申报", "费用结算与放货" },
        { "接收委托", "内贸订舱", "确认订舱", "安排拖车", "装柜还柜", "内贸提单确认", "费用结算与目的港放货" },
        { "接收委托", "订舱", "确认S/O", "安排拖车或内装", "报关申报", "VGM申报",
          "提单确认（正本/电放）", "保险办理（如需）", "费用结算", "目的港放货" }
    };

    /**
     * 与 STANDARD_NODES 一一对应的「距任务启动小时数」，首节点 0h、之后递增。
     * 常量必须与 12_flow_custom_modes.sql 中的 UPDATE 值一致。
     */
    static final int[][] STANDARD_OFFSETS = {
        { 0, 12, 24, 36, 48, 60, 72, 84 },
        { 0, 12, 24, 36, 48, 60, 72, 84, 96, 108 },
        { 0, 12, 24, 36, 48, 60, 72 },
        { 0, 12, 24, 36, 48, 60, 72, 84, 96, 108 }
    };

    private FlowTemplateStore() {}

    /**
     * 确保四种标准模板存在。首次调用时写入模板头与节点。
     * 已存在的模板不覆盖（管理员可能已自定义）。
     */
    public static void ensureTemplates(String companyId) throws Exception {
        try (Connection c = Db.get()) {
            for (int i = 0; i < FlowValues.BIZ_TYPES.length; i++) {
                String biz = FlowValues.bizCode(FlowValues.BIZ_TYPES[i]);
                String tid = "TMPL-" + biz.hashCode() + "-" + i;
                String vid = "TVER-" + biz.hashCode() + "-" + i;
                int n = 0;
                // 必须按 code 判重：普通柜与国外海运同为 sea_export_fcl，
                // 若按 biz_type 判重会漏建 TPL-4，导致第四种模板在管理界面恒为空。
                String tplCode = "TPL-" + (i + 1);
                try (PreparedStatement chk = c.prepareStatement(
                        "SELECT COUNT(*) FROM core.templates WHERE company_id=? AND code=? AND deleted_at IS NULL")) {
                    chk.setString(1, companyId);
                    chk.setString(2, tplCode);
                    try (ResultSet rs = chk.executeQuery()) { if (rs.next()) n = rs.getInt(1); }
                }
                if (n > 0) continue;
                // 业务类型写数据库代码，模板名称保留中文
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO core.templates(id,company_id,code,name,biz_type,scope,status,is_built_in,created_by) "
                      + "VALUES(?,?,?,?,?,'global','published',1,?)")) {
                    ps.setString(1, tid);
                    ps.setString(2, companyId);
                    ps.setString(3, tplCode);
                    ps.setString(4, FlowValues.BIZ_TYPES[i] + "标准流程");
                    ps.setString(5, biz);
                    ps.setString(6, "system");
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO core.template_versions(id,company_id,template_id,version_no,status,graph_json,created_by) "
                      + "VALUES(?,?,?,1,'published',?,?)")) {
                    ps.setString(1, vid);
                    ps.setString(2, companyId);
                    ps.setString(3, tid);
                    ps.setString(4, "{\"nodes\":[]}");   // graph_json 非空约束
                    ps.setString(5, "system");
                    ps.executeUpdate();
                }
                String[] nodes = STANDARD_NODES[i];
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO core.template_nodes(id,company_id,version_id,node_key,name,sort_no,"
                      + "offset_value,offset_unit,reminder_enabled,created_by) "
                      + "VALUES(?,?,?,?,?,?,?,?,1,?)")) {
                    for (int j = 0; j < nodes.length; j++) {
                        ps.setString(1, Codec.ulid());
                        ps.setString(2, companyId);
                        ps.setString(3, vid);
                        ps.setString(4, "n" + (j + 1));
                        ps.setString(5, nodes[j]);
                        ps.setInt(6, j + 1);
                        ps.setInt(7, STANDARD_OFFSETS[i][j]);   // 距任务启动的正向小时数：首节点 0h，之后递增
                        ps.setString(8, "hours");
                        ps.setString(9, "system");
                        ps.executeUpdate();
                    }
                }
            }
        }
    }

    /** 取某业务类型的模板节点（名称 + 建议提前小时）。 */
    public static List<Map<String, Object>> templateNodes(String companyId, String bizType) throws Exception {
        return templateNodes(companyId, bizType, null);
    }

    /**
     * 取流程节点：客户自定义节点（core.customer_steps）优先，未配置时回退业务类型模板。
     * 客户节点的 offset_hours / offset_unit 统一折算为小时，方便计划时间计算。
     */
    public static List<Map<String, Object>> templateNodes(String companyId, String bizType, String customerId) throws Exception {
        try (Connection c = Db.get()) { return templateNodes(c, companyId, bizType, customerId); }
    }

    /** 供 FlowTaskStore 在同一连接内读取节点定义（客户级优先，回退业务模板）。 */
    static List<Map<String, Object>> templateNodes(Connection c, String companyId,
            String bizType, String customerId) throws Exception {
        List<Map<String, Object>> custom = customerSteps(c, companyId, customerId);
        if (!custom.isEmpty()) return custom;
        String sql = "SELECT n.id, n.node_key, n.name, n.offset_value, n.offset_unit, n.reminder_enabled, n.sort_no "
                   + "FROM core.template_nodes n "
                   + "JOIN core.template_versions v ON v.id=n.version_id AND v.status='published' "
                   + "JOIN core.templates t ON t.id=v.template_id "
                   + "WHERE t.company_id=? AND t.code=? AND t.deleted_at IS NULL "
                   + "AND n.deleted_at IS NULL ORDER BY n.sort_no";
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId);
            // 按模板序号定位，避免 sea_export_fcl 同时命中普通柜与国外海运两张模板
            ps.setString(2, "TPL-" + (FlowValues.templateIndex(bizType) + 1));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("id", rs.getString("id"));
                    m.put("node_key", rs.getString("node_key"));
                    m.put("name", rs.getString("name"));
                    double fromStart = FlowValues.toHours(rs.getInt("offset_value"), rs.getString("offset_unit"));
                    m.put("offset_hours", Double.valueOf(fromStart));                    // 兼容旧字段名
                    m.put("offset_from_start_hours", Double.valueOf(fromStart));        // 新语义：距启动小时数
                    m.put("reminder", Boolean.valueOf(rs.getBoolean("reminder_enabled")));
                    m.put("sort_no", Integer.valueOf(rs.getInt("sort_no")));
                    out.add(m);
                }
            }
        }
        return out;
    }

    /** 客户级节点：status='active' 且未删除，按 sort_no 排序。 */
    private static List<Map<String, Object>> customerSteps(Connection c, String companyId, String customerId) throws Exception {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        if (companyId == null || companyId.isEmpty() || customerId == null || customerId.isEmpty()) return out;
        String sql = "SELECT id, name, offset_hours, offset_unit, reminder_enabled, sort_no "
                   + "FROM core.customer_steps WHERE company_id=? AND customer_id=? "
                   + "AND status='active' AND deleted_at IS NULL ORDER BY sort_no";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId); ps.setString(2, customerId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("id", rs.getString("id"));
                    m.put("node_key", "cust-" + rs.getInt("sort_no"));
                    m.put("name", rs.getString("name"));
                    double fromStart = FlowValues.toHours(rs.getInt("offset_hours"), rs.getString("offset_unit"));
                    m.put("offset_hours", Double.valueOf(fromStart));                    // 兼容旧字段名
                    m.put("offset_from_start_hours", Double.valueOf(fromStart));        // 新语义：距启动小时数
                    m.put("reminder", Boolean.valueOf(rs.getBoolean("reminder_enabled")));
                    m.put("sort_no", Integer.valueOf(rs.getInt("sort_no")));
                    out.add(m);
                }
            }
        }
        return out;
    }

    /** 按模板序号取节点（不走客户级 customer_steps 覆盖，专供模板管理界面编辑）。 */
    public static List<Map<String, Object>> templateNodesByIndex(String companyId, int idx) throws Exception {
        String sql = "SELECT n.id, n.node_key, n.name, n.offset_value, n.offset_unit, n.reminder_enabled, n.sort_no "
                   + "FROM core.template_nodes n "
                   + "JOIN core.template_versions v ON v.id=n.version_id AND v.status='published' AND v.deleted_at IS NULL "
                   + "JOIN core.templates t ON t.id=v.template_id "
                   + "WHERE t.company_id=? AND t.code=? AND t.deleted_at IS NULL AND n.deleted_at IS NULL "
                   + "ORDER BY n.sort_no";
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId);
            ps.setString(2, "TPL-" + (idx + 1));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(FlowValues.nodeRow(rs));
            }
        }
        return out;
    }

    /** 按模板 code=TPL-(idx+1) 取当前已发布版本 ID（UX_templates_code 保证唯一）。 */
    static String publishedVersionId(Connection c, String companyId, int idx) throws Exception {
        String vid = "";
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT TOP 1 v.id FROM core.template_versions v "
              + "JOIN core.templates t ON t.id=v.template_id "
              + "WHERE t.company_id=? AND t.code=? AND t.deleted_at IS NULL "
              + "AND v.status='published' AND v.deleted_at IS NULL "
              + "ORDER BY v.version_no DESC")) {
            ps.setString(1, companyId);
            ps.setString(2, "TPL-" + (idx + 1));
            try (ResultSet rs = ps.executeQuery()) { if (rs.next()) vid = rs.getString(1); }
        }
        return vid;
    }

    /** 按模板序号取 {templateId, versionId}，供 process_instances 两个非空外键使用。 */
    static String[] templateIds(Connection c, String companyId, int idx) throws Exception {
        String versionId = publishedVersionId(c, companyId, idx);
        String templateId = "";
        if (!versionId.isEmpty()) {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT template_id FROM core.template_versions WHERE id=?")) {
                ps.setString(1, versionId);
                try (ResultSet rs = ps.executeQuery()) { if (rs.next()) templateId = rs.getString(1); }
            }
        }
        return new String[] { templateId, versionId };
    }


    /** 业务类型 → 模板 code（TPL-1..TPL-4），供模板管理定位节点。 */
    public static String templateCode(String biz) {
        return "TPL-" + (FlowValues.templateIndex(biz) + 1);
    }

    /**
     * 取某业务类型的本地模板头与已发布版本 id（供流程任务落库解析外键）。
     * 返回 {templateId, versionId}；模板不存在时自动补建内置模板。
     */
    public static String[] publishedTemplateIds(String companyId, String biz) throws Exception {
        ensureTemplates(companyId);
        int idx = FlowValues.templateIndex(biz);
        try (Connection c = Db.get()) {
            return templateIds(c, companyId, idx);
        }
    }
}
