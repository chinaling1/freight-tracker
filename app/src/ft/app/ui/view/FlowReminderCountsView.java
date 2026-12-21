package ft.app.ui.view;

import java.util.Map;

/**
 * 提醒视图的扩展回调（View 层，FlowReminderView 的可选超集）。
 *
 * <p><b>职责</b>：{@code flow_reminders} 的同一次响应里除 {@code reminders} 列表外还带
 * {@code counts}（notification_logs 的逾期/未读统计），提醒页的「逾期 N」角标正是用 counts
 * 渲染；{@link FlowReminderView#setReminders(java.util.List)} 只能传列表，因此本接口追加
 * {@link #setCounts(Map)}，让一次请求同时驱动列表与角标，不额外增加 HTTP 往返。</p>
 *
 * <p><b>调用链</b>：{@code FlowReminderPresenter.load} 后台取数 → 切回 EDT → 先回调
 * {@code setReminders}，若 View 实现了本接口再回调 {@code setCounts}。</p>
 *
 * <p><b>与谁交互</b>：由 {@code FlowPanels} 提醒模块实现；只关心列表的实现类仅需
 * {@link FlowReminderView}，Presenter 用 {@code instanceof} 判断后才会调用本接口。</p>
 */
public interface FlowReminderCountsView extends FlowReminderView {
    /**
     * 渲染通知统计（逾期角标）。
     *
     * @param counts 服务端 {@code counts} 对象（含 overdue/today/unread 等键）；缺失时为 {@code null}
     */
    void setCounts(Map<String, Object> counts);
}
