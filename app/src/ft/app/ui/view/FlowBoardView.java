package ft.app.ui.view;

import java.util.List;
import java.util.Map;

/**
 * 流程看板视图接口（View 层，契约 2.3）。
 *
 * <p><b>职责</b>：声明看板四个渲染回调（统计卡/任务列表/节点清单/错误）。
 * 所有数据由 {@code FlowBoardPresenter} 装配成 Map/List，View 只负责渲染，不解析 JSON、不访问 Store。</p>
 *
 * <p><b>调用链</b>：{@code FlowBoardPresenter} 调 ApiClient → 切回 EDT → 依次回调 setXxx。</p>
 *
 * <p><b>与谁交互</b>：由 {@code FlowPanels} 实现，DTO 键与 {@code flow_summary}/{@code flow_tasks}/
 * {@code flow_task_nodes} 响应一致。</p>
 */
public interface FlowBoardView {
    /** @param summary 看板统计 DTO（含 counts 等键） */
    void setSummary(Map<String, Object> summary);

    /** @param tasks 任务列表，每个元素为任务 Map */
    void setTasks(List<Map<String, Object>> tasks);

    /** @param nodes 节点清单，每个元素为节点 Map */
    void setNodes(List<Map<String, Object>> nodes);

    /** @param message 错误信息 */
    void showError(String message);
}
