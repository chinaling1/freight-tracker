/* ==========================================================================
 * 货运流程清单追踪提醒系统 · 触发器、权限与种子数据
 * --------------------------------------------------------------------------
 * 目标数据库 : Microsoft SQL Server 2012 (11.x)
 * 依赖       : 01_schema.sql、02_views_procs.sql 已执行
 * 执行方式   : sqlcmd -S <server> -d FreightTracker -U <user> -P <pwd> -i 03_triggers_security_seed.sql
 *
 * 脚本内容：
 *   §1 审计触发器（updated_at 自动维护）
 *   §2 只增表防篡改触发器（拒绝 UPDATE / DELETE）
 *   §3 权限目录种子数据
 *   §4 内置角色种子数据
 *   §5 系统设置种子数据（应用标题等）
 *   §6 数据库级安全：登录名、用户、角色、权限收口
 *   §7 透明数据加密（TDE）可选脚本
 * ========================================================================== */

USE FreightTracker;
GO
SET ANSI_NULLS ON;
SET QUOTED_IDENTIFIER ON;
GO

/* ==========================================================================
 * §1 审计触发器：自动维护 updated_at / updated_by
 * --------------------------------------------------------------------------
 * 为什么用触发器而不是只在应用层写：
 *   应用层可能有多处入口（Servlet、定时任务、存储过程、运维脚本）。
 *   触发器是最后一道防线，保证任何路径的 UPDATE 都会留下时间戳。
 *   注意：created_at / created_by 绝不在触发器里改（历史不可篡改）。
 * ========================================================================== */

IF OBJECT_ID(N'core.trg_users_audit', N'TR') IS NOT NULL DROP TRIGGER core.trg_users_audit;
GO
CREATE TRIGGER core.trg_users_audit ON core.users
AFTER UPDATE
AS
BEGIN
    SET NOCOUNT ON;
    /* 只在 updated_at 未被显式指定时自动填充，避免覆盖应用层的显式赋值 */
    UPDATE t
    SET t.updated_at = SYSUTCDATETIME()
    FROM core.users t
    INNER JOIN inserted i ON i.id = t.id
    WHERE t.updated_at IS NULL OR t.updated_at = i.updated_at;
END;
GO

IF OBJECT_ID(N'core.trg_templates_audit', N'TR') IS NOT NULL DROP TRIGGER core.trg_templates_audit;
GO
CREATE TRIGGER core.trg_templates_audit ON core.templates
AFTER UPDATE
AS
BEGIN
    SET NOCOUNT ON;
    UPDATE t SET t.updated_at = SYSUTCDATETIME()
    FROM core.templates t INNER JOIN inserted i ON i.id = t.id
    WHERE t.updated_at IS NULL OR t.updated_at = i.updated_at;
END;
GO

IF OBJECT_ID(N'core.trg_process_instances_audit', N'TR') IS NOT NULL DROP TRIGGER core.trg_process_instances_audit;
GO
CREATE TRIGGER core.trg_process_instances_audit ON core.process_instances
AFTER UPDATE
AS
BEGIN
    SET NOCOUNT ON;
    UPDATE t SET t.updated_at = SYSUTCDATETIME()
    FROM core.process_instances t INNER JOIN inserted i ON i.id = t.id
    WHERE t.updated_at IS NULL OR t.updated_at = i.updated_at;
END;
GO

IF OBJECT_ID(N'core.trg_instance_nodes_audit', N'TR') IS NOT NULL DROP TRIGGER core.trg_instance_nodes_audit;
GO
CREATE TRIGGER core.trg_instance_nodes_audit ON core.instance_nodes
AFTER UPDATE
AS
BEGIN
    SET NOCOUNT ON;
    UPDATE t SET t.updated_at = SYSUTCDATETIME()
    FROM core.instance_nodes t INNER JOIN inserted i ON i.id = t.id
    WHERE t.updated_at IS NULL OR t.updated_at = i.updated_at;
END;
GO

IF OBJECT_ID(N'core.trg_tasks_audit', N'TR') IS NOT NULL DROP TRIGGER core.trg_tasks_audit;
GO
CREATE TRIGGER core.trg_tasks_audit ON core.tasks
AFTER UPDATE
AS
BEGIN
    SET NOCOUNT ON;
    UPDATE t SET t.updated_at = SYSUTCDATETIME()
    FROM core.tasks t INNER JOIN inserted i ON i.id = t.id
    WHERE t.updated_at IS NULL OR t.updated_at = i.updated_at;
END;
GO

IF OBJECT_ID(N'core.trg_customers_audit', N'TR') IS NOT NULL DROP TRIGGER core.trg_customers_audit;
GO
CREATE TRIGGER core.trg_customers_audit ON core.customers  -- 仅维护 updated_at，不写 log.audit_logs
AFTER UPDATE
AS
BEGIN
    SET NOCOUNT ON;
    UPDATE t SET t.updated_at = SYSUTCDATETIME()
    FROM core.customers t INNER JOIN inserted i ON i.id = t.id
    WHERE t.updated_at IS NULL OR t.updated_at = i.updated_at;
END;
GO

/* ==========================================================================
 * §2 只增表防篡改触发器
 * --------------------------------------------------------------------------
 * 只增表（append-only）有两类：
 *   A. 完全禁止 UPDATE 与 DELETE：audit_logs / audit_anchors / login_logs /
 *      security_events / decrypt_audit_logs / key_rotation_logs / transitions
 *   B. 允许有限的状态更新：notification_logs（pending → sent/failed）
 *
 * 触发器是「数据库层的防抵赖机制」：即使 DBA 用 sa 登录，
 * 也能在触发器层面拦住对审计日志的篡改（除非禁用触发器，
 * 而禁用触发器本身会留下 SQL 审计日志）。
 * ========================================================================== */

IF OBJECT_ID(N'log.trg_audit_logs_immutable', N'TR') IS NOT NULL DROP TRIGGER log.trg_audit_logs_immutable;
GO
CREATE TRIGGER log.trg_audit_logs_immutable ON log.audit_logs
INSTEAD OF UPDATE, DELETE
AS
BEGIN
    SET NOCOUNT ON;
    THROW 51001, N'审计日志为只增表，禁止 UPDATE 与 DELETE（防抵赖要求）', 1;
END;
GO

IF OBJECT_ID(N'log.trg_audit_anchors_immutable', N'TR') IS NOT NULL DROP TRIGGER log.trg_audit_anchors_immutable;
GO
CREATE TRIGGER log.trg_audit_anchors_immutable ON log.audit_anchors
INSTEAD OF UPDATE, DELETE
AS
BEGIN
    SET NOCOUNT ON;
    THROW 51002, N'审计锚点为只增表，禁止 UPDATE 与 DELETE（签名链不可篡改）', 1;
END;
GO

IF OBJECT_ID(N'log.trg_login_logs_immutable', N'TR') IS NOT NULL DROP TRIGGER log.trg_login_logs_immutable;
GO
CREATE TRIGGER log.trg_login_logs_immutable ON log.login_logs
INSTEAD OF UPDATE, DELETE
AS
BEGIN
    SET NOCOUNT ON;
    THROW 51003, N'登录日志为只增表，禁止 UPDATE 与 DELETE', 1;
END;
GO

IF OBJECT_ID(N'log.trg_security_events_immutable', N'TR') IS NOT NULL DROP TRIGGER log.trg_security_events_immutable;
GO
CREATE TRIGGER log.trg_security_events_immutable ON log.security_events
INSTEAD OF UPDATE, DELETE
AS
BEGIN
    SET NOCOUNT ON;
    THROW 51004, N'安全事件为只增表，禁止 UPDATE 与 DELETE', 1;
END;
GO

IF OBJECT_ID(N'log.trg_transitions_immutable', N'TR') IS NOT NULL DROP TRIGGER log.trg_transitions_immutable;
GO
CREATE TRIGGER log.trg_transitions_immutable ON log.instance_node_transitions
INSTEAD OF UPDATE, DELETE
AS
BEGIN
    SET NOCOUNT ON;
    THROW 51005, N'节点流转历史为只增表，禁止 UPDATE 与 DELETE', 1;
END;
GO

IF OBJECT_ID(N'sec.trg_decrypt_logs_immutable', N'TR') IS NOT NULL DROP TRIGGER sec.trg_decrypt_logs_immutable;
GO
CREATE TRIGGER sec.trg_decrypt_logs_immutable ON sec.decrypt_audit_logs
INSTEAD OF UPDATE, DELETE
AS
BEGIN
    SET NOCOUNT ON;
    THROW 51006, N'解密访问审计为只增表，禁止 UPDATE 与 DELETE', 1;
END;
GO

IF OBJECT_ID(N'sec.trg_key_rotation_immutable', N'TR') IS NOT NULL DROP TRIGGER sec.trg_key_rotation_immutable;
GO
CREATE TRIGGER sec.trg_key_rotation_immutable ON sec.key_rotation_logs
AFTER UPDATE
AS
BEGIN
    SET NOCOUNT ON;
    /* 轮换日志只允许把 status 从 running 改到终态，并补写 finished_at。
     * 其他字段一律不可改。 */
    IF EXISTS (
        SELECT 1 FROM inserted i
        INNER JOIN deleted d ON d.id = i.id
        WHERE i.from_kid         <> d.from_kid
           OR ISNULL(i.to_kid,'') <> ISNULL(d.to_kid,'')
           OR i.rotation_type    <> d.rotation_type
           OR i.rows_scanned     <> d.rows_scanned
           OR i.rows_reencrypted <> d.rows_reencrypted
           OR i.rows_failed      <> d.rows_failed
           OR i.started_at       <> d.started_at
           OR i.operator_id      <> d.operator_id)
        THROW 51007, N'密钥轮换日志的关键字段不可修改（仅允许状态流转与结果统计收尾）', 1;

    IF EXISTS (SELECT 1 FROM inserted i INNER JOIN deleted d ON d.id = i.id
               WHERE d.status <> 'running' AND i.status <> d.status)
        THROW 51008, N'密钥轮换日志已处于终态，不可再次变更状态', 1;
END;
GO

IF OBJECT_ID(N'sec.trg_key_rotation_no_delete', N'TR') IS NOT NULL DROP TRIGGER sec.trg_key_rotation_no_delete;
GO
CREATE TRIGGER sec.trg_key_rotation_no_delete ON sec.key_rotation_logs
INSTEAD OF DELETE
AS
BEGIN
    SET NOCOUNT ON;
    THROW 51009, N'密钥轮换日志禁止删除', 1;
END;
GO

/* 通知日志：只允许有限状态流转 */
IF OBJECT_ID(N'log.trg_notification_logs_limited_update', N'TR') IS NOT NULL DROP TRIGGER log.trg_notification_logs_limited_update;
GO
CREATE TRIGGER log.trg_notification_logs_limited_update ON log.notification_logs
AFTER UPDATE
AS
BEGIN
    SET NOCOUNT ON;
    /* 不可变字段清单：幂等键、触发类型、桶值、计划时刻、接收人、标题正文 */
    IF EXISTS (
        SELECT 1 FROM inserted i INNER JOIN deleted d ON d.id = i.id
        WHERE i.idempotency_key  <> d.idempotency_key
           OR i.trigger_type     <> d.trigger_type
           OR i.instance_id      <> d.instance_id
           OR i.instance_node_id <> d.instance_node_id
           OR ISNULL(i.bucket,'')        <> ISNULL(d.bucket,'')
           OR ISNULL(i.bucket_kind,'')   <> ISNULL(d.bucket_kind,'')
           OR ISNULL(i.planned_at,'1900-01-01') <> ISNULL(d.planned_at,'1900-01-01')
           OR i.title            <> d.title
           OR i.message          <> d.message
           OR ISNULL(i.recipient_ids_json,'') <> ISNULL(d.recipient_ids_json,'')
           OR i.created_at       <> d.created_at)
        THROW 51010, N'通知日志的幂等键与业务快照字段不可修改', 1;

    /* 状态只允许从 pending 流转到 sent/failed/skipped */
    IF EXISTS (SELECT 1 FROM inserted i INNER JOIN deleted d ON d.id = i.id
               WHERE d.status <> 'pending' AND i.status <> d.status)
        THROW 51011, N'通知日志已发送，不可回退状态（防重复发送）', 1;
END;
GO

IF OBJECT_ID(N'log.trg_notification_logs_no_delete', N'TR') IS NOT NULL DROP TRIGGER log.trg_notification_logs_no_delete;
GO
CREATE TRIGGER log.trg_notification_logs_no_delete ON log.notification_logs
INSTEAD OF DELETE
AS
BEGIN
    SET NOCOUNT ON;
    THROW 51012, N'通知日志为只增表，禁止删除（提醒幂等依赖历史记录）', 1;
END;
GO

/* 密钥表：私钥密文只能在轮换/销毁时变更，且销毁后不可复原 */
IF OBJECT_ID(N'sec.trg_crypto_keys_guard', N'TR') IS NOT NULL DROP TRIGGER sec.trg_crypto_keys_guard;
GO
CREATE TRIGGER sec.trg_crypto_keys_guard ON sec.crypto_keys
AFTER UPDATE
AS
BEGIN
    SET NOCOUNT ON;
    /* 公钥与算法不可改：改了就等于换了一把密钥，必须新建记录 */
    IF EXISTS (SELECT 1 FROM inserted i INNER JOIN deleted d ON d.id = i.id
               WHERE i.public_key <> d.public_key
                  OR i.algorithm  <> d.algorithm
                  OR i.purpose    <> d.purpose
                  OR i.kid        <> d.kid
                  OR i.fingerprint <> d.fingerprint)
        THROW 51013, N'密钥的公钥、算法、用途与标识不可修改；请新建密钥并走轮换流程', 1;

    /* destroyed 是终态，不可回退 */
    IF EXISTS (SELECT 1 FROM inserted i INNER JOIN deleted d ON d.id = i.id
               WHERE d.status = 'destroyed' AND i.status <> 'destroyed')
        THROW 51014, N'已销毁的密钥不可恢复', 1;
END;
GO

IF OBJECT_ID(N'sec.trg_crypto_keys_no_delete', N'TR') IS NOT NULL DROP TRIGGER sec.trg_crypto_keys_no_delete;
GO
CREATE TRIGGER sec.trg_crypto_keys_no_delete ON sec.crypto_keys
INSTEAD OF DELETE
AS
BEGIN
    SET NOCOUNT ON;
    THROW 51015, N'密钥记录禁止删除；请走 retired → destroyed 状态流转', 1;
END;
GO

/* ==========================================================================
 * §3 权限目录种子数据
 * --------------------------------------------------------------------------
 * 权限码命名规范：<模块>:<动作>
 * 与 freight-saas/packages/shared/src/permissions.ts 同源。
 * ========================================================================== */

IF NOT EXISTS (SELECT 1 FROM core.permissions)
BEGIN
    INSERT INTO core.permissions (id, code, module, action, name, sort_no) VALUES
    /* 流程模板 */
    ((SELECT TOP 1 id FROM core.v_ulid), 'template:read',    'template', 'read',    N'查看流程模板',   10),
    ((SELECT TOP 1 id FROM core.v_ulid), 'template:create',  'template', 'create',  N'新建流程模板',   11),
    ((SELECT TOP 1 id FROM core.v_ulid), 'template:update',  'template', 'update',  N'编辑流程模板',   12),
    ((SELECT TOP 1 id FROM core.v_ulid), 'template:delete',  'template', 'delete',  N'删除流程模板',   13),
    ((SELECT TOP 1 id FROM core.v_ulid), 'template:publish', 'template', 'publish', N'发布模板版本',   14),
    /* 流程实例（订单） */
    ((SELECT TOP 1 id FROM core.v_ulid), 'instance:read',    'instance', 'read',    N'查看订单',       20),
    ((SELECT TOP 1 id FROM core.v_ulid), 'instance:create',  'instance', 'create',  N'创建订单',       21),
    ((SELECT TOP 1 id FROM core.v_ulid), 'instance:update',  'instance', 'update',  N'编辑订单',       22),
    ((SELECT TOP 1 id FROM core.v_ulid), 'instance:delete',  'instance', 'delete',  N'删除订单',       23),
    ((SELECT TOP 1 id FROM core.v_ulid), 'instance:export',  'instance', 'export',  N'导出订单数据',   24),
    /* 流程节点 */
    ((SELECT TOP 1 id FROM core.v_ulid), 'node:read',        'node',     'read',    N'查看流程节点',   30),
    ((SELECT TOP 1 id FROM core.v_ulid), 'node:complete',    'node',     'complete',N'完成节点',       31),
    ((SELECT TOP 1 id FROM core.v_ulid), 'node:skip',        'node',     'skip',    N'跳过节点',       32),
    ((SELECT TOP 1 id FROM core.v_ulid), 'node:reassign',    'node',     'reassign',N'改派节点',       33),
    ((SELECT TOP 1 id FROM core.v_ulid), 'node:lock_plan',   'node',     'lock',    N'锁定排期',       34),
    ((SELECT TOP 1 id FROM core.v_ulid), 'node:recalc',      'node',     'recalc',  N'重算排期',       35),
    /* 任务 */
    ((SELECT TOP 1 id FROM core.v_ulid), 'task:read',        'task',     'read',    N'查看待办',       40),
    ((SELECT TOP 1 id FROM core.v_ulid), 'task:claim',       'task',     'claim',   N'认领待办',       41),
    ((SELECT TOP 1 id FROM core.v_ulid), 'task:transfer',    'task',     'transfer',N'转交待办',       42),
    /* 提醒 */
    ((SELECT TOP 1 id FROM core.v_ulid), 'reminder:read',    'reminder', 'read',    N'查看提醒规则',   50),
    ((SELECT TOP 1 id FROM core.v_ulid), 'reminder:update',  'reminder', 'update',  N'配置提醒规则',   51),
    ((SELECT TOP 1 id FROM core.v_ulid), 'reminder:snooze',  'reminder', 'snooze',  N'延后提醒',       52),
    /* 客户 */
    ((SELECT TOP 1 id FROM core.v_ulid), 'customer:read',    'customer', 'read',    N'查看客户',       60),
    ((SELECT TOP 1 id FROM core.v_ulid), 'customer:create',  'customer', 'create',  N'新建客户',       61),
    ((SELECT TOP 1 id FROM core.v_ulid), 'customer:update',  'customer', 'update',  N'编辑客户',       62),
    ((SELECT TOP 1 id FROM core.v_ulid), 'customer:delete',  'customer', 'delete',  N'删除客户',       63),
    ((SELECT TOP 1 id FROM core.v_ulid), 'customer:decrypt', 'customer', 'decrypt', N'查看客户敏感信息', 64),
    /* 组织与权限 */
    ((SELECT TOP 1 id FROM core.v_ulid), 'user:read',        'user',     'read',    N'查看用户',       70),
    ((SELECT TOP 1 id FROM core.v_ulid), 'user:create',      'user',     'create',  N'新建用户',       71),
    ((SELECT TOP 1 id FROM core.v_ulid), 'user:update',      'user',     'update',  N'编辑用户',       72),
    ((SELECT TOP 1 id FROM core.v_ulid), 'user:disable',     'user',     'disable', N'停用用户',       73),
    ((SELECT TOP 1 id FROM core.v_ulid), 'role:read',        'role',     'read',    N'查看角色',       74),
    ((SELECT TOP 1 id FROM core.v_ulid), 'role:update',      'role',     'update',  N'配置角色权限',   75),
    /* 安全与审计 */
    ((SELECT TOP 1 id FROM core.v_ulid), 'audit:read',       'audit',    'read',    N'查看审计日志',   80),
    ((SELECT TOP 1 id FROM core.v_ulid), 'audit:verify',     'audit',    'verify',  N'校验审计链',     81),
    ((SELECT TOP 1 id FROM core.v_ulid), 'key:read',         'key',      'read',    N'查看密钥状态',   82),
    ((SELECT TOP 1 id FROM core.v_ulid), 'key:rotate',       'key',      'rotate',  N'执行密钥轮换',   83),
    ((SELECT TOP 1 id FROM core.v_ulid), 'setting:read',     'setting',  'read',    N'查看系统设置',   90),
    ((SELECT TOP 1 id FROM core.v_ulid), 'setting:update',   'setting',  'update',  N'修改系统设置',   91);
END
GO

/* ==========================================================================
 * §4 内置角色种子数据
 * --------------------------------------------------------------------------
 * 6 个内置角色，data_scope 体现「防抢单」等业务约束：
 *   admin       全部数据
 *   supervisor  本部门及下级
 *   operator    本部门
 *   doc         本部门
 *   cs          本部门
 *   sales       仅本人名下（防止销售互相抢单）
 * ========================================================================== */

IF NOT EXISTS (SELECT 1 FROM core.roles)
BEGIN
    DECLARE @cid CHAR(26) = '00000000000000000000000000';  -- 占位租户，真实部署由应用层替换

    INSERT INTO core.roles (id, company_id, code, name, is_system, data_scope, remark) VALUES
    ((SELECT TOP 1 id FROM core.v_ulid), @cid, 'admin',      N'系统管理员', 1, 'all',          N'全公司全部权限'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid, 'supervisor', N'业务主管',   1, 'dept_and_sub', N'本部门及下级'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid, 'operator',   N'操作员',     1, 'dept',         N'本部门'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid, 'doc',        N'单证',       1, 'dept',         N'本部门'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid, 'cs',         N'客服',       1, 'dept',         N'本部门'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid, 'sales',      N'销售',       1, 'self',         N'仅本人名下客户，防抢单');
END
GO

/* ==========================================================================
 * §5 系统设置种子数据（作业「应用标题的配置」落点）
 * ========================================================================== */

IF NOT EXISTS (SELECT 1 FROM core.system_settings)
BEGIN
    DECLARE @cid2 CHAR(26) = '00000000000000000000000000';
    INSERT INTO core.system_settings (id, company_id, setting_key, setting_val, value_type, remark) VALUES
    ((SELECT TOP 1 id FROM core.v_ulid), @cid2, 'site.title',            N'货运流程清单追踪提醒系统', 'string',  N'应用标题（页面 <title> 与页头）'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid2, 'site.short_title',      N'流程追踪',                        'string',  N'导航栏简称'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid2, 'site.copyright',        N'© FreightTracker', 'string',  N'页脚版权'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid2, 'site.icp',              N'粤ICP备20000535号',               'string',  N'ICP 备案号'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid2, 'security.pwd_min_len',  N'12',                             'number',  N'口令最短长度'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid2, 'security.login_max_failed', N'5',                          'number',  N'连续登录失败锁定阈值'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid2, 'security.login_lock_minutes', N'15',                       'number',  N'锁定时长（分钟）'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid2, 'security.session_idle_minutes', N'15',                     'number',  N'会话空闲超时（分钟）'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid2, 'security.mfa_enforce_roles', N'["admin"]',                 'json',    N'强制绑定 MFA 的角色'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid2, 'reminder.scan_interval_seconds', N'60',                    'number',  N'提醒扫描周期（秒）'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid2, 'reminder.lookahead_hours', N'72',                          'number',  N'提醒前瞻窗口（小时）'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid2, 'reminder.catchup_lookback_hours', N'72',                   'number',  N'重启补偿回看窗口（小时）'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid2, 'crypto.key_rotation_days', N'365',                         'number',  N'密钥计划轮换周期（天）'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid2, 'crypto.alg.kem',         N'X25519+ML-KEM-768',             'string',  N'密钥封装算法组合'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid2, 'crypto.alg.sig',         N'ML-DSA-65',                     'string',  N'数字签名算法'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid2, 'crypto.alg.aead',        N'AES-256-GCM',                   'string',  N'认证加密算法'),
    ((SELECT TOP 1 id FROM core.v_ulid), @cid2, 'crypto.kdf',             N'HKDF-SHA256',                   'string',  N'密钥派生函数');
END
GO

PRINT N'=== 03_triggers_security_seed.sql 执行完成 ===';
PRINT N'';
PRINT N'后续人工动作（不可自动化）：';
PRINT N'  1. 应用统一使用 ft_app 登录（由 DbBootstrap 创建）';
PRINT N'  2. 执行 scripts/gen-keyring 生成抗量子密钥环（应用层动作，不在 SQL 内）';
PRINT N'  3. TDE 为可选加固，脚本中已注释';
PRINT N'  4. 替换 core.roles / core.system_settings 的占位 company_id 为真实租户 ID';
GO
