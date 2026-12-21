package ft.app.presenter;

import ft.app.model.ApiClient;
import ft.app.model.ApiException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 应用级 Presenter（登录/登出、导航、主题状态、整体刷新）。
 *
 * <p><b>职责</b>：接管原 {@code DesktopApp.performLogin} 的登录编排——后台线程调用 {@code login} 与
 * {@code whoami}、维护会话、成功/失败回调；同时保存导航索引与主题键等逻辑状态，并提供整体刷新入口。
 * 本类不 import javax.swing，不直接访问 Store，屏幕渲染由 DesktopApp 通过回调完成。</p>
 *
 * <p><b>调用链</b>：桌面登录框 → {@link #login(String, String, LoginCallback)} → {@link ApiClient}
 * → 内嵌 {@code DesktopApiServlet}；结果经 {@link UiDispatcher} 切回 EDT 回调 {@link LoginCallback}。</p>
 *
 * <p><b>与谁交互</b>：构造时由 DesktopApp 注入 {@link ApiClient} 与 {@link UiDispatcher}；
 * 登录成功后 {@code whoami} 结果作为「当前用户」保存，供顶栏与流程面板取显示名。</p>
 */
public final class AppPresenter {

    /**
     * 登录结果回调（View 实现，全部在 UI 线程执行）。
     */
    public interface LoginCallback {
        /** 登录成功。@param me whoami 返回的当前用户 Map */
        void onSuccess(Map<String, Object> me);
        /** 服务端拒绝登录（非 2xx，如口令错误）。@param err 服务端 err 文案 */
        void onLoginFailure(String err);
        /** 网络或读取失败。@param msg 原始异常信息 */
        void onConnectionError(String msg);
    }

    private final ApiClient api;
    private final UiDispatcher ui;

    /** 当前用户（whoami 结果）；未登录为 null。 */
    private volatile Map<String, Object> me;

    /** 逻辑导航索引（对应侧栏 NAV_KEYS），由 DesktopApp 在 navigateTo 时同步。 */
    private int navIndex;

    /** 逻辑主题键（light/dark），由 DesktopApp 在 applyTheme 时同步。 */
    private String themeKey = "light";

    /** 整体刷新动作，由 DesktopApp 组合根注册（登录进入主界面后触发）。 */
    private Runnable refreshAction = new Runnable() {
        @Override public void run() { /* 默认空实现，由组合根覆盖 */ }
    };

    /**
     * 构造应用 Presenter。
     *
     * @param api 远端 API 客户端
     * @param ui  UI 线程分发器（SwingUtilities::invokeLater）
     */
    public AppPresenter(ApiClient api, UiDispatcher ui) {
        this.api = api;
        this.ui = ui;
    }

    /**
     * 登录：后台线程调用 login → whoami，成功后保存当前用户并回调 onSuccess。
     *
     * <p>错误语义与原实现一致：服务端非 2xx（ApiException）走「登录失败」提示，
     * 网络异常走「无法连接本地服务」提示；所有回调经 {@link UiDispatcher} 切回 EDT。</p>
     *
     * @param user 用户名
     * @param pass 口令
     * @param cb   登录结果回调
     */
    public void login(final String user, final String pass, final LoginCallback cb) {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Map<String, String> p = new LinkedHashMap<String, String>();
                    p.put("username", user);
                    p.put("password", pass);
                    Map<String, Object> loginResult = api.call("login", p);
                    if (loginResult == null) throw new ApiException(500, "登录失败");
                    final Map<String, Object> who = api.call("whoami", new LinkedHashMap<String, String>());
                    me = who;
                    ui.post(new Runnable() {
                        @Override public void run() { cb.onSuccess(who); }
                    });
                } catch (final ApiException ex) {
                    final String err = ex.getMessage() == null ? "登录失败" : ex.getMessage();
                    ui.post(new Runnable() {
                        @Override public void run() { cb.onLoginFailure(err); }
                    });
                } catch (final Exception ex) {
                    final String msg = ex.getMessage() == null ? "" : ex.getMessage();
                    ui.post(new Runnable() {
                        @Override public void run() { cb.onConnectionError(msg); }
                    });
                }
            }
        }, "ft-login").start();
    }

    /**
     * 登出：忽略服务端错误地调用 logout，并清空客户端会话与当前用户。
     */
    public void logout() {
        try { api.call("logout", new LinkedHashMap<String, String>()); }
        catch (Exception ignore) { /* 与桌面端原逻辑一致：退出时静默忽略网络错误 */ }
        api.setSessionCookie(null);
        me = null;
    }

    /** @return 当前用户 Map；未登录为 null */
    public Map<String, Object> currentUser() {
        return me;
    }

    /** @return 当前用户显示名（优先 display_name，回退 username），未登录为空串 */
    public String currentUserName() {
        if (me == null) return "";
        Object n = me.get("display_name");
        if (n == null) n = me.get("username");
        return n == null ? "" : String.valueOf(n);
    }

    /** @return 是否已登录 */
    public boolean isLoggedIn() {
        return me != null;
    }

    /** 同步逻辑导航索引。@param idx 侧栏索引 */
    public void setNavIndex(int idx) { this.navIndex = idx; }
    /** @return 逻辑导航索引 */
    public int navIndex() { return navIndex; }

    /** 同步逻辑主题键。@param key light/dark */
    public void setThemeKey(String key) { this.themeKey = key; }
    /** @return 逻辑主题键 */
    public String themeKey() { return themeKey; }

    /** 注册整体刷新动作（由 DesktopApp 组合根注入）。@param action 刷新动作 */
    public void setRefreshAction(Runnable action) {
        if (action != null) this.refreshAction = action;
    }

    /** 触发整体刷新（概览 + 客户 + 联系人）。 */
    public void refreshAll() {
        refreshAction.run();
    }
}
