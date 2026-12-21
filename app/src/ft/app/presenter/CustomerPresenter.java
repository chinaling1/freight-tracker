package ft.app.presenter;

import ft.app.model.ApiClient;
import ft.app.ui.view.CustomerView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 客户档案 Presenter（契约 2.2）。
 *
 * <p><b>职责</b>：接管原 {@code DesktopApp.refreshCustomers} 及客户新增/编辑/删除的 API 链路——
 * 后台调用 {@code customer_list}/{@code customer_save}/{@code customer_delete}，把 items 装配为
 * {@code List<Map<String,Object>>} 交给 View；不解析 JSON 文本、不访问 Store、不 import javax.swing。</p>
 *
 * <p><b>调用链</b>：客户页按钮 → {@link #refresh(CustomerView)} / {@link #save(Map)} / {@link #delete(String)}
 * → {@link ApiClient} → {@code DesktopApiServlet} → 切回 EDT → {@link CustomerView#setRows(List)}。</p>
 *
 * <p><b>与谁交互</b>：由 DesktopApp 组合根注入依赖；View 由 DesktopApp 客户页适配实现。
 * 行键与服务端一致：id/code/name/short_name/status/country_code/row_version。</p>
 */
public final class CustomerPresenter {

    private final ApiClient api;
    private final UiDispatcher ui;

    /**
     * 构造客户 Presenter。
     *
     * @param api 远端 API 客户端
     * @param ui  UI 线程分发器
     */
    public CustomerPresenter(ApiClient api, UiDispatcher ui) {
        this.api = api;
        this.ui = ui;
    }

    /**
     * 后台加载客户列表并回调 View（保留原「后台线程 + invokeLater」模式）。
     *
     * @param view 客户视图；为 null 时静默跳过
     */
    public void refresh(final CustomerView view) {
        if (view == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Map<String, Object> m = api.call("customer_list", new LinkedHashMap<String, String>());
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
        }, "ft-cust").start();
    }

    /**
     * 保存客户（新增或编辑）。桌面端 op=customer_save，row_version 已在参数中时按乐观锁更新。
     *
     * @param fields 表单字段（不含 op，由本方法补齐）
     * @throws Exception 服务端拒绝或网络失败
     */
    public void save(Map<String, String> fields) throws Exception {
        api.call("customer_save", fields);
    }

    /**
     * 软删除客户。桌面端 op=customer_delete。
     *
     * @param id 客户 id
     * @throws Exception 服务端拒绝或网络失败
     */
    public void delete(String id) throws Exception {
        Map<String, String> p = new LinkedHashMap<String, String>();
        p.put("id", id);
        api.call("customer_delete", p);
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
