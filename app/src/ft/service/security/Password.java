package ft.service.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;

import ft.util.Codec;

/**
 * 口令散列：Argon2id（FIPS 尚未标准化，RFC 9106 规范）。
 * 编码串格式：$argon2id$v=19$m=<KB>,t=<iter>,p=<par>$<b64salt>$<b64hash>
 * 与课程设计《数据库设计说明书》core.users.password_hash 约定一致。
 */
public final class Password {

    // RFC 9106 高安全档：64 MB / t=3 / p=4。
    // 显著提升抗 GPU/ASIC 离线爆破能力；verify 从 PHC 串读取参数，历史哈希仍可验证。
    private static final int MEMORY_KB = 65536;   // 64 MB
    private static final int ITERATIONS = 3;
    private static final int PARALLELISM = 4;
    private static final int HASH_LEN = 32;
    private static final int SALT_LEN = 16;

    private Password() {}

    public static String hash(String password) {
        byte[] salt = Codec.random(SALT_LEN);
        byte[] h = derive(password, salt, MEMORY_KB, ITERATIONS, PARALLELISM, HASH_LEN);
        Base64.Encoder e = Base64.getEncoder().withoutPadding();
        return "$argon2id$v=19$m=" + MEMORY_KB + ",t=" + ITERATIONS + ",p=" + PARALLELISM
                + "$" + e.encodeToString(salt) + "$" + e.encodeToString(h);
    }

    public static boolean verify(String password, String encoded) {
        try {
            if (encoded == null || !encoded.startsWith("$argon2id$")) return false;
            String[] p = encoded.split("\\$");
            if (p.length != 6) return false;
            String[] kv = p[3].split(",");
            int m = Integer.parseInt(kv[0].substring(2));
            int t = Integer.parseInt(kv[1].substring(2));
            int par = Integer.parseInt(kv[2].substring(2));
            // 上界保护：数据库被篡改时防止构造超大内存/迭代参数造成 DoS。
            if (m < 8192 || m > 262144 || t < 1 || t > 10 || par < 1 || par > 8) return false;
            byte[] salt = Base64.getDecoder().decode(p[4]);
            byte[] expect = Base64.getDecoder().decode(p[5]);
            byte[] actual = derive(password, salt, m, t, par, expect.length);
            return MessageDigest.isEqual(expect, actual);
        } catch (Exception e) {
            return false;
        }
    }

    private static byte[] derive(String password, byte[] salt, int m, int t, int par, int len) {
        Argon2Parameters params = new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withMemoryAsKB(m)
                .withIterations(t)
                .withParallelism(par)
                .withSalt(salt)
                .build();
        Argon2BytesGenerator g = new Argon2BytesGenerator();
        g.init(params);
        byte[] out = new byte[len];
        g.generateBytes(password.toCharArray(), out);
        return out;
    }

    /** 口令强度校验：至少 10 位，且包含字母与数字。 */
    public static String strengthError(String pwd) {
        if (pwd == null || pwd.length() < 10) return "口令至少 10 位";
        boolean hasLetter = false, hasDigit = false;
        for (char c : pwd.toCharArray()) {
            if (Character.isLetter(c)) hasLetter = true;
            if (Character.isDigit(c)) hasDigit = true;
        }
        if (!hasLetter || !hasDigit) return "口令需同时包含字母与数字";
        return null;
    }

    public static byte[] utf8(String s) { return s.getBytes(StandardCharsets.UTF_8); }
}
