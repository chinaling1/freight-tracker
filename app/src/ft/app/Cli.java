package ft.app;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Set;

import ft.db.Db;
import ft.service.security.LocalKey;

/**
 * 命令行工具：纯本地运维入口（不发起任何网络请求）。
 *
 * <p><b>职责</b>：提供无需图形界面的运维命令——查看版本与数据库状态、查看配置、
 * 导入本机密钥文件、备份本地数据库。
 *
 * <p><b>与其他类的关系</b>：通过 {@link Config} 读取配置，通过 {@link Db} 访问本地数据库，
 * 通过 {@link LocalKey} 导入 32 字节本机密钥，通过 sqlcmd 可信连接备份 LocalDB。
 *
 * <p><b>典型调用链</b>：{@link #main(String[])} → {@link #dispatch(String[])} →
 * 具体子命令（{@code status}／{@code config}／{@code import-key}／{@code backup}）。
 *
 * <p><b>安全底线</b>：
 * <ul>
 *   <li>不打印口令／密钥明文，配置项中的敏感键统一打码；</li>
 *   <li>密钥文件只校验并保存 32 字节本机种子，拒绝覆盖已有不同密钥；</li>
 *   <li>不提供导出明文密钥等突破安全边界的操作。</li>
 * </ul>
 */
public final class Cli {

    /** 命令名集中定义，避免散落在分支判断与帮助文本中。 */
    private static final String CMD_HELP = "help";
    private static final String CMD_STATUS = "status";
    private static final String CMD_CONFIG = "config";
    private static final String CMD_IMPORT_KEY = "import-key";
    private static final String CMD_BACKUP = "backup";
    private static final String FLAG_HELP_LONG = "--help";
    private static final String FLAG_HELP_SHORT = "-h";

    /** 退出码：0 成功，1 运行异常，2 用法错误。 */
    private static final int EXIT_OK = 0;
    private static final int EXIT_ERROR = 1;
    private static final int EXIT_USAGE = 2;

    /** 敏感配置值在终端中的替代显示。 */
    private static final String MASK = "****";
    /** 数据库名白名单：只允许字母、数字与下划线，防止拼接到 SQL／文件名时注入。 */
    private static final String DB_NAME_PATTERN = "[A-Za-z0-9_]+";

    private Cli() {}

    /**
     * 命令行入口。
     *
     * @param args 命令行参数，第一个为命令名，其后为命令参数
     * @return 无返回值；出错时调用 {@code System.exit} 终止进程
     * @throws 不向外抛出异常，所有异常在方法内转成错误输出与非零退出码
     * @sideEffect 成功执行子命令后可能读写本地配置与本地数据库
     */
    public static void main(String[] args) {
        try {
            int exitCode = dispatch(args);
            if (exitCode != EXIT_OK) System.exit(exitCode);
        } catch (Exception error) {
            System.err.println("错误：" + safe(error));
            System.exit(EXIT_ERROR);
        }
    }

    /** 按命令名分派到具体子命令，返回退出码（0 成功，2 用法错误）。 */
    private static int dispatch(String[] args) throws Exception {
        String command = args.length > 0 ? args[0] : CMD_HELP;

        if (CMD_HELP.equals(command) || FLAG_HELP_LONG.equals(command) || FLAG_HELP_SHORT.equals(command)) {
            help();
            return EXIT_OK;
        }
        if (CMD_STATUS.equals(command)) {
            status();
            return EXIT_OK;
        }
        if (CMD_CONFIG.equals(command)) {
            Config.init();
            printConfig();
            return EXIT_OK;
        }
        if (CMD_IMPORT_KEY.equals(command)) {
            if (args.length != 2) {
                System.err.println("用法：import-key <file>");
                return EXIT_USAGE;
            }
            Config.init();
            String type = LocalKey.importKeyFile(new File(args[1]));
            System.out.println("导入成功。\n密钥类型：" + type);
            return EXIT_OK;
        }
        if (CMD_BACKUP.equals(command)) {
            if (args.length != 2) {
                System.err.println("用法：backup <dir>");
                return EXIT_USAGE;
            }
            Config.init();
            backup(new File(args[1]));
            return EXIT_OK;
        }
        System.err.println("未知命令：" + command + "（输入 help 查看用法）");
        return EXIT_USAGE;
    }

    /** 纯本地只读：查看版本、配置目录与本地数据库状态。 */
    private static void status() throws Exception {
        Config.init();
        System.out.println("应用版本  " + Config.VERSION);
        System.out.println("配置目录  " + Config.home().getAbsolutePath());
        System.out.println("运行模式  独立本地版（数据仅保存在本机，不连接任何远端服务）");
        System.out.println("数据库    " + databaseState());
    }

    /** 通过 sqlcmd 可信连接探测数据库是否存在，返回可供展示的中文状态。 */
    private static String databaseState() {
        try {
            String name = validDbName();
            String sql = "SET NOCOUNT ON; SELECT COUNT(*) FROM sys.databases WHERE name = N'" + name + "';";
            List<String> lines = Db.run(null, "sqlcmd", "-S", Db.sqlcmdServer(), "-E", "-b", "-W", "-Q", sql);
            for (String line : lines) if (line.trim().equals("1")) return "正常";
            return "数据库 " + name + " 不存在";
        } catch (Exception error) {
            return "未就绪（" + safe(error) + "）";
        }
    }

    /** 展示配置键；敏感键（含 key/secret/password/token）打码。 */
    private static void printConfig() {
        Set<String> keys = Config.keys();
        for (String key : keys) {
            String value = Config.isSensitive(key) ? MASK : Config.get(key, "");
            System.out.println(key + " = " + value);
        }
    }

    /** 用 sqlcmd 可信连接做本地数据库备份；备份只含加密后的密钥字段。 */
    private static void backup(File backupDir) throws Exception {
        if (!backupDir.isDirectory()) {
            throw new IllegalStateException("备份目录不存在：" + backupDir.getAbsolutePath());
        }
        String name = validDbName();
        String fileName = name + "_" + new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date()) + ".bak";
        File target = new File(backupDir.getAbsolutePath(), fileName);
        String sql = "BACKUP DATABASE [" + name + "] TO DISK = N'" + sqlString(target.getAbsolutePath())
                + "' WITH INIT;";  // LocalDB Express 不支持 WITH COMPRESSION，必须用无压缩备份
        Db.run(null, "sqlcmd", "-S", Db.sqlcmdServer(), "-E", "-b", "-W", "-Q", sql);
        System.out.println("备份完成：" + target.getAbsolutePath());
    }

    /** 读取并校验数据库名，拒绝非法字符以避免拼接到 SQL／文件名时注入。 */
    private static String validDbName() {
        String name = Db.dbName();
        if (name == null || !name.matches(DB_NAME_PATTERN)) {
            throw new IllegalStateException("数据库名配置不合法，拒绝拼接备份 / 查询语句");
        }
        return name;
    }

    /** 把单引号翻倍，供拼进 T-SQL 字符串字面量。 */
    private static String sqlString(String text) { return text.replace("'", "''"); }

    /** 把异常摘要压成单行，去掉可能干扰终端显示的换行符。 */
    private static String safe(Exception error) {
        String message = error == null ? null : error.getMessage();
        if (message == null || message.isEmpty()) {
            return error == null ? "未知错误" : error.getClass().getSimpleName();
        }
        return message.replace('\r', ' ').replace('\n', ' ');
    }

    /** 打印帮助文本；所有命令均在此列出，作为 CLI 的唯一用法说明。 */
    private static void help() {
        System.out.println("FreightTracker CLI " + Config.VERSION);
        System.out.println("用法：java -cp \"build/classes;app/lib/*\" ft.app.Cli <命令> [参数]");
        System.out.println();
        System.out.println("  status              查看版本、配置目录与本地数据库状态（只读本地）");
        System.out.println("  config              查看当前配置，敏感项显示为 ****");
        System.out.println("  import-key <file>   导入本机密钥文件（32 字节 ft-key-v1 或原始密钥）");
        System.out.println("  backup <dir>        本地数据库备份（不含明文密钥）");
        System.out.println("  help                显示本帮助");
    }
}
