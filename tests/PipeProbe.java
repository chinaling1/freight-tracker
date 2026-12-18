import java.io.*;
import java.util.*;

/** 命名管道探针：验证 Java 能否以单句柄双工打开 LocalDB 管道并完成 TDS PRELOGIN 握手。 */
public class PipeProbe {

    public static void main(String[] args) throws Exception {
        String pipe = args[0];
        System.out.println("pipe = [" + pipe + "]");

        // --- 策略 A：RandomAccessFile rw + 共享 FD 双流，顺序读写 ---
        try {
            RandomAccessFile raf = new RandomAccessFile(pipe, "rw");
            InputStream in = new FileInputStream(raf.getFD());
            OutputStream out = new FileOutputStream(raf.getFD());
            byte[] req = prelogin();
            out.write(req);
            out.flush();
            System.out.println("A: wrote " + req.length + " bytes");
            byte[] hdr = readN(in, 8, 5000);
            System.out.println("A: header = " + (hdr == null ? "null" : hex(hdr)));
            raf.close();
        } catch (Exception e) {
            System.out.println("A: FAILED " + e);
        }

        // --- 策略 C：同一句柄，读线程先阻塞，主线程后写（并发） ---
        try {
            final RandomAccessFile raf = new RandomAccessFile(pipe, "rw");
            final InputStream in = new FileInputStream(raf.getFD());
            final OutputStream out = new FileOutputStream(raf.getFD());
            final byte[][] got = new byte[1][];
            Thread rd = new Thread(new Runnable() {
                public void run() {
                    try {
                        byte[] b = new byte[8];
                        int off = 0;
                        while (off < 8) {
                            int k = in.read(b, off, 8 - off);
                            if (k < 0) break;
                            off += k;
                        }
                        got[0] = Arrays.copyOf(b, off);
                    } catch (Exception e) {
                        System.out.println("C: reader error " + e);
                    }
                }
            });
            rd.setDaemon(true);
            rd.start();
            Thread.sleep(300);
            out.write(prelogin());
            out.flush();
            System.out.println("C: wrote");
            rd.join(5000);
            System.out.println("C: header = " + (got[0] == null ? "null" : hex(got[0])));
            raf.close();
        } catch (Exception e) {
            System.out.println("C: FAILED " + e);
        }

        // --- 策略 D：FileChannel 并发 ---
        try {
            final RandomAccessFile raf = new RandomAccessFile(pipe, "rw");
            final java.nio.channels.FileChannel ch = raf.getChannel();
            final byte[][] got = new byte[1][];
            Thread rd = new Thread(new Runnable() {
                public void run() {
                    try {
                        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(8);
                        int n = ch.read(b);
                        got[0] = Arrays.copyOf(b.array(), Math.max(n, 0));
                    } catch (Exception e) {
                        System.out.println("D: reader error " + e);
                    }
                }
            });
            rd.setDaemon(true);
            rd.start();
            Thread.sleep(300);
            ch.write(java.nio.ByteBuffer.wrap(prelogin()));
            System.out.println("D: wrote");
            rd.join(5000);
            System.out.println("D: header = " + (got[0] == null ? "null" : hex(got[0])));
            raf.close();
        } catch (Exception e) {
            System.out.println("D: FAILED " + e);
        }

        // --- 策略 F：单线程轮询（available + read/write 串行，不并发占用句柄） ---
        try {
            RandomAccessFile raf = new RandomAccessFile(pipe, "rw");
            InputStream in = new FileInputStream(raf.getFD());
            OutputStream out = new FileOutputStream(raf.getFD());
            out.write(prelogin());
            out.flush();
            System.out.println("F: wrote");
            long deadline = System.currentTimeMillis() + 5000;
            StringBuilder got = new StringBuilder();
            while (System.currentTimeMillis() < deadline && got.length() < 23) {
                int av = in.available();
                if (av > 0) {
                    byte[] b = new byte[Math.min(av, 4096)];
                    int n = in.read(b);
                    if (n > 0) got.append(hex(Arrays.copyOf(b, n))).append(' ');
                } else {
                    Thread.sleep(1);
                }
            }
            System.out.println("F: got = " + got.toString().trim());
            raf.close();
        } catch (Exception e) {
            System.out.println("F: FAILED " + e);
        }
    }

    private static byte[] readN(InputStream in, int n, long timeoutMs) throws Exception {
        final InputStream f = in;
        final byte[][] r = new byte[1][];
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    byte[] b = new byte[n];
                    int off = 0;
                    while (off < n) {
                        int k = f.read(b, off, n - off);
                        if (k < 0) break;
                        off += k;
                    }
                    r[0] = Arrays.copyOf(b, off);
                } catch (Exception e) {
                    r[0] = null;
                }
            }
        });
        t.setDaemon(true);
        t.start();
        t.join(timeoutMs);
        if (t.isAlive()) { System.out.println("  (read timed out)"); return null; }
        return r[0];
    }

    private static byte[] prelogin() {
        List<Byte> p = new ArrayList<Byte>();
        int optSize = 5 * 2 + 1;
        int dataOff = optSize;
        int verLen = 6, encLen = 1;
        p.add((byte) 0x00); p.add((byte) (dataOff >> 8)); p.add((byte) dataOff); p.add((byte) (verLen >> 8)); p.add((byte) verLen);
        int encOff = dataOff + verLen;
        p.add((byte) 0x01); p.add((byte) (encOff >> 8)); p.add((byte) encOff); p.add((byte) (encLen >> 8)); p.add((byte) encLen);
        p.add((byte) 0xFF);
        p.add((byte) 17); p.add((byte) 0); p.add((byte) 0); p.add((byte) 0); p.add((byte) 0); p.add((byte) 0);
        p.add((byte) 0x02);
        byte[] payload = new byte[p.size()];
        for (int i = 0; i < p.size(); i++) payload[i] = p.get(i);

        int total = 8 + payload.length;
        byte[] pkt = new byte[total];
        pkt[0] = 0x12;
        pkt[1] = 0x01;
        pkt[2] = (byte) (total >> 8);
        pkt[3] = (byte) total;
        pkt[4] = 0; pkt[5] = 0;
        pkt[6] = 1;
        pkt[7] = 0;
        System.arraycopy(payload, 0, pkt, 8, payload.length);
        return pkt;
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02X ", x));
        return sb.toString().trim();
    }
}
