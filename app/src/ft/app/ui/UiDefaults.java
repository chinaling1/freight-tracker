package ft.app.ui;

import java.awt.Color;
import java.awt.Font;

import javax.swing.UIManager;

/**
 * 全局 Swing 界面默认值：保证所有标准组件（尤其是 JOptionPane 按钮、标签、输入框）
 * 在 Windows 浅色/暗色主题下都有清晰可读的前景色与背景色。
 *
 * <p>背景：系统 LAF 会从 Windows 主题读取控件前景色，暗色主题下可能出现「浅色按钮底 +
 * 白色文字」导致按钮文字肉眼不可见（首次口令弹窗、退出确认、删除确认、密钥导入结果等）。
 * 主界面按钮已使用 {@code BasicButtonUI} 并显式配色；此处补齐标准对话框与常用控件的
 * UIManager 默认值，避免同类问题在任意弹窗中复现。</p>
 *
 * <p>调用时机：在 {@code UIManager.setLookAndFeel(...)} 之后、创建任何界面组件之前调用一次。</p>
 */
public final class UiDefaults {

    /** 正文深色（与主界面 INK 保持一致）。 */
    private static final Color INK = new Color(15, 23, 42);
    /** 次要文字色。 */
    private static final Color MUTED = new Color(100, 116, 139);
    /** 次级按钮底色。 */
    private static final Color BUTTON_BG = new Color(241, 245, 249);
    /** 按钮按下/选中底色。 */
    private static final Color BUTTON_SELECTED = new Color(226, 232, 240);
    /** 禁用文字色。 */
    private static final Color DISABLED = new Color(148, 163, 184);
    /** 界面字体：Windows 自带微软雅黑，避免默认字体缺字或过小。 */
    private static final String UI_FONT = "Microsoft YaHei";

    private UiDefaults() {}

    /** 安装全局界面默认值（幂等，可重复调用）。 */
    public static void install() {
        Font plain = new Font(UI_FONT, Font.PLAIN, 13);
        String[] fontKeys = {
                "Button.font", "Label.font", "OptionPane.messageFont", "OptionPane.buttonFont",
                "TextField.font", "TextArea.font", "CheckBox.font", "RadioButton.font",
                "ComboBox.font", "Table.font", "TableHeader.font", "TitledBorder.font",
                "Menu.font", "MenuItem.font", "ToolTip.font", "List.font", "TabbedPane.font"
        };
        for (String key : fontKeys) UIManager.put(key, plain);

        // 按钮：显式深色文字 + 浅色底，彻底避免暗色主题下「浅底白字」
        UIManager.put("Button.foreground", INK);
        UIManager.put("Button.background", BUTTON_BG);
        UIManager.put("Button.disabledText", DISABLED);
        UIManager.put("Button.select", BUTTON_SELECTED);
        UIManager.put("Button.focus", new Color(0, 0, 0, 0));

        // 标准对话框（JOptionPane）：白底深字；按钮沿用上面的高对比默认值
        UIManager.put("OptionPane.background", Color.WHITE);
        UIManager.put("OptionPane.messageForeground", INK);
        UIManager.put("Panel.background", Color.WHITE);

        // 常用文本组件
        UIManager.put("Label.foreground", INK);
        UIManager.put("Label.disabledForeground", MUTED);
        UIManager.put("CheckBox.foreground", INK);
        UIManager.put("RadioButton.foreground", INK);
        UIManager.put("ComboBox.foreground", INK);
        UIManager.put("ComboBox.background", Color.WHITE);
        UIManager.put("TextField.foreground", INK);
        UIManager.put("TextField.background", Color.WHITE);
        UIManager.put("TextArea.foreground", INK);
        UIManager.put("Table.foreground", INK);
    }
}
