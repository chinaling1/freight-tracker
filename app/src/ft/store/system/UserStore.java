package ft.store.system;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.Map;

import ft.db.Db;
import ft.service.security.Password;

/**
 * core.users（登录账号表）访问层。
 *
 * 表用途：保存登录用户名、Argon2id 口令哈希、显示名、失败计数与锁定时间。
 * 链路：LoginServlet / DesktopApiServlet.login() → 本类 → core.users。
 *      成功登录重置 failed_login_count；失败累加并在阈值后写 locked_until（15 分钟锁定）。
 * 安全：口令以 Argon2id PHC 串存放，verify 使用常量时间比较；不写明文口令到日志。
 */
public final class UserStore {

    private UserStore() {}

    public static Map<String, Object> findByUsername(String username) throws Exception {  // 查：按用户名取账号入口
        String sql = "SELECT id, company_id, username, password_hash, display_name, status, "  // 查：按用户名取账号（含锁定/失败次数字段）
                   + "failed_login_count, locked_until, must_change_pwd FROM core.users "
                   + "WHERE username = ? AND deleted_at IS NULL";
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                Map<String, Object> m = new LinkedHashMap<String, Object>();
                m.put("id", rs.getString("id"));
                m.put("company_id", rs.getString("company_id"));
                m.put("username", rs.getString("username"));
                m.put("password_hash", rs.getString("password_hash"));
                m.put("display_name", rs.getString("display_name"));
                m.put("status", rs.getString("status"));
                m.put("failed_login_count", rs.getInt("failed_login_count"));
                m.put("locked_until", rs.getTimestamp("locked_until"));
                m.put("must_change_pwd", rs.getBoolean("must_change_pwd"));
                return m;
            }
        }
    }

    public static void onLoginSuccess(String userId, String ip) throws Exception {  // 改：登录成功重置入口
        String sql = "UPDATE core.users SET failed_login_count = 0, locked_until = NULL, "  // 改：登录成功重置失败计数
                   + "last_login_at = SYSUTCDATETIME(), last_login_ip = ? WHERE id = ?";
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, ip);
            ps.setString(2, userId);
            ps.executeUpdate();  // 执行重置 UPDATE
        }
    }

    /** 连续 5 次失败锁定 15 分钟。 */
    public static void onLoginFailed(String userId) throws Exception {  // 改：登录失败计数入口
        String sql = "UPDATE core.users SET failed_login_count = failed_login_count + 1, "  // 改：失败计数 +1，满 5 次锁 15 分钟
                   + "locked_until = CASE WHEN failed_login_count + 1 >= 5 "
                   + "THEN DATEADD(MINUTE, 15, SYSUTCDATETIME()) ELSE locked_until END "
                   + "WHERE id = ?";
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, userId);
            ps.executeUpdate();  // 执行失败计数 UPDATE
        }
    }

    public static void changePassword(String userId, String newPwd) throws Exception {
        String sql = "UPDATE core.users SET password_hash = ?, password_changed_at = SYSUTCDATETIME(), "
                   + "must_change_pwd = 0 WHERE id = ?";
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, Password.hash(newPwd));
            ps.setString(2, userId);
            ps.executeUpdate();
        }
    }

    public static int countUsers() throws Exception {
        return Db.queryInt("SELECT COUNT(*) FROM core.users WHERE deleted_at IS NULL");
    }

    public static boolean isLocked(Map<String, Object> u) {
        Timestamp t = (Timestamp) u.get("locked_until");
        return t != null && t.getTime() > System.currentTimeMillis();
    }
}
