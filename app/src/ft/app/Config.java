package ft.app;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;

/**
 * 应用运行期配置。
 *
 * <p><b>职责</b>：集中管理 app.properties 的加载、默认值补齐、落盘，以及本机私有目录和密钥文件的访问。
 * 所有配置读写都经此类，避免散落的 {@code System.getProperty}／{@code System.getenv} 调用。
 *
 * <p><b>与其他类的关系</b>：{@link Log} 独立解析主目录但复用本类的 {@link #restrict(File)} 收紧权限；
 * {@link Db} 通过本类读取数据库实例／库名并读写 db.secret；{@code Cli} 与界面层通过本类展示配置。
 *
 * <p><b>典型调用链</b>：应用启动 → {@link #init()}（加载并补默认值）→ 业务模块调用
 * {@link #get(String)}／{@link #getInt(String, int)}／{@link #getBool(String, boolean)} 读取配置；
 * 用户改设置 → {@link #set(String, String)} → {@link #save()} 落盘。
 *
 * <p><b>目录约定（Windows）</b>：配置与密钥在 {@code %APPDATA%\FreightTracker\}，
 * 程序与资源在应用安装目录（由 {@code -Dft.home} 指定，或 jar 所在目录）。
 */
public final class Config {

    public static final String APP_NAME = "FreightTracker";
    public static final String VERSION = "1.2.3";

    /** 配置文件与密钥文件名集中定义，避免在多处重复字面量。 */
    private static final String PROPERTIES_FILE = "app.properties";
    private static final String DB_SECRET_FILE = "db.secret";
    /** 主目录／安装目录的系统属性名。 */
    private static final String HOME_PROPERTY = "ft.home";
    private static final String APP_DIR_PROPERTY = "ft.app";

    /** 主题取值与布尔真值。 */
    private static final String THEME_LIGHT = "light";
    private static final String THEME_DARK = "dark";
    private static final String TRUE_TEXT = "true";

    /** 敏感键的关键词：命中任意一个即在 CLI 中打码。 */
    private static final String[] SENSITIVE_KEYWORDS = {
            "password", "secret", "token", "credential", "key"
    };

    private static final Properties PROPS = new Properties();
    private static File home;
    private static File dataDir;
    private static boolean ready;

    private Config() {}

    /**
     * 初始化配置（幂等，线程安全）。
     *
     * <p>做什么：解析主目录并创建它，加载已有的 app.properties，补齐缺失的默认值后立即回写。
     *
     * @throws IllegalStateException 主目录无法创建或配置文件读写失败
     * @sideEffect 创建目录、写入 app.properties；重复调用直接返回
     */
    public static synchronized void init() {
        if (ready) return;
        String homePath = System.getProperty(HOME_PROPERTY);
        if (homePath == null || homePath.isEmpty()) {
            String appData = System.getenv("APPDATA");
            if (appData == null) appData = System.getProperty("user.home");
            homePath = appData + File.separator + APP_NAME;
        }
        home = new File(homePath);
        if (!home.exists() && !home.mkdirs()) throw new IllegalStateException("cannot create " + home);
        dataDir = home;

        File propertiesFile = new File(home, PROPERTIES_FILE);
        if (propertiesFile.exists()) {
            try (FileInputStream input = new FileInputStream(propertiesFile)) {
                PROPS.load(input);
            } catch (Exception error) {
                throw new IllegalStateException("read " + PROPERTIES_FILE + " failed", error);
            }
        }
        defaults();
        save();
        ready = true;
    }

    /** 补齐所有默认配置；仅当键不存在时写入，不覆盖用户已有设置。 */
    private static void defaults() {
        putIfAbsent("db.instance", "MSSQLLocalDB");
        putIfAbsent("db.name", "FreightTracker");
        putIfAbsent("db.user", "ft_app");
        putIfAbsent("http.port", "8765");
        putIfAbsent("http.host", "127.0.0.1");
        putIfAbsent("ui.title", "货运流程清单追踪提醒系统");
        putIfAbsent("ui.theme", THEME_LIGHT);
    }

    /** 仅当 key 尚无值时写入 value。 */
    private static void putIfAbsent(String key, String value) {
        if (PROPS.getProperty(key) == null) PROPS.setProperty(key, value);
    }

    /**
     * 把当前全部配置写回 app.properties。
     *
     * @throws IllegalStateException 写文件失败
     * @sideEffect 覆盖配置文件；须先调用 {@link #init()} 以确定 home
     */
    public static void save() {
        File propertiesFile = new File(home, PROPERTIES_FILE);
        try (FileOutputStream output = new FileOutputStream(propertiesFile)) {
            PROPS.store(output, APP_NAME + " configuration");
        } catch (Exception error) {
            throw new IllegalStateException("write " + PROPERTIES_FILE + " failed", error);
        }
    }

    /**
     * 读取字符串配置。
     *
     * @param key 配置键
     * @return 配置值；键不存在时返回 {@code null}
     */
    public static String get(String key) { return PROPS.getProperty(key); }

    /**
     * 读取字符串配置，并给出缺省值。
     *
     * @param key 配置键
     * @param defaultValue 键不存在时返回的值
     * @return 配置值或 defaultValue
     */
    public static String get(String key, String defaultValue) {
        String value = PROPS.getProperty(key);
        return value == null ? defaultValue : value;
    }

    /**
     * 读取整数配置，解析失败时回退到缺省值（不抛异常）。
     *
     * @param key 配置键
     * @param defaultValue 解析失败时返回的值
     * @return 配置整数或 defaultValue
     */
    public static int getInt(String key, int defaultValue) {
        try { return Integer.parseInt(PROPS.getProperty(key)); } catch (Exception error) { return defaultValue; }
    }

    /**
     * 读取布尔配置，接受 {@code true}（忽略大小写）或 {@code 1}。
     *
     * @param key 配置键
     * @param defaultValue 键不存在时返回的值
     * @return 配置布尔值或 defaultValue
     */
    public static boolean getBool(String key, boolean defaultValue) {
        String value = PROPS.getProperty(key);
        if (value == null) return defaultValue;
        return TRUE_TEXT.equalsIgnoreCase(value) || "1".equals(value);
    }

    /** 界面主题：light / dark。非法值一律按 light 处理。 */
    public static String uiTheme() {
        return THEME_DARK.equalsIgnoreCase(get("ui.theme", THEME_LIGHT)) ? THEME_DARK : THEME_LIGHT;
    }

    /**
     * 设置界面主题并立即落盘。
     *
     * @param theme 期望主题，只有 "dark" 会生效，其余一律归一为 "light"
     * @sideEffect 更新内存配置并覆盖 app.properties
     */
    public static void setUiTheme(String theme) {
        set("ui.theme", THEME_DARK.equalsIgnoreCase(theme) ? THEME_DARK : THEME_LIGHT);
    }

    /** 配置键快照（供 CLI 展示；不包含文件内容）。 */
    public static Set<String> keys() { return new TreeSet<String>(PROPS.stringPropertyNames()); }

    /** 敏感项判定：CLI 展示时统一打码。 */
    public static boolean isSensitive(String key) {
        String normalizedKey = key == null ? "" : key.toLowerCase();
        for (String keyword : SENSITIVE_KEYWORDS) {
            if (normalizedKey.contains(keyword)) return true;
        }
        return false;
    }

    /**
     * 设置配置值并立即落盘。
     *
     * @param key 配置键
     * @param value 配置值
     * @sideEffect 覆盖 app.properties
     */
    public static void set(String key, String value) {
        PROPS.setProperty(key, value);
        save();
    }

    /** 用户私有配置目录；须先调用 {@link #init()}。 */
    public static File home() { return home; }

    /** 用户数据目录（当前与 home 相同）。 */
    public static File dataDir() { return dataDir; }

    /** 取配置目录下的文件句柄，不检查文件是否存在。 */
    public static File file(String name) { return new File(home, name); }

    /** 应用安装目录（jar / sql / webapp 所在位置）。 */
    public static File appDir() {
        String dirPath = System.getProperty(APP_DIR_PROPERTY);
        if (dirPath != null && !dirPath.isEmpty()) return new File(dirPath);
        try {
            File jarFile = new File(Config.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return jarFile.isFile() ? jarFile.getParentFile() : jarFile;
        } catch (Exception error) {
            return new File(".");
        }
    }

    /** SQL 脚本目录（安装目录下的 sql 子目录）。 */
    public static File sqlDir() { return new File(appDir(), "sql"); }

    /** 前端资源目录（安装目录下的 webapp 子目录）。 */
    public static File webappDir() { return new File(appDir(), "webapp"); }

    /** 第三方库目录（安装目录下的 lib 子目录）。 */
    public static File libDir() { return new File(appDir(), "lib"); }

    /* ---------------- 本机密钥文件（数据库口令） ---------------- */

    /**
     * 读取本机数据库口令。
     *
     * @return 去空白后的口令文本；db.secret 不存在时返回 {@code null}
     * @throws IllegalStateException 文件存在但读取失败
     */
    public static String dbSecret() {
        File secretFile = file(DB_SECRET_FILE);
        if (secretFile.exists()) {
            try {
                return new String(Files.readAllBytes(secretFile.toPath()), StandardCharsets.UTF_8).trim();
            } catch (Exception error) {
                throw new IllegalStateException("read " + DB_SECRET_FILE + " failed", error);
            }
        }
        return null;
    }

    /**
     * 写入本机数据库口令并收紧文件权限。
     *
     * @param secret 待写入的口令明文
     * @throws IllegalStateException 写入失败
     * @sideEffect 覆盖 db.secret 并尽力把 ACL 限制为当前用户
     */
    public static void writeDbSecret(String secret) {
        File secretFile = file(DB_SECRET_FILE);
        try {
            Files.write(secretFile.toPath(), secret.getBytes(StandardCharsets.UTF_8));
            restrict(secretFile);
        } catch (Exception error) {
            throw new IllegalStateException("write " + DB_SECRET_FILE + " failed", error);
        }
    }

    /**
     * 尽力收紧文件权限（仅当前用户可读写）。
     *
     * <p>做什么：读取当前 ACL，改为只授予所有者必要的读写属性，随后立即做读写自检。
     *
     * @param file 目标文件
     * @return 无返回值
     * @throws 不向外抛出异常：任何失败都回滚原 ACL 并静默返回，绝不把应用自己锁在门外
     * @sideEffect 成功时改变文件的 ACL；失败时恢复原 ACL
     *
     * <p><b>注意</b>：必须包含 READ_NAMED_ATTRS / WRITE_NAMED_ATTRS —— Java 在 Windows 上把它们映射为
     * FILE_READ_EA / FILE_WRITE_EA，而 NIO 的 Files.readAllBytes 以 GENERIC_READ 打开文件，
     * 缺少 FILE_READ_EA 会直接抛 AccessDeniedException。
     * 设置后立即做读写自检，失败则回滚原 ACL，绝不把应用自己锁在门外。
     */
    public static void restrict(File file) {
        java.util.List<java.nio.file.attribute.AclEntry> original = null;
        try {
            java.nio.file.attribute.AclFileAttributeView view =
                    Files.getFileAttributeView(file.toPath(), java.nio.file.attribute.AclFileAttributeView.class);
            if (view == null) return;
            original = view.getAcl();
            java.nio.file.attribute.UserPrincipal owner = view.getOwner();
            java.util.List<java.nio.file.attribute.AclEntry> acl =
                    new java.util.ArrayList<java.nio.file.attribute.AclEntry>();
            acl.add(java.nio.file.attribute.AclEntry.newBuilder()
                    .setType(java.nio.file.attribute.AclEntryType.ALLOW)
                    .setPrincipal(owner)
                    .setPermissions(java.nio.file.attribute.AclEntryPermission.READ_DATA,
                            java.nio.file.attribute.AclEntryPermission.WRITE_DATA,
                            java.nio.file.attribute.AclEntryPermission.APPEND_DATA,
                            java.nio.file.attribute.AclEntryPermission.READ_NAMED_ATTRS,
                            java.nio.file.attribute.AclEntryPermission.WRITE_NAMED_ATTRS,
                            java.nio.file.attribute.AclEntryPermission.READ_ATTRIBUTES,
                            java.nio.file.attribute.AclEntryPermission.WRITE_ATTRIBUTES,
                            java.nio.file.attribute.AclEntryPermission.DELETE,
                            java.nio.file.attribute.AclEntryPermission.READ_ACL,
                            java.nio.file.attribute.AclEntryPermission.WRITE_ACL,
                            java.nio.file.attribute.AclEntryPermission.WRITE_OWNER,
                            java.nio.file.attribute.AclEntryPermission.SYNCHRONIZE)
                    .build());
            view.setAcl(acl);
            // 自检：确认仍可读写，否则回滚
            byte[] probe = Files.readAllBytes(file.toPath());
            Files.write(file.toPath(), probe);
        } catch (Exception error) {
            try {
                if (original != null) {
                    Files.getFileAttributeView(file.toPath(),
                            java.nio.file.attribute.AclFileAttributeView.class).setAcl(original);
                }
            } catch (Exception ignore) { }
            // 权限收紧失败不阻断启动；文件位于用户私有目录本身已有 ACL 保护
        }
    }
}
