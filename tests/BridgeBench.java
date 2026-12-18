import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import ft.db.Db;
import ft.db.PipeBridge;

/**
 * 桥接器压测台（开发期工具，不进安装包）。
 *
 * 目的：用可重复的量化指标验证 PipeBridge 是否可靠，而不是靠"页面偶尔能打开"判断。
 *
 * 关键点：
 *   - JDBC 侧必须设置 loginTimeout / socketTimeout，否则桥接器一旦丢响应，
 *     调用线程会永久挂起（实测：POST /customers 119 秒、GET /customers 连续 60 秒超时）。
 *   - 分别统计「顺序」与「并发」两种场景：顺序场景暴露单连接握手丢失，
 *     并发场景暴露同一 position 上读写冲突、管道实例争用等问题。
 *
 * 用法：
 *   java -cp "build/classes;app/lib/*" BridgeBench [顺序次数] [并发数] [每连接查询数]
 */
public class BridgeBench {

    static String url(int port, int loginTimeoutSec, int socketTimeoutMs) {
        return "jdbc:sqlserver://127.0.0.1:" + port
                + ";databaseName=" + Db.dbName()
                + ";encrypt=false;trustServerCertificate=true"
                + ";loginTimeout=" + loginTimeoutSec
                + ";socketTimeout=" + socketTimeoutMs
                + ";applicationName=BridgeBench";
    }

    static long queryOnce(Connection c) throws Exception {
        long t0 = System.nanoTime();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT 1")) {
            rs.next();
        }
        return (System.nanoTime() - t0) / 1_000_000L;
    }

    public static void main(String[] args) throws Exception {
        int seq = args.length > 0 ? Integer.parseInt(args[0]) : 30;
        int par = args.length > 1 ? Integer.parseInt(args[1]) : 8;
        int perConn = args.length > 2 ? Integer.parseInt(args[2]) : 3;
        // 第 4 个参数：先建立并保持 N 条空闲连接（不关闭），用于复现应用里
        // 「已有若干空闲连接时，新连接登录阶段挂起」的现象。
        int hold = args.length > 3 ? Integer.parseInt(args[3]) : 0;

        ft.app.Config.init();
        // 第 5 个参数传 skip 时跳过 Db.ensureReady()：它要调 sqlcmd，
        // 在整机内存紧张时 sqlcmd 自身会预登录超时，反而掩盖了被测对象。
        boolean skipEnsure = args.length > 4 && "skip".equalsIgnoreCase(args[4]);
        if (!skipEnsure) Db.ensureReady();
        int port = PipeBridge.ensure();
        String u = url(port, 8, 8000);
        System.out.println("pipe = " + Db.pipe());
        System.out.println("port = " + port);
        System.out.println("url  = " + u);
        System.out.println();

        List<Connection> held = new ArrayList<Connection>();
        if (hold > 0) {
            System.out.println("== 阶段 0：建立并保持 " + hold + " 条空闲连接 ==");
            for (int i = 1; i <= hold; i++) {
                long t0 = System.nanoTime();
                Connection c = DriverManager.getConnection(u, Db.user(), ft.app.Config.dbSecret());
                held.add(c);
                System.out.printf("  hold #%02d 建立=%dms%n", i, (System.nanoTime() - t0) / 1_000_000L);
            }
            System.out.println();
        }

        /* ---------------- 阶段 1：顺序连接 ---------------- */
        System.out.println("== 阶段 1：顺序连接 x" + seq + " ==");
        int ok = 0, bad = 0;
        List<Long> openMs = new ArrayList<Long>();
        List<Long> queryMs = new ArrayList<Long>();
        List<String> errors = new ArrayList<String>();
        for (int i = 1; i <= seq; i++) {
            long t0 = System.nanoTime();
            try (Connection c = DriverManager.getConnection(u, Db.user(), ft.app.Config.dbSecret())) {
                long open = (System.nanoTime() - t0) / 1_000_000L;
                openMs.add(open);
                long q = 0;
                for (int k = 0; k < perConn; k++) q += queryOnce(c);
                queryMs.add(q / perConn);
                ok++;
                if (i <= 5 || i % 10 == 0) {
                    System.out.printf("  #%02d 建立=%dms 查询均值=%dms%n", i, open, q / perConn);
                }
            } catch (Exception e) {
                bad++;
                String msg = e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage());
                if (errors.size() < 5) errors.add(msg);
                System.out.printf("  #%02d 失败 after %dms -> %s%n", i,
                        (System.nanoTime() - t0) / 1_000_000L, msg);
            }
        }
        report("顺序", ok, bad, openMs, queryMs, errors);

        /* ---------------- 阶段 2：并发连接 ---------------- */
        System.out.println("== 阶段 2：并发连接 x" + par + "（每连接 " + perConn + " 次查询）==");
        final AtomicInteger pOk = new AtomicInteger();
        final AtomicInteger pBad = new AtomicInteger();
        final List<Long> pOpen = Collections.synchronizedList(new ArrayList<Long>());
        final List<String> pErr = Collections.synchronizedList(new ArrayList<String>());
        final CountDownLatch start = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(par);
        final String fu = u;
        for (int i = 0; i < par; i++) {
            final int id = i + 1;
            Thread t = new Thread(new Runnable() {
                public void run() {
                    try {
                        start.await();
                        long t0 = System.nanoTime();
                        try (Connection c = DriverManager.getConnection(fu, Db.user(), ft.app.Config.dbSecret())) {
                            pOpen.add((System.nanoTime() - t0) / 1_000_000L);
                            for (int k = 0; k < perConn; k++) queryOnce(c);
                            pOk.incrementAndGet();
                        } catch (Exception e) {
                            pBad.incrementAndGet();
                            if (pErr.size() < 5) {
                                pErr.add(e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()));
                            }
                        }
                    } catch (Exception ignore) {
                    } finally {
                        done.countDown();
                    }
                }
            }, "bench-" + id);
            t.setDaemon(true);
            t.start();
        }
        long t0 = System.nanoTime();
        start.countDown();
        done.await();
        long wall = (System.nanoTime() - t0) / 1_000_000L;
        System.out.println("  并发总耗时 = " + wall + "ms");
        report("并发", pOk.get(), pBad.get(), pOpen, new ArrayList<Long>(), pErr);

        int totalBad = bad + pBad.get();

        /* ---------------- 阶段 3：连接池复用（走 Db.get()） ---------------- */
        System.out.println("== 阶段 3：连接池复用 x" + seq + "（Db.get()）==");
        int poolOk = 0, poolBad = 0;
        List<Long> poolMs = new ArrayList<Long>();
        List<String> poolErr = new ArrayList<String>();
        for (int i = 1; i <= seq; i++) {
            long p0 = System.nanoTime();
            try (Connection c = Db.get()) {
                poolMs.add((System.nanoTime() - p0) / 1_000_000L);
                for (int k = 0; k < perConn; k++) queryOnce(c);
                poolOk++;
            } catch (Exception e) {
                poolBad++;
                if (poolErr.size() < 5) {
                    poolErr.add(e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()));
                }
            }
        }
        report("池化", poolOk, poolBad, poolMs, new ArrayList<Long>(), poolErr);
        totalBad += poolBad;

        // 归还后的连接必须不可再用，否则会出现「两个请求共用一条物理连接」的串号事故
        boolean guardOk = false;
        try (Connection c = Db.get()) {
            c.close();
            try {
                c.createStatement();
            } catch (java.sql.SQLException expected) {
                guardOk = true;
            }
        }
        System.out.println("  [池化] 归还后复用被拒绝: " + (guardOk ? "是" : "否"));
        if (!guardOk) totalBad++;

        System.out.println();
        for (Connection c : held) {
            try { c.close(); } catch (Exception ignore) { }
        }
        Db.closePool();
        System.out.println(totalBad == 0 ? "==== 结论: 全部成功 ====" : "==== 结论: 存在失败 " + totalBad + " 次 ====");
        System.out.flush();
        System.err.flush();
        System.exit(totalBad == 0 ? 0 : 1);
    }

    static void report(String tag, int ok, int bad, List<Long> openMs, List<Long> queryMs, List<String> errors) {
        System.out.printf("  [%s] 成功=%d 失败=%d%n", tag, ok, bad);
        if (!openMs.isEmpty()) {
            List<Long> s = new ArrayList<Long>(openMs);
            Collections.sort(s);
            System.out.printf("  [%s] 建立连接 ms: min=%d p50=%d p90=%d max=%d%n",
                    tag, s.get(0), s.get(s.size() / 2), s.get((int) (s.size() * 0.9) - 1 < 0 ? 0 : (int) (s.size() * 0.9) - 1), s.get(s.size() - 1));
        }
        if (!queryMs.isEmpty()) {
            List<Long> s = new ArrayList<Long>(queryMs);
            Collections.sort(s);
            System.out.printf("  [%s] 单次查询 ms: min=%d p50=%d max=%d%n",
                    tag, s.get(0), s.get(s.size() / 2), s.get(s.size() - 1));
        }
        for (String e : errors) System.out.println("  [" + tag + "] 错误样本: " + e);
        System.out.println();
    }
}
