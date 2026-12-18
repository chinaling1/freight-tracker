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
import ft.util.Json;

/**
 * core.customer_contacts（联系人表）访问层。手机号/邮箱以 AES-256-GCM 信封密文存放，明文不落库。
 *
 * 表用途：存储客户下属联系人，通过 customer_id 外键关联 core.customers。
 * 关键字段：customer_id(所属客户)、name、role_type(职务)、
 *          mobile_enc/email_enc(密文)、mobile_kid/email_kid(密钥编号)、is_default、row_version。
 *
 * 端到端链路（对应说明书第 4.3 节）：
 *   桌面窗口「联系人」→ POST /api/desktop?op=contact_{list,save,delete}
 *   → DesktopApiServlet.dispatch() → 本类 → core.customer_contacts。
 *   保存前经 FieldCrypto.encrypt() 加密；列表展示时经 FieldCrypto.decrypt() 解密并掩码。
 *
 * 安全要点：密文格式 FT1.<kid>.<IV||CT||TAG>，kid 纳入 GCM 的 AAD；
 *          篡改 kid 或密文会导致认证失败，不会静默返回错误明文。
 * 并发与删除：与 CustomerStore 一致（rowversion 乐观锁 + deleted_at 软删除）。
 */
public final class ContactStore {

    public static final String ENTITY = "core.customer_contacts";

    private ContactStore() {}

    /**
     * row_version 是 rowversion(timestamp) 二进制类型，由引擎自动递增；
     * 统一 CONVERT(BIGINT) 后参与乐观锁比较。
     */
    private static final String COLS =
            "id, company_id, customer_id, name, role_type, mobile_enc, email_enc, is_default, "
          + "created_at, updated_at, CONVERT(BIGINT, row_version) AS row_version";

    public static int count(String companyId, String customerId) throws Exception {  // 查：联系人总数
        String sql = "SELECT COUNT(*) FROM core.customer_contacts WHERE company_id=? AND deleted_at IS NULL "  // 查：COUNT(*) 语句
                   + (customerId == null ? "" : "AND customer_id=?");
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId);
            if (customerId != null) ps.setString(2, customerId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getInt(1) : 0; }
        }
    }

    public static List<Map<String, Object>> list(String companyId, String customerId, int offset, int limit)  // 查：联系人分页列表
            throws Exception {
        String sql = "SELECT " + COLS + " FROM core.customer_contacts WHERE company_id=? AND deleted_at IS NULL "  // 查：分页 SELECT（只取密文列）
                   + (customerId == null ? "" : "AND customer_id=? ")
                   + "ORDER BY is_default DESC, created_at DESC OFFSET ? ROWS FETCH NEXT ? ROWS ONLY";
        List<Map<String, Object>> l = new ArrayList<Map<String, Object>>();
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            int i = 1;
            ps.setString(i++, companyId);
            if (customerId != null) ps.setString(i++, customerId);
            ps.setInt(i++, offset);
            ps.setInt(i, limit);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) l.add(row(rs)); }  // 执行查询：手机/邮箱仍是密文，由上层掩码
        }
        return l;
    }

    public static Map<String, Object> find(String id) throws Exception {
        String sql = "SELECT " + COLS + " FROM core.customer_contacts WHERE id=? AND deleted_at IS NULL";
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? row(rs) : null; }
        }
    }

    public static String insert(String companyId, Map<String, String> f, String mobileEnc, String emailEnc,  // 增：新增联系人入口（手机/邮箱已加密）
                                String mobileKid, String emailKid, String userId) throws Exception {
        String id = Codec.ulid();
        String sql = "INSERT INTO core.customer_contacts(id,company_id,customer_id,name,role_type,"  // 增：INSERT（含 *_enc / *_kid 密文列）
                   + "mobile_enc,email_enc,mobile_kid,email_kid,is_default,created_by) "
                   + "VALUES(?,?,?,?,?,?,?,?,?,?,?)";
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, id);
            ps.setString(2, companyId);
            ps.setString(3, f.get("customer_id"));
            ps.setString(4, f.get("name"));
            ps.setString(5, f.get("role_type") == null ? "other" : f.get("role_type"));
            ps.setString(6, mobileEnc);
            ps.setString(7, emailEnc);
            ps.setString(8, mobileKid);
            ps.setString(9, emailKid);
            ps.setBoolean(10, "1".equals(f.get("is_default")));
            ps.setString(11, userId);
            ps.executeUpdate();  // 执行 INSERT：写入 1 行联系人
        }
        return id;
    }

    public static boolean update(String id, Map<String, String> f, String mobileEnc, String emailEnc,  // 改：乐观锁更新联系人入口
                                 String mobileKid, String emailKid, long rowVersion, String userId) throws Exception {
        String sql = "UPDATE core.customer_contacts SET name=?,role_type=?,mobile_enc=?,email_enc=?,"  // 改：UPDATE 语句（row_version 比对）
                   + "mobile_kid=?,email_kid=?,is_default=?,updated_at=SYSUTCDATETIME(),updated_by=? "
                   + "WHERE id=? AND row_version = CAST(? AS BINARY(8)) AND deleted_at IS NULL";
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, f.get("name"));
            ps.setString(2, f.get("role_type"));
            ps.setString(3, mobileEnc);
            ps.setString(4, emailEnc);
            ps.setString(5, mobileKid);
            ps.setString(6, emailKid);
            ps.setBoolean(7, "1".equals(f.get("is_default")));
            ps.setString(8, userId);
            ps.setString(9, id);
            ps.setLong(10, rowVersion);
            return ps.executeUpdate() == 1;  // 执行 UPDATE：0 行=版本冲突
        }
    }

    public static boolean softDelete(String id, String userId) throws Exception {  // 删：软删除入口
        String sql = "UPDATE core.customer_contacts SET deleted_at=SYSUTCDATETIME(), deleted_by=? "  // 删：只写 deleted_at/deleted_by
                   + "WHERE id=? AND deleted_at IS NULL";
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, userId);
            ps.setString(2, id);
            return ps.executeUpdate() == 1;  // 执行软删除 UPDATE：0 行=记录已不存在
        }
    }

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
            else if (v instanceof Number || v instanceof Boolean) sb.append(v);
            else sb.append('"').append(Json.esc(String.valueOf(v))).append('"');
        }
        Map<String, Object> cf = CustomFieldStore.values(String.valueOf(m.get("company_id")), ENTITY, id);
        if (!cf.isEmpty()) {
            if (!first) sb.append(',');
            sb.append("\"cf\":").append(Json.write(cf));
        }
        return sb.append('}').toString();
    }

    private static Map<String, Object> row(ResultSet rs) throws Exception {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", rs.getString("id"));
        m.put("company_id", rs.getString("company_id"));
        m.put("customer_id", rs.getString("customer_id"));
        m.put("name", rs.getString("name"));
        m.put("role_type", rs.getString("role_type"));
        m.put("mobile_enc", rs.getString("mobile_enc"));
        m.put("email_enc", rs.getString("email_enc"));
        m.put("is_default", rs.getBoolean("is_default"));
        m.put("created_at", rs.getTimestamp("created_at"));
        m.put("updated_at", rs.getTimestamp("updated_at"));
        m.put("row_version", rs.getLong("row_version"));
        return m;
    }
}
