package ft.app.ui;

import ft.app.ui.view.FlowBoardView;
import ft.app.ui.view.FlowModeView;
import ft.app.ui.view.FlowReminderCountsView;
import ft.app.ui.view.FlowReminderView;
import ft.app.ui.view.FlowTemplateView;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.LayoutManager;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.RoundRectangle2D;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.DefaultCellEditor;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JList;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import javax.swing.event.TableModelEvent;
import javax.swing.event.TableModelListener;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.JTableHeader;

/**
 * 流程清单追踪提醒的四个界面模块（对应 PRD）。
 *
 * 设计原则：
 *   1. 不依赖 DesktopApp 的私有字段，通过回调接口与宿主交互（类型化用例方法 + 主题取色）。
 *   2. 所有颜色都来自宿主 Theme（api.panel/alternate/text/border/primary/danger/success），
 *      自建组件（看板列、任务卡片、进度条、标签、提醒卡片）统一登记到 themePainters，
 *      主题切换时重新上色，保证暗色模式下所有文字可读。
 *   3. 视觉结构对齐参考项目（Electron 版）：统计卡 + 业务类型标签 + 四列卡片看板 /
 *      2x2 模板卡片 / 纵向提醒卡片；业务逻辑与 API 调用保持原样。
 *
 * <p>本类同时实现 {@link FlowBoardView}/{@link FlowTemplateView}/{@link FlowReminderCountsView}，
 * 首屏与刷新由四个流程 Presenter 的异步 {@code load*} 方法驱动，经 {@code UiDispatcher} 切回 EDT
 * 后回调 setSummary/setTasks/setNodes/setTemplates/setReminders/setCounts 渲染；View 内不再拼 op 名。</p>
 */
public final class FlowPanels implements FlowBoardView, FlowTemplateView, FlowReminderCountsView {

    /**
     * 宿主回调（View→Presenter 的窄端口）：只暴露类型化的用例方法，op 名与参数键组装全部留在
     * Presenter 层（由 {@code FlowPresenterBridge} 实现并转发给四个流程 Presenter）。
     * 带 {@code load*} 前缀的方法为异步首屏/刷新入口，Presenter 取数后经 EDT 回调本类的 View 方法。
     */
    public interface Api {
        /**
         * 协议级兼容入口（契约 2.5.3）：按 op 透传调用，实现由 FlowPresenterBridge 提供并转调对应 Presenter。
         * 本类与 FlowModePanel 已全部改用下方类型化用例方法，不再调用本入口。
         */
        Map<String, Object> call(String op, Map<String, String> params) throws Exception;

        /* ---- 看板（FlowBoardPresenter） ---- */
        /** 看板四列统计（返回 counts 等服务端键）。 */
        Map<String, Object> summary(String biz) throws Exception;
        /** 任务列表（biz + status 筛选）。 */
        List<Map<String, Object>> tasks(String biz, String status) throws Exception;
        /** 某任务实例的节点清单。 */
        List<Map<String, Object>> taskNodes(String taskId) throws Exception;
        /** 提交节点状态（params: node_id/status）。 */
        Map<String, Object> nodeSet(Map<String, String> params) throws Exception;
        /** 节点改期（params: node_id/planned_at）。 */
        Map<String, Object> nodePlan(Map<String, String> params) throws Exception;
        /** 编辑任务（params: id/customer_* / container / cutoff / biz / start_date）。 */
        Map<String, Object> taskUpdate(Map<String, String> params) throws Exception;
        /** 新建任务（params: customer_* / biz / container / cutoff / start_date / remark）。 */
        Map<String, Object> taskCreate(Map<String, String> params) throws Exception;
        /** 客户下拉联想数据（返回 customers 键）。 */
        Map<String, Object> customers() throws Exception;
        /** 异步加载看板统计与任务列表，回调 {@link FlowBoardView}。 */
        void loadBoard(FlowBoardView view, String biz);
        /** 异步加载某任务节点清单，回调 {@link FlowBoardView#setNodes(List)}。 */
        void loadBoardNodes(FlowBoardView view, String taskId);

        /* ---- 模板与审计（FlowTemplatePresenter） ---- */
        /** 四种业务类型的全部标准模板。 */
        Map<String, Object> templates() throws Exception;
        /** 按业务类型读取模板。 */
        Map<String, Object> templates(String biz) throws Exception;
        /** 新增模板节点（params: biz/name/offset_hours/reminder）。 */
        Map<String, Object> tplNodeAdd(Map<String, String> params) throws Exception;
        /** 编辑模板节点（params: node_id/name/offset_hours/reminder）。 */
        Map<String, Object> tplNodeUpdate(Map<String, String> params) throws Exception;
        /** 模板节点上移/下移（params: node_id/direction）。 */
        Map<String, Object> tplNodeMove(Map<String, String> params) throws Exception;
        /** 删除模板节点（params: node_id）。 */
        Map<String, Object> tplNodeDelete(Map<String, String> params) throws Exception;
        /** 恢复内置模板节点（params: biz）。 */
        Map<String, Object> tplNodeRestore(Map<String, String> params) throws Exception;
        /** 某流程实例的流转审计记录。 */
        List<Map<String, Object>> transitions(String instanceId) throws Exception;
        /** 异步加载四种标准模板，回调 {@link FlowTemplateView#setTemplates(Map)}。 */
        void loadTemplates(FlowTemplateView view);

        /* ---- 提醒（FlowReminderPresenter） ---- */
        /** 提醒页完整数据（reminders + counts）。 */
        Map<String, Object> remindersData() throws Exception;
        /** 待办提醒列表。 */
        List<Map<String, Object>> reminders() throws Exception;
        /** 立即扫描提醒（返回 added/counts）。 */
        Map<String, Object> reminderScan() throws Exception;
        /** 稍后提醒（params: node_id/minutes）。 */
        Map<String, Object> snooze(Map<String, String> params) throws Exception;
        /** 提醒卡片「标记完成」：将节点置为 done。 */
        Map<String, Object> completeNode(String nodeId) throws Exception;
        /** 异步加载提醒列表与统计，回调提醒视图。 */
        void loadReminders(FlowReminderView view);

        /* ---- 自定义模式（FlowModePresenter） ---- */
        /** 自定义模式列表。 */
        List<Map<String, Object>> modes() throws Exception;
        /** 模式节点列表。 */
        List<Map<String, Object>> modeNodes(String modeId) throws Exception;
        /** 新增模式（params: code/name/biz_type/scope/status/description）。 */
        Map<String, Object> modeCreate(Map<String, String> params) throws Exception;
        /** 编辑模式（params: id/code/name/biz_type/scope/status/description）。 */
        Map<String, Object> modeUpdate(Map<String, String> params) throws Exception;
        /** 删除模式（params: id）。 */
        Map<String, Object> modeDelete(Map<String, String> params) throws Exception;
        /** 新增模式节点（params: mode_id/node_key/name/offset_hours/duration_minutes/reminder）。 */
        Map<String, Object> modeNodeAdd(Map<String, String> params) throws Exception;
        /** 编辑模式节点（params: id/name/offset_hours/...）。 */
        Map<String, Object> modeNodeUpdate(Map<String, String> params) throws Exception;
        /** 删除模式节点（params: id）。 */
        Map<String, Object> modeNodeDelete(Map<String, String> params) throws Exception;
        /** 按自定义模式创建任务（params: mode_id/customer_* / container / cutoff / start_date / remark）。 */
        Map<String, Object> taskFromMode(Map<String, String> params) throws Exception;
        /** 异步加载模式列表，回调 {@link FlowModeView#setModes(List)}。 */
        void loadModes(FlowModeView view);
        /** 异步加载指定模式的节点，回调 {@link FlowModeView#setNodes(List)}。 */
        void loadModeNodes(FlowModeView view, String modeId);

        /* ---- 主题/当前用户（View 关注点） ---- */
        String currentUser();
        Color panel();
        Color alternate();
        Color text();
        Color border();
        Color primary();
        Color danger();
        Color success();
        Color warning();
    }

    private static final String[] BIZ = { "全部", "普通柜", "危险品柜", "国内海运", "国外海运" };
    private static final String[] STATUS = { "draft", "running", "completed", "overdue" };
    private static final String[] STATUS_CN = { "待处理", "进行中", "已完成", "已逾期" };
    private static final String[] URGENCY = { "全部", "已逾期", "今日", "明日", "本周" };

    /** 等宽字体仅用于柜号/节点预览，正文统一走 DesktopApp.appFont（Microsoft YaHei 13px）。 */
    private static final Font MONO_FONT = new Font(Font.MONOSPACED, Font.PLAIN, 12);

    /** 看板单列宽度（四列 + 间距超过窗口宽度时出现横向滚动，符合参考项目表现）。 */
    private static final int COLUMN_WIDTH = 260;

    private final Api api;

    // 自建组件的主题重绘回调：结构组件 + 各模块动态内容的卡片
    private final List<Runnable> themePainters = new ArrayList<Runnable>();
    private final List<Runnable> statsPainters = new ArrayList<Runnable>();
    private final List<Runnable> boardPainters = new ArrayList<Runnable>();
    private final List<Runnable> tplPainters = new ArrayList<Runnable>();
    private final List<Runnable> reminderPainters = new ArrayList<Runnable>();

    // 模块一：任务看板
    private JPanel boardRoot;
    private String bizFilter = "全部";
    private String statusFocus = "";
    private JPanel statsRow;
    private ScrollRow boardColumns;
    private JTable taskTable;            // 隐藏的数据载体，保留原有选中行/编辑逻辑
    private DefaultTableModel taskModel;
    private final List<Map<String, Object>> taskRows = new ArrayList<Map<String, Object>>();
    private final List<String> taskIds = new ArrayList<String>();
    private String selectedInstanceId;
    /** 看板下方的节点清单：状态列可直接下拉修改，无需再输入节点 ID 查询。 */
    private JTable boardNodeTable;
    private DefaultTableModel boardNodeModel;
    private final List<String> boardNodeIds = new ArrayList<String>();

    // 模块三：模板卡片 + 节点明细 + 流转审计
    private JPanel tplGrid;
    private final List<String> templateBiz = new ArrayList<String>();
    private int tplIndex;
    private JTable tplNodeTable;
    private DefaultTableModel tplNodeModel;
    private final List<String> tplNodeIds = new ArrayList<String>();
    private final List<String> tplNodeKeys = new ArrayList<String>();
    private JLabel tplCount;
    private JComboBox<String> auditInstance;
    private final List<String> auditInstanceIds = new ArrayList<String>();
    private JTable auditTable;
    private DefaultTableModel auditModel;

    // 模块四：提醒通知
    private JPanel remindersRoot;
    private JPanel reminderList;
    private JComboBox<String> urgencyFilter;
    private JLabel overdueBadge;
    private int overdueCount;

    public FlowPanels(Api api) {
        this.api = api;
    }

    /** 给宿主做主题切换时递归着色：先走通用规则，再让自建组件按新配色重绘。 */
    public void applyTheme(Component c) {
        applyThemeColors(c);
        // updateComponentTreeUI 会重装 LAF 默认表头渲染器，必须在每次换肤后重新覆盖
        fixTableHeader(boardNodeTable);
        fixTableHeader(tplNodeTable);
        fixTableHeader(auditTable);
        runThemePainters();
    }

    private void applyThemeColors(Component c) {
        if (c == null) return;
        if (c instanceof JPanel) {
            boolean canvas = c instanceof javax.swing.JComponent && Boolean.TRUE.equals(
                    ((javax.swing.JComponent) c).getClientProperty("ft.theme.canvas"));
            ((JPanel) c).setBackground(canvas ? api.alternate() : api.panel());
        }
        if (c instanceof JLabel) ((JLabel) c).setForeground(api.text());
        if (c instanceof JButton) {
            ((JButton) c).setBackground(api.alternate());
            ((JButton) c).setForeground(api.text());
            ((JButton) c).setOpaque(true);
        }
        if (c instanceof JCheckBox) {
            ((JCheckBox) c).setBackground(api.panel());
            ((JCheckBox) c).setForeground(api.text());
        }
        if (c instanceof JTextField) {
            ((JTextField) c).setBackground(api.panel());
            ((JTextField) c).setForeground(api.text());
            ((JTextField) c).setCaretColor(api.text());
        }
        if (c instanceof JTextArea) {
            ((JTextArea) c).setBackground(api.panel());
            ((JTextArea) c).setForeground(api.text());
            ((JTextArea) c).setCaretColor(api.text());
        }
        if (c instanceof JComboBox) {
            styleCombo((JComboBox<?>) c);
        }
        if (c instanceof JTable) {
            // 统一行高 32px、斑马纹与选中态，避免默认 JTable 的呆板外观
            DesktopApp.styleTable((JTable) c, api.panel(), api.alternate(),
                    mix(api.panel(), api.primary(), 0.14), api.text(), api.text(), api.border());
        }
        if (c instanceof java.awt.Container) {
            for (Component child : ((java.awt.Container) c).getComponents()) applyThemeColors(child);
        }
        if (c instanceof javax.swing.JScrollPane) {
            applyThemeColors(((javax.swing.JScrollPane) c).getViewport().getView());
        }
    }

    private void runThemePainters() {
        runAll(themePainters);
        runAll(statsPainters);
        runAll(boardPainters);
        runAll(tplPainters);
        runAll(reminderPainters);
    }

    private static void runAll(List<Runnable> painters) {
        for (int i = 0; i < painters.size(); i++) painters.get(i).run();
    }

    /* ============ 模块一：任务看板 ============ */

    public JPanel buildBoard() {
        boardRoot = new JPanel(new BorderLayout(14, 16));
        boardRoot.putClientProperty("ft.theme.canvas", Boolean.TRUE);
        boardRoot.setBorder(BorderFactory.createEmptyBorder(22, 26, 20, 26));

        // ---- 顶部：业务类型标签 + 统计卡 ----
        JPanel header = new JPanel();
        header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));

        JPanel filterRow = new JPanel(new BorderLayout(8, 0));
        JPanel tabs = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        JLabel bizLabel = new JLabel("业务类型");
        bizLabel.setFont(font(12, Font.BOLD));
        tabs.add(bizLabel);
        for (final String b : BIZ) {
            final JButton tab = new JButton(b);
            tab.setFocusPainted(false);
            tab.addActionListener(new ActionListener() {
                @Override public void actionPerformed(ActionEvent e) {
                    bizFilter = b;
                    refreshBoard();
                }
            });
            themePainters.add(new Runnable() {
                @Override public void run() {
                    boolean active = b.equals(bizFilter);
                    styleButton(tab, active ? api.primary() : api.alternate(), active);
                }
            });
            tabs.add(tab);
        }
        filterRow.add(tabs, BorderLayout.WEST);

        JPanel refreshBox = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        JButton refresh = themedButton("刷新看板", false);  // 页面：刷新看板按钮
        refresh.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { refreshBoard(); }
        });
        refreshBox.add(refresh);
        filterRow.add(refreshBox, BorderLayout.EAST);
        header.add(filterRow);
        header.add(Box.createVerticalStrut(18));

        statsRow = new JPanel(new GridLayout(1, 5, 14, 0));  // 页面：统计卡容器（四列计数）
        header.add(statsRow);
        boardRoot.add(header, BorderLayout.NORTH);

        // ---- 隐藏的数据载体：保留原 JTable/模型，卡片点击同步选中行，原有方法继续可用 ----
        taskModel = new DefaultTableModel(new String[]{
                "任务号", "客户", "柜号", "业务类型", "状态", "节点进度", "截关时间"}, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        taskTable = new JTable(taskModel);
        taskTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);

        // ---- 主区：横向滚动的四列看板 ----
        boardColumns = new ScrollRow(new GridLayout(1, 4, 14, 0));
        JScrollPane boardScroll = new JScrollPane(boardColumns,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        boardScroll.setBorder(BorderFactory.createEmptyBorder());

        JPanel nodePanel = new JPanel(new BorderLayout(0, 6));  // 页面：节点清单容器
        JLabel nodeTitle = new JLabel("流程节点清单（选中任务卡片后可直接在「状态」列选择完成情况）");
        nodeTitle.setFont(font(12, Font.BOLD));
        nodePanel.add(nodeTitle, BorderLayout.NORTH);
        boardNodeModel = new DefaultTableModel(new String[]{ "节点", "状态", "计划时间" }, 0) {
            @Override public boolean isCellEditable(int r, int c) { return c == 1; }
            @Override public void setValueAt(Object v, int r, int c) {
                super.setValueAt(v, r, c);
                if (c != 1 || r < 0 || r >= boardNodeIds.size()) return;
                applyNodeStatus(boardNodeIds.get(r), String.valueOf(v));  // 页面：状态下拉一改就提交（无需再点按钮）
            }
        };
        boardNodeTable = new JTable(boardNodeModel);
        boardNodeTable.setRowHeight(26);
        boardNodeTable.setFont(font(12, Font.PLAIN));
        JComboBox<String> statusEditor = new JComboBox<String>(
                new String[]{ "待处理", "进行中", "已完成", "跳过" });
        styleCombo(statusEditor);
        themePainters.add(new Runnable() {
            @Override public void run() { styleCombo(statusEditor); }
        });
        DefaultCellEditor statusCell = new DefaultCellEditor(statusEditor);
        statusCell.setClickCountToStart(1);   // 单击即展开状态选择，不再需要双击
        boardNodeTable.getColumnModel().getColumn(1).setCellEditor(statusCell);
        boardNodeTable.getColumnModel().getColumn(1).setPreferredWidth(80);
        boardNodeTable.getColumnModel().getColumn(1).setMaxWidth(100);
        fixTableHeader(boardNodeTable);
        JScrollPane nodeScroll = new JScrollPane(boardNodeTable);
        nodeScroll.setBorder(BorderFactory.createEmptyBorder());
        nodePanel.add(nodeScroll, BorderLayout.CENTER);
        nodePanel.setPreferredSize(new Dimension(400, 190));

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, boardScroll, nodePanel);
        split.setResizeWeight(0.8);
        boardRoot.add(split, BorderLayout.CENTER);

        // ---- 底部操作栏 ----
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        JButton viewNodes = themedButton("节点详情…", false);
        viewNodes.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) {
                int row = taskTable.getSelectedRow();
                if (row < 0) { JOptionPane.showMessageDialog(boardRoot, "请先点击一张任务卡片"); return; }
                openNodeDialog(row);
            }
        });
        JButton editTask = themedButton("编辑任务", false);
        editTask.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { editTask(); }
        });
        bar.add(viewNodes);
        bar.add(editTask);
        boardRoot.add(bar, BorderLayout.SOUTH);

        refreshBoard();
        applyTheme(boardRoot);
        return boardRoot;
    }

    /**
     * 页面：刷新看板。改为 FlowBoardPresenter 异步加载（loadBoard）：后台取统计与任务列表，
     * 经 UiDispatcher 切回 EDT 后分别回调 {@link #setSummary(Map)} / {@link #setTasks(List)} 渲染。
     */
    private void refreshBoard() {
        api.loadBoard(this, bizFilter);
    }

    /**
     * FlowBoardView.setSummary 实现：渲染四列统计卡并重新应用主题（counts 保持服务端顶层键）。
     * 由 FlowBoardPresenter.load 在 EDT 回调。
     */
    @Override public void setSummary(Map<String, Object> summary) {
        try {
            fillStats(summary == null ? null : summary.get("counts"));
            runThemePainters();
        } catch (Exception e) { error(e); }
    }

    /**
     * FlowBoardView.setTasks 实现：填充隐藏任务表、重建四列卡片并默认选中第一条任务。
     * 由 FlowBoardPresenter.load 在 EDT 回调（列表已完成 tasks 键提取）。
     */
    @Override public void setTasks(List<Map<String, Object>> tasks) {
        try {
            fillTasks(tasks);
            runThemePainters();
        } catch (Exception e) { error(e); }
    }

    /**
     * FlowBoardView.setNodes 实现：把节点清单灌入看板下方节点表（状态下拉可改）。
     * 由 FlowBoardPresenter.loadNodes 在 EDT 回调（列表已完成 nodes 键提取）。
     */
    @Override public void setNodes(List<Map<String, Object>> nodes) {
        try {
            if (boardNodeModel == null) return;
            boardNodeModel.setRowCount(0);
            boardNodeIds.clear();
            if (nodes != null) {
                for (Map<String, Object> nd : nodes) {
                    boardNodeIds.add(str(nd.get("id")));
                    boardNodeModel.addRow(new Object[]{
                            str(nd.get("name")), cnNodeStatus(nd.get("status")),
                            fmtFull(nd.get("planned_start_at"))
                    });
                }
            }
            runThemePainters();
        } catch (Exception e) { error(e); }
    }

    /** 流程 View 统一错误回调：沿用原「操作失败：… / 错误」弹窗文案。 */
    @Override public void showError(String message) {
        JOptionPane.showMessageDialog(null, "操作失败：" + message, "错误", JOptionPane.ERROR_MESSAGE);
    }

    /** 统计卡：大号数字 + 中文标签，点击按状态过滤看板列。 */
    @SuppressWarnings("unchecked")
    private void fillStats(Object rawCounts) {
        if (statsRow == null) return;
        Map<String, Object> counts = rawCounts instanceof Map ? (Map<String, Object>) rawCounts : null;
        statsRow.removeAll();
        statsPainters.clear();
        long total = 0;
        for (int i = 0; i < STATUS.length; i++) {
            Object v = counts == null ? null : counts.get(STATUS[i]);
            int n = v instanceof Number ? ((Number) v).intValue() : 0;
            total += n;
            statsRow.add(statCard(STATUS_CN[i], n, statusColor(STATUS[i]), STATUS[i]));
        }
        statsRow.add(statCard("任务总数", (int) total, api.primary(), ""));
        statsRow.revalidate();
        statsRow.repaint();
    }

    private JPanel statCard(String label, int value, final Color accent, final String statusKey) {
        final SurfacePanel card = new SurfacePanel(new BorderLayout());
        card.setArc(12);
        final JLabel number = new JLabel(String.valueOf(value), SwingConstants.CENTER);
        number.setFont(font(30, Font.BOLD));
        final JLabel caption = new JLabel(label, SwingConstants.CENTER);
        caption.setFont(font(DesktopApp.FS_BODY, Font.PLAIN));
        JPanel center = new JPanel(new BorderLayout(0, 8));
        center.setOpaque(false);
        center.setBorder(BorderFactory.createEmptyBorder(20, 10, 18, 10));
        center.add(number, BorderLayout.CENTER);
        center.add(caption, BorderLayout.SOUTH);
        card.add(center, BorderLayout.CENTER);

        Runnable paint = new Runnable() {
            @Override public void run() {
                boolean active = !statusKey.isEmpty() && statusKey.equals(statusFocus);
                card.setSurface(active ? mix(api.panel(), accent, 0.10) : api.panel(), api.border(), accent, true);
                number.setForeground(accent);
                caption.setForeground(muted());
            }
        };
        statsPainters.add(paint);
        paint.run();

        MouseAdapter click = new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (statusKey.isEmpty()) statusFocus = "";
                else statusFocus = statusKey.equals(statusFocus) ? "" : statusKey;
                rebuildBoardCards();
                runThemePainters();
            }
        };
        installMouse(card, click);
        setHandCursor(card);
        return card;
    }

    private void fillTasks(List<Map<String, Object>> tasks) {
        taskModel.setRowCount(0);
        taskTable.clearSelection();
        taskIds.clear();
        taskRows.clear();
        if (tasks != null) {
            for (Map<String, Object> t : tasks) {
                int done = num(t.get("node_done"));
                int total = num(t.get("node_total"));
                taskIds.add(str(t.get("id")));
                taskRows.add(t);
                taskModel.addRow(new Object[]{
                        str(t.get("instance_no")), str(t.get("customer_name")), str(t.get("mbl_no")),
                        ft.store.flow.FlowValues.bizName(str(t.get("biz_type"))), cnStatus(str(t.get("status"))),
                        done + "/" + total, fmt(t.get("si_cutoff"))
                });
            }
        }
        rebuildBoardCards();
        // 默认选中第一条任务，节点清单立即可见（不必先点「查看」）
        if (!taskIds.isEmpty()) {
            int idx = selectedInstanceId == null ? 0 : Math.max(0, taskIds.indexOf(selectedInstanceId));
            if (idx >= 0) selectTaskRow(idx);
        }
    }

    /** 按状态分组重建四列（或状态过滤后的单列）卡片。 */
    private void rebuildBoardCards() {
        boardPainters.clear();
        if (boardColumns == null) return;
        boardColumns.removeAll();

        List<List<Integer>> groups = new ArrayList<List<Integer>>();
        for (int i = 0; i < STATUS.length; i++) groups.add(new ArrayList<Integer>());
        for (int row = 0; row < taskRows.size(); row++) {
            int idx = statusIndex(statusKey(str(taskRows.get(row).get("status"))));
            if (idx >= 0) groups.get(idx).add(Integer.valueOf(row));
        }
        for (int i = 0; i < groups.size(); i++) sortByDeadline(groups.get(i));

        List<Integer> show = new ArrayList<Integer>();
        if (statusFocus.isEmpty()) {
            for (int i = 0; i < STATUS.length; i++) show.add(Integer.valueOf(i));
        } else {
            int idx = statusIndex(statusFocus);
            show.add(Integer.valueOf(idx < 0 ? 0 : idx));
        }
        int cols = Math.max(1, show.size());
        boardColumns.setTrackWidth(statusFocus.isEmpty());
        boardColumns.setLayout(new GridLayout(1, cols, 14, 0));
        boardColumns.setPreferredSize(new Dimension(
                cols * COLUMN_WIDTH + (cols - 1) * 14, 440));
        for (int i = 0; i < show.size(); i++) {
            int idx = show.get(i).intValue();
            boardColumns.add(column(STATUS[idx], STATUS_CN[idx], groups.get(idx)));
        }
        boardColumns.revalidate();
        boardColumns.repaint();
    }

    /** 单列：状态名 + 数量徽标（底部 2px 状态色）+ 垂直卡片列表。 */
    private JPanel column(final String status, String title, List<Integer> rows) {
        final Color accent = statusColor(status);
        final JPanel col = new JPanel(new BorderLayout(0, 10));
        col.setOpaque(true);

        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        final JLabel name = new JLabel(title);
        name.setFont(font(DesktopApp.FS_H3, Font.BOLD));
        final JLabel badge = new JLabel(String.valueOf(rows.size()), SwingConstants.CENTER);
        badge.setFont(font(DesktopApp.FS_META, Font.BOLD));
        badge.setOpaque(true);
        badge.setBorder(BorderFactory.createEmptyBorder(3, 10, 3, 10));
        head.add(name, BorderLayout.WEST);
        head.add(badge, BorderLayout.EAST);
        head.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 2, 0, accent),
                BorderFactory.createEmptyBorder(0, 2, 8, 2)));
        col.add(head, BorderLayout.NORTH);

        final JPanel items = new JPanel();
        items.setLayout(new BoxLayout(items, BoxLayout.Y_AXIS));
        items.setOpaque(true);
        final JLabel empty = new JLabel("暂无任务");
        if (rows.isEmpty()) {
            empty.setFont(font(DesktopApp.FS_BODY, Font.PLAIN));
            empty.setBorder(BorderFactory.createEmptyBorder(28, 6, 28, 6));
            empty.setAlignmentX(Component.LEFT_ALIGNMENT);
            items.add(empty);
        } else {
            for (int i = 0; i < rows.size(); i++) {
                items.add(taskCard(rows.get(i).intValue()));
                items.add(Box.createVerticalStrut(12));
            }
        }
        // 卡片顶部对齐：余下的纵向空间由 glue 吸收，避免卡片被拉开间距
        items.add(Box.createVerticalGlue());
        final JScrollPane itemsScroll = new JScrollPane(items,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        itemsScroll.setBorder(BorderFactory.createEmptyBorder());
        itemsScroll.getVerticalScrollBar().setUnitIncrement(18);
        col.add(itemsScroll, BorderLayout.CENTER);

        Runnable paint = new Runnable() {
            @Override public void run() {
                // 列底色比画布略深：浅色下呈 #e9edf2，暗色下略亮于卡片，卡片与列始终可区分
                Color columnBg = mix(api.alternate(), api.text(), 0.04);
                col.setBackground(columnBg);
                name.setForeground(api.text());
                badge.setBackground(mix(columnBg, accent, 0.24));
                badge.setForeground(tagFg(accent));
                empty.setForeground(muted());
                items.setBackground(columnBg);
                itemsScroll.getViewport().setBackground(columnBg);
            }
        };
        boardPainters.add(paint);
        paint.run();
        return col;
    }

    /** 任务卡片：左侧业务类型 3px 色条 + 客户/柜号/类型标签/截关时间/进度条。 */
    private JPanel taskCard(final int row) {
        final Map<String, Object> t = taskRows.get(row);
        final String biz = ft.store.flow.FlowValues.bizName(str(t.get("biz_type")));
        String rowStatus = str(t.get("status"));
        boolean finished = "completed".equals(rowStatus) || "done".equals(rowStatus);
        // 逾期/已过期任务：整张卡片用危险色强调，对齐参考项目的红色告警条
        final boolean isOverdue = !finished && ("overdue".equals(rowStatus)
                || deadlineOf(row) < System.currentTimeMillis());
        final Color base = isOverdue ? api.danger() : bizBase(biz);
        final int done = num(t.get("node_done"));
        final int total = num(t.get("node_total"));
        final boolean urgent = deadlineNear(row);

        final SurfacePanel card = new SurfacePanel(new BorderLayout(0, 0));
        card.setArc(10);

        final JLabel customer = new JLabel(blank(str(t.get("customer_name")), "（未填客户）"));
        customer.setFont(font(DesktopApp.FS_H3 + 1, Font.BOLD));
        customer.setAlignmentX(Component.LEFT_ALIGNMENT);

        final JLabel containerNo = new JLabel(blank(str(t.get("mbl_no")), "—"));
        containerNo.setFont(font(DesktopApp.FS_META + 1, Font.PLAIN));
        containerNo.setAlignmentX(Component.LEFT_ALIGNMENT);

        final JLabel tag = new JLabel(biz.isEmpty() ? "未分类" : biz);
        tag.setFont(font(DesktopApp.FS_META, Font.PLAIN));
        tag.setOpaque(true);
        tag.setBorder(BorderFactory.createEmptyBorder(1, 6, 1, 6));
        JPanel tagRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        tagRow.setOpaque(false);
        tagRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        tagRow.add(tag);

        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.setOpaque(false);
        top.setAlignmentX(Component.LEFT_ALIGNMENT);
        top.add(customer);
        top.add(Box.createVerticalStrut(2));
        top.add(containerNo);
        top.add(Box.createVerticalStrut(5));
        top.add(tagRow);

        // 卡片内用紧凑时间（MM-dd HH:mm），完整时间放在悬浮提示，避免与进度条挤在一起被裁掉
        final JLabel deadline = new JLabel(shortTime(t.get("si_cutoff")));
        deadline.setFont(font(DesktopApp.FS_META, urgent ? Font.BOLD : Font.PLAIN));
        deadline.setToolTipText("截关时间：" + fmt(t.get("si_cutoff")));
        final Bar bar = new Bar(total <= 0 ? 0d : (double) done / (double) total);
        final JLabel progress = new JLabel(done + "/" + total);
        progress.setFont(font(DesktopApp.FS_META, Font.PLAIN));
        JPanel progBox = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        progBox.setOpaque(false);
        progBox.add(bar);
        progBox.add(progress);

        JPanel meta = new JPanel(new BorderLayout(6, 0));
        meta.setOpaque(false);
        meta.setAlignmentX(Component.LEFT_ALIGNMENT);
        meta.add(deadline, BorderLayout.WEST);
        meta.add(progBox, BorderLayout.EAST);

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setOpaque(false);
        body.setBorder(BorderFactory.createEmptyBorder(13, 15, 13, 14));
        body.add(top);
        body.add(Box.createVerticalStrut(10));
        body.add(meta);
        card.add(body, BorderLayout.CENTER);
        // 行高固定为各自的首选高度，避免 BoxLayout 把单行拉高后文字上下飘
        top.setMaximumSize(new Dimension(Integer.MAX_VALUE, top.getPreferredSize().height));
        meta.setMaximumSize(new Dimension(Integer.MAX_VALUE, meta.getPreferredSize().height));

        Runnable paint = new Runnable() {
            @Override public void run() {
                boolean selected = row == selectedTaskRow();
                card.setSurface(selected ? mix(api.panel(), base, 0.10) : api.panel(),
                        selected ? api.primary() : api.border(), base);
                customer.setForeground(api.text());
                containerNo.setForeground(muted());
                tag.setBackground(tagBg(base));
                tag.setForeground(tagFg(base));
                deadline.setForeground(urgent ? api.danger() : muted());
                progress.setForeground(muted());
                bar.setColors(total > 0 && done >= total ? api.success() : api.primary(),
                        mix(api.panel(), api.text(), 0.14));
            }
        };
        boardPainters.add(paint);
        paint.run();

        MouseAdapter click = new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                selectTaskRow(row);
                if (e.getClickCount() == 2) openNodeDialog(row);
            }
        };
        installMouse(card, click);
        setHandCursor(card);
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        Dimension pref = card.getPreferredSize();
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, pref.height));
        return card;
    }

    /** 卡片点击后同步隐藏表格的选中行，并加载该任务的节点清单（状态可直接下拉修改）。 */
    private void selectTaskRow(int row) {
        if (taskTable != null && row >= 0 && row < taskModel.getRowCount()) {
            taskTable.setRowSelectionInterval(row, row);
            selectedInstanceId = row < taskIds.size() ? taskIds.get(row) : null;
            loadBoardNodes();
        }
        runAll(boardPainters);
    }

    /**
     * 加载选中任务的节点清单：清空表格后交 FlowBoardPresenter 异步取数（loadBoardNodes），
     * 返回的节点列表由 {@link #setNodes(List)} 在 EDT 灌表。
     */
    private void loadBoardNodes() {  // FlowBoardView：节点清单读取
        if (boardNodeModel == null) return;
        boardNodeModel.setRowCount(0);
        boardNodeIds.clear();
        if (selectedInstanceId == null || selectedInstanceId.isEmpty()) return;
        api.loadBoardNodes(this, selectedInstanceId);
    }

    /** 节点状态下拉的落库与看板刷新；刷新后保留当前任务选中状态。 */
    private void applyNodeStatus(String nodeId, String cn) {  // 页面→后台：节点状态提交入口
        String status = "已完成".equals(cn) ? "done"
                : "进行中".equals(cn) ? "running"
                : "跳过".equals(cn) ? "skipped" : "pending";
        try {
            Map<String, String> p = new LinkedHashMap<String, String>();
            p.put("node_id", nodeId);
            p.put("status", status);
            api.nodeSet(p);  // Presenter：看板节点状态流转
            // 刷新看板后 fillTasks 会按 selectedInstanceId 恢复选中并重新加载节点
            refreshBoard();
            runAll(boardPainters);
        } catch (Exception e) { error(e); }
    }

    private static String cnNodeStatus(Object s) {
        String v = s == null ? "" : String.valueOf(s);
        if ("done".equals(v)) return "已完成";
        if ("running".equals(v)) return "进行中";
        if ("skipped".equals(v)) return "跳过";
        if ("overdue".equals(v)) return "已逾期";
        if ("terminated".equals(v)) return "已终止";
        return "待处理";
    }

    private int selectedTaskRow() {
        return taskTable == null ? -1 : taskTable.getSelectedRow();
    }

    /** 列内按截关时间升序（最紧急在上），无截关时间的排最后。 */
    private void sortByDeadline(List<Integer> rows) {
        Collections.sort(rows, new Comparator<Integer>() {
            @Override public int compare(Integer a, Integer b) {
                long va = deadlineOf(a.intValue());
                long vb = deadlineOf(b.intValue());
                return va < vb ? -1 : (va > vb ? 1 : 0);
            }
        });
    }

    private long deadlineOf(int row) {
        if (row < 0 || row >= taskRows.size()) return Long.MAX_VALUE;
        Date d = parseDate(taskRows.get(row).get("si_cutoff"));
        return d == null ? Long.MAX_VALUE : d.getTime();
    }

    /** 截关时间 48 小时内或已逾期，且任务未完成时返回 true。 */
    private boolean deadlineNear(int row) {
        if (row < 0 || row >= taskRows.size()) return false;
        Map<String, Object> t = taskRows.get(row);
        String st = str(t.get("status"));
        if ("completed".equals(st) || "done".equals(st)) return false;
        Date due = parseDate(t.get("si_cutoff"));
        return due != null && due.getTime() - System.currentTimeMillis() < 48L * 3600 * 1000;
    }

    /** 双击任务卡片打开节点详情弹窗，可勾选完成、查看计划时间、单独改期。 */
    @SuppressWarnings("unchecked")
    private void openNodeDialog(int row) {
        if (row < 0 || row >= taskIds.size()) return;
        final String instanceId = taskIds.get(row);
        String no = row < taskRows.size() ? str(taskRows.get(row).get("instance_no")) : instanceId;
        final JDialog dlg = new JDialog(JOptionPane.getFrameForComponent(boardRoot),
                "节点详情 - " + no, true);
        dlg.setLayout(new BorderLayout(10, 10));
        final DefaultTableModel nm = new DefaultTableModel(new String[]{
                "完成", "节点", "状态", "计划时间", "节点ID" }, 0) {
            @Override public Class<?> getColumnClass(int c) { return c == 0 ? Boolean.class : String.class; }
            @Override public boolean isCellEditable(int r, int c) { return c == 0; }
        };
        final JTable nt = new JTable(nm);
        nt.setRowHeight(26);
        nt.setFont(nt.getFont().deriveFont(13f));
        fixTableHeader(nt);
        final boolean[] loading = { false };
        loadNodeRows(nm, instanceId, loading);
        nm.addTableModelListener(new TableModelListener() {
            @Override public void tableChanged(TableModelEvent e) {
                if (loading[0] || e.getType() != TableModelEvent.UPDATE || e.getColumn() != 0) return;
                int r = e.getFirstRow();
                if (r < 0) return;
                boolean done = Boolean.TRUE.equals(nm.getValueAt(r, 0));
                Map<String, String> p = new LinkedHashMap<String, String>();
                p.put("node_id", str(nm.getValueAt(r, 4)));
                p.put("status", done ? "done" : "pending");
                try {
                    api.nodeSet(p);
                    loadNodeRows(nm, instanceId, loading);
                    refreshBoard();
                } catch (Exception ex) { error(ex); }
            }
        });
        dlg.add(new JScrollPane(nt), BorderLayout.CENTER);
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton plan = new JButton("选中节点改期");  // 页面：选中节点改期按钮
        plan.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) {
                int r = nt.getSelectedRow();
                if (r < 0) { JOptionPane.showMessageDialog(dlg, "请先选择节点"); return; }
                String input = JOptionPane.showInputDialog(dlg, "新的计划时间（yyyy-MM-dd HH:mm）：",
                        str(nm.getValueAt(r, 3)));
                if (input == null || input.trim().isEmpty()) return;
                Map<String, String> p = new LinkedHashMap<String, String>();
                p.put("node_id", str(nm.getValueAt(r, 4)));
                p.put("planned_at", input.trim());
                try {
                    api.nodePlan(p);  // Presenter：节点改期
                    loadNodeRows(nm, instanceId, loading);
                } catch (Exception ex) { error(ex); }
            }
        });
        JButton close = new JButton("关闭");
        close.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { dlg.dispose(); }
        });
        bar.add(plan); bar.add(close);
        dlg.add(bar, BorderLayout.SOUTH);
        dlg.setSize(620, 420);
        dlg.setLocationRelativeTo(boardRoot);
        applyTheme(dlg.getContentPane());
        dlg.setVisible(true);
    }

    private void loadNodeRows(DefaultTableModel nm, String instanceId, boolean[] loading) {
        loading[0] = true;
        try {
            List<Map<String, Object>> nodes = api.taskNodes(instanceId);
            nm.setRowCount(0);
            if (nodes != null) {
                for (Map<String, Object> nd : nodes) {
                    String st = str(nd.get("status"));
                    boolean done = "done".equals(st) || "completed".equals(st);
                    nm.addRow(new Object[]{ Boolean.valueOf(done), str(nd.get("name")), cnStatus(st),
                            fmtFull(nd.get("planned_start_at")), str(nd.get("id")) });
                }
            }
        } catch (Exception e) { error(e); }
        finally { loading[0] = false; }
    }

    /** 编辑选中任务的客户 / 柜号 / 截关时间 / 业务类型 / 开始日期。 */
    private void editTask() {  // 页面：编辑任务弹窗
        int row = taskTable.getSelectedRow();
        if (row < 0) { JOptionPane.showMessageDialog(boardRoot, "请先选择一条任务"); return; }
        Map<String, Object> t = taskRows.get(row);
        JComboBox<String> cust = customerCombo();
        selectCustomer(cust, str(t.get("customer_name")), str(t.get("customer_id")));
        JTextField container = new JTextField(str(t.get("mbl_no")), 22);
        JTextField cutoff = new JTextField(fmtFull(t.get("si_cutoff")), 22);
        JTextField start = new JTextField(fmtDay(t.get("start_at")), 22);
        JComboBox<String> biz = new JComboBox<String>(ft.store.flow.FlowValues.BIZ_TYPES);
        biz.setSelectedItem(ft.store.flow.FlowValues.bizName(str(t.get("biz_type"))));
        JPanel form = new JPanel(new GridLayout(0, 2, 6, 8));  // 页面：编辑任务表单
        form.add(new JLabel("客户名称：")); form.add(cust);
        form.add(new JLabel("柜号 / 订单号：")); form.add(container);
        form.add(new JLabel("截关时间（yyyy-MM-dd HH:mm:ss）：")); form.add(cutoff);
        form.add(new JLabel("业务类型：")); form.add(biz);
        form.add(new JLabel("开始日期（yyyy-MM-dd）：")); form.add(start);
        int rc = JOptionPane.showConfirmDialog(boardRoot, form, "编辑任务",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (rc != JOptionPane.OK_OPTION) return;
        Map<String, String> p = new LinkedHashMap<String, String>();
        p.put("id", taskIds.get(row));
        p.put("customer_id", selectedCustomerId(cust));
        p.put("customer_name", selectedCustomerName(cust));
        p.put("container", container.getText().trim());
        p.put("cutoff", cutoff.getText().trim());
        p.put("biz", String.valueOf(biz.getSelectedItem()));
        p.put("start_date", start.getText().trim());
        try {
            api.taskUpdate(p);  // Presenter：编辑任务
            refreshBoard();
            JOptionPane.showMessageDialog(boardRoot, "任务已更新，节点计划时间已重算");
        } catch (Exception ex) { error(ex); }
    }

    /**
     * 客户下拉联想：从 flow_customers 读取，界面只显示客户名称（ID 存入 clientProperty 隐藏映射），
     * 也允许直接输入新客户名。此前把「名称 [ULID]」直接放进下拉项，输入框宽度不足时只露出
     * ULID 尾部，看起来像乱码；改为名称与 ID 分离展示。
     */
    @SuppressWarnings("unchecked")
    private JComboBox<String> customerCombo() {
        JComboBox<String> box = new JComboBox<String>();
        box.setEditable(true);
        Map<String, String> ids = new LinkedHashMap<String, String>();
        try {
            Map<String, Object> r = api.customers();  // Presenter：客户联想数据
            Object raw = r == null ? null : r.get("customers");
            if (raw instanceof List) {
                for (Object o : (List<Object>) raw) {
                    if (!(o instanceof Map)) continue;
                    Map<String, Object> c = (Map<String, Object>) o;
                    String name = str(c.get("name"));
                    if (name.isEmpty()) continue;
                    box.addItem(name);
                    ids.put(name, str(c.get("id")));
                }
            }
        } catch (Exception ex) { error(ex); }
        box.putClientProperty("ft.customerIds", ids);
        box.setSelectedItem("");  // 初始留空，避免默认选中第一项时只显示被截断的编号
        return box;
    }

    private static void selectCustomer(JComboBox<String> box, String name, String id) {
        if (name == null || name.isEmpty()) return;
        Object raw = box.getClientProperty("ft.customerIds");
        if (raw instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, String> ids = (Map<String, String>) raw;
            if (!ids.containsKey(name)) {
                box.addItem(name);
                ids.put(name, id == null ? "" : id);
            }
            box.setSelectedItem(name);
        } else {
            box.setSelectedItem(name);
        }
    }

    private static String selectedCustomerId(JComboBox<String> box) {
        String name = selectedCustomerName(box);
        Object raw = box.getClientProperty("ft.customerIds");
        if (raw instanceof Map && name != null) {
            Object id = ((Map<?, ?>) raw).get(name);
            if (id != null) return String.valueOf(id);
        }
        return "";
    }

    private static String selectedCustomerName(JComboBox<String> box) {
        // 可编辑下拉框以编辑器文本为准：用户直接键入客户名时 getSelectedItem() 可能仍是旧选项
        Object value = box.isEditable() ? box.getEditor().getItem() : box.getSelectedItem();
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static Date parseDate(Object o) {
        if (o instanceof Date) return (Date) o;
        if (o == null) return null;
        String s = String.valueOf(o).trim().replace('T', ' ');
        String[] patterns = { "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm:ss.S", "yyyy-MM-dd HH:mm", "yyyy-MM-dd" };
        for (String p : patterns) {
            try { return new SimpleDateFormat(p).parse(s); } catch (ParseException ignore) { }
        }
        return null;
    }

    private static String fmtFull(Object o) {
        Date d = parseDate(o);
        if (d != null) return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(d);
        return o == null ? "" : String.valueOf(o);
    }

    private static String fmtDay(Object o) {
        Date d = parseDate(o);
        return d == null ? "" : new SimpleDateFormat("yyyy-MM-dd").format(d);
    }

    /** 看板卡片用的紧凑时间：MM-dd HH:mm。 */
    private static String shortTime(Object o) {
        Date d = parseDate(o);
        return d == null ? "—" : new SimpleDateFormat("MM-dd HH:mm").format(d);
    }

    /* ============ 模块二：新建任务 ============ */

    public JPanel buildTaskForm() {
        JPanel root = new JPanel(new BorderLayout(14, 14));
        root.putClientProperty("ft.theme.canvas", Boolean.TRUE);
        root.setBorder(BorderFactory.createEmptyBorder(22, 26, 20, 26));

        final SurfacePanel card = new SurfacePanel(new BorderLayout(0, 18));
        card.setArc(14);
        card.setPreferredSize(new Dimension(800, 550));

        final JComboBox<String> customer = customerCombo();
        final JComboBox<String> biz = new JComboBox<String>(new String[]{ "普通柜", "危险品柜", "国内海运", "国外海运" });
        final JTextField container = new JTextField(24);
        final JTextField cutoff = new JTextField(24);
        cutoff.setText("2026-12-31 17:00:00");
        final JTextField startDate = new JTextField(24);
        startDate.setText("2026-12-01");
        final JTextField remark = new JTextField(24);
        final JTextArea preview = new JTextArea("选择业务类型后自动加载标准流程节点。", 10, 40);
        preview.setEditable(false);
        preview.setLineWrap(true);
        preview.setFont(MONO_FONT);

        JPanel headBox = new JPanel();
        headBox.setLayout(new BoxLayout(headBox, BoxLayout.Y_AXIS));
        headBox.setOpaque(false);
        headBox.setBorder(BorderFactory.createEmptyBorder(26, 28, 10, 28));
        final JLabel title = new JLabel("新建流程任务");
        title.setFont(font(DesktopApp.FS_H1, Font.BOLD));
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        final JLabel hint = new JLabel("填写客户与柜号，系统按业务类型模板自动排定各节点计划时间。");
        hint.setFont(font(DesktopApp.FS_BODY, Font.PLAIN));
        hint.setAlignmentX(Component.LEFT_ALIGNMENT);
        final JLabel section = new JLabel("基本信息");
        section.setFont(font(DesktopApp.FS_H3, Font.BOLD));
        section.setAlignmentX(Component.LEFT_ALIGNMENT);
        headBox.add(title);
        headBox.add(Box.createVerticalStrut(3));
        headBox.add(hint);
        headBox.add(Box.createVerticalStrut(24));
        headBox.add(section);
        headBox.add(Box.createVerticalStrut(14));

        JPanel rowOne = twoColumns(formField("客户名称（可输入新客户）", customer),  // 页面：创建任务表单字段（客户/业务/柜号/截关/开始/备注）
                formField("业务类型", biz));
        JPanel rowTwo = twoColumns(formField("柜号 / 订单号", container),
                formField("截关时间（yyyy-MM-dd HH:mm:ss）", cutoff));
        JPanel rowThree = twoColumns(formField("开始日期（yyyy-MM-dd）", startDate),
                formField("备注", remark));
        headBox.add(rowOne);
        headBox.add(Box.createVerticalStrut(16));
        headBox.add(rowTwo);
        headBox.add(Box.createVerticalStrut(16));
        headBox.add(rowThree);
        card.add(headBox, BorderLayout.NORTH);

        JPanel previewBox = new JPanel(new BorderLayout(0, 8));
        previewBox.setOpaque(false);
        previewBox.setBorder(BorderFactory.createEmptyBorder(8, 28, 24, 28));
        final JLabel previewTitle = new JLabel("标准流程节点预览（时间为任务启动后推算）");
        previewTitle.setFont(font(DesktopApp.FS_H3, Font.BOLD));
        previewBox.add(previewTitle, BorderLayout.NORTH);
        preview.setFont(MONO_FONT);
        preview.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        JScrollPane previewScroll = new JScrollPane(preview);
        previewScroll.setBorder(DesktopApp.roundedBorder(api.border(), 8));
        previewScroll.getViewport().setBackground(api.panel());
        previewBox.add(previewScroll, BorderLayout.CENTER);
        card.add(previewBox, BorderLayout.CENTER);

        themePainters.add(new Runnable() {
            @Override public void run() {
                card.setSurface(api.panel(), api.border(), null);
                title.setForeground(api.text());
                hint.setForeground(muted());
                section.setForeground(api.primary());
                previewTitle.setForeground(api.text());
                preview.setBackground(api.panel());
                preview.setForeground(api.text());
                previewScroll.getViewport().setBackground(api.panel());
                previewScroll.setBorder(DesktopApp.roundedBorder(api.border(), 8));
            }
        });

        JPanel wrap = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        wrap.add(card);
        root.add(new JScrollPane(wrap), BorderLayout.CENTER);

        biz.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { previewTasks(biz, startDate, preview); }
        });
        startDate.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { previewTasks(biz, startDate, preview); }
        });

        JButton create = themedButton("创建任务并加载流程", true);  // 页面：创建任务按钮
        create.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) {
                try {
                    Map<String, String> p = new LinkedHashMap<String, String>();
                    p.put("customer_id", selectedCustomerId(customer));
                    p.put("customer_name", selectedCustomerName(customer));
                    p.put("biz", String.valueOf(biz.getSelectedItem()));
                    p.put("container", container.getText().trim());
                    p.put("cutoff", cutoff.getText().trim());
                    p.put("start_date", startDate.getText().trim());
                    p.put("remark", remark.getText().trim());
                    Map<String, Object> r = api.taskCreate(p);  // Presenter：创建任务
                    if (r != null && Boolean.TRUE.equals(r.get("ok"))) {
                        JOptionPane.showMessageDialog(root, "任务已创建，流程节点已自动加载");
                        customer.setSelectedItem(""); container.setText(""); remark.setText("");
                    }
                } catch (Exception ex) { error(ex); }
            }
        });
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        bar.add(create);
        root.add(bar, BorderLayout.SOUTH);

        // 触发一次预览
        previewTasks(biz, startDate, preview);
        applyTheme(root);
        return root;
    }

    /** 表单字段：标签右对齐 + 统一 32px 控件高度 + 圆角描边（参考项目 form-group）。 */
    private JPanel formField(String label, JComponent input) {
        JPanel p = new JPanel(new BorderLayout(10, 0));
        p.setOpaque(false);
        final JLabel l = new JLabel(label, SwingConstants.RIGHT);
        l.setFont(font(DesktopApp.FS_BODY, Font.PLAIN));
        l.setPreferredSize(new Dimension(150, 36));
        input.setPreferredSize(new Dimension(180, 36));
        input.setMinimumSize(new Dimension(120, 36));
        input.setMaximumSize(new Dimension(Integer.MAX_VALUE, 36));
        input.setFont(font(DesktopApp.FS_BODY, Font.PLAIN));
        if (input instanceof JTextField) {
            ((JTextField) input).setBorder(BorderFactory.createCompoundBorder(
                    DesktopApp.roundedBorder(api.border(), 6),
                    BorderFactory.createEmptyBorder(3, 8, 3, 8)));
        } else if (input instanceof JComboBox) {
            ((JComboBox<?>) input).setBorder(BorderFactory.createCompoundBorder(
                    DesktopApp.roundedBorder(api.border(), 6),
                    BorderFactory.createEmptyBorder(2, 6, 2, 6)));
        }
        themePainters.add(new Runnable() {
            @Override public void run() {
                l.setForeground(muted());
                if (input instanceof JTextField) {
                    ((JTextField) input).setForeground(api.text());
                    ((JTextField) input).setCaretColor(api.text());
                    ((JTextField) input).setBorder(BorderFactory.createCompoundBorder(
                            DesktopApp.roundedBorder(api.border(), 6),
                            BorderFactory.createEmptyBorder(3, 8, 3, 8)));
                } else if (input instanceof JComboBox) {
                    ((JComboBox<?>) input).setBorder(BorderFactory.createCompoundBorder(
                            DesktopApp.roundedBorder(api.border(), 6),
                            BorderFactory.createEmptyBorder(2, 6, 2, 6)));
                }
            }
        });
        p.add(l, BorderLayout.WEST);
        p.add(input, BorderLayout.CENTER);
        return p;
    }

    private JPanel twoColumns(JComponent left, JComponent right) {
        JPanel p = new JPanel(new GridLayout(1, 2, 14, 0));
        p.setOpaque(false);
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.add(left);
        p.add(right);
        Dimension pref = p.getPreferredSize();
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, pref.height));
        return p;
    }

    /** 按「任务启动时间 + 模板 offset（启动后小时数）」预览每个节点的计划时间。 */
    @SuppressWarnings("unchecked")
    private void previewTasks(JComboBox<String> biz, JTextField startDate, JTextArea preview) {
        try {
            Map<String, Object> r = api.templates(String.valueOf(biz.getSelectedItem()));  // Presenter：按业务类型读模板节点
            Object raw = r == null ? null : r.get("templates");
            Date base = parseDate(startDate.getText());
            StringBuilder sb = new StringBuilder();
            if (raw instanceof List) {
                for (Object o : (List<Object>) raw) {
                    Map<String, Object> t = (Map<String, Object>) o;
                    if (!String.valueOf(biz.getSelectedItem()).equals(str(t.get("biz_type")))) continue;
                    Object nodes = t.get("nodes");
                    if (nodes instanceof List) {
                        int i = 1;
                        for (Object n : (List<Object>) nodes) {
                            Map<String, Object> nd = (Map<String, Object>) n;
                            double hours = nd.get("offset_hours") instanceof Number
                                    ? ((Number) nd.get("offset_hours")).doubleValue() : 0;
                            String planned = base == null ? "—" : new SimpleDateFormat("yyyy-MM-dd HH:mm")
                                    .format(new Date(base.getTime() + Math.round(hours * 3600 * 1000)));
                            sb.append(i++).append(". ").append(str(nd.get("name")))
                              .append("   计划 ").append(planned)
                              .append("   (启动后 ").append(num(nd.get("offset_hours"))).append("h)\n");
                        }
                    }
                }
            }
            preview.setText(sb.length() == 0 ? "该业务类型暂无节点，请先在「流程模板」中维护。" : sb.toString());
        } catch (Exception ex) { error(ex); }
    }

    /* ============ 模块三：流程模板（2x2 卡片 + 节点明细 + 流转审计） ============ */

    public JPanel buildTemplates() {
        JPanel root = new JPanel(new BorderLayout(14, 16));
        root.putClientProperty("ft.theme.canvas", Boolean.TRUE);
        root.setBorder(BorderFactory.createEmptyBorder(22, 26, 20, 26));

        // 左侧：2x2 模板卡片网格，点击卡片切换右侧节点明细
        JPanel leftBox = new JPanel(new BorderLayout(0, 14));
        JLabel leftTitle = new JLabel("流程模板（点击卡片查看节点）");
        leftTitle.setFont(font(DesktopApp.FS_H3, Font.BOLD));
        leftBox.add(leftTitle, BorderLayout.NORTH);
        tplGrid = new JPanel(new GridLayout(2, 2, 14, 14));
        JPanel gridHolder = new JPanel(new BorderLayout());
        gridHolder.add(tplGrid, BorderLayout.NORTH);
        leftBox.add(gridHolder, BorderLayout.CENTER);
        JScrollPane leftScroll = new JScrollPane(leftBox);
        leftScroll.setBorder(BorderFactory.createEmptyBorder());
        leftScroll.setPreferredSize(new Dimension(300, 480));

        // 右侧上部：节点明细，提醒列是可点击 checkbox，切换即调用 API 持久化
        tplNodeModel = new DefaultTableModel(new Object[]{ "序号", "节点名称", "距启动(小时)", "提醒" }, 0) {
            @Override public boolean isCellEditable(int r, int c) { return c == 3; }
            @Override public Class<?> getColumnClass(int c) { return c == 3 ? Boolean.class : Object.class; }
            @Override public void setValueAt(Object v, int r, int c) {
                super.setValueAt(v, r, c);
                if (c != 3 || r < 0 || r >= tplNodeIds.size()) return;
                try {
                    Map<String, String> p = new LinkedHashMap<String, String>();
                    p.put("node_id", tplNodeIds.get(r));
                    p.put("name", str(getValueAt(r, 1)));
                    p.put("offset_hours", String.valueOf(num(getValueAt(r, 2))));
                    p.put("reminder", String.valueOf(Boolean.TRUE.equals(v)));
                    api.tplNodeUpdate(p);
                } catch (Exception ex) { error(ex); }
            }
        };
        tplNodeTable = new JTable(tplNodeModel);
        tplNodeTable.setRowHeight(32);
        tplNodeTable.setFont(font(DesktopApp.FS_BODY, Font.PLAIN));
        tplNodeTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        // 序号列画成序号圆点，提醒列用可见勾选框，直观展示开关状态
        tplNodeTable.getColumnModel().getColumn(0).setCellRenderer(new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object value,
                    boolean selected, boolean focus, int row, int column) {
                JLabel l = (JLabel) super.getTableCellRendererComponent(t, value, selected, focus, row, column);
                l.setHorizontalAlignment(SwingConstants.CENTER);
                l.setOpaque(true);
                l.setBackground(selected ? api.primary() : api.panel());
                l.setForeground(selected ? contrastOn(api.primary()) : api.text());
                l.putClientProperty("ft.dot", Boolean.TRUE);
                return l;
            }
            @Override protected void paintComponent(Graphics g) {
                if (!Boolean.TRUE.equals(getClientProperty("ft.dot"))) { super.paintComponent(g); return; }
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(getBackground());
                g2.fillRect(0, 0, getWidth(), getHeight());
                int d = Math.min(20, getHeight() - 4);
                g2.setColor(api.primary());
                g2.fillOval((getWidth() - d) / 2, (getHeight() - d) / 2, d, d);
                g2.setColor(contrastOn(api.primary()));
                g2.setFont(font(11, Font.BOLD));
                String s = getText() == null ? "" : getText();
                java.awt.FontMetrics fm = g2.getFontMetrics();
                g2.drawString(s, (getWidth() - fm.stringWidth(s)) / 2,
                        (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
                g2.dispose();
            }
        });
        tplNodeTable.getColumnModel().getColumn(3).setCellRenderer(new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object value,
                    boolean selected, boolean focus, int row, int column) {
                JCheckBox box = new JCheckBox();
                box.setSelected(Boolean.TRUE.equals(value));
                box.setHorizontalAlignment(SwingConstants.CENTER);
                box.setOpaque(true);
                box.setBackground(selected ? api.primary() : api.panel());
                box.setForeground(selected ? contrastOn(api.primary()) : api.text());
                box.setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 4));
                return box;
            }
        });
        fixTableHeader(tplNodeTable);
        tplCount = new JLabel("节点数：0");
        tplCount.setFont(font(12, Font.BOLD));

        JPanel nodeBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        JButton add = themedButton("新增节点", false);
        add.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { addTemplateNode(); }
        });
        JButton edit = themedButton("编辑名称", false);
        edit.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { editTemplateNode(); }
        });
        JButton up = themedButton("上移", false);
        up.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { moveTemplateNode("up"); }
        });
        JButton down = themedButton("下移", false);
        down.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { moveTemplateNode("down"); }
        });
        JButton del = themedButton("删除节点", false);
        themePainters.add(new Runnable() {
            @Override public void run() { styleDangerButton(del, true); }
        });
        del.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { deleteTemplateNode(); }
        });
        JButton restore = themedButton("恢复内置模板", false);
        restore.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { restoreTemplate(); }
        });
        nodeBar.add(tplCount); nodeBar.add(add); nodeBar.add(edit);
        nodeBar.add(up); nodeBar.add(down); nodeBar.add(del); nodeBar.add(restore);

        JPanel nodePanel = new JPanel(new BorderLayout(6, 6));
        nodePanel.add(nodeBar, BorderLayout.NORTH);
        nodePanel.add(new JScrollPane(tplNodeTable), BorderLayout.CENTER);

        // 右侧下部：节点详情里的流转审计（只增表 log.instance_node_transitions）
        auditModel = new DefaultTableModel(new Object[]{ "时间", "状态变更", "起始节点", "到达节点", "操作人", "说明" }, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        auditTable = new JTable(auditModel);
        auditTable.setRowHeight(30);
        auditTable.setFont(font(DesktopApp.FS_BODY, Font.PLAIN));
        fixTableHeader(auditTable);
        auditInstance = new JComboBox<String>();
        auditInstance.setPreferredSize(new Dimension(260, 26));
        auditInstance.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { refreshTransitions(); }
        });
        JLabel auditTitle = new JLabel("节点流转历史（谁 · 何时 · 从什么状态到什么状态）");
        auditTitle.setFont(font(12, Font.BOLD));
        JPanel auditTitleRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        auditTitleRow.setOpaque(false);
        auditTitleRow.add(auditTitle);
        JPanel auditCtrlRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        auditCtrlRow.setOpaque(false);
        auditCtrlRow.add(new JLabel("流程实例："));
        auditCtrlRow.add(auditInstance);
        JButton auditRefresh = themedButton("刷新流转历史", false);
        auditRefresh.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { refreshTemplates(); }
        });
        auditCtrlRow.add(auditRefresh);
        // 标题与控件分两行：流式布局在窄面板上换行时不会被 BorderLayout.NORTH 裁掉
        JPanel auditBar = new JPanel();
        auditBar.setLayout(new BoxLayout(auditBar, BoxLayout.Y_AXIS));
        auditBar.setOpaque(false);
        auditTitleRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        auditCtrlRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        auditBar.add(auditTitleRow);
        auditBar.add(auditCtrlRow);
        JPanel auditPanel = new JPanel(new BorderLayout(6, 6));
        auditPanel.add(auditBar, BorderLayout.NORTH);
        auditPanel.add(new JScrollPane(auditTable), BorderLayout.CENTER);
        auditPanel.setPreferredSize(new Dimension(400, 240));

        JPanel right = new JPanel(new BorderLayout(6, 6));
        right.add(nodePanel, BorderLayout.CENTER);
        right.add(auditPanel, BorderLayout.SOUTH);
        // 右侧流转历史表列较多，最小宽度过大会把左侧模板卡片挤到只剩滚动条宽度
        right.setMinimumSize(new Dimension(420, 200));
        leftScroll.setMinimumSize(new Dimension(260, 200));

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftScroll, right);
        split.setResizeWeight(0.30);
        split.setDividerLocation(300);
        root.add(split, BorderLayout.CENTER);

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        JButton refresh = themedButton("刷新模板", false);
        refresh.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { refreshTemplates(); }
        });
        bar.add(refresh);
        // 自定义流程模式入口：用户可自主新增模式并定义节点（距启动小时数）
        JButton modes = themedButton("自定义模式管理", false);
        modes.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) {
                javax.swing.JFrame top = (javax.swing.JFrame) javax.swing.SwingUtilities.getWindowAncestor(root);
                javax.swing.JDialog dlg = new javax.swing.JDialog(top, "自定义流程模式", true);
                FlowModePanel panel = new FlowModePanel(api);
                dlg.setContentPane(panel.build());
                dlg.setSize(880, 560);
                dlg.setLocationRelativeTo(top);
                dlg.setVisible(true);
            }
        });
        bar.add(modes);
        root.add(bar, BorderLayout.SOUTH);

        refreshTemplates();
        applyTheme(root);
        return root;
    }

    /**
     * 加载模板卡片（业务类型 + 节点数 + 图标），默认选中当前模板。
     * 改为 FlowTemplatePresenter 异步加载（loadTemplates）：取数完成后在 EDT 回调
     * {@link #setTemplates(Map)} 构建卡片，再刷新节点明细与实例下拉。
     */
    private void refreshTemplates() {
        api.loadTemplates(this);
    }

    /**
     * FlowTemplateView.setTemplates 实现：用服务端 templates 列表重建 2x2 模板卡片，
     * 随后同步刷新节点明细与流转审计的实例下拉。由 FlowTemplatePresenter.load 在 EDT 回调。
     */
    @Override public void setTemplates(Map<String, Object> templates) {
        try {
            List<Map<String, Object>> list = new ArrayList<Map<String, Object>>();
            Object raw = templates == null ? null : templates.get("templates");
            if (raw instanceof List) {
                for (Object o : (List<?>) raw) {
                    if (!(o instanceof Map)) continue;
                    @SuppressWarnings("unchecked")
                    Map<String, Object> t = (Map<String, Object>) o;
                    list.add(t);
                }
            }
            templateBiz.clear();
            if (tplGrid != null) {
                tplGrid.removeAll();
                tplPainters.clear();
            }
            for (Map<String, Object> t : list) {
                String biz = str(t.get("biz_type"));
                Object nodes = t.get("nodes");
                int cnt = nodes instanceof List ? ((List<?>) nodes).size() : 0;
                int index = templateBiz.size();
                templateBiz.add(biz);
                if (tplGrid != null) tplGrid.add(templateCard(index, biz, cnt));
            }
            if (tplGrid != null) {
                if (templateBiz.isEmpty()) {
                    JLabel empty = new JLabel("暂无模板，请检查模板表数据");
                    empty.setFont(font(12, Font.PLAIN));
                    tplGrid.add(empty);
                }
                tplGrid.revalidate();
                tplGrid.repaint();
            }
            if (templateBiz.isEmpty()) {
                tplNodeModel.setRowCount(0);
                tplNodeIds.clear();
                tplNodeKeys.clear();
                tplCount.setText("节点数：0");
                return;
            }
            tplIndex = Math.min(Math.max(tplIndex, 0), templateBiz.size() - 1);
            // 卡片重绘后同步选中态，再刷新节点明细
            runAll(tplPainters);
            refreshTemplateNodes();
            refreshInstances();
        } catch (Exception e) { error(e); }
    }

    /** 单张模板卡片：图标 + 业务类型名 + 节点数，点击切换右侧明细。 */
    private JPanel templateCard(final int index, String biz, int nodeCount) {
        final Color base = bizBase(biz);
        final SurfacePanel card = new SurfacePanel(new BorderLayout());
        card.setArc(12);

        final JLabel icon = new JLabel(biz.isEmpty() ? "★" : biz.substring(0, 1), SwingConstants.CENTER);
        icon.setFont(font(DesktopApp.FS_H2, Font.BOLD));
        icon.setOpaque(true);
        icon.setPreferredSize(new Dimension(40, 40));
        icon.setMinimumSize(new Dimension(40, 40));
        icon.setMaximumSize(new Dimension(40, 40));
        icon.setAlignmentX(Component.CENTER_ALIGNMENT);

        final JLabel name = new JLabel(biz);
        name.setFont(font(DesktopApp.FS_BODY, Font.BOLD));
        name.setAlignmentX(Component.CENTER_ALIGNMENT);
        final JLabel count = new JLabel(nodeCount + " 个节点");
        count.setFont(font(DesktopApp.FS_META, Font.PLAIN));
        count.setAlignmentX(Component.CENTER_ALIGNMENT);

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setOpaque(false);
        body.setBorder(BorderFactory.createEmptyBorder(16, 8, 14, 8));
        body.add(icon);
        body.add(Box.createVerticalStrut(10));
        body.add(name);
        body.add(Box.createVerticalStrut(5));
        body.add(count);
        card.add(body, BorderLayout.CENTER);
        // 垂直布局：左栏较窄时名称与节点数仍完整显示（参考项目卡片的信息层级）
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.setPreferredSize(new Dimension(160, 132));

        Runnable paint = new Runnable() {
            @Override public void run() {
                boolean selected = index == tplIndex;
                card.setSurface(selected ? mix(api.panel(), base, 0.10) : api.panel(),
                        selected ? api.primary() : api.border(), null);
                icon.setBackground(mix(api.panel(), base, 0.24));
                icon.setForeground(tagFg(base));
                icon.setBorder(DesktopApp.roundedBorder(null, 10));
                name.setForeground(api.text());
                count.setForeground(muted());
            }
        };
        tplPainters.add(paint);
        paint.run();

        MouseAdapter click = new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                tplIndex = index;
                refreshTemplateNodes();
                runAll(tplPainters);
            }
        };
        installMouse(card, click);
        setHandCursor(card);
        return card;
    }

    /** 加载选中模板的节点明细（提醒列支持直接勾选）。 */
    @SuppressWarnings("unchecked")
    private void refreshTemplateNodes() {
        if (tplIndex < 0 || tplIndex >= templateBiz.size()) return;
        String biz = templateBiz.get(tplIndex);
        try {
            Map<String, Object> r = api.templates(biz);  // Presenter：按业务类型读模板节点
            Object raw = r == null ? null : r.get("templates");
            List<Map<String, Object>> nodes = new ArrayList<Map<String, Object>>();
            if (raw instanceof List) {
                for (Object o : (List<Object>) raw) {
                    if (!(o instanceof Map)) continue;
                    Map<String, Object> t = (Map<String, Object>) o;
                    if (!biz.equals(str(t.get("biz_type")))) continue;
                    Object ns = t.get("nodes");
                    if (ns instanceof List) {
                        for (Object n : (List<Object>) ns) if (n instanceof Map) nodes.add((Map<String, Object>) n);
                    }
                    break;
                }
            }
            tplNodeModel.setRowCount(0);
            tplNodeIds.clear(); tplNodeKeys.clear();
            int i = 1;
            for (Map<String, Object> nd : nodes) {
                Object off = nd.get("offset_hours");
                Object offVal = off instanceof Number ? Double.valueOf(((Number) off).doubleValue()) : Integer.valueOf(0);
                tplNodeModel.addRow(new Object[]{ Integer.valueOf(i++), str(nd.get("name")), offVal,
                        Boolean.valueOf(Boolean.TRUE.equals(nd.get("reminder"))) });
                tplNodeIds.add(str(nd.get("id")));
                tplNodeKeys.add(str(nd.get("node_key")));
            }
            tplCount.setText("节点数：" + nodes.size());
            auditModel.setRowCount(0);
        } catch (Exception e) { error(e); }
    }

    /** 流程实例下拉：复用 flow_tasks 取全部任务，供审计面板选择。 */
    @SuppressWarnings("unchecked")
    private void refreshInstances() {
        try {
            List<Map<String, Object>> tasks = api.tasks("全部", "全部");  // Presenter：全部任务，供审计下拉使用
            Object prev = auditInstance.getSelectedItem();
            auditInstance.removeAllItems();
            auditInstanceIds.clear();
            if (tasks != null) {
                for (Map<String, Object> t : tasks) {
                    auditInstanceIds.add(str(t.get("id")));
                    auditInstance.addItem(str(t.get("instance_no")) + " · " + str(t.get("customer_name")));
                }
            }
            if (prev != null) auditInstance.setSelectedItem(prev);
            if (auditInstance.getItemCount() > 0 && auditInstance.getSelectedIndex() < 0) auditInstance.setSelectedIndex(0);
        } catch (Exception e) { error(e); }
    }

    /** 读取所选实例的节点流转历史，展示操作动作、时间、操作人与起止节点。 */
    private void refreshTransitions() {
        auditModel.setRowCount(0);
        int i = auditInstance.getSelectedIndex();
        if (i < 0 || i >= auditInstanceIds.size()) return;
        try {
            List<Map<String, Object>> transitions = api.transitions(auditInstanceIds.get(i));  // Presenter：流转历史
            if (transitions == null) return;
            for (Map<String, Object> t : transitions) {
                String from = str(t.get("from_node_key"));
                String to = str(t.get("to_node_key"));
                auditModel.addRow(new Object[]{
                        fmt(t.get("created_at")), cnAction(str(t.get("action"))),
                        from.isEmpty() ? "—" : from, to,
                        str(t.get("operator_id")), str(t.get("reason"))
                });
            }
        } catch (Exception e) { error(e); }
    }

    private void addTemplateNode() {
        if (templateBiz.isEmpty()) { JOptionPane.showMessageDialog(tplGrid, "请先刷新模板"); return; }
        String name = JOptionPane.showInputDialog(tplGrid, "新节点名称：");
        if (name == null || name.trim().isEmpty()) return;
        String h = JOptionPane.showInputDialog(tplGrid, "距任务启动多少小时？", "24");
        int hours = 24;
        try { if (h != null && !h.trim().isEmpty()) hours = Integer.parseInt(h.trim()); } catch (NumberFormatException ignore) { }
        try {
            Map<String, String> p = new LinkedHashMap<String, String>();
            p.put("biz", templateBiz.get(tplIndex)); p.put("name", name.trim());
            p.put("offset_hours", String.valueOf(hours)); p.put("reminder", "1");
            api.tplNodeAdd(p);  // Presenter：新增模板节点
            refreshTemplates();
        } catch (Exception e) { error(e); }
    }

    private void editTemplateNode() {
        int r = tplNodeTable.getSelectedRow();
        if (r < 0 || r >= tplNodeIds.size()) { JOptionPane.showMessageDialog(tplGrid, "请先选择一个节点"); return; }
        String name = JOptionPane.showInputDialog(tplGrid, "节点名称：", str(tplNodeModel.getValueAt(r, 1)));
        if (name == null || name.trim().isEmpty()) return;
        String h = JOptionPane.showInputDialog(tplGrid, "距任务启动多少小时？", String.valueOf(num(tplNodeModel.getValueAt(r, 2))));
        if (h == null) return;
        int hours;
        try { hours = Integer.parseInt(h.trim()); } catch (Exception ex) { JOptionPane.showMessageDialog(tplGrid, "距启动小时必须是整数"); return; }
        try {
            Map<String, String> p = new LinkedHashMap<String, String>();
            p.put("node_id", tplNodeIds.get(r)); p.put("name", name.trim());
            p.put("offset_hours", String.valueOf(hours));
            p.put("reminder", String.valueOf(Boolean.TRUE.equals(tplNodeModel.getValueAt(r, 3))));
            api.tplNodeUpdate(p);  // Presenter：编辑模板节点
            refreshTemplateNodes();
        } catch (Exception e) { error(e); }
    }

    private void moveTemplateNode(String direction) {
        int r = tplNodeTable.getSelectedRow();
        if (r < 0 || r >= tplNodeIds.size()) { JOptionPane.showMessageDialog(tplGrid, "请先选择一个节点"); return; }
        try {
            Map<String, String> p = new LinkedHashMap<String, String>();
            p.put("node_id", tplNodeIds.get(r)); p.put("direction", direction);
            api.tplNodeMove(p);  // Presenter：模板节点上移/下移
            refreshTemplateNodes();
            int target = Math.max(0, Math.min(tplNodeModel.getRowCount() - 1,
                    r + ("up".equals(direction) ? -1 : 1)));
            tplNodeTable.setRowSelectionInterval(target, target);
        } catch (Exception e) { error(e); }
    }

    private void deleteTemplateNode() {
        int r = tplNodeTable.getSelectedRow();
        if (r < 0 || r >= tplNodeIds.size()) { JOptionPane.showMessageDialog(tplGrid, "请先选择一个节点"); return; }
        // 四种模板均为内置模板，删除前必须二次确认
        int yes = JOptionPane.showConfirmDialog(tplGrid,
                "这是内置模板节点，确定删除吗？\n可通过「恢复内置模板」撤销。", "二次确认",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (yes != JOptionPane.YES_OPTION) return;
        try {
            Map<String, String> p = new LinkedHashMap<String, String>();
            p.put("node_id", tplNodeIds.get(r));
            api.tplNodeDelete(p);  // Presenter：删除模板节点
            refreshTemplates();
        } catch (Exception e) { error(e); }
    }

    private void restoreTemplate() {
        if (templateBiz.isEmpty()) { JOptionPane.showMessageDialog(tplGrid, "请先刷新模板"); return; }
        int yes = JOptionPane.showConfirmDialog(tplGrid,
                "确定恢复「" + templateBiz.get(tplIndex) + "」的内置节点吗？\n自定义节点将被移除。", "二次确认",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (yes != JOptionPane.YES_OPTION) return;
        try {
            Map<String, String> p = new LinkedHashMap<String, String>();
            p.put("biz", templateBiz.get(tplIndex));
            api.tplNodeRestore(p);  // Presenter：恢复内置模板节点
            refreshTemplates();
        } catch (Exception e) { error(e); }
    }

    /** CK_int_action 只允许七个英文值，这里映射成中文展示。 */
    private static String cnAction(String a) {
        if (a == null) return "";
        if ("enter".equals(a)) return "进入";
        if ("complete".equals(a)) return "完成";
        if ("skip".equals(a)) return "跳过";
        if ("reject".equals(a)) return "驳回";
        if ("rollback".equals(a)) return "回退";
        if ("reassign".equals(a)) return "改派";
        if ("reschedule".equals(a)) return "改期";
        return a;
    }

    /* ============ 模块四：提醒通知 ============ */

    public JPanel buildReminders() {
        remindersRoot = new JPanel(new BorderLayout(14, 16));
        remindersRoot.putClientProperty("ft.theme.canvas", Boolean.TRUE);
        remindersRoot.setBorder(BorderFactory.createEmptyBorder(22, 26, 20, 26));

        // 顶部：紧急度筛选标签（胶囊按钮）+ 红色逾期角标
        JPanel top = new JPanel(new BorderLayout(8, 0));
        JPanel filterRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        filterRow.setOpaque(false);
        JLabel urgencyLabel = new JLabel("紧急度");
        urgencyLabel.setFont(font(13, Font.BOLD));
        filterRow.add(urgencyLabel);
        urgencyFilter = new JComboBox<String>(URGENCY);  // 隐藏的数据载体，保留原有筛选逻辑
        final List<JButton> pills = new ArrayList<JButton>();
        for (final String u : URGENCY) {
            final JButton pill = new JButton(u);
            pill.setFocusPainted(false);
            pill.addActionListener(new ActionListener() {
                @Override public void actionPerformed(ActionEvent e) {
                    urgencyFilter.setSelectedItem(u);
                    refreshReminders();
                    runAll(themePainters);
                }
            });
            pills.add(pill);
            filterRow.add(pill);
            themePainters.add(new Runnable() {
                @Override public void run() {
                    boolean active = u.equals(String.valueOf(urgencyFilter.getSelectedItem()));
                    styleButton(pill, active ? api.primary() : api.panel(), active);
                }
            });
        }
        top.add(filterRow, BorderLayout.WEST);
        JPanel badgeBox = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        badgeBox.setOpaque(false);
        overdueBadge = new JLabel("逾期 0", SwingConstants.CENTER);
        overdueBadge.setFont(font(12, Font.BOLD));
        overdueBadge.setOpaque(true);
        overdueBadge.setBorder(DesktopApp.roundedBorder(new Color(0, 0, 0, 0), 12));
        badgeBox.add(overdueBadge);
        top.add(badgeBox, BorderLayout.EAST);
        remindersRoot.add(top, BorderLayout.NORTH);

        reminderList = new JPanel();
        reminderList.setLayout(new BoxLayout(reminderList, BoxLayout.Y_AXIS));
        JScrollPane listScroll = new JScrollPane(reminderList,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        listScroll.setBorder(BorderFactory.createEmptyBorder());
        listScroll.getVerticalScrollBar().setUnitIncrement(18);
        remindersRoot.add(listScroll, BorderLayout.CENTER);

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        JButton refresh = themedButton("刷新提醒", false);
        refresh.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { refreshReminders(); }
        });
        JButton scan = themedButton("立即扫描提醒", false);
        scan.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) {
                try {
                    Map<String, Object> r = api.reminderScan();  // Presenter：提醒扫描
                    JOptionPane.showMessageDialog(remindersRoot, "本次新增提醒 " + num(r == null ? null : r.get("added")) + " 条");
                    refreshReminders();
                } catch (Exception ex) { error(ex); }
            }
        });
        bar.add(refresh);
        bar.add(scan);
        remindersRoot.add(bar, BorderLayout.SOUTH);

        urgencyFilter.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { refreshReminders(); }
        });
        themePainters.add(new Runnable() {
            @Override public void run() { updateBadge(overdueBadge, overdueCount); }
        });

        refreshReminders();
        applyTheme(remindersRoot);
        return remindersRoot;
    }

    /** 提醒卡片：左侧 4px 紧急度色条 + 节点/客户/截止/稍后次数 + 右侧操作按钮。 */
    private JPanel reminderCard(Map<String, Object> x) {
        final String nodeId = str(x.get("node_id"));
        final String code = str(x.get("urgency"));
        final Color base = urgencyColor(code);

        final SurfacePanel card = new SurfacePanel(new BorderLayout(14, 0));
        card.setArc(12);

        final JLabel title = new JLabel(blank(str(x.get("node_name")), "（未命名节点）"));
        title.setFont(font(DesktopApp.FS_H3 + 1, Font.BOLD));
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        final JLabel desc = new JLabel(blank(str(x.get("customer_name")), "—")
                + " · " + blank(str(x.get("container")), "—")
                + " · " + ft.store.flow.FlowValues.bizName(str(x.get("biz_type"))));
        desc.setFont(font(DesktopApp.FS_BODY, Font.PLAIN));
        desc.setAlignmentX(Component.LEFT_ALIGNMENT);
        final JLabel due = new JLabel("截止 " + fmt(x.get("due_at")));
        due.setFont(font(DesktopApp.FS_META + 1, Font.PLAIN));
        final JLabel extra = new JLabel(urgencyCn(code) + " · 稍后 " + num(x.get("snooze_count")) + " 次");
        extra.setFont(font(DesktopApp.FS_META + 1, Font.PLAIN));
        JPanel meta = new JPanel(new BorderLayout(8, 0));
        meta.setOpaque(false);
        meta.setAlignmentX(Component.LEFT_ALIGNMENT);
        meta.add(due, BorderLayout.WEST);
        meta.add(extra, BorderLayout.EAST);
        meta.setMaximumSize(new Dimension(Integer.MAX_VALUE, meta.getPreferredSize().height));

        JPanel info = new JPanel();
        info.setLayout(new BoxLayout(info, BoxLayout.Y_AXIS));
        info.setOpaque(false);
        info.setBorder(BorderFactory.createEmptyBorder(10, 14, 10, 2));
        info.add(title);
        info.add(Box.createVerticalStrut(3));
        info.add(desc);
        info.add(Box.createVerticalStrut(4));
        info.add(meta);
        info.add(Box.createVerticalGlue());
        card.add(info, BorderLayout.CENTER);

        final JButton done = new JButton("标记完成");
        done.putClientProperty("node_id", nodeId);
        done.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { rowNodeComplete(done); }
        });
        final JButton s30 = new JButton("稍后30分");
        s30.putClientProperty("node_id", nodeId);
        s30.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { rowSnooze(s30, 30); }
        });
        final JButton s60 = new JButton("稍后1小时");
        s60.putClientProperty("node_id", nodeId);
        s60.addActionListener(new ActionListener() {
            @Override public void actionPerformed(ActionEvent e) { rowSnooze(s60, 60); }
        });
        JPanel actions = new JPanel();
        actions.setLayout(new BoxLayout(actions, BoxLayout.Y_AXIS));
        actions.setOpaque(false);
        JButton[] buttons = { done, s30, s60 };
        for (int i = 0; i < buttons.length; i++) {
            buttons[i].setAlignmentX(Component.LEFT_ALIGNMENT);
            buttons[i].setMaximumSize(new Dimension(112, 30));
            buttons[i].setPreferredSize(new Dimension(112, 30));
            if (i > 0) actions.add(Box.createVerticalStrut(5));
            actions.add(buttons[i]);
        }
        // 按钮固定贴顶，避免卡片变高时按钮被均分拉开
        JPanel actionsWrap = new JPanel(new BorderLayout());
        actionsWrap.setOpaque(false);
        actionsWrap.setBorder(BorderFactory.createEmptyBorder(10, 0, 10, 12));
        actionsWrap.add(actions, BorderLayout.NORTH);
        card.add(actionsWrap, BorderLayout.EAST);

        Runnable paint = new Runnable() {
            @Override public void run() {
                card.setSurface("overdue".equals(code) ? mix(api.panel(), api.danger(), 0.06) : api.panel(),
                        api.border(), base);
                title.setForeground(api.text());
                desc.setForeground(muted());
                due.setForeground("overdue".equals(code) ? api.danger() : muted());
                extra.setForeground(muted());
                styleButton(done, api.success(), true);
                styleButton(s30, api.alternate(), false);
                styleButton(s60, api.alternate(), false);
            }
        };
        reminderPainters.add(paint);
        paint.run();

        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        Dimension pref = card.getPreferredSize();
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, pref.height));
        return card;
    }

    private void rowNodeComplete(JButton src) {  // 页面：提醒卡片“完成”按钮
        String nodeId = str(src.getClientProperty("node_id"));
        if (nodeId.isEmpty()) return;
        try {
            // 完成语义（node_id + status=done）由 FlowReminderPresenter.completeNode 固定，View 不再拼状态码
            api.completeNode(nodeId);
            JOptionPane.showMessageDialog(remindersRoot, "节点已标记完成");
            refreshReminders();
        } catch (Exception ex) { error(ex); }
    }

    private void rowSnooze(JButton src, int minutes) {  // 页面：稍后提醒按钮（30 分/1 小时）
        String nodeId = str(src.getClientProperty("node_id"));
        if (nodeId.isEmpty()) return;
        try {
            Map<String, String> p = new LinkedHashMap<String, String>();
            p.put("node_id", nodeId);
            p.put("minutes", String.valueOf(minutes));
            api.snooze(p);  // Presenter：稍后提醒
            JOptionPane.showMessageDialog(remindersRoot, "已稍后提醒 " + minutes + " 分钟");
            refreshReminders();
        } catch (Exception ex) { error(ex); }
    }

    /**
     * 刷新提醒：改为 FlowReminderPresenter 异步加载（loadReminders），后台取 reminders + counts，
     * 切回 EDT 后回调 {@link #setReminders(List)} 渲染卡片、{@link #setCounts(Map)} 更新逾期角标。
     */
    private void refreshReminders() {
        api.loadReminders(this);
    }

    /**
     * FlowReminderView.setReminders 实现：按当前紧急度筛选重建提醒卡片列表。
     * 由 FlowReminderPresenter.load 在 EDT 回调（列表已完成 reminders 键提取）。
     */
    @Override public void setReminders(List<Map<String, Object>> reminders) {
        try {
            String want = urgencyFilter == null ? "全部" : String.valueOf(urgencyFilter.getSelectedItem());
            if (reminderList == null) return;
            reminderList.removeAll();
            reminderPainters.clear();
            int shown = 0;
            if (reminders != null) {
                for (Map<String, Object> x : reminders) {
                    if (!matchUrgency(want, str(x.get("urgency")))) continue;
                    reminderList.add(reminderCard(x));
                    reminderList.add(Box.createVerticalStrut(8));
                    shown++;
                }
            }
            if (shown == 0) {
                final JLabel empty = new JLabel("暂无待处理提醒");
                empty.setFont(font(12, Font.PLAIN));
                empty.setAlignmentX(Component.LEFT_ALIGNMENT);
                empty.setBorder(BorderFactory.createEmptyBorder(18, 6, 18, 6));
                reminderList.add(empty);
                reminderPainters.add(new Runnable() {
                    @Override public void run() { empty.setForeground(muted()); }
                });
                empty.setForeground(muted());
            }
            // 卡片顶部对齐：余下的纵向空间由 glue 吸收
            reminderList.add(Box.createVerticalGlue());
            reminderList.revalidate();
            reminderList.repaint();
            runThemePainters();
        } catch (Exception e) { error(e); }
    }

    /**
     * FlowReminderCountsView.setCounts 实现：按服务端 counts.overdue 更新「逾期 N」角标。
     * 由 FlowReminderPresenter.load 在 setReminders 之后于 EDT 回调；counts 缺失按 0 处理。
     */
    @Override public void setCounts(Map<String, Object> counts) {
        overdueCount = counts == null ? 0 : num(counts.get("overdue"));
        updateBadge(overdueBadge, overdueCount);
    }

    private void updateBadge(JLabel badge, int overdue) {
        if (badge == null) return;
        Color bg = overdue > 0 ? api.danger() : api.success();
        badge.setText("逾期 " + overdue);
        badge.setBackground(bg);
        badge.setForeground(contrastOn(bg));
    }

    /** 紧急度筛选：全部 / 已逾期 / 今日 / 明日 / 本周。 */
    private static boolean matchUrgency(String want, String code) {
        if (want == null || "全部".equals(want)) return true;
        if ("已逾期".equals(want)) return "overdue".equals(code);
        if ("今日".equals(want)) return "today".equals(code) || "critical".equals(code);
        if ("明日".equals(want)) return "upcoming".equals(code);
        if ("本周".equals(want)) return "info".equals(code) || code.isEmpty();
        return true;
    }

    /** 数据库紧急度码 → 界面中文。 */
    private static String urgencyCn(String code) {
        if ("overdue".equals(code)) return "已逾期";
        if ("critical".equals(code)) return "4h内紧急";
        if ("today".equals(code)) return "今日截止";
        if ("upcoming".equals(code)) return "明日截止";
        if ("info".equals(code)) return "本周内";
        return code == null ? "" : code;
    }

    /* ================= 自建组件与主题配色 ================= */

    /** 企业卡片容器：自绘圆角面 + 轻阴影 + 可选左侧状态色条，明暗主题均由 painter 注入颜色。 */
    private static final class SurfacePanel extends JPanel {
        private Color surface = Color.WHITE;
        private Color stroke = new Color(226, 232, 240);
        private Color accent;
        private boolean topAccent;
        private int arc = 10;
        private boolean hover;

        SurfacePanel(LayoutManager layout) {
            super(layout);
            setOpaque(false);
            // 卡片 hover：极轻提亮 + 加深阴影，符合现代工作台的交互反馈
            addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { hover = true; repaint(); }
                @Override public void mouseExited(MouseEvent e) { hover = false; repaint(); }
            });
        }

        void setSurface(Color bg, Color line, Color accentColor) {
            setSurface(bg, line, accentColor, false);
        }

        void setSurface(Color bg, Color line, Color accentColor, boolean top) {
            this.surface = bg == null ? Color.WHITE : bg;
            this.stroke = line == null ? new Color(226, 232, 240) : line;
            this.accent = accentColor;
            this.topAccent = top;
            repaint();
        }

        void setArc(int v) { this.arc = v; }

        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            Shape round = new RoundRectangle2D.Float(0, 0, Math.max(1, w - 1), Math.max(1, h - 1), arc, arc);
            // 双层极轻阴影，hover 时略加深，避免生硬黑框
            g2.setColor(new Color(15, 23, 42, hover ? 12 : 8));
            g2.fill(new RoundRectangle2D.Float(1, 3, Math.max(1, w - 2), Math.max(1, h - 2), arc + 2, arc + 2));
            g2.setColor(new Color(15, 23, 42, hover ? 22 : 14));
            g2.fill(new RoundRectangle2D.Float(1, 2, Math.max(1, w - 2), Math.max(1, h - 3), arc, arc));
            g2.setColor(surface);
            g2.fill(round);
            if (hover) {
                g2.setColor(new Color(255, 255, 255, 12));
                g2.fill(round);
            }
            if (accent != null) {
                Shape old = g2.getClip();
                g2.setClip(round);
                g2.setColor(accent);
                if (topAccent) g2.fillRect(0, 0, w, 3);
                else g2.fillRect(0, 0, 4, h);
                g2.setClip(old);
            }
            g2.setColor(stroke);
            g2.draw(round);
            g2.dispose();
        }
    }

    /** 四列看板容器：四列时铺满视口宽度（无需横向滚动），单列筛选时按固定宽度滚动。 */
    private static final class ScrollRow extends JPanel implements Scrollable {
        private boolean trackWidth;

        ScrollRow(LayoutManager layout) {
            super(layout);
            setOpaque(true);
        }

        void setTrackWidth(boolean v) { trackWidth = v; }

        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) { return 24; }
        @Override public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) { return 120; }
        @Override public boolean getScrollableTracksViewportWidth() { return trackWidth; }
        @Override public boolean getScrollableTracksViewportHeight() { return true; }
    }

    /** 卡片内细进度条：自绘，颜色由主题回调更新，明暗两种主题都清晰可见。 */
    private static final class Bar extends JComponent {
        private final double ratio;
        private Color fill;
        private Color track;

        Bar(double ratio) {
            this.ratio = Math.max(0d, Math.min(1d, ratio));
            setOpaque(false);
            setPreferredSize(new Dimension(56, 6));
            setMinimumSize(new Dimension(56, 6));
            setMaximumSize(new Dimension(56, 6));
        }

        void setColors(Color fillColor, Color trackColor) {
            this.fill = fillColor;
            this.track = trackColor;
            repaint();
        }

        @Override protected void paintComponent(Graphics g) {
            if (fill == null || track == null) return;
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            g2.setColor(track);
            g2.fillRoundRect(0, 0, w, h, h, h);
            int filled = (int) Math.round(w * ratio);
            if (filled > 0) {
                g2.setColor(fill);
                g2.fillRoundRect(0, 0, Math.max(filled, h), h, h, h);
            }
            g2.dispose();
        }
    }

    /** 统一按钮外观：主/次/危险三态，复用宿主的圆角描边 + hover 反馈。 */
    private void styleButton(JButton b, Color bg, boolean filled) {
        b.setFont(font(DesktopApp.FS_BODY, filled ? Font.BOLD : Font.PLAIN));
        DesktopApp.configureButton(b, bg, filled ? contrastOn(bg) : api.text(),
                filled ? bg : api.border(), filled, 8);
    }

    /** 危险按钮：红底白字，用于删除等不可逆操作。 */
    private void styleDangerButton(JButton b, boolean filled) {
        b.setFont(font(DesktopApp.FS_BODY, Font.BOLD));
        DesktopApp.configureButton(b, filled ? api.danger() : api.panel(),
                filled ? contrastOn(api.danger()) : api.danger(),
                filled ? api.danger() : api.danger(), filled, 8);
    }

    /** 带主题回调的按钮：切换主题时自动重新着色。 */
    private JButton themedButton(String text, final boolean primaryStyle) {
        final JButton b = new JButton(text);
        b.setFocusPainted(false);
        Runnable paint = new Runnable() {
            @Override public void run() {
                styleButton(b, primaryStyle ? api.primary() : api.alternate(), primaryStyle);
            }
        };
        themePainters.add(paint);
        paint.run();
        return b;
    }

    /** 下拉框统一配色：Windows LAF 会忽略背景色，必须换成 BasicComboBoxUI + 自绘列表项。 */
    private void styleCombo(JComboBox<?> box) {
        if (box.getUI() == null
                || box.getUI().getClass() != javax.swing.plaf.basic.BasicComboBoxUI.class) {
            box.setUI(new javax.swing.plaf.basic.BasicComboBoxUI());
        }
        box.setOpaque(true);
        box.setBackground(api.panel());
        box.setForeground(api.text());
        box.setFont(font(12, Font.PLAIN));
        box.setBorder(BorderFactory.createCompoundBorder(
                DesktopApp.roundedBorder(api.border(), 6),
                BorderFactory.createEmptyBorder(2, 6, 2, 6)));
        box.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value,
                    int index, boolean selected, boolean focus) {
                JLabel l = (JLabel) super.getListCellRendererComponent(list, value, index, selected, focus);
                l.setOpaque(true);
                l.setBackground(selected ? api.primary() : api.panel());
                l.setForeground(selected ? contrastOn(api.primary()) : api.text());
                l.setBorder(BorderFactory.createEmptyBorder(3, 6, 3, 6));
                return l;
            }
        });
        if (box.isEditable() && box.getEditor() != null) {
            Component editor = box.getEditor().getEditorComponent();
            editor.setBackground(api.panel());
            editor.setForeground(api.text());
            if (editor instanceof JTextField) ((JTextField) editor).setCaretColor(api.text());
        }
    }

    /** 表头统一配色：Windows LAF 的表头会保留浅色底，必须用显式渲染器覆盖。 */
    private void fixTableHeader(final JTable table) {
        if (table == null || table.getTableHeader() == null) return;
        JTableHeader header = table.getTableHeader();
        header.setOpaque(true);
        header.setBackground(api.alternate());
        header.setForeground(api.text());
        header.setDefaultRenderer(new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object value,
                    boolean selected, boolean focus, int row, int column) {
                JLabel l = (JLabel) super.getTableCellRendererComponent(t, value, selected, focus, row, column);
                l.setOpaque(true);
                l.setBackground(api.alternate());
                l.setForeground(api.text());
                l.setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(0, 0, 1, 0, api.border()),
                        BorderFactory.createEmptyBorder(4, 6, 4, 6)));
                return l;
            }
        });
        header.repaint();
    }

    private static void installMouse(Component c, MouseAdapter adapter) {
        c.addMouseListener(adapter);
        if (c instanceof Container) {
            for (Component child : ((Container) c).getComponents()) installMouse(child, adapter);
        }
    }

    private static void setHandCursor(Component c) {
        c.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        if (c instanceof Container) {
            for (Component child : ((Container) c).getComponents()) setHandCursor(child);
        }
    }

    private static Font font(int size, int style) {
        return DesktopApp.appFont(style, size);
    }

    /** 次要文字：仍按「浅底黑字/深底白字」略作弱化，但不使用中灰导致对比不足。 */
    private Color muted() {
        return mix(api.text(), api.panel(), 0.18);
    }

    /** 混合两色：weight 为 second 的占比。 */
    private static Color mix(Color first, Color second, double weight) {
        double w = Math.max(0d, Math.min(1d, weight));
        double r = first.getRed() * (1 - w) + second.getRed() * w;
        double g = first.getGreen() * (1 - w) + second.getGreen() * w;
        double b = first.getBlue() * (1 - w) + second.getBlue() * w;
        return new Color((int) Math.round(r), (int) Math.round(g), (int) Math.round(b));
    }

    private static double luminance(Color c) {
        return (0.2126 * c.getRed() + 0.7152 * c.getGreen() + 0.0722 * c.getBlue()) / 255d;
    }

    /** 在给定底色上可读的前景色：只从 panel / text 两者中挑选对比度更高的一个。 */
    private Color contrastOn(Color background) {
        Color a = api.panel();
        Color b = api.text();
        double base = luminance(background);
        return Math.abs(luminance(a) - base) >= Math.abs(luminance(b) - base) ? a : b;
    }

    /** 业务类型只使用语义色：主蓝 / 危险红 / 成功绿 / 主蓝淡化，杜绝彩虹配色。 */
    private Color bizBase(String bizName) {
        if ("危险品柜".equals(bizName)) return api.danger();
        if ("国内海运".equals(bizName)) return api.success();
        if ("国外海运".equals(bizName)) return mix(api.primary(), api.text(), 0.30);
        return api.primary();
    }

    /** 标签底色：主色淡染，跟随暗色/浅色主题。 */
    private Color tagBg(Color base) {
        return mix(api.panel(), base, 0.2);
    }

    /** 标签文字色：直接按标签实际底色取黑或白，保证「白底黑字、黑底白字」。 */
    private Color tagFg(Color base) {
        return contrastOn(tagBg(base));
    }

    /** 状态色：待处理=次要文字色、进行中=主色、已完成=成功色、已逾期=危险色。 */
    private Color statusColor(String status) {
        if ("running".equals(status)) return api.primary();
        if ("completed".equals(status)) return api.success();
        if ("overdue".equals(status)) return api.danger();
        return muted();
    }

    /** 紧急度只用两种语义强调色：逾期危险红、其余警告琥珀，避免多色堆叠。 */
    private Color urgencyColor(String code) {
        if ("overdue".equals(code)) return api.danger();
        if ("critical".equals(code) || "today".equals(code) || "upcoming".equals(code)) {
            return api.warning();
        }
        return api.primary();
    }

    private static Color shiftHue(Color base, float delta) {
        float[] hsb = Color.RGBtoHSB(base.getRed(), base.getGreen(), base.getBlue(), null);
        float hue = hsb[0] + delta;
        if (hue > 1f) hue -= 1f;
        if (hue < 0f) hue += 1f;
        return Color.getHSBColor(hue, hsb[1], hsb[2]);
    }

    /* ---------------- 工具 ---------------- */
    private static String str(Object o) { return o == null ? "" : String.valueOf(o); }
    private static int num(Object o) { return o instanceof Number ? ((Number) o).intValue() : 0; }
    private static String fmt(Object o) { return o == null ? "—" : String.valueOf(o); }
    private static String blank(String s, String fallback) {
        return s == null || s.trim().isEmpty() ? fallback : s;
    }

    /** 任务状态归一：draft / running / completed / overdue。 */
    private static String statusKey(String s) {
        if ("completed".equals(s) || "done".equals(s) || "DONE".equals(s)) return "completed";
        if ("overdue".equals(s) || "OVERDUE".equals(s)) return "overdue";
        if ("running".equals(s) || "RUNNING".equals(s)) return "running";
        return "draft";
    }

    private static int statusIndex(String key) {
        for (int i = 0; i < STATUS.length; i++) if (STATUS[i].equals(key)) return i;
        return -1;
    }

    private static String cnStatus(String s) {
        if ("draft".equals(s) || "PENDING".equals(s)) return "待处理";
        if ("running".equals(s) || "RUNNING".equals(s)) return "进行中";
        if ("completed".equals(s) || "DONE".equals(s)) return "已完成";
        if ("overdue".equals(s) || "OVERDUE".equals(s)) return "已逾期";
        return s == null ? "" : s;
    }

    private void error(Exception e) {
        JOptionPane.showMessageDialog(null, "操作失败：" + e.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
    }
}
