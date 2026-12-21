package ft.app.presenter;

import ft.app.model.ApiClient;
import ft.app.ui.view.FlowBoardView;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 流程看板 Presenter（契约 2.2）。
 *
 * <p><b>职责</b>：集中看板相关 op（{@code flow_summary}/{@code flow_tasks}/{@code flow_task_create}/
 * {@code flow_task_update}/{@code flow_task_nodes}/{@code flow_node_set}/{@code flow_node_plan}/
 * {@code flow_customers}）的 op 名与参数组装与调用；对外只暴露类型化方法（summary/tasks/taskNodes/
 * nodeSet/nodePlan/taskUpdate/taskCreate/customers），op 字符串只保留在本层。既提供同步类型化方法供
 * {@link FlowPresenterBridge} 事件桥转调，也提供异步 {@link #load(FlowBoardView, String)} 供标准 View 回调。</p>
 *
 * <p><b>调用链</b>：FlowPanels 看板/任务/节点事件 → {@link FlowPresenterBridge} → 本类类型化方法 →
 * {@link ApiClient} → {@code DesktopApiServlet}；首屏由 {@link #load(FlowBoardView, String)} 在后台线程
 * 取数后切回 EDT，回调 {@link FlowBoardView} 的 setSummary/setTasks。</p>
 *
 * <p><b>与谁交互</b>：由 DesktopApp 组合根注入依赖；View 由 {@code FlowPanels} 适配实现。
 * 返回的 DTO 原样保留服务端键（counts/tasks/nodes/customers/ok），与契约 2.4 一致。</p>
 */
public final class FlowBoardPresenter {

    private final ApiClient api;
    private final UiDispatcher ui;

    /** 本 Presenter 负责的 op 白名单，避免事件桥误路由。 */
    private static final String[] OPS = {
            "flow_summary", "flow_tasks", "flow_task_create", "flow_task_update",
            "flow_task_nodes", "flow_node_set", "flow_node_plan", "flow_customers"
    };

    /**
     * 构造看板 Presenter。
     *
     * @param api 远端 API 客户端
     * @param ui  UI 线程分发器
     */
    public FlowBoardPresenter(ApiClient api, UiDispatcher ui) {
        this.api = api;
        this.ui = ui;
    }

    /**
     * 事件桥同步入口（契约 2.5.3 兼容保留）：由 {@link FlowPresenterBridge} 按 op 转调，参数与响应原样透传。
     * 新代码请优先使用本类的类型化方法，避免在 View 层拼 op 字符串。
     *
     * @param op     op 名（须属于本 Presenter 白名单）
     * @param params 表单参数
     * @return 服务端 JSON Map（保持原始键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> call(String op, Map<String, String> params) throws Exception {
        if (!owns(op)) throw new IllegalArgumentException("flow board 不支持的 op: " + op);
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
     * 看板四列统计（op={@code flow_summary}）。
     *
     * @param biz 业务类型筛选（"全部" 或具体业务名）
     * @return 服务端响应 Map（含 counts/tasks/reminders/ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> summary(String biz) throws Exception {
        Map<String, String> p = new LinkedHashMap<String, String>();
        p.put("biz", biz);
        return api.call("flow_summary", p);
    }

    /**
     * 全部状态的任务列表（op={@code flow_tasks}，status 固定「全部」）。
     *
     * @param biz 业务类型筛选
     * @return 服务端 tasks 键下的任务列表（每项一个任务 Map）
     * @throws Exception 服务端拒绝或网络失败
     */
    public List<Map<String, Object>> tasks(String biz) throws Exception {
        return tasks(biz, "全部");
    }

    /**
     * 按业务类型与状态查询任务列表（op={@code flow_tasks}）。
     *
     * @param biz    业务类型筛选
     * @param status 状态筛选（"全部" 或具体状态）
     * @return 服务端 tasks 键下的任务列表（每项一个任务 Map）
     * @throws Exception 服务端拒绝或网络失败
     */
    public List<Map<String, Object>> tasks(String biz, String status) throws Exception {
        Map<String, String> p = new LinkedHashMap<String, String>();
        p.put("biz", biz);
        p.put("status", status);
        return list(api.call("flow_tasks", p), "tasks");
    }

    /**
     * 某任务实例的节点清单（op={@code flow_task_nodes}）。
     *
     * @param taskId 任务实例 id
     * @return 服务端 nodes 键下的节点列表（每项一个节点 Map）
     * @throws Exception 服务端拒绝或网络失败
     */
    public List<Map<String, Object>> taskNodes(String taskId) throws Exception {
        Map<String, String> p = new LinkedHashMap<String, String>();
        p.put("id", taskId);
        return list(api.call("flow_task_nodes", p), "nodes");
    }

    /**
     * 设置节点状态并联动任务状态（op={@code flow_node_set}）。
     *
     * @param params 参数：node_id、status（done/running/skipped/pending 等，CK_in_status 只接受小写）
     * @return 服务端响应 Map（含 ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> nodeSet(Map<String, String> params) throws Exception {
        return api.call("flow_node_set", params);
    }

    /**
     * 单节点改期（op={@code flow_node_plan}）。
     *
     * @param params 参数：node_id、planned_at（yyyy-MM-dd HH:mm）
     * @return 服务端响应 Map（含 ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> nodePlan(Map<String, String> params) throws Exception {
        return api.call("flow_node_plan", params);
    }

    /**
     * 编辑任务（op={@code flow_task_update}），服务端会重算节点计划时间。
     *
     * @param params 参数：id、customer_id、customer_name、container、cutoff、biz、start_date
     * @return 服务端响应 Map（含 ok 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> taskUpdate(Map<String, String> params) throws Exception {
        return api.call("flow_task_update", params);
    }

    /**
     * 创建任务并加载标准流程节点（op={@code flow_task_create}）。
     *
     * @param params 参数：customer_id、customer_name、biz、container、cutoff、start_date、remark
     * @return 服务端响应 Map（含 ok/id 键）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> taskCreate(Map<String, String> params) throws Exception {
        return api.call("flow_task_create", params);
    }

    /**
     * 客户下拉联想数据（op={@code flow_customers}）。
     *
     * @return 服务端响应 Map（customers 键下为客户列表）
     * @throws Exception 服务端拒绝或网络失败
     */
    public Map<String, Object> customers() throws Exception {
        return api.call("flow_customers", new LinkedHashMap<String, String>());
    }

    /**
     * 异步加载看板四列统计与任务列表（标准 MVP View 回调路径）。
     *
     * @param view 看板视图
     * @param biz  业务类型筛选（"全部" 或具体业务名）
     */
    public void load(final FlowBoardView view, final String biz) {
        if (view == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final Map<String, Object> summary = summary(biz);
                    final List<Map<String, Object>> tasks = tasks(biz, "全部");
                    ui.post(new Runnable() {
                        @Override public void run() {
                            view.setSummary(summary);
                            view.setTasks(tasks);
                        }
                    });
                } catch (final Exception ex) {
                    ui.post(new Runnable() {
                        @Override public void run() { view.showError(DashboardPresenter.message(ex)); }
                    });
                }
            }
        }, "ft-board").start();
    }

    /**
     * 异步加载某任务的节点清单（标准 MVP View 回调路径）。
     *
     * @param view     看板视图
     * @param taskId   任务实例 id
     */
    public void loadNodes(final FlowBoardView view, final String taskId) {
        if (view == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final List<Map<String, Object>> nodes = taskNodes(taskId);
                    ui.post(new Runnable() {
                        @Override public void run() { view.setNodes(nodes); }
                    });
                } catch (final Exception ex) {
                    ui.post(new Runnable() {
                        @Override public void run() { view.showError(DashboardPresenter.message(ex)); }
                    });
                }
            }
        }, "ft-board-nodes").start();
    }

    /** 从响应 Map 提取指定键的列表，装配为 List&lt;Map&lt;String,Object&gt;&gt;。 */
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> list(Map<String, Object> m, String key) {
        java.util.List<Map<String, Object>> out = new java.util.ArrayList<Map<String, Object>>();
        if (m == null) return out;
        Object raw = m.get(key);
        if (raw instanceof List) {
            for (Object o : (List<Object>) raw) {
                if (o instanceof Map) out.add((Map<String, Object>) o);
            }
        }
        return out;
    }
}
