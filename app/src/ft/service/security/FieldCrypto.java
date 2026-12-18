package ft.service.security;

import java.nio.charset.StandardCharsets;

import ft.crypto.Pq;
import ft.util.Codec;

/**
 * 字段级信封加密（手机号、邮箱等个人敏感信息）。
 *
 * 密钥来源：仅使用本机密钥（local.key）按用途派生的字段密钥——
 * 数据不出本机，换机时需重新录入或迁移 local.key。
 * 密文格式：FT1.<kid>.<base64url(IV||CT||TAG)>，kid 固定为 local。
 */
public final class FieldCrypto {

    private static final String PREFIX = "FT1.";

    private FieldCrypto() {}

    /** 字段密钥标识：本机派生密钥固定为 local。 */
    public static String kid() {
        return "local";
    }

    /**
     * 在 sec.crypto_keys 中登记当前字段密钥（幂等）。
     *
     * core.customer_contacts.mobile_kid / email_kid 有外键指向 sec.crypto_keys.kid，
     * 因此写入密文前必须先登记。字段密钥本身不入库（由本机密钥派生），
     * 这里只登记元数据：用途 dek、算法 AES-256-GCM、指纹为 kid 的 SHA-256。
     */
    public static void ensureRegistered(String companyId) throws Exception {  // 前置：登记字段密钥（kid 外键 sec.crypto_keys）
        String k = kid();
        try (java.sql.Connection c = ft.db.Db.get()) {
            try (java.sql.PreparedStatement ps = c.prepareStatement(
                    "SELECT COUNT(*) FROM sec.crypto_keys WHERE kid = ?")) {
                ps.setString(1, k);
                try (java.sql.ResultSet rs = ps.executeQuery()) {
                    if (rs.next() && rs.getInt(1) > 0) return;
                }
            }
            try (java.sql.PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO sec.crypto_keys(id, kid, company_id, purpose, algorithm, key_version, "
                  + "public_key, private_key_enc, fingerprint, status, not_before) "
                  + "VALUES(?,?,?, 'dek', 'AES-256-GCM', 1, N'', ?, ?, 'active', SYSUTCDATETIME())")) {
                ps.setString(1, Codec.ulid());
                ps.setString(2, k);
                ps.setString(3, companyId);
                ps.setString(4, "derived:HKDF-SHA256(ft-field-v1|" + k + ")");
                ps.setString(5, Codec.sha256Hex(k.getBytes(StandardCharsets.UTF_8)));
                ps.executeUpdate();
            }
        }
    }

    public static String encrypt(String plain) throws Exception {  // 加密：AES-256-GCM 信封加密，kid 标记密钥版本
        if (plain == null || plain.isEmpty()) return null;
        byte[] key = keyFor(kid());
        byte[] sealed = Pq.seal(key, "ft-field-v1|" + kid(), plain.getBytes(StandardCharsets.UTF_8));
        return PREFIX + kid() + "." + Codec.b64u(sealed);
    }

    public static String decrypt(String cipher) throws Exception {
        if (cipher == null || cipher.isEmpty()) return null;
        if (!cipher.startsWith(PREFIX)) {
            // 安全告警：字段值不是密文。可能是历史明文或有人替换了密文列。
            // 保留返回以兼容历史数据，但必须留下可审计的告警痕迹。
            System.err.println("[SECURITY] 字段值非 FT1 密文，按历史明文处理；请核查是否被篡改");
            return cipher;
        }
        String rest = cipher.substring(PREFIX.length());
        int i = rest.indexOf('.');
        if (i < 0) throw new IllegalArgumentException("bad field cipher");
        String kid = rest.substring(0, i);
        byte[] sealed = Codec.b64uDec(rest.substring(i + 1));
        byte[] plain = Pq.open(keyFor(kid), "ft-field-v1|" + kid, sealed);
        return new String(plain, StandardCharsets.UTF_8);
    }

    /** 盲索引：HMAC-SHA256(值) 截断为 32 字节，用于等值查询而不暴露明文。 */
    public static byte[] blindIndex(String plain) throws Exception {
        // 注意：盲索引是确定性派生，更换派生方式会使历史索引失效。
        // 当前与字段加密共用基础密钥但 HMAC 与 AES-GCM 用途天然分离（不同算法），
        // 风险可控；如需更强域分离，须配套全量数据重索引迁移。
        byte[] key = keyFor(kid());
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(plain.getBytes(StandardCharsets.UTF_8));
    }

    /** 取字段密钥：无论历史 kid 为何，独立版本一律使用本机派生密钥。 */
    private static byte[] keyFor(String kid) throws Exception {
        return LocalKey.derive("field");
    }
}
