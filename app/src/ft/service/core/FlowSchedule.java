package ft.service.core;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 流程节点排期（纯函数，无数据库/界面依赖）。
 *
 * <p>时间语义（2026-12 修正）：offsetFromStartHours 表示<strong>距任务启动时刻的小时数</strong>，
 * 是相对 start_at 的正向绝对偏移，不是「距截关时间提前多少小时」。
 * 第一个节点通常填 0（任务启动即进入）；第二个节点填 12 表示启动 12 小时后到达。
 * plannedEndAt = plannedStartAt + durationMinutes。</p>
 *
 * <p>本类只做时间运算：不读模板、不写库、不修改入参。节点顺序由调用方保证
 * （FlowTaskStore 按 sort_no 排序后传入），computePlan 按该顺序逐个产出计划区间。</p>
 */
public final class FlowSchedule {

    private FlowSchedule() {}

    /** 节点定义：名称 + 距启动小时数 + 预计耗时分钟 + 是否提醒。 */
    public static final class NodeDef {
        public final String name;
        public final double offsetFromStartHours;
        public final int durationMinutes;
        public final boolean reminderEnabled;

        public NodeDef(String name, double offsetFromStartHours, int durationMinutes, boolean reminderEnabled) {
            this.name = name;
            this.offsetFromStartHours = offsetFromStartHours;
            this.durationMinutes = durationMinutes < 0 ? 0 : durationMinutes;
            this.reminderEnabled = reminderEnabled;
        }

        /** int 重载：模板 / 模式表里的 offset 都是整数小时。 */
        public NodeDef(String name, int offsetFromStartHours, int durationMinutes, boolean reminderEnabled) {
            this(name, (double) offsetFromStartHours, durationMinutes, reminderEnabled);
        }

        public String getName() { return name; }
        public double getOffsetFromStartHours() { return offsetFromStartHours; }
        public int getDurationMinutes() { return durationMinutes; }
        public boolean isReminderEnabled() { return reminderEnabled; }
    }

    /** 单个节点的计划结果：按 sortNo 顺序与入参一一对应。 */
    public static final class PlannedNode {
        public final NodeDef def;
        public final int sortNo;                 // 从 1 开始，与 instance_nodes.sort_no 对齐
        public final Date plannedStartAt;        // startAt + offsetFromStartHours
        public final Date plannedEndAt;          // plannedStartAt + durationMinutes

        PlannedNode(NodeDef def, int sortNo, Date plannedStartAt, Date plannedEndAt) {
            this.def = def;
            this.sortNo = sortNo;
            this.plannedStartAt = plannedStartAt;
            this.plannedEndAt = plannedEndAt;
        }

        public NodeDef getDef() { return def; }
        public int getSortNo() { return sortNo; }
        public Date getPlannedStartAt() { return plannedStartAt; }
        public Date getPlannedEndAt() { return plannedEndAt; }
    }

    /**
     * 从 start_at 正向推算全部节点计划时间。
     *
     * @param startAt 任务启动时刻；null 时返回各节点时间均为 null 的占位结果
     * @param nodes   按流程顺序排列的节点定义；null 时返回空列表
     * @return 与 nodes 等长、顺序一致的计划结果；不修改入参
     */
    public static List<PlannedNode> computePlan(Date startAt, List<NodeDef> nodes) {
        List<PlannedNode> out = new ArrayList<PlannedNode>();
        if (nodes == null || nodes.isEmpty()) return out;
        long base = startAt == null ? 0L : startAt.getTime();
        for (int i = 0; i < nodes.size(); i++) {
            NodeDef def = nodes.get(i);
            if (def == null) continue;
            if (startAt == null) {
                out.add(new PlannedNode(def, i + 1, null, null));
                continue;
            }
            // 偏移是「距启动」绝对值：第 N 个节点 = start_at + offset_N，
            // 不能用前一个节点的时间再加一次 offset（那会把 12h 误算成累计值）。
            long offsetMs = Math.round(def.offsetFromStartHours * 60L * 60L * 1000L);
            long startMs = base + offsetMs;
            long endMs = startMs + def.durationMinutes * 60L * 1000L;
            out.add(new PlannedNode(def, i + 1, new Date(startMs), new Date(endMs)));
        }
        return out;
    }

    /** 节点耗时缺省值：模板/模式未配置 duration_minutes 时按 30 分钟计，保证 planned_end_at 非空。 */
    public static int defaultDurationMinutes(Integer configured) {
        return configured == null || configured < 0 ? 30 : configured.intValue();
    }
}
