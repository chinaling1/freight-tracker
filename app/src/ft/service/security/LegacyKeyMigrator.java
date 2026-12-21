package ft.service.security;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import ft.db.Db;

/**
 * 旧版密钥体系（V1.2.3 及以前）的历史密文迁移器。
 *
 * <p><b>为什么需要</b>：V1.3.0 起离线版改用独立密钥体系 {@link OfflineKeyring}
 * （offline.keyring，密文前缀 FTO1.offv1.）。若用户从旧版本升级，数据库里可能留有
 * {@code FT1.local.*} 旧密文；新旧两套密钥体系互不复用，必须把它们逐条用新密钥重写，
 * 否则读取时依赖旧 local.key 兼容路径，长期存在两套体系并存的隐患。</p>
 *
 * <p><b>做什么</b>：扫描 {@code core.customer_contacts} 中 mobile_enc / email_enc 以 FT1. 开头的记录，
 * 用旧 local.key 解密明文后立即用离线 fieldKey 重新加密，更新为 FTO1 密文并把 kid 改为 offv1；
 * 全部成功则记录日志；若旧 local.key 缺失则跳过（保留兼容读取），不中断启动。</p>
 *
 * <p><b>幂等</b>：已为 FTO1 的记录不会被再次处理；重复执行结果为 0 条。</p>
 *
 * <p><b>安全</b>：只在内存中持有明文并尽快丢弃；不打印明文或密钥；日志只报数量。</p>
 */
public final class LegacyKeyMigrator {

    private LegacyKeyMigrator() {}

    /**
     * 执行迁移（幂等）。
     *
     * @return 被重写的记录条数（0 表示无需迁移）
     */
    public static int migrate() {
        try {
            int total = 0;
            List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
            try (Connection c = Db.get();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT id, mobile_enc, email_enc FROM core.customer_contacts "
                       + "WHERE (mobile_enc LIKE 'FT1.%' OR email_enc LIKE 'FT1.%')");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new java.util.LinkedHashMap<String, Object>();
                    m.put("id", rs.getString(1));
                    m.put("mobile_enc", rs.getString(2));
                    m.put("email_enc", rs.getString(3));
                    rows.add(m);
                }
            }
            if (rows.isEmpty()) return 0;
            // 先确认旧 local.key 可用；缺失则整体跳过，避免迁移到一半失败
            try {
                FieldCrypto.decryptLegacy("FT1.local.AAAAAAAA");
            } catch (IllegalStateException missingKey) {
                // 仅当明确是缺 local.key 时才跳过；其他异常（如格式错误）不代表缺密钥
                if (String.valueOf(missingKey.getMessage()).contains("local.key")) {
                    System.out.println("[keymigrate] 检测到旧 FT1 密文但缺少旧 local.key，保留旧密钥以兼容读取；未迁移");
                    return 0;
                }
            } catch (Exception ignore) {
                // 探测用的假密文必然认证失败，属预期；继续真正的迁移
            }
            FieldCrypto.ensureRegistered("01COMPANY00000000000000001");
            String kid = FieldCrypto.kid();
            for (Map<String, Object> row : rows) {
                String id = String.valueOf(row.get("id"));
                String newMob = migrateOne((String) row.get("mobile_enc"));
                String newEml = migrateOne((String) row.get("email_enc"));
                try (Connection c = Db.get();
                     PreparedStatement ps = c.prepareStatement(
                             "UPDATE core.customer_contacts SET mobile_enc=?, email_enc=?, "
                           + "mobile_kid=CASE WHEN ? IS NULL THEN mobile_kid ELSE ? END, "
                           + "email_kid=CASE WHEN ? IS NULL THEN email_kid ELSE ? END WHERE id=?")) {
                    ps.setString(1, newMob);
                    ps.setString(2, newEml);
                    ps.setString(3, newMob);
                    ps.setString(4, kid);
                    ps.setString(5, newEml);
                    ps.setString(6, kid);
                    ps.setString(7, id);
                    ps.executeUpdate();
                }
                total++;
            }
            if (total > 0) System.out.println("[keymigrate] 旧版 FT1 密文已重写为离线新体系 FTO1：" + total + " 条联系人记录");
            return total;
        } catch (Exception e) {
            // 迁移失败不阻断启动：旧密文仍可经 decryptLegacy 兼容读取
            System.err.println("[keymigrate] 旧密文迁移未完成：" + e.getClass().getSimpleName() + " " + e.getMessage());
            return 0;
        }
    }

    /** 单字段迁移：FT1 密文 → FTO1 密文；其他情况原样返回。 */
    private static String migrateOne(String cipher) throws Exception {
        if (cipher == null || cipher.isEmpty()) return cipher;
        if (!cipher.startsWith(FieldCrypto.PREFIX_LEGACY)) return cipher;
        String plain = FieldCrypto.decryptLegacy(cipher);
        return FieldCrypto.encrypt(plain);
    }
}
