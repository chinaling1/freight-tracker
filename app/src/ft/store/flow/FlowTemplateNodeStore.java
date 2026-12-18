package ft.store.flow;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;
import java.util.Map;

import ft.db.Db;
import ft.util.Codec;

import static ft.store.flow.FlowTemplateStore.STANDARD_NODES;
import static ft.store.flow.FlowTemplateStore.STANDARD_OFFSETS;
import static ft.store.flow.FlowTemplateStore.ensureTemplates;
import static ft.store.flow.FlowTemplateStore.publishedVersionId;

/**
 * 流程模板节点存储：流程模板节点的增、改、上下移、软删、恢复内置定义。
 *
 * <p>职责边界：只操作 core.template_nodes 表（restore 时读取 core.templates / core.template_versions
 * 的已发布版本号，复用 {@link FlowTemplateStore}）；不做模板读取与任务写入。</p>
 *
 * <p>典型调用链：FlowPanels 模板管理 → DesktopApiServlet.flowTplNode* → 本类；
 * 本类依赖 FlowTemplateStore.ensureTemplates / publishedVersionId 与标准节点常量。</p>
 */
public final class FlowTemplateNodeStore {

    private FlowTemplateNodeStore() {}

    /**
     * 新增模板节点。UX_tn_key(version_id,node_key) 要求同版本内 node_key 唯一，
     * 这里用 ULID 生成，避免与预置 n1/n2... 冲突。
     */
    public static void addTemplateNode(String companyId, String biz, String name, int offsetHours,
                                       boolean reminder, String operator) throws Exception {
        if (name == null || name.trim().isEmpty()) throw new IllegalArgumentException("节点名称不能为空");
        ensureTemplates(companyId);
        int idx = FlowValues.templateIndex(biz);
        try (Connection c = Db.get()) {
            String vid = publishedVersionId(c, companyId, idx);
            if (vid.isEmpty()) throw new IllegalStateException("模板版本不存在，请刷新后重试");
            int max = 0;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT ISNULL(MAX(sort_no),0) FROM core.template_nodes WHERE version_id=? AND deleted_at IS NULL")) {
                ps.setString(1, vid);
                try (ResultSet rs = ps.executeQuery()) { if (rs.next()) max = rs.getInt(1); }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO core.template_nodes(id,company_id,version_id,node_key,name,sort_no,"
                  + "offset_value,offset_unit,overdue_tolerance_minutes,reminder_enabled,created_by) "
                  + "VALUES(?,?,?,?,?,?,?,'hours',0,?,?)")) {
                ps.setString(1, Codec.ulid());
                ps.setString(2, companyId);
                ps.setString(3, vid);
                ps.setString(4, "n-" + Codec.ulid());
                ps.setString(5, name.trim());
                ps.setInt(6, max + 1);
                ps.setInt(7, offsetHours);
                ps.setBoolean(8, reminder);
                ps.setString(9, operator == null || operator.isEmpty() ? "system" : operator);
                ps.executeUpdate();
            }
        }
    }

    /** 编辑模板节点名称 / 建议提前小时 / 提醒开关；offset_unit 保持 'hours' 匹配界面语义。 */
    public static void updateTemplateNode(String companyId, String nodeId, String name,
                                          int offsetHours, boolean reminder) throws Exception {
        if (name == null || name.trim().isEmpty()) throw new IllegalArgumentException("节点名称不能为空");
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(
                "UPDATE core.template_nodes SET name=?, offset_value=?, offset_unit='hours', reminder_enabled=?, "
              + "updated_at=SYSUTCDATETIME() WHERE id=? AND company_id=? AND deleted_at IS NULL")) {
            ps.setString(1, name.trim());
            ps.setInt(2, offsetHours);
            ps.setBoolean(3, reminder);
            ps.setString(4, nodeId);
            ps.setString(5, companyId);
            ps.executeUpdate();
        }
    }

    /** 上移/下移节点：同一 version 内交换相邻 sort_no，用临时值分段更新避免瞬时重复。 */
    public static void moveTemplateNode(String companyId, String nodeId, String direction) throws Exception {
        int delta;
        if ("up".equalsIgnoreCase(direction)) delta = -1;
        else if ("down".equalsIgnoreCase(direction)) delta = 1;
        else throw new IllegalArgumentException("移动方向只能是 up 或 down");
        Connection c = Db.get();
        try {
            c.setAutoCommit(false);   // 三条换序 UPDATE 一起成败
            String vid = "";
            int cur = 0;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT version_id, sort_no FROM core.template_nodes "
                  + "WHERE id=? AND company_id=? AND deleted_at IS NULL")) {
                ps.setString(1, nodeId); ps.setString(2, companyId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) { vid = rs.getString(1); cur = rs.getInt(2); }
                }
            }
            if (vid.isEmpty()) throw new IllegalArgumentException("节点不存在或已被删除");
            String otherId = "";
            int otherSort = 0;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT TOP 1 id, sort_no FROM core.template_nodes "
                  + "WHERE version_id=? AND deleted_at IS NULL AND sort_no=? AND id<>?")) {
                ps.setString(1, vid); ps.setInt(2, cur + delta); ps.setString(3, nodeId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) { otherId = rs.getString(1); otherSort = rs.getInt(2); }
                }
            }
            if (!otherId.isEmpty()) {
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE core.template_nodes SET sort_no=?, updated_at=SYSUTCDATETIME() WHERE id=?")) {
                    ps.setInt(1, 1000000); ps.setString(2, nodeId); ps.executeUpdate();
                    ps.setInt(1, cur); ps.setString(2, otherId); ps.executeUpdate();
                    ps.setInt(1, otherSort); ps.setString(2, nodeId); ps.executeUpdate();
                }
            }
            c.commit();
        } catch (Exception e) {
            c.rollback();
            throw e;
        } finally {
            try { c.setAutoCommit(true); } catch (Exception ignore) { }
            c.close();
        }
    }

    /** 软删除模板节点：deleted_at 非 NULL 即不再出现在模板清单，历史行保留。 */
    public static void deleteTemplateNode(String companyId, String nodeId) throws Exception {
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(
                "UPDATE core.template_nodes SET deleted_at=SYSUTCDATETIME() "
              + "WHERE id=? AND company_id=? AND deleted_at IS NULL")) {
            ps.setString(1, nodeId); ps.setString(2, companyId);
            ps.executeUpdate();
        }
    }

    /**
     * 恢复内置标准模板。UX_tn_key(version_id,node_key) 是唯一索引，软删行仍占用 node_key，
     * 因此按标准 key（n1..nN）复用/复活原行，多余节点软删除，绝不重复插入相同 key。
     */
    public static void restoreDefaultTemplate(String companyId, String biz) throws Exception {
        ensureTemplates(companyId);
        int idx = FlowValues.templateIndex(biz);
        String[] std = STANDARD_NODES[idx];
        Connection c = Db.get();
        try {
            c.setAutoCommit(false);
            String vid = publishedVersionId(c, companyId, idx);
            if (vid.isEmpty()) throw new IllegalStateException("模板版本不存在，请刷新后重试");
            StringBuilder keys = new StringBuilder();
            for (int j = 0; j < std.length; j++) {
                String key = "n" + (j + 1);
                if (j > 0) keys.append(',');
                keys.append('\'').append(key).append('\'');
                String id = "";
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT TOP 1 id FROM core.template_nodes WHERE version_id=? AND node_key=?")) {
                    ps.setString(1, vid); ps.setString(2, key);
                    try (ResultSet rs = ps.executeQuery()) { if (rs.next()) id = rs.getString(1); }
                }
                if (id.isEmpty()) {
                    try (PreparedStatement ps = c.prepareStatement(
                            "INSERT INTO core.template_nodes(id,company_id,version_id,node_key,name,sort_no,"
                          + "offset_value,offset_unit,overdue_tolerance_minutes,reminder_enabled,created_by) "
                          + "VALUES(?,?,?,?,?,?,?,'hours',0,1,'system')")) {
                        ps.setString(1, Codec.ulid());
                        ps.setString(2, companyId);
                        ps.setString(3, vid);
                        ps.setString(4, key);
                        ps.setString(5, std[j]);
                        ps.setInt(6, j + 1);
                        ps.setInt(7, STANDARD_OFFSETS[idx][j]);
                        ps.executeUpdate();
                    }
                } else {
                    try (PreparedStatement ps = c.prepareStatement(
                            "UPDATE core.template_nodes SET name=?, sort_no=?, offset_value=?, "
                          + "reminder_enabled=1, deleted_at=NULL, updated_at=SYSUTCDATETIME() WHERE id=?")) {
                        ps.setString(1, std[j]);
                        ps.setInt(2, j + 1);
                        ps.setInt(3, STANDARD_OFFSETS[idx][j]);
                        ps.setString(4, id);
                        ps.executeUpdate();
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE core.template_nodes SET deleted_at=SYSUTCDATETIME() "
                  + "WHERE version_id=? AND deleted_at IS NULL AND node_key NOT IN (" + keys + ")")) {
                ps.setString(1, vid);
                ps.executeUpdate();
            }
            c.commit();
        } catch (Exception e) {
            c.rollback();
            throw e;
        } finally {
            try { c.setAutoCommit(true); } catch (Exception ignore) { }
            c.close();
        }
    }
}
