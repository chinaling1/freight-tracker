import ft.db.Db;
import ft.db.PipeBridge;

/** 独立运行的桥接器：打印端口后常驻，供外部客户端（sqlcmd 等）连接验证。 */
public class BridgeServer {
    public static void main(String[] args) throws Exception {
        ft.app.Config.init();
        Db.ensureReady();
        int port = PipeBridge.ensure();
        System.out.println("PORT=" + port);
        System.out.flush();
        Thread.sleep(120000);
    }
}
