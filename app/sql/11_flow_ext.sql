/* ==========================================================================
 * FreightTracker 流程清单追踪提醒 · 客户级流程覆盖 + 提醒基础设施
 * --------------------------------------------------------------------------
 * 目标：SQL Server 2012+ / LocalDB，数据库 FreightTracker
 * 依赖：01_schema.sql（core/log/sec）、10_ext.sql（ext）已执行
 * 幂等：所有对象「存在则跳过」，可重复执行。
 * 版本：1.0.7-flow
 * ========================================================================== */

SET NOCOUNT ON;
SET ANSI_NULLS ON;
SET QUOTED_IDENTIFIER ON;
GO

/* ---------- 客户级流程覆盖节点 ----------
 * PRD 要求：客户可配置专属流程节点，优先于业务类型标准模板。
 * 结构参考 core.template_nodes，但精简为追踪所需字段。
 */
IF OBJECT_ID(N'core.customer_steps', N'U') IS NULL
CREATE TABLE core.customer_steps (
    id                CHAR(26)       NOT NULL CONSTRAINT PK_cust_step PRIMARY KEY,
    company_id        CHAR(26)       NOT NULL,
    customer_id       CHAR(26)       NOT NULL CONSTRAINT FK_cust_step_customer
                                       REFERENCES core.customers(id),
    name              NVARCHAR(200)  NOT NULL,
    sort_no           INT            NOT NULL CONSTRAINT DF_cust_step_sort DEFAULT 1,
    offset_hours      INT            NOT NULL CONSTRAINT DF_cust_step_off DEFAULT 0,
    offset_unit       VARCHAR(16)    NOT NULL CONSTRAINT DF_cust_step_unit DEFAULT 'hours'
                                       CONSTRAINT CK_cust_step_unit CHECK (offset_unit IN ('hours','days','minutes','workdays')),
    reminder_enabled  BIT            NOT NULL CONSTRAINT DF_cust_step_rem DEFAULT 1,
    node_type         VARCHAR(20)    NOT NULL CONSTRAINT DF_cust_step_type DEFAULT 'task'
                                       CONSTRAINT CK_cust_step_type CHECK (node_type IN ('start','task','approval','branch','parallel','subprocess','end')),
    status            VARCHAR(20)    NOT NULL CONSTRAINT DF_cust_step_status DEFAULT 'active'
                                       CONSTRAINT CK_cust_step_status CHECK (status IN ('active','disabled')),
    created_at        DATETIME2(3)   NOT NULL CONSTRAINT DF_cust_step_created DEFAULT SYSUTCDATETIME(),
    created_by        CHAR(26)       NULL,
    updated_at        DATETIME2(3)   NULL,
    updated_by        CHAR(26)       NULL,
    deleted_at        DATETIME2(3)   NULL,
    deleted_by        CHAR(26)       NULL,
    row_version       ROWVERSION     NOT NULL,
    CONSTRAINT UQ_cust_step_order UNIQUE (company_id, customer_id, sort_no)
);
GO

/* 索引：按客户查节点 */
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name='IX_cust_step_customer'
               AND object_id=OBJECT_ID(N'core.customer_steps'))
CREATE INDEX IX_cust_step_customer ON core.customer_steps(company_id, customer_id, sort_no)
    WHERE deleted_at IS NULL;
GO

/* ---------- 提醒幂等索引（notification_log） ----------
 * 加速按幂等键去重与按节点查询
 */
IF OBJECT_ID(N'log.notification_logs', N'U') IS NOT NULL
BEGIN
    IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name='IX_notif_idem'
                   AND object_id=OBJECT_ID(N'log.notification_logs'))
    CREATE UNIQUE INDEX IX_notif_idem ON log.notification_logs(idempotency_key);

    IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name='IX_notif_node'
                   AND object_id=OBJECT_ID(N'log.notification_logs'))
    CREATE INDEX IX_notif_node ON log.notification_logs(company_id, instance_node_id, created_at);
END;
GO

/* ---------- 节点计划时间索引 ----------
 * 提醒扫描按 planned_start_at 范围查询
 */
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name='IX_in_planned'
               AND object_id=OBJECT_ID(N'core.instance_nodes'))
CREATE INDEX IX_in_planned ON core.instance_nodes(company_id, status, planned_start_at)
    WHERE deleted_at IS NULL;
GO

/* ---------- 任务看板筛选索引 ----------
 */
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name='IX_pi_board'
               AND object_id=OBJECT_ID(N'core.process_instances'))
CREATE INDEX IX_pi_board ON core.process_instances(company_id, biz_type, status, si_cutoff)
    WHERE deleted_at IS NULL;
GO

PRINT N'11_flow_ext 迁移完成：客户级流程覆盖表 + 提醒/看板索引';
GO
