package ft.app;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;

/**
 * 运行日志：打包为 GUI 程序后没有控制台窗口，标准输出必须落文件，便于排查问题。
 *
 * <p><b>职责</b>：在启动最早阶段接管 System.out／System.err，把输出同时写到原控制台与
 * {@code %APPDATA%\FreightTracker\logs\app.log}；超过 5 MB 自动滚动为 app.log.1。
 *
 * <p><b>与其他类的关系</b>：{@link Config} 初始化失败时也要留下日志，因此本类独立解析主目录，
 * 只复用 {@link Config#APP_NAME} 与 {@link Config#restrict(File)}，不依赖 {@code Config.home()}；
 * 启动入口应在调用 Config.init() 之前先调用 {@link #init()}。
 *
 * <p><b>典型调用链</b>：程序入口 → {@link #init()}（安装 Tee 流）→ 各模块用
 * {@code System.out.println} 自动落盘 → 异常路径调用 {@link #warn(String)} →
 * 需要展示日志路径时调用 {@link #file()}。
 */
public final class Log {

    /** 日志目录与文件名。 */
    private static final String LOG_DIR = "logs";
    private static final String LOG_FILE = "app.log";
    private static final String ROLLED_LOG_FILE = "app.log.1";
    /** 单个日志文件上限：超过后滚动。 */
    private static final long MAX_LOG_BYTES = 5L * 1024 * 1024;
    /** 日志编码与警告前缀。 */
    private static final String ENCODING = "UTF-8";
    private static final String WARN_PREFIX = "[warn] ";
    /** 主目录系统属性名（与 Config 保持一致，但此处不能依赖 Config）。 */
    private static final String HOME_PROPERTY = "ft.home";

    private static File file;

    private Log() {}

    /**
     * 安装日志流（只在启动早期调用一次）。
     *
     * <p>做什么：解析日志目录、必要时滚动旧日志、收紧日志文件 ACL，
     * 然后把 System.out／System.err 各接上一路 Tee 流。
     *
     * @throws 不向外抛出异常：日志初始化失败不影响启动，仅退化为原控制台输出
     * @sideEffect 替换全局 System.out／System.err，并创建或覆盖 logs 目录下的日志文件
     *
     * <p>必须能在 Config 之前初始化：Config 自身初始化失败时也要留下日志。
     * 因此这里独立解析主目录，不依赖 Config.home()。
     */
    public static void init() {
        try {
            File logDir = new File(resolveHome(), LOG_DIR);
            if (!logDir.exists() && !logDir.mkdirs()) return;
            File logFile = new File(logDir, LOG_FILE);
            if (logFile.exists() && logFile.length() > MAX_LOG_BYTES) {
                File rolledFile = new File(logDir, ROLLED_LOG_FILE);
                if (rolledFile.exists() && !rolledFile.delete()) { /* 忽略 */ }
                if (!logFile.renameTo(rolledFile)) { /* 忽略 */ }
            }
            // 日志文件含操作路径与用户信息，收紧 ACL 到当前用户。
            if (!logFile.exists()) {
                try { logFile.createNewFile(); } catch (Exception ignore) { }
            }
            Config.restrict(logFile);
            final PrintStream fileStream = new PrintStream(new FileOutputStream(logFile, true), true, ENCODING);
            PrintStream originalOut = System.out;
            PrintStream originalErr = System.err;
            System.setOut(new PrintStream(new Tee(originalOut, fileStream), true, ENCODING));
            System.setErr(new PrintStream(new Tee(originalErr, fileStream), true, ENCODING));
            Log.file = logFile;
        } catch (Exception ignore) {
            // 日志初始化失败不影响启动
        }
    }

    /** 日志文件路径（供错误对话框提示）；未初始化成功时返回 null。 */
    public static File file() { return file; }

    /**
     * 输出一行警告。
     *
     * @param msg 警告文本，可能含路径或异常摘要；调用方有责任避免写入口令等敏感信息
     * @return 无返回值
     * @throws 无
     * @sideEffect 写 System.err；若 init() 已安装 Tee，则同时写入日志文件
     *
     * <p>init() 已把 System.err 接到日志文件，因此这里直接写 stderr 即可同时落两处；
     * 未初始化时也安全（退化为仅控制台）。
     */
    public static void warn(String msg) {
        System.err.println(WARN_PREFIX + msg);
    }

    /** 独立解析主目录：优先 -Dft.home，其次 %APPDATA%，最后用户主目录。 */
    private static File resolveHome() {
        String homePath = System.getProperty(HOME_PROPERTY);
        if (homePath == null || homePath.isEmpty()) {
            String appData = System.getenv("APPDATA");
            if (appData == null || appData.isEmpty()) appData = System.getProperty("user.home");
            homePath = appData + File.separator + Config.APP_NAME;
        }
        return new File(homePath);
    }

    /**
     * 把同一字节流同时转发到两路输出（原控制台与日志文件）。
     * close() 只刷盘不关闭底层流，避免提前关闭 System.out／System.err。
     */
    private static final class Tee extends OutputStream {
        private final OutputStream console;
        private final OutputStream logFile;

        Tee(OutputStream console, OutputStream logFile) {
            this.console = console;
            this.logFile = logFile;
        }

        /** 写入单个字节到两路输出。 */
        public void write(int oneByte) throws IOException {
            console.write(oneByte);
            logFile.write(oneByte);
        }

        /** 写入字节数组片段到两路输出。 */
        public void write(byte[] buffer, int offset, int length) throws IOException {
            console.write(buffer, offset, length);
            logFile.write(buffer, offset, length);
        }

        /** 同时刷新两路输出。 */
        public void flush() throws IOException {
            console.flush();
            logFile.flush();
        }

        /** 只刷新不关闭：底层流由 JVM 生命周期管理。 */
        public void close() throws IOException {
            console.flush();
            logFile.flush();
        }
    }
}
