import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import ft.app.Config;
import ft.store.customer.CustomerStore;
import ft.db.Db;
import ft.service.core.Bootstrap;
import ft.util.Codec;

/**
 * 本机软件本体压力测试（纯 Java，独立运行）。
 *
 * 安全边界：只访问 127.0.0.1 上的 LocalDB / PipeBridge / 内嵌 Tomcat，
 * 不调用任何外部服务，不连接外部数据库。启动时的自检会拒绝含有外部
 * 服务地址的 classpath / 环境变量。
 *
 * 运行：
 *   javac -cp "build/classes;app/lib/*" -d build/stress-classes tests/LocalStressTest.java
 *   java  -cp "build/stress-classes;build/classes;app/lib/*" LocalStressTest
 *
 * 可选参数（系统属性）：
 *   -Dstress.threads=16      并发线程数（默认 16）
 *   -Dstress.dbIters=40      阶段A 每线程查询次数
 *   -Dstress.httpIters=20    阶段B /health 每线程请求次数
 *   -Dstress.base=http://127.0.0.1:8765
 */
public final class LocalStressTest {

    private static final String[] FORBIDDEN_HOSTS = {
            "www.example.com", "sql.example.com"
    };
    private static final String BASE = System.getProperty("stress.base", "http://127.0.0.1:8765");
    private static final int THREADS = prop("stress.threads", 16);
    private static final int DB_ITERS = prop("stress.dbIters", 40);
    private static final int HTTP_ITERS = prop("stress.httpIters", 20);
    private static String companyId;
    private static int failedStages = 0;

    private LocalStressTest() {}

    public static void main(String[] args) {
        try {
            guardCloud();
            Config.init();
            companyId = Config.get("company.id", Bootstrap.DEFAULT_COMPANY_ID);
            Db.ensureReady();
            System.out.println("========== FreightTracker 本机压力测试（纯本地，不访问外部服务） ==========");
            System.out.println("线程数=" + THREADS + "  查询/线程=" + DB_ITERS
                    + "  HTTP/线程=" + HTTP_ITERS + "  目标=" + BASE);
            stageA();
            stageB();
            stageC();
            stageD();
            System.out.println("========== 汇总: " + (failedStages == 0 ? "全部 PASS" : ("FAIL 阶段数=" + failedStages)) + " ==========");
        } catch (Throwable t) {
            t.printStackTrace();
            System.out.println("========== 汇总: FAIL（测试自身异常） ==========");
        } finally {
            Db.closePool();
        }
        System.exit(failedStages == 0 ? 0 : 1);
    }

    /* ============================ 阶段 A ============================ */

    private static void stageA() {
        Stats stats = new Stats();
        final AtomicInteger retries = new AtomicInteger();
        boolean badIsolated = false;
        boolean afterBadOk = false;
        boolean timeout = false;
        String err = "";
        try {
            Db.queryInt("SELECT 1"); // 预热
        } catch (Exception e) {
            err = "预热失败: " + e.getMessage();
        }

        // 坏连接不归还验证：制造一次 SQL 异常后，紧接着取新连接查询应正常。
        try (Connection c = Db.get(); Statement st = c.createStatement()) {
            st.executeQuery("SELECT * FROM ft_stress_nonexistent_table");
        } catch (SQLException expected) {
            badIsolated = true;
        } catch (Exception e) {
            err = "坏连接探测异常: " + e.getMessage();
        }
        try {
            afterBadOk = queryIntRetry("SELECT 1", 3, retries) == 1;
        } catch (Exception ignore) { }

        final CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        List<Future<?>> futures = new ArrayList<Future<?>>();
        for (int t = 0; t < THREADS; t++) {
            futures.add(pool.submit(new Callable<Void>() {
                public Void call() throws Exception {
                    start.await();
                    for (int i = 0; i < DB_ITERS; i++) {
                        long t0 = System.nanoTime();
                        boolean ok = false;
                        try {
                            int v = queryIntRetry((i % 2 == 0)
                                    ? "SELECT 1" : "SELECT COUNT(*) FROM core.customers", 3, retries);
                            ok = v >= 0;
                        } catch (Exception e) {
                            ok = false;
                        }
                        stats.add(elapsedMs(t0), ok);
                    }
                    return null;
                }
            }));
        }
        long t0 = System.currentTimeMillis();
        start.countDown();
        try {
            for (Future<?> f : futures) f.get(120, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            timeout = true;
            err = "线程在 120 秒内未全部结束（疑似死锁）";
        } catch (Exception e) {
            err = "线程执行异常: " + e.getMessage();
        }
        pool.shutdownNow();
        long elapsed = System.currentTimeMillis() - t0;

        int pooled = -1;
        int counter = -1;
        boolean allValid = false;
        try {
            Field pf = Db.class.getDeclaredField("POOL");
            pf.setAccessible(true);
            Field sf = Db.class.getDeclaredField("POOL_SIZE");
            sf.setAccessible(true);
            java.util.Collection<?> queue = (java.util.Collection<?>) pf.get(null);
            pooled = queue.size();
            counter = ((AtomicInteger) sf.get(null)).get();
            allValid = true;
            for (Object idle : queue) {
                // 兼容字段重命名：早期为 c，代码质量整改后为 connection
                Field cf = null;
                try { cf = idle.getClass().getDeclaredField("connection"); }
                catch (NoSuchFieldException ignore) { cf = idle.getClass().getDeclaredField("c"); }
                cf.setAccessible(true);
                Connection pooledConn = (Connection) cf.get(idle);
                if (!pooledConn.isValid(2)) allValid = false;
            }
        } catch (Exception e) {
            err += " 连接池状态读取失败: " + e.getMessage();
        }
        boolean poolOk = pooled >= 0 && pooled == counter && pooled <= 6 && allValid;
        long expected = (long) THREADS * DB_ITERS;
        boolean pass = stats.failure == 0 && stats.success == expected
                && badIsolated && afterBadOk && poolOk && !timeout && err.isEmpty();
        report("阶段A 数据库连接池并发", "A", pass,
                "总操作数: " + stats.success + " 成功 / " + stats.failure + " 失败（期望 " + expected + "）"
                        + "  瞬时重试: " + retries.get(),
                "耗时: " + elapsed + " ms  QPS: " + fmt(stats.qps(elapsed))
                        + "  平均: " + fmt(stats.avg()) + " ms  P95: " + stats.p95() + " ms  最大: " + stats.max() + " ms",
                "连接池: 池内 " + pooled + " 条 / 计数 " + counter + " 条（上限 6），有效性=" + allValid,
                "坏连接隔离: " + (badIsolated && afterBadOk ? "SQL 异常后新连接查询正常" : "未通过")
                        + "；死锁: " + (timeout ? "疑似" : "无"),
                err.isEmpty() ? "无异常" : ("异常: " + err));
    }

    /* ============================ 阶段 B ============================ */

    private static void stageB() {
        Stats health = new Stats();
        Stats session = new Stats();
        final AtomicInteger healthRetries = new AtomicInteger();
        final AtomicInteger sessionRetries = new AtomicInteger();
        String err = "";
        try {
            httpRetry("GET", BASE + "/health", null, null, 3, healthRetries, "\"db\":1"); // 预热
        } catch (Exception e) {
            err = "预热失败: " + e.getMessage();
        }

        final CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        List<Future<?>> futures = new ArrayList<Future<?>>();
        for (int t = 0; t < THREADS; t++) {
            futures.add(pool.submit(new Callable<Void>() {
                public Void call() throws Exception {
                    start.await();
                    for (int i = 0; i < HTTP_ITERS; i++) {
                        long t0 = System.nanoTime();
                        boolean ok = false;
                        try {
                            HttpResult r = httpRetry("GET", BASE + "/health", null, null, 3,
                                    healthRetries, "\"db\":1");
                            ok = r.code == 200 && r.body.contains("\"db\":1");
                        } catch (Exception ignore) { }
                        health.add(elapsedMs(t0), ok);
                    }
                    return null;
                }
            }));
        }
        long t0 = System.currentTimeMillis();
        start.countDown();
        for (Future<?> f : futures) waitFuture(f);
        pool.shutdownNow();
        long elapsed = System.currentTimeMillis() - t0;

        String cookie = null;
        String sessionNote = "跳过（无可用测试账号）";
        String pwd = adminPassword();
        if (pwd != null && !pwd.isEmpty()) {
            try {
                String form = "username=" + URLEncoder.encode("admin", "UTF-8")
                        + "&password=" + URLEncoder.encode(pwd, "UTF-8");
                HttpResult login = http("POST", BASE + "/api/desktop?op=login", form, null);
                if (login.code == 200 && login.body.contains("\"ok\":true")) {
                    cookie = jsessionId(login.setCookie);
                }
                if (cookie == null) sessionNote = "登录未成功（HTTP " + login.code + "），跳过 Session 接口压测";
            } catch (Exception e) {
                sessionNote = "登录异常（" + e.getMessage() + "），跳过 Session 接口压测";
            }
        }
        if (cookie != null) {
            final String ck = cookie;
            final String[] ops = { "dashboard", "customer_list", "contact_list" };
            final int perThread = 3;
            ExecutorService sp = Executors.newFixedThreadPool(THREADS);
            List<Future<?>> sf = new ArrayList<Future<?>>();
            for (int t = 0; t < THREADS; t++) {
                final int tid = t;
                sf.add(sp.submit(new Callable<Void>() {
                    public Void call() throws Exception {
                        for (int i = 0; i < perThread; i++) {
                            String op = ops[(tid + i) % ops.length];
                            long t1 = System.nanoTime();
                            boolean ok = false;
                            try {
                                HttpResult r = httpRetry("GET",
                                        BASE + "/api/desktop?op=" + op + "&limit=20", null, ck, 3,
                                        sessionRetries, "\"ok\":true");
                                ok = r.code == 200 && r.body.contains("\"ok\":true");
                            } catch (Exception ignore) { }
                            session.add(elapsedMs(t1), ok);
                        }
                        return null;
                    }
                }));
            }
            for (Future<?> f : sf) waitFuture(f);
            sp.shutdownNow();
            sessionNote = "已登录，压测 dashboard/customer_list/contact_list（只读）";
        }

        long expected = (long) THREADS * HTTP_ITERS;
        boolean sessionOk = cookie == null || (session.failure == 0
                && session.success == (long) THREADS * 3);
        boolean pass = health.failure == 0 && health.success == expected && sessionOk && err.isEmpty();
        report("阶段B Servlet 层并发", "B", pass,
                "/health: " + health.success + " 成功 / " + health.failure + " 失败（期望 " + expected
                        + "）  瞬时重试: " + healthRetries.get(),
                "/health QPS: " + fmt(health.qps(elapsed)) + "  平均: " + fmt(health.avg())
                        + " ms  P95: " + health.p95() + " ms  最大: " + health.max() + " ms",
                "Session: " + sessionNote,
                "Session 读接口: " + session.success + " 成功 / " + session.failure + " 失败"
                        + "  瞬时重试: " + sessionRetries.get(),
                err.isEmpty() ? "无异常" : ("异常: " + err));
    }

    /* ============================ 阶段 C ============================ */

    private static void stageC() {
        String id = null;
        String err = "";
        AtomicInteger success = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();
        String code = "STRESSC-" + Codec.randomHex(6).toUpperCase(Locale.ROOT);
        try {
            Map<String, String> f = baseFields(code, "压测客户-乐观锁");
            id = CustomerStore.insert(companyId, f, null);
            Map<String, Object> before = CustomerStore.find(id);
            final long rv = (Long) before.get("row_version");
            final Map<String, String> fields = fieldsFrom(before);
            final String target = id;

            final CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(THREADS);
            List<Future<?>> futures = new ArrayList<Future<?>>();
            for (int t = 0; t < THREADS; t++) {
                final int tid = t;
                futures.add(pool.submit(new Callable<Void>() {
                    public Void call() throws Exception {
                        start.await();
                        Map<String, String> uf = new LinkedHashMap<String, String>(fields);
                        uf.put("name", "压测并发更新-" + tid);
                        uf.put("remark", "stress-c-" + tid);
                        try {
                            if (CustomerStore.update(target, uf, rv, null)) success.incrementAndGet();
                        } catch (Exception e) {
                            errors.incrementAndGet();
                        }
                        return null;
                    }
                }));
            }
            start.countDown();
            for (Future<?> fu : futures) waitFuture(fu);
            pool.shutdownNow();

            Map<String, Object> after = CustomerStore.find(id);
            long rvAfter = after == null ? -1 : (Long) after.get("row_version");
            boolean changed = rvAfter != rv;
            boolean codeKept = after != null && code.equals(after.get("code"));
            boolean nameOk = after != null
                    && String.valueOf(after.get("name")).startsWith("压测并发更新-");
            int rows = Db.queryInt("SELECT COUNT(*) FROM core.customers WHERE id='" + id + "'");
            CustomerStore.softDelete(id, null);
            boolean cleaned = CustomerStore.find(id) == null;
            boolean pass = success.get() == 1 && errors.get() == 0 && changed && codeKept
                    && nameOk && rows == 1 && cleaned;
            report("阶段C 写操作并发与乐观锁", "C", pass,
                    "并发线程=" + THREADS + "  成功更新=" + success.get()
                            + "  冲突拒绝=" + (THREADS - success.get()) + "  异常=" + errors.get(),
                    "版本: " + rv + " -> " + rvAfter + "  编号未变=" + codeKept
                            + "  记录数=" + rows + "（期望 1）",
                    "清理: 软删除=" + cleaned + "  测试客户=" + code);
        } catch (Throwable t) {
            err = String.valueOf(t);
            if (id != null) {
                try { CustomerStore.softDelete(id, null); } catch (Exception ignore) { }
            }
            report("阶段C 写操作并发与乐观锁", "C", false, "异常: " + err);
        }
    }

    /* ============================ 阶段 D ============================ */

    private static void stageD() {
        String err = "";
        int n = Math.max(8, THREADS * 2);
        final List<String> ids = Collections.synchronizedList(new ArrayList<String>());
        AtomicInteger success = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();
        String prefix = "STRESSD-" + Codec.randomHex(4).toUpperCase(Locale.ROOT) + "-";
        try {
            ExecutorService pool = Executors.newFixedThreadPool(THREADS);
            List<Future<?>> futures = new ArrayList<Future<?>>();
            for (int i = 0; i < n; i++) {
                final int idx = i;
                futures.add(pool.submit(new Callable<Void>() {
                    public Void call() throws Exception {
                        try {
                            Map<String, String> f = baseFields(prefix + idx, "压测客户-并发新增" + idx);
                            String id = CustomerStore.insert(companyId, f, null);
                            ids.add(id);
                            success.incrementAndGet();
                        } catch (Exception e) {
                            errors.incrementAndGet();
                        }
                        return null;
                    }
                }));
            }
            for (Future<?> f : futures) waitFuture(f);
            pool.shutdownNow();

            String in = inClause(ids);
            int distinctIds = Db.queryInt("SELECT COUNT(DISTINCT id) FROM core.customers WHERE id IN (" + in + ")");
            int distinctCodes = Db.queryInt("SELECT COUNT(DISTINCT code) FROM core.customers WHERE id IN (" + in + ")");
            int active = Db.queryInt("SELECT COUNT(*) FROM core.customers WHERE id IN (" + in + ") AND deleted_at IS NULL");
            int uniqueIds = new java.util.HashSet<String>(ids).size();
            int softDeleted = 0;
            for (String id : ids) if (CustomerStore.softDelete(id, null)) softDeleted++;
            int remaining = Db.queryInt("SELECT COUNT(*) FROM core.customers WHERE id IN (" + in + ") AND deleted_at IS NULL");
            boolean pass = success.get() == n && errors.get() == 0 && uniqueIds == n
                    && distinctIds == n && distinctCodes == n && active == n
                    && softDeleted == n && remaining == 0;
            report("阶段D 事务与数据一致性", "D", pass,
                    "并发新增=" + n + "  成功=" + success.get() + "  失败=" + errors.get(),
                    "ID 唯一数=" + distinctIds + "/" + n + "（本地集合去重=" + uniqueIds + "）"
                            + "  编号唯一数=" + distinctCodes + "/" + n,
                    "活跃记录=" + active + "  软删除清理=" + softDeleted + "/" + n
                            + "  残留活跃=" + remaining,
                    "无重复编号脏数据=" + (distinctCodes == n));
        } catch (Throwable t) {
            err = String.valueOf(t);
            for (String id : ids) {
                try { CustomerStore.softDelete(id, null); } catch (Exception ignore) { }
            }
            report("阶段D 事务与数据一致性", "D", false, "异常: " + err);
        }
    }

    /* ============================ 工具 ============================ */

    private static void guardCloud() {
        String cp = System.getProperty("java.class.path", "");
        for (String host : FORBIDDEN_HOSTS) {
            if (cp.toLowerCase(Locale.ROOT).contains(host)) {
                throw new IllegalStateException("安全边界违规：classpath 含外部服务地址 " + host);
            }
            for (Map.Entry<String, String> e : System.getenv().entrySet()) {
                String v = e.getValue();
                if (v != null && v.toLowerCase(Locale.ROOT).contains(host)) {
                    throw new IllegalStateException("安全边界违规：环境变量 " + e.getKey() + " 含外部服务地址 " + host);
                }
            }
        }
    }

    private static Map<String, String> baseFields(String code, String name) {
        Map<String, String> f = new LinkedHashMap<String, String>();
        f.put("code", code);
        f.put("name", name);
        f.put("short_name", "压测");
        f.put("status", "potential");
        f.put("settle_type", "月结");
        f.put("address", "本机压测地址");
        f.put("country_code", "CN");
        f.put("remark", "LocalStressTest");
        return f;
    }

    private static Map<String, String> fieldsFrom(Map<String, Object> row) {
        Map<String, String> f = new LinkedHashMap<String, String>();
        String[] keys = { "code", "name", "short_name", "tax_no", "status", "settle_type",
                "address", "country_code", "remark" };
        for (String k : keys) {
            Object v = row.get(k);
            f.put(k, v == null ? null : String.valueOf(v));
        }
        return f;
    }

    private static String inClause(List<String> ids) {
        StringBuilder sb = new StringBuilder();
        for (String id : ids) {
            if (sb.length() > 0) sb.append(',');
            sb.append('\'').append(id).append('\'');
        }
        return sb.length() == 0 ? "''" : sb.toString();
    }

    private static String adminPassword() {
        try {
            java.nio.file.Path p = Paths.get(Config.home().getAbsolutePath(), "initial-admin.txt");
            if (!Files.exists(p)) return null;
            for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
                String s = line.trim();
                if (s.startsWith("口令")) {
                    int i = s.indexOf(':');
                    if (i >= 0) return s.substring(i + 1).trim();
                }
            }
        } catch (Exception ignore) { }
        return null;
    }

    private static String jsessionId(String cookie) {
        if (cookie == null) return null;
        for (String part : cookie.split(";")) {
            String s = part.trim();
            if (s.regionMatches(true, 0, "JSESSIONID=", 0, 11)) return s;
        }
        return null;
    }

    /** HTTP 层重试：LocalDB 命名管道瞬时握手失败会让 Servlet 返回 500，测试侧重试后判定最终结果。 */
    private static HttpResult httpRetry(String method, String url, String body, String cookie,
                                        int attempts, AtomicInteger retries, String expect) throws Exception {
        Exception last = null;
        for (int i = 1; i <= attempts; i++) {
            try {
                HttpResult r = http(method, url, body, cookie);
                if (r.code == 200 && (expect == null || r.body.contains(expect))) return r;
                last = new IllegalStateException("HTTP " + r.code + ": "
                        + r.body.substring(0, Math.min(120, r.body.length())));
            } catch (Exception e) {
                last = e;
            }
            if (i < attempts) {
                retries.incrementAndGet();
                try { Thread.sleep(40L * i); } catch (InterruptedException ignore) { }
            }
        }
        throw last;
    }

    private static HttpResult http(String method, String url, String body, String cookie) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(5000);
        c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(false);
        if (cookie != null) c.setRequestProperty("Cookie", cookie);
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            byte[] b = body.getBytes("UTF-8");
            c.setFixedLengthStreamingMode(b.length);
            OutputStream out = c.getOutputStream();
            try { out.write(b); } finally { out.close(); }
        }
        int code = c.getResponseCode();
        String setCookie = c.getHeaderField("Set-Cookie");
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        StringBuilder sb = new StringBuilder();
        if (in != null) {
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            try {
                String line;
                while ((line = r.readLine()) != null && sb.length() < 65536) sb.append(line);
            } finally { r.close(); }
        }
        c.disconnect();
        return new HttpResult(code, sb.toString(), setCookie);
    }

    private static final class HttpResult {
        final int code;
        final String body;
        final String setCookie;
        HttpResult(int code, String body, String setCookie) {
            this.code = code; this.body = body; this.setCookie = setCookie;
        }
    }

    private static void waitFuture(Future<?> f) {
        try {
            f.get(120, TimeUnit.SECONDS);
        } catch (Exception e) {
            System.out.println("  WARN 线程等待异常: " + e.getMessage());
        }
    }

    private static long elapsedMs(long t0) {
        return (System.nanoTime() - t0) / 1_000_000L;
    }

    private static int prop(String key, int def) {
        try {
            int v = Integer.parseInt(System.getProperty(key, String.valueOf(def)));
            return v > 0 ? v : def;
        } catch (Exception e) {
            return def;
        }
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static void report(String stage, String code, boolean pass, String... lines) {
        System.out.println("=== " + stage + " ===");
        for (String line : lines) System.out.println("  " + line);
        // 末行只用 ASCII 代码，避免不同终端的中文编码差异影响 PASS/FAIL 判定。
        System.out.println("  " + (pass ? "[PASS]" : "[FAIL]") + " Stage " + code);
        if (!pass) failedStages++;
    }

    /** 本地命名管道偶发握手失败时重试；重试只发生在测试侧，不修改生产代码。 */
    private static int queryIntRetry(String sql, int attempts, AtomicInteger retries) throws Exception {
        Exception last = null;
        for (int i = 1; i <= attempts; i++) {
            try {
                return Db.queryInt(sql);
            } catch (Exception e) {
                last = e;
                if (i < attempts) {
                    retries.incrementAndGet();
                    try { Thread.sleep(30L * i); } catch (InterruptedException ignore) { }
                }
            }
        }
        throw last;
    }

    private static final class Stats {
        long success;
        long failure;
        private final List<Long> latencies = Collections.synchronizedList(new ArrayList<Long>());

        synchronized void add(long ms, boolean ok) {
            if (ok) success++; else failure++;
            latencies.add(ms);
        }

        double avg() {
            if (latencies.isEmpty()) return 0;
            long sum = 0;
            for (long v : latencies) sum += v;
            return (double) sum / latencies.size();
        }

        long p95() {
            if (latencies.isEmpty()) return 0;
            List<Long> copy = new ArrayList<Long>(latencies);
            Collections.sort(copy);
            int idx = (int) Math.ceil(copy.size() * 0.95) - 1;
            return copy.get(Math.max(0, Math.min(idx, copy.size() - 1)));
        }

        long max() {
            long m = 0;
            for (long v : latencies) if (v > m) m = v;
            return m;
        }

        double qps(long elapsedMs) {
            return success * 1000.0 / Math.max(1L, elapsedMs);
        }
    }
}
