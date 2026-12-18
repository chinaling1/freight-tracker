package ft.util;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极简 JSON 解析与生成。
 *
 * <p><b>职责</b>：在项目内部提供 object / array / string / number / boolean / null 的最小实现，
 * 既能把文本解析成 Map/List，也能把 Map/List 序列化回文本。故意不引入第三方库，保持安装包体积最小。
 *
 * <p><b>与其他类的关系</b>：纯静态入口 {@link #parse(String)}／{@link #obj(String)}／{@link #write(Object)}
 * 供桌面端 API 解析请求与响应、供业务层提取字段；实例内部状态（{@code source}／{@code position}）仅单次解析期间有效。
 *
 * <p><b>典型调用链</b>：JSON 文本 → {@link #obj(String)} → {@link #str(Map, String)}／
 * {@link #num(Map, String, long)}／{@link #arr(Map, String)} 读取字段；
 * 本地组装报文 → {@link #write(Object)} → {@link #utf8(String)} 作为请求体。
 *
 * <p>只覆盖项目需要的类型；不追求严格 JSON 规范（如代理对、超长整数的精确保存）。
 */
public final class Json {

    private final String source;
    private int position;

    private Json(String source) { this.source = source; }

    /**
     * 把 JSON 文本解析为 Java 对象。
     *
     * @param text 完整 JSON 文本，不能为 null
     * @return Map／List／String／Number／Boolean／null 之一
     * @throws IllegalArgumentException 输入为 null、格式错误或存在尾随内容
     * @sideEffect 无；每次调用创建独立解析器实例
     */
    public static Object parse(String text) {
        if (text == null) throw new IllegalArgumentException("null json");
        Json parser = new Json(text);
        parser.ws();
        Object value = parser.value();
        parser.ws();
        if (parser.position != text.length()) throw new IllegalArgumentException("trailing json at " + parser.position);
        return value;
    }

    /**
     * 解析并确保根节点是 JSON 对象。
     *
     * @param text 完整 JSON 文本
     * @return 键值映射（保持原顺序）
     * @throws IllegalArgumentException 文本非法或根节点不是对象
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> obj(String text) {
        Object value = parse(text);
        if (!(value instanceof Map)) throw new IllegalArgumentException("not an object");
        return (Map<String, Object>) value;
    }

    /**
     * 取字符串字段，把任意非 null 值转成字符串。
     *
     * @param object 已解析的对象
     * @param key    字段名
     * @return 字段文本；字段不存在或为 null 时返回 null
     */
    public static String str(Map<String, Object> object, String key) {
        Object value = object.get(key);
        return value == null ? null : String.valueOf(value);
    }

    /**
     * 取字符串字段，缺失时返回缺省值。
     *
     * @param object 已解析的对象
     * @param key    字段名
     * @param defaultValue 缺失时返回的值
     * @return 字段文本或 defaultValue
     */
    public static String str(Map<String, Object> object, String key, String defaultValue) {
        String value = str(object, key);
        return value == null ? defaultValue : value;
    }

    /**
     * 取整数字段。
     *
     * @param object 已解析的对象
     * @param key    字段名
     * @param defaultValue 字段缺失或不是数字时返回的值
     * @return 字段的 long 值或 defaultValue
     */
    public static long num(Map<String, Object> object, String key, long defaultValue) {
        Object value = object.get(key);
        if (value instanceof Number) return ((Number) value).longValue();
        return defaultValue;
    }

    /**
     * 取布尔字段。
     *
     * @param object 已解析的对象
     * @param key    字段名
     * @param defaultValue 字段缺失或不是布尔时返回的值
     * @return 字段布尔值或 defaultValue
     */
    public static boolean bool(Map<String, Object> object, String key, boolean defaultValue) {
        Object value = object.get(key);
        if (value instanceof Boolean) return (Boolean) value;
        return defaultValue;
    }

    /**
     * 取数组字段。
     *
     * @param object 已解析的对象
     * @param key    字段名
     * @return 字段对应的 List；缺失或类型不符时返回空列表（非 null）
     */
    @SuppressWarnings("unchecked")
    public static List<Object> arr(Map<String, Object> object, String key) {
        Object value = object.get(key);
        if (value instanceof List) return (List<Object>) value;
        return new ArrayList<Object>();
    }

    /** 跳过空白字符（空格、制表符、换行、回车）。 */
    private void ws() {
        while (position < source.length()) {
            char currentChar = source.charAt(position);
            if (currentChar == ' ' || currentChar == '\t' || currentChar == '\n' || currentChar == '\r') position++;
            else break;
        }
    }

    /** 按首字符分派到对应的解析器。 */
    private Object value() {
        if (position >= source.length()) throw new IllegalArgumentException("eof");
        char currentChar = source.charAt(position);
        switch (currentChar) {
            case '{': return object();
            case '[': return array();
            case '"': return string();
            case 't': expect("true"); return Boolean.TRUE;
            case 'f': expect("false"); return Boolean.FALSE;
            case 'n': expect("null"); return null;
            default: return number();
        }
    }

    /** 校验当前位置是否为关键字并前移游标。 */
    private void expect(String keyword) {
        if (!source.startsWith(keyword, position)) throw new IllegalArgumentException("bad token at " + position);
        position += keyword.length();
    }

    /** 解析 JSON 对象，保持字段声明顺序。 */
    private Map<String, Object> object() {
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        position++; // {
        ws();
        if (position < source.length() && source.charAt(position) == '}') { position++; return result; }
        while (true) {
            ws();
            String key = string();
            ws();
            if (source.charAt(position) != ':') throw new IllegalArgumentException("expected : at " + position);
            position++;
            ws();
            result.put(key, value());
            ws();
            char currentChar = source.charAt(position);
            if (currentChar == ',') { position++; continue; }
            if (currentChar == '}') { position++; return result; }
            throw new IllegalArgumentException("expected , or } at " + position);
        }
    }

    /** 解析 JSON 数组。 */
    private List<Object> array() {
        List<Object> result = new ArrayList<Object>();
        position++; // [
        ws();
        if (position < source.length() && source.charAt(position) == ']') { position++; return result; }
        while (true) {
            ws();
            result.add(value());
            ws();
            char currentChar = source.charAt(position);
            if (currentChar == ',') { position++; continue; }
            if (currentChar == ']') { position++; return result; }
            throw new IllegalArgumentException("expected , or ] at " + position);
        }
    }

    /** 解析带转义的字符串（含 Unicode 转义序列）。 */
    private String string() {
        if (source.charAt(position) != '"') throw new IllegalArgumentException("expected string at " + position);
        position++;
        StringBuilder builder = new StringBuilder();
        while (true) {
            char currentChar = source.charAt(position++);
            if (currentChar == '"') return builder.toString();
            if (currentChar != '\\') { builder.append(currentChar); continue; }
            char escapeChar = source.charAt(position++);
            switch (escapeChar) {
                case '"': builder.append('"'); break;
                case '\\': builder.append('\\'); break;
                case '/': builder.append('/'); break;
                case 'b': builder.append('\b'); break;
                case 'f': builder.append('\f'); break;
                case 'n': builder.append('\n'); break;
                case 'r': builder.append('\r'); break;
                case 't': builder.append('\t'); break;
                case 'u':
                    builder.append((char) Integer.parseInt(source.substring(position, position + 4), 16));
                    position += 4;
                    break;
                default: throw new IllegalArgumentException("bad escape at " + position);
            }
        }
    }

    /** 解析数字：含小数点或指数时返回 Double，否则优先返回 Long。 */
    private Object number() {
        int start = position;
        if (position < source.length() && (source.charAt(position) == '-' || source.charAt(position) == '+')) position++;
        boolean hasFractionOrExponent = false;
        while (position < source.length()) {
            char currentChar = source.charAt(position);
            if (currentChar >= '0' && currentChar <= '9') { position++; continue; }
            if (currentChar == '.' || currentChar == 'e' || currentChar == 'E'
                    || currentChar == '-' || currentChar == '+') {
                hasFractionOrExponent = hasFractionOrExponent
                        || currentChar == '.' || currentChar == 'e' || currentChar == 'E';
                position++;
                continue;
            }
            break;
        }
        String token = source.substring(start, position);
        if (token.isEmpty()) throw new IllegalArgumentException("bad number at " + start);
        if (hasFractionOrExponent) return Double.valueOf(token);
        try { return Long.valueOf(token); } catch (NumberFormatException error) { return Double.valueOf(token); }
    }

    /* ---------------- writer ---------------- */

    /** 把已解析的对象（Map/List/String/Number/Boolean/null）重新序列化为 JSON 文本。 */
    public static String write(Object value) {
        StringBuilder builder = new StringBuilder();
        writeTo(builder, value);
        return builder.toString();
    }

    /** 递归序列化单个值到 builder（内部辅助方法）。 */
    @SuppressWarnings("unchecked")
    private static void writeTo(StringBuilder builder, Object value) {
        if (value == null) { builder.append("null"); return; }
        if (value instanceof Map) {
            builder.append('{');
            boolean first = true;
            for (Map.Entry<Object, Object> entry : ((Map<Object, Object>) value).entrySet()) {
                if (!first) builder.append(',');
                first = false;
                builder.append('"').append(esc(String.valueOf(entry.getKey()))).append("\":");
                writeTo(builder, entry.getValue());
            }
            builder.append('}');
            return;
        }
        if (value instanceof List) {
            builder.append('[');
            boolean first = true;
            for (Object item : (List<Object>) value) {
                if (!first) builder.append(',');
                first = false;
                writeTo(builder, item);
            }
            builder.append(']');
            return;
        }
        if (value instanceof Number || value instanceof Boolean) { builder.append(value); return; }
        builder.append('"').append(esc(String.valueOf(value))).append('"');
    }

    /**
     * 转义字符串，使其可安全嵌入 JSON 引号内。
     *
     * @param text 原始文本，null 视为空串
     * @return 转义后的文本（不含外层引号）
     */
    public static String esc(String text) {
        if (text == null) return "";
        StringBuilder builder = new StringBuilder(text.length() + 8);
        for (int index = 0; index < text.length(); index++) {
            char currentChar = text.charAt(index);
            switch (currentChar) {
                case '"': builder.append("\\\""); break;
                case '\\': builder.append("\\\\"); break;
                case '\n': builder.append("\\n"); break;
                case '\r': builder.append("\\r"); break;
                case '\t': builder.append("\\t"); break;
                default:
                    if (currentChar < 0x20) builder.append(String.format("\\u%04x", (int) currentChar));
                    else builder.append(currentChar);
            }
        }
        return builder.toString();
    }

    /** 字符串转 UTF-8 字节。 */
    public static byte[] utf8(String text) { return text.getBytes(StandardCharsets.UTF_8); }

    /** UTF-8 字节转字符串。 */
    public static String fromUtf8(byte[] bytes) { return new String(bytes, StandardCharsets.UTF_8); }
}
