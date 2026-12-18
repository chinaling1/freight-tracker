package ft.service.core;

import ft.store.flow.FlowNodeStore;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import ft.db.Db;
import ft.util.Codec;

/**
 * PRD 模块四：提醒通知引擎。
 *
 * 职责：
 *   1. scan(companyId)      扫描未完成节点，按"截止前 24h 预警 / 4h 紧急 / 逾期每 2h 重复"
 *                           生成 log.notification_logs，用 sha1(ruleId|nodeId|bucket) 幂等去重；
 *   2. snooze(...)          稍后提醒（最多 3 次，由 reminder_rules.max_snooze_count 决定）；
 *   3. markRead(...)        标记通知已读。
 *
 * 数据库约束适配（已核对 sys.check_constraints / INFORMATION_SCHEMA，避免 CHECK 返工）：
 *   - notification_logs.urgency      ∈ critical/overdue/today/upcoming/info（不是 PRD 的中文文案）
 *   - notification_logs.trigger_type ∈ before_due/after_due/on_due/on_enter/on_status/on_complete
 *   - notification_logs.channel      ∈ system/sms/wechat/email
 *   - notification_logs.status       ∈ sent/pending/failed/skipped
 *   - notification_logs.bucket_kind  ∈ node_seq/time_bucket/calendar_day（或 NULL）
 *   - notification_logs.idempotency_key 为 char(64) NOT NULL 且唯一，故 SHA-1 后补 0 到 64 位
 *   - reminder_rules 的 offset_minutes 符号必须与 trigger_type 匹配：
 *       before_due → 负数；after_due → 正数；其它 → 0
 *   - instance_nodes.status ∈ pending/waiting/running/done/skipped/overdue/terminated
 *   - instance_nodes.snooze_count >= 0
 */
public final class ReminderEngine {

    /** 内置规则编码（core.reminder_rules 的 UX_rr_code = company_id + code）。 */
    private static final String CODE_W24 = "SYS-BEFORE-24H";
    private static final String CODE_U4H = "SYS-BEFORE-4H";
    private static final String CODE_OD  = "SYS-AFTER-2H";

    /** 默认静默时段：22:00 - 次日 08:00；静默期生成的通知落 catch_up=1/pending，出静默期补发。 */
    private static final String QUIET_HOURS = "{\"start\":\"22:00\",\"end\":\"08:00\"}";

    private static final Pattern QUIET_PATTERN = Pattern.compile(
            "\"start\"\\s*:\\s*\"(\\d{1,2}):(\\d{2})\".*?\"end\"\\s*:\\s*\"(\\d{1,2}):(\\d{2})\"");

    private ReminderEngine() {}

    /** 规则描述：code/名称/触发类型/紧急度/偏移分钟/重复间隔分钟。 */
    private static final class RuleInfo {
        final String code, name, trigger, urgency;
        final int offsetMinutes, repeatMinutes;
        RuleInfo(String code, String name, String trigger, String urgency, int offsetMinutes, int repeatMinutes) {
            this.code = code; this.name = name; this.trigger = trigger; this.urgency = urgency;
            this.offsetMinutes = offsetMinutes; this.repeatMinutes = repeatMinutes;
        }
    }

    private static final RuleInfo RULE_W24 =
            new RuleInfo(CODE_W24, "截止前24小时预警", "before_due", "today", -1440, 0);
    private static final RuleInfo RULE_U4H =
            new RuleInfo(CODE_U4H, "截止前4小时紧急提醒", "before_due", "critical", -240, 0);
    private static final RuleInfo RULE_OD =
            new RuleInfo(CODE_OD, "逾期每2小时重复提醒", "after_due", "overdue", 1, 120);

    /**
     * 内置规则主键：char(26) 且全局唯一。用公司 ID 的 hash 参与，避免多公司规则主键冲突。
     * 三个 code 的原始串均不超过 26 位，右侧补 0 即可。
     */
    private static String ruleId(String companyId, String code) {
        String raw = "R-" + code + "-" + Integer.toHexString(companyId.hashCode());
        StringBuilder sb = new StringBuilder(raw);
        while (sb.length() < 26) sb.append('0');
        return sb.substring(0, 26);
    }

    /** 团队预置规则编码（迁移脚本已插入，优先复用，避免重复规则）。 */
    private static final String[] DEFAULT_CODES = {
            "DEFAULT_WARN_24H", "DEFAULT_URGENT_4H", "DEFAULT_OVERDUE"
    };

    /** 确保三套内置提醒规则存在（已存在则不覆盖管理员自定义）。 */
    private static Map<String, String> ensureRules(Connection c, String companyId) throws Exception {
        Map<String, String> ids = new LinkedHashMap<String, String>();
        RuleInfo[] rules = { RULE_W24, RULE_U4H, RULE_OD };
        for (int i = 0; i < rules.length; i++) {
            RuleInfo r = rules[i];
            String id = "";
            // 优先使用迁移脚本预置的三条默认规则（rule_id 有外键，必须是库中真实记录）
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT TOP 1 id FROM core.reminder_rules WHERE company_id=? AND code=? "
                  + "AND status='enabled' AND deleted_at IS NULL")) {
                ps.setString(1, companyId); ps.setString(2, DEFAULT_CODES[i]);
                try (ResultSet rs = ps.executeQuery()) { if (rs.next()) id = rs.getString(1); }
            }
            if (!id.isEmpty()) {
                ids.put(r.code, id);
                continue;
            }
            id = ruleId(companyId, r.code);
            int n = 0;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT COUNT(*) FROM core.reminder_rules WHERE id=? AND company_id=?")) {
                ps.setString(1, id); ps.setString(2, companyId);
                try (ResultSet rs = ps.executeQuery()) { if (rs.next()) n = rs.getInt(1); }
            }
            if (n == 0) {
                // 非空列：id/company_id/code/name/trigger_type 显式赋值，其余走默认值；
                // max_snooze_count=3、snooze_minutes=30 满足 CK_rr_snooze。
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO core.reminder_rules(id,company_id,code,name,target_type,trigger_type,"
                      + "offset_minutes,repeat_interval_minutes,channels_json,recipients_json,"
                      + "title_template,content_template,quiet_hours_json,max_snooze_count,snooze_minutes,"
                      + "status,created_by) "
                      + "VALUES(?,?,?,?,'node',?,?,?,?,?,?,?,?,3,30,'enabled','system')")) {
                    ps.setString(1, id);
                    ps.setString(2, companyId);
                    ps.setString(3, r.code);
                    ps.setString(4, r.name);
                    ps.setString(5, r.trigger);      // before_due 负偏移 / after_due 正偏移，符合 CK_rr_offset_sign
                    ps.setInt(6, r.offsetMinutes);
                    ps.setInt(7, r.repeatMinutes);   // >= 0，符合 CK_rr_repeat
                    ps.setString(8, "[\"system\"]");
                    ps.setString(9, "[\"assignee\"]");
                    ps.setString(10, "{node} 截止提醒");
                    ps.setString(11, "客户 {customer} · 柜号 {instance_no} · 节点 {node} · 计划时间 {planned_at}");
                    ps.setString(12, QUIET_HOURS);
                    ps.executeUpdate();
                }
            }
            ids.put(r.code, id);
        }
        return ids;
    }

    /**
     * 扫描该公司所有未完成节点并生成通知，返回本次新增条数。
     * 幂等：INSERT ... WHERE NOT EXISTS(idempotency_key)，重复扫描不会产生重复通知。
     */
    public static int scan(String companyId) throws Exception {  // 增：提醒扫描入口（幂等，返回新增条数）
        if (companyId == null || companyId.trim().isEmpty()) return 0;
        int added = 0;
        Date now = new Date();
        try (Connection c = Db.get()) {
            Map<String, String> ruleIds = ensureRules(c, companyId);

            // 静默时段结束后，把之前 catch_up 的待发通知补发
            if (!inQuietHours(QUIET_HOURS, now)) {
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE log.notification_logs SET status='sent', sent_at=SYSUTCDATETIME() "  // 改：静默时段结束补发 catch_up 通知
                      + "WHERE company_id=? AND catch_up=1 AND status='pending' AND read_at IS NULL")) {
                    ps.setString(1, companyId);
                    ps.executeUpdate();
                }
            }

            String sql = "SELECT n.id AS node_id, n.name AS node_name, n.instance_id, "
                       + "n.snooze_until, n.assignee_user_id, "
                       + "i.instance_no, i.customer_name, i.biz_type, "
                       + "COALESCE(n.planned_start_at, i.si_cutoff) AS due_at "
                       + "FROM core.instance_nodes n JOIN core.process_instances i ON i.id=n.instance_id "
                       + "WHERE n.company_id=? AND n.deleted_at IS NULL AND i.deleted_at IS NULL "
                       + "AND n.reminder_enabled=1 AND n.status NOT IN ('done','skipped','terminated') "
                       + "AND COALESCE(n.planned_start_at, i.si_cutoff) IS NOT NULL";

            List<Object[]> rows = new ArrayList<Object[]>();
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setString(1, companyId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        rows.add(new Object[]{
                                rs.getString("node_id"), rs.getString("node_name"), rs.getString("instance_id"),
                                rs.getTimestamp("snooze_until"), rs.getString("assignee_user_id"),
                                rs.getString("instance_no"), rs.getString("customer_name"),
                                rs.getString("biz_type"), rs.getTimestamp("due_at")
                        });
                    }
                }
            }

            boolean quiet = inQuietHours(QUIET_HOURS, now);
            SimpleDateFormat day = new SimpleDateFormat("yyyyMMdd");
            Calendar cal = Calendar.getInstance();
            cal.setTime(now);
            String dayNow = day.format(now);
            String bucketSuffix = "-" + dayNow + "-" + (cal.get(Calendar.HOUR_OF_DAY) / 2); // 逾期每 2h 一个桶

            // 列顺序与下方 setString/setTimestamp 一一对应；retry_count/read_at/error_message 走默认值。
            String insertSql =
                    "INSERT INTO log.notification_logs(id,company_id,rule_id,instance_id,instance_node_id,"  // 增：幂等 INSERT 通知（NOT EXISTS 幂等键）
                  + "idempotency_key,trigger_type,urgency,channel,status,recipient_ids_json,title,message,"
                  + "instance_no,node_name,customer_name,biz_type,planned_at,sent_at,catch_up,bucket,bucket_kind,created_at) "
                  + "SELECT ?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,SYSUTCDATETIME() "
                  + "WHERE NOT EXISTS (SELECT 1 FROM log.notification_logs WHERE idempotency_key=?)";

            try (PreparedStatement ps = c.prepareStatement(insertSql)) {
                for (Object[] row : rows) {
                    String nodeId = s(row[0]);
                    String nodeName = s(row[1]);
                    Timestamp snoozeUntil = (Timestamp) row[3];
                    Timestamp due = (Timestamp) row[8];

                    // 稍后提醒生效期间，以 snooze_until 作为"生效截止时间"计算窗口
                    long effective = (snoozeUntil != null && snoozeUntil.after(now))
                            ? snoozeUntil.getTime() : due.getTime();
                    long diffMin = (effective - now.getTime()) / 60000L;

                    RuleInfo rule;
                    String bucket;
                    if (diffMin <= 0) {
                        rule = RULE_OD;
                        bucket = "OD" + bucketSuffix;                 // 每 2 小时新桶 → 每 2h 重复一次
                    } else if (diffMin <= 240) {
                        rule = RULE_U4H;
                        bucket = "U4-" + day.format(due);             // 每个截止日只紧急提醒一次
                    } else if (diffMin <= 1440) {
                        rule = RULE_W24;
                        bucket = "W24-" + day.format(due);            // 每个截止日只预警一次
                    } else {
                        continue;                                     // 24h 以外暂不生成通知
                    }

                    String key = sha1Key(ruleIds.get(rule.code) + "|" + nodeId + "|" + bucket);
                    String label = "overdue".equals(rule.urgency) ? "已逾期"
                            : "critical".equals(rule.urgency) ? "4小时内截止" : "今日/明日截止";
                    String title = cut("[" + label + "] " + nodeName, 300);
                    String msg = cut("客户：" + s(row[6]) + "；柜号：" + s(row[5])
                            + "；节点：" + nodeName + "；计划时间：" + fmt(due)
                            + (snoozeUntil != null && snoozeUntil.after(now)
                               ? "；稍后提醒至 " + fmt(snoozeUntil) : ""), 2000);
                    String assignee = s(row[4]);
                    String recipients = assignee.isEmpty() ? "[\"assignee\"]" : "[\"" + assignee + "\"]";

                    int k = 1;
                    ps.setString(k++, Codec.ulid());                       // id char(26)
                    ps.setString(k++, companyId);
                    ps.setString(k++, ruleIds.get(rule.code));             // rule_id 有 FK，必须是真实规则
                    ps.setString(k++, s(row[2]));                          // instance_id NOT NULL + FK
                    ps.setString(k++, nodeId);                             // instance_node_id NOT NULL + FK
                    ps.setString(k++, key);                                // idempotency_key char(64) 唯一
                    ps.setString(k++, rule.trigger);                       // CK_nl_trigger
                    ps.setString(k++, rule.urgency);                       // CK_nl_urgency
                    ps.setString(k++, "system");                           // CK_nl_channel
                    ps.setString(k++, quiet ? "pending" : "sent");         // CK_nl_status
                    ps.setString(k++, recipients);
                    ps.setString(k++, title);                              // title NOT NULL
                    ps.setString(k++, msg);                                // message NOT NULL
                    ps.setString(k++, s(row[5]));                          // instance_no
                    ps.setString(k++, nodeName);                           // node_name
                    ps.setString(k++, s(row[6]));                          // customer_name
                    ps.setString(k++, cut(s(row[7]), 30));                 // biz_type varchar(30)
                    ps.setTimestamp(k++, due);                             // planned_at
                    ps.setTimestamp(k++, quiet ? null : new Timestamp(now.getTime())); // sent_at
                    ps.setInt(k++, quiet ? 1 : 0);                         // catch_up
                    ps.setString(k++, cut(bucket, 32));                    // bucket varchar(32)
                    ps.setString(k++, "time_bucket");                      // CK_nl_bkind
                    ps.setString(k, key);                                  // WHERE NOT EXISTS 参数
                    added += ps.executeUpdate();  // 执行 INSERT：幂等键已存在则 0 行
                }
            }
        }
        return added;
    }

    /** 稍后提醒：委托 FlowNodeStore 更新 snooze_until / snooze_count（上限由规则决定，默认 3 次）。 */
    public static void snooze(String companyId, String nodeId, int minutes) throws Exception {
        FlowNodeStore.snoozeNode(companyId, nodeId, minutes);
    }

    /** 标记通知已读。 */
    public static void markRead(String companyId, String notificationId) throws Exception {  // 改：通知已读入口
        if (companyId == null || notificationId == null || notificationId.trim().isEmpty()) return;
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(
                "UPDATE log.notification_logs SET read_at=SYSUTCDATETIME() "  // 改：只写 read_at（已读时间）
              + "WHERE id=? AND company_id=? AND read_at IS NULL")) {
            ps.setString(1, notificationId);
            ps.setString(2, companyId);
            ps.executeUpdate();  // 执行已读 UPDATE
        }
    }

    /** sha1(ruleId|nodeId|bucket)，补 0 到 char(64)。 */
    private static String sha1Key(String raw) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(raw.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(Codec.hex(digest));
            while (sb.length() < 64) sb.append('0');
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("生成通知幂等键失败", e);
        }
    }

    /** 解析 quiet_hours_json（支持跨午夜），判断当前时刻是否处于静默时段。 */
    private static boolean inQuietHours(String json, Date at) {
        if (json == null || json.isEmpty()) return false;
        Matcher m = QUIET_PATTERN.matcher(json);
        if (!m.find()) return false;
        int start = Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2));
        int end = Integer.parseInt(m.group(3)) * 60 + Integer.parseInt(m.group(4));
        Calendar cal = Calendar.getInstance();
        cal.setTime(at);
        int cur = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        return start <= end ? (cur >= start && cur < end) : (cur >= start || cur < end);
    }

    private static String s(Object o) { return o == null ? "" : String.valueOf(o); }
    private static String fmt(Object o) { return o == null ? "—" : String.valueOf(o); }
    private static String cut(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
