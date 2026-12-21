package ft.app.presenter;

import ft.app.model.ApiClient;
import ft.app.ui.view.FlowReminderCountsView;
import ft.app.ui.view.FlowReminderView;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 提醒通知 Presenter（契约 2.2）。
 *
 * <p><b>职责</b>：集中提醒相关 op（{@code flow_reminders}/{@code flow_snooze}/
 * {@code flow_notification_read}/{@code flow_reminder_scan}，以及提醒卡片标记完成用到的
 * {@code flow_node_set}）的 op 名与参数组装与调用；对外暴露类型化方法 remindersData/reminders/
 * reminderScan/snooze/completeNode，op 字符串只保留在本层。提供同步 {@link #call(String, Map)} 供
 * {@link FlowPresenterBridge} 事件桥兼容转调，并提供异步 {@link #load(FlowReminderView)} 供标准 View 回调。</p>
 *
 * <p><b>调用链</b>：FlowPanels 提醒卡片/扫描/稍后事件 → {@link FlowPresenterBridge} → 本类类型化方法 →
 * {@link ApiClient} → {@code DesktopApiServlet}；首屏由 {@link #load(FlowReminderView)} 在后台线程取数后
 * 切回 EDT 回调 {@link FlowReminderView#setReminders(List)}，若 View 同时实现
 * {@link FlowReminderCountsView} 再回调 {@code setCounts(Map)} 渲染逾期角标。</p>
 *
 * <p><b>与谁交互</b>：由 DesktopApp 组合根注入依赖；View 由 {@code FlowPanels} 提醒模块适配实现。
 * 返回的 DTO 原样保留服务端键（reminders/counts/added/ok），与契约 2.4 一致。</p>
 */
public final class FlowReminderPresenter {

    private final ApiClient api;
    private final UiDispatcher ui;

    /** 本 Presenter 负责的 op 白名单（flow_node_set 与看板 Presenter 共享，事件桥优先路由到看板）。 */
    private static final String[] OPS = {
            "flow_reminders", "flow_snooze", "flow_notification_read", "flow_reminder_scan",
            "flow_node_set"
    };

    /**
     * 构造提醒 Presenter。
     *
     * @param api 远端 API 客户端
     * @param ui  UI 线程分发器
     */
    public FlowReminderPresenter(ApiClient api, UiDispatcher ui) {
        this.api = api;
        this.ui = ui;
    }

    /**
     * 事件桥同步入口（契约 2.5.3 兼容保留）：由 {@link FlowPresenterBridge} 按 op 转调，参数与响应原样透传。
     * 新代码请优先使用本类的类型化方法。
     *
     * @param op     op 名（须属于本 Presenter 白名单）
     * @param params 表单参数
     * @return 服务端 JSON Map（保持原始键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> call(String op, Map<String, String> params) throws Exception {
        if (!owns(op)) throw new IllegalArgumentException("flow reminder 不支持的 op: " + op);
        return api.call(op, params);
    }

    /** 判断 op 是否属于本 Presenter。 */
    boolean owns(String op) {
        if (op == null) return false;
        for (String name : OPS) if (name.equals(op)) return true;
        return false;
    }

    /* ---------------- 类型化方法：op 字符串只保留在 Presenter 层 ---------------- */

    /**
     * 提醒页完整数据（op={@code flow_reminders}）：reminders 列表 + counts 统计。
     * 提醒列表与「逾期 N」角标来自同一次响应，故保留完整 Map，避免拆成两次请求。
     *
     * @return 服务端响应 Map（含 reminders/counts/ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> remindersData() throws Exception {
        return api.call("flow_reminders", new LinkedHashMap<String, String>());
    }

    /**
     * 仅取待办提醒列表（op={@code flow_reminders}，由 {@link #remindersData()} 提取 reminders 键）。
     *
     * @return 提醒列表，每个元素为提醒 Map（含 node_id/node_name/urgency/due_at/snooze_count 等）
     * @throws Exception 服务端拒绝或网络失败
     */
    public List<Map<String, Object>> reminders() throws Exception {
        return FlowBoardPresenter.list(remindersData(), "reminders");
    }

    /**
     * 立即执行一次提醒扫描（op={@code flow_reminder_scan}）。
     *
     * @return 服务端响应 Map（含 added/counts/ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> reminderScan() throws Exception {
        return api.call("flow_reminder_scan", new LinkedHashMap<String, String>());
    }

    /**
     * 稍后提醒（op={@code flow_snooze}）：写 snooze_until 并累加 snooze_count。
     *
     * @param params 参数：node_id、minutes（30/60）
     * @return 服务端响应 Map（含 ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> snooze(Map<String, String> params) throws Exception {
        return api.call("flow_snooze", params);
    }

    /**
     * 提醒卡片「标记完成」路径（op={@code flow_node_set}，status 固定小写 {@code done}）。
     * 与 {@link FlowBoardPresenter#nodeSet(Map)} 共用同一 op，但本方法固定完成语义，View 不必再拼状态码。
     *
     * @param nodeId 实例节点 id
     * @return 服务端响应 Map（含 ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> completeNode(String nodeId) throws Exception {
        Map<String, String> p = new LinkedHashMap<String, String>();
        p.put("node_id", nodeId);
        // CK_in_status 只接受小写 done（不能用 DONE）
        p.put("status", "done");
        return api.call("flow_node_set", p);
    }

    /**
     * 异步加载提醒列表（标准 MVP View 回调路径）。
     *
     * @param view 提醒视图
     */
    public void load(final FlowReminderView view) {
        if (view == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final Map<String, Object> r = remindersData();
                    final List<Map<String, Object>> list = FlowBoardPresenter.list(r, "reminders");
                    final Map<String, Object> counts = asMap(r.get("counts"));
                    ui.post(new Runnable() {
                        @Override public void run() {
                            view.setReminders(list);
                            if (view instanceof FlowReminderCountsView) {
                                ((FlowReminderCountsView) view).setCounts(counts);
                            }
                        }
                    });
                } catch (final Exception ex) {
                    ui.post(new Runnable() {
                        @Override public void run() { view.showError(DashboardPresenter.message(ex)); }
                    });
                }
            }
        }, "ft-remind").start();
    }

    /** 把响应中的 counts 对象安全转换为 Map，非 Map 时返回 null。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object raw) {
        return raw instanceof Map ? (Map<String, Object>) raw : null;
    }

    /**
     * 定时后台扫描提醒（沿用原 DesktopApp 每 60 秒一次的静默扫描语义：失败不提示、下个周期重试）。
     */
    public void scanSilently() {
        try { api.call("flow_reminder_scan", new LinkedHashMap<String, String>()); }
        catch (Exception ignore) { /* 服务暂不可用时静默跳过 */ }
    }
}
