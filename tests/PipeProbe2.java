import java.io.*;
import java.util.*;

/** 单线程轮询式管道转发验证：写 PRELOGIN，轮询 available() 读响应。 */
public class PipeProbe2 {
    public static void main(String[] args) throws Exception {
        String pipe = args[0];
        System.out.println("pipe = [" + pipe + "]");
        RandomAccessFile raf = new RandomAccessFile(pipe, "rw");
        InputStream in = new FileInputStream(raf.getFD());
        OutputStream out = new FileOutputStream(raf.getFD());
        out.write(prelogin());
        out.flush();
        System.out.println("wrote prelogin");
        long deadline = System.currentTimeMillis() + 5000;
        int total = 0;
        StringBuilder got = new StringBuilder();
        while (System.currentTimeMillis() < deadline && total < 26) {
            int av = in.available();
            if (av > 0) {
                byte[] b = new byte[Math.min(av, 4096)];
                int n = in.read(b);
                if (n > 0) {
                    total += n;
                    got.append(hex(Arrays.copyOf(b, n))).append(' ');
                }
            } else {
                Thread.sleep(1);
            }
        }
        System.out.println("read " + total + " bytes: " + got.toString().trim());
        raf.close();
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
