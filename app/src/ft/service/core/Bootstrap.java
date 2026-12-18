package ft.service.core;

import ft.service.security.Password;

import java.sql.Connection;
import java.sql.PreparedStatement;

import ft.app.Config;
import ft.db.Db;
import ft.util.Codec;

/**
 * 首次启动引导：库中没有任何用户时，创建默认公司与管理员账号。
 *
 * 安全约定：
 *   - 口令不写死、不入库明文，由 CSPRNG 现场生成 16 位随机口令；
 *   - Argon2id（m=19MB, t=2, p=1）散列后落库，明文只在控制台打印一次；
 *   - 账号标记 must_change_pwd=1，提示管理员尽快改密；
 *   - 幂等：只要 core.users 已有任何有效用户就不再创建，避免重复引导。
 */
public final class Bootstrap {

    public static final String DEFAULT_COMPANY_ID = "01COMPANY00000000000000001";
    public static final String ADMIN_USERNAME = "admin";

    private static final String PWD_ALPHABET =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789";

    private Bootstrap() {}

    /** 若无任何用户则创建管理员，返回新口令；已有用户时返回 null。 */
    public static String ensureAdmin() throws Exception {
        if (Db.queryInt("SELECT COUNT(*) FROM core.users WHERE deleted_at IS NULL") > 0) return null;

        String companyId = Config.get("company.id", DEFAULT_COMPANY_ID);
        String companyName = Config.get("company.name", "示例货运代理有限公司");
        String userId = Codec.ulid();
        String pwd = randomPassword(16);
        String hash = Password.hash(pwd);

        try (Connection c = Db.get()) {
            try (PreparedStatement ps = c.prepareStatement(
                    "IF NOT EXISTS (SELECT 1 FROM core.companies WHERE company_id = ?) "
                  + "INSERT INTO core.companies(id, company_id, name, owner_id, owner_name, invite_code, status, created_by) "
                  + "VALUES(?,?,?,?,?,?, 'active', ?)")) {
                ps.setString(1, companyId);
                ps.setString(2, companyId);
                ps.setString(3, companyId);
                ps.setString(4, companyName);
                ps.setString(5, userId);
                ps.setString(6, "系统管理员");
                ps.setString(7, Codec.randomHex(4).toUpperCase());
                ps.setString(8, userId);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO core.users(id, company_id, username, password_hash, display_name, "
                  + "status, must_change_pwd, password_changed_at, created_by) "
                  + "VALUES(?,?,?,?,?, 'active', 1, SYSUTCDATETIME(), ?)")) {
                ps.setString(1, userId);
                ps.setString(2, companyId);
                ps.setString(3, ADMIN_USERNAME);
                ps.setString(4, hash);
                ps.setString(5, "系统管理员");
                ps.setString(6, userId);
                ps.executeUpdate();
            }
        }
        writeCredentialFile(ADMIN_USERNAME, pwd);
        return pwd;
    }

    /**
     * 打包为 GUI 程序后没有控制台窗口，初始口令必须可查：
     * 写入用户私有目录的 initial-admin.txt，并把 ACL 收紧到当前用户。
     */
    private static void writeCredentialFile(String username, String pwd) {
        try {
            java.io.File f = Config.file("initial-admin.txt");
            String body = "FreightTracker 初始管理员口令（仅此一次，请立即登录并修改）\r\n"
                    + "用户名: " + username + "\r\n"
                    + "口令  : " + pwd + "\r\n"
                    + "生成时间: " + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date()) + "\r\n";
            java.nio.file.Files.write(f.toPath(), body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Config.restrict(f);
        } catch (Exception ignore) {
            // 写文件失败不阻断启动；弹窗仍会展示口令。
            // 安全底线：任何情况下都不把明文口令写入控制台/日志（stdout 会被 Tee 到日志文件）。
        }
    }

    /** 重置管理员口令（--reset-admin），返回新口令。 */
    public static String resetAdminPassword() throws Exception {
        String pwd = randomPassword(16);
        String hash = Password.hash(pwd);
        try (Connection c = Db.get();
             PreparedStatement ps = c.prepareStatement(
                     "UPDATE core.users SET password_hash=?, failed_login_count=0, locked_until=NULL, "
                   + "must_change_pwd=1, password_changed_at=SYSUTCDATETIME() WHERE username=?")) {
            ps.setString(1, hash);
            ps.setString(2, ADMIN_USERNAME);
            if (ps.executeUpdate() == 0) return null;
        }
        writeCredentialFile(ADMIN_USERNAME, pwd);
        return pwd;
    }

    private static String randomPassword(int len) {
        StringBuilder sb = new StringBuilder(len);
        byte[] r = Codec.random(len);
        for (int i = 0; i < len; i++) {
            sb.append(PWD_ALPHABET.charAt((r[i] & 0x7F) % PWD_ALPHABET.length()));
        }
        // 保证同时含字母与数字，满足口令强度规则
        if (sb.indexOf("0") < 0 && sb.indexOf("1") < 0 && sb.indexOf("2") < 0 && sb.indexOf("3") < 0
                && sb.indexOf("4") < 0 && sb.indexOf("5") < 0 && sb.indexOf("6") < 0 && sb.indexOf("7") < 0
                && sb.indexOf("8") < 0 && sb.indexOf("9") < 0) {
            sb.setCharAt(0, '7');
        }
        return sb.toString();
    }
}
