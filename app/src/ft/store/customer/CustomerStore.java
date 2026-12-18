package ft.store.customer;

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
 * core.customers（客户主表）访问层，JDBC 参数化查询。
 *
 * 表用途：存储客户主体信息，是公司级数据隔离下的核心业务实体。
 * 关键字段：id(ULID 主键)、company_id(数据隔离)、code(客户编号)、name/short_name、
 *          status(potential/active/inactive)、row_version(乐观锁)、deleted_at(软删除)。
 *
 * 端到端链路（对应《数据表用途与逻辑链路全对应说明书》第 4.2 节）：
 *   桌面窗口「客户管理」→ POST /api/desktop?op=customer_{list,save,delete}
 *   → DesktopApiServlet.dispatch() → 本类 → core.customers
 *   → 写操作完成后返回主键或受影响行数，由调用方给出用户反馈。
 *
 * 并发控制：row_version 为 SQL Server rowversion，更新时 WHERE 必须匹配；
 *          影响行数为 0 表示被他人先改，上层按 409 冲突处理。
 * 删除语义：软删除（写 deleted_at/deleted_by），列表查询一律过滤 deleted_at IS NULL。
 */
public final class CustomerStore {

    public static final String ENTITY = "core.customers";

    private CustomerStore() {}

    /**
     * row_version 是 SQL Server 的 rowversion(timestamp) 类型：8 字节二进制，由引擎在每次更新时自动递增，
     * 既不能 getLong 读取，也不能显式赋值。因此统一转成 BIGINT 参与乐观锁比较。
     */
    private static final String COLS =
            "id, company_id, code, name, short_name, tax_no, status, settle_type, address, country_code, remark, "
          + "created_at, updated_at, CONVERT(BIGINT, row_version) AS row_version";

    public static int count(String companyId, String kw) throws Exception {  // 查①：客户总数（列表分页用，过滤软删除）
        String sql = "SELECT COUNT(*) FROM core.customers WHERE company_id=? AND deleted_at IS NULL "  // 查：COUNT(*) 语句
                   + (kw == null || kw.isEmpty() ? "" : "AND (code LIKE ? OR name LIKE ?)");
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId);
            if (kw != null && !kw.isEmpty()) { ps.setString(2, "%" + kw + "%"); ps.setString(3, "%" + kw + "%"); }
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getInt(1) : 0; }
        }
    }

    public static List<Map<String, Object>> list(String companyId, String kw, int offset, int limit) throws Exception {  // 查②：客户分页列表
        String sql = "SELECT " + COLS + " FROM core.customers WHERE company_id=? AND deleted_at IS NULL "  // 查：分页 SELECT（OFFSET/FETCH）
                   + (kw == null || kw.isEmpty() ? "" : "AND (code LIKE ? OR name LIKE ?) ")
                   + "ORDER BY created_at DESC OFFSET ? ROWS FETCH NEXT ? ROWS ONLY";
        List<Map<String, Object>> l = new ArrayList<Map<String, Object>>();
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            int i = 1;
            ps.setString(i++, companyId);
            if (kw != null && !kw.isEmpty()) { ps.setString(i++, "%" + kw + "%"); ps.setString(i++, "%" + kw + "%"); }
            ps.setInt(i++, offset);
            ps.setInt(i, limit);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) l.add(row(rs)); }  // 执行查询：逐行映射为 Map
        }
        return l;
    }

    public static Map<String, Object> find(String id) throws Exception {  // 查③：按主键取单条（编辑回显/导出载荷）
        String sql = "SELECT " + COLS + " FROM core.customers WHERE id=? AND deleted_at IS NULL";  // 查：按 id 取单条 SQL
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? row(rs) : null; }
        }
    }

    public static String insert(String companyId, Map<String, String> f, String userId) throws Exception {  // 增：新增客户入口（返回新 ULID）
        String id = Codec.ulid();
        String sql = "INSERT INTO core.customers(id,company_id,code,name,short_name,tax_no,status,settle_type,"  // 增：INSERT core.customers（12 列）
                   + "address,country_code,remark,created_by) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)";
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, id);
            ps.setString(2, companyId);
            ps.setString(3, f.get("code"));
            ps.setString(4, f.get("name"));
            ps.setString(5, f.get("short_name"));
            ps.setString(6, f.get("tax_no"));
            ps.setString(7, f.get("status") == null ? "potential" : f.get("status"));
            ps.setString(8, f.get("settle_type"));
            ps.setString(9, f.get("address"));
            ps.setString(10, f.get("country_code"));
            ps.setString(11, f.get("remark"));
            ps.setString(12, userId);
            ps.executeUpdate();  // 执行 INSERT：写入 1 行客户
        }
        return id;
    }

    /** 乐观锁更新：row_version 不匹配返回 false（rowversion 由引擎自动递增，无需也不可显式赋值）。 */
    public static boolean update(String id, Map<String, String> f, long rowVersion, String userId) throws Exception {  // 改：乐观锁更新客户入口
        String sql = "UPDATE core.customers SET code=?,name=?,short_name=?,tax_no=?,status=?,settle_type=?,"  // 改：UPDATE 语句（WHERE 带 row_version 比对）
                   + "address=?,country_code=?,remark=?,updated_at=SYSUTCDATETIME(),updated_by=? "
                   + "WHERE id=? AND row_version = CAST(? AS BINARY(8)) AND deleted_at IS NULL";
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, f.get("code"));
            ps.setString(2, f.get("name"));
            ps.setString(3, f.get("short_name"));
            ps.setString(4, f.get("tax_no"));
            ps.setString(5, f.get("status"));
            ps.setString(6, f.get("settle_type"));
            ps.setString(7, f.get("address"));
            ps.setString(8, f.get("country_code"));
            ps.setString(9, f.get("remark"));
            ps.setString(10, userId);
            ps.setString(11, id);
            ps.setLong(12, rowVersion);
            return ps.executeUpdate() == 1;  // 执行 UPDATE：0 行=版本冲突（Web 提示后回列表，桌面端 409）
        }
    }

    public static boolean softDelete(String id, String userId) throws Exception {  // 删：软删除入口（不做物理删除）
        String sql = "UPDATE core.customers SET deleted_at=SYSUTCDATETIME(), deleted_by=? "  // 删：只写 deleted_at/deleted_by
                   + "WHERE id=? AND deleted_at IS NULL";
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, userId);
            ps.setString(2, id);
            return ps.executeUpdate() == 1;  // 执行软删除 UPDATE
        }
    }

    /** 生成用于导出/备份的 JSON 负载（含自定义字段值 cf，保证字段完整不丢失）。 */
    public static String payload(String id) throws Exception {
        Map<String, Object> m = find(id);
        if (m == null) return null;
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : m.entrySet()) {
            String k = e.getKey();
            if ("row_version".equals(k) || "created_at".equals(k) || "updated_at".equals(k)) continue;
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(k).append("\":");
            Object v = e.getValue();
            if (v == null) sb.append("null");
            else if (v instanceof Number) sb.append(v);
            else sb.append('"').append(ft.util.Json.esc(String.valueOf(v))).append('"');
        }
        Map<String, Object> cf = CustomFieldStore.values(String.valueOf(m.get("company_id")), ENTITY, id);
        if (!cf.isEmpty()) {
            if (!first) sb.append(',');
            sb.append("\"cf\":").append(ft.util.Json.write(cf));
        }
        return sb.append('}').toString();
    }

    private static Map<String, Object> row(ResultSet rs) throws Exception {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", rs.getString("id"));
        m.put("company_id", rs.getString("company_id"));
        m.put("code", rs.getString("code"));
        m.put("name", rs.getString("name"));
        m.put("short_name", rs.getString("short_name"));
        m.put("tax_no", rs.getString("tax_no"));
        m.put("status", rs.getString("status"));
        m.put("settle_type", rs.getString("settle_type"));
        m.put("address", rs.getString("address"));
        m.put("country_code", rs.getString("country_code"));
        m.put("remark", rs.getString("remark"));
        m.put("created_at", rs.getTimestamp("created_at"));
        m.put("updated_at", rs.getTimestamp("updated_at"));
        m.put("row_version", rs.getLong("row_version"));
        return m;
    }

    /** 客户下拉联想数据：仅返回未删除客户，按名称排序。 */
    public static List<Map<String, Object>> allCustomers(String companyId) throws Exception {
        String sql = "SELECT id, code, name, short_name FROM core.customers "
                   + "WHERE company_id=? AND deleted_at IS NULL ORDER BY name";
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("id", rs.getString("id"));
                    m.put("code", rs.getString("code"));
                    m.put("name", rs.getString("name"));
                    m.put("short_name", rs.getString("short_name"));
                    out.add(m);
                }
            }
        }
        return out;
    }

    /**
     * 按名称查找或自动创建客户（PRD 客户联想建档）。
     * 先按名称精确匹配；匹配不到则新建一条 status=potential 的客户记录。
     */
    public static String ensureCustomer(Connection c, String companyId, String name, String operator) throws Exception {
        if (name == null || name.trim().isEmpty()) return "";
        String found = "";
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT TOP 1 id FROM core.customers WHERE company_id=? AND name=? AND deleted_at IS NULL")) {
            ps.setString(1, companyId);
            ps.setString(2, name.trim());
            try (ResultSet rs = ps.executeQuery()) { if (rs.next()) found = rs.getString(1); }
        }
        if (!found.isEmpty()) return found;
        String id = Codec.ulid();
        String code = "AUTO-" + System.currentTimeMillis();
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO core.customers(id,company_id,code,name,short_name,status,created_by) "
              + "VALUES(?,?,?,?,?,'potential',?)")) {
            ps.setString(1, id);
            ps.setString(2, companyId);
            ps.setString(3, code);
            ps.setString(4, name.trim());
            ps.setString(5, name.trim().length() > 20 ? name.trim().substring(0, 20) : name.trim());
            ps.setString(6, operator == null || operator.isEmpty() ? "system" : operator);
            ps.executeUpdate();
        }
        return id;
    }

    /** 客户 id 为空或库中不存在时按名称自动建档，返回可写入外键的客户 id。 */
    public static String resolveCustomer(Connection c, String companyId, String customerId,
            String customerName, String operator) throws Exception {
        if (customerId == null || customerId.trim().isEmpty()) {
            return ensureCustomer(c, companyId, customerName, operator);
        }
        int exists = 0;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COUNT(*) FROM core.customers WHERE id=? AND deleted_at IS NULL")) {
            ps.setString(1, customerId);
            try (ResultSet rs = ps.executeQuery()) { if (rs.next()) exists = rs.getInt(1); }
        }
        return exists == 0 ? ensureCustomer(c, companyId, customerName, operator) : customerId;
    }
}
