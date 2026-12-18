package ft.store.flow;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import ft.db.Db;

/**
 * 看板查询存储：任务看板的列表与四状态计数。
 *
 * <p>职责边界：只读 core.process_instances / core.instance_nodes 的展示数据；
 * 不写任务、不写节点（分别属于 {@link FlowTaskStore} / {@link FlowNodeStore}）。</p>
 *
 * <p>典型调用链：FlowPanels 看板 → DesktopApiServlet.flow_tasks / flow_summary →
 * FlowBoardStore.tasks / counts。</p>
 */
public final class FlowBoardStore {

    private FlowBoardStore() {}


    /** 取任务列表，可按业务类型与状态筛选。 */
    public static List<Map<String, Object>> tasks(String companyId, String bizType, String status) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("SELECT i.id, i.instance_no, i.biz_type, i.title, i.customer_id, i.customer_name, ");
        sb.append("i.carrier_id, i.vessel, i.mbl_no, i.hbl_no, i.status, i.si_cutoff, i.start_at, i.vgm_cutoff, i.sailing_date, ");
        sb.append("(SELECT COUNT(*) FROM core.instance_nodes n WHERE n.instance_id=i.id AND n.deleted_at IS NULL) AS node_total, ");
        sb.append("(SELECT COUNT(*) FROM core.instance_nodes n WHERE n.instance_id=i.id AND n.deleted_at IS NULL AND n.status='done') AS node_done ");
        sb.append("FROM core.process_instances i WHERE i.company_id=? AND i.deleted_at IS NULL ");
        if (bizType != null && !bizType.isEmpty() && !"全部".equals(bizType)) sb.append("AND i.biz_type=? ");
        if (status != null && !status.isEmpty() && !"全部".equals(status)) sb.append("AND i.status=? ");
        sb.append("ORDER BY CASE WHEN i.si_cutoff IS NULL THEN 1 ELSE 0 END, i.si_cutoff ASC");
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sb.toString())) {
            int k = 1;
            ps.setString(k++, companyId);
            if (bizType != null && !bizType.isEmpty() && !"全部".equals(bizType)) ps.setString(k++, FlowValues.bizCode(bizType));
            if (status != null && !status.isEmpty() && !"全部".equals(status)) ps.setString(k++, status);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    String[] cols = { "id","instance_no","biz_type","title","customer_id","customer_name",
                            "carrier_id","vessel","mbl_no","hbl_no","status" };
                    for (String col : cols) m.put(col, rs.getString(col));
                    m.put("si_cutoff", rs.getTimestamp("si_cutoff"));
                    m.put("start_at", rs.getTimestamp("start_at"));
                    m.put("vgm_cutoff", rs.getTimestamp("vgm_cutoff"));
                    m.put("sailing_date", rs.getTimestamp("sailing_date"));
                    m.put("node_total", rs.getInt("node_total"));
                    m.put("node_done", rs.getInt("node_done"));
                    out.add(m);
                }
            }
        }
        return out;
    }

    /** 看板四状态计数（按业务类型过滤）。 */
    public static Map<String, Integer> counts(String companyId, String bizType) throws Exception {
        Map<String, Integer> out = new LinkedHashMap<String, Integer>();
        out.put(FlowValues.ST_PENDING, 0); out.put(FlowValues.ST_RUNNING, 0);
        out.put(FlowValues.ST_DONE, 0); out.put(FlowValues.ST_OVERDUE, 0);
        String sql = "SELECT status, COUNT(*) AS n FROM core.process_instances "
                   + "WHERE company_id=? AND deleted_at IS NULL ";
        if (bizType != null && !bizType.isEmpty() && !"全部".equals(bizType)) sql += "AND biz_type=? ";
        sql += "GROUP BY status";
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId);
            if (bizType != null && !bizType.isEmpty() && !"全部".equals(bizType)) ps.setString(2, FlowValues.bizCode(bizType));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String st = rs.getString("status");
                    if (out.containsKey(st)) out.put(st, rs.getInt("n"));
                }
            }
            // 逾期：未完成且截关时间已过（数据库状态本身没有 overdue）
            String od = "SELECT COUNT(*) FROM core.process_instances WHERE company_id=? "
                      + "AND deleted_at IS NULL AND status<>'completed' AND si_cutoff < SYSUTCDATETIME() ";
            if (bizType != null && !bizType.isEmpty() && !"全部".equals(bizType)) od += "AND biz_type=? ";
            try (PreparedStatement ps2 = c.prepareStatement(od)) {
                ps2.setString(1, companyId);
                if (bizType != null && !bizType.isEmpty() && !"全部".equals(bizType)) ps2.setString(2, FlowValues.bizCode(bizType));
                try (ResultSet rs = ps2.executeQuery()) { if (rs.next()) out.put(FlowValues.ST_OVERDUE, rs.getInt(1)); }
            }
        }
        return out;
    }
}
