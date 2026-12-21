package ft.app.model;

import ft.util.Json;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@link ApiClient} 的默认实现（Model 层）。
 *
 * <p><b>职责</b>：原样搬迁 {@code DesktopApp} 内嵌的 {@code post()}/{@code param()}/{@code ApiResult}/{@code check()}
 * HTTP 逻辑——BASE 地址、表单编码、CSRF 同源校验（由服务端负责）、Session Cookie 维护、错误语义全部保持不变。
 * 本类不 import javax.swing，不访问 Store，可在后台线程安全地被 Presenter 调用。</p>
 *
 * <p><b>调用链</b>：Presenter → {@link #call(String, Map)} → 内嵌 Tomcat {@code /api/desktop} → {@code DesktopApiServlet}。
 * 响应体经 {@link Json#obj(String)} 解析为 Map 后原样返回，键与服务端 JSON 一致（契约 2.4）。</p>
 *
 * <p><b>与谁交互</b>：由 {@code DesktopApp} 组合根创建，注入全部 Presenter；登录成功后由 {@code AppPresenter}
 * 通过 {@link #setSessionCookie(String)} 显式清空会话。Cookie 平时由响应头 {@code Set-Cookie} 自动维护。</p>
 *
 * <p><b>踩坑说明</b>：迁移时务必保留「{@code Set-Cookie} 只取第一个分号前的键值对」这一行为；
 * 服务端同时可能下发多个属性（Path/HttpOnly），整段回传会破坏会话。另外非 2xx 时错误信息取自
 * JSON 的 {@code err}，缺失才回退响应体，不能改为打印堆栈。</p>
 */
public final class ApiClientImpl implements ApiClient {

    /** 内嵌 Tomcat 监听地址，与原 DesktopApp.BASE 完全一致。 */
    private static final String BASE = "http://127.0.0.1:8765";

    /** 当前会话 Cookie；由 Set-Cookie 自动写入，登出时由 Presenter 显式置空。 */
    private volatile String sessionCookie;

    /**
     * 调用一个远端 op：合并 op、POST、维持 Cookie、解析 JSON、校验状态码。
     *
     * @param op     操作名
     * @param params 业务参数，可为 null
     * @return 解析后的响应 Map（保持服务端键）；空响应体或非对象时返回空 Map
     * @throws Exception    网络连接/读取失败（原「无法连接本地服务」语义）
     * @throws ApiException 服务端返回非 2xx，携带 err 信息与状态码
     */
    @Override
    public Map<String, Object> call(String op, Map<String, String> params) throws Exception {
        ApiResult r = post("/api/desktop", withOp(op, params));
        check(r);
        return r.json == null ? new LinkedHashMap<String, Object>() : r.json;
    }

    /** {@inheritDoc} */
    @Override
    public void setSessionCookie(String cookie) {
        this.sessionCookie = cookie;
    }

    /** 给参数集加上 op，且不修改传入的 Map（op 置于末尾并覆盖同名入参）。 */
    private static Map<String, String> withOp(String op, Map<String, String> params) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        if (params != null) m.putAll(params);
        m.put("op", op);
        return m;
    }

    /** 构造单键参数 Map（保留原 DesktopApp.param 工具语义，供 Presenter 复用）。 */
    static Map<String, String> param(String k, String v) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put(k, v);
        return m;
    }

    /**
     * 执行一次 HTTP POST，返回原始结果（含状态码/响应体/Cookie/解析后的 JSON）。
     * 协议与原 DesktopApp.post 逐字一致，未改写任何报文。
     */
    private ApiResult post(String path, Map<String, String> params) throws Exception {
        StringBuilder data = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (data.length() > 0) data.append('&');
            data.append(URLEncoder.encode(e.getKey(), "UTF-8")).append('=')
                .append(URLEncoder.encode(e.getValue() == null ? "" : e.getValue(), "UTF-8"));
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(BASE + path).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(60000);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
        if (sessionCookie != null) conn.setRequestProperty("Cookie", sessionCookie);
        OutputStream os = conn.getOutputStream();
        os.write(data.toString().getBytes(StandardCharsets.UTF_8));
        os.close();

        String setCookie = conn.getHeaderField("Set-Cookie");
        if (setCookie != null) {
            // 只取第一个分号前的键值对：Set-Cookie 可能附带 Path/HttpOnly 等属性，整段回传会破坏会话。
            int semi = setCookie.indexOf(';');
            sessionCookie = semi > 0 ? setCookie.substring(0, semi) : setCookie;
        }

        ApiResult r = new ApiResult();
        r.status = conn.getResponseCode();
        InputStream in = r.status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        if (in != null) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
        }
        conn.disconnect();
        r.body = new String(bos.toByteArray(), StandardCharsets.UTF_8);
        try { r.json = Json.obj(r.body); } catch (Exception ignore) { }
        return r;
    }

    /** 校验响应：非 2xx 抛出 ApiException，错误信息取 err 字段，缺失回退响应体（不打印堆栈）。 */
    private static void check(ApiResult r) throws Exception {
        if (r.status < 200 || r.status >= 300) {
            String err = r.json != null ? Json.str(r.json, "err", r.body) : r.body;
            throw new ApiException(r.status, err);
        }
    }

    /** HTTP 调用原始结果，字段语义与原 DesktopApp.ApiResult 一致。 */
    private static final class ApiResult {
        int status;
        String body;
        String cookie;
        Map<String, Object> json;
    }
}
