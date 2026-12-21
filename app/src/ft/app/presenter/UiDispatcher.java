package ft.app.presenter;

/**
 * EDT 回调分发器（Presenter 层辅助接口）。
 *
 * <p><b>职责</b>：把「切回 UI 线程执行」这一动作抽象成函数式接口，使 Presenter 在后台线程完成
 * ApiClient 调用后，能把渲染回调投递回事件派发线程，而<b>无需 import javax.swing</b>
 * （契约 2.1 禁止 Presenter 依赖 Swing）。</p>
 *
 * <p><b>调用链</b>：组合根 {@code DesktopApp} 以 {@code SwingUtilities::invokeLater} 作为实现注入；
 * Presenter 调用 {@link #post(Runnable)} 投递 View 回调。</p>
 *
 * <p><b>与谁交互</b>：仅由 Presenter 调用、由 DesktopApp 提供实现。</p>
 */
@FunctionalInterface
public interface UiDispatcher {
    /**
     * 把一个任务投递到 UI 线程执行。
     *
     * @param task 待在 UI 线程执行的渲染任务
     */
    void post(Runnable task);
}
