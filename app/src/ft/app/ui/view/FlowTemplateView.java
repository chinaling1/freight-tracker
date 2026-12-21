package ft.app.ui.view;

import java.util.Map;

/**
 * 流程模板视图接口（View 层，契约 2.3）。
 *
 * <p><b>职责</b>：声明模板数据渲染与错误回调。模板数据（含四种业务类型与节点）由
 * {@code FlowTemplatePresenter} 装配，View 只渲染不解析。</p>
 *
 * <p><b>调用链</b>：{@code FlowTemplatePresenter} 调 ApiClient → 切回 EDT → {@link #setTemplates(Map)}。</p>
 *
 * <p><b>与谁交互</b>：由 {@code FlowPanels} 模板模块实现，DTO 键与 {@code flow_templates} 响应一致。</p>
 */
public interface FlowTemplateView {
    /** @param templates 模板 DTO（含 templates 列表） */
    void setTemplates(Map<String, Object> templates);

    /** @param message 错误信息 */
    void showError(String message);
}
