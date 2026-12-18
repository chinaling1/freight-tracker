package ft.db;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import ft.app.Config;
import ft.app.Log;
import ft.util.Codec;

/**
 * 本地数据库访问入口：SQL Server LocalDB。
 *
 * <p><b>职责</b>：负责 LocalDB 实例的启动与管道解析、JDBC 连接串构造、连接复用池、
 * 首次启动的登录／建库引导，以及对外的 SQL 执行／查询便捷方法。
 *
 * <p><b>与其他类的关系</b>：从 {@link Config} 读取实例名／库名／口令并写入 db.secret；
 * 借助 {@link PipeBridge} 把 TCP 转成 LocalDB 命名管道（JDBC 驱动只支持 TCP）；
 * 用 {@link Codec} 生成随机口令；用 {@link Log} 记录重试告警。
 * 上层 Store、{@code Migrator} 与 {@code Cli} 都通过本类取连接。
 *
 * <p><b>典型调用链</b>：启动 → {@link #ensureReady()} 建登录／库 → {@code Migrator.migrate()}
 * → 业务调用 {@link #get()}（内部经 {@link #jdbcUrl()} → {@link PipeBridge#ensure()}）→
 * try-with-resources 使用连接 → close() 由动态代理归还池。
 *
 * <p><b>选型依据（实测）</b>：原课程设计的 T-SQL 深度依赖 SQL Server 特性
 * （USE master / DB_ID / OBJECT_ID / ROWVERSION / DATETIME2(3) / 过滤索引 / SEQUENCE），
 * H2 实测 124 个批处理全部失败，因此本地必须用 SQL Server。
 *
 * <p><b>认证方式</b>：SQL 登录 ft_app。首次启动用 sqlcmd 的可信连接（-E）创建登录、库与用户，
 * 随机口令写入用户私有目录的 db.secret（ACL 收紧到当前用户）。
 * 这样既避免携带 mssql-jdbc_auth 原生 DLL，也避免把口令写进代码。
 */
public final class Db {

    /** 外部命令名集中定义。 */
    private static final String SQLCMD = "sqlcmd";
    private static final String SQLLOCALDB = "sqllocaldb";

    /**
     * 物理连接重试策略：实例重启后管道名会变，失败时清缓存再重试。
     * 实测整机内存紧张时 LocalDB 登录握手可能连续超时数秒，3 次/200ms 不足以兜底，
     * 故提高到 5 次、400ms 递增退避（总等待约 4 秒），覆盖瞬时不可用。
     */
    private static final int MAX_CONNECT_ATTEMPTS = 5;
    private static final long RETRY_BASE_DELAY_MS = 400L;
    /** 探活时 isValid 的等待秒数。 */
    private static final int VALIDATE_TIMEOUT_SECONDS = 2;

    /** JDBC 连接超时（秒／毫秒）：绝不无限挂起，避免页面永久转圈。 */
    private static final int LOGIN_TIMEOUT_SECONDS = 6;
    private static final int SOCKET_TIMEOUT_MS = 30000;

    /** sys.databases / sys.server_principals 计数为 1 表示存在。 */
    private static final String COUNT_ONE = "1";
    /** 外部命令失败时只保留摘要，且截断回显的 SQL 文本。 */
    private static final int MAX_ERROR_LINE_LENGTH = 120;

    private Db() {}

    /**
     * LocalDB 实例名。
     *
     * @return 配置项 db.instance，缺省 MSSQLLocalDB
     */
    public static String instance() { return Config.get("db.instance", "MSSQLLocalDB"); }

    /**
     * 业务数据库名。
     *
     * @return 配置项 db.name，缺省 FreightTracker
     */
    public static String dbName() { return Config.get("db.name", "FreightTracker"); }

    /**
     * 应用登录名。
     *
     * @return 配置项 db.user，缺省 ft_app
     */
    public static String user() { return Config.get("db.user", "ft_app"); }

    /** LocalDB 实例的 sqlcmd 连接串。 */
    public static String sqlcmdServer() { return "(localdb)\\" + instance(); }

    /**
     * JDBC 驱动无法解析 (localdb) 别名（会退化为 DNS 解析并抛 UnknownHostException），
     * 因此必须取 LocalDB 实例的命名管道名，用 pipeName 方式连接。
     * 管道名在每次实例启动后都会变化，所以必须在启动后动态解析。
     */
    private static volatile String cachedPipe;

    /** 清除已缓存的管道名；实例重启后须调用，以便下次重新解析。 */
    public static void invalidatePipe() { cachedPipe = null; }

    /**
     * 获取 LocalDB 命名管道名（带缓存与一次实例自启动重试）。
     *
     * @return 形如 {@code np:\\.\pipe\...} 的管道名
     * @throws Exception 外部命令失败，或实例启动后仍拿不到管道名
     * @sideEffect 首次解析失败时会启动 LocalDB 实例，并填充 {@code cachedPipe}
     */
    public static String pipe() throws Exception {
        String pipeName = cachedPipe;
        if (pipeName != null) return pipeName;
        pipeName = readPipe();
        if (pipeName == null) {
            // 实例可能尚未启动：启动后重试一次
            startInstance();
            pipeName = readPipe();
        }
        if (pipeName == null) throw new IllegalStateException("无法获取 LocalDB 命名管道名，实例是否已启动？");
        cachedPipe = pipeName;
        return pipeName;
    }

    /** 从 sqllocaldb info 输出中解析出管道名；找不到返回 null。 */
    private static String readPipe() throws Exception {
        List<String> lines = run(null, SQLLOCALDB, "info", instance());
        for (String line : lines) {
            int index = line.indexOf("np:");
            if (index >= 0) return line.substring(index + 3).trim();
        }
        return null;
    }

    /**
     * 构造 JDBC 连接串（经 PipeBridge 把 TCP 桥接到命名管道）。
     *
     * @return 完整 JDBC URL
     * @throws Exception 无法取得桥接端口或管道名
     */
    public static String jdbcUrl() throws Exception {
        int port = PipeBridge.ensure();
        return "jdbc:sqlserver://127.0.0.1:" + port
                + ";databaseName=" + dbName()
                + ";encrypt=false;trustServerCertificate=true"
                // loginTimeout / socketTimeout 是「绝不无限挂起」的底线：
                // 实测 LocalDB 新建命名管道连接存在低频、偶发的登录响应延迟
                // （连不经桥接的 sqlcmd 都出现过「用于登录响应中的延迟，无法完成登录过程」），
                // 若不设超时，调用线程会永久卡在 sendLogon，表现为页面一直转圈。
                + ";loginTimeout=" + LOGIN_TIMEOUT_SECONDS + ";socketTimeout=" + SOCKET_TIMEOUT_MS
                + ";applicationName=FreightTracker";
    }

    /* ---------------- 连接池 ----------------
     * 为什么需要池（实测数据）：
     *   - 每次请求都会新建若干条物理连接，而每条连接都要「打开命名管道 + 完整登录」，
     *     正常 ~150ms，偶发会到数秒；一个页面通常要开 5~10 条，页面耗时因此约 2.7s。
     *   - 偶发的登录延迟发生率与「新建连接次数」成正比，池化直接把风险敞口降一个数量级。
     * 安全性依据：
     *   - 全项目连接用法均为 try-with-resources + 标准 JDBC 调用；
     *   - 全项目没有显式事务（无 setAutoCommit/commit/rollback），因此不存在
     *     「归还连接时残留未提交事务」的问题；归还前仍做防御性状态复位。
     * 实现：JDK 动态代理包装物理连接，close() 改为归还池中，对 Store 零侵入。
     */
    private static final int MAX_IDLE = 6;
    private static final long IDLE_TTL_MS = 60_000L;
    private static final long VALIDATE_AFTER_MS = 10_000L;

    private static final java.util.concurrent.ConcurrentLinkedQueue<Idle> POOL =
            new java.util.concurrent.ConcurrentLinkedQueue<Idle>();
    private static final java.util.concurrent.atomic.AtomicInteger POOL_SIZE =
            new java.util.concurrent.atomic.AtomicInteger();

    /** 池中一条空闲连接及其入池时刻。 */
    private static final class Idle {
        final Connection connection;
        final long since;
        Idle(Connection connection, long since) { this.connection = connection; this.since = since; }
    }

    /**
     * 取一条连接（优先复用池内连接）。
     *
     * @return 被代理包装的连接；语义上与普通 Connection 一致
     * @throws Exception db.secret 缺失、连接失败或重试耗尽
     * @sideEffect 从池中取出时减少池计数；新建物理连接失败会清管道缓存
     *
     * <p>用完必须 close()，close() 即归还池。
     */
    public static Connection get() throws Exception {
        String password = Config.dbSecret();
        if (password == null) throw new IllegalStateException("db.secret 缺失，请先执行 Db.ensureReady()");

        Idle idleEntry;
        while ((idleEntry = POOL.poll()) != null) {
            POOL_SIZE.decrementAndGet();
            long idleMillis = System.currentTimeMillis() - idleEntry.since;
            try {
                if (idleMillis > IDLE_TTL_MS) { closeQuietly(idleEntry.connection); continue; }
                // 空闲较久的连接先探活：管道句柄可能已被服务端回收，复用会直接报错
                if (idleMillis > VALIDATE_AFTER_MS && !idleEntry.connection.isValid(VALIDATE_TIMEOUT_SECONDS)) {
                    closeQuietly(idleEntry.connection);
                    continue;
                }
                return wrap(idleEntry.connection);
            } catch (Exception error) {
                closeQuietly(idleEntry.connection);
            }
        }
        return wrap(openWithRetry(password));
    }

    /** 新建物理连接，失败时清管道缓存并重试（实例重启后管道名会变）。 */
    private static Connection openWithRetry(String password) throws Exception {
        Exception last = null;
        for (int attempt = 1; attempt <= MAX_CONNECT_ATTEMPTS; attempt++) {
            try {
                return DriverManager.getConnection(jdbcUrl(), user(), password);
            } catch (Exception error) {
                last = error;
                cachedPipe = null;
                if (attempt < MAX_CONNECT_ATTEMPTS) {
                    Log.warn("数据库连接失败（第 " + attempt + " 次），稍后重试: " + error);
                    // 登录握手超时通常意味着 LocalDB 缓冲池紧张，需要更长恢复时间；
                    // 其他错误（管道名变化等）用基础退避即可。
                    boolean handshakeTimeout = error instanceof java.net.SocketTimeoutException
                            || (error.getMessage() != null && error.getMessage().contains("timed out"));
                    long delay = RETRY_BASE_DELAY_MS * attempt * (handshakeTimeout ? 2L : 1L);
                    Thread.sleep(delay);
                }
            }
        }
        throw last;
    }

    /**
     * 预热连接池：启动后后台建立若干连接放进池，避免首个页面承担全部握手成本。
     *
     * @param count 要预热的连接数
     * @sideEffect 启动一个守护线程；失败时只记日志并提前结束
     */
    public static void prewarm(final int count) {
        Thread thread = new Thread(new Runnable() {
            public void run() {
                for (int index = 0; index < count; index++) {
                    try {
                        get().close();
                    } catch (Exception error) {
                        Log.warn("连接预热失败: " + error);
                        return;
                    }
                }
            }
        }, "ft-db-prewarm");
        thread.setDaemon(true);
        thread.start();
    }

    /** 关闭池内所有连接（进程退出时调用）。 */
    public static void closePool() {
        Idle idleEntry;
        while ((idleEntry = POOL.poll()) != null) {
            POOL_SIZE.decrementAndGet();
            closeQuietly(idleEntry.connection);
        }
    }

    /** 关闭连接并吞掉异常，避免清理动作打断主流程。 */
    private static void closeQuietly(Connection connection) {
        try { connection.close(); } catch (Exception ignore) { }
    }

    /**
     * 用 JDK 动态代理包装物理连接：把 close() 改成归还池，并阻止归还后继续使用。
     *
     * @param physical 底层物理连接
     * @return 代理连接
     */
    private static Connection wrap(final Connection physical) {
        final java.util.concurrent.atomic.AtomicBoolean closed =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        final java.util.concurrent.atomic.AtomicBoolean broken =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        return (Connection) java.lang.reflect.Proxy.newProxyInstance(
                Db.class.getClassLoader(),
                new Class<?>[]{ Connection.class },
                new java.lang.reflect.InvocationHandler() {
                    public Object invoke(Object proxy, java.lang.reflect.Method method, Object[] args)
                            throws Throwable {
                        String name = method.getName();
                        if ("close".equals(name)) {
                            if (closed.compareAndSet(false, true)) release(physical, broken.get());
                            return null;
                        }
                        if ("isClosed".equals(name)) return closed.get() || physical.isClosed();
                        if ("equals".equals(name)) return proxy == args[0];
                        if ("hashCode".equals(name)) return System.identityHashCode(proxy);
                        if ("toString".equals(name)) return "PooledConnection[" + physical + "]";
                        if (closed.get()) {
                            throw new java.sql.SQLException("连接已归还连接池，不能继续使用");
                        }
                        try {
                            return method.invoke(physical, args);
                        } catch (java.lang.reflect.InvocationTargetException error) {
                            Throwable cause = error.getTargetException();
                            // 出现 SQL 异常即视为连接可能已损坏：不再归还池，避免污染后续请求
                            if (cause instanceof java.sql.SQLException) broken.set(true);
                            throw cause;
                        }
                    }
                });
    }

    /** 归还连接：损坏则直接关闭，否则复位状态后放回池；超过上限也直接关闭。 */
    private static void release(Connection connection, boolean broken) {
        if (broken) { closeQuietly(connection); return; }
        try {
            if (!connection.getAutoCommit()) { connection.rollback(); connection.setAutoCommit(true); }
            if (connection.isReadOnly()) connection.setReadOnly(false);
            if (connection.isClosed()) return;
        } catch (Exception error) {
            closeQuietly(connection);
            return;
        }
        if (POOL_SIZE.incrementAndGet() > MAX_IDLE) {
            POOL_SIZE.decrementAndGet();
            closeQuietly(connection);
            return;
        }
        POOL.offer(new Idle(connection, System.currentTimeMillis()));
    }

    /* ---------------- 首次启动引导 ---------------- */

    /**
     * 确保 LocalDB 实例、登录名、数据库与库内用户映射就绪（幂等）。
     *
     * @throws Exception 外部命令失败或配置缺失
     * @sideEffect 可能创建 ft_app 登录、数据库、db.secret 文件及用户映射
     */
    public static synchronized void ensureReady() throws Exception {
        startInstance();
        String secret = Config.dbSecret();
        boolean fresh = false;
        if (secret == null || secret.length() < 24) {
            secret = Codec.b64u(Codec.random(32));
            fresh = true;
        }
        if (fresh || !loginExists()) {
            bootstrapLogin(secret);
            Config.writeDbSecret(secret);
        }
        if (!databaseExists()) {
            bootstrapDatabase();
        } else {
            // 库可能早已存在（例如课程设计阶段创建的库）：必须补齐本应用登录的库内用户映射，
            // 否则 JDBC 会报「Cannot open database ... requested by the login」。
            ensureDbUser();
        }
    }

    /** 启动 LocalDB 实例（幂等）。 */
    private static void startInstance() throws Exception {
        run(null, SQLLOCALDB, "start", instance());
    }

    /** 判断应用登录名是否已存在。 */
    private static boolean loginExists() throws Exception {
        String sql = "SET NOCOUNT ON; SELECT COUNT(*) FROM sys.server_principals WHERE name = N'" + user() + "';";
        return isCountOne(runSqlAsAdmin(sql));
    }

    /** 判断业务数据库是否已存在。 */
    private static boolean databaseExists() throws Exception {
        String sql = "SET NOCOUNT ON; SELECT COUNT(*) FROM sys.databases WHERE name = N'" + dbName() + "';";
        return isCountOne(runSqlAsAdmin(sql));
    }

    /** 创建应用登录名（若不存在），口令由调用方生成并落盘到 db.secret。 */
    private static void bootstrapLogin(String secret) throws Exception {
        String sql =
                "IF NOT EXISTS (SELECT 1 FROM sys.server_principals WHERE name = N'" + user() + "') "
              + "CREATE LOGIN " + user() + " WITH PASSWORD = N'" + secret.replace("'", "''") + "', "
              + "CHECK_POLICY = OFF, CHECK_EXPIRATION = OFF;";
        runSqlAsAdmin(sql);
    }

    /** 创建业务数据库（若不存在），并补齐库内用户映射。 */
    private static void bootstrapDatabase() throws Exception {
        String sql =
                "IF DB_ID(N'" + dbName() + "') IS NULL CREATE DATABASE " + dbName() + " COLLATE Chinese_PRC_CI_AS;";
        runSqlAsAdmin(sql);
        ensureDbUser();
    }

    /** 确保应用登录在该库内有用户映射，并授予 db_owner（迁移脚本需要建 schema / 表 / 视图 / 触发器）。 */
    private static void ensureDbUser() throws Exception {
        String sql =
                "USE " + dbName() + "; "
              + "IF NOT EXISTS (SELECT 1 FROM sys.database_principals WHERE name = N'" + user() + "') "
              + "CREATE USER " + user() + " FOR LOGIN " + user() + "; "
              + "IF NOT EXISTS (SELECT 1 FROM sys.database_role_members rm "
              + "  JOIN sys.database_principals r ON r.principal_id = rm.role_principal_id "
              + "  JOIN sys.database_principals m ON m.principal_id = rm.member_principal_id "
              + "  WHERE r.name = 'db_owner' AND m.name = N'" + user() + "') "
              + "ALTER ROLE db_owner ADD MEMBER " + user() + ";";
        runSqlAsAdmin(sql);
    }

    /**
     * 用 sqlcmd 可信连接（-E）执行引导类 SQL，避免口令出现在命令行参数中。
     *
     * @param sql 待执行的 T-SQL
     * @return 命令的逐行输出（计数查询据此判断对象是否存在）
     * @throws Exception 命令不存在或退出码非 0
     */
    private static List<String> runSqlAsAdmin(String sql) throws Exception {
        return run(null, SQLCMD, "-S", sqlcmdServer(), "-E", "-b", "-W", "-Q", sql);
    }

    /** sys.* 计数查询结果为 1 时返回 true。 */
    private static boolean isCountOne(List<String> lines) {
        for (String line : lines) if (line.trim().equals(COUNT_ONE)) return true;
        return false;
    }

    /* ---------------- 外部命令 ---------------- */

    /**
     * 执行外部命令并收集输出（stdout 与 stderr 合并）。
     *
     * @param workDir 工作目录，null 表示继承当前目录
     * @param cmd     命令及参数，第一个元素为可执行文件名
     * @return 逐行输出（GBK 解码）
     * @throws Exception 命令不存在或退出码非 0
     *
     * <p><b>安全底线</b>：绝不把 argv 拼进异常——sqlcmd 的 -Q 参数可能含明文登录口令，
     * 而异常会被 printStackTrace 落盘到 app.log 并可能弹窗显示。
     */
    public static List<String> run(File workDir, String... cmd) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(cmd);
        if (workDir != null) builder.directory(workDir);
        builder.redirectErrorStream(true);
        Process process = builder.start();
        List<String> lines = new ArrayList<String>();
        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(process.getInputStream(), java.nio.charset.Charset.forName("GBK")))) {
            String line;
            while ((line = reader.readLine()) != null) lines.add(line);
        }
        int exitCode = process.waitFor();
        if (exitCode != 0) {
            // sqlcmd 输出也可能回显 SQL 文本，只保留最后一行摘要且截断
            StringBuilder message = new StringBuilder("外部命令失败: ");
            message.append(cmd.length > 0 ? cmd[0] : "(unknown)");
            message.append(" (exit=").append(exitCode).append(')');
            if (!lines.isEmpty()) {
                String lastLine = lines.get(lines.size() - 1).trim();
                if (lastLine.length() > MAX_ERROR_LINE_LENGTH) {
                    lastLine = lastLine.substring(0, MAX_ERROR_LINE_LENGTH) + "…";
                }
                if (!lastLine.isEmpty()) message.append(" — ").append(lastLine);
            }
            throw new IllegalStateException(message.toString());
        }
        return lines;
    }

    /* ---------------- 小工具 ---------------- */

    /**
     * 执行查询并返回第一列第一行的整数。
     *
     * @param sql SELECT 语句
     * @return 查询值；无结果行时返回 0
     * @throws Exception 连接或执行失败
     */
    public static int queryInt(String sql) throws Exception {
        try (Connection conn = get(); Statement statement = conn.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            return resultSet.next() ? resultSet.getInt(1) : 0;
        }
    }

    /**
     * 通用查询。
     *
     * @param sql SELECT 语句
     * @return 行列表，每行为「列名 -> 值」的有序映射
     * @throws Exception 连接或执行失败
     */
    public static List<java.util.Map<String, Object>> query(String sql) throws Exception {
        List<java.util.Map<String, Object>> rows = new ArrayList<java.util.Map<String, Object>>();
        try (Connection conn = get(); Statement statement = conn.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            java.sql.ResultSetMetaData metaData = resultSet.getMetaData();
            int columnCount = metaData.getColumnCount();
            while (resultSet.next()) {
                java.util.Map<String, Object> row = new java.util.LinkedHashMap<String, Object>();
                for (int columnIndex = 1; columnIndex <= columnCount; columnIndex++) {
                    row.put(metaData.getColumnLabel(columnIndex), resultSet.getObject(columnIndex));
                }
                rows.add(row);
            }
        }
        return rows;
    }

    /**
     * 执行一条不返回结果的 SQL（DDL／DML）。
     *
     * @param sql 待执行语句
     * @throws Exception 连接或执行失败
     */
    public static void exec(String sql) throws Exception {
        try (Connection conn = get(); Statement statement = conn.createStatement()) {
            statement.execute(sql);
        }
    }
}
