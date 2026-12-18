package ft.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 编码与随机性基础工具：Base64URL（无填充）、十六进制、SHA-256、ULID、HLC、随机数。
 *
 * <p><b>职责</b>：把项目各处都会用到的编解码／摘要／ID 生成逻辑集中到一处，统一格式细节
 * （如 Base64URL 去填充、ULID 用 Crockford 字母表），避免各模块各写一套导致互不兼容。
 *
 * <p><b>与其他类的关系</b>：纯静态工具类，不依赖业务类；被 {@code ft.db.Db}／{@code ft.db.Migrator}
 * 用于生成数据库口令与脚本校验和，被安全与业务模块用于生成 ID、摘要和随机串。
 *
 * <p><b>典型调用链</b>：首次启动 → {@link #random(int)} + {@link #b64u(byte[])} 生成口令；
 * 写库记录 → {@link #ulid()} 生成主键；变更记录 → {@link #hlc(long, int, String)} 生成排序键；
 * 迁移登记 → {@link #sha256Hex(byte[])} 计算脚本校验和。
 */
public final class Codec {

    /** 密码学安全随机源，全进程共享一个实例即可。 */
    public static final SecureRandom RNG = new SecureRandom();

    /** 十六进制与 Base32 的位运算常量。 */
    private static final int HEX_RADIX = 16;
    private static final int HEX_MASK = 0xF;
    private static final int BITS_PER_CHAR = 5;
    private static final long BASE32_MASK = 31L;

    /** ULID：10 位时间字符 + 16 位随机字符，共 26 位；随机部分取自 10 字节。 */
    private static final char[] ULID_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();
    private static final int ULID_TIME_CHARS = 10;
    private static final int ULID_RANDOM_BYTES = 10;
    private static final int ULID_TOTAL_CHARS = 26;

    /** HLC 两段定长数字的格式：13 位毫秒 + 5 位逻辑计数。 */
    private static final String HLC_TIME_FORMAT = "%013d";
    private static final String HLC_COUNTER_FORMAT = "%05d";

    private Codec() {}

    /**
     * 把字节编码为 Base64URL（去掉末尾的 '='）。
     *
     * @param bytes 原始字节
     * @return URL 与文件名安全的字符串
     */
    public static String b64u(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * 解码 Base64URL 字符串。
     *
     * @param encoded Base64URL 文本（可不带 padding）
     * @return 解码后的字节
     * @throws IllegalArgumentException 输入不是合法 Base64URL
     */
    public static byte[] b64uDec(String encoded) {
        return Base64.getUrlDecoder().decode(encoded);
    }

    /**
     * 解码 Base64URL 并按 UTF-8 转成字符串。
     *
     * @param encoded Base64URL 文本
     * @return 解码后的 UTF-8 字符串
     */
    public static String b64uDecStr(String encoded) {
        return new String(b64uDec(encoded), StandardCharsets.UTF_8);
    }

    /**
     * 字节数组转小写十六进制。
     *
     * @param bytes 原始字节
     * @return 长度为输入两倍的十六进制字符串
     */
    public static String hex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            builder.append(Character.forDigit((value >> 4) & HEX_MASK, HEX_RADIX));
            builder.append(Character.forDigit(value & HEX_MASK, HEX_RADIX));
        }
        return builder.toString();
    }

    /**
     * 十六进制字符串还原为字节数组。
     *
     * @param hexString 偶数长度的十六进制文本
     * @return 还原后的字节
     * @throws IllegalArgumentException／NumberFormatException 输入非法
     */
    public static byte[] hexDec(String hexString) {
        if ((hexString.length() & 1) != 0) throw new IllegalArgumentException("odd hex");
        byte[] output = new byte[hexString.length() / 2];
        for (int index = 0; index < output.length; index++) {
            int high = Character.digit(hexString.charAt(index * 2), HEX_RADIX);
            int low = Character.digit(hexString.charAt(index * 2 + 1), HEX_RADIX);
            output[index] = (byte) ((high << 4) | low);
        }
        return output;
    }

    /**
     * 计算 SHA-256 摘要。
     *
     * @param bytes 原始字节
     * @return 32 字节摘要
     * @throws IllegalStateException JVM 不支持 SHA-256 时抛出（实际不会发生）
     */
    public static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    /**
     * 计算 SHA-256 摘要并转成小写十六进制。
     *
     * @param bytes 原始字节
     * @return 64 位十六进制字符串
     */
    public static String sha256Hex(byte[] bytes) { return hex(sha256(bytes)); }

    /**
     * 生成密码学安全的随机字节。
     *
     * @param length 字节数
     * @return 长度为 length 的随机字节数组
     */
    public static byte[] random(int length) {
        byte[] bytes = new byte[length];
        RNG.nextBytes(bytes);
        return bytes;
    }

    /**
     * 生成随机十六进制串。
     *
     * @param byteCount 随机字节数
     * @return 长度为 byteCount * 2 的字符串
     */
    public static String randomHex(int byteCount) { return hex(random(byteCount)); }

    /**
     * 生成 ULID：48 位毫秒时间戳 + 80 位随机，26 位 Crockford Base32，字典序即时间序。
     *
     * @return 26 字符的 ULID 文本
     */
    public static String ulid() {
        long timestamp = System.currentTimeMillis();
        char[] encoded = new char[ULID_TOTAL_CHARS];
        // 时间戳占前 10 个字符：高位在左，逐 5 位取一位
        for (int index = ULID_TIME_CHARS - 1; index >= 0; index--) {
            encoded[index] = ULID_ALPHABET[(int) (timestamp & BASE32_MASK)];
            timestamp >>>= BITS_PER_CHAR;
        }
        // 随机部分占后 16 个字符：把 10 字节按 5 位一组重新分组
        byte[] randomBytes = random(ULID_RANDOM_BYTES);
        int accumulator = 0, pendingBits = 0, outputIndex = ULID_TIME_CHARS;
        for (int index = 0; index < ULID_RANDOM_BYTES; index++) {
            accumulator = (accumulator << 8) | (randomBytes[index] & 0xFF);
            pendingBits += 8;
            while (pendingBits >= BITS_PER_CHAR) {
                pendingBits -= BITS_PER_CHAR;
                encoded[outputIndex++] = ULID_ALPHABET[(accumulator >> pendingBits) & (int) BASE32_MASK];
            }
        }
        return new String(encoded);
    }

    /**
     * 生成混合逻辑时钟 HLC 文本：{@code <物理毫秒>:<逻辑计数>:<节点ID>}，用于跨设备增量排序。
     *
     * @param wallMs  物理毫秒时间戳
     * @param counter 同一毫秒内的逻辑计数
     * @param node    节点标识
     * @return 定长时间／计数字段 + 节点 ID 组成的字符串
     */
    public static String hlc(long wallMs, int counter, String node) {
        StringBuilder builder = new StringBuilder(40);
        String timeText = String.format(HLC_TIME_FORMAT, wallMs);
        builder.append(timeText).append(':').append(String.format(HLC_COUNTER_FORMAT, counter)).append(':').append(node);
        return builder.toString();
    }
}
