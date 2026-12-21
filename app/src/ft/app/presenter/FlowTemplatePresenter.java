package ft.app.presenter;

import ft.app.model.ApiClient;
import ft.app.ui.view.FlowTemplateView;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 流程模板 Presenter（契约 2.2）。
 *
 * <p><b>职责</b>：集中模板与流转审计相关 op（{@code flow_templates}、{@code flow_tpl_node_*}、
 * {@code flow_transitions}）的 op 名与参数组装与调用；对外暴露类型化方法 templates/tplNodeAdd/
 * tplNodeUpdate/tplNodeMove/tplNodeDelete/tplNodeRestore/transitions，op 字符串只保留在本层。
 * 提供同步 {@link #call(String, Map)} 供 {@link FlowPresenterBridge} 事件桥兼容转调，并提供异步
 * {@link #load(FlowTemplateView)} 供标准 View 回调。</p>
 *
 * <p><b>调用链</b>：FlowPanels 模板卡片/节点/审计事件 → {@link FlowPresenterBridge} → 本类类型化方法 →
 * {@link ApiClient} → {@code DesktopApiServlet}；首屏由 {@link #load(FlowTemplateView)} 在后台线程取数后
 * 切回 EDT 回调 {@link FlowTemplateView#setTemplates(Map)}。</p>
 *
 * <p><b>与谁交互</b>：由 DesktopApp 组合根注入依赖；View 由 {@code FlowPanels} 模板模块适配实现。
 * 返回的 DTO 原样保留服务端键（templates/transitions/ok），与契约 2.4 一致。</p>
 */
public final class FlowTemplatePresenter {

    private final ApiClient api;
    private final UiDispatcher ui;

    /** 本 Presenter 负责的 op 白名单。 */
    private static final String[] OPS = {
            "flow_templates", "flow_tpl_node_add", "flow_tpl_node_update",
            "flow_tpl_node_move", "flow_tpl_node_delete", "flow_tpl_node_restore",
            "flow_transitions"
    };

    /**
     * 构造模板 Presenter。
     *
     * @param api 远端 API 客户端
     * @param ui  UI 线程分发器
     */
    public FlowTemplatePresenter(ApiClient api, UiDispatcher ui) {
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
        if (!owns(op)) throw new IllegalArgumentException("flow template 不支持的 op: " + op);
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
     * 四种业务类型的全部标准模板与节点（op={@code flow_templates}，不带业务过滤）。
     *
     * @return 服务端响应 Map（templates 键下为四种模板，各含 biz_type/template_index/nodes）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> templates() throws Exception {
        return api.call("flow_templates", new LinkedHashMap<String, String>());
    }

    /**
     * 按业务类型筛选标准模板与节点（op={@code flow_templates}）。
     *
     * @param biz 业务类型（普通柜/危险品柜/国内海运/国外海运）
     * @return 服务端响应 Map（templates 键下为模板列表）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> templates(String biz) throws Exception {
        Map<String, String> p = new LinkedHashMap<String, String>();
        p.put("biz", biz);
        return api.call("flow_templates", p);
    }

    /**
     * 新增模板节点（op={@code flow_tpl_node_add}）。
     *
     * @param params 参数：biz、name、offset_hours、reminder
     * @return 服务端响应 Map（含 ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> tplNodeAdd(Map<String, String> params) throws Exception {
        return api.call("flow_tpl_node_add", params);
    }

    /**
     * 编辑模板节点（op={@code flow_tpl_node_update}）。
     *
     * @param params 参数：node_id、name、offset_hours、reminder
     * @return 服务端响应 Map（含 ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> tplNodeUpdate(Map<String, String> params) throws Exception {
        return api.call("flow_tpl_node_update", params);
    }

    /**
     * 上移/下移模板节点（op={@code flow_tpl_node_move}）。
     *
     * @param params 参数：node_id、direction（up/down）
     * @return 服务端响应 Map（含 ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> tplNodeMove(Map<String, String> params) throws Exception {
        return api.call("flow_tpl_node_move", params);
    }

    /**
     * 软删除模板节点（op={@code flow_tpl_node_delete}）。
     *
     * @param params 参数：node_id
     * @return 服务端响应 Map（含 ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> tplNodeDelete(Map<String, String> params) throws Exception {
        return api.call("flow_tpl_node_delete", params);
    }

    /**
     * 恢复某业务类型的内置标准模板节点（op={@code flow_tpl_node_restore}）。
     *
     * @param params 参数：biz
     * @return 服务端响应 Map（含 ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> tplNodeRestore(Map<String, String> params) throws Exception {
        return api.call("flow_tpl_node_restore", params);
    }

    /**
     * 某流程实例的全量流转审计（op={@code flow_transitions}）。
     *
     * @param instanceId 流程实例 id
     * @return 服务端 transitions 键下的流转记录列表（每项一个 Map）
     * @throws Exception 服务端拒绝或网络失败
     */
    public List<Map<String, Object>> transitions(String instanceId) throws Exception {
        Map<String, String> p = new LinkedHashMap<String, String>();
        p.put("instance_id", instanceId);
        return FlowBoardPresenter.list(api.call("flow_transitions", p), "transitions");
    }

    /**
     * 异步加载四种业务类型的标准模板（标准 MVP View 回调路径）。
     *
     * @param view 模板视图
     */
    public void load(final FlowTemplateView view) {
        if (view == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final Map<String, Object> r = templates();
                    ui.post(new Runnable() {
                        @Override public void run() { view.setTemplates(r); }
                    });
                } catch (final Exception ex) {
                    ui.post(new Runnable() {
                        @Override public void run() { view.showError(DashboardPresenter.message(ex)); }
                    });
                }
            }
        }, "ft-tpl").start();
    }
}
