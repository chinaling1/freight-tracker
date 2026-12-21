package ft.app.presenter;

import ft.app.model.ApiClient;
import ft.app.ui.view.DashboardView;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 系统概览 Presenter（契约 2.2）。
 *
 * <p><b>职责</b>：接管原 {@code DesktopApp.refreshDashboard} 的数据链路——后台线程调用
 * {@code dashboard} op，把服务端 DTO 原样交给 View 渲染；不解析 JSON 文本、不访问 Store、
 * 不 import javax.swing。</p>
 *
 * <p><b>调用链</b>：桌面「刷新概览」按钮 → {@link #refresh(DashboardView)} → {@link ApiClient}
 * → {@code DesktopApiServlet.dashboard} → 切回 EDT → {@link DashboardView#render(Map)}。</p>
 *
 * <p><b>与谁交互</b>：由 DesktopApp 组合根注入 {@link ApiClient}/{@link UiDispatcher}；
 * View 由 DesktopApp 的概览页适配实现。DTO 键与服务端一致：version/customers/contacts/users/online/schema。</p>
 */
public final class DashboardPresenter {

    private final ApiClient api;
    private final UiDispatcher ui;

    /**
     * 构造概览 Presenter。
     *
     * @param api 远端 API 客户端
     * @param ui  UI 线程分发器
     */
    public DashboardPresenter(ApiClient api, UiDispatcher ui) {
        this.api = api;
        this.ui = ui;
    }

    /**
     * 后台刷新概览并回调 View 渲染（保留原「后台线程 + invokeLater」模式）。
     *
     * @param view 概览视图；为 null 时静默跳过
     */
    public void refresh(final DashboardView view) {
        if (view == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final Map<String, Object> m = api.call("dashboard", new LinkedHashMap<String, String>());
                    ui.post(new Runnable() {
                        @Override public void run() { view.render(m); }
                    });
                } catch (final Exception ex) {
                    ui.post(new Runnable() {
                        @Override public void run() { view.showError(message(ex)); }
                    });
                }
            }
        }, "ft-dash").start();
    }

    /** 统一错误信息文案（避免 null 出现在对话框）。 */
    static String message(Exception ex) {
        String m = ex == null ? null : ex.getMessage();
        return m == null || m.isEmpty() ? "操作失败" : m;
    }
}
