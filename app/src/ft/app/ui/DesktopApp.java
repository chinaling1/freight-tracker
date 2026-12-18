package ft.app.ui;

import ft.app.Config;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.geom.RoundRectangle2D;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

import javax.swing.JComponent;
import javax.swing.BorderFactory;
import javax.swing.border.AbstractBorder;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.AbstractButton;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.TransferHandler;
import javax.swing.table.JTableHeader;
import javax.swing.text.JTextComponent;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.table.DefaultTableModel;

import ft.service.security.LocalKey;
import ft.util.Json;

/**
 * 桌面原生主界面（纯 Swing，不打开系统浏览器）。
 *
 * 架构说明：
 *   - 本窗口是用户看到的唯一界面；
 *   - 所有业务数据通过 HTTP 调用内嵌 Tomcat 的 /api/desktop（Servlet + JDBC + Session）；
 *   - 因此课程要求的 Servlet / JSP / JDBC / Filter / Listener / Session 全部保留并在运行；
 *   - JSP 页面仍可由浏览器直接访问（作为 Web 端），但本程序默认不打开浏览器。
 */
public final class DesktopApp {

    private static final String BASE = "http://127.0.0.1:8765";
    /** 企业主色：深蓝 #1e3a5f（对齐参考工作台 --accent）。 */
    private static final Color PRIMARY = new Color(30, 58, 95);
    private static final Color MUTED = new Color(107, 114, 128);
    /** 侧边栏选中竖条与 Logo 的琥珀色（对齐参考项目 FreightFlow）。 */
    private static final Color ACCENT2 = new Color(217, 119, 6);

    /* ---------- 统一语义色板：只保留 主色/成功/警告/危险 + 中性，避免高饱和彩虹色 ---------- */
    private static final Color BRAND_NAVY = new Color(30, 58, 95);    // #1e3a5f 品牌深蓝（侧栏/登录）
    private static final Color BLUE_600 = new Color(37, 99, 235);     // #2563eb 主操作蓝
    private static final Color BLUE_700 = new Color(29, 78, 216);     // hover
    private static final Color GREEN_600 = new Color(5, 150, 105);    // #059669 成功
    private static final Color AMBER_600 = new Color(217, 119, 6);    // #d97706 警告
    private static final Color RED_600 = new Color(220, 38, 38);      // #dc2626 危险
    private static final Color INK = new Color(15, 23, 42);           // #0f172a 正文深
    private static final Color MUTED_FG = new Color(100, 116, 139);   // #64748b 辅助文字
    private static final Color LINE = new Color(226, 232, 240);       // #e2e8f0 描边
    private static final Color CANVAS = new Color(241, 245, 249);     // #f1f5f9 内容底

    /* ---------- 字体层级：标题/正文/辅助字号与字重拉开差距 ---------- */
    static final int FS_H1 = 20;   // 页面主标题
    static final int FS_H2 = 15;   // 区块/卡片标题
    static final int FS_H3 = 13;   // 小标题/表单标签
    static final int FS_BODY = 13; // 正文
    static final int FS_META = 11; // 辅助信息

    /** 侧边栏导航：标题 / 卡片 key / 图标。流程相关放最前，客户档案退居其后。 */
    private static final String[] NAV_TITLES = {
            "任务看板", "新建任务", "流程模板", "提醒通知",
            "客户档案", "联系人", "概览", "系统设置" };
    private static final String[] NAV_KEYS = {
            "board", "new", "templates", "reminders",
            "customers", "contacts", "overview", "settings" };
    private static final String[] NAV_ICONS = {
            "▦", "＋", "≡", "◷", "▤", "◍", "◎", "⚙" };

    /** 两套配色均保证正文与背景有足够对比度；规则：浅底深字、深底浅字。
     *  对齐企业工作台参考：主区浅灰底 #f1f5f9、卡片纯白、圆角与轻阴影。 */
    private enum Theme {
        // 浅色主题的 buttonText 必须是深色：它会被写入 UIManager 的 Button.foreground，
        // 供 JOptionPane / 标准对话框等默认按钮使用；若误用白色，会出现「浅底白字」按钮文字不可见。
        LIGHT(new Color(255, 255, 255), new Color(248, 250, 252), new Color(255, 255, 255),
                INK, LINE, new Color(219, 234, 254), BRAND_NAVY, INK,
                CANVAS, Color.WHITE, INK, MUTED_FG, GREEN_600, AMBER_600, RED_600),
        DARK(new Color(30, 41, 59), new Color(21, 31, 48), new Color(15, 23, 42),
                new Color(241, 245, 249), new Color(51, 65, 85), new Color(37, 66, 110),
                Color.WHITE, Color.WHITE,
                new Color(15, 23, 42), new Color(17, 24, 39), new Color(241, 245, 249),
                new Color(148, 163, 184), new Color(52, 211, 153), new Color(251, 191, 36),
                new Color(248, 113, 113));

        final Color panel;      // 卡片面
        final Color alternate;  // 次级面 / 表头 / 次要按钮
        final Color input;      // 输入控件底
        final Color text;       // 正文
        final Color border;     // 描边
        final Color selectedBg; // 选中底
        final Color selectedFg; // 选中字
        final Color buttonText; // 按钮字
        final Color canvas;     // 内容画布
        final Color topbarBg;   // 顶栏底色（浅色主题为白，符合现代 SaaS 工作台）
        final Color topbarFg;   // 顶栏文字
        final Color muted;      // 辅助文字
        final Color success;    // 成功语义色
        final Color warning;    // 警告语义色
        final Color danger;     // 危险语义色

        Theme(Color panel, Color alternate, Color input, Color text, Color border,
              Color selectedBg, Color selectedFg, Color buttonText,
              Color canvas, Color topbarBg, Color topbarFg, Color muted,
              Color success, Color warning, Color danger) {
            this.panel = panel;
            this.alternate = alternate;
            this.input = input;
            this.text = text;
            this.border = border;
            this.selectedBg = selectedBg;
            this.selectedFg = selectedFg;
            this.buttonText = buttonText;
            this.canvas = canvas;
            this.topbarBg = topbarBg;
            this.topbarFg = topbarFg;
            this.muted = muted;
            this.success = success;
            this.warning = warning;
            this.danger = danger;
        }
    }

    /** 主内容区画布色：卡片浮在其上，浅色为 #f1f5f9，暗色为 #0f172a。 */
    private Color canvasColor() {
        return theme.canvas;
    }

    /** 顶栏：浅色主题白底 + 底部细线，暗色主题深底，对齐 SaaS 工作台。 */
    private Color topBarColor() {
        return theme.topbarBg;
    }

    /** 全局字体：正文 Microsoft YaHei 13px，标题由调用方加粗。 */
    private static final String FONT_FAMILY = resolveFontFamily();

    private static String resolveFontFamily() {
        String[] candidates = { "Microsoft YaHei", "微软雅黑", "PingFang SC", "PingFang SC" };
        java.util.Set<String> families = new java.util.HashSet<String>(
                java.util.Arrays.asList(java.awt.GraphicsEnvironment
                        .getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
        for (String f : candidates) if (families.contains(f)) return f;
        return Font.SANS_SERIF;
    }

    static Font appFont(int style, int size) {
        return new Font(FONT_FAMILY, style, size);
    }

    /** 统一圆角描边（双层极轻阴影），供卡片、按钮、输入控件复用。 */
    static javax.swing.border.Border roundedBorder(Color line, int arc) {
        return new RoundedBorder(line, arc, true);
    }

    /** 卡片专用：更大圆角 + 更明显的层次，对齐参考项目 8~12px 圆角与 1px 浅边框。 */
    static javax.swing.border.Border cardBorder(Color line) {
        return new CompoundBorderHolder(new RoundedBorder(line, 12, true),
                BorderFactory.createEmptyBorder(16, 18, 16, 18));
    }

    /** 复合边框包装：让 cardBorder 的 padding 与圆角阴影一起生效。 */
    private static final class CompoundBorderHolder extends javax.swing.border.CompoundBorder {
        CompoundBorderHolder(javax.swing.border.Border outside, javax.swing.border.Border inside) {
            super(outside, inside);
        }
    }

    private static final class RoundedBorder extends AbstractBorder {
        private final Color line;
        private final int arc;
        private final boolean shadow;

        RoundedBorder(Color line, int arc, boolean shadow) {
            this.line = line;
            this.arc = arc;
            this.shadow = shadow;
        }

        @Override public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            if (shadow) {
                // 双层极轻阴影：比单层更柔和，不会在浅灰画布上形成生硬黑边
                g2.setColor(new Color(15, 23, 42, 8));
                g2.fill(new RoundRectangle2D.Float(x + 1f, y + 3f, w - 2f, h - 2f, arc + 2, arc + 2));
                g2.setColor(new Color(15, 23, 42, 12));
                g2.fill(new RoundRectangle2D.Float(x + 1f, y + 2f, w - 2f, h - 3f, arc, arc));
            }
            if (line != null) {
                g2.setColor(line);
                g2.draw(new RoundRectangle2D.Float(x + 0.5f, y + 0.5f, w - 1f, h - 1f, arc, arc));
            }
            g2.dispose();
        }

        @Override public Insets getBorderInsets(Component c) { return new Insets(3, 4, 4, 4); }
        @Override public Insets getBorderInsets(Component c, Insets insets) {
            insets.set(3, 4, 4, 4);
            return insets;
        }
    }

    /** 颜色混合：weight 为 second 的占比，供 hover 态与语义色淡化复用。 */
    static Color mix(Color first, Color second, double weight) {
        double w = Math.max(0d, Math.min(1d, weight));
        return new Color(
                (int) Math.round(first.getRed() * (1 - w) + second.getRed() * w),
                (int) Math.round(first.getGreen() * (1 - w) + second.getGreen() * w),
                (int) Math.round(first.getBlue() * (1 - w) + second.getBlue() * w));
    }

    /** 统一按钮外观：BasicButtonUI + 圆角描边 + hover 反馈，避免 LAF 忽略自定义背景。
     *  @param filled true=主按钮（实心蓝/成功/危险），false=次按钮（白底描边） */
    static void configureButton(JButton b, Color bg, Color fg, Color line, boolean filled, int arc) {
        if (b.getUI() == null || b.getUI().getClass() != javax.swing.plaf.basic.BasicButtonUI.class) {
            b.setUI(new javax.swing.plaf.basic.BasicButtonUI());
        }
        b.setRolloverEnabled(true);
        b.setFocusPainted(false);
        b.setOpaque(true);
        b.setContentAreaFilled(true);
        b.setBorderPainted(true);
        b.setBackground(bg);
        b.setForeground(fg);
        b.setBorder(BorderFactory.createCompoundBorder(
                roundedBorder(line == null ? bg : line, arc),
                BorderFactory.createEmptyBorder(filled ? 7 : 6, 14, filled ? 7 : 6, 14)));
        // 颜色存在 clientProperty 中：主题切换后 hover 也能用新配色，不重装监听器
        b.putClientProperty("ft.hover.normal", bg);
        b.putClientProperty("ft.hover.over", mix(bg, fg, filled ? 0.16 : 0.10));
        if (!Boolean.TRUE.equals(b.getClientProperty("ft.hover.installed"))) {
            b.putClientProperty("ft.hover.installed", Boolean.TRUE);
            b.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) {
                    b.setBackground((Color) b.getClientProperty("ft.hover.over"));
                }
                @Override public void mouseExited(MouseEvent e) {
                    b.setBackground((Color) b.getClientProperty("ft.hover.normal"));
                }
            });
        }
    }

    /** 统一表格外观：行高、字体、斑马纹、选中态与留白，消除默认 JTable 的呆板感。 */
    static void styleTable(JTable table, Color panel, Color alternate, Color selectedBg,
                           Color selectedFg, Color text, Color border) {
        if (table == null) return;
        table.setRowHeight(32);
        table.setFont(appFont(Font.PLAIN, FS_BODY));
        table.setShowHorizontalLines(false);
        table.setShowVerticalLines(false);
        table.setIntercellSpacing(new Dimension(0, 1));
        table.setBackground(panel);
        table.setForeground(text);
        table.setGridColor(border);
        table.setSelectionBackground(selectedBg);
        table.setSelectionForeground(selectedFg);
        table.putClientProperty("ft.row.panel", panel);
        table.putClientProperty("ft.row.alt", alternate);
        table.putClientProperty("ft.row.selected", selectedBg);
        table.putClientProperty("ft.row.selectedFg", selectedFg);
        table.putClientProperty("ft.row.text", text);
        if (!Boolean.TRUE.equals(table.getClientProperty("ft.renderer.installed"))) {
            table.putClientProperty("ft.renderer.installed", Boolean.TRUE);
            table.setDefaultRenderer(Object.class, new javax.swing.table.DefaultTableCellRenderer() {
                @Override public Component getTableCellRendererComponent(JTable t, Object value,
                        boolean selected, boolean focus, int row, int column) {
                    JLabel l = (JLabel) super.getTableCellRendererComponent(t, value, selected, focus, row, column);
                    l.setOpaque(true);
                    Color bg = selected ? (Color) t.getClientProperty("ft.row.selected")
                            : (row % 2 == 0 ? (Color) t.getClientProperty("ft.row.panel")
                                            : (Color) t.getClientProperty("ft.row.alt"));
                    l.setBackground(bg);
                    l.setForeground(selected ? (Color) t.getClientProperty("ft.row.selectedFg")
                                             : (Color) t.getClientProperty("ft.row.text"));
                    l.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
                    return l;
                }
            });
        }
        JTableHeader header = table.getTableHeader();
        if (header != null) {
            header.setBackground(alternate);
            header.setForeground(text);
        }
    }

    private final JFrame frame;
    private Theme theme = "dark".equalsIgnoreCase(Config.get("ui.theme", "light")) ? Theme.DARK : Theme.LIGHT;
    private String sessionCookie;
    private Map<String, Object> me;

    private final JPanel cardRoot = new JPanel(new CardLayout());
    private JPanel loginPanel;
    private JPanel loginCard;
    private JPanel mainPanel;

    private JPanel sidebarPanel;
    private JPanel topPanel;
    private JPanel contentPanel;
    private CardLayout contentCards;
    private JLabel pageTitleLabel;
    private JLabel userLabel;
    private int currentNav = 0;
    private final List<NavButton> navButtons = new ArrayList<NavButton>();
    private JTable customerTable;
    private JTable contactTable;
    private DefaultTableModel customerModel;
    private DefaultTableModel contactModel;
    private JLabel statusBar;
    private JTextArea dashboardArea;
    private JButton themeButton;
    private JPanel keyDropZone;
    private JLabel keyDropHint;
    private FlowPanels flowPanels;

    /** 提醒扫描定时器：守护线程，登录前不访问数据库，退出时关闭。 */
    private final ScheduledExecutorService reminderScheduler = Executors.newSingleThreadScheduledExecutor(
            new ThreadFactory() {
                @Override public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "ft-reminder-scan");
                    t.setDaemon(true);
                    return t;
                }
            });

    public DesktopApp() {
        frame = new JFrame(Config.APP_NAME + " — 货运流程清单追踪提醒系统");
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { confirmExit(); }
        });
        frame.setSize(1080, 720);
        frame.setMinimumSize(new Dimension(900, 600));
        // 小屏幕（如 1024×768）上 1080 宽窗口会超出右边界，右侧看板列与顶栏按钮被裁掉。
        // 这里按可用屏幕尺寸收缩，保证整个窗口可见。
        java.awt.Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
        int w = Math.min(1080, Math.max(880, screen.width - 40));
        int h = Math.min(720, Math.max(560, screen.height - 80));
        frame.setSize(w, h);
        frame.setLocationRelativeTo(null);

        buildLogin();
        cardRoot.add(loginPanel, "login");
        frame.setContentPane(cardRoot);
        applyTheme(theme, false);

        // PRD 模块四：登录后每 60 秒自动扫描一次提醒；未登录时直接跳过，绝不碰数据库。
        reminderScheduler.scheduleWithFixedDelay(new Runnable() {
            @Override public void run() {
                if (sessionCookie == null || me == null) return;
                try { post("/api/desktop", param("op", "flow_reminder_scan")); }
                catch (Exception ignore) { /* 服务暂不可用时静默跳过，下个周期重试 */ }
            }
        }, 60, 60, TimeUnit.SECONDS);
    }

    public void show() {
        SwingUtilities.invokeLater(new Runnable() {
            @Override public void run() {
                frame.setVisible(true);
                // 自动化测试入口：仅从受保护的凭据文件读取，禁止把明文口令放进
                // 命令行参数（进程命令行对本机所有用户可见，属安全底线问题）。
                // 用法：-Dft.autologin.file=<绝对路径>，文件内容两行：用户名、口令。
                String autoFile = System.getProperty("ft.autologin.file");
                if (autoFile != null && !autoFile.isEmpty()) {
                    try {
                        java.util.List<String> lines = java.nio.file.Files.readAllLines(
                                java.nio.file.Paths.get(autoFile), StandardCharsets.UTF_8);
                        if (lines.size() >= 2) {
                            final String u = lines.get(0).trim();
                            final String p = lines.get(1).trim();
                            new Thread(new Runnable() {
                                @Override public void run() { performLogin(u, p, null); }
                            }, "ft-autologin").start();
                        }
                    } catch (Exception ignore) {
                        // 凭据文件不可读时静默跳过，退回正常登录界面
                    }
                }
            }
        });
    }

    // ---------------- 登录界面 ----------------

    private void buildLogin() {
        loginPanel = new JPanel(new BorderLayout());
        loginPanel.putClientProperty("ft.theme.canvas", Boolean.TRUE);

        JPanel header = new JPanel();
        header.setBackground(BRAND_NAVY);
        header.putClientProperty("ft.theme.fixedBackground", Boolean.TRUE);
        header.setPreferredSize(new Dimension(0, 148));
        header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
        header.setBorder(BorderFactory.createEmptyBorder(34, 42, 0, 0));
        JLabel title = new JLabel(Config.APP_NAME);
        title.setForeground(Color.WHITE);
        title.putClientProperty("ft.theme.fixedForeground", Boolean.TRUE);
        title.setFont(appFont(Font.BOLD, 32));
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel sub = new JLabel("货运流程清单追踪提醒系统 · 企业内部版");
        sub.setForeground(new Color(219, 234, 254));
        sub.setFont(appFont(Font.PLAIN, FS_H2));
        sub.putClientProperty("ft.theme.fixedForeground", Boolean.TRUE);
        sub.setAlignmentX(Component.LEFT_ALIGNMENT);
        header.add(title);
        header.add(Box.createVerticalStrut(10));
        header.add(sub);
        loginPanel.add(header, BorderLayout.NORTH);

        // 登录表单浮在浅灰画布上的白卡：圆角 + 1px 描边 + 极轻阴影
        loginCard = new JPanel();
        loginCard.setLayout(new BoxLayout(loginCard, BoxLayout.Y_AXIS));
        loginCard.setBackground(theme.panel);
        loginCard.setBorder(BorderFactory.createCompoundBorder(
                cardBorder(theme.border),
                BorderFactory.createEmptyBorder(6, 12, 6, 12)));

        JLabel hint = new JLabel("欢迎回来，请登录");
        hint.setFont(appFont(Font.BOLD, FS_H1));
        hint.setAlignmentX(Component.CENTER_ALIGNMENT);
        loginCard.add(hint);
        loginCard.add(Box.createVerticalStrut(26));

        final JTextField userField = new JTextField(22);
        final JPasswordField passField = new JPasswordField(22);
        userField.setText("admin");
        userField.setMaximumSize(new Dimension(340, 40));
        passField.setMaximumSize(new Dimension(340, 40));
        userField.setFont(appFont(Font.PLAIN, FS_BODY + 1));
        passField.setFont(appFont(Font.PLAIN, FS_BODY + 1));
        userField.setBorder(BorderFactory.createCompoundBorder(
                roundedBorder(theme.border, 8), BorderFactory.createEmptyBorder(4, 12, 4, 12)));
        passField.setBorder(BorderFactory.createCompoundBorder(
                roundedBorder(theme.border, 8), BorderFactory.createEmptyBorder(4, 12, 4, 12)));

        loginCard.add(fieldRow("用户名", userField));
        loginCard.add(Box.createVerticalStrut(16));
        loginCard.add(fieldRow("口　令", passField));
        loginCard.add(Box.createVerticalStrut(26));

        JButton loginBtn = new JButton("登 录");
        loginBtn.setFont(appFont(Font.BOLD, FS_H2));
        loginBtn.setPreferredSize(new Dimension(340, 42));
        loginBtn.setMaximumSize(new Dimension(340, 42));
        loginBtn.setAlignmentX(Component.CENTER_ALIGNMENT);
        loginBtn.putClientProperty("ft.button.primary", Boolean.TRUE);
        configureButton(loginBtn, BLUE_600, Color.WHITE, BLUE_600, true, 8);

        final JButton loginButton = loginBtn;
        ActionListener doLogin = new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { performLogin(userField.getText(), new String(passField.getPassword()), loginButton); }
        };
        loginBtn.addActionListener(doLogin);
        passField.addActionListener(doLogin);
        loginCard.add(loginBtn);
        loginCard.add(Box.createVerticalStrut(18));

        JLabel tip = new JLabel("口令可在首次启动窗口或 initial-admin.txt 中查看");
        tip.setFont(appFont(Font.PLAIN, FS_META + 1));
        tip.setAlignmentX(Component.CENTER_ALIGNMENT);
        loginCard.add(tip);

        JPanel wrapper = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
        wrapper.setOpaque(false);
        wrapper.add(loginCard);
        loginPanel.add(wrapper, BorderLayout.CENTER);

        JLabel foot = new JLabel("  " + Config.APP_NAME + " " + Config.VERSION + " · 数据保存在本机 · 独立本地版");
        foot.setFont(appFont(Font.PLAIN, FS_META + 1));
        loginPanel.add(foot, BorderLayout.SOUTH);
    }

    private JPanel fieldRow(String label, JComponent field) {
        JPanel row = new JPanel();
        row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
        row.setAlignmentX(Component.CENTER_ALIGNMENT);
        row.setOpaque(false);
        JLabel l = new JLabel(label);
        l.setPreferredSize(new Dimension(64, 40));
        l.setFont(appFont(Font.PLAIN, FS_BODY));
        l.putClientProperty("ft.theme.fixedForeground", Boolean.TRUE);
        l.setForeground(MUTED_FG);
        row.add(l);
        row.add(field);
        return row;
    }

    private void performLogin(final String user, final String pass, final JButton btn) {
        if (btn != null) { btn.setEnabled(false); btn.setText("正在登录…"); }
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Map<String, String> p = new LinkedHashMap<String, String>();
                    p.put("op", "login");
                    p.put("username", user);
                    p.put("password", pass);
                    ApiResult r = post("/api/desktop", p);
                    if (r.status == 200 && r.cookie != null) sessionCookie = r.cookie;
                    if (r.status >= 200 && r.status < 300) {
                        Map<String, Object> who = Json.obj(post("/api/desktop", param("op", "whoami")).body);
                        me = who;
                        SwingUtilities.invokeLater(new Runnable() {
                            @Override public void run() { buildMain(); showCard("main"); }
                        });
                    } else {
                        final String err = r.json != null ? Json.str(r.json, "err", "登录失败") : "登录失败";
                        SwingUtilities.invokeLater(new Runnable() {
                            @Override public void run() {
                                JOptionPane.showMessageDialog(frame, err, "登录失败", JOptionPane.ERROR_MESSAGE);
                                if (btn != null) { btn.setEnabled(true); btn.setText("登 录"); }
                            }
                        });
                    }
                } catch (final Exception ex) {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override public void run() {
                            JOptionPane.showMessageDialog(frame, "无法连接本地服务：" + ex.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
                            if (btn != null) { btn.setEnabled(true); btn.setText("登 录"); }
                        }
                    });
                }
            }
        }, "ft-login").start();
    }

    // ---------------- 主界面 ----------------

    private void buildMain() {
        if (mainPanel != null) { cardRoot.remove(mainPanel); }
        mainPanel = new JPanel(new BorderLayout());
        cardRoot.add(mainPanel, "main");

        // 左侧导航栏（对齐参考项目 FreightFlow 的侧边栏样式，流程功能在前）
        sidebarPanel = buildSidebar();
        mainPanel.add(sidebarPanel, BorderLayout.WEST);

        JPanel right = new JPanel(new BorderLayout());
        right.putClientProperty("ft.theme.canvas", Boolean.TRUE);
        right.setBackground(canvasColor());

        // 顶栏：白底/浅底 + 面包屑 + 用户头像 + 次按钮，64px 高，对齐现代 SaaS 工作台
        JPanel top = new JPanel(new BorderLayout());
        topPanel = top;
        top.setBackground(topBarColor());
        top.putClientProperty("ft.theme.fixedBackground", Boolean.TRUE);
        top.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, theme.border),
                BorderFactory.createEmptyBorder(0, 26, 0, 22)));
        top.setPreferredSize(new Dimension(0, 64));

        JPanel brandBox = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        brandBox.setOpaque(false);
        JLabel appName = new JLabel(Config.APP_NAME);
        appName.setFont(appFont(Font.BOLD, FS_H2));
        appName.setForeground(theme.topbarFg);
        appName.putClientProperty("ft.theme.fixedForeground", Boolean.TRUE);
        JLabel separator = new JLabel("/");
        separator.setForeground(theme.muted);
        separator.putClientProperty("ft.theme.fixedForeground", Boolean.TRUE);
        pageTitleLabel = new JLabel(NAV_TITLES[0]);
        pageTitleLabel.setFont(appFont(Font.PLAIN, FS_BODY + 1));
        pageTitleLabel.setForeground(theme.topbarFg);
        pageTitleLabel.putClientProperty("ft.theme.fixedForeground", Boolean.TRUE);
        brandBox.add(appName); brandBox.add(separator); brandBox.add(pageTitleLabel);
        top.add(brandBox, BorderLayout.WEST);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        actions.setOpaque(false);
        // 用户头像：主色圆形，显示姓名首字，替代纯文字标签
        String safeName = safeUserName();
        JLabel avatar = new JLabel(safeName.isEmpty() ? "用" : safeName.substring(0, 1), JLabel.CENTER);
        avatar.setOpaque(false);
        avatar.setFont(appFont(Font.BOLD, 13));
        avatar.setForeground(Color.WHITE);
        avatar.setPreferredSize(new Dimension(30, 30));
        avatar.putClientProperty("ft.theme.fixedForeground", Boolean.TRUE);
        avatar.setUI(new javax.swing.plaf.basic.BasicLabelUI() {
            @Override public void paint(java.awt.Graphics g, JComponent c) {
                java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(BLUE_600);
                g2.fillOval(0, 0, c.getWidth() - 1, c.getHeight() - 1);
                g2.dispose();
                super.paint(g, c);
            }
        });
        userLabel = new JLabel(safeName);
        userLabel.setFont(appFont(Font.PLAIN, FS_BODY));
        userLabel.setForeground(theme.topbarFg);
        userLabel.putClientProperty("ft.theme.fixedForeground", Boolean.TRUE);
        themeButton = topButton(theme == Theme.DARK ? "浅色" : "暗色");
        themeButton.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { toggleTheme(); }
        });
        JButton logout = topButton("退出");
        logout.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) {
                try { post("/api/desktop", param("op", "logout")); } catch (Exception ignore) { }
                sessionCookie = null; me = null; showCard("login");
            }
        });
        actions.add(avatar); actions.add(userLabel); actions.add(themeButton); actions.add(logout);
        top.add(actions, BorderLayout.EAST);
        right.add(top, BorderLayout.NORTH);

        contentCards = new CardLayout();
        contentPanel = new JPanel(contentCards);
        contentPanel.putClientProperty("ft.theme.canvas", Boolean.TRUE);
        contentPanel.setBackground(canvasColor());

        // 流程清单追踪提醒（PRD 四模块）放在最前，作为主界面
        flowPanels = new FlowPanels(new FlowPanels.Api() {
            @Override public Map<String, Object> call(String op, Map<String, String> params) throws Exception {
                ApiResult r = post("/api/desktop", withOp(op, params));
                check(r);
                return r.json == null ? new LinkedHashMap<String, Object>() : r.json;
            }
            @Override public String currentUser() {
                return me == null ? "" : String.valueOf(me.get("display_name"));
            }
            @Override public Color panel() { return theme.panel; }
            @Override public Color alternate() { return theme.alternate; }
            @Override public Color text() { return theme.text; }
            @Override public Color border() { return theme.border; }
            @Override public Color primary() { return theme == Theme.DARK ? new Color(96, 165, 250) : BLUE_600; }
            @Override public Color success() { return theme.success; }
            @Override public Color warning() { return theme.warning; }
            @Override public Color danger() { return theme.danger; }
        });

        contentPanel.add(flowPanels.buildBoard(), "board");
        contentPanel.add(flowPanels.buildTaskForm(), "new");
        contentPanel.add(flowPanels.buildTemplates(), "templates");
        contentPanel.add(flowPanels.buildReminders(), "reminders");
        contentPanel.add(buildCustomers(), "customers");
        contentPanel.add(buildContacts(), "contacts");
        contentPanel.add(buildDashboard(), "overview");
        contentPanel.add(buildSettings(), "settings");
        right.add(contentPanel, BorderLayout.CENTER);

        statusBar = new JLabel("  就绪");
        statusBar.setBorder(BorderFactory.createEmptyBorder(6, 18, 6, 8));
        right.add(statusBar, BorderLayout.SOUTH);

        mainPanel.add(right, BorderLayout.CENTER);

        // 测试钩子：-Dft.tab=<索引> 指定初始页面，便于无人值守逐页截图
        String tabIdx = System.getProperty("ft.tab");
        int start = 0;
        if (tabIdx != null) {
            try { start = Integer.parseInt(tabIdx.trim()); } catch (NumberFormatException ignore) { }
        }
        navigateTo(start);

        refreshDashboard();
        refreshCustomers();
        refreshContacts();
        applyTheme(theme, false);   // 主界面是后建的，补做一次全树配色
    }

    /** 顶栏次按钮：浅底描边 + 主色文字，随主题切换配色（由 applyTheme 统一刷新）。 */
    private JButton topButton(String text) {
        JButton b = new JButton(text);
        b.putClientProperty("ft.top.button", Boolean.TRUE);
        b.setFont(appFont(Font.PLAIN, FS_BODY));
        configureButton(b, theme.panel, BLUE_600, theme.border, false, 8);
        return b;
    }

    private String safeUserName() {
        if (me == null) return "";
        Object n = me.get("display_name");
        if (n == null) n = me.get("username");
        return n == null ? "" : String.valueOf(n);
    }

    /** 侧栏分组标题：小字号、低对比，仅用于分组，不参与导航。 */
    private JLabel sideGroupLabel(String text) {
        JLabel l = new JLabel(text);
        l.setFont(appFont(Font.BOLD, FS_META));
        l.setForeground(new Color(148, 170, 199));
        l.putClientProperty("ft.theme.fixedForeground", Boolean.TRUE);
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        l.setBorder(BorderFactory.createEmptyBorder(0, 22, 6, 0));
        return l;
    }

    /** 构建左侧导航栏：Logo + 分组导航 + 底部版本信息（两种主题下都保持深色底浅色字）。 */
    private JPanel buildSidebar() {
        JPanel side = new JPanel();
        side.setLayout(new BoxLayout(side, BoxLayout.Y_AXIS));
        side.setPreferredSize(new Dimension(232, 0));
        side.setBackground(sidebarBg());
        side.putClientProperty("ft.theme.fixedBackground", Boolean.TRUE);

        // Logo 区：76px 高 + 底部细分隔线
        JPanel logo = new JPanel(new FlowLayout(FlowLayout.LEFT, 16, 18));
        logo.setOpaque(false);
        logo.setAlignmentX(Component.LEFT_ALIGNMENT);
        logo.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(255, 255, 255, 22)));
        JLabel mark = new JLabel("F", JLabel.CENTER) {
            @Override protected void paintComponent(java.awt.Graphics g) {
                java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(BLUE_600);
                g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 10, 10);
                g2.dispose();
                super.paintComponent(g);
            }
        };
        mark.setOpaque(false);
        mark.setForeground(Color.WHITE);
        mark.putClientProperty("ft.theme.fixedForeground", Boolean.TRUE);
        mark.setFont(appFont(Font.BOLD, 19));
        mark.setPreferredSize(new Dimension(40, 40));
        JPanel names = new JPanel();
        names.setLayout(new BoxLayout(names, BoxLayout.Y_AXIS));
        names.setOpaque(false);
        JLabel brand = new JLabel("FreightTracker");
        brand.setForeground(Color.WHITE);
        brand.putClientProperty("ft.theme.fixedForeground", Boolean.TRUE);
        brand.setFont(appFont(Font.BOLD, FS_H2));
        JLabel sub = new JLabel("货代流程清单追踪");
        sub.setForeground(new Color(191, 207, 227));
        sub.putClientProperty("ft.theme.fixedForeground", Boolean.TRUE);
        sub.setFont(appFont(Font.PLAIN, FS_META));
        names.add(brand);
        names.add(Box.createVerticalStrut(3));
        names.add(sub);
        logo.add(mark);
        logo.add(names);
        side.add(logo);
        side.add(Box.createVerticalStrut(14));

        // 导航项：分组标题 + 42px 高按钮，留白更充足
        navButtons.clear();
        for (int i = 0; i < NAV_TITLES.length; i++) {
            if (i == 0) side.add(sideGroupLabel("工作台"));
            if (i == 4) side.add(sideGroupLabel("客户管理"));
            if (i == 7) side.add(sideGroupLabel("系统"));
            NavButton b = new NavButton(NAV_ICONS[i], NAV_TITLES[i], i);
            b.setAlignmentX(Component.LEFT_ALIGNMENT);
            b.setMaximumSize(new Dimension(Integer.MAX_VALUE, 42));
            b.setPreferredSize(new Dimension(232, 42));
            navButtons.add(b);
            side.add(b);
        }

        side.add(Box.createVerticalGlue());

        // 底部信息
        JPanel foot = new JPanel();
        foot.setLayout(new BoxLayout(foot, BoxLayout.Y_AXIS));
        foot.setOpaque(false);
        foot.setAlignmentX(Component.LEFT_ALIGNMENT);
        foot.setBorder(BorderFactory.createEmptyBorder(10, 18, 14, 12));
        JLabel company = new JLabel("FreightTracker");
        company.setForeground(Color.WHITE);
        company.putClientProperty("ft.theme.fixedForeground", Boolean.TRUE);
        company.setFont(company.getFont().deriveFont(10.5f));
        JLabel ver = new JLabel("v" + Config.VERSION + " · 本地数据 · 独立版");
        ver.setForeground(Color.WHITE);
        ver.putClientProperty("ft.theme.fixedForeground", Boolean.TRUE);
        ver.setFont(ver.getFont().deriveFont(10f));
        foot.add(company);
        foot.add(Box.createVerticalStrut(3));
        foot.add(ver);
        side.add(foot);

        return side;
    }

    /** 侧边栏导航按钮：自绘背景与选中竖条，避免 LAF/主题递归着色造成深底黑字。 */
    private final class NavButton extends JButton {
        private final int index;
        private boolean active;

        NavButton(String icon, String text, int index) {
            super(icon + "   " + text);
            this.index = index;
            setHorizontalAlignment(JLabel.LEFT);
            setBorderPainted(false);
            setContentAreaFilled(false);
            setFocusPainted(false);
            setOpaque(false);
            setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
            setFont(appFont(Font.PLAIN, FS_BODY));
            setBorder(BorderFactory.createEmptyBorder(0, 22, 0, 12));
            putClientProperty("ft.theme.fixedForeground", Boolean.TRUE);
            addActionListener(new ActionListener() {
                @Override public void actionPerformed(ActionEvent e) { navigateTo(NavButton.this.index); }
            });
        }

        void setActive(boolean a) {
            active = a;
            // 深色边栏上一律白字；选中项加粗并带琥珀竖条
            setForeground(Color.WHITE);
            setFont(appFont(a ? Font.BOLD : Font.PLAIN, FS_BODY));
            repaint();
        }

        @Override protected void paintComponent(java.awt.Graphics g) {
            java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
            Color bg = active ? sidebarActiveBg()
                    : (getModel().isRollover() ? sidebarHoverBg() : sidebarBg());
            g2.setColor(bg);
            g2.fillRect(0, 0, getWidth(), getHeight());
            if (active) {
                g2.setColor(ACCENT2);
                g2.fillRect(0, 0, 3, getHeight());
            }
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** 切换主内容页并同步导航高亮与顶栏标题。 */
    private void navigateTo(int idx) {
        if (contentPanel == null || contentCards == null) return;
        if (idx < 0 || idx >= NAV_KEYS.length) idx = 0;
        currentNav = idx;
        contentCards.show(contentPanel, NAV_KEYS[idx]);
        if (pageTitleLabel != null) pageTitleLabel.setText(NAV_TITLES[idx]);
        restyleSidebar();
    }

    /** 主题切换后重绘侧边栏（导航文字颜色与背景必须显式重置）。 */
    private void restyleSidebar() {
        if (sidebarPanel != null) sidebarPanel.setBackground(sidebarBg());
        for (NavButton b : navButtons) {
            // SwingUtilities.updateComponentTreeUI 会重装 LAF 默认值，可能把按钮恢复成
            // 不透明+浅色底；这里强制回到自绘模式，避免深色侧边栏上出现白底浅字。
            b.setContentAreaFilled(false);
            b.setBorderPainted(false);
            b.setFocusPainted(false);
            b.setOpaque(false);
            b.setBackground(sidebarBg());
            b.setActive(b.index == currentNav);
        }
        if (pageTitleLabel != null) {
            pageTitleLabel.setForeground(theme.topbarFg);
            pageTitleLabel.putClientProperty("ft.theme.fixedForeground", Boolean.TRUE);
        }
        if (statusBar != null) statusBar.setForeground(theme.text);
        if (sidebarPanel != null) sidebarPanel.repaint();
    }

    private Color sidebarBg() {
        return theme == Theme.DARK ? new Color(15, 21, 32) : new Color(30, 58, 95);
    }

    private Color sidebarHoverBg() {
        return theme == Theme.DARK ? new Color(28, 38, 56) : new Color(45, 90, 140);
    }

    private Color sidebarActiveBg() {
        return theme == Theme.DARK ? new Color(36, 52, 74) : new Color(59, 111, 160);
    }

    private Color accentColor() {
        return theme == Theme.DARK ? new Color(97, 155, 255) : PRIMARY;
    }

    /** 页面外壳：统一 24px 留白 + 标题/副标题层级，卡片浮在浅灰画布上。 */
    private JPanel pageShell(String title, String subtitle, JComponent content, JComponent actions) {
        JPanel page = new JPanel(new BorderLayout(0, 18));
        page.putClientProperty("ft.theme.canvas", Boolean.TRUE);
        page.setBorder(BorderFactory.createEmptyBorder(26, 30, 26, 30));

        JPanel head = new JPanel(new BorderLayout(0, 5));
        head.setOpaque(false);
        JLabel h = new JLabel(title);
        h.setFont(appFont(Font.BOLD, FS_H1));
        h.setForeground(theme.text);
        JLabel sub = new JLabel(subtitle);
        sub.setFont(appFont(Font.PLAIN, FS_BODY));
        sub.setForeground(theme.muted);
        head.add(h, BorderLayout.NORTH);
        head.add(sub, BorderLayout.CENTER);
        page.add(head, BorderLayout.NORTH);
        page.add(content, BorderLayout.CENTER);
        if (actions != null) {
            JPanel bar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
            bar.setOpaque(false);
            bar.add(actions);
            page.add(bar, BorderLayout.SOUTH);
        }
        return page;
    }

    /** 内容卡片：白底 + 12px 圆角 + 1px 浅描边 + 极轻阴影。 */
    private JPanel sectionCard(LayoutManager layout, JComponent content) {
        JPanel card = new JPanel(layout);
        card.setBackground(theme.panel);
        card.setBorder(cardBorder(theme.border));
        if (content != null) card.add(content, BorderLayout.CENTER);
        return card;
    }

    private JPanel buildDashboard() {
        dashboardArea = new JTextArea();
        dashboardArea.setEditable(false);
        dashboardArea.setFont(appFont(Font.PLAIN, FS_H2));
        dashboardArea.setLineWrap(true);
        JScrollPane areaScroll = new JScrollPane(dashboardArea);
        areaScroll.setBorder(BorderFactory.createEmptyBorder());

        JButton refresh = new JButton("刷新概览");
        refresh.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { refreshDashboard(); }
        });
        return pageShell("系统概览", "本机数据与服务运行状况一览",
                sectionCard(new BorderLayout(), areaScroll), refresh);
    }

    private JPanel buildCustomers() {
        customerModel = new DefaultTableModel(new String[]{
                "ID", "编号", "名称", "简称", "状态", "国家", "版本"}, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        customerTable = new JTable(customerModel);
        JScrollPane tableScroll = new JScrollPane(customerTable);
        tableScroll.setBorder(BorderFactory.createEmptyBorder());
        JPanel tableCard = sectionCard(new BorderLayout(), tableScroll);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        JButton add = new JButton("＋ 新增客户");
        JButton edit = new JButton("编辑");
        JButton del = new JButton("删除");
        JButton refresh = new JButton("刷新");
        add.putClientProperty("ft.button.primary", Boolean.TRUE);
        del.putClientProperty("ft.button.danger", Boolean.TRUE);
        actions.add(add); actions.add(edit); actions.add(del); actions.add(refresh);
        JPanel p = pageShell("客户档案", "维护客户基础信息、状态与国家代码", tableCard, actions);

        add.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { customerDialog(-1); }
        });
        edit.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) {
                int r = customerTable.getSelectedRow();
                if (r < 0) { JOptionPane.showMessageDialog(frame, "请先选中一行"); return; }
                customerDialog(r);
            }
        });
        del.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) {
                int r = customerTable.getSelectedRow();
                if (r < 0) { JOptionPane.showMessageDialog(frame, "请先选中一行"); return; }
                String id = String.valueOf(customerModel.getValueAt(r, 0));
                if (JOptionPane.showConfirmDialog(frame, "确认删除该客户？", "确认", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
                try {
                    Map<String, String> q = new LinkedHashMap<String, String>();
                    q.put("op", "customer_delete"); q.put("id", id);  // 桌面端：客户删除 → op=customer_delete
                    ApiResult res = post("/api/desktop", q);
                    check(res);
                    refreshCustomers(); status("已删除客户");
                } catch (Exception ex) { error(ex); }
            }
        });
        refresh.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { refreshCustomers(); }
        });
        return p;
    }

    private JPanel buildContacts() {
        contactModel = new DefaultTableModel(new String[]{
                "ID", "客户ID", "姓名", "职务", "手机", "邮箱", "版本"}, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        contactTable = new JTable(contactModel);
        JScrollPane tableScroll = new JScrollPane(contactTable);
        tableScroll.setBorder(BorderFactory.createEmptyBorder());
        JPanel tableCard = sectionCard(new BorderLayout(), tableScroll);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        JButton add = new JButton("＋ 新增联系人");
        JButton del = new JButton("删除");
        JButton refresh = new JButton("刷新");
        add.putClientProperty("ft.button.primary", Boolean.TRUE);
        del.putClientProperty("ft.button.danger", Boolean.TRUE);
        actions.add(add); actions.add(del); actions.add(refresh);
        JPanel p = pageShell("联系人", "客户对接人、职务与联系方式", tableCard, actions);

        add.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { contactDialog(); }
        });
        del.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) {
                int r = contactTable.getSelectedRow();
                if (r < 0) { JOptionPane.showMessageDialog(frame, "请先选中一行"); return; }
                String id = String.valueOf(contactModel.getValueAt(r, 0));
                if (JOptionPane.showConfirmDialog(frame, "确认删除该联系人？", "确认", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
                try {
                    Map<String, String> q = new LinkedHashMap<String, String>();
                    q.put("op", "contact_delete"); q.put("id", id);
                    check(post("/api/desktop", q));
                    refreshContacts(); status("已删除联系人");
                } catch (Exception ex) { error(ex); }
            }
        });
        refresh.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { refreshContacts(); }
        });
        return p;
    }

    private JPanel buildSettings() {
        JTextArea t = new JTextArea(
                "版本：" + Config.VERSION + "\n"
                + "配置目录：" + Config.home().getAbsolutePath() + "\n"
                + "运行模式：独立本地版（数据仅保存在本机，不连接任何远端服务）\n"
                + "界面形态：Swing 原生桌面窗口（不打开浏览器）\n"
                + "服务架构：内嵌 Tomcat 9 + Servlet/JSP + JDBC + Filter + Listener + Session\n"
                + "数据库：SQL Server LocalDB（本机实例）\n"
                + "界面主题：" + ("dark".equals(Config.uiTheme()) ? "暗色" : "浅色") + "\n");
        t.setEditable(false);
        t.setLineWrap(true);
        t.setFont(appFont(Font.PLAIN, FS_BODY));
        JPanel infoCard = sectionCard(new BorderLayout(), t);

        keyDropZone = new JPanel(new BorderLayout());
        keyDropZone.setPreferredSize(new Dimension(620, 96));
        keyDropZone.setMaximumSize(new Dimension(820, 96));
        keyDropZone.setBorder(BorderFactory.createCompoundBorder(
                roundedBorder(theme.border, 10),
                BorderFactory.createEmptyBorder(14, 18, 14, 18)));
        keyDropHint = new JLabel("将 32 字节本机密钥文件（ft-key-v1: 文本或原始密钥）拖到此处；密钥内容不会显示");
        keyDropHint.setHorizontalAlignment(JLabel.CENTER);
        keyDropHint.setFont(appFont(Font.PLAIN, FS_BODY));
        keyDropHint.setForeground(theme.muted);
        keyDropZone.add(keyDropHint, BorderLayout.CENTER);
        keyDropZone.setTransferHandler(new KeyFileTransferHandler());
        JPanel keyCard = sectionCard(new BorderLayout(), keyDropZone);

        JPanel stack = new JPanel();
        stack.setLayout(new BoxLayout(stack, BoxLayout.Y_AXIS));
        stack.setOpaque(false);
        JLabel keyTitle = new JLabel("密钥文件导入");
        keyTitle.setFont(appFont(Font.BOLD, FS_H2));
        keyTitle.setForeground(theme.text);
        keyTitle.setAlignmentX(Component.LEFT_ALIGNMENT);
        stack.add(keyTitle);
        stack.add(Box.createVerticalStrut(10));
        keyCard.setAlignmentX(Component.LEFT_ALIGNMENT);
        stack.add(keyCard);
        JPanel body = new JPanel(new BorderLayout(0, 24));
        body.setOpaque(false);
        body.add(infoCard, BorderLayout.CENTER);
        body.add(stack, BorderLayout.SOUTH);

        return pageShell("系统设置", "版本信息、运行环境与密钥管理", body, null);
    }

    // ---------------- 数据刷新 ----------------

    private void refreshDashboard() {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final Map<String, Object> m = Json.obj(post("/api/desktop", param("op", "dashboard")).body);
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override public void run() {
                            StringBuilder sb = new StringBuilder();
                            sb.append("系统概览\n");
                            sb.append("────────────────────────────\n");
                            sb.append("应用版本      ").append(Json.str(m, "version", "")).append('\n');
                            sb.append("客户总数      ").append(Json.num(m, "customers", 0)).append('\n');
                            sb.append("联系人总数    ").append(Json.num(m, "contacts", 0)).append('\n');
                            sb.append("系统用户      ").append(Json.num(m, "users", 0)).append('\n');
                            sb.append("在线用户      ").append(Json.num(m, "online", 0)).append('\n');
                            sb.append("运行模式      独立本地版（数据仅保存在本机）").append('\n');
                            sb.append("数据库结构    ").append(Json.str(m, "schema", "")).append('\n');
                            dashboardArea.setText(sb.toString());
                            status("概览已刷新");
                        }
                    });
                } catch (final Exception ex) { SwingUtilities.invokeLater(new Runnable() { @Override public void run() { error(ex); } }); }
            }
        }, "ft-dash").start();
    }

    private void refreshCustomers() {
        if (customerModel == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final Map<String, Object> m = Json.obj(post("/api/desktop", param("op", "customer_list")).body);  // 桌面端：客户列表 → op=customer_list
                    final List<?> items = m.get("items") instanceof List ? (List<?>) m.get("items") : new ArrayList<Object>();
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override public void run() {
                            customerModel.setRowCount(0);
                            for (Object o : items) {
                                @SuppressWarnings("unchecked") Map<String, Object> r = (Map<String, Object>) o;
                                customerModel.addRow(new Object[]{
                                        s(r.get("id")), s(r.get("code")), s(r.get("name")),
                                        s(r.get("short_name")), s(r.get("status")), s(r.get("country_code")),
                                        s(r.get("row_version"))});
                            }
                            status("客户 " + customerModel.getRowCount() + " 条");
                        }
                    });
                } catch (final Exception ex) { SwingUtilities.invokeLater(new Runnable() { @Override public void run() { error(ex); } }); }
            }
        }, "ft-cust").start();
    }

    private void refreshContacts() {
        if (contactModel == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final Map<String, Object> m = Json.obj(post("/api/desktop", param("op", "contact_list")).body);
                    final List<?> items = m.get("items") instanceof List ? (List<?>) m.get("items") : new ArrayList<Object>();
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override public void run() {
                            contactModel.setRowCount(0);
                            for (Object o : items) {
                                @SuppressWarnings("unchecked") Map<String, Object> r = (Map<String, Object>) o;
                                contactModel.addRow(new Object[]{
                                        s(r.get("id")), s(r.get("customer_id")), s(r.get("name")),
                                        s(r.get("role_type")), s(r.get("mobile")), s(r.get("email")),
                                        s(r.get("row_version"))});
                            }
                            status("联系人 " + contactModel.getRowCount() + " 条");
                        }
                    });
                } catch (final Exception ex) { SwingUtilities.invokeLater(new Runnable() { @Override public void run() { error(ex); } }); }
            }
        }, "ft-cont").start();
    }

    // ---------------- 弹窗表单 ----------------

    private void customerDialog(final int row) {
        Map<String, String> init = new LinkedHashMap<String, String>();
        final String id;
        final String rv;
        if (row >= 0) {
            id = s(customerModel.getValueAt(row, 0));
            rv = s(customerModel.getValueAt(row, 6));
            init.put("code", s(customerModel.getValueAt(row, 1)));
            init.put("name", s(customerModel.getValueAt(row, 2)));
            init.put("short_name", s(customerModel.getValueAt(row, 3)));
            init.put("status", s(customerModel.getValueAt(row, 4)));
            init.put("country_code", s(customerModel.getValueAt(row, 5)));
        } else { id = null; rv = "0"; init.put("status", "potential"); }

        final JTextField code = new JTextField(init.get("code"), 20);
        final JTextField name = new JTextField(init.get("name"), 20);
        final JTextField shortName = new JTextField(value(init, "short_name"), 20);
        final JTextField status = new JTextField(value(init, "status"), 20);
        final JTextField country = new JTextField(value(init, "country_code"), 20);
        final JTextField remark = new JTextField(20);

        JPanel form = new JPanel(new java.awt.GridLayout(0, 2, 8, 8));
        form.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        form.add(new JLabel("客户编号 *")); form.add(code);
        form.add(new JLabel("客户名称 *")); form.add(name);
        form.add(new JLabel("简称")); form.add(shortName);
        form.add(new JLabel("状态(potential/active/inactive)")); form.add(status);
        form.add(new JLabel("国家代码")); form.add(country);
        form.add(new JLabel("备注")); form.add(remark);

        if (JOptionPane.showConfirmDialog(frame, form, id == null ? "新增客户" : "编辑客户",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;

        try {
            Map<String, String> q = new LinkedHashMap<String, String>();
            q.put("op", "customer_save");  // 桌面端：客户新增/编辑 → op=customer_save
            if (id != null) { q.put("id", id); q.put("row_version", rv); }
            q.put("code", code.getText().trim());
            q.put("name", name.getText().trim());
            q.put("short_name", shortName.getText().trim());
            q.put("status", status.getText().trim());
            q.put("country_code", country.getText().trim());
            q.put("remark", remark.getText().trim());
            check(post("/api/desktop", q));
            refreshCustomers(); status("客户已保存");
        } catch (Exception ex) { error(ex); }
    }

    private void contactDialog() {
        final JTextField custId = new JTextField(20);
        final JTextField name = new JTextField(20);
        final JTextField role = new JTextField("other", 20);
        final JTextField mobile = new JTextField(20);
        final JTextField email = new JTextField(20);

        JPanel form = new JPanel(new java.awt.GridLayout(0, 2, 8, 8));
        form.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        form.add(new JLabel("客户ID *（可从客户管理复制）")); form.add(custId);
        form.add(new JLabel("姓名 *")); form.add(name);
        form.add(new JLabel("职务(role_type)")); form.add(role);
        form.add(new JLabel("手机号")); form.add(mobile);
        form.add(new JLabel("邮箱")); form.add(email);

        if (JOptionPane.showConfirmDialog(frame, form, "新增联系人",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
        try {
            Map<String, String> q = new LinkedHashMap<String, String>();
            q.put("op", "contact_save");
            q.put("customer_id", custId.getText().trim());
            q.put("name", name.getText().trim());
            q.put("role_type", role.getText().trim());
            q.put("mobile", mobile.getText().trim());
            q.put("email", email.getText().trim());
            check(post("/api/desktop", q));
            refreshContacts(); status("联系人已保存");
        } catch (Exception ex) { error(ex); }
    }

    // ---------------- HTTP 客户端 ----------------

    private static Map<String, String> param(String k, String v) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put(k, v);
        return m;
    }

    private static final class ApiResult {
        int status;
        String body;
        String cookie;
        Map<String, Object> json;
    }

    /** 给参数集加上 op，且不修改传入的 Map。 */
    private static Map<String, String> withOp(String op, Map<String, String> params) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        if (params != null) m.putAll(params);
        m.put("op", op);
        return m;
    }

    private ApiResult post(String path, Map<String, String> params) throws Exception {
        StringBuilder data = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (data.length() > 0) data.append('&');
            data.append(URLEncoder.encode(e.getKey(), "UTF-8")).append('=')
                .append(URLEncoder.encode(e.getValue() == null ? "" : e.getValue(), "UTF-8"));
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(BASE + path).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(60000);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
        if (sessionCookie != null) conn.setRequestProperty("Cookie", sessionCookie);
        OutputStream os = conn.getOutputStream();
        os.write(data.toString().getBytes(StandardCharsets.UTF_8));
        os.close();

        String setCookie = conn.getHeaderField("Set-Cookie");
        if (setCookie != null) {
            int semi = setCookie.indexOf(';');
            sessionCookie = semi > 0 ? setCookie.substring(0, semi) : setCookie;
        }

        ApiResult r = new ApiResult();
        r.status = conn.getResponseCode();
        InputStream in = r.status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        if (in != null) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
        }
        conn.disconnect();
        r.body = new String(bos.toByteArray(), StandardCharsets.UTF_8);
        try { r.json = Json.obj(r.body); } catch (Exception ignore) { }
        return r;
    }

    private static void check(ApiResult r) throws Exception {
        if (r.status < 200 || r.status >= 300) {
            String err = r.json != null ? Json.str(r.json, "err", r.body) : r.body;
            throw new IllegalStateException(err);
        }
    }

    // ---------------- 工具 ----------------

    private void showCard(String name) {
        CardLayout cl = (CardLayout) cardRoot.getLayout();
        cl.show(cardRoot, name);
        if ("main".equals(name)) frame.setTitle(Config.APP_NAME + " — 主界面");
    }

    private void status(String s) { if (statusBar != null) statusBar.setText("  " + s); }

    private void error(Exception e) {
        e.printStackTrace();
        JOptionPane.showMessageDialog(frame, e.getMessage(), "操作失败", JOptionPane.ERROR_MESSAGE);
    }

    private void confirmExit() {
        if (JOptionPane.showConfirmDialog(frame, "确认退出 " + Config.APP_NAME + "？\n数据已保存到本机，下次启动可继续使用。",
                "退出", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
            reminderScheduler.shutdownNow();
            frame.dispose();
            System.exit(0);
        }
    }

    // ---------------- 主题切换 ----------------

    private void toggleTheme() {
        applyTheme(theme == Theme.DARK ? Theme.LIGHT : Theme.DARK, true);
        status("主题已切换为" + (theme == Theme.DARK ? "暗色" : "浅色"));
    }

    private void updateThemeButton() {
        if (themeButton != null) {
            themeButton.setText(theme == Theme.DARK ? "切换到浅色" : "切换到暗色");
        }
    }

    /** 只更新颜色与 LAF 默认值，不重建窗口 / 不重新登录。 */
    private void applyTheme(Theme t, boolean persist) {
        theme = t;
        if (persist) {
            try { Config.setUiTheme(t == Theme.DARK ? "dark" : "light"); }
            catch (Exception e) { /* 配置写失败不影响本次显示 */ }
        }

        installFonts();

        UIManager.put("Panel.background", t.panel);
        UIManager.put("Panel.foreground", t.text);
        UIManager.put("Label.foreground", t.text);
        UIManager.put("Button.background", t.alternate);
        UIManager.put("Button.foreground", t.buttonText);
        UIManager.put("TextField.background", t.input);
        UIManager.put("TextField.foreground", t.text);
        UIManager.put("PasswordField.background", t.input);
        UIManager.put("PasswordField.foreground", t.text);
        UIManager.put("TextArea.background", t.input);
        UIManager.put("TextArea.foreground", t.text);
        UIManager.put("Table.background", t.panel);
        UIManager.put("Table.foreground", t.text);
        UIManager.put("Table.gridColor", t.border);
        UIManager.put("Table.selectionBackground", t.selectedBg);
        UIManager.put("Table.selectionForeground", t.selectedFg);
        UIManager.put("TableHeader.background", t.alternate);
        UIManager.put("TableHeader.foreground", t.text);
        UIManager.put("TabbedPane.background", t.panel);
        UIManager.put("TabbedPane.foreground", t.text);
        UIManager.put("TabbedPane.contentAreaColor", t.panel);
        // 标签栏文字在暗色下不可见的根因：Metal LAF 用下列键控制选中/未选中标签文字，
        // 只设 TabbedPane.foreground 不够——未选中标签会退回默认黑色，在深色背景上完全看不清。
        UIManager.put("TabbedPane.selectedTabLabelForeground", t.text);
        UIManager.put("TabbedPane.unselectedTabLabelForeground", t.text);
        UIManager.put("TabbedPane.selectedTabTextForeground", t.text);
        UIManager.put("TabbedPane.disabledForeground", t.border);
        UIManager.put("TabbedPane.tabAreaBackground", t.alternate);
        UIManager.put("TabbedPane.selectHighlight", t.selectedBg);
        UIManager.put("TabbedPane.darkShadow", t.border);
        UIManager.put("TabbedPane.shadow", t.border);
        UIManager.put("TabbedPane.highlight", t.border);
        UIManager.put("TabbedPane.light", t.border);
        UIManager.put("ScrollPane.background", t.panel);
        UIManager.put("Viewport.background", t.panel);
        UIManager.put("OptionPane.background", t.panel);
        UIManager.put("OptionPane.messageForeground", t.text);
        // 下拉框、勾选框、进度条、分隔条等：仅设置已创建组件不够，
        // 弹层（下拉列表）是运行时新建的，必须同时给出 LAF 默认值。
        UIManager.put("ComboBox.background", t.input);
        UIManager.put("ComboBox.foreground", t.text);
        UIManager.put("ComboBox.selectionBackground", t.selectedBg);
        UIManager.put("ComboBox.selectionForeground", t.selectedFg);
        UIManager.put("List.background", t.input);
        UIManager.put("List.foreground", t.text);
        UIManager.put("List.selectionBackground", t.selectedBg);
        UIManager.put("List.selectionForeground", t.selectedFg);
        UIManager.put("CheckBox.background", t.panel);
        UIManager.put("CheckBox.foreground", t.text);
        UIManager.put("RadioButton.background", t.panel);
        UIManager.put("RadioButton.foreground", t.text);
        UIManager.put("ProgressBar.background", t.alternate);
        UIManager.put("ProgressBar.foreground", accentColor());
        UIManager.put("TitledBorder.titleColor", t.text);
        UIManager.put("SplitPane.background", t.panel);
        UIManager.put("SplitPaneDivider.background", t.alternate);
        UIManager.put("ScrollBar.track", t.panel);
        UIManager.put("ScrollBar.thumb", t.alternate);
        UIManager.put("ToolTip.background", t.alternate);
        UIManager.put("ToolTip.foreground", t.text);

        SwingUtilities.updateComponentTreeUI(frame);
        applyColors(cardRoot, t);
        if (loginCard != null) {
            loginCard.setBackground(t.panel);
            loginCard.setBorder(BorderFactory.createCompoundBorder(
                    cardBorder(t.border), BorderFactory.createEmptyBorder(6, 12, 6, 12)));
        }
        // updateComponentTreeUI 会重装 LAF 默认表头，重新覆盖一次
        fixTableHeader(customerTable);
        fixTableHeader(contactTable);
        // 流程模块自建组件需跟随主题，否则暗色下出现深色字配深色底。
        // 只对内容区着色：侧边栏是固定深色底，不能被通用着色覆盖成浅底黑字。
        if (flowPanels != null) flowPanels.applyTheme(contentPanel);
        if (topPanel != null) {
            topPanel.setBackground(topBarColor());
            topPanel.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 1, 0, t.border),
                    BorderFactory.createEmptyBorder(0, 26, 0, 22)));
        }
        if (themeButton != null) configureButton(themeButton, t.panel, t.text, t.border, false, 8);
        if (userLabel != null) userLabel.setText(safeUserName());
        restyleSidebar();
        updateThemeButton();
        frame.repaint();
    }

    /** 统一 Swing 默认字体：正文 Microsoft YaHei 13px，表头加粗。 */
    private static void installFonts() {
        Font body = appFont(Font.PLAIN, 13);
        Font bold = appFont(Font.BOLD, 13);
        String[] keys = { "Label.font", "Button.font", "TextField.font", "PasswordField.font",
                "TextArea.font", "TextPane.font", "EditorPane.font", "ComboBox.font", "List.font",
                "CheckBox.font", "RadioButton.font", "MenuItem.font", "Menu.font", "ToolTip.font",
                "OptionPane.font", "Table.font", "Tree.font", "Panel.font", "TabbedPane.font" };
        for (String k : keys) UIManager.put(k, body);
        UIManager.put("TableHeader.font", bold);
        UIManager.put("TitledBorder.font", bold);
    }

    private void applyColors(Component c, Theme t) {
        if (c == null) return;
        if (c instanceof JPanel) {
            if (isThemeFixed(c, "ft.theme.canvas")) {
                ((JPanel) c).setBackground(canvasColor());
            } else if (!isThemeFixed(c, "ft.theme.fixedBackground")) {
                ((JPanel) c).setBackground(t.panel);
            }
        }
        if (c instanceof JTabbedPane) {
            JTabbedPane tp = (JTabbedPane) c;
            tp.setBackground(t.panel);
            tp.setForeground(t.text);
            tp.setOpaque(true);
            for (int i = 0; i < tp.getTabCount(); i++) {
                tp.setBackgroundAt(i, i == tp.getSelectedIndex() ? t.selectedBg : t.alternate);
                // 显式设置每个标签的前景色：仅靠 UIManager 默认值对已创建的标签不生效，
                // 未选中标签会保持黑色文字，在暗色背景上无法辨认。
                tp.setForegroundAt(i, t.text);
                Component tab = tp.getTabComponentAt(i);
                if (tab != null) tab.setForeground(t.text);
            }
            // 重绘标签区域，确保 LAF 缓存的颜色被刷新
            tp.repaint();
        }
        if (c instanceof JScrollPane) ((JScrollPane) c).getViewport().setBackground(t.panel);
        if (c instanceof JTable) {
            styleTable((JTable) c, t.panel, t.alternate, t.selectedBg, t.selectedFg, t.text, t.border);
        }
        if (c instanceof JTextComponent) {
            JTextComponent text = (JTextComponent) c;
            boolean readOnly = c instanceof JTextArea && !((JTextArea) c).isEditable();
            text.setBackground(readOnly ? t.panel : t.input);
            text.setForeground(t.text);
            text.setCaretColor(t.text);
            text.setDisabledTextColor(t.text);
        }
        if (c instanceof JLabel && !isThemeFixed(c, "ft.theme.fixedForeground")) {
            // 规则：文字颜色取决于「文字周围的实际底色」——浅底黑字、深底白字。
            Color local = effectiveBackground(c);
            ((JLabel) c).setForeground(isLight(local) ? Color.BLACK : Color.WHITE);
        }
        if (c instanceof JComboBox) {
            JComboBox<?> box = (JComboBox<?>) c;
            box.setBackground(t.input);
            box.setForeground(t.text);
        }
        if (c instanceof JCheckBox) {
            ((JCheckBox) c).setBackground(t.panel);
            ((JCheckBox) c).setForeground(t.text);
        }
        if (c instanceof javax.swing.JProgressBar) {
            javax.swing.JProgressBar bar = (javax.swing.JProgressBar) c;
            bar.setBackground(t.alternate);
            bar.setForeground(accentColor());
            bar.setBorderPainted(false);
        }
        if (c instanceof JButton && !(c instanceof NavButton)) {
            JButton b = (JButton) c;
            // 固定背景的按钮（登录页/顶栏）保持自身配色，其余统一为次按钮样式
            boolean fixedBg = isThemeFixed(c, "ft.theme.fixedBackground");
            Color bg = fixedBg ? b.getBackground() : t.alternate;
            Color fg = isThemeFixed(c, "ft.theme.fixedForeground")
                    ? b.getForeground() : (isLight(bg) ? t.text : Color.WHITE);
            if (Boolean.TRUE.equals(b.getClientProperty("ft.button.primary"))) {
                bg = BLUE_600; fg = Color.WHITE;
            } else if (Boolean.TRUE.equals(b.getClientProperty("ft.button.danger"))) {
                bg = t.danger; fg = Color.WHITE;
            }
            configureButton(b, bg, fg, fixedBg ? bg : t.border,
                    Boolean.TRUE.equals(b.getClientProperty("ft.button.primary"))
                            || Boolean.TRUE.equals(b.getClientProperty("ft.button.danger")), 8);
        }
        if (c == keyDropZone) {
            keyDropZone.setBackground(t.alternate);
            keyDropZone.setBorder(BorderFactory.createCompoundBorder(
                    roundedBorder(t.border, 10),
                    BorderFactory.createEmptyBorder(14, 18, 14, 18)));
        }
        if (c instanceof Container) {
            for (Component child : ((Container) c).getComponents()) applyColors(child, t);
        }
    }

    private static boolean isThemeFixed(Component c, String key) {
        return c instanceof JComponent && Boolean.TRUE.equals(((JComponent) c).getClientProperty(key));
    }

    /** 向上查找实际不透明底色，用于判断「文字周围的背景」是深还是浅。 */
    private static Color effectiveBackground(Component c) {
        Component cur = c;
        while (cur != null) {
            if (cur.isOpaque() && cur.getBackground() != null) return cur.getBackground();
            cur = cur.getParent();
        }
        return Color.WHITE;
    }

    /** 亮度判断：返回 true 表示浅色底，应配黑字。 */
    private static boolean isLight(Color c) {
        if (c == null) return true;
        return (0.2126 * c.getRed() + 0.7152 * c.getGreen() + 0.0722 * c.getBlue()) / 255d > 0.55;
    }

    /** 表头：Windows LAF 会保留浅色表头，必须用显式渲染器保证浅底黑字/深底白字。 */
    private void fixTableHeader(JTable table) {
        if (table == null || table.getTableHeader() == null) return;
        JTableHeader header = table.getTableHeader();
        header.setOpaque(true);
        header.setDefaultRenderer(new javax.swing.table.DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object value,
                    boolean selected, boolean focus, int row, int column) {
                JLabel l = (JLabel) super.getTableCellRendererComponent(t, value, selected, focus, row, column);
                l.setOpaque(true);
                l.setBackground(theme.alternate);
                l.setForeground(isLight(theme.alternate) ? Color.BLACK : Color.WHITE);
                l.setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(0, 0, 1, 0, theme.border),
                        BorderFactory.createEmptyBorder(4, 6, 4, 6)));
                return l;
            }
        });
        header.repaint();
    }

    // ---------------- 密钥文件拖拽导入 ----------------

    /** 只接收本地文件列表；不执行文件、不解析脚本、不展示密钥内容。 */
    private final class KeyFileTransferHandler extends TransferHandler {
        @Override public boolean canImport(TransferSupport support) {
            return support.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
        }

        @Override public boolean importData(TransferSupport support) {
            if (!canImport(support)) return false;
            try {
                Transferable tr = support.getTransferable();
                @SuppressWarnings("unchecked") List<File> files =
                        (List<File>) tr.getTransferData(DataFlavor.javaFileListFlavor);
                if (files == null || files.isEmpty()) return false;
                handleKeyFile(files.get(0));
                return true;
            } catch (Exception e) {
                showImportError("拖入文件读取失败：" + safeImportMessage(e));
                return false;
            }
        }
    }

    private void handleKeyFile(final File file) {
        if (file == null) return;
        status("正在导入密钥文件…");
        new Thread(new Runnable() {
            @Override public void run() {
                final String[] result = new String[2];
                try { result[0] = LocalKey.importKeyFile(file); }
                catch (Exception e) { result[1] = safeImportMessage(e); }
                SwingUtilities.invokeLater(new Runnable() {
                    @Override public void run() {
                        if (result[1] == null) {
                            JOptionPane.showMessageDialog(frame, "导入成功。\n密钥类型：" + result[0],
                                    "密钥导入", JOptionPane.INFORMATION_MESSAGE);
                            status("密钥导入成功：" + result[0]);
                        } else {
                            showImportError("导入失败：" + result[1]);
                        }
                    }
                });
            }
        }, "ft-key-import").start();
    }

    private void showImportError(String message) {
        JOptionPane.showMessageDialog(frame, message, "密钥导入", JOptionPane.ERROR_MESSAGE);
        status("密钥导入失败");
    }

    private static String safeImportMessage(Exception e) {
        String m = e == null ? null : e.getMessage();
        return m == null || m.isEmpty() ? "文件格式或内容不符合要求" : m;
    }

    private static String s(Object o) { return o == null ? "" : String.valueOf(o); }
    private static String value(Map<String, String> m, String k) { return m.get(k) == null ? "" : m.get(k); }

    public static void main(String[] args) throws Exception {
        Config.init();
        UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        UiDefaults.install();
        installFonts();
        new DesktopApp().show();
    }
}
