package ft.app.presenter;

import ft.app.model.ApiClient;
import ft.app.ui.view.FlowModeView;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 自定义流程模式 Presenter（契约 2.2）。
 *
 * <p><b>职责</b>：集中自定义模式相关 op（{@code flow_modes}/{@code flow_mode_create}/
 * {@code flow_mode_update}/{@code flow_mode_delete}/{@code flow_mode_nodes}/
 * {@code flow_mode_node_*}/{@code flow_task_from_mode}）的 op 名与参数组装与调用；对外暴露类型化方法
 * modes/modeNodes/modeCreate/modeUpdate/modeDelete/modeNodeAdd/modeNodeUpdate/modeNodeDelete/taskFromMode，
 * op 字符串只保留在本层。提供同步 {@link #call(String, Map)} 供 {@link FlowPresenterBridge} 事件桥兼容转调，
 * 并提供异步 {@link #load(FlowModeView)} 供标准 View 回调。</p>
 *
 * <p><b>调用链</b>：FlowModePanel 模式/节点事件 → {@link FlowPresenterBridge} → 本类类型化方法 →
 * {@link ApiClient} → {@code DesktopApiServlet}；首屏由 {@link #load(FlowModeView)} 在后台线程取数后
 * 切回 EDT 回调 {@link FlowModeView#setModes(List)}。</p>
 *
 * <p><b>与谁交互</b>：由 DesktopApp 组合根注入依赖；View 由 {@code FlowModePanel} 适配实现。
 * 返回的 DTO 原样保留服务端键（modes/nodes/id/ok），与契约 2.4 一致。</p>
 */
public final class FlowModePresenter {

    private final ApiClient api;
    private final UiDispatcher ui;

    /** 本 Presenter 负责的 op 白名单。 */
    private static final String[] OPS = {
            "flow_modes", "flow_mode_create", "flow_mode_update", "flow_mode_delete",
            "flow_mode_nodes", "flow_mode_node_add", "flow_mode_node_update",
            "flow_mode_node_delete", "flow_task_from_mode"
    };

    /**
     * 构造模式 Presenter。
     *
     * @param api 远端 API 客户端
     * @param ui  UI 线程分发器
     */
    public FlowModePresenter(ApiClient api, UiDispatcher ui) {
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
        if (!owns(op)) throw new IllegalArgumentException("flow mode 不支持的 op: " + op);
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
     * 自定义模式列表（op={@code flow_modes}）。
     *
     * @return 服务端 modes 键下的模式列表（每个元素含 id/name/code/node_count 等）
     * @throws Exception 服务端拒绝或网络失败
     */
    public List<Map<String, Object>> modes() throws Exception {
        return FlowBoardPresenter.list(api.call("flow_modes", new LinkedHashMap<String, String>()), "modes");
    }

    /**
     * 某模式下的节点列表（op={@code flow_mode_nodes}）。
     *
     * @param modeId 模式 id
     * @return 服务端 nodes 键下的节点列表（每项含 id/name/offset_from_start_hours 等）
     * @throws Exception 服务端拒绝或网络失败
     */
    public List<Map<String, Object>> modeNodes(String modeId) throws Exception {
        Map<String, String> p = new LinkedHashMap<String, String>();
        p.put("mode_id", modeId);
        return FlowBoardPresenter.list(api.call("flow_mode_nodes", p), "nodes");
    }

    /**
     * 新增自定义模式（op={@code flow_mode_create}）。
     *
     * @param params 参数：code、name、biz_type、scope、status、description
     * @return 服务端响应 Map（含 id/ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> modeCreate(Map<String, String> params) throws Exception {
        return api.call("flow_mode_create", params);
    }

    /**
     * 编辑自定义模式（op={@code flow_mode_update}）。
     *
     * @param params 参数：id、code、name、biz_type、scope、status、description
     * @return 服务端响应 Map（含 ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> modeUpdate(Map<String, String> params) throws Exception {
        return api.call("flow_mode_update", params);
    }

    /**
     * 软删除自定义模式及其节点（op={@code flow_mode_delete}）。
     *
     * @param params 参数：id
     * @return 服务端响应 Map（含 ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> modeDelete(Map<String, String> params) throws Exception {
        return api.call("flow_mode_delete", params);
    }

    /**
     * 给模式新增节点（op={@code flow_mode_node_add}）。
     *
     * @param params 参数：mode_id、node_key、name、offset_hours、duration_minutes、reminder
     * @return 服务端响应 Map（含 ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> modeNodeAdd(Map<String, String> params) throws Exception {
        return api.call("flow_mode_node_add", params);
    }

    /**
     * 编辑模式节点（op={@code flow_mode_node_update}）。
     *
     * @param params 参数：id、name、offset_hours（另可带 duration_minutes/reminder）
     * @return 服务端响应 Map（含 ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> modeNodeUpdate(Map<String, String> params) throws Exception {
        return api.call("flow_mode_node_update", params);
    }

    /**
     * 软删除模式节点（op={@code flow_mode_node_delete}）。
     *
     * @param params 参数：id
     * @return 服务端响应 Map（含 ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> modeNodeDelete(Map<String, String> params) throws Exception {
        return api.call("flow_mode_node_delete", params);
    }

    /**
     * 按自定义模式创建任务（op={@code flow_task_from_mode}，桌面 UI 暂未使用，保留供后续接入）。
     *
     * @param params 参数：mode_id、customer_id、customer_name、container、cutoff、start_date、remark
     * @return 服务端响应 Map（含 id/ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> taskFromMode(Map<String, String> params) throws Exception {
        return api.call("flow_task_from_mode", params);
    }

    /**
     * 异步加载指定模式的节点清单（标准 MVP View 回调路径）。
     *
     * @param view   模式视图
     * @param modeId 模式 id
     */
    public void loadNodes(final FlowModeView view, final String modeId) {
        if (view == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final List<Map<String, Object>> nodes = modeNodes(modeId);
                    ui.post(new Runnable() {
                        @Override public void run() {
                            view.setNodes(nodes);
                        }
                    });
                } catch (final Exception ex) {
                    ui.post(new Runnable() {
                        @Override public void run() { view.showError(DashboardPresenter.message(ex)); }
                    });
                }
            }
        }, "ft-mode-nodes").start();
    }

    /**
     * 异步加载模式列表（标准 MVP View 回调路径）。
     *
     * @param view 模式视图
     */
    public void load(final FlowModeView view) {
        if (view == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final List<Map<String, Object>> modes = modes();
                    ui.post(new Runnable() {
                        @Override public void run() {
                            view.setModes(modes);
                        }
                    });
                } catch (final Exception ex) {
                    ui.post(new Runnable() {
                        @Override public void run() { view.showError(DashboardPresenter.message(ex)); }
                    });
                }
            }
        }, "ft-mode").start();
    }
}
