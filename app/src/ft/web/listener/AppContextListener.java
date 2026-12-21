package ft.web.listener;  // 包声明：Web 层

import javax.servlet.ServletContext;  // 导入 ServletContext：application 域
import javax.servlet.ServletContextEvent;  // 导入上下文事件
import javax.servlet.ServletContextListener;  // 导入上下文监听接口

import ft.app.Config;  // 导入 Config：读取配置/版本
import ft.db.Migrator;  // 导入 Migrator：读取已应用迁移
import ft.service.security.LegacyKeyMigrator;  // 导入旧密钥迁移器：FT1 → FTO1

/**
 * 应用上下文侦听（Listener 实现）。
 *
 * <p>启动时把页面标题、版本号、已应用迁移版本与在线统计初始值写入
 * {@link ServletContext}（application 域），供 JSP 直接读取；
 * 独立本地版不启动任何后台联网任务，也不创建定时调度器。
 */
public final class AppContextListener implements ServletContextListener {  // 类：应用启动初始化（迁移信息写入 application 域）

    public void contextInitialized(ServletContextEvent e) {  // 功能：启动时初始化 application 域属性
        ServletContext ctx = e.getServletContext();  // 取 application 域
        try {  // 启动失败统一抛 RuntimeException
            ctx.setAttribute("ftTitle", Config.get("ui.title", Config.APP_NAME));  // 页面标题写入 application
            ctx.setAttribute("ftVersion", Config.VERSION);  // 版本号写入 application
            ctx.setAttribute("ftSchema", Migrator.applied());  // 已应用的迁移版本列表
            ctx.setAttribute("ftOnlineCount", 0);  // 在线用户数初始值
            ctx.setAttribute("ftOnlineSessions", 0);  // 在线会话数初始值
            int migrated = LegacyKeyMigrator.migrate();  // 旧版 FT1 密文 → 离线新体系 FTO1（幂等）
            ctx.setAttribute("ftKeyMigrated", migrated);  // 迁移条数写入 application 域（仅诊断用）
        } catch (Exception ex) {  // 启动异常
            throw new RuntimeException("应用启动失败: " + ex.getMessage(), ex);  // 包装成运行时异常让容器启动失败
        }  // 结束启动 try
    }  // 结束 contextInitialized

    public void contextDestroyed(ServletContextEvent e) {  // 功能：应用关闭时无需额外清理
        // 独立本地版没有后台调度线程，无需停止任务
    }  // 结束 contextDestroyed
}  // 结束监听器
