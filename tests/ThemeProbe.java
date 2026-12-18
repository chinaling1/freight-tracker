import ft.app.ui.DesktopApp;
import javax.swing.AbstractButton;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Field;

public class ThemeProbe {
    public static void main(String[] args) throws Exception {
        System.setProperty("ft.home", System.getenv("APPDATA") + "/FreightTracker");
        Class.forName("ft.app.Config").getMethod("init").invoke(null);
        DesktopApp app = new DesktopApp();
        java.lang.reflect.Field ff = DesktopApp.class.getDeclaredField("frame");
        ff.setAccessible(true);
        javax.swing.JFrame frame = (javax.swing.JFrame) ff.get(app);
        walk(frame, 0);
    }
    static void walk(Component c, int depth) {
        if (c instanceof AbstractButton) {
            AbstractButton b = (AbstractButton) c;
            System.out.println("BUTTON text=[" + b.getText() + "] bg=" + b.getBackground()
                    + " fg=" + b.getForeground() + " opaque=" + b.isOpaque());
        }
        if (c instanceof Container) for (Component ch : ((Container) c).getComponents()) walk(ch, depth + 1);
    }
}
