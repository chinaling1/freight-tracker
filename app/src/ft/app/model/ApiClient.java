package ft.app.model;

import java.util.Map;

/**
 * 桌面端远端 API 客户端抽象（Model 层）。
 *
 * <p><b>职责</b>：把原先内嵌在 {@code DesktopApp} 中的 HTTP POST 调用封装成可注入的接口，
 * 让 Presenter 只依赖本接口而非具体的 Swing 窗口或 {@code HttpURLConnection} 细节。
 * 协议保持原样：POST 到内嵌 Tomcat 的 {@code /api/desktop}，表单参数为 {@code application/x-www-form-urlencoded; charset=UTF-8}，
 * 通过 {@code Set-Cookie} / {@code Cookie} 头维持 Session，CSRF 由服务端同源校验负责。</p>
 *
 * <p><b>调用链</b>：Presenter → {@link #call(String, Map)} → {@link ApiClientImpl} → 内嵌 Tomcat
 * {@code DesktopApiServlet} → Service/Store。桌面端不直接访问 Store。</p>
 *
 * <p><b>与谁交互</b>：由组合根 {@code DesktopApp} 创建并注入所有 Presenter；Presenter 通过本接口
 * 发送 op（如 {@code dashboard}、{@code customer_list}、{@code flow_summary}）并拿到已解析的 JSON Map。</p>
 */
public interface ApiClient {

    /**
     * 调用一个远端 op。实现内部会把 {@code op} 合并进参数（不修改传入的 Map）、
     * 维持 Session Cookie、解析响应 JSON 并在非 2xx 时抛出 {@link ApiException}。
     *
     * @param op     操作名，例如 {@code login}、{@code dashboard}、{@code flow_summary}
     * @param params 业务参数；可为 {@code null}（视为空参数）
     * @return 已解析的响应对象（保持服务端 JSON 的键）；响应体为空或不是对象时返回空 Map
     * @throws Exception         网络连接失败或读取响应失败（对应原「无法连接本地服务」提示）
     * @throws ApiException      服务端返回非 2xx 状态码，携带服务端 {@code err} 信息与状态码
     */
    Map<String, Object> call(String op, Map<String, String> params) throws Exception;

    /**
     * 显式设置 Session Cookie。登出时由 Presenter 传入 {@code null} 以清空会话；
     * 正常情况下 Cookie 由 {@link #call(String, Map)} 从 {@code Set-Cookie} 自动维护。
     *
     * @param cookie 形如 {@code JSESSIONID=xxxx} 的 Cookie 串；{@code null} 表示清空
     */
    void setSessionCookie(String cookie);
}
