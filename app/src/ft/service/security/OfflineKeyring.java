package ft.service.security;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

import ft.app.Config;
import ft.crypto.Pq;
import ft.util.Codec;

/**
 * 离线版独立密钥体系（V1.3.0 起与联网版完全分离）。
 *
 * <p><b>为什么独立</b>：联网版的密钥体系以 {@code local.key}（32 字节种子）经 HKDF 派生用途子密钥，
 * 并以 {@code FT1.<kid>.} 作为字段密文前缀、由公司主密钥（CMK）参与字段加密。离线版不参与云端、
 * 不存在 CMK，也不应复用联网版的密钥文件与密文格式，否则：
 * 1) 两个版本共用同一密钥材料会形成跨版本关联与误用风险；
 * 2) 联网版轮换密钥或迁移数据时可能影响离线版历史密文；
 * 3) 离线版需要自己的密钥管理与备份边界（单机、可移植、可审计）。</p>
 *
 * <p><b>密钥文件</b>：{@code %APPDATA%\FreightTracker\offline.keyring}（ACL 仅当前用户可读写），
 * 内容为 96 字节 = 3 把彼此独立的 32 字节密钥，按固定顺序排列：</p>
 * <pre>
 *   [0..31]   fieldKey  —— AES-256-GCM 字段级信封加密（手机号、邮箱等）
 *   [32..63]  indexKey  —— HMAC-SHA256 盲索引（等值查询，不暴露明文）
 *   [64..95]  vaultKey  —— 本地敏感数据封装（本机密钥库、配置备份等）
 * </pre>
 *
 * <p><b>密文格式</b>：{@code FTO1.offv1.<base64url(IV||CT||TAG)>}；其中 {@code FTO1} 表示 Offline 1，
 * {@code offv1} 为密钥版本标识，作为 GCM AAD 的一部分参与认证，与联网版 {@code FT1.} 明确区分。</p>
 *
 * <p><b>密钥生成</b>：首次使用时用 {@link Codec#random(int)}（CSPRNG）生成 3 把独立随机密钥，
 * 一次性写入文件并收紧 ACL；绝不由口令或机器信息派生，避免可预测性。</p>
 *
 * <p><b>迁移</b>：旧版本遗留的 {@code local.key} 与 {@code FT1.local.} 密文不再用于新加密；
 * 读取到旧前缀密文时按历史兼容方式尝试用 legacy 路径解密，若失败则给出明确中文错误，
 * 不静默返回密文，避免数据被误读。</p>
 *
 * <p><b>安全底线</b>：不打印、不日志任何密钥字节；导入/导出只接受文件，界面只显示类型描述。</p>
 */
public final class OfflineKeyring {

    /** 密钥文件名（与联网版 local.key 区分）。 */
    public static final String FILE_NAME = "offline.keyring";
    /** 文件魔数（8 字节），用于识别离线版密钥文件并拒绝误用。 */
    private static final byte[] MAGIC = "FTOLKEY1".getBytes(StandardCharsets.US_ASCII);
    /** 文件版本。 */
    private static final byte VERSION = 1;
    /** 文件总长度：魔数 8 + 版本 1 + 保留 3 + 三把密钥 96 = 108 字节。 */
    public static final int FILE_LENGTH = 8 + 1 + 3 + 96;
    /** 旧版 local.key 及其派生盐：仅用于历史密文兼容读取。 */
    private static final String LEGACY_KEY_FILE = "local.key";
    private static final byte[] LEGACY_SALT = "ft-local-v1".getBytes(StandardCharsets.UTF_8);

    /** 缓存的三把密钥（首次读取时解析）。 */
    private static byte[] fieldKey;
    private static byte[] indexKey;
    private static byte[] vaultKey;

    private OfflineKeyring() {}

    /* ---------------- 读取与生成 ---------------- */

    /**
     * 取三把密钥（首次调用时生成或加载）。线程安全。
     *
     * @throws IllegalStateException 密钥文件损坏或无法写入
     */
    private static synchronized void ensureLoaded() throws Exception {
        if (fieldKey != null && indexKey != null && vaultKey != null) return;
        File f = Config.file(FILE_NAME);
        if (!f.exists()) {
            byte[] raw = buildFresh();
            writeAtomic(f, raw);
            parse(raw);
            return;
        }
        byte[] raw = Files.readAllBytes(f.toPath());
        if (raw.length != FILE_LENGTH) {
            throw new IllegalStateException("离线密钥文件 " + FILE_NAME + " 长度异常（期望 " + FILE_LENGTH
                    + " 字节，实际 " + raw.length + " 字节），可能已损坏；请恢复备份后再试");
        }
        for (int i = 0; i < MAGIC.length; i++) {
            if (raw[i] != MAGIC[i]) {
                throw new IllegalStateException("离线密钥文件 " + FILE_NAME + " 不是本程序生成的密钥文件（魔数不符）");
            }
        }
        if (raw[8] != VERSION) {
            throw new IllegalStateException("离线密钥文件版本不受支持：v" + (raw[8] & 0xFF));
        }
        parse(raw);
    }

    /** 生成全新的 3 把独立密钥并封装为文件字节。 */
    private static byte[] buildFresh() throws Exception {
        byte[] raw = new byte[FILE_LENGTH];
        System.arraycopy(MAGIC, 0, raw, 0, MAGIC.length);
        raw[8] = VERSION;
        byte[] material = Codec.random(96);
        System.arraycopy(material, 0, raw, 12, 96);
        return raw;
    }

    /** 解析文件字节为三把密钥并缓存。 */
    private static void parse(byte[] raw) {
        fieldKey = Arrays.copyOfRange(raw, 12, 44);
        indexKey = Arrays.copyOfRange(raw, 44, 76);
        vaultKey = Arrays.copyOfRange(raw, 76, 108);
    }

    /** 原子写入：先写临时文件并收紧 ACL，再替换目标文件，避免半写损坏密钥库。 */
    private static void writeAtomic(File target, byte[] raw) throws Exception {
        File tmp = Config.file(FILE_NAME + ".tmp");
        try {
            Files.write(tmp.toPath(), raw);
            Config.restrict(tmp);
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            Config.restrict(target);
        } finally {
            if (tmp.exists()) { try { Files.deleteIfExists(tmp.toPath()); } catch (Exception ignore) { } }
        }
    }

    /* ---------------- 对外能力 ---------------- */

    /** 字段加密密钥（32 字节）。 */
    public static byte[] fieldKey() throws Exception { ensureLoaded(); return fieldKey; }

    /** 盲索引密钥（32 字节）。 */
    public static byte[] indexKey() throws Exception { ensureLoaded(); return indexKey; }

    /** 本地敏感数据封装密钥（32 字节）。 */
    public static byte[] vaultKey() throws Exception { ensureLoaded(); return vaultKey; }

    /** 字段密钥标识：固定 {@code offv1}，与联网版 {@code local}/{@code cmk*} 明确区分。 */
    public static String kid() { return "offv1"; }

    /**
     * 字段级 AES-256-GCM 加密（AAD 绑定密钥标识）。
     *
     * @param plain 明文字段值；null 或空串返回 null
     * @return {@code FTO1.offv1.<base64url(IV||CT||TAG)>}
     */
    public static String encryptField(String plain) throws Exception {
        if (plain == null || plain.isEmpty()) return null;
        byte[] sealed = Pq.seal(fieldKey(), "ft-offline-field-v1|" + kid(), plain.getBytes(StandardCharsets.UTF_8));
        return FieldCrypto.PREFIX_OFFLINE + kid() + "." + Codec.b64u(sealed);
    }

    /**
     * 字段级解密。
     *
     * @param cipher {@code FTO1.<kid>.<b64url>} 或历史 {@code FT1.<kid>.<b64url>}
     * @return 明文；null/空串返回 null
     * @throws IllegalStateException 密文格式非法或认证失败
     */
    public static String decryptField(String cipher) throws Exception {
        if (cipher == null || cipher.isEmpty()) return null;
        if (cipher.startsWith(FieldCrypto.PREFIX_OFFLINE)) {
            String rest = cipher.substring(FieldCrypto.PREFIX_OFFLINE.length());
            int i = rest.indexOf('.');
            if (i < 0) throw new IllegalArgumentException("bad offline field cipher");
            String k = rest.substring(0, i);
            if (!kid().equals(k)) throw new IllegalStateException("未知的离线字段密钥标识: " + k);
            byte[] sealed = Codec.b64uDec(rest.substring(i + 1));
            byte[] plain = Pq.open(fieldKey(), "ft-offline-field-v1|" + k, sealed);
            return new String(plain, StandardCharsets.UTF_8);
        }
        // 历史兼容：旧版 local.key + FT1.local.* 的密文仍可读（只读，不再用于新加密）
        return FieldCrypto.decryptLegacy(cipher);
    }

    /**
     * 盲索引：HMAC-SHA256(indexKey, 规范化明文)，输出 32 字节。
     * indexKey 与 fieldKey 独立，避免同一密钥复用造成算法间关联。
     */
    public static byte[] blindIndex(String plain) throws Exception {
        if (plain == null) return null;
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(indexKey(), "HmacSHA256"));
        return mac.doFinal(plain.trim().toLowerCase(java.util.Locale.ROOT).getBytes(StandardCharsets.UTF_8));
    }

    /** 用 vaultKey 封装本机敏感数据（如配置中的机密项备份）。 */
    public static byte[] sealVault(byte[] plain, String aad) throws Exception {
        return Pq.seal(vaultKey(), "ft-offline-vault-v1|" + (aad == null ? "" : aad), plain);
    }

    /** 用 vaultKey 解封本机敏感数据。 */
    public static byte[] openVault(byte[] sealed, String aad) throws Exception {
        return Pq.open(vaultKey(), "ft-offline-vault-v1|" + (aad == null ? "" : aad), sealed);
    }

    /* ---------------- 密钥文件导入（拖拽 / CLI 共用） ---------------- */

    /**
     * 从用户拖入的文件导入离线密钥库，返回安全的类型描述（绝不包含密钥内容）。
     *
     * <p>支持格式：
     * 1. 本程序生成的 {@code offline.keyring}（108 字节，魔数 FTOLKEY1）；
     * 2. {@code ft-key-v1:} + Base64URL 文本，载荷为 96 字节原始密钥材料（三把密钥顺序固定）；
     * 3. 96 字节二进制原始密钥材料。</p>
     *
     * <p>安全约定：已有密钥库时拒绝覆盖，避免历史密文无法解密；只读取内容，不执行文件；
     * 不打印明文。</p>
     */
    public static synchronized String importKeyFile(File file) throws Exception {
        if (file == null || !file.isFile()) throw new IllegalStateException("密钥文件不存在或不是普通文件");
        if (file.length() <= 0 || file.length() > 65536) throw new IllegalStateException("密钥文件为空或超过 64KB");

        byte[] raw = Files.readAllBytes(file.toPath());
        byte[] material = extractMaterial(raw);
        if (material == null) {
            throw new IllegalStateException("不支持的离线密钥文件格式（需 offline.keyring 或 96 字节密钥材料）");
        }
        File target = Config.file(FILE_NAME);
        if (target.exists()) {
            byte[] current = Files.readAllBytes(target.toPath());
            if (current.length == FILE_LENGTH && Arrays.equals(Arrays.copyOfRange(current, 12, 108), material)) {
                parse(current);
                return "离线密钥库（已存在，未修改）";
            }
            throw new IllegalStateException("本机已有离线密钥库，拒绝覆盖以免历史加密数据无法解密");
        }
        byte[] fileBytes = new byte[FILE_LENGTH];
        System.arraycopy(MAGIC, 0, fileBytes, 0, MAGIC.length);
        fileBytes[8] = VERSION;
        System.arraycopy(material, 0, fileBytes, 12, 96);
        writeAtomic(target, fileBytes);
        parse(fileBytes);
        return "离线密钥库（offline.keyring）";
    }

    /** 从导入文件字节提取 96 字节密钥材料；格式不符返回 null。 */
    private static byte[] extractMaterial(byte[] raw) {
        if (raw.length == FILE_LENGTH && raw[0] == MAGIC[0] && raw[1] == MAGIC[1]) {
            byte[] m = Arrays.copyOfRange(raw, 12, 108);
            return isUsable(m) ? m : null;
        }
        if (raw.length == 96) return isUsable(raw) ? raw : null;
        String text = new String(raw, StandardCharsets.UTF_8).trim();
        String prefix = "ft-key-v1:";
        if (text.startsWith(prefix)) {
            try {
                byte[] m = Codec.b64uDec(text.substring(prefix.length()).trim());
                return m.length == 96 && isUsable(m) ? m : null;
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    /** 拒绝全零等明显无熵的密钥材料。 */
    private static boolean isUsable(byte[] material) {
        boolean allZero = true;
        for (byte b : material) if (b != 0) { allZero = false; break; }
        return !allZero;
    }

    /** 仅用于测试：清空内存缓存（不删除文件）。 */
    static synchronized void clearCacheForTest() {
        fieldKey = null; indexKey = null; vaultKey = null;
    }
}
