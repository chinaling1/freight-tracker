/* ==========================================================================
 * FreightTracker 自定义流程模式 + 正向排期语义修正
 * --------------------------------------------------------------------------
 * 目标：SQL Server 2012+ / LocalDB，数据库 FreightTracker
 * 依赖：01_schema.sql（core 基础表）、11_flow_ext.sql（流程扩展）
 * 幂等：所有对象「存在则跳过」，UPDATE 按 sort_no 幂等，可重复执行。
 * 版本：1.0.9-flow-modes
 *
 * 语义变更：offset_value / offset_from_start_hours 从「距截关时间的提前小时数」
 * 改为「距任务启动时刻的正向小时数」，首节点 0h，之后递增。
 * planned_start_at = start_at + offset；planned_end_at = planned_start_at + duration。
 * si_cutoff 仍是独立业务字段，但不再参与节点排期。
 * ========================================================================== */

SET NOCOUNT ON;
SET ANSI_NULLS ON;
SET QUOTED_IDENTIFIER ON;
GO

/* ---------- 自定义流程模式（模式头） ---------- */
IF OBJECT_ID(N'core.flow_modes', N'U') IS NULL
CREATE TABLE core.flow_modes (
    id             CHAR(26)       NOT NULL CONSTRAINT PK_fm PRIMARY KEY CLUSTERED,
    company_id     CHAR(26)       NOT NULL,
    code           VARCHAR(64)    NOT NULL,
    name           NVARCHAR(100)  NOT NULL,
    biz_type       VARCHAR(20)    NOT NULL CONSTRAINT DF_fm_biz DEFAULT 'sea_export_fcl'
                                    CONSTRAINT CK_fm_biztype CHECK (biz_type IN (
                                        'sea_export_fcl','sea_export_lcl','sea_import',
                                        'air_export','air_import','domestic','danger')),
    scope          VARCHAR(20)    NOT NULL CONSTRAINT DF_fm_scope DEFAULT 'global'
                                    CONSTRAINT CK_fm_scope CHECK (scope IN ('global','customer')),
    status         VARCHAR(20)    NOT NULL CONSTRAINT DF_fm_status DEFAULT 'draft'
                                    CONSTRAINT CK_fm_status CHECK (status IN ('published','draft','archived')),
    description    NVARCHAR(1000) NULL,
    created_at     DATETIME2(3)   NOT NULL CONSTRAINT DF_fm_created DEFAULT SYSUTCDATETIME(),
    created_by     CHAR(26)       NULL,
    updated_at     DATETIME2(3)   NULL,
    updated_by     CHAR(26)       NULL,
    deleted_at     DATETIME2(3)   NULL,
    deleted_by     CHAR(26)       NULL,
    row_version    ROWVERSION     NOT NULL
);
GO

/* 同公司 code 唯一（软删除行不占唯一键，可重新建同编码模式） */
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name='UX_fm_code'
               AND object_id=OBJECT_ID(N'core.flow_modes'))
CREATE UNIQUE NONCLUSTERED INDEX UX_fm_code
    ON core.flow_modes (company_id, code) WHERE deleted_at IS NULL;
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name='IX_fm_company'
               AND object_id=OBJECT_ID(N'core.flow_modes'))
CREATE NONCLUSTERED INDEX IX_fm_company
    ON core.flow_modes (company_id, biz_type, status) WHERE deleted_at IS NULL;
GO

/* ---------- 自定义流程模式节点 ---------- */
IF OBJECT_ID(N'core.flow_mode_nodes', N'U') IS NULL
CREATE TABLE core.flow_mode_nodes (
    id                       CHAR(26)      NOT NULL CONSTRAINT PK_fmn PRIMARY KEY CLUSTERED,
    company_id               CHAR(26)      NOT NULL,
    mode_id                  CHAR(26)      NOT NULL CONSTRAINT FK_fmn_mode
                                             REFERENCES core.flow_modes(id) ON DELETE CASCADE,
    node_key                 VARCHAR(64)   NOT NULL,
    name                     NVARCHAR(200) NOT NULL,
    offset_from_start_hours  INT           NOT NULL CONSTRAINT DF_fmn_offset DEFAULT 0
                                             CONSTRAINT CK_fmn_offset CHECK (offset_from_start_hours >= 0),
    duration_minutes         INT           NOT NULL CONSTRAINT DF_fmn_duration DEFAULT 30
                                             CONSTRAINT CK_fmn_duration CHECK (duration_minutes >= 0),
    reminder_enabled         BIT           NOT NULL CONSTRAINT DF_fmn_remind DEFAULT 1,
    sort_no                  INT           NOT NULL CONSTRAINT DF_fmn_sort DEFAULT 1,
    created_at               DATETIME2(3)  NOT NULL CONSTRAINT DF_fmn_created DEFAULT SYSUTCDATETIME(),
    created_by               CHAR(26)      NULL,
    updated_at               DATETIME2(3)  NULL,
    updated_by               CHAR(26)      NULL,
    deleted_at               DATETIME2(3)  NULL,
    deleted_by               CHAR(26)      NULL,
    row_version              ROWVERSION    NOT NULL
);
GO

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name='UX_fmn_key'
               AND object_id=OBJECT_ID(N'core.flow_mode_nodes'))
CREATE UNIQUE NONCLUSTERED INDEX UX_fmn_key
    ON core.flow_mode_nodes (company_id, mode_id, node_key) WHERE deleted_at IS NULL;
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name='IX_fmn_order'
               AND object_id=OBJECT_ID(N'core.flow_mode_nodes'))
CREATE NONCLUSTERED INDEX IX_fmn_order
    ON core.flow_mode_nodes (company_id, mode_id, sort_no) WHERE deleted_at IS NULL;
GO

/* ---------- 内置四套模板 offset：倒推提前量 → 启动后正向小时数 ----------
 * 与 FlowDao.STANDARD_OFFSETS 常量严格一致：
 *   TPL-1 普通柜     0,12,24,36,48,60,72,84
 *   TPL-2 危险品柜   0,12,24,36,48,60,72,84,96,108
 *   TPL-3 国内海运   0,12,24,36,48,60,72
 *   TPL-4 国外海运   0,12,24,36,48,60,72,84,96,108
 * 只改未删除节点；超出标准节点数的自定义节点走 ELSE 保留原值。
 */
IF OBJECT_ID(N'core.template_nodes', N'U') IS NOT NULL
BEGIN
    UPDATE n SET offset_value = CASE n.sort_no
        WHEN 1 THEN 0   WHEN 2 THEN 12  WHEN 3 THEN 24  WHEN 4 THEN 36
        WHEN 5 THEN 48  WHEN 6 THEN 60  WHEN 7 THEN 72  WHEN 8 THEN 84
        ELSE n.offset_value END,
        updated_at = SYSUTCDATETIME()
    FROM core.template_nodes n
    JOIN core.template_versions v ON v.id = n.version_id AND v.deleted_at IS NULL
    JOIN core.templates t ON t.id = v.template_id AND t.code = 'TPL-1'
    WHERE n.deleted_at IS NULL AND t.deleted_at IS NULL;

    UPDATE n SET offset_value = CASE n.sort_no
        WHEN 1 THEN 0   WHEN 2 THEN 12  WHEN 3 THEN 24  WHEN 4 THEN 36  WHEN 5 THEN 48
        WHEN 6 THEN 60  WHEN 7 THEN 72  WHEN 8 THEN 84  WHEN 9 THEN 96  WHEN 10 THEN 108
        ELSE n.offset_value END,
        updated_at = SYSUTCDATETIME()
    FROM core.template_nodes n
    JOIN core.template_versions v ON v.id = n.version_id AND v.deleted_at IS NULL
    JOIN core.templates t ON t.id = v.template_id AND t.code = 'TPL-2'
    WHERE n.deleted_at IS NULL AND t.deleted_at IS NULL;

    UPDATE n SET offset_value = CASE n.sort_no
        WHEN 1 THEN 0   WHEN 2 THEN 12  WHEN 3 THEN 24  WHEN 4 THEN 36
        WHEN 5 THEN 48  WHEN 6 THEN 60  WHEN 7 THEN 72
        ELSE n.offset_value END,
        updated_at = SYSUTCDATETIME()
    FROM core.template_nodes n
    JOIN core.template_versions v ON v.id = n.version_id AND v.deleted_at IS NULL
    JOIN core.templates t ON t.id = v.template_id AND t.code = 'TPL-3'
    WHERE n.deleted_at IS NULL AND t.deleted_at IS NULL;

    UPDATE n SET offset_value = CASE n.sort_no
        WHEN 1 THEN 0   WHEN 2 THEN 12  WHEN 3 THEN 24  WHEN 4 THEN 36  WHEN 5 THEN 48
        WHEN 6 THEN 60  WHEN 7 THEN 72  WHEN 8 THEN 84  WHEN 9 THEN 96  WHEN 10 THEN 108
        ELSE n.offset_value END,
        updated_at = SYSUTCDATETIME()
    FROM core.template_nodes n
    JOIN core.template_versions v ON v.id = n.version_id AND v.deleted_at IS NULL
    JOIN core.templates t ON t.id = v.template_id AND t.code = 'TPL-4'
    WHERE n.deleted_at IS NULL AND t.deleted_at IS NULL;
END;
GO

PRINT N'12_flow_custom_modes 完成：自定义模式表 + 内置模板正向偏移';
GO
