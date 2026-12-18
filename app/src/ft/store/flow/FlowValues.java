package ft.store.flow;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import ft.service.core.FlowSchedule;

/**
 * 流程常量与转换（无状态）。
 *
 * 职责边界：
 *   - 只放被多个 Store（模板 / 任务 / 节点 / 模式）共同使用的值转换与常量；
 *   - 不含任何数据库读写，业务 SQL 一律留在各自的 Store 中；
 *
 * 典型调用链：
 *   FlowTemplateStore / FlowTaskStore / FlowNodeStore / FlowModeStore → FlowValues（时间/单位/Map 转换）。
 */
public final class FlowValues {

    /** 四种标准业务类型（界面显示中文）。 */
    public static final String[] BIZ_TYPES = { "普通柜", "危险品柜", "国内海运", "国外海运" };

    /** 任务状态。 */
    public static final String ST_PENDING = "draft";
    public static final String ST_RUNNING = "running";
    public static final String ST_DONE = "completed";
    public static final String ST_OVERDUE = "overdue";

    /** 中文业务类型 → 数据库代码。core.templates 的 CK_tpl_biztype 只接受英文代码。 */
    public static String bizCode(String cn) {
        if (cn == null) return "";
        if ("危险品柜".equals(cn)) return "danger";
        if ("国内海运".equals(cn)) return "domestic";
        if ("国外海运".equals(cn)) return "sea_export_fcl";
        if ("普通柜".equals(cn)) return "sea_export_fcl";
        return cn;   // 已经是代码则原样返回
    }

    /** 数据库代码 → 中文业务类型（界面展示）。 */
    public static String bizName(String code) {
        if (code == null) return "";
        if ("danger".equals(code)) return "危险品柜";
        if ("domestic".equals(code)) return "国内海运";
        if ("sea_export_lcl".equals(code)) return "拼箱";
        if ("sea_import".equals(code)) return "进口海运";
        if ("air_import".equals(code)) return "空运进口";
        if ("air_export".equals(code)) return "空运出口";
        if ("sea_export_fcl".equals(code)) return "普通柜";
        return code;
    }

    /**
     * 中文业务类型（或英文代码）→ 标准模板序号，与 ensureTemplates / STANDARD_NODES 一一对应。
     * 普通柜与国外海运都映射到 sea_export_fcl，必须用序号定位模板，避免两张卡片串节点。
     */
    static int templateIndex(String biz) {
        String b = biz == null ? "" : biz.trim();
        if ("危险品柜".equals(b) || "danger".equals(b)) return 1;
        if ("国内海运".equals(b) || "domestic".equals(b)) return 2;
        if ("国外海运".equals(b)) return 3;
        return 0;   // 普通柜 / sea_export_fcl
    }

    /** offset_value + offset_unit → 小时（minutes/days/workdays 统一折算）。 */
    static double toHours(int value, String unit) {
        if ("minutes".equals(unit)) return value / 60.0;
        if ("days".equals(unit) || "workdays".equals(unit)) return value * 24.0;
        return value;
    }

    /** 解析 yyyy-MM-dd / yyyy-MM-dd HH:mm[:ss] / ISO 时间，转 SQL Server datetime2。 */
    static Timestamp ts(String s) {
        if (s == null) return null;
        String v = s.trim().replace('T', ' ');
        if (v.isEmpty()) return null;
        if (v.length() == 10) v += " 00:00:00";
        else if (v.length() == 16) v += ":00";
        if (v.length() > 19) v = v.substring(0, 19);
        return Timestamp.valueOf(v);
    }

    /** java.util.Date → SQL Timestamp（排期结果落库用）。 */
    static Timestamp toTs(Date d) { return d == null ? null : new Timestamp(d.getTime()); }

    /** 节点 Map（模板/客户步骤/自定义模式统一结构）→ FlowSchedule 纯排期入参。 */
    static List<FlowSchedule.NodeDef> toNodeDefs(List<Map<String, Object>> nodes) {
        List<FlowSchedule.NodeDef> defs = new ArrayList<FlowSchedule.NodeDef>();
        if (nodes == null) return defs;
        for (Map<String, Object> nd : nodes) {
            Object v = nd.get("offset_hours");
            Object d = nd.get("duration_minutes");
            Object r = nd.get("reminder");
            double hours = v instanceof Number ? ((Number) v).doubleValue() : 0d;
            int duration = FlowSchedule.defaultDurationMinutes(
                    d instanceof Number ? Integer.valueOf(((Number) d).intValue()) : null);
            boolean reminder = r == null || (r instanceof Boolean ? ((Boolean) r).booleanValue()
                    : Boolean.parseBoolean(String.valueOf(r)));
            defs.add(new FlowSchedule.NodeDef(String.valueOf(nd.get("name")), hours, duration, reminder));
        }
        return defs;
    }

    /** template_nodes 结果集 → 前端 Map（offset_hours 统一折算为小时，与 templateNodes 保持一致）。 */
    static Map<String, Object> nodeRow(ResultSet rs) throws Exception {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", rs.getString("id"));
        m.put("node_key", rs.getString("node_key"));
        m.put("name", rs.getString("name"));
        double fromStart = toHours(rs.getInt("offset_value"), rs.getString("offset_unit"));
        m.put("offset_hours", Double.valueOf(fromStart));                    // 兼容旧字段名
        m.put("offset_from_start_hours", Double.valueOf(fromStart));        // 新语义：距启动小时数
        m.put("offset_unit", rs.getString("offset_unit"));
        m.put("reminder", Boolean.valueOf(rs.getBoolean("reminder_enabled")));
        m.put("sort_no", Integer.valueOf(rs.getInt("sort_no")));
        return m;
    }

    private FlowValues() {}

    /** 与 CK_fm_biztype 一致的枚举，写库前统一校验，避免数据库约束异常。 */
    static final String[] MODE_BIZ_CODES = {
        "sea_export_fcl", "sea_export_lcl", "sea_import", "air_export", "air_import", "domestic", "danger"
    };

    public static String modeBiz(String biz) {
        String code = FlowValues.bizCode(biz);
        for (String s : MODE_BIZ_CODES) if (s.equals(code)) return code;
        throw new IllegalArgumentException("业务类型不合法: " + biz);
    }

    public static String modeScope(String scope) {
        String v = scope == null || scope.trim().isEmpty() ? "global" : scope.trim().toLowerCase();
        if (!"global".equals(v) && !"customer".equals(v)) throw new IllegalArgumentException("scope 只能是 global 或 customer");
        return v;
    }

    public static String modeStatus(String status) {
        String v = status == null || status.trim().isEmpty() ? "draft" : status.trim().toLowerCase();
        if (!"draft".equals(v) && !"published".equals(v) && !"archived".equals(v))
            throw new IllegalArgumentException("status 只能是 draft / published / archived");
        return v;
    }
}
