package ft.app.presenter;

import ft.app.model.ApiClient;
import ft.app.ui.view.ContactView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 联系人 Presenter（契约 2.2）。
 *
 * <p><b>职责</b>：接管原 {@code DesktopApp.refreshContacts} 及联系人新增/删除的 API 链路——
 * 后台调用 {@code contact_list}/{@code contact_save}/{@code contact_delete}，把解密后的 items
 * 装配为 {@code List<Map<String,Object>>} 交给 View；不解析 JSON 文本、不访问 Store、不 import javax.swing。</p>
 *
 * <p><b>调用链</b>：联系人页按钮 → {@link #refresh(ContactView)} / {@link #save(Map)} / {@link #delete(String)}
 * → {@link ApiClient} → {@code DesktopApiServlet} → 切回 EDT → {@link ContactView#setRows(List)}。</p>
 *
 * <p><b>与谁交互</b>：由 DesktopApp 组合根注入依赖；View 由 DesktopApp 联系人页适配实现。
 * 行键与服务端一致：id/customer_id/name/role_type/mobile/email/row_version（mobile/email 服务端已解密）。</p>
 */
public final class ContactPresenter {

    private final ApiClient api;
    private final UiDispatcher ui;

    /**
     * 构造联系人 Presenter。
     *
     * @param api 远端 API 客户端
     * @param ui  UI 线程分发器
     */
    public ContactPresenter(ApiClient api, UiDispatcher ui) {
        this.api = api;
        this.ui = ui;
    }

    /**
     * 后台加载联系人列表并回调 View（保留原「后台线程 + invokeLater」模式）。
     *
     * @param view 联系人视图；为 null 时静默跳过
     */
    public void refresh(final ContactView view) {
        if (view == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Map<String, Object> m = api.call("contact_list", new LinkedHashMap<String, String>());
                    final List<Map<String, Object>> rows = rows(m);
                    ui.post(new Runnable() {
                        @Override public void run() { view.setRows(rows); }
                    });
                } catch (final Exception ex) {
                    ui.post(new Runnable() {
                        @Override public void run() { view.showError(DashboardPresenter.message(ex)); }
                    });
                }
            }
        }, "ft-cont").start();
    }

    /**
     * 保存联系人（新增）。桌面端 op=contact_save，手机/邮箱由服务端字段级加密。
     *
     * @param fields 表单字段（不含 op）
     * @throws Exception 服务端拒绝或网络失败
     */
    public void save(Map<String, String> fields) throws Exception {
        api.call("contact_save", fields);
    }

    /**
     * 软删除联系人。桌面端 op=contact_delete。
     *
     * @param id 联系人 id
     * @throws Exception 服务端拒绝或网络失败
     */
    public void delete(String id) throws Exception {
        Map<String, String> p = new LinkedHashMap<String, String>();
        p.put("id", id);
        api.call("contact_delete", p);
    }

    /** 从响应 Map 提取 items 列表，装配为 List&lt;Map&lt;String,Object&gt;&gt;。 */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Map<String, Object> m) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        if (m == null) return out;
        Object raw = m.get("items");
        if (raw instanceof List) {
            for (Object o : (List<Object>) raw) {
                if (o instanceof Map) out.add((Map<String, Object>) o);
            }
        }
        return out;
    }
}
