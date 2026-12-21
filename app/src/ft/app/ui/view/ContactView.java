package ft.app.ui.view;

import java.util.List;
import java.util.Map;

/**
 * 联系人视图接口（View 层，契约 2.3）。
 *
 * <p><b>职责</b>：只声明「填充表格行」与「显示错误」两个回调；手机/邮箱字段已在服务端解密，
 * Presenter 提供的行数据键与 {@code contact_list} 的 items 元素一致。</p>
 *
 * <p><b>调用链</b>：{@code ContactPresenter} 后台取数 → 切回 EDT → {@link #setRows(List)}。</p>
 *
 * <p><b>与谁交互</b>：由 {@code DesktopApp} 联系人页实现。</p>
 */
public interface ContactView {
    /**
     * 用装配好的行数据重建表格。
     *
     * @param rows 每行一个 Map，键含 id/customer_id/name/role_type/mobile/email/row_version
     */
    void setRows(List<Map<String, Object>> rows);

    /**
     * 显示错误提示。
     *
     * @param message 错误信息
     */
    void showError(String message);
}
