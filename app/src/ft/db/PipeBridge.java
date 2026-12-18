package ft.db;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.channels.AsynchronousFileChannel;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.Future;

/**
 * 本地 TCP → 命名管道 桥接器。
 *
 * <p><b>职责</b>：在回环地址上监听一个临时 TCP 端口，把每个连接的字节流原样转发到 LocalDB 的命名管道，
 * 让只支持 TCP 的 mssql-jdbc 驱动能够连接只监听共享内存／命名管道的 LocalDB。
 *
 * <p><b>与其他类的关系</b>：由 {@link Db#jdbcUrl()} 调用 {@link #ensure()} 取得端口；
 * 转发目标管道名来自 {@link Db#pipe()}，实例重启时通过 {@link Db#invalidatePipe()} 令其失效。
 *
 * <p><b>典型调用链</b>：{@code Db.jdbcUrl()} → {@link #ensure()}（启动监听线程）→
 * 驱动建立 TCP 连接 → {@code acceptLoop()} → 每连接一个 {@code pump()} →
 * 上行线程「Socket→管道」+ 当前线程「管道→Socket」双向转发。
 *
 * <p><b>存在原因（实测结论）</b>：
 * <ol>
 *   <li>SQL Server Express LocalDB 只监听「共享内存」与「命名管道」，不支持 TCP/IP；</li>
 *   <li>微软官方 mssql-jdbc 驱动只实现了 TCP（驱动包内无 pipeName / namedPipe / lpc 任何属性），
 *       直接用 jdbc:sqlserver://(localdb)\MSSQLLocalDB 会退化为 DNS 解析并抛 UnknownHostException；</li>
 *   <li>课程设计要求使用 JDBC，因此不能退回 sqlcmd 拼字符串。</li>
 * </ol>
 *
 * <p><b>实现要点（均为实测结论，务必勿改）</b>：
 * <ul>
 *   <li>用 RandomAccessFile("rw") 打开得到的是「同步句柄」，同一句柄上并发读写会立刻断开管道
 *       （Windows 返回 ERROR_NO_PROCESS「管道的另一端上无任何进程」）。因此不能用普通流做双向转发。</li>
 *   <li>用 AsynchronousFileChannel 打开得到的是「重叠 I/O 句柄」，可以一边挂起读、一边写，
 *       实测 PRELOGIN 往返正常。</li>
 *   <li>管道断开时 FileInputStream.available() 会静默返回 0（不可用于探活），
 *       只有真正的读操作才会抛出异常；重叠 I/O 的读同样会抛异常，因此必须以「读」作为存活判据。</li>
 * </ul>
 *
 * <p>只监听回环地址，不对外暴露；TDS 是纯字节流，转发不改变任何语义。
 */
public final class PipeBridge {

    /** 转发缓冲区大小（字节）。 */
    private static final int BUFFER_SIZE = 65536;
    /** 监听队列长度。 */
    private static final int BACKLOG = 64;
    /** 打开命名管道的重试次数与间隔。 */
    private static final int OPEN_PIPE_ATTEMPTS = 3;
    private static final long OPEN_PIPE_RETRY_DELAY_MS = 300;
    /** 读等待超过该毫秒数时打印 SLOW 调试行。 */
    private static final long SLOW_READ_THRESHOLD_MS = 500;
    /** 调试开关系统属性；默认关闭。 */
    private static final String DEBUG_PROPERTY = "ft.debug";
    /** 纳秒转毫秒的除数。 */
    private static final long NANOS_PER_MILLI = 1_000_000L;

    private static final Object LOCK = new Object();
    private static ServerSocket server;
    private static int port;
    /** 转发连接序号，仅用于调试日志区分连接。 */
    private static final java.util.concurrent.atomic.AtomicInteger CONNECTION_SEQ =
            new java.util.concurrent.atomic.AtomicInteger();

    /** 类首次加载时刻，用于调试日志中的相对时间戳。 */
    private static final long START = System.nanoTime();

    private PipeBridge() {}

    /**
     * 启动桥接器（幂等）。
     *
     * @return 监听端口；多次调用返回同一端口
     * @throws Exception 管道名解析或端口绑定失败
     * @sideEffect 首次调用会预先解析管道名、绑定回环端口并启动一个守护监听线程
     */
    public static int ensure() throws Exception {
        synchronized (LOCK) {
            if (server != null && !server.isClosed()) return port;
            Db.pipe();                              // 预先解析并缓存管道名，避免连接期再拉起外部进程
            final ServerSocket listeningSocket = new ServerSocket();
            listeningSocket.setReuseAddress(true);
            listeningSocket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), BACKLOG);
            port = listeningSocket.getLocalPort();
            server = listeningSocket;
            Thread thread = new Thread(new Runnable() {
                public void run() { acceptLoop(listeningSocket); }
            }, "ft-pipe-bridge");
            thread.setDaemon(true);
            thread.start();
            return port;
        }
    }

    /** 接受 TCP 连接，为每个连接派发一个守护线程；监听关闭后退出。 */
    private static void acceptLoop(final ServerSocket listeningSocket) {
        while (!listeningSocket.isClosed()) {
            try {
                final Socket clientSocket = listeningSocket.accept();
                Thread thread = new Thread(new Runnable() {
                    public void run() { pump(clientSocket); }
                }, "ft-pipe-conn");
                thread.setDaemon(true);
                thread.start();
            } catch (Exception error) {
                if (listeningSocket.isClosed()) return;
            }
        }
    }

    /** 在一条 TCP 连接与一条管道句柄之间做双向字节转发。 */
    private static void pump(final Socket clientSocket) {
        final int id = CONNECTION_SEQ.incrementAndGet();
        final long bornNanos = System.nanoTime();
        AsynchronousFileChannel pipeChannel = null;
        try {
            clientSocket.setTcpNoDelay(true);
            pipeChannel = openPipe(id);
            debug(id, "pipe opened in " + elapsedMs(bornNanos) + "ms");
            final AsynchronousFileChannel pipe = pipeChannel;
            final InputStream socketInput = clientSocket.getInputStream();
            final OutputStream socketOutput = clientSocket.getOutputStream();

            // ---- Socket → 管道（阻塞读 Socket，重叠写管道）----
            Thread up = new Thread(new Runnable() {
                public void run() {
                    byte[] buffer = new byte[BUFFER_SIZE];
                    try {
                        while (true) {
                            int readCount = socketInput.read(buffer);
                            if (readCount < 0) { debug(id, "socket closed by peer"); break; }
                            if (readCount == 0) continue;
                            ByteBuffer byteBuffer = ByteBuffer.wrap(buffer, 0, readCount);
                            // 必须写满：重叠写可能只完成一部分，若丢弃剩余字节会破坏 TDS 帧，
                            // 表现为服务端「未返回响应，连接已关闭」。
                            long writeStartNanos = System.nanoTime();
                            while (byteBuffer.hasRemaining()) {
                                Future<Integer> writeFuture = pipe.write(byteBuffer, 0);
                                int written = writeFuture.get();
                                if (written < 0) throw new java.io.IOException("pipe write returned " + written);
                                if (written == 0) Thread.sleep(1);
                            }
                            debug(id, "c->p " + readCount + " in " + elapsedMs(writeStartNanos) + "ms");
                        }
                    } catch (Exception error) {
                        debug(id, "up ended: " + error);
                    } finally {
                        // 客户端已断开：关闭管道句柄，让挂起的读立刻失败，回收本连接
                        closeQuietly(pipe);
                        closeQuietly(clientSocket);
                    }
                }
            }, "ft-pipe-up");
            up.setDaemon(true);
            up.start();

            // ---- 管道 → Socket（重叠读管道，阻塞写 Socket）----
            ByteBuffer readBuffer = ByteBuffer.allocate(BUFFER_SIZE);
            long lastWriteNanos = System.nanoTime();
            while (true) {
                readBuffer.clear();
                long readStartNanos = System.nanoTime();
                Future<Integer> readFuture = pipe.read(readBuffer, 0);
                int readCount = readFuture.get();
                long waited = elapsedMs(readStartNanos);
                if (readCount < 0) { debug(id, "pipe closed by server (waited " + waited + "ms)"); break; }
                if (readCount == 0) { debug(id, "p->c 0 (waited " + waited + "ms)"); continue; }
                readBuffer.flip();
                byte[] payload = new byte[readBuffer.remaining()];
                readBuffer.get(payload);
                socketOutput.write(payload);
                socketOutput.flush();
                if (waited > SLOW_READ_THRESHOLD_MS) {
                    debug(id, "SLOW p->c " + readCount + " after waiting " + waited + "ms"
                            + " (距上次 c->p " + elapsedMs(lastWriteNanos) + "ms)");
                } else {
                    debug(id, "p->c " + readCount + " in " + waited + "ms");
                }
                lastWriteNanos = System.nanoTime();
            }
        } catch (Exception error) {
            debug(id, "pump ended: " + error);
        } finally {
            closeQuietly(pipeChannel);
            closeQuietly(clientSocket);
            debug(id, "pump closed, lifetime " + elapsedMs(bornNanos) + "ms");
        }
    }

    /** 打开命名管道句柄；失败时令管道名缓存失效并重试（实例重启后管道名会变）。 */
    private static AsynchronousFileChannel openPipe(int id) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < OPEN_PIPE_ATTEMPTS; attempt++) {
            try {
                String pipeName = Db.pipe();
                long startNanos = System.nanoTime();
                AsynchronousFileChannel channel = AsynchronousFileChannel.open(Paths.get(pipeName),
                        StandardOpenOption.READ, StandardOpenOption.WRITE);
                debug(id, "open pipe " + pipeName + " (attempt " + (attempt + 1) + ") in "
                        + elapsedMs(startNanos) + "ms");
                return channel;
            } catch (Exception error) {
                last = error;
                debug(id, "open failed: " + error);
                Db.invalidatePipe();                 // 实例重启后管道名会变
                Thread.sleep(OPEN_PIPE_RETRY_DELAY_MS);
            }
        }
        throw last;
    }

    /** 把起始纳秒时刻换算成距当前时间的毫秒数。 */
    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / NANOS_PER_MILLI;
    }

    /** 仅在 -Dft.debug 打开时输出带连接序号与相对时间戳的调试行。 */
    private static void debug(int id, String message) {
        if (Boolean.getBoolean(DEBUG_PROPERTY)) {
            System.err.println("[pipe #" + id + " @" + elapsedMs(START) + "ms] " + message);
        }
    }

    /** 关闭可关闭资源并忽略异常，保证清理动作不打断转发主流程。 */
    private static void closeQuietly(AutoCloseable closeable) {
        try { if (closeable != null) closeable.close(); } catch (Exception ignore) { }
    }
}
