package ft.store.customer;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import ft.db.Db;
import ft.util.Codec;

/**
 * 自定义字段引擎的数据访问层。
 *
 * 自定义能力（对标主流 SaaS 的可配置能力）：
 *   - 自定义字段：文本/数字/日期/下拉/多选/布尔/多行文本，带必填、唯一、可筛选、列表可见、默认值、校验规则；
 *   - 字段值按类型分列存储（text/num/date/bool/json），可建索引、可排序、可聚合；
 *   - 数据字典：下拉选项的集中维护；
 *   - 列表视图 / 表单布局 / 打印模板 / 提醒规则：均以 JSON 配置存放，由界面渲染。
 */
public final class CustomFieldStore {

    private CustomFieldStore() {}

    public static List<Map<String, Object>> listFields(String companyId, String entity) throws Exception {  // 查：字段定义列表入口
        String sql = "SELECT id, entity, code, label, field_type, is_required, is_unique, is_filterable, "  // 查：SELECT ext.custom_fields（仅 active）
                   + "is_listed, default_value, options_json, validation_json, help_text, sort_no, status "
                   + "FROM ext.custom_fields WHERE company_id=? AND entity=? AND status='active' ORDER BY sort_no, code";
        List<Map<String, Object>> l = new ArrayList<Map<String, Object>>();
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId);
            ps.setString(2, entity);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("id", rs.getString(1));
                    m.put("entity", rs.getString(2));
                    m.put("code", rs.getString(3));
                    m.put("label", rs.getString(4));
                    m.put("field_type", rs.getString(5));
                    m.put("is_required", rs.getBoolean(6));
                    m.put("is_unique", rs.getBoolean(7));
                    m.put("is_filterable", rs.getBoolean(8));
                    m.put("is_listed", rs.getBoolean(9));
                    m.put("default_value", rs.getString(10));
                    m.put("options_json", rs.getString(11));
                    m.put("validation_json", rs.getString(12));
                    m.put("help_text", rs.getString(13));
                    m.put("sort_no", rs.getInt(14));
                    m.put("status", rs.getString(15));
                    l.add(m);
                }
            }
        }
        return l;
    }

    public static String insertField(String companyId, Map<String, String> f, String userId) throws Exception {  // 增：新增自定义字段定义
        String id = Codec.ulid();
        String sql = "INSERT INTO ext.custom_fields(id,company_id,entity,code,label,field_type,is_required,"  // 增：INSERT 字段定义（16 列）
                   + "is_unique,is_filterable,is_listed,default_value,options_json,validation_json,help_text,"
                   + "sort_no,created_by) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, id);
            ps.setString(2, companyId);
            ps.setString(3, f.get("entity"));
            ps.setString(4, f.get("code"));
            ps.setString(5, f.get("label"));
            ps.setString(6, f.get("field_type"));
            ps.setBoolean(7, "1".equals(f.get("is_required")));
            ps.setBoolean(8, "1".equals(f.get("is_unique")));
            ps.setBoolean(9, !"0".equals(f.get("is_filterable")));
            ps.setBoolean(10, !"0".equals(f.get("is_listed")));
            ps.setString(11, f.get("default_value"));
            ps.setString(12, f.get("options_json"));
            ps.setString(13, f.get("validation_json"));
            ps.setString(14, f.get("help_text"));
            ps.setInt(15, parseInt(f.get("sort_no"), 0));
            ps.setString(16, userId);
            ps.executeUpdate();  // 执行 INSERT
        }
        return id;
    }

    public static boolean disableField(String id, String companyId, String userId) throws Exception {  // 改：停用字段入口（保留历史值）
        String sql = "UPDATE ext.custom_fields SET status='disabled', updated_at=SYSUTCDATETIME(), updated_by=? "  // 改：只把 status 置 disabled
                   + "WHERE id=? AND company_id=?";
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, userId);
            ps.setString(2, id);
            ps.setString(3, companyId);
            return ps.executeUpdate() == 1;
        }
    }

    /** 读取某条记录的全部自定义字段值：fieldCode -> value。 */
    public static Map<String, Object> values(String companyId, String entity, String recordId) throws Exception {
        String sql = "SELECT f.code, v.value_text, v.value_num, v.value_date, v.value_bool, v.value_json "
                   + "FROM ext.custom_values v JOIN ext.custom_fields f ON f.id = v.field_id "
                   + "WHERE v.entity=? AND v.record_id=? AND v.company_id=?";
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, entity);
            ps.setString(2, recordId);
            ps.setString(3, companyId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String code = rs.getString(1);
                    Object v = rs.getObject(2);
                    if (v == null) v = rs.getObject(3);
                    if (v == null) v = rs.getObject(4);
                    if (v == null) v = rs.getObject(5);
                    if (v == null) v = rs.getObject(6);
                    m.put(code, v);
                }
            }
        }
        return m;
    }

    /** 保存自定义字段值（按字段类型写入对应列）。 */
    public static void saveValues(String companyId, String entity, String recordId,  // 增改：保存自定义字段值（先删后批量插）
                                  List<Map<String, Object>> fields, Map<String, String> posted) throws Exception {
        String del = "DELETE FROM ext.custom_values WHERE entity=? AND record_id=? AND company_id=?";  // 删：先清空该记录旧值
        String ins = "INSERT INTO ext.custom_values(entity,record_id,field_id,company_id,"  // 增：按类型写 text/num/date/bool/json
                   + "value_text,value_num,value_date,value_bool,value_json) VALUES(?,?,?,?,?,?,?,?,?)";
        try (Connection c = Db.get()) {
            try (PreparedStatement ps = c.prepareStatement(del)) {
                ps.setString(1, entity);
                ps.setString(2, recordId);
                ps.setString(3, companyId);
                ps.executeUpdate();  // 执行 DELETE（清旧值）
            }
            try (PreparedStatement ps = c.prepareStatement(ins)) {
                for (Map<String, Object> f : fields) {
                    String code = String.valueOf(f.get("code"));
                    String type = String.valueOf(f.get("field_type"));
                    String raw = posted.get("cf_" + code);
                    if (raw == null) raw = "";
                    if (raw.isEmpty() && Boolean.TRUE.equals(f.get("is_required"))) {
                        throw new IllegalArgumentException("字段「" + f.get("label") + "」必填");
                    }
                    if (raw.isEmpty()) continue;
                    ps.setString(1, entity);
                    ps.setString(2, recordId);
                    ps.setString(3, String.valueOf(f.get("id")));
                    ps.setString(4, companyId);
                    setTyped(ps, 5, type, raw);
                    ps.addBatch();
                }
                ps.executeBatch();  // 执行批量 INSERT（addBatch 累积后一次提交）
            }
        }
    }

    private static void setTyped(PreparedStatement ps, int base, String type, String raw) throws Exception {
        ps.setNull(base, Types.NVARCHAR);
        ps.setNull(base + 1, Types.DECIMAL);
        ps.setNull(base + 2, Types.TIMESTAMP);
        ps.setNull(base + 3, Types.BIT);
        ps.setNull(base + 4, Types.NVARCHAR);
        if ("number".equals(type)) {
            ps.setBigDecimal(base + 1, new java.math.BigDecimal(raw.trim()));
        } else if ("date".equals(type)) {
            ps.setTimestamp(base + 2, parseTimestamp(raw.trim()));
        } else if ("boolean".equals(type)) {
            ps.setBoolean(base + 3, "1".equals(raw) || "true".equalsIgnoreCase(raw) || "on".equalsIgnoreCase(raw));
        } else if ("multiselect".equals(type)) {
            ps.setString(base + 4, raw);
        } else {
            ps.setString(base, raw);
        }
    }

    /** 兼容 HTML date（yyyy-MM-dd）、datetime-local（yyyy-MM-ddTHH:mm）与完整时间戳。 */
    private static Timestamp parseTimestamp(String raw) {
        String s = raw.replace('T', ' ');
        try {
            return Timestamp.valueOf(s);
        } catch (IllegalArgumentException ignore) { }
        if (s.length() == 10) s = s + " 00:00:00";
        else if (s.length() == 16) s = s + ":00";
        return Timestamp.valueOf(s);
    }

    /**
     * 按字段定义写入某条记录的自定义字段值（含必填校验）。
     *
     * 与 saveValues 的区别：不做必填校验（远端可能只带部分字段），
     * 只覆盖负载中出现的字段，未出现的字段保持本地原值。
     */
    public static void applyRemoteValues(String companyId, String entity, String recordId,
                                         Map<String, Object> cf) throws Exception {
        if (cf == null || cf.isEmpty()) return;
        List<Map<String, Object>> fields = listFields(companyId, entity);
        String del = "DELETE FROM ext.custom_values WHERE entity=? AND record_id=? AND company_id=? AND field_id=?";
        String ins = "INSERT INTO ext.custom_values(entity,record_id,field_id,company_id,"
                   + "value_text,value_num,value_date,value_bool,value_json) VALUES(?,?,?,?,?,?,?,?,?)";
        try (Connection c = Db.get()) {
            for (Map<String, Object> f : fields) {
                String code = String.valueOf(f.get("code"));
                if (!cf.containsKey(code)) continue;
                Object v = cf.get(code);
                if (v == null) continue;
                String raw = String.valueOf(v);
                if (raw.isEmpty()) continue;
                String fieldId = String.valueOf(f.get("id"));
                try (PreparedStatement ps = c.prepareStatement(del)) {
                    ps.setString(1, entity);
                    ps.setString(2, recordId);
                    ps.setString(3, companyId);
                    ps.setString(4, fieldId);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = c.prepareStatement(ins)) {
                    ps.setString(1, entity);
                    ps.setString(2, recordId);
                    ps.setString(3, fieldId);
                    ps.setString(4, companyId);
                    setTyped(ps, 5, String.valueOf(f.get("field_type")), raw);
                    ps.executeUpdate();
                }
            }
        }
    }

    /** 唯一性校验：同实体同字段同值不允许重复。 */
    public static boolean valueExists(String companyId, String fieldId, String valueText, String excludeRecordId)
            throws Exception {
        String sql = "SELECT COUNT(*) FROM ext.custom_values WHERE company_id=? AND field_id=? AND value_text=? "
                   + (excludeRecordId == null ? "" : "AND record_id<>?");
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId);
            ps.setString(2, fieldId);
            ps.setString(3, valueText);
            if (excludeRecordId != null) ps.setString(4, excludeRecordId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() && rs.getInt(1) > 0; }
        }
    }

    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }
    }
}
