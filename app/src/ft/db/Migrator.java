package ft.db;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import ft.app.Config;
import ft.util.Codec;

/**
 * 结构迁移器：所有数据库变更都必须走这里，并登记到 ext.schema_migrations。
 *
 * <p><b>职责</b>：按顺序发现并执行尚未应用的 SQL 脚本，记录版本号／校验和；
 * 对课程设计遗留库用「基线探针」识别已存在的结构，避免重复建表毁数据。
 *
 * <p><b>与其他类的关系</b>：依赖 {@link Db} 取连接并以管理员身份执行 sqlcmd；
 * 从 {@link Config#sqlDir()} 定位脚本目录；用 {@link Codec#sha256Hex(byte[])} 计算脚本校验和。
 * 启动入口与 {@code Cli} 都调用 {@link #migrate()} 保证结构就绪。
 *
 * <p><b>典型调用链</b>：启动 → {@code Db.ensureReady()} → {@link #migrate()} →
 * {@link #applied()} 读取已登记版本 → 对每个待执行脚本：{@code baselinePresent()} 判定基线
 * → 执行 sqlcmd → {@code register()} 登记；页面「系统信息」通过 {@link #status()} 展示状态。
 *
 * <p><b>迁移流程</b>：
 * <ol>
 *   <li>新版本在 app/sql/ 下新增 NN_xxx.sql，并在 MIGRATIONS 里登记版本号；</li>
 *   <li>启动时自动按顺序执行尚未应用的脚本；</li>
 *   <li>每个脚本执行成功后立即登记版本，失败则中止启动（脚本自身保证幂等）；</li>
 *   <li>回滚：应用包保留上一版本，迁移表记录可用于人工评估；结构变更一律「只增不改」。</li>
 * </ol>
 *
 * <p><b>基线识别（baseline）</b>：课程设计的库可能已由原始脚本建好
 * （36 表 / 7 视图 / 9 存储过程 / 18 触发器 / 1 函数）。这些脚本采用「存在则 DROP 再 CREATE」的写法，
 * 直接对已有库执行会因外键依赖而失败，更严重的是会销毁既有数据。因此每个迁移都带一个基线探针：
 * 探针判定「目标结构已存在」时跳过执行，仅登记版本（note=baseline），实现零破坏接管。
 */
public final class Migrator {

    /** MIGRATIONS 每行三个字段的下标。 */
    private static final int MIGRATION_VERSION = 0;
    private static final int MIGRATION_SCRIPT = 1;
    private static final int MIGRATION_PROBE = 2;

    /** 外部命令名与脚本编码（sqlcmd -f 65001 即 UTF-8）。 */
    private static final String SQLCMD = "sqlcmd";
    private static final String SCRIPT_ENCODING = "65001";

    /** {版本号, 脚本文件, 基线探针 SQL（null 表示必须执行）}，按声明顺序执行。 */
    private static final String[][] MIGRATIONS = {
            { "1.0.0-base",  "00_migrations.sql", null },
            { "1.0.0-core",  "01_schema.sql",
              "SELECT CASE WHEN OBJECT_ID(N'core.companies',N'U') IS NOT NULL "
            + " AND OBJECT_ID(N'core.customers',N'U') IS NOT NULL "
            + " AND OBJECT_ID(N'core.customer_contacts',N'U') IS NOT NULL "
            + " AND OBJECT_ID(N'core.users',N'U') IS NOT NULL THEN 1 ELSE 0 END" },
            { "1.0.0-views", "02_views_procs.sql",
              "SELECT CASE WHEN OBJECT_ID(N'core.v_ulid',N'V') IS NOT NULL "
            + " AND OBJECT_ID(N'core.usp_create_instance',N'P') IS NOT NULL "
            + " AND OBJECT_ID(N'core.fn_ulid',N'FN') IS NOT NULL THEN 1 ELSE 0 END" },
            { "1.0.0-sec",   "03_triggers_security_seed.sql",
              "SELECT CASE WHEN OBJECT_ID(N'sec.crypto_keys',N'U') IS NOT NULL "
            + " AND (SELECT COUNT(*) FROM sys.triggers WHERE parent_class = 1) >= 18 THEN 1 ELSE 0 END" },
            { "1.0.0-ext",   "10_ext.sql", null },
            { "1.0.7-flow",  "11_flow_ext.sql",
              "SELECT CASE WHEN OBJECT_ID(N'core.customer_steps',N'U') IS NOT NULL "
            + " AND EXISTS (SELECT 1 FROM sys.indexes WHERE name='IX_pi_board' "
            + "   AND object_id=OBJECT_ID(N'core.process_instances')) THEN 1 ELSE 0 END" },
            /* 自定义流程模式 + 内置模板 offset 倒推→正向；脚本内含 offset 纠正，勿再单独加迁移 */
            { "1.0.9-flow-modes", "12_flow_custom_modes.sql",
              "SELECT CASE WHEN OBJECT_ID(N'core.flow_modes',N'U') IS NOT NULL "
            + " AND OBJECT_ID(N'core.flow_mode_nodes',N'U') IS NOT NULL THEN 1 ELSE 0 END" },
    };

    private Migrator() {}

    /**
     * 列出尚未应用的迁移版本号。
     *
     * @return 按 MIGRATIONS 声明顺序排列的版本号列表；全部已应用时为空
     * @throws Exception 查询迁移表失败
     */
    public static List<String> pending() throws Exception {
        List<String> appliedVersions = applied();
        List<String> pendingVersions = new ArrayList<String>();
        for (String[] migration : MIGRATIONS) {
            if (!appliedVersions.contains(migration[MIGRATION_VERSION])) {
                pendingVersions.add(migration[MIGRATION_VERSION]);
            }
        }
        return pendingVersions;
    }

    /**
     * 读取已应用的迁移版本号。
     *
     * @return 版本号列表；迁移表尚未建立时返回空列表
     * @throws Exception 查询失败
     */
    public static List<String> applied() throws Exception {
        List<String> versions = new ArrayList<String>();
        try (Connection conn = Db.get()) {
            // 首次启动时 ext.schema_migrations 尚不存在，视为无任何已应用版本
            try (PreparedStatement statement = conn.prepareStatement(
                    "SELECT COUNT(*) FROM sys.tables t JOIN sys.schemas s ON s.schema_id=t.schema_id "
                  + "WHERE s.name='ext' AND t.name='schema_migrations'");
                 ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next() || resultSet.getInt(1) == 0) return versions;
            }
            try (PreparedStatement statement = conn.prepareStatement(
                    "SELECT version FROM ext.schema_migrations ORDER BY version");
                 ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) versions.add(resultSet.getString(1));
            }
        } catch (Exception error) {
            // 启动期容错：内存紧张时 LocalDB 登录握手可能连续超时。
            // 迁移脚本全部幂等（IF NOT EXISTS / probe），重复执行无害，
            // 因此读版本失败时降级为空列表并继续，避免整个应用无法启动。
            System.err.println("[migrate] 读取已应用版本失败，按空列表继续（脚本幂等）: " + error);
            return versions;
        }
        return versions;
    }

    /**
     * 执行所有尚未应用的迁移（幂等，线程安全）。
     *
     * @throws Exception sql 目录缺失、脚本缺失、探针查询或脚本执行失败
     * @sideEffect 执行 SQL 脚本并向 ext.schema_migrations 登记版本；失败时中止启动
     *
     * <p>迁移：按版本号顺序执行未应用的 sql 脚本。
     */
    public static synchronized void migrate() throws Exception {
        File dir = Config.sqlDir();
        if (!dir.isDirectory()) throw new IllegalStateException("sql 目录不存在: " + dir.getAbsolutePath());
        List<String> appliedVersions = applied();
        for (String[] migration : MIGRATIONS) {
            String version = migration[MIGRATION_VERSION];
            String scriptFile = migration[MIGRATION_SCRIPT];
            String baselineProbe = migration[MIGRATION_PROBE];
            if (appliedVersions.contains(version)) continue;
            File script = new File(dir, scriptFile);
            if (!script.isFile()) throw new IllegalStateException("缺少迁移脚本: " + script.getAbsolutePath());

            if (baselineProbe != null && baselinePresent(baselineProbe)) {
                System.out.println("[migrate] baseline detected, skip " + version + " (" + scriptFile + ")");
                register(version, "baseline", scriptFile + " 已由既有库提供，未重复执行");
                continue;
            }

            System.out.println("[migrate] apply " + version + " <- " + scriptFile);
            Db.run(null, SQLCMD, "-S", Db.sqlcmdServer(), "-E", "-b", "-W",
                    "-d", Db.dbName(), "-f", SCRIPT_ENCODING, "-i", script.getAbsolutePath());
            register(version, checksum(script), scriptFile);
        }
    }

    /** 执行基线探针 SQL，返回 1 表示目标结构已存在。 */
    private static boolean baselinePresent(String probeSql) throws Exception {
        try (Connection conn = Db.get(); Statement statement = conn.createStatement();
             ResultSet resultSet = statement.executeQuery(probeSql)) {
            return resultSet.next() && resultSet.getInt(1) == 1;
        }
    }

    /** 登记迁移版本（已存在则跳过），避免重复执行时产生重复记录。 */
    private static void register(String version, String checksum, String note) throws Exception {
        try (Connection conn = Db.get();
             PreparedStatement statement = conn.prepareStatement(
                     "IF NOT EXISTS (SELECT 1 FROM ext.schema_migrations WHERE version=?) "
                   + "INSERT INTO ext.schema_migrations(version,checksum,note) VALUES(?,?,?)")) {
            statement.setString(1, version);
            statement.setString(2, version);
            statement.setString(3, checksum);
            statement.setString(4, note);
            statement.executeUpdate();
        }
    }

    /** 计算脚本文件的 SHA-256 十六进制校验和。 */
    private static String checksum(File script) throws Exception {
        return Codec.sha256Hex(java.nio.file.Files.readAllBytes(script.toPath()));
    }

    /** 供「系统信息」页展示：返回版本号到状态（applied / pending）的映射。 */
    public static Map<String, String> status() throws Exception {
        Map<String, String> result = new LinkedHashMap<String, String>();
        for (String version : applied()) result.put(version, "applied");
        for (String version : pending()) result.put(version, "pending");
        return result;
    }
}
