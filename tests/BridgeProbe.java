import ft.db.Db;
import ft.db.PipeBridge;

/** 桥接器探针：验证 JDBC 经本地 TCP → 命名管道桥接后能否真正查询。 */
public class BridgeProbe {
    public static void main(String[] args) throws Exception {
        ft.app.Config.init();
        Db.ensureReady();
        System.out.println("pipe = " + Db.pipe());
        System.out.println("port = " + PipeBridge.ensure());
        System.out.println("url  = " + Db.jdbcUrl());
        try (java.sql.Connection c = Db.get()) {
            try (java.sql.Statement st = c.createStatement();
                 java.sql.ResultSet rs = st.executeQuery("SELECT @@VERSION")) {
                if (rs.next()) System.out.println("OK: " + rs.getString(1).substring(0, 60));
            }
            try (java.sql.Statement st = c.createStatement();
                 java.sql.ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM sys.tables")) {
                if (rs.next()) System.out.println("tables = " + rs.getInt(1));
            }
        }
    }
}
