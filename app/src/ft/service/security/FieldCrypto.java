package ft.service.security;

import java.nio.charset.StandardCharsets;

import ft.crypto.Pq;
import ft.util.Codec;

/**
 * 字段级信封加密（手机号、邮箱等个人敏感信息）——离线版独立密钥体系（V1.3.0）。
 *
 * <p><b>密钥来源</b>：只使用 {@link OfflineKeyring} 提供的 fieldKey（AES-256-GCM）与 indexKey（HMAC-SHA256）。
 * 与联网版的 local.key / cmk / FT1. 前缀完全独立，互不复用。</p>
 *
 * <p><b>密文格式</b>：{@code FTO1.offv1.<base64url(IV||CT||TAG)>}；其中 {@code FTO1} 表示 Offline 1，
 * {@code offv1} 为离线字段密钥标识。AAD 绑定该标识，防止跨版本/跨密钥的密文替换。</p>
 *
 * <p><b>历史兼容</b>：旧版遗留的 {@code FT1.<kid>.} 密文仍可经只读路径用旧 local.key 解密，
 * 但不会再产生新的 FT1 密文；升级后由 {@link LegacyKeyMigrator} 统一重加密为 FTO1。</p>
 */
public final class FieldCrypto {

    /** 旧版联网体系密文前缀（仅用于历史兼容读取）。 */
    public static final String PREFIX_LEGACY = "FT1.";
    /** 离线版密文前缀。 */
    public static final String PREFIX_OFFLINE = "FTO1.";
    /** 旧版本机密钥派生盐（仅历史兼容读取用）。 */
    private static final byte[] LEGACY_SALT = "ft-local-v1".getBytes(StandardCharsets.UTF_8);

    private FieldCrypto() {}

    /** 当前字段密钥标识：offv1（由 OfflineKeyring 管理）。 */
    public static String kid() {
        return OfflineKeyring.kid();
    }

    /**
     * 在 sec.crypto_keys 中登记离线字段密钥元数据（幂等）。
     *
     * <p>core.customer_contacts.mobile_kid / email_kid 有外键指向 sec.crypto_keys.kid，
     * 因此写入密文前必须先登记。字段密钥本身不入库（只存在 offline.keyring 文件中），
     * 这里只登记元数据：kid=offv1、用途 dek、算法 AES-256-GCM、指纹为 kid 的 SHA-256。</p>
     */
    public static void ensureRegistered(String companyId) throws Exception {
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
                ps.setString(4, "offline-keyring:fieldKey(AES-256-GCM)");
                ps.setString(5, Codec.sha256Hex(k.getBytes(StandardCharsets.UTF_8)));
                ps.executeUpdate();
            }
        }
    }

    /**
     * 加密字段值（只产生离线版 FTO1 密文）。
     *
     * @param plain 明文；null 或空串返回 null
     * @return {@code FTO1.offv1.<base64url>}
     */
    public static String encrypt(String plain) throws Exception {
        return OfflineKeyring.encryptField(plain);
    }

    /**
     * 解密字段值：同时接受 FTO1 新密文与 FT1 历史密文。
     *
     * @param cipher 密文
     * @return 明文；null/空串返回 null
     */
    public static String decrypt(String cipher) throws Exception {
        if (cipher == null || cipher.isEmpty()) return null;
        if (cipher.startsWith(PREFIX_OFFLINE)) return OfflineKeyring.decryptField(cipher);
        if (cipher.startsWith(PREFIX_LEGACY)) return decryptLegacy(cipher);
        // 安全告警：不是已知密文格式，按历史明文处理并留痕
        System.err.println("[SECURITY] 字段值非 FTO1/FT1 密文，按历史明文处理；请核查是否被篡改");
        return cipher;
    }

    /**
     * 历史兼容：用旧 local.key 派生密钥解密 FT1 密文（只读）。
     *
     * @param cipher FT1 密文
     * @return 明文
     * @throws IllegalStateException 旧 local.key 缺失或认证失败
     */
    static String decryptLegacy(String cipher) throws Exception {
        if (cipher == null || cipher.isEmpty()) return null;
        if (!cipher.startsWith(PREFIX_LEGACY)) throw new IllegalArgumentException("bad legacy field cipher");
        String rest = cipher.substring(PREFIX_LEGACY.length());
        int i = rest.indexOf('.');
        if (i < 0) throw new IllegalArgumentException("bad legacy field cipher");
        String k = rest.substring(0, i);
        byte[] sealed = Codec.b64uDec(rest.substring(i + 1));
        byte[] fieldKey = legacyFieldKey();
        byte[] plain = Pq.open(fieldKey, "ft-field-v1|" + k, sealed);
        return new String(plain, StandardCharsets.UTF_8);
    }

    /** 旧 local.key 派生：legacyFieldKey = HKDF(local.key, "ft-local-v1", "field")。 */
    private static byte[] legacyFieldKey() throws Exception {
        java.io.File f = ft.app.Config.file("local.key");
        if (!f.exists()) {
            throw new IllegalStateException("存在旧版 FT1 密文但缺少 local.key，无法解密；请恢复备份后再试");
        }
        byte[] seed = java.nio.file.Files.readAllBytes(f.toPath());
        if (seed.length != 32) throw new IllegalStateException("local.key 长度异常");
        return Pq.hkdf(seed, LEGACY_SALT, "field".getBytes(StandardCharsets.UTF_8), 32);
    }

    /** 盲索引：HMAC-SHA256(indexKey, 规范化明文)，32 字节；与字段密钥分离。 */
    public static byte[] blindIndex(String plain) throws Exception {
        return OfflineKeyring.blindIndex(plain);
    }
}
