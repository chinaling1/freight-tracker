package ft.app.ui.view;

import java.util.Map;

/**
 * 系统概览视图接口（View 层，契约 2.3）。
 *
 * <p><b>职责</b>：只声明「渲染概览」与「显示错误」两个回调，由 Swing 面板实现；不解析 JSON、不访问 Store。</p>
 *
 * <p><b>调用链</b>：{@code DashboardPresenter} 后台调用 ApiClient 得到 DTO → 切回 EDT → {@link #render(Map)}。</p>
 *
 * <p><b>与谁交互</b>：由 {@code DesktopApp} 概览页实现，DTO 键与 {@code dashboard} op 的响应一致
 * （version/customers/contacts/users/online/schema）。</p>
 */
public interface DashboardView {
    /**
     * 渲染概览数据。
     *
     * @param model 已装配好的 DTO，键与服务端 JSON 一致
     */
    void render(Map<String, Object> model);

    /**
     * 显示错误提示（中文文案保持原样）。
     *
     * @param message 错误信息
     */
    void showError(String message);
}
