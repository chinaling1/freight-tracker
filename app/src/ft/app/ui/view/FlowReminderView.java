package ft.app.ui.view;

import java.util.List;
import java.util.Map;

/**
 * 提醒通知视图接口（View 层，契约 2.3）。
 *
 * <p><b>职责</b>：声明提醒列表渲染与错误回调。提醒数据由 {@code FlowReminderPresenter} 装配
 * （含 node_id/urgency/due_at/snooze_count 等键），View 只渲染。</p>
 *
 * <p><b>调用链</b>：{@code FlowReminderPresenter} 调 ApiClient → 切回 EDT → {@link #setReminders(List)}。</p>
 *
 * <p><b>与谁交互</b>：由 {@code FlowPanels} 提醒模块实现，DTO 键与 {@code flow_reminders} 响应一致。</p>
 */
public interface FlowReminderView {
    /** @param reminders 提醒列表，每个元素为提醒 Map */
    void setReminders(List<Map<String, Object>> reminders);

    /** @param message 错误信息 */
    void showError(String message);
}
