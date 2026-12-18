import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.AsynchronousFileChannel;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.concurrent.Future;

/** 探测：1) 服务端关闭管道后 available()/read() 的行为；2) AsynchronousFileChannel 能否打开管道并并发读写。 */
public class PipeProbe3 {

    public static void main(String[] args) throws Exception {
        String pipe = args[0];
        System.out.println("pipe = [" + pipe + "]");

        // --- G：发垃圾数据让服务端断开，观察 available() 与阻塞 read() ---
        try {
            RandomAccessFile raf = new RandomAccessFile(pipe, "rw");
            InputStream in = new FileInputStream(raf.getFD());
            OutputStream out = new FileOutputStream(raf.getFD());
            byte[] junk = new byte[8];
            junk[0] = (byte) 0xFF;   // 非法 TDS 包类型
            junk[1] = 0x01;
            junk[2] = 0x00; junk[3] = 0x08;
            out.write(junk);
            out.flush();
            System.out.println("G: wrote junk");
            Thread.sleep(1500);
            try {
                int av = in.available();
                System.out.println("G: available() = " + av);
            } catch (Exception e) {
                System.out.println("G: available() threw " + e);
            }
            // 阻塞读：若服务端已断开应立即返回 -1 或抛异常
            final InputStream fin = in;
            final Object[] res = new Object[1];
            Thread t = new Thread(new Runnable() {
                public void run() {
                    try {
                        int n = fin.read();
                        res[0] = "read=" + n;
                    } catch (Exception e) {
                        res[0] = "read threw " + e;
                    }
                }
            });
            t.setDaemon(true);
            t.start();
            t.join(4000);
            System.out.println("G: blocking read -> " + (t.isAlive() ? "STILL BLOCKED" : res[0]));
            raf.close();
        } catch (Exception e) {
            System.out.println("G: FAILED " + e);
        }

        // --- H：AsynchronousFileChannel（Windows 重叠 I/O）---
        try {
            AsynchronousFileChannel ch = AsynchronousFileChannel.open(
                    Paths.get(pipe), StandardOpenOption.READ, StandardOpenOption.WRITE);
            System.out.println("H: opened async channel");
            ByteBuffer buf = ByteBuffer.allocate(4096);
            Future<Integer> rf = ch.read(buf, 0);
            Thread.sleep(300);
            byte[] pre = prelogin();
            ch.write(ByteBuffer.wrap(pre), 0).get();
            System.out.println("H: wrote prelogin");
            int n = rf.get();
            System.out.println("H: async read n=" + n);
            if (n > 0) {
                buf.flip();
                byte[] b = new byte[buf.remaining()];
                buf.get(b);
                System.out.println("H: data = " + hex(b));
            }
            ch.close();
        } catch (Exception e) {
            System.out.println("H: FAILED " + e);
        }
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
        pkt[0] = 0x12; pkt[1] = 0x01;
        pkt[2] = (byte) (total >> 8); pkt[3] = (byte) total;
        pkt[4] = 0; pkt[5] = 0; pkt[6] = 1; pkt[7] = 0;
        System.arraycopy(payload, 0, pkt, 8, payload.length);
        return pkt;
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02X ", x));
        return sb.toString().trim();
    }
}
