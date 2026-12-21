package ft.app.presenter;

import ft.app.ui.FlowPanels;
import ft.app.ui.view.FlowBoardView;
import ft.app.ui.view.FlowModeView;
import ft.app.ui.view.FlowReminderView;
import ft.app.ui.view.FlowTemplateView;

import java.awt.Color;
import java.util.List;
import java.util.Map;

/**
 * 流程事件桥（契约 2.5.3）：实现 {@link FlowPanels.Api} 作为 View→Presenter 的窄端口。
 *
 * <p><b>职责</b>：View（FlowPanels / FlowModePanel）只调用本桥的类型化用例方法（summary/tasks/
 * taskNodes/nodeSet/templates/reminders/reminderScan/modes/modeNodes 等），由本桥按用例归属转发给四个
 * 流程 Presenter（看板/模板/提醒/模式）；op 名与参数键的组装只存在于 Presenter 层，View 源码中不再出现
 * op 字符串。异步 {@code load*} 方法直接转调对应 Presenter 的异步加载方法，由其在后台线程取数并经
 * {@code UiDispatcher} 切回 EDT 回调 View 接口。主题色与当前用户属于 View 关注点，通过
 * {@link ThemeProvider} 委托给 DesktopApp，Presenter 不感知具体配色。</p>
 *
 * <p><b>调用链</b>：FlowPanels.Api 类型化方法 → {@link #summary(String)} 等转发 → 对应 Presenter 类型化方法 →
 * {@code ApiClient} → {@code DesktopApiServlet}；首屏/刷新走 {@code loadBoard/loadTemplates/loadReminders/
 * loadModes} → Presenter.load* → EDT 回调 FlowBoardView/FlowTemplateView/FlowReminderCountsView/FlowModeView。</p>
 *
 * <p><b>与谁交互</b>：由 DesktopApp 组合根注入四个流程 Presenter 与一个 ThemeProvider；
 * 本桥作为唯一 {@code FlowPanels.Api} 实例传给 {@code FlowPanels}（并间接传给 {@code FlowModePanel}）。</p>
 */
public final class FlowPresenterBridge implements FlowPanels.Api {

    /**
     * 主题与当前用户提供器（View 关注点），由 DesktopApp 实现，使主题切换后取色始终为最新值。
     */
    public interface ThemeProvider {
        /** @return 当前用户显示名 */
        String currentUser();
        /** @return 卡片面颜色 */
        Color panel();
        /** @return 次级面颜色 */
        Color alternate();
        /** @return 正文颜色 */
        Color text();
        /** @return 描边颜色 */
        Color border();
        /** @return 主操作色 */
        Color primary();
        /** @return 危险色 */
        Color danger();
        /** @return 成功色 */
        Color success();
        /** @return 警告色 */
        Color warning();
    }

    private final FlowBoardPresenter board;
    private final FlowTemplatePresenter template;
    private final FlowReminderPresenter reminder;
    private final FlowModePresenter mode;
    private final ThemeProvider theme;

    /**
     * 构造流程事件桥。
     *
     * @param board    看板 Presenter
     * @param template 模板 Presenter
     * @param reminder 提醒 Presenter
     * @param mode     模式 Presenter
     * @param theme    主题/当前用户提供器
     */
    public FlowPresenterBridge(FlowBoardPresenter board, FlowTemplatePresenter template,
                               FlowReminderPresenter reminder, FlowModePresenter mode,
                               ThemeProvider theme) {
        this.board = board;
        this.template = template;
        this.reminder = reminder;
        this.mode = mode;
        this.theme = theme;
    }

    /**
     * 按 op 把调用路由到对应 Presenter（契约 2.5.3「call() 实现要转调 Presenter」）。
     * 仅作为协议级兼容入口保留；View 层已改为调用本类的类型化方法，不再传入 op 字符串。
     *
     * @param op     op 名
     * @param params 表单参数
     * @return 服务端 JSON Map（保持原始键）
     * @throws Exception 服务端拒绝、网络失败或 op 未知
     */
    @Override
    public Map<String, Object> call(String op, Map<String, String> params) throws Exception {
        if (board.owns(op)) return board.call(op, params);
        if (template.owns(op)) return template.call(op, params);
        if (reminder.owns(op)) return reminder.call(op, params);
        if (mode.owns(op)) return mode.call(op, params);
        throw new IllegalArgumentException("未知的 op: " + op);
    }

    /* ---------------- 看板（FlowBoardPresenter） ---------------- */

    /** {@inheritDoc} */
    @Override public Map<String, Object> summary(String biz) throws Exception { return board.summary(biz); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> nodeSet(Map<String, String> params) throws Exception { return board.nodeSet(params); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> nodePlan(Map<String, String> params) throws Exception { return board.nodePlan(params); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> taskUpdate(Map<String, String> params) throws Exception { return board.taskUpdate(params); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> taskCreate(Map<String, String> params) throws Exception { return board.taskCreate(params); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> customers() throws Exception { return board.customers(); }

    /** {@inheritDoc} */
    @Override public List<Map<String, Object>> tasks(String biz, String status) throws Exception {
        return board.tasks(biz, status);
    }

    /** {@inheritDoc} */
    @Override public List<Map<String, Object>> taskNodes(String taskId) throws Exception {
        return board.taskNodes(taskId);
    }

    /** {@inheritDoc} */
    @Override public void loadBoard(FlowBoardView view, String biz) { board.load(view, biz); }

    /** {@inheritDoc} */
    @Override public void loadBoardNodes(FlowBoardView view, String taskId) { board.loadNodes(view, taskId); }

    /* ---------------- 模板与审计（FlowTemplatePresenter） ---------------- */

    /** {@inheritDoc} */
    @Override public Map<String, Object> templates() throws Exception { return template.templates(); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> templates(String biz) throws Exception { return template.templates(biz); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> tplNodeAdd(Map<String, String> params) throws Exception { return template.tplNodeAdd(params); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> tplNodeUpdate(Map<String, String> params) throws Exception { return template.tplNodeUpdate(params); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> tplNodeMove(Map<String, String> params) throws Exception { return template.tplNodeMove(params); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> tplNodeDelete(Map<String, String> params) throws Exception { return template.tplNodeDelete(params); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> tplNodeRestore(Map<String, String> params) throws Exception { return template.tplNodeRestore(params); }

    /** {@inheritDoc} */
    @Override public List<Map<String, Object>> transitions(String instanceId) throws Exception {
        return template.transitions(instanceId);
    }

    /** {@inheritDoc} */
    @Override public void loadTemplates(FlowTemplateView view) { template.load(view); }

    /* ---------------- 提醒（FlowReminderPresenter） ---------------- */

    /** {@inheritDoc} */
    @Override public Map<String, Object> remindersData() throws Exception { return reminder.remindersData(); }
    /** {@inheritDoc} */
    @Override public List<Map<String, Object>> reminders() throws Exception { return reminder.reminders(); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> reminderScan() throws Exception { return reminder.reminderScan(); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> snooze(Map<String, String> params) throws Exception { return reminder.snooze(params); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> completeNode(String nodeId) throws Exception { return reminder.completeNode(nodeId); }

    /** {@inheritDoc} */
    @Override public void loadReminders(FlowReminderView view) { reminder.load(view); }

    /* ---------------- 自定义模式（FlowModePresenter） ---------------- */

    /** {@inheritDoc} */
    @Override public List<Map<String, Object>> modes() throws Exception { return mode.modes(); }
    /** {@inheritDoc} */
    @Override public List<Map<String, Object>> modeNodes(String modeId) throws Exception { return mode.modeNodes(modeId); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> modeCreate(Map<String, String> params) throws Exception { return mode.modeCreate(params); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> modeUpdate(Map<String, String> params) throws Exception { return mode.modeUpdate(params); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> modeDelete(Map<String, String> params) throws Exception { return mode.modeDelete(params); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> modeNodeAdd(Map<String, String> params) throws Exception { return mode.modeNodeAdd(params); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> modeNodeUpdate(Map<String, String> params) throws Exception { return mode.modeNodeUpdate(params); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> modeNodeDelete(Map<String, String> params) throws Exception { return mode.modeNodeDelete(params); }
    /** {@inheritDoc} */
    @Override public Map<String, Object> taskFromMode(Map<String, String> params) throws Exception { return mode.taskFromMode(params); }

    /** {@inheritDoc} */
    @Override public void loadModes(FlowModeView view) { mode.load(view); }

    /** {@inheritDoc} */
    @Override public void loadModeNodes(FlowModeView view, String modeId) { mode.loadNodes(view, modeId); }

    /* ---------------- 主题/当前用户（View 关注点） ---------------- */

    /** {@inheritDoc} */
    @Override public String currentUser() { return theme.currentUser(); }
    /** {@inheritDoc} */
    @Override public Color panel() { return theme.panel(); }
    /** {@inheritDoc} */
    @Override public Color alternate() { return theme.alternate(); }
    /** {@inheritDoc} */
    @Override public Color text() { return theme.text(); }
    /** {@inheritDoc} */
    @Override public Color border() { return theme.border(); }
    /** {@inheritDoc} */
    @Override public Color primary() { return theme.primary(); }
    /** {@inheritDoc} */
    @Override public Color danger() { return theme.danger(); }
    /** {@inheritDoc} */
    @Override public Color success() { return theme.success(); }
    /** {@inheritDoc} */
    @Override public Color warning() { return theme.warning(); }
}
