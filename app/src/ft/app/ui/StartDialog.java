package ft.app.ui;

import ft.app.Config;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;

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
 * 常规启动提示弹窗（非首次启动）。
 *
 * <p><b>职责</b>：启动完成后以图形方式告知用户服务地址与登录账号，把"是否打开浏览器"的决定权交给用户。
 * 旧版本启动后会自动打开浏览器，对没有计算机经验的用户既不友好也不可控。
 *
 * <p><b>与其他类的关系</b>：依赖 {@link Config} 获取应用名称与初始口令文件路径；由应用启动入口调用，
 * 与 {@link CredentialDialog} 互补——本类用于日常启动，后者用于首次启动／重置口令时的提示。
 *
 * <p><b>典型调用链</b>：应用启动 → 后台服务就绪 → {@link #show(String, String)} → 切到 EDT
 * → {@code build()} → 弹出模态对话框 → 用户点「复制地址」／「打开登录页」／「知道了」。
 *
 * <p><b>线程约定</b>：内部自行切到 EDT，可直接从启动主线程调用；无图形环境直接跳过。
 */
public final class StartDialog {

    /** 登录页相对首页的路径。 */
    private static final String LOGIN_PATH = "login";
    /** 初始口令说明文件（随安装保留，供用户事后查阅）。 */
    private static final String CREDENTIAL_FILE = "initial-admin.txt";

    private StartDialog() {}

    /**
     * 显示常规启动提示（异步，调用方不会被阻塞）。
     *
     * @param url      首页地址，形如 {@code http://127.0.0.1:端口/}；用于展示、复制及拼接登录页地址
     * @param username 管理员账号名，仅用于展示
     * @return 无返回值
     * @throws 不向外抛出异常：无图形环境直接返回，界面构建失败被捕获并忽略
     * @sideEffect 向 EDT 提交一个构建对话框的任务；构建成功后屏幕上出现模态窗口
     */
    public static void show(final String url, final String username) {
        if (java.awt.GraphicsEnvironment.isHeadless()) return;
        try {
            SwingUtilities.invokeLater(new Runnable() {
                public void run() { build(url, username); }
            });
        } catch (Throwable ignore) {
            // 弹窗失败不影响软件运行；地址仍打印在日志里
        }
    }

    /** 在 EDT 上构建并显示对话框（私有辅助方法，供 show 调用）。 */
    private static void build(String url, String username) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Throwable ignore) { }

        final JDialog dialog = new JDialog((java.awt.Frame) null, Config.APP_NAME, true);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBorder(BorderFactory.createEmptyBorder(18, 20, 16, 20));

        JLabel title = new JLabel(Config.APP_NAME + " 已启动");
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize() + 5f));
        root.add(title, BorderLayout.NORTH);

        StringBuilder body = new StringBuilder();
        body.append("软件已在后台运行。请在浏览器中打开下面这个地址：\n\n");
        body.append("    ").append(url).append("\n\n");
        body.append("用户名：").append(username).append('\n');
        body.append("口令　：请查看首次启动时显示的窗口，或打开这个文件：\n");
        body.append("        ").append(Config.file(CREDENTIAL_FILE).getAbsolutePath()).append("\n\n");
        body.append("软件不会自动打开浏览器。需要登录时，点下面的「打开登录页」。\n");

        JTextArea text = new JTextArea(body.toString());
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        text.setBorder(BorderFactory.createEmptyBorder(4, 2, 4, 2));
        text.setPreferredSize(new Dimension(460, 190));
        root.add(text, BorderLayout.CENTER);

        JPanel buttons = new JPanel();
        buttons.setLayout(new BoxLayout(buttons, BoxLayout.X_AXIS));
        buttons.add(Box.createHorizontalGlue());

        JButton copy = new JButton("复制地址");
        copy.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) {
                try {
                    Toolkit.getDefaultToolkit().getSystemClipboard()
                           .setContents(new StringSelection(url), null);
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
                        java.awt.Desktop.getDesktop().browse(new java.net.URI(url + LOGIN_PATH));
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
        dialog.setVisible(true);
    }
}
