package ft.app.ui.view;

import java.util.List;
import java.util.Map;

/**
 * 自定义流程模式视图接口（View 层，契约 2.3）。
 *
 * <p><b>职责</b>：声明模式列表、模式节点与错误回调。数据由 {@code FlowModePresenter} 装配，
 * View 只渲染不解析 JSON、不访问 Store。</p>
 *
 * <p><b>调用链</b>：{@code FlowModePresenter} 调 ApiClient → 切回 EDT → setModes/setNodes。</p>
 *
 * <p><b>与谁交互</b>：由 {@code FlowModePanel} 实现，DTO 键与 {@code flow_modes}/{@code flow_mode_nodes} 响应一致。</p>
 */
public interface FlowModeView {
    /** @param modes 模式列表，每个元素为模式 Map（含 id/name/code） */
    void setModes(List<Map<String, Object>> modes);

    /** @param nodes 当前模式的节点列表，每个元素为节点 Map */
    void setNodes(List<Map<String, Object>> nodes);

    /** @param message 错误信息 */
    void showError(String message);
}
