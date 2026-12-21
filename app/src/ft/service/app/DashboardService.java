package ft.service.app;  // 应用服务层：面向 Controller 的业务编排

import ft.app.Config;  // 标题/版本号配置
import ft.db.Db;  // 联系人总数统计（沿用现有 SQL 口径）
import ft.db.Migrator;  // 已应用迁移版本
import ft.store.customer.CustomerStore;  // 客户总数
import ft.store.system.UserStore;  // 系统用户总数

import java.util.LinkedHashMap;  // 有序结果 Map
import java.util.Map;  // 结果类型（不依赖 Servlet API）

/**
 * 概览聚合应用服务（Model 层）。
 *
 * <p><b>职责</b>：把首页/桌面端概览所需的客户数、联系人数、用户数、迁移版本，
 * 与由 Web 层传入的在线用户数、在线会话数聚合成一个普通 {@code Map}。</p>
 *
 * <p><b>与其他层的关系</b>：只被 {@code ft.web.servlet.DashboardServlet} 与
 * {@code ft.web.servlet.DesktopApiServlet} 调用；内部直接调用现有
 * {@link CustomerStore}、{@link Db}、{@link UserStore}、{@link Migrator}，
 * 不导入任何 javax.servlet.*，不读写 HttpServletRequest/Response/Session。</p>
 *
 * <p><b>调用链</b>：Controller(Web.user/companyId、OnlineSessionListener) →
 * DashboardService.overview → Store/Db → Controller 放入 request 或输出 JSON。</p>
 */
public final class DashboardService {  // 概览聚合服务：把多个数据源汇总为页面模型

    private DashboardService() {}  // 工具类禁止实例化

    /**
     * 汇总概览指标。在线人数/会话数由 Web 层提供（它们属于 HTTP 会话语义），
     * 其余指标在本服务内读取 Store/Db，返回值键名保持与重构前 JSON 完全一致。
     */
    public static Map<String, Object> overview(String companyId, int online, int sessions) throws Exception {  // 汇总：概览指标
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 有序结果
        m.put("ok", true);  // 成功标记（桌面 API 约定）
        m.put("title", Config.get("ui.title", Config.APP_NAME));  // 页面标题
        m.put("version", Config.VERSION);  // 应用版本
        m.put("customers", CustomerStore.count(companyId, null));  // 客户总数（按公司隔离）
        m.put("contacts", Db.queryInt("SELECT COUNT(*) FROM core.customer_contacts WHERE deleted_at IS NULL"));  // 联系人总数（沿用原 SQL 口径）
        m.put("users", UserStore.countUsers());  // 系统用户数
        m.put("schema", Migrator.applied());  // 已应用迁移版本
        m.put("online", online);  // 在线用户数（Web 层传入）
        m.put("sessions", sessions);  // 在线会话数（Web 层传入）
        return m;  // 返回普通 Map，Controller 决定渲染方式
    }  // overview 结束
}  // 类结束
