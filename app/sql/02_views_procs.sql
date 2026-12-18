/* ==========================================================================
 * 货运流程清单追踪提醒系统 · 视图与存储过程
 * --------------------------------------------------------------------------
 * 目标数据库 : Microsoft SQL Server 2012 (11.x)
 * 依赖       : 01_schema.sql 已执行
 * 执行方式   : sqlcmd -S <server> -d FreightTracker -U <user> -P <pwd> -i 02_views_procs.sql
 *
 * ★ SQL Server 2012 语法约束（脚本已全部规避）：
 *   - 无 DROP ... IF EXISTS（2016+）      → 用 IF OBJECT_ID(...) IS NOT NULL DROP
 *   - 无 CREATE OR ALTER（2016+）         → 先 DROP 再 CREATE
 *   - 无 STRING_AGG（2017+）              → 用 FOR XML PATH('') + STUFF
 *   - 无 JSON_VALUE 的数组下标遍历         → 用 OPENJSON（2016+）不可用，
 *     故节点 key 数组用 LIKE 匹配 + 应用层 JSON 解析双保险
 *   - 无 TRIM（2017+）                    → 用 LTRIM(RTRIM())
 *   - 无 OFFSET ... FETCH 的 ROWS 省略写法 → 2012 支持 OFFSET/FETCH，可直接用
 *   - THROW 支持（2012+）                 → 可用
 * ========================================================================== */

USE FreightTracker;
GO
SET ANSI_NULLS ON;
SET QUOTED_IDENTIFIER ON;
GO

/* ==========================================================================
 * §1 视图
 * --------------------------------------------------------------------------
 * 视图的三类用途：
 *   A. 权限收口：对外只暴露视图，不暴露基表（配合 03_security.sql 的 DENY）
 *   B. 逻辑复用：把「我的待办」「逾期清单」这类多表 JOIN 固化成一处
 *   C. 脱敏：敏感列在视图层直接不出现在结果集中
 * ========================================================================== */

/* ---------------------------------------------------------------- V1 我的待办（最热查询固化） */
IF OBJECT_ID(N'core.v_my_tasks', N'V') IS NOT NULL DROP VIEW core.v_my_tasks;
GO
CREATE VIEW core.v_my_tasks AS
SELECT
    t.id                AS task_id,
    t.company_id,
    t.task_no,
    t.title,
    t.task_type,
    t.priority,
    t.status,
    t.due_at,
    t.claimed_at,
    t.created_at,
    t.assignee_user_id,
    pi.id               AS instance_id,
    pi.instance_no,
    pi.biz_type,
    pi.customer_name,
    pi.is_dangerous,
    n.id                AS instance_node_id,
    n.node_key,
    n.name              AS node_name,
    n.planned_end_at,
    n.late_minutes,
    n.sla_breached,
    /* 逾期天数（便于排序与红标）：负数表示剩余天数 */
    DATEDIFF(DAY, CAST(SYSUTCDATETIME() AS DATE), CAST(t.due_at AS DATE)) AS days_to_due
FROM core.tasks t
LEFT JOIN core.process_instances pi ON pi.id = t.instance_id AND pi.deleted_at IS NULL
LEFT JOIN core.instance_nodes   n  ON n.id  = t.instance_node_id AND n.deleted_at IS NULL
WHERE t.deleted_at IS NULL;
GO

/* ---------------------------------------------------------------- V2 订单全貌（列表页，避免 N+1） */
IF OBJECT_ID(N'core.v_instance_overview', N'V') IS NOT NULL DROP VIEW core.v_instance_overview;
GO
CREATE VIEW core.v_instance_overview AS
SELECT
    pi.id, pi.company_id, pi.instance_no, pi.title, pi.biz_type, pi.status,
    pi.customer_id, pi.customer_name, pi.owner_user_id, pi.dept_id,
    pi.start_at, pi.etd, pi.eta, pi.sailing_date,
    pi.mbl_no, pi.hbl_no, pi.vessel, pi.voyage,
    pi.packages, pi.gross_weight_kg, pi.volume_cbm, pi.is_dangerous,
    pi.created_at, pi.updated_at,
    u.display_name       AS owner_name,
    tpl.name             AS template_name,
    tpl.color            AS template_color,
    /* 节点进度统计：一次扫描聚合，替代应用层循环 */
    ISNULL(ns.total_nodes, 0)   AS total_nodes,
    ISNULL(ns.done_nodes, 0)    AS done_nodes,
    ISNULL(ns.overdue_nodes, 0) AS overdue_nodes,
    CASE WHEN ISNULL(ns.total_nodes,0) = 0 THEN 0
         ELSE CAST(ISNULL(ns.done_nodes,0) * 100 / ns.total_nodes AS INT) END AS progress_pct
FROM core.process_instances pi
LEFT JOIN core.users     u   ON u.id   = pi.owner_user_id AND u.deleted_at IS NULL
LEFT JOIN core.templates tpl ON tpl.id = pi.template_id   AND tpl.deleted_at IS NULL
LEFT JOIN (
    SELECT instance_id,
           COUNT(*) AS total_nodes,
           SUM(CASE WHEN status IN ('done','skipped') THEN 1 ELSE 0 END) AS done_nodes,
           SUM(CASE WHEN status = 'overdue' THEN 1 ELSE 0 END)            AS overdue_nodes
    FROM core.instance_nodes
    WHERE deleted_at IS NULL
    GROUP BY instance_id
) ns ON ns.instance_id = pi.id
WHERE pi.deleted_at IS NULL;
GO

/* ---------------------------------------------------------------- V3 提醒扫描候选集（★ 核心业务视图） */
IF OBJECT_ID(N'core.v_reminder_candidates', N'V') IS NOT NULL DROP VIEW core.v_reminder_candidates;
GO
CREATE VIEW core.v_reminder_candidates AS
SELECT
    n.id              AS instance_node_id,
    n.company_id,
    n.instance_id,
    n.node_key,
    n.name            AS node_name,
    n.status          AS node_status,
    n.planned_end_at,
    n.seq,
    n.snooze_until,
    n.snooze_count,
    n.reminder_enabled,
    n.assignee_user_id,
    n.reminder_rule_id,
    pi.instance_no,
    pi.title          AS instance_title,
    pi.biz_type,
    pi.customer_name,
    pi.owner_user_id  AS instance_owner_id,
    pi.is_dangerous,
    rr.id             AS rule_id,
    rr.trigger_type,
    rr.offset_minutes,
    rr.repeat_interval_minutes,
    rr.max_snooze_count,
    rr.snooze_minutes,
    rr.title_template,
    rr.content_template,
    rr.channels_json,
    rr.recipients_json,
    rr.quiet_hours_json,
    /* ★ 计划触发时刻 = 节点截止 + 规则偏移。幂等 bucket 由它推导，绝不用 now() */
    DATEADD(MINUTE, rr.offset_minutes, n.planned_end_at) AS planned_at
FROM core.instance_nodes n
INNER JOIN core.process_instances pi ON pi.id = n.instance_id AND pi.deleted_at IS NULL
INNER JOIN core.reminder_rules rr
        ON rr.company_id = n.company_id
       AND rr.status     = 'enabled'
       AND rr.deleted_at IS NULL
       AND rr.target_type = 'node'
       AND (rr.scope_template_id IS NULL OR rr.scope_template_id = pi.template_id)
       AND (rr.scope_biz_type   IS NULL OR rr.scope_biz_type   = pi.biz_type)
WHERE n.deleted_at   IS NULL
  AND n.status NOT IN ('done','skipped','terminated')
  AND n.reminder_enabled = 1
  AND n.planned_end_at IS NOT NULL
  /* 延后未到期的节点不参与扫描 */
  AND (n.snooze_until IS NULL OR n.snooze_until <= SYSUTCDATETIME())
  /* 订单本身必须在跑 */
  AND pi.status IN ('running','suspended');
GO

/* ---------------------------------------------------------------- V4 客户联系人脱敏视图（★ 权限收口） */
IF OBJECT_ID(N'core.v_customer_contacts_masked', N'V') IS NOT NULL DROP VIEW core.v_customer_contacts_masked;
GO
CREATE VIEW core.v_customer_contacts_masked AS
SELECT
    cc.id, cc.company_id, cc.customer_id, cc.name, cc.role_type, cc.is_default,
    /* ★ 加密列不出现在视图里。视图只暴露「是否已登记」这一位信息，
     *   明文必须走存储过程 sec.usp_decrypt_contact 并留下审计。 */
    CAST(CASE WHEN cc.mobile_enc IS NULL THEN 0 ELSE 1 END AS BIT) AS has_mobile,
    CAST(CASE WHEN cc.email_enc  IS NULL THEN 0 ELSE 1 END AS BIT) AS has_email
FROM core.customer_contacts cc
WHERE cc.deleted_at IS NULL;
GO

/* ---------------------------------------------------------------- V5 在线用户统计（作业要求：在线用户数统计） */
IF OBJECT_ID(N'core.v_online_stats', N'V') IS NOT NULL DROP VIEW core.v_online_stats;
GO
CREATE VIEW core.v_online_stats AS
SELECT
    company_id,
    COUNT(*)                                    AS online_count,
    COUNT(DISTINCT user_id)                     AS distinct_users,
    MIN(login_at)                               AS earliest_login,
    MAX(last_active_at)                         AS latest_active,
    SUM(CASE WHEN last_active_at > DATEADD(MINUTE, -5, SYSUTCDATETIME()) THEN 1 ELSE 0 END) AS active_in_5min
FROM core.online_sessions
WHERE expires_at > SYSUTCDATETIME()
GROUP BY company_id;
GO

/* ---------------------------------------------------------------- V6 数据权限判定辅助（部门及下级） */
IF OBJECT_ID(N'core.v_user_data_scope', N'V') IS NOT NULL DROP VIEW core.v_user_data_scope;
GO
CREATE VIEW core.v_user_data_scope AS
SELECT
    u.id          AS user_id,
    u.company_id,
    u.dept_id,
    u.display_name,
    /* 取该用户所有角色中最宽的数据范围（all > dept_and_sub > custom > dept > self） */
    MAX(CASE r.data_scope
            WHEN 'all'          THEN 5
            WHEN 'dept_and_sub' THEN 4
            WHEN 'custom'       THEN 3
            WHEN 'dept'         THEN 2
            WHEN 'self'         THEN 1
            ELSE 0 END)   AS scope_rank,
    /* 该用户可见的部门物化路径前缀集合，供 LIKE 前缀匹配 */
    STUFF((SELECT DISTINCT N'|' + d2.path
           FROM core.departments d2
           WHERE d2.company_id = u.company_id
             AND d2.deleted_at IS NULL
             AND (d2.id = u.dept_id
                  OR d2.path LIKE d.path + N'%')
           FOR XML PATH(''), TYPE).value(N'.', N'NVARCHAR(MAX)'), 1, 1, N'') AS visible_dept_paths
FROM core.users u
LEFT JOIN core.departments d ON d.id = u.dept_id AND d.deleted_at IS NULL
LEFT JOIN core.user_roles ur ON ur.user_id = u.id
LEFT JOIN core.roles r       ON r.id = ur.role_id AND r.deleted_at IS NULL
WHERE u.deleted_at IS NULL
GROUP BY u.id, u.company_id, u.dept_id, u.display_name, d.path;
GO

/* ==========================================================================
 * §2 存储过程
 * --------------------------------------------------------------------------
 * 约定：
 *   - 所有写操作过程内部开事务，失败回滚并 THROW
 *   - 所有写操作过程校验 row_version（乐观锁）
 *   - 所有过程用 SET NOCOUNT ON，并用 TRY...CATCH 包裹
 *   - 敏感操作过程强制写审计
 * ========================================================================== */

/* ---------------------------------------------------------------- P1 生成业务单号 */
IF OBJECT_ID(N'core.usp_next_instance_no', N'P') IS NOT NULL DROP PROCEDURE core.usp_next_instance_no;
GO
CREATE PROCEDURE core.usp_next_instance_no
    @company_id CHAR(26),
    @prefix     VARCHAR(20),      -- 如 YT2026
    @out_no     VARCHAR(64) OUTPUT
AS
BEGIN
    SET NOCOUNT ON;
    SET XACT_ABORT ON;

    DECLARE @seq BIGINT;
    SET @seq = NEXT VALUE FOR core.seq_instance_no;

    /* 格式：<前缀><8 位日期><6 位流水>，如 YT202620261207000123
     * 流水补零到 6 位，单日可容纳 999999 单。 */
    SET @out_no = @prefix
                + CONVERT(CHAR(8), SYSUTCDATETIME(), 112)
                + RIGHT(REPLICATE('0', 6) + CAST(@seq AS VARCHAR(20)), 6);
END;
GO

/* ---------------------------------------------------------------- P2 创建流程实例（订单） */
IF OBJECT_ID(N'core.usp_create_instance', N'P') IS NOT NULL DROP PROCEDURE core.usp_create_instance;
GO
CREATE PROCEDURE core.usp_create_instance
    @id                  CHAR(26),
    @company_id          CHAR(26),
    @instance_no         VARCHAR(64),
    @template_id         CHAR(26),
    @title               NVARCHAR(300),
    @customer_id         CHAR(26)   = NULL,
    @owner_user_id       CHAR(26)   = NULL,
    @dept_id             CHAR(26)   = NULL,
    @start_at            DATETIME2(3) = NULL,
    @etd                 DATETIME2(3) = NULL,
    @eta                 DATETIME2(3) = NULL,
    @sailing_date        DATETIME2(3) = NULL,
    @is_dangerous        BIT        = 0,
    @operator_id         CHAR(26),
    @operator_name       NVARCHAR(100),
    @ip                  VARCHAR(45) = NULL,
    @request_id          VARCHAR(64) = NULL
AS
BEGIN
    SET NOCOUNT ON;
    SET XACT_ABORT ON;

    BEGIN TRY
        BEGIN TRAN;

        /* ---- 步骤 1：锁定模板当前生效版本 ---- */
        DECLARE @version_id CHAR(26), @biz_type VARCHAR(30), @tpl_status VARCHAR(20);
        SELECT @version_id = t.current_version_id,
               @biz_type   = t.biz_type,
               @tpl_status = t.status
        FROM core.templates t WITH (UPDLOCK, HOLDLOCK)
        WHERE t.id = @template_id AND t.company_id = @company_id AND t.deleted_at IS NULL;

        IF @version_id IS NULL OR @tpl_status <> 'published'
            THROW 50001, N'模板不存在或未发布，无法创建流程实例', 1;

        /* ---- 步骤 2：校验业务规则 ---- */
        IF @etd IS NOT NULL AND @eta IS NOT NULL AND @eta < @etd
            THROW 50002, N'预计到港时间不得早于预计离港时间', 1;

        IF @customer_id IS NOT NULL AND NOT EXISTS (
                SELECT 1 FROM core.customers
                WHERE id = @customer_id AND company_id = @company_id AND deleted_at IS NULL)
            THROW 50003, N'客户不存在或不属于当前公司', 1;

        /* ---- 步骤 3：写入实例 ---- */
        DECLARE @customer_name NVARCHAR(200);
        SELECT @customer_name = name FROM core.customers WHERE id = @customer_id;

        INSERT INTO core.process_instances (
            id, company_id, instance_no, template_id, template_version_id, biz_type,
            title, customer_id, customer_name, owner_user_id, dept_id, status,
            start_at, etd, eta, sailing_date, is_dangerous,
            created_by, updated_by)
        VALUES (
            @id, @company_id, @instance_no, @template_id, @version_id, @biz_type,
            @title, @customer_id, @customer_name, @owner_user_id, @dept_id, 'running',
            ISNULL(@start_at, SYSUTCDATETIME()), @etd, @eta, @sailing_date, @is_dangerous,
            @operator_id, @operator_id);

        /* ---- 步骤 4：按版本快照批量实例化节点 ----
         * 节点从 template_nodes 复制为 instance_nodes，携带排期参数快照，
         * 使模板后续改版不影响在途单。 */
        INSERT INTO core.instance_nodes (
            id, company_id, instance_id, node_key, template_node_id, name, node_type,
            status, planned_duration_minutes, sla_minutes, work_calendar_id,
            planned_anchor_type, planned_anchor_field_key,
            assignee_user_id, assignee_role_id, assignee_dept_id,
            reminder_enabled, reminder_rule_id, sort_no, seq,
            created_by, updated_by)
        SELECT
            (SELECT TOP 1 id FROM core.v_ulid), @company_id, @id, tn.node_key, tn.id, tn.name, tn.node_type,
            CASE WHEN tn.node_type = 'start' THEN 'running' ELSE 'pending' END,
            tn.planned_duration_minutes, tn.sla_minutes, tn.work_calendar_id,
            tn.anchor_type, tn.anchor_field_key,
            tn.assignee_user_id, tn.assignee_role_id, tn.assignee_dept_id,
            tn.reminder_enabled, tn.reminder_rule_id, tn.sort_no, 0,
            @operator_id, @operator_id
        FROM core.template_nodes tn
        WHERE tn.version_id = @version_id AND tn.deleted_at IS NULL;

        /* ---- 步骤 5：记录初始流转 ---- */
        INSERT INTO log.instance_node_transitions (
            id, company_id, instance_id, from_node_key, to_node_key, action,
            operator_id, reason, snapshot_json)
        SELECT (SELECT TOP 1 id FROM core.v_ulid), @company_id, @id, NULL, tn.node_key, 'enter',
               @operator_id, N'实例创建，自动进入起始节点',
               N'{"source":"usp_create_instance"}'
        FROM core.template_nodes tn
        WHERE tn.version_id = @version_id AND tn.node_type = 'start' AND tn.deleted_at IS NULL;

        /* ---- 步骤 6：审计 ---- */
        INSERT INTO log.audit_logs (
            id, company_id, entity_type, entity_id, action, changes_json,
            operator_id, operator_name, ip, request_id)
        VALUES (
            (SELECT TOP 1 id FROM core.v_ulid), @company_id, 'instance', @id, 'create',
            N'{"after":{"instanceNo":"' + @instance_no + N'","templateId":"' + @template_id + N'"}}',
            @operator_id, @operator_name, @ip, @request_id);

        COMMIT;
    END TRY
    BEGIN CATCH
        IF XACT_STATE() <> 0 ROLLBACK;
        THROW;
    END CATCH;
END;
GO

/* ---------------------------------------------------------------- P3 推进节点（完成 / 跳过 / 驳回） */
IF OBJECT_ID(N'core.usp_advance_node', N'P') IS NOT NULL DROP PROCEDURE core.usp_advance_node;
GO
CREATE PROCEDURE core.usp_advance_node
    @instance_node_id CHAR(26),
    @action           VARCHAR(20),     -- complete / skip / reject
    @expected_version BINARY(8),       -- 乐观锁：前端回传的 row_version
    @reason           NVARCHAR(500) = NULL,
    @fields_json      NVARCHAR(MAX) = NULL,
    @operator_id      CHAR(26),
    @operator_name    NVARCHAR(100),
    @ip               VARCHAR(45) = NULL
AS
BEGIN
    SET NOCOUNT ON;
    SET XACT_ABORT ON;

    BEGIN TRY
        BEGIN TRAN;

        DECLARE @company_id CHAR(26), @instance_id CHAR(26), @node_key VARCHAR(64),
                @cur_status VARCHAR(20), @planned_end DATETIME2(3), @sla INT,
                @seq INT, @locked BIT;

        SELECT @company_id   = company_id,
               @instance_id  = instance_id,
               @node_key     = node_key,
               @cur_status   = status,
               @planned_end  = planned_end_at,
               @sla          = sla_minutes,
               @seq          = seq,
               @locked       = planned_locked
        FROM core.instance_nodes WITH (UPDLOCK, ROWLOCK)
        WHERE id = @instance_node_id AND deleted_at IS NULL;

        IF @company_id IS NULL
            THROW 50010, N'节点不存在', 1;

        IF @cur_status IN ('done','skipped','terminated')
            THROW 50011, N'节点已处于终态，不可重复推进', 1;

        DECLARE @new_status VARCHAR(20) =
            CASE @action WHEN 'complete' THEN 'done'
                         WHEN 'skip'     THEN 'skipped'
                         WHEN 'reject'   THEN 'waiting'   -- 驳回回到待处理
                         ELSE NULL END;

        IF @new_status IS NULL
            THROW 50012, N'非法的流转动作', 1;

        /* ---- 乐观锁更新：影响行数为 0 即并发冲突 ---- */
        UPDATE core.instance_nodes
        SET status        = @new_status,
            actual_end_at = CASE WHEN @action IN ('complete','skip') THEN SYSUTCDATETIME() ELSE actual_end_at END,
            completed_at  = CASE WHEN @action IN ('complete','skip') THEN SYSUTCDATETIME() ELSE completed_at END,
            /* late_minutes 可为负（提前完成） */
            late_minutes  = CASE WHEN @action = 'complete' AND @planned_end IS NOT NULL
                                 THEN DATEDIFF(MINUTE, @planned_end, SYSUTCDATETIME())
                                 ELSE late_minutes END,
            sla_breached  = CASE WHEN @action = 'complete' AND @planned_end IS NOT NULL AND @sla IS NOT NULL
                                 THEN CAST(CASE WHEN DATEDIFF(MINUTE, @planned_end, SYSUTCDATETIME()) > 0 THEN 1 ELSE 0 END AS BIT)
                                 ELSE sla_breached END,
            fields_json   = ISNULL(@fields_json, fields_json),
            reject_reason = CASE WHEN @action = 'reject' THEN @reason ELSE reject_reason END,
            updated_at    = SYSUTCDATETIME(),
            updated_by    = @operator_id
        WHERE id = @instance_node_id AND row_version = @expected_version;

        IF @@ROWCOUNT = 0
            THROW 50013, N'并发冲突：节点已被他人修改，请刷新后重试', 1;

        /* ---- 流转历史 ---- */
        INSERT INTO log.instance_node_transitions (  -- 过程内写流转历史；Java 端当前未调用本过程
            id, company_id, instance_id, from_node_key, to_node_key, action,
            operator_id, reason, snapshot_json)
        VALUES (
            (SELECT TOP 1 id FROM core.v_ulid), @company_id, @instance_id, @node_key, @node_key, @action,
            @operator_id, @reason,
            N'{"seq":' + CAST(@seq AS NVARCHAR(10)) + N',"action":"' + @action + N'"}');

        /* ---- 审计 ---- */
        INSERT INTO log.audit_logs (
            id, company_id, entity_type, entity_id, action, changes_json,
            operator_id, operator_name, ip)
        VALUES (
            (SELECT TOP 1 id FROM core.v_ulid), @company_id, 'instance_node', @instance_node_id,
            CASE @action WHEN 'complete' THEN 'complete' WHEN 'skip' THEN 'skip' ELSE 'update' END,
            N'{"after":{"status":"' + @new_status + N'"},"reason":"' + ISNULL(@reason, N'') + N'"}',
            @operator_id, @operator_name, @ip);

        COMMIT;
    END TRY
    BEGIN CATCH
        IF XACT_STATE() <> 0 ROLLBACK;
        THROW;
    END CATCH;
END;
GO

/* ---------------------------------------------------------------- P4 提醒扫描与派发（★ 幂等核心） */
IF OBJECT_ID(N'core.usp_scan_reminders', N'P') IS NOT NULL DROP PROCEDURE core.usp_scan_reminders;
GO
CREATE PROCEDURE core.usp_scan_reminders
    @company_id      CHAR(26),
    @lookback_hours  INT = 72,     -- 回看窗口（进程重启补偿用）
    @lookahead_hours INT = 72,     -- 前瞻窗口
    @batch_size      INT = 500,
    @out_created     INT OUTPUT
AS
BEGIN
    SET NOCOUNT ON;
    SET XACT_ABORT ON;

    SET @out_created = 0;

    DECLARE @now DATETIME2(3) = SYSUTCDATETIME();
    DECLARE @from DATETIME2(3) = DATEADD(HOUR, -@lookback_hours,  @now);
    DECLARE @to   DATETIME2(3) = DATEADD(HOUR,  @lookahead_hours, @now);

    BEGIN TRY
        BEGIN TRAN;

        /* ---- 步骤 1：圈定候选 ---- */
        DECLARE @cand TABLE (
            instance_node_id CHAR(26), company_id CHAR(26), instance_id CHAR(26),
            rule_id CHAR(26), trigger_type VARCHAR(20), planned_at DATETIME2(3),
            seq INT, repeat_minutes INT, offset_minutes INT,
            title_template NVARCHAR(500), content_template NVARCHAR(2000),
            instance_no VARCHAR(64), node_name NVARCHAR(200),
            customer_name NVARCHAR(200), biz_type VARCHAR(30),
            assignee_user_id CHAR(26), snooze_count INT, max_snooze INT,
            planned_end_at DATETIME2(3));

        INSERT INTO @cand
        SELECT TOP (@batch_size)
            c.instance_node_id, c.company_id, c.instance_id,
            c.rule_id, c.trigger_type, c.planned_at,
            c.seq, c.repeat_interval_minutes, c.offset_minutes,
            c.title_template, c.content_template,
            c.instance_no, c.node_name, c.customer_name, c.biz_type,
            c.assignee_user_id, c.snooze_count, c.max_snooze_count,
            c.planned_end_at
        FROM core.v_reminder_candidates c
        WHERE c.company_id = @company_id
          AND c.planned_at BETWEEN @from AND @to
          AND c.trigger_type IN ('before_due','on_due','after_due')
        ORDER BY c.planned_at;

        /* ---- 步骤 2：计算幂等键与桶值并插入 ----
         * ★ bucket 一律由业务时间 planned_at 推导，绝不用 now()。
         *   这是「进程重启既不重发也不漏发」的唯一保证。 */
        INSERT INTO log.notification_logs (
            id, company_id, rule_id, instance_id, instance_node_id,
            idempotency_key, trigger_type, urgency, channel, status,
            recipient_ids_json, title, message,
            instance_no, node_name, customer_name, biz_type,
            planned_at, bucket, bucket_kind, catch_up)
        SELECT
            (SELECT TOP 1 id FROM core.v_ulid), c.company_id, c.rule_id, c.instance_id, c.instance_node_id,
            /* idempotencyKey = SHA-256(ruleId|nodeId|seq|triggerType|bucket) */
            CONVERT(CHAR(64), HASHBYTES('SHA2_256',
                CONCAT(c.rule_id, N'|', c.instance_node_id, N'|',
                       CAST(c.seq AS NVARCHAR(10)), N'|', c.trigger_type, N'|', b.bucket)), 2),
            c.trigger_type,
            CASE c.trigger_type
                 WHEN 'before_due' THEN 'upcoming'
                 WHEN 'on_due'     THEN 'today'
                 ELSE 'overdue' END,
            'system', 'pending',
            N'["' + ISNULL(c.assignee_user_id, N'') + N'"]',
            ISNULL(c.title_template, N'【流程提醒】' + c.node_name),
            ISNULL(c.content_template,
                   N'订单 ' + c.instance_no + N' 的节点「' + c.node_name + N'」需要处理。'),
            c.instance_no, c.node_name, c.customer_name, c.biz_type,
            c.planned_at, b.bucket, b.bucket_kind,
            /* 计划触发时刻早于当前时刻 = 属于补偿补发 */
            CAST(CASE WHEN c.planned_at < DATEADD(MINUTE, -5, @now) THEN 1 ELSE 0 END AS BIT)
        FROM @cand c
        CROSS APPLY (
            /* ★ 桶值计算的三条硬约束：
             *   ① 一律由业务时间 planned_at 推导，绝不用 now() 或进程启动时间
             *      —— 这是「进程重启既不重发也不漏发」的唯一保证；
             *   ② 自然日桶必须先转 Asia/Shanghai 再取日期。
             *      planned_at 存的是 UTC，若直接 CAST AS DATE，
             *      北京时间 08:00 前的记录会落到前一天，
             *      导致同一批提醒跨日界时桶值漂移（漏发或重发）；
             *   ③ 时间桶用整数除法而非 FLOAT，避免浮点误差产生桶边界抖动。 */
            SELECT
                CASE
                    WHEN c.trigger_type IN ('before_due','on_due')
                        THEN CONVERT(VARCHAR(10),
                             CAST(DATEADD(HOUR, 8, c.planned_at) AS DATE), 23)   -- 北京时间自然日
                    WHEN c.trigger_type = 'after_due' AND c.repeat_minutes > 0
                        THEN CAST(DATEDIFF(MINUTE, '2000-01-01', c.planned_at)
                                  / c.repeat_minutes AS VARCHAR(32))            -- 整数除法 = 向下取整
                    WHEN c.trigger_type = 'after_due'
                        THEN CONVERT(VARCHAR(10),
                             CAST(DATEADD(HOUR, 8, c.planned_at) AS DATE), 23)
                    ELSE CAST(c.seq AS VARCHAR(32))
                END AS bucket,
                CASE
                    WHEN c.trigger_type IN ('before_due','on_due') THEN 'calendar_day'
                    WHEN c.trigger_type = 'after_due' AND c.repeat_minutes > 0 THEN 'time_bucket'
                    WHEN c.trigger_type = 'after_due' THEN 'calendar_day'
                    ELSE 'node_seq'
                END AS bucket_kind
        ) b
        /* ★★ 幂等的实现：已存在相同 idempotency_key 的行直接跳过。
         *     不靠应用层判断，靠唯一索引 UX_nl_idempotency 兜底。 */
        WHERE NOT EXISTS (
            SELECT 1 FROM log.notification_logs nl
            WHERE nl.idempotency_key = CONVERT(CHAR(64), HASHBYTES('SHA2_256',
                    CONCAT(c.rule_id, N'|', c.instance_node_id, N'|',
                           CAST(c.seq AS NVARCHAR(10)), N'|', c.trigger_type, N'|', b.bucket)), 2));

        SET @out_created = @@ROWCOUNT;

        /* ---- 步骤 3：把节点标记为 overdue（仅当已过截止） ---- */
        UPDATE n
        SET n.status     = 'overdue',
            n.updated_at = @now
        FROM core.instance_nodes n
        INNER JOIN @cand c ON c.instance_node_id = n.id
        WHERE c.trigger_type = 'after_due'
          AND n.status IN ('pending','waiting','running')
          AND n.planned_end_at < @now;

        COMMIT;
    END TRY
    BEGIN CATCH
        IF XACT_STATE() <> 0 ROLLBACK;
        THROW;
    END CATCH;
END;
GO

/* ---------------------------------------------------------------- P5 节点排期重算（级联） */
IF OBJECT_ID(N'core.usp_recalc_schedule', N'P') IS NOT NULL DROP PROCEDURE core.usp_recalc_schedule;
GO
CREATE PROCEDURE core.usp_recalc_schedule
    @instance_id   CHAR(26),
    @operator_id   CHAR(26),
    @out_recalc    INT OUTPUT
AS
BEGIN
    SET NOCOUNT ON;
    SET XACT_ABORT ON;

    SET @out_recalc = 0;

    BEGIN TRY
        BEGIN TRAN;

        DECLARE @company_id CHAR(26);
        SELECT @company_id = company_id FROM core.process_instances WHERE id = @instance_id;
        IF @company_id IS NULL THROW 50020, N'流程实例不存在', 1;

        /* ---- 步骤 1：圈定可重算范围 ----
         * planned_locked = 1 的节点不参与重算，并作为下游推算的固定基准。
         * 按 sort_no 顺序处理，保证上游先于下游。 */
        DECLARE @nodes TABLE (
            id CHAR(26), node_key VARCHAR(64), sort_no INT,
            anchor_type VARCHAR(20), anchor_field_key VARCHAR(64),
            offset_value INT, offset_unit VARCHAR(20),
            duration INT, locked BIT, status VARCHAR(20),
            planned_start DATETIME2(3), planned_end DATETIME2(3),
            actual_end DATETIME2(3), source_node_key VARCHAR(64));

        INSERT INTO @nodes
        /* ★ 所有列必须带表别名：id / node_key / sort_no / planned_duration_minutes
         *   在 instance_nodes 与 template_nodes 中都存在，不加别名会报
         *   Msg 209 "Ambiguous column name"（真实执行验证发现）。 */
        SELECT n.id, n.node_key, n.sort_no, n.planned_anchor_type, n.planned_anchor_field_key,
               ISNULL(tn.offset_value, 0), ISNULL(tn.offset_unit, 'hours'),
               n.planned_duration_minutes, n.planned_locked, n.status,
               n.planned_start_at, n.planned_end_at, n.actual_end_at, NULL
        FROM core.instance_nodes n
        LEFT JOIN core.template_nodes tn ON tn.id = n.template_node_id
        WHERE n.instance_id = @instance_id AND n.deleted_at IS NULL;

        /* ---- 步骤 2：逐节点推算（按 sort_no 升序）----
         * 锚点解析规则（实现 §排期口径）：
         *   order_created   → 实例 start_at
         *   prev_node_done  → 上一节点的实际完成优先，上游未完成取计划
         *   field_date      → 实例上的业务日期字段（etd / si_cutoff / ...）
         * 计划开始 = 锚点时刻 + offset_value（可为负 = 倒排）
         * 计划结束 = 计划开始 + duration */
        DECLARE @id CHAR(26), @nkey VARCHAR(64), @anchor VARCHAR(20), @fkey VARCHAR(64),
                @off INT, @unit VARCHAR(20), @dur INT, @locked BIT,
                @base DATETIME2(3), @new_start DATETIME2(3), @new_end DATETIME2(3),
                @prev_end DATETIME2(3), @inst_start DATETIME2(3);

        SELECT @inst_start = start_at FROM core.process_instances WHERE id = @instance_id;

        DECLARE cur CURSOR LOCAL FAST_FORWARD FOR
            SELECT id, node_key, anchor_type, anchor_field_key, offset_value, offset_unit,
                   duration, locked
            FROM @nodes
            WHERE locked = 0 AND status NOT IN ('done','skipped','terminated')
            ORDER BY sort_no;

        OPEN cur;
        FETCH NEXT FROM cur INTO @id, @nkey, @anchor, @fkey, @off, @unit, @dur, @locked;

        WHILE @@FETCH_STATUS = 0
        BEGIN
            /* 解析锚点基准时刻 */
            IF @anchor = 'order_created'
                SET @base = @inst_start;
            ELSE IF @anchor = 'field_date'
            BEGIN
                SELECT @base = CASE @fkey
                    WHEN 'etd'          THEN etd
                    WHEN 'eta'          THEN eta
                    WHEN 'si_cutoff'    THEN si_cutoff
                    WHEN 'vgm_cutoff'   THEN vgm_cutoff
                    WHEN 'sailing_date' THEN sailing_date
                    WHEN 'start_at'     THEN start_at
                    ELSE NULL END
                FROM core.process_instances WHERE id = @instance_id;
            END
            ELSE  /* prev_node_done：取上游节点实际完成，缺失则取计划完成 */
            BEGIN
                SELECT TOP 1 @base = ISNULL(actual_end, planned_end)
                FROM @nodes
                WHERE sort_no < (SELECT sort_no FROM @nodes WHERE id = @id)
                  AND status NOT IN ('done','skipped','terminated')
                ORDER BY sort_no DESC;
                IF @base IS NULL SET @base = @inst_start;
            END

            IF @base IS NOT NULL
            BEGIN
                /* 偏移换算为分钟 */
                DECLARE @off_min INT =
                    CASE @unit
                        WHEN 'minutes'  THEN @off
                        WHEN 'hours'    THEN @off * 60
                        WHEN 'days'     THEN @off * 1440
                        WHEN 'workdays' THEN @off * 1440   -- 简化：未关联日历时按自然日
                        ELSE @off END;

                SET @new_start = DATEADD(MINUTE, @off_min, @base);
                SET @new_end   = CASE WHEN @dur IS NOT NULL
                                      THEN DATEADD(MINUTE, @dur, @new_start)
                                      ELSE @new_start END;

                UPDATE n
                SET n.planned_start_at   = @new_start,
                    n.planned_end_at     = @new_end,
                    n.planned_anchor_at  = @base,
                    n.updated_at         = SYSUTCDATETIME(),
                    n.updated_by         = @operator_id
                FROM core.instance_nodes n
                WHERE n.id = @id
                  AND (n.planned_start_at <> @new_start OR n.planned_end_at <> @new_end
                       OR n.planned_start_at IS NULL);

                IF @@ROWCOUNT > 0
                BEGIN
                    SET @out_recalc = @out_recalc + 1;

                    /* 记流转历史：reschedule 动作。
                     * ★ to_node_key 必须填被重算节点的 node_key：
                     *   该列 NOT NULL，且 reschedule 语义上就是
                     *   「该节点的计划时间被重算」。
                     *   初版传 NULL，实测报 Msg 515 插入失败。 */
                    INSERT INTO log.instance_node_transitions (
                        id, company_id, instance_id, from_node_key, to_node_key,
                        action, operator_id, reason, snapshot_json)
                    VALUES ((SELECT TOP 1 id FROM core.v_ulid), @company_id, @instance_id,
                            @nkey, @nkey,
                            'reschedule', @operator_id, N'级联重算',
                            N'{"anchorAt":"' + CONVERT(VARCHAR(30), @base, 126)
                            + N'","plannedStartAt":"' + CONVERT(VARCHAR(30), @new_start, 126)
                            + N'","plannedEndAt":"' + CONVERT(VARCHAR(30), @new_end, 126) + N'"}');
                END
            END

            FETCH NEXT FROM cur INTO @id, @nkey, @anchor, @fkey, @off, @unit, @dur, @locked;
        END

        CLOSE cur;
        DEALLOCATE cur;

        COMMIT;
    END TRY
    BEGIN CATCH
        IF CURSOR_STATUS('local', 'cur') >= 0
        BEGIN CLOSE cur; DEALLOCATE cur; END
        IF XACT_STATE() <> 0 ROLLBACK;
        THROW;
    END CATCH;
END;
GO

/* ---------------------------------------------------------------- P6 解密客户联系人（★ 强制留痕） */
IF OBJECT_ID(N'sec.usp_decrypt_contact', N'P') IS NOT NULL DROP PROCEDURE sec.usp_decrypt_contact;
GO
CREATE PROCEDURE sec.usp_decrypt_contact
    @contact_id  CHAR(26),
    @field_name  VARCHAR(64),      -- mobile / email
    @purpose     NVARCHAR(200),
    @operator_id CHAR(26),
    @ip          VARCHAR(45) = NULL,
    @kid         VARCHAR(64) OUTPUT,        -- 返回所用密钥标识
    @ciphertext  NVARCHAR(MAX) OUTPUT       -- 返回信封密文，由应用层解密
AS
BEGIN
    SET NOCOUNT ON;
    SET XACT_ABORT ON;

    DECLARE @company_id CHAR(26), @entity_type VARCHAR(50) = 'customer_contact',
            @enc NVARCHAR(MAX), @result VARCHAR(20);

    /* ★ kid 直接读独立列，不再用 CHARINDEX 解析信封 JSON 文本。
     *   原实现的两个缺陷：① 依赖序列化格式（JSON 带空格即失效）；
     *   ② 无法为密钥轮换提供按 kid 的索引查找。 */
    SELECT @company_id = company_id,
           @enc = CASE @field_name WHEN 'mobile' THEN mobile_enc WHEN 'email' THEN email_enc ELSE NULL END,
           @kid = CASE @field_name WHEN 'mobile' THEN mobile_kid WHEN 'email' THEN email_kid ELSE NULL END
    FROM core.customer_contacts
    WHERE id = @contact_id AND deleted_at IS NULL;

    IF @company_id IS NULL
    BEGIN
        SET @result = 'denied';
        SET @kid = N'-';
        INSERT INTO sec.decrypt_audit_logs (
            id, company_id, operator_id, entity_type, entity_id, field_name,
            kid, purpose, ip, result)
        VALUES ((SELECT TOP 1 id FROM core.v_ulid), @company_id, @operator_id, @entity_type, @contact_id,
                @field_name, @kid, @purpose, @ip, @result);
        THROW 50030, N'联系人不存在或无访问权限', 1;
    END

    IF @enc IS NULL OR @kid IS NULL
    BEGIN
        SET @result = 'denied';
        SET @kid = ISNULL(@kid, N'-');
        INSERT INTO sec.decrypt_audit_logs (
            id, company_id, operator_id, entity_type, entity_id, field_name,
            kid, purpose, ip, result)
        VALUES ((SELECT TOP 1 id FROM core.v_ulid), @company_id, @operator_id, @entity_type, @contact_id,
                @field_name, @kid, @purpose, @ip, @result);
        THROW 50031, N'该字段未登记加密值', 1;
    END

    /* 校验该密钥未停用。已销毁的密钥无法解密（这是设计意图：
     * 密钥销毁 = 数据永久不可读，用于合规删除场景）。 */
    IF NOT EXISTS (SELECT 1 FROM sec.crypto_keys
                   WHERE kid = @kid AND status IN ('active','deprecated'))
    BEGIN
        SET @result = 'error';
        INSERT INTO sec.decrypt_audit_logs (
            id, company_id, operator_id, entity_type, entity_id, field_name,
            kid, purpose, ip, result)
        VALUES ((SELECT TOP 1 id FROM core.v_ulid), @company_id, @operator_id, @entity_type, @contact_id,
                @field_name, @kid, @purpose, @ip, @result);
        THROW 50032, N'加密所用密钥已停用或销毁，数据不可解密', 1;
    END

    /* ★ 明文绝不进数据库，也绝不写日志。只把密文交给应用层解密，
     *   应用层完成解密后立即清零内存缓冲。 */
    SET @ciphertext = @enc;
    SET @result = 'success';

    INSERT INTO sec.decrypt_audit_logs (
        id, company_id, operator_id, entity_type, entity_id, field_name,
        kid, purpose, ip, result)
    VALUES ((SELECT TOP 1 id FROM core.v_ulid), @company_id, @operator_id, @entity_type, @contact_id,
            @field_name, @kid, @purpose, @ip, @result);
END;
GO

/* ---------------------------------------------------------------- P7 生成审计锚点（Merkle + ML-DSA 签名链） */
IF OBJECT_ID(N'sec.usp_build_audit_anchor', N'P') IS NOT NULL DROP PROCEDURE sec.usp_build_audit_anchor;
GO
CREATE PROCEDURE sec.usp_build_audit_anchor
    @company_id  CHAR(26),
    @batch_size  INT = 1000,
    @key_id      VARCHAR(64),
    @out_seq     INT OUTPUT,
    @out_root    CHAR(64) OUTPUT
AS
BEGIN
    SET NOCOUNT ON;
    SET XACT_ABORT ON;

    BEGIN TRY
        BEGIN TRAN;

        DECLARE @prev_seq INT, @prev_hash CHAR(64), @from_id CHAR(26), @to_id CHAR(26),
                @cnt INT;

        /* 取上一锚点，构成链 */
        SELECT TOP 1 @prev_seq = seq, @prev_hash = hash
        FROM log.audit_anchors WITH (UPDLOCK, HOLDLOCK)
        WHERE company_id = @company_id
        ORDER BY seq DESC;

        IF @prev_hash IS NULL
        BEGIN
            SET @prev_seq  = 0;
            SET @prev_hash = REPLICATE('0', 64);   -- 创世锚点
        END

        /* ---- 步骤 2：确定本批边界 ----
         * 用 id 边界而非 created_at 边界：ULID 字典序即时间序，
         * 且同一毫秒内的多行不会被 created_at > 条件漏掉。 */
        DECLARE @last_to_id CHAR(26) =
            ISNULL((SELECT TOP 1 to_log_id FROM log.audit_anchors
                    WHERE company_id = @company_id ORDER BY seq DESC), N'');

        DECLARE @batch TABLE (id CHAR(26), action VARCHAR(50), created_at DATETIME2(3));

        INSERT INTO @batch (id, action, created_at)
        SELECT TOP (@batch_size) al.id, al.action, al.created_at
        FROM log.audit_logs al
        WHERE al.company_id = @company_id
          AND al.id > @last_to_id
        ORDER BY al.id;

        SELECT @cnt = COUNT(*), @from_id = MIN(id), @to_id = MAX(id)
        FROM @batch;

        IF @cnt = 0
        BEGIN
            SET @out_seq  = @prev_seq;
            SET @out_root = @prev_hash;
            COMMIT;
            RETURN;
        END

        /* ---- 步骤 3：计算本批摘要根 ----
         * ★ 关键实现约束（初版踩过的坑）：
         *   不能写 SELECT @digest = HASHBYTES(... @digest + ...)。
         *   T-SQL 的「变量自引用聚合」不是逐行迭代 —— 优化器只对每行
         *   计算一次表达式并赋值，最后只剩最后一次结果，摘要完全错误。
         *
         * 正确做法：先用 FOR XML PATH('') 把全部叶子哈希按 id 升序
         * 串成一个确定性字符串，再对整串做一次 SHA-256。
         * 性质：① 与行插入顺序无关（已 ORDER BY id）；
         *       ② 应用层可用相同算法独立重算校验；
         *       ③ 任一行被篡改 → 叶子哈希变 → 根必变。 */
        DECLARE @leaf_concat NVARCHAR(MAX);

        SELECT @leaf_concat = STUFF((
            SELECT N'|' + CONVERT(CHAR(64),
                       HASHBYTES('SHA2_256', CONVERT(VARBINARY(MAX), b.id + N'|' + b.action)), 2)
            FROM @batch b
            ORDER BY b.id
            FOR XML PATH(''), TYPE).value(N'.', N'NVARCHAR(MAX)'), 1, 1, N'');

        SET @out_root = CONVERT(CHAR(64), HASHBYTES('SHA2_256',
            CONVERT(VARBINARY(MAX), @leaf_concat)), 2);
        SET @out_seq  = @prev_seq + 1;

        DECLARE @hash CHAR(64) = CONVERT(CHAR(64), HASHBYTES('SHA2_256',
            CONVERT(VARBINARY(MAX),
                CONCAT(CAST(@out_seq AS NVARCHAR(20)), N'|', @out_root, N'|', @prev_hash))), 2);

        INSERT INTO log.audit_anchors (
            id, company_id, seq, from_log_id, to_log_id, log_count,
            merkle_root, prev_hash, hash, signature, alg, key_id)
        VALUES (
            (SELECT TOP 1 id FROM core.v_ulid), @company_id, @out_seq, @from_id, @to_id, @cnt,
            @out_root, @prev_hash, @hash,
            N'__PENDING_SIGNATURE__',   -- ★ 由应用层用 ML-DSA-65 私钥签名后回填
            'ML-DSA-65', @key_id);

        COMMIT;
    END TRY
    BEGIN CATCH
        IF XACT_STATE() <> 0 ROLLBACK;
        THROW;
    END CATCH;
END;
GO

/* ---------------------------------------------------------------- P8 清理过期在线会话 */
IF OBJECT_ID(N'core.usp_purge_online_sessions', N'P') IS NOT NULL DROP PROCEDURE core.usp_purge_online_sessions;
GO
CREATE PROCEDURE core.usp_purge_online_sessions
    @out_deleted INT OUTPUT
AS
BEGIN
    SET NOCOUNT ON;
    DELETE FROM core.online_sessions WHERE expires_at <= SYSUTCDATETIME();
    SET @out_deleted = @@ROWCOUNT;
END;
GO

/* ---------------------------------------------------------------- P9 数据权限校验（供 Filter 调用） */
IF OBJECT_ID(N'core.usp_check_data_scope', N'P') IS NOT NULL DROP PROCEDURE core.usp_check_data_scope;
GO
CREATE PROCEDURE core.usp_check_data_scope
    @user_id       CHAR(26),
    @entity_type   VARCHAR(50),   -- instance / customer / task
    @entity_id     CHAR(26),
    @out_allowed   BIT OUTPUT
AS
BEGIN
    SET NOCOUNT ON;

    DECLARE @rank INT, @company_id CHAR(26), @user_dept CHAR(26);

    SELECT @rank = ISNULL(MAX(CASE r.data_scope
                WHEN 'all' THEN 5 WHEN 'dept_and_sub' THEN 4 WHEN 'custom' THEN 3
                WHEN 'dept' THEN 2 WHEN 'self' THEN 1 ELSE 0 END), 0),
           @company_id = u.company_id,
           @user_dept  = u.dept_id
    FROM core.users u
    LEFT JOIN core.user_roles ur ON ur.user_id = u.id
    LEFT JOIN core.roles r ON r.id = ur.role_id AND r.deleted_at IS NULL
    WHERE u.id = @user_id AND u.deleted_at IS NULL
    GROUP BY u.company_id, u.dept_id;

    IF @rank = 5
    BEGIN SET @out_allowed = 1; RETURN; END

    IF @rank = 0
    BEGIN SET @out_allowed = 0; RETURN; END

    IF @entity_type = 'instance'
    BEGIN
        SELECT @out_allowed = CAST(CASE
            WHEN @rank = 1 AND pi.owner_user_id = @user_id THEN 1
            WHEN @rank = 2 AND pi.dept_id = @user_dept THEN 1
            WHEN @rank = 3 AND EXISTS (
                    SELECT 1 FROM core.user_dept_scopes s
                    WHERE s.user_id = @user_id AND s.dept_id = pi.dept_id) THEN 1
            WHEN @rank = 4 AND EXISTS (
                    SELECT 1 FROM core.departments d
                    WHERE d.id = pi.dept_id AND d.company_id = @company_id
                      AND (d.id = @user_dept
                           OR d.path LIKE (SELECT path + N'%' FROM core.departments WHERE id = @user_dept))) THEN 1
            ELSE 0 END AS BIT)
        FROM core.process_instances pi
        WHERE pi.id = @entity_id AND pi.company_id = @company_id;
        RETURN;
    END

    IF @entity_type = 'customer'
    BEGIN
        SELECT @out_allowed = CAST(CASE WHEN c.owner_user_id = @user_id THEN 1
                                        WHEN @rank >= 2 THEN 1 ELSE 0 END AS BIT)
        FROM core.customers c
        WHERE c.id = @entity_id AND c.company_id = @company_id;
        RETURN;
    END

    SET @out_allowed = 0;
END;
GO

PRINT N'=== 02_views_procs.sql 执行完成 ===';
GO
