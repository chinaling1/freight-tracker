package ft.app.ui;

import ft.app.ui.view.FlowModeView;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JComponent;
import javax.swing.BoxLayout;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;

/**
 * 自定义流程模式管理面板。
 *
 * <p>职责：让用户自主新增流程模式、编辑模式节点，而不是只能用内置四种模板。
 * 与 {@link FlowPanels} 解耦：本类只依赖 {@link FlowPanels.Api} 端口（由 FlowPresenterBridge 实现，
 * 转发给 FlowModePresenter），不直接访问数据库、不持有宿主的 Session 或窗口引用；
 * 本类实现 {@link FlowModeView}，模式列表与节点由 FlowModePresenter 异步加载后经 EDT 回调渲染，
 * 源码中不出现 op 字符串。</p>
 *
 * <p>时间语义：节点的 offset 表示「距任务启动的小时数」，首节点通常为 0。
 * 本面板所有输入框标签均使用「距启动小时」，避免出现「提前」这类倒推语义。</p>
 *
 * <p>典型调用链：
 * 用户点「流程模板 → 自定义模式」→ 本面板 build() → bridge.loadModes(this) → FlowModePresenter 读模式列表
 * → EDT 回调 setModes → 选中模式 → bridge.loadModeNodes(this, modeId) → 读节点 → EDT 回调 setNodes
 * → 新增/编辑 → bridge.modeNodeAdd/Update/Delete 写库。</p>
 */
public final class FlowModePanel implements FlowModeView {

    private final FlowPanels.Api api;
    private final DefaultListModel<String> modeItems = new DefaultListModel<String>();
    private final JList<String> modeList = new JList<String>(modeItems);
    /** 节点列表容器：布局必须在构造时绑定到本面板自身（不能把 BoxLayout 绑到临时 new JPanel()）。 */
    private final JPanel nodePanel = new JPanel();
    private final List<String> modeIds = new ArrayList<String>();
    private int selected = -1;

    /** 构造：仅保存回调，不发起任何网络或数据库访问。 */
    public FlowModePanel(FlowPanels.Api api) {
        this.api = api;
        // BoxLayout 必须绑定到 nodePanel 自身；若绑到临时 JPanel 或使用默认 FlowLayout，
        // 首次加载节点会抛 AWTError: BoxLayout can't be shared 或把多行节点横向排开。
        nodePanel.setLayout(new BoxLayout(nodePanel, BoxLayout.Y_AXIS));
    }

    /** 构建完整面板：左侧模式列表 + 右侧节点编辑。 */
    public JPanel build() {
        JPanel root = new JPanel(new BorderLayout(12, 12));
        root.setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));

        modeList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        modeList.setFont(modeList.getFont().deriveFont(Font.PLAIN, 14f));
        modeList.addListSelectionListener(new javax.swing.event.ListSelectionListener() {
            @Override public void valueChanged(javax.swing.event.ListSelectionEvent e) {
                if (!e.getValueIsAdjusting()) selectMode(modeList.getSelectedIndex());
            }
        });

        JPanel left = new JPanel(new BorderLayout(8, 8));
        left.add(new JLabel("自定义流程模式"), BorderLayout.NORTH);
        left.add(new JScrollPane(modeList), BorderLayout.CENTER);

        JPanel leftBar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton add = new JButton("新增模式");
        add.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { createMode(); }
        });
        JButton del = new JButton("删除模式");
        del.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { deleteMode(); }
        });
        leftBar.add(add); leftBar.add(del);
        left.add(leftBar, BorderLayout.SOUTH);

        JPanel rightInner = new JPanel(new BorderLayout(8, 8));
        rightInner.add(new JLabel("流程节点（距任务启动小时数）"), BorderLayout.NORTH);
        rightInner.add(new JScrollPane(nodePanel), BorderLayout.CENTER);

        JPanel rightBar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton addNode = new JButton("新增节点");
        addNode.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { addNode(); }
        });
        JButton refresh = new JButton("刷新");
        refresh.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { refreshModes(); }
        });
        rightBar.add(addNode); rightBar.add(refresh);
        rightInner.add(rightBar, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, rightInner);
        split.setResizeWeight(0.3);
        root.add(split, BorderLayout.CENTER);

        applyTheme(root);
        refreshModes();
        return root;
    }

    /**
     * 读取模式列表并填充左侧列表：交 FlowModePresenter 异步加载（loadModes），
     * 返回后在 EDT 回调 {@link #setModes(List)} 渲染，再选中首项加载节点。
     */
    private void refreshModes() {
        api.loadModes(this);
    }

    /**
     * FlowModeView.setModes 实现：重建左侧模式列表（名称 [编码]），默认选中首项触发节点加载；
     * 列表为空时清空右侧节点区。由 FlowModePresenter.load 在 EDT 回调。
     */
    @Override public void setModes(List<Map<String, Object>> modes) {
        try {
            modeItems.clear();
            modeIds.clear();
            if (modes != null) {
                for (Map<String, Object> m : modes) {
                    modeIds.add(String.valueOf(m.get("id")));
                    modeItems.addElement(str(m.get("name")) + "  [" + str(m.get("code")) + "]");
                }
            }
            if (!modeItems.isEmpty()) {
                modeList.setSelectedIndex(0);
                selectMode(0);
            } else {
                nodePanel.removeAll();
                nodePanel.revalidate();
            }
        } catch (Exception e) {
            showError(e);
        }
    }

    /** 选中一个模式后加载其节点。 */
    private void selectMode(int index) {
        if (index < 0 || index >= modeIds.size()) return;
        selected = index;
        loadNodes();
    }

    /**
     * 读取当前选中模式的节点：交 FlowModePresenter 异步加载（loadModeNodes），
     * 返回后在 EDT 回调 {@link #setNodes(List)} 渲染为可编辑行。
     */
    private void loadNodes() {
        if (selected < 0) return;
        api.loadModeNodes(this, modeIds.get(selected));
    }

    /**
     * FlowModeView.setNodes 实现：清空右侧节点区并重建每行可编辑控件（名称 / 距启动小时 / 删除）。
     * 由 FlowModePresenter.loadNodes 在 EDT 回调（列表已完成 nodes 键提取）。
     */
    @Override public void setNodes(List<Map<String, Object>> nodes) {
        try {
            nodePanel.removeAll();
            if (nodes != null) {
                int i = 1;
                for (Map<String, Object> n : nodes) {
                    nodePanel.add(nodeRow(i++, n));
                }
            }
            nodePanel.revalidate();
            nodePanel.repaint();
        } catch (Exception e) {
            showError(e);
        }
    }

    /** 单个节点的可编辑行：名称 + 距启动小时 + 删除。 */
    private JPanel nodeRow(final int no, Map<String, Object> node) {
        final String nodeId = str(node.get("id"));
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        row.add(new JLabel(String.format("%2d.", no)));
        final JTextField name = new JTextField(str(node.get("name")), 20);
        final JTextField hours = new JTextField(String.valueOf(node.get("offset_from_start_hours")), 6);
        row.add(name);
        row.add(new JLabel("距启动(小时)"));
        row.add(hours);
        JButton save = new JButton("保存");
        save.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) {
                try {
                    Map<String, String> p = params();
                    p.put("id", nodeId);
                    p.put("name", name.getText().trim());
                    p.put("offset_hours", hours.getText().trim());
                    api.modeNodeUpdate(p);
                    loadNodes();
                } catch (Exception ex) { showError(ex); }
            }
        });
        JButton del = new JButton("删除");
        del.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) {
                int ok = JOptionPane.showConfirmDialog(row, "确认删除该节点？", "删除节点", JOptionPane.YES_NO_OPTION);
                if (ok != JOptionPane.YES_OPTION) return;
                try {
                    Map<String, String> p = params();
                    p.put("id", nodeId);
                    api.modeNodeDelete(p);
                    loadNodes();
                } catch (Exception ex) { showError(ex); }
            }
        });
        row.add(save); row.add(del);
        return row;
    }

    /** 弹出新增模式对话框。 */
    private void createMode() {
        JTextField code = new JTextField(16);
        JTextField name = new JTextField(20);
        JComboBox<String> biz = new JComboBox<String>(new String[]{ "普通柜", "危险品柜", "国内海运", "国外海运" });
        JTextField desc = new JTextField(24);
        JPanel form = new JPanel();
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
        form.add(labeled("模式编码", code));
        form.add(Box.createVerticalStrut(6));
        form.add(labeled("模式名称", name));
        form.add(Box.createVerticalStrut(6));
        form.add(labeled("业务类型", biz));
        form.add(Box.createVerticalStrut(6));
        form.add(labeled("说明", desc));
        int ok = JOptionPane.showConfirmDialog(null, form, "新增自定义流程模式", JOptionPane.OK_CANCEL_OPTION);
        if (ok != JOptionPane.OK_OPTION) return;
        if (code.getText().trim().isEmpty() || name.getText().trim().isEmpty()) {
            JOptionPane.showMessageDialog(null, "模式编码和名称不能为空");
            return;
        }
        try {
            Map<String, String> p = params();
            p.put("code", code.getText().trim());
            p.put("name", name.getText().trim());
            p.put("biz_type", str(biz.getSelectedItem()));
            p.put("scope", "global");
            p.put("status", "draft");
            p.put("description", desc.getText().trim());
            api.modeCreate(p);
            refreshModes();
        } catch (Exception e) { showError(e); }
    }

    /** 删除当前模式（二次确认）。 */
    private void deleteMode() {
        if (selected < 0) {
            JOptionPane.showMessageDialog(null, "请先选择一个模式");
            return;
        }
        int ok = JOptionPane.showConfirmDialog(null, "确认删除选中的流程模式？", "删除模式", JOptionPane.YES_NO_OPTION);
        if (ok != JOptionPane.YES_OPTION) return;
        try {
            Map<String, String> p = params();
            p.put("id", modeIds.get(selected));
            api.modeDelete(p);
            selected = -1;
            refreshModes();
        } catch (Exception e) { showError(e); }
    }

    /** 给当前模式新增节点。 */
    private void addNode() {
        if (selected < 0) {
            JOptionPane.showMessageDialog(null, "请先选择或新建一个流程模式");
            return;
        }
        JTextField name = new JTextField(20);
        JTextField hours = new JTextField("0", 6);
        JTextField duration = new JTextField("30", 6);
        JPanel form = new JPanel();
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
        form.add(labeled("节点名称", name));
        form.add(Box.createVerticalStrut(6));
        form.add(labeled("距启动小时", hours));
        form.add(Box.createVerticalStrut(6));
        form.add(labeled("预计耗时(分钟)", duration));
        int ok = JOptionPane.showConfirmDialog(null, form, "新增流程节点", JOptionPane.OK_CANCEL_OPTION);
        if (ok != JOptionPane.OK_OPTION) return;
        if (name.getText().trim().isEmpty()) {
            JOptionPane.showMessageDialog(null, "节点名称不能为空");
            return;
        }
        try {
            Map<String, String> p = params();
            p.put("mode_id", modeIds.get(selected));
            p.put("node_key", "n" + System.currentTimeMillis());
            p.put("name", name.getText().trim());
            p.put("offset_hours", hours.getText().trim());
            p.put("duration_minutes", duration.getText().trim());
            p.put("reminder", "1");
            api.modeNodeAdd(p);
            loadNodes();
        } catch (Exception e) { showError(e); }
    }

    /* ---------------- 辅助 ---------------- */

    private JPanel labeled(String label, JComponent field) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT));
        p.add(new JLabel(label + "："));
        p.add(field);
        return p;
    }

    private Map<String, String> params() {
        return new LinkedHashMap<String, String>();
    }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o); }

    private void showError(Exception e) {
        showError(e == null ? null : e.getMessage());
    }

    /** FlowModeView.showError 实现：沿用原「操作失败：… / 错误」弹窗文案。 */
    @Override public void showError(String message) {
        JOptionPane.showMessageDialog(null, "操作失败：" + message, "错误", JOptionPane.ERROR_MESSAGE);
    }

    /** 主题跟随：本面板建好后由宿主递归着色，这里只处理自建组件的个性色。 */
    public void applyTheme(Component c) {
        if (c == null) return;
        if (c instanceof JPanel) ((JPanel) c).setBackground(api.panel());
        if (c instanceof JLabel) ((JLabel) c).setForeground(api.text());
        if (c instanceof JButton) {
            ((JButton) c).setBackground(api.alternate());
            ((JButton) c).setForeground(api.text());
            ((JButton) c).setOpaque(true);
        }
        if (c instanceof JTextField) {
            ((JTextField) c).setBackground(api.panel());
            ((JTextField) c).setForeground(api.text());
            ((JTextField) c).setCaretColor(api.text());
        }
        if (c instanceof JList) {
            ((JList<?>) c).setBackground(api.panel());
            ((JList<?>) c).setForeground(api.text());
        }
        if (c instanceof java.awt.Container) {
            for (Component child : ((java.awt.Container) c).getComponents()) applyTheme(child);
        }
    }
}
