package ft.service.security;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;

import ft.app.Config;
import ft.crypto.Pq;
import ft.util.Codec;

/**
 * 旧版本机密钥（V1.2.3 及以前遗留，仅用于历史 FT1 密文的只读兼容）。
 *
 * <p><b>V1.3.0 起不再是离线版的密钥根</b>：新版的字段加密、盲索引与本地敏感数据封装由
 * {@link OfflineKeyring} 的独立离线密钥体系承担（offline.keyring，FTO1.offv1.*）。
 * 本类仅保留读取旧 local.key 的能力，供 {@link FieldCrypto#decryptLegacy(String)} 解析历史密文；
 * 不再用于产生任何新密文。</p>
 */
public final class LocalKey {

    private static byte[] seed;

    private LocalKey() {}

    public static synchronized byte[] get() throws Exception {
        if (seed != null) return seed;
        File f = Config.file("local.key");
        if (f.exists()) {
            seed = Files.readAllBytes(f.toPath());
            if (seed.length != 32) throw new IllegalStateException("local.key 长度异常");
        } else {
            seed = Codec.random(32);
            Files.write(f.toPath(), seed);
            Config.restrict(f);
        }
        return seed;
    }

    /** 按用途派生 32 字节子密钥。 */
    public static byte[] derive(String purpose) throws Exception {
        return Pq.hkdf(get(),
                "ft-local-v1".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                purpose.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                32);
    }

    /** 按用途派生后直接 AES-256-GCM 封装。 */
    public static byte[] seal(String purpose, byte[] plain) throws Exception {
        return Pq.seal(derive(purpose), "ft-local-" + purpose, plain);
    }

    public static byte[] open(String purpose, byte[] sealedBytes) throws Exception {
        return Pq.open(derive(purpose), "ft-local-" + purpose, sealedBytes);
    }

    /* ---------------- 本机密钥文件导入（拖拽 / CLI 共用） ---------------- */

    /**
     * 从用户拖入的文件导入本机密钥，返回安全的类型描述（绝不包含密钥内容）。
     *
     * 支持格式：
     *   1. ft-key-v1: 前缀 + Base64URL 文本，载荷为 32 字节本机种子；
     *   2. 32 字节二进制本机种子（兼容备份文件）。
     *
     * 只读取文件内容，不执行文件；不打印明文；写入位置均受 ACL 保护。
     */
    public static synchronized String importKeyFile(File file) throws Exception {
        if (file == null || !file.isFile()) throw new IllegalStateException("密钥文件不存在或不是普通文件");
        if (file.length() <= 0 || file.length() > 65536) throw new IllegalStateException("密钥文件为空或超过 64KB");

        byte[] raw = Files.readAllBytes(file.toPath());
        String text = new String(raw, StandardCharsets.UTF_8).trim();
        String prefix = "ft-key-v1:";

        if (text.startsWith(prefix)) {
            String payload = text.substring(prefix.length()).trim();
            if (payload.isEmpty()) throw new IllegalStateException("ft-key-v1 内容为空");
            byte[] decoded;
            try { decoded = Codec.b64uDec(payload); }
            catch (Exception e) { throw new IllegalStateException("ft-key-v1 内容不是合法的 Base64URL 编码"); }

            if (decoded.length == 32) return importLocalSeed(decoded);
            throw new IllegalStateException("ft-key-v1 载荷必须为 32 字节本机密钥");
        }

        if (raw.length == 32) return importLocalSeed(raw);
        throw new IllegalStateException("不支持的密钥文件格式（仅支持 32 字节本机密钥）");
    }

    /** 本机种子：仅在缺失时写入；已有不同密钥时拒绝覆盖，避免历史密文无法解开。 */
    private static String importLocalSeed(byte[] value) throws Exception {
        if (value == null || value.length != 32) throw new IllegalStateException("本机密钥长度必须为 32 字节");
        File target = Config.file("local.key");
        if (target.exists()) {
            byte[] current = Files.readAllBytes(target.toPath());
            if (current.length == 32 && java.util.Arrays.equals(current, value)) {
                seed = current;
                return "本机密钥（已存在，未修改）";
            }
            throw new IllegalStateException("本机已有密钥，拒绝覆盖以免历史加密数据无法解密");
        }

        File tmp = Config.file("local.key.import.tmp");
        try {
            Files.write(tmp.toPath(), value);
            Config.restrict(tmp);
            Files.move(tmp.toPath(), target.toPath());
        } catch (java.nio.file.FileAlreadyExistsException e) {
            throw new IllegalStateException("本机密钥文件已存在，已取消导入");
        } catch (Exception e) {
            throw new IllegalStateException("写入本机密钥失败，请检查配置目录权限");
        } finally {
            if (tmp.exists()) { try { Files.deleteIfExists(tmp.toPath()); } catch (Exception ignore) { } }
        }
        seed = value;
        return "本机密钥（local.key）";
    }
}
