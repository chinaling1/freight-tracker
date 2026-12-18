package ft.app.ui;

import ft.app.Config;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.io.File;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/**
 * 首次启动／重置口令时的图形提示。
 *
 * <p><b>职责</b>：面向没有计算机经验的用户，把管理员口令直接显示在屏幕上，支持一键复制，
 * 不要求用户去 %APPDATA% 里找文件，也不要求读懂控制台。
 *
 * <p><b>与其他类的关系</b>：依赖 {@link Config} 获取应用名称与口令留档文件路径；
 * 由启动入口／重置口令流程调用，与 {@link StartDialog} 互补——本类只在口令新生成时弹出。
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

    private CredentialDialog() {}

    /**
     * 弹出初始口令对话框（异步，调用方不会被阻塞）。
     *
     * @param username 管理员用户名
     * @param password 明文口令，仅本次显示并复制到剪贴板，绝不写日志
     * @param url      登录页地址，供「打开登录页」按钮使用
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
                public void run() { build(username, password, url, reset); }
            });
        } catch (Throwable ignore) {
            // 弹窗失败不影响启动；口令仍可通过受 ACL 保护的 initial-admin.txt 找回。
            // 安全底线：任何情况下都不把口令写入日志。
        }
    }

    /** 在 EDT 上构建并显示对话框（私有辅助方法，供 showCredential 调用）。 */
    private static void build(String username, String password, String url, boolean reset) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Throwable ignore) { }

        final JDialog dialog = new JDialog((java.awt.Frame) null, Config.APP_NAME, true);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBorder(BorderFactory.createEmptyBorder(18, 20, 16, 20));

        JLabel title = new JLabel(reset ? "管理员口令已重置" : "欢迎使用 " + Config.APP_NAME);
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize() + 5f));
        root.add(title, BorderLayout.NORTH);

        StringBuilder body = new StringBuilder();
        body.append(reset
                ? "已为管理员账号生成新的口令。\n\n"
                : "首次启动，已为您自动创建管理员账号。\n\n");
        body.append("请用下面的账号登录。口令只显示这一次，请妥善保管：\n\n");
        body.append("    用户名： ").append(username).append('\n');
        body.append("    口令　： ").append(password).append("\n\n");
        body.append("口令已自动复制到剪贴板，可直接粘贴。\n");
        body.append("为了您的数据安全，请不要把口令发给他人。\n\n");
        File credentialFile = Config.file(CREDENTIAL_FILE);
        body.append("如需再次查看，可打开文件：\n").append(credentialFile.getAbsolutePath());

        JTextArea text = new JTextArea(body.toString());
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        text.setBorder(BorderFactory.createEmptyBorder(4, 2, 4, 2));
        text.setPreferredSize(new Dimension(460, 250));
        root.add(text, BorderLayout.CENTER);

        JPanel buttons = new JPanel();
        buttons.setLayout(new BoxLayout(buttons, BoxLayout.X_AXIS));
        buttons.add(Box.createHorizontalGlue());

        JButton copy = new JButton("复制口令");
        copy.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) {
                try {
                    Toolkit.getDefaultToolkit().getSystemClipboard()
                           .setContents(new StringSelection(password), null);
                    copy.setText("已复制");
                    copy.setEnabled(false);
                } catch (Throwable ignore) { }
            }
        });
        buttons.add(copy);
        buttons.add(Box.createHorizontalStrut(8));

        JButton open = new JButton("打开登录页");
        open.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) {
                dialog.dispose();
                try {
                    if (java.awt.Desktop.isDesktopSupported()
                            && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
                        java.awt.Desktop.getDesktop().browse(new java.net.URI(url));
                    }
                } catch (Throwable ignore) { }
            }
        });
        buttons.add(open);
        buttons.add(Box.createHorizontalStrut(8));

        JButton ok = new JButton("知道了");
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
}
