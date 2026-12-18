package ft.app.ui;

import ft.app.Config;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.io.File;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.plaf.basic.BasicButtonUI;

/**
 * 首次启动／重置口令时的图形提示。
 *
 * <p><b>职责</b>：面向没有计算机经验的用户，把管理员口令直接显示在屏幕上，支持一键复制，
 * 不要求用户去 %APPDATA% 里找文件，也不要求读懂控制台。
 *
 * <p><b>与其他类的关系</b>：依赖 {@link Config} 获取应用名称与口令留档文件路径；
 * 由启动入口／重置口令流程调用。
 *
 * <p><b>典型调用链</b>：首次启动（或重置口令）→ 生成管理员账号 →
 * {@link #showCredential(String, String, String, boolean)} → 切到 EDT → {@code build()}
 * → 口令写入剪贴板并弹出模态对话框 → 用户登录。
 *
 * <p><b>线程约定</b>：必须在 EDT 上构建界面，本方法内部已自行切到 EDT，可直接从启动主线程调用。
 *
 * <p><b>安全约定</b>：任何情况下都不把口令写入日志。
 */
public final class CredentialDialog {

    /** 口令留档文件（受 ACL 保护，供用户事后查阅）。 */
    private static final String CREDENTIAL_FILE = "initial-admin.txt";

    /** 界面配色：显式指定，避免系统主题（暗色/高对比度）下按钮文字不可见。 */
    private static final Color TEXT = new Color(15, 23, 42);
    private static final Color PRIMARY = new Color(37, 99, 235);
    private static final Color PRIMARY_HOVER = new Color(29, 78, 216);
    private static final Color SECONDARY = new Color(241, 245, 249);
    private static final Color SECONDARY_HOVER = new Color(226, 232, 240);
    private static final Color BORDER = new Color(203, 213, 225);
    private static final String UI_FONT = "Microsoft YaHei";

    private CredentialDialog() {}

    /**
     * 弹出初始口令对话框（异步，调用方不会被阻塞）。
     *
     * @param username 管理员用户名
     * @param password 明文口令，仅本次显示并复制到剪贴板，绝不写日志
     * @param url      登录页地址（独立本地版内嵌登录界面，保留参数以兼容调用方）
     * @param reset    true 表示这是重置口令而非首次启动，只影响提示文案
     * @return 无返回值
     * @throws 不向外抛出异常：无图形环境直接返回，弹窗失败被捕获并忽略
     * @sideEffect 向 EDT 提交构建任务；成功后口令进入系统剪贴板并出现模态窗口
     */
    public static void showCredential(final String username, final String password,
                                      final String url, final boolean reset) {
        // 无图形环境（--selftest / CI / 无头服务）直接跳过，不能因此阻断启动
        if (java.awt.GraphicsEnvironment.isHeadless()) return;
        try {
            SwingUtilities.invokeLater(new Runnable() {
                public void run() { build(username, password, reset); }
            });
        } catch (Throwable ignore) {
            // 弹窗失败不影响启动；口令仍可通过受 ACL 保护的 initial-admin.txt 找回。
            // 安全底线：任何情况下都不把口令写入日志。
        }
    }

    /** 在 EDT 上构建并显示对话框（私有辅助方法，供 showCredential 调用）。 */
    private static void build(String username, String password, boolean reset) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Throwable ignore) { }
        UiDefaults.install();

        final JDialog dialog = new JDialog((java.awt.Frame) null, Config.APP_NAME, true);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        JPanel root = new JPanel(new BorderLayout(0, 14));
        root.setBackground(Color.WHITE);
        root.setBorder(BorderFactory.createEmptyBorder(22, 26, 20, 26));

        JLabel title = new JLabel(reset ? "管理员口令已重置" : "欢迎使用 " + Config.APP_NAME);
        title.setFont(new Font(UI_FONT, Font.BOLD, 22));
        title.setForeground(TEXT);
        root.add(title, BorderLayout.NORTH);

        StringBuilder body = new StringBuilder();
        body.append(reset
                ? "已为管理员账号生成新的口令。\n\n"
                : "首次启动，已为您自动创建管理员账号。\n\n");
        body.append("请用下面的账号登录。口令只显示这一次，请妥善保管：\n\n");
        body.append("    用户名： ").append(username).append('\n');
        body.append("    口　令： ").append(password).append("\n\n");
        body.append("口令已自动复制到剪贴板，可直接粘贴。\n");
        body.append("为了您的数据安全，请不要把口令发给他人。\n\n");
        File credentialFile = Config.file(CREDENTIAL_FILE);
        body.append("如需再次查看，可打开文件：\n").append(credentialFile.getAbsolutePath());

        final JTextArea text = new JTextArea(body.toString());
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setBackground(new Color(248, 250, 252));
        text.setForeground(TEXT);
        text.setCaretColor(TEXT);
        text.setFont(new Font(UI_FONT, Font.PLAIN, 14));
        text.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER, 1),
                BorderFactory.createEmptyBorder(12, 14, 12, 14)));
        text.setPreferredSize(new Dimension(560, 280));
        root.add(text, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        buttons.setOpaque(false);

        final JButton copy = actionButton("复制口令", false);
        copy.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) {
                try {
                    Toolkit.getDefaultToolkit().getSystemClipboard()
                           .setContents(new StringSelection(password), null);
                    copy.setText("已复制");
                } catch (Throwable ignore) { }
            }
        });
        buttons.add(copy);

        JButton ok = actionButton("知道了", true);
        ok.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) { dialog.dispose(); }
        });
        buttons.add(ok);

        root.add(buttons, BorderLayout.SOUTH);

        dialog.setContentPane(root);
        dialog.pack();
        dialog.setLocationRelativeTo(null);
        dialog.setAlwaysOnTop(true);

        // 进入前先把口令放进剪贴板，用户即使直接点「知道了」也不会丢
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard()
                   .setContents(new StringSelection(password), null);
        } catch (Throwable ignore) { }

        dialog.setVisible(true);
    }

    /**
     * 构建文字清晰可见的按钮：显式使用 BasicButtonUI + 固定前景/背景色，
     * 不依赖系统 LAF（Windows 暗色主题下原生按钮可能出现浅底白字而看不清）。
     */
    private static JButton actionButton(String label, final boolean primary) {
        final JButton button = new JButton(label);
        button.setUI(new BasicButtonUI());
        button.setFont(new Font(UI_FONT, primary ? Font.BOLD : Font.PLAIN, 14));
        button.setForeground(primary ? Color.WHITE : TEXT);
        button.setBackground(primary ? PRIMARY : SECONDARY);
        button.setOpaque(true);
        button.setContentAreaFilled(true);
        button.setBorderPainted(true);
        button.setFocusPainted(false);
        button.setRolloverEnabled(true);
        button.setPreferredSize(new Dimension(116, 38));
        button.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(primary ? PRIMARY : BORDER, 1),
                BorderFactory.createEmptyBorder(6, 18, 6, 18)));
        button.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseEntered(java.awt.event.MouseEvent e) {
                button.setBackground(primary ? PRIMARY_HOVER : SECONDARY_HOVER);
            }
            @Override public void mouseExited(java.awt.event.MouseEvent e) {
                button.setBackground(primary ? PRIMARY : SECONDARY);
            }
        });
        return button;
    }
}
