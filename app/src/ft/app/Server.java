package ft.app;

import ft.app.ui.DesktopApp;

import ft.app.ui.CredentialDialog;

import java.io.File;

import org.apache.catalina.Context;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.util.scan.StandardJarScanner;

import ft.db.Db;
import ft.db.Migrator;

/**
 * 桌面版入口：内嵌 Tomcat 承载 Servlet/JSP/Filter/Listener，浏览器作为界面。
 *
 * 启动顺序：
 *   1. 读取配置；
 *   2. 确保 LocalDB 实例与登录/库就绪；
 *   3. 执行未应用的数据库迁移；
 *   4. 启动内嵌 Web 容器并打开界面。
 */
public final class Server {

    public static void main(String[] args) {
        // 日志必须最先初始化：打包为 GUI 程序后没有控制台，Config 阶段失败也要留痕
        Log.init();
        try {
            run(args);
        } catch (Throwable t) {
            t.printStackTrace();                       // 落到日志文件
            // 自动化场景（--selftest / --reset-admin / --version）不弹框，避免无人值守时挂起
            boolean quiet = false;
            for (String a : args) {
                if ("--selftest".equals(a) || "--reset-admin".equals(a) || "--version".equals(a)) quiet = true;
            }
            if (!quiet) showFatal(t);
            System.exit(1);
        }
    }

    private static void run(String[] args) throws Exception {
        Config.init();

        if (args.length > 0 && "--version".equals(args[0])) {
            System.out.println(Config.APP_NAME + " " + Config.VERSION);
            return;
        }
        boolean selfTest = args.length > 0 && "--selftest".equals(args[0]);
        boolean resetAdmin = args.length > 0 && "--reset-admin".equals(args[0]);
        boolean noBrowser = false;
        for (String a : args) if ("--no-browser".equals(a)) noBrowser = true;

        System.out.println("== " + Config.APP_NAME + " " + Config.VERSION + " ==");
        System.out.println("config : " + Config.home().getAbsolutePath());
        System.out.println("app    : " + Config.appDir().getAbsolutePath());
        if (Log.file() != null) System.out.println("log    : " + Log.file().getAbsolutePath());

        Db.ensureReady();
        System.out.println("db     : " + Db.sqlcmdServer() + " / " + Db.dbName());
        Migrator.migrate();
        System.out.println("schema : " + Migrator.applied());
        // 后台预热连接池：新建命名管道连接有握手成本（实测 ~150ms，偶发数秒），
        // 预热后首个页面不必承担全部成本。失败只记警告，不影响启动。
        Db.prewarm(2);

        if (resetAdmin) {
            String pwd = ft.service.core.Bootstrap.resetAdminPassword();
            if (pwd == null) {
                System.out.println("未找到管理员账号 " + ft.service.core.Bootstrap.ADMIN_USERNAME);
            } else {
                // 安全底线：stdout 已被 Tee 到日志文件，明文口令一旦打印即长期留存。
                // 因此只通过弹窗展示，并写入受 ACL 保护的 initial-admin.txt。
                System.out.println("管理员口令已重置，新口令见弹窗或 initial-admin.txt");
                CredentialDialog.showCredential(ft.service.core.Bootstrap.ADMIN_USERNAME, pwd,
                        loginUrl(), true);
            }
            return;
        }

        String initPwd = ft.service.core.Bootstrap.ensureAdmin();
        if (initPwd != null) {
            // 安全底线：严禁把初始口令打印到控制台/日志文件（GUI 程序的 stdout 会落盘）。
            // 口令只通过 Socket 弹窗展示，并写入受 ACL 保护的 initial-admin.txt。
            System.out.println("首次启动：已创建默认公司与管理员账号，口令见弹窗或 initial-admin.txt");
        }

        if (selfTest) {
            System.out.println("selftest OK");
            return;
        }

        int port = Config.getInt("http.port", 8765);
        String host = Config.get("http.host", "127.0.0.1");

        File base = new File(Config.home(), "tomcat");
        if (!base.exists() && !base.mkdirs()) throw new IllegalStateException("cannot create " + base);
        File webapp = Config.webappDir();
        if (!webapp.isDirectory()) throw new IllegalStateException("webapp 目录不存在: " + webapp.getAbsolutePath());

        Tomcat tomcat = new Tomcat();
        tomcat.setBaseDir(base.getAbsolutePath());
        tomcat.setPort(port);
        tomcat.getConnector().setProperty("address", host);
        tomcat.getConnector().setProperty("maxPostSize", "10485760");
        tomcat.getConnector().setProperty("connectionTimeout", "20000");

        Context ctx = tomcat.addWebapp("", webapp.getAbsolutePath());
        ctx.setReloadable(false);
        // 关闭全类路径 TLD 扫描，显著缩短启动时间
        StandardJarScanner scanner = new StandardJarScanner();
        scanner.setScanClassPath(false);
        scanner.setScanBootstrapClassPath(false);
        ctx.setJarScanner(scanner);

        Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
            public void run() {
                try { tomcat.stop(); tomcat.destroy(); } catch (Exception ignore) { }
                Db.closePool();
            }
        }));

        long t0 = System.currentTimeMillis();
        tomcat.start();
        String url = "http://" + host + ":" + port + "/";
        System.out.println("ready  : " + url + "  (" + (System.currentTimeMillis() - t0) + " ms)");

        // 桌面原生界面：启动后直接打开 Swing 窗口，不打开系统浏览器。
        // 首次启动仍弹口令窗（含初始口令）；口令窗关闭后再显示主窗口。
        if (!noBrowser) {
            if (initPwd != null) {
                // 首次启动：口令窗。Swing 弹窗切到 EDT，不阻塞 await()。
                CredentialDialog.showCredential(ft.service.core.Bootstrap.ADMIN_USERNAME, initPwd,
                        url + "login", false);
            }
            // 桌面主窗口（登录页内嵌其中，用户在本窗口登录，全程不碰浏览器）
            DesktopApp.main(new String[0]);
        }

        tomcat.getServer().await();
    }

    private static String loginUrl() {
        return "http://" + Config.get("http.host", "127.0.0.1")
                + ":" + Config.getInt("http.port", 8765) + "/login";
    }

    /**
     * 启动失败时弹出对话框。GUI 交付形态下没有控制台，
     * 若只写日志，用户只会看到程序「闪退」，无法定位问题。
     */
    private static void showFatal(Throwable t) {
        try {
            File log = Log.file();
            StringBuilder sb = new StringBuilder();
            sb.append(Config.APP_NAME).append(" 启动失败。\n\n");
            sb.append(t.getClass().getName());
            if (t.getMessage() != null) sb.append(": ").append(t.getMessage());
            sb.append("\n\n详细日志：").append(log == null ? "(日志未初始化)" : log.getAbsolutePath());
            javax.swing.JOptionPane.showMessageDialog(null, sb.toString(),
                    Config.APP_NAME, javax.swing.JOptionPane.ERROR_MESSAGE);
        } catch (Throwable ignore) {
            // 无图形环境（如 --selftest / CI）时静默忽略
        }
    }
}
