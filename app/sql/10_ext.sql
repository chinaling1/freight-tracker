/* ==========================================================================
 * FreightTracker 本地扩展库 · 自定义字段 / 字典 / 视图 / 打印 / 提醒规则 / 迁移登记
 * --------------------------------------------------------------------------
 * 目标：SQL Server 2012+ / LocalDB，数据库 FreightTracker
 * 依赖：01~03 脚本已执行（core / log / sec 三个 schema 就绪）
 * 隔离：全部落在独立 schema ext，不与核心业务表冲突。
 * 幂等：所有对象「存在则跳过」，可重复执行。
 * ========================================================================== */

SET NOCOUNT ON;
SET ANSI_NULLS ON;
SET QUOTED_IDENTIFIER ON;
GO

IF SCHEMA_ID(N'ext') IS NULL EXEC(N'CREATE SCHEMA ext AUTHORIZATION dbo;');
GO

/* ---------- 迁移版本登记表：所有结构变更必须登记 ---------- */
IF OBJECT_ID(N'ext.schema_migrations', N'U') IS NULL
CREATE TABLE ext.schema_migrations (
    version      VARCHAR(20)   NOT NULL CONSTRAINT PK_ext_mig PRIMARY KEY,
    checksum     VARCHAR(64)   NOT NULL,
    applied_at   DATETIME2(3)  NOT NULL CONSTRAINT DF_ext_mig_at DEFAULT SYSUTCDATETIME(),
    note         NVARCHAR(200) NULL
);
GO

/* ---------- 自定义字段定义 ---------- */
IF OBJECT_ID(N'ext.custom_fields', N'U') IS NULL
CREATE TABLE ext.custom_fields (
    id             CHAR(26)       NOT NULL CONSTRAINT PK_cf PRIMARY KEY,
    company_id     CHAR(26)       NOT NULL,
    entity         VARCHAR(64)    NOT NULL,   -- core.customers / core.customer_contacts ...
    code           VARCHAR(64)    NOT NULL,   -- 字段编码，英文下划线
    label          NVARCHAR(100)  NOT NULL,   -- 显示名
    field_type     VARCHAR(20)    NOT NULL,   -- text/number/date/select/multiselect/boolean/textarea
    is_required    BIT            NOT NULL CONSTRAINT DF_cf_req DEFAULT 0,
    is_unique      BIT            NOT NULL CONSTRAINT DF_cf_uni DEFAULT 0,
    is_filterable  BIT            NOT NULL CONSTRAINT DF_cf_flt DEFAULT 1,
    is_listed      BIT            NOT NULL CONSTRAINT DF_cf_lst DEFAULT 1,
    default_value  NVARCHAR(500)  NULL,
    options_json   NVARCHAR(MAX)  NULL,       -- select/multiselect 选项
    validation_json NVARCHAR(MAX) NULL,       -- 正则/区间/长度
    help_text      NVARCHAR(300)  NULL,
    sort_no        INT            NOT NULL CONSTRAINT DF_cf_sort DEFAULT 0,
    status         VARCHAR(16)    NOT NULL CONSTRAINT DF_cf_status DEFAULT 'active',
    created_at     DATETIME2(3)   NOT NULL CONSTRAINT DF_cf_created DEFAULT SYSUTCDATETIME(),
    created_by     CHAR(26)       NULL,
    updated_at     DATETIME2(3)   NULL,
    updated_by     CHAR(26)       NULL,
    row_version    ROWVERSION     NOT NULL
);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'UX_cf_entity_code' AND object_id = OBJECT_ID(N'ext.custom_fields'))
    CREATE UNIQUE NONCLUSTERED INDEX UX_cf_entity_code ON ext.custom_fields (company_id, entity, code)
    WHERE status = 'active';
GO

/* ---------- 自定义字段值（按类型分列，便于检索与排序） ---------- */
IF OBJECT_ID(N'ext.custom_values', N'U') IS NULL
CREATE TABLE ext.custom_values (
    entity         VARCHAR(64)    NOT NULL,
    record_id      CHAR(26)       NOT NULL,
    field_id       CHAR(26)       NOT NULL,
    company_id     CHAR(26)       NOT NULL,
    value_text     NVARCHAR(1000) NULL,
    value_num      DECIMAL(18,4)  NULL,
    value_date     DATETIME2(3)   NULL,
    value_bool     BIT            NULL,
    value_json     NVARCHAR(MAX)  NULL,
    updated_at     DATETIME2(3)   NOT NULL CONSTRAINT DF_cv_at DEFAULT SYSUTCDATETIME(),
    CONSTRAINT PK_cv PRIMARY KEY (entity, record_id, field_id)
);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'IX_cv_field_text' AND object_id = OBJECT_ID(N'ext.custom_values'))
    CREATE NONCLUSTERED INDEX IX_cv_field_text ON ext.custom_values (company_id, field_id, value_text);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'IX_cv_field_num' AND object_id = OBJECT_ID(N'ext.custom_values'))
    CREATE NONCLUSTERED INDEX IX_cv_field_num ON ext.custom_values (company_id, field_id, value_num);
GO

/* ---------- 数据字典 ---------- */
IF OBJECT_ID(N'ext.dictionaries', N'U') IS NULL
CREATE TABLE ext.dictionaries (
    id           CHAR(26)      NOT NULL CONSTRAINT PK_dict PRIMARY KEY,
    company_id   CHAR(26)      NOT NULL,
    code         VARCHAR(64)   NOT NULL,
    name         NVARCHAR(100) NOT NULL,
    is_builtin   BIT           NOT NULL CONSTRAINT DF_dict_builtin DEFAULT 0,
    status       VARCHAR(16)   NOT NULL CONSTRAINT DF_dict_status DEFAULT 'active',
    created_at   DATETIME2(3)  NOT NULL CONSTRAINT DF_dict_created DEFAULT SYSUTCDATETIME()
);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'UX_dict_code' AND object_id = OBJECT_ID(N'ext.dictionaries'))
    CREATE UNIQUE NONCLUSTERED INDEX UX_dict_code ON ext.dictionaries (company_id, code);
GO

IF OBJECT_ID(N'ext.dictionary_items', N'U') IS NULL
CREATE TABLE ext.dictionary_items (
    id           CHAR(26)      NOT NULL CONSTRAINT PK_dict_item PRIMARY KEY,
    dict_id      CHAR(26)      NOT NULL,
    company_id   CHAR(26)      NOT NULL,
    code         VARCHAR(64)   NOT NULL,
    label        NVARCHAR(100) NOT NULL,
    sort_no      INT           NOT NULL CONSTRAINT DF_di_sort DEFAULT 0,
    is_active    BIT           NOT NULL CONSTRAINT DF_di_active DEFAULT 1,
    extra_json   NVARCHAR(MAX) NULL
);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'IX_dict_item' AND object_id = OBJECT_ID(N'ext.dictionary_items'))
    CREATE NONCLUSTERED INDEX IX_dict_item ON ext.dictionary_items (dict_id, sort_no);
GO

/* ---------- 列表视图配置（列、筛选、排序） ---------- */
IF OBJECT_ID(N'ext.list_views', N'U') IS NULL
CREATE TABLE ext.list_views (
    id           CHAR(26)       NOT NULL CONSTRAINT PK_lv PRIMARY KEY,
    company_id   CHAR(26)       NOT NULL,
    entity       VARCHAR(64)    NOT NULL,
    name         NVARCHAR(100)  NOT NULL,
    columns_json NVARCHAR(MAX)  NOT NULL,
    filters_json NVARCHAR(MAX)  NULL,
    sort_json    NVARCHAR(MAX)  NULL,
    page_size    INT            NOT NULL CONSTRAINT DF_lv_page DEFAULT 20,
    is_default   BIT            NOT NULL CONSTRAINT DF_lv_def DEFAULT 0,
    is_shared    BIT            NOT NULL CONSTRAINT DF_lv_shared DEFAULT 1,
    owner_id     CHAR(26)       NULL,
    created_at   DATETIME2(3)   NOT NULL CONSTRAINT DF_lv_created DEFAULT SYSUTCDATETIME(),
    updated_at   DATETIME2(3)   NULL
);
GO

/* ---------- 表单布局配置 ---------- */
IF OBJECT_ID(N'ext.form_layouts', N'U') IS NULL
CREATE TABLE ext.form_layouts (
    id           CHAR(26)       NOT NULL CONSTRAINT PK_fl PRIMARY KEY,
    company_id   CHAR(26)       NOT NULL,
    entity       VARCHAR(64)    NOT NULL,
    name         NVARCHAR(100)  NOT NULL,
    layout_json  NVARCHAR(MAX)  NOT NULL,
    is_default   BIT            NOT NULL CONSTRAINT DF_fl_def DEFAULT 0,
    created_at   DATETIME2(3)   NOT NULL CONSTRAINT DF_fl_created DEFAULT SYSUTCDATETIME(),
    updated_at   DATETIME2(3)   NULL
);
GO

/* ---------- 打印模板 ---------- */
IF OBJECT_ID(N'ext.print_templates', N'U') IS NULL
CREATE TABLE ext.print_templates (
    id            CHAR(26)       NOT NULL CONSTRAINT PK_pt PRIMARY KEY,
    company_id    CHAR(26)       NOT NULL,
    entity        VARCHAR(64)    NOT NULL,
    name          NVARCHAR(100)  NOT NULL,
    paper         VARCHAR(20)    NOT NULL CONSTRAINT DF_pt_paper DEFAULT 'A4',
    orientation   VARCHAR(10)    NOT NULL CONSTRAINT DF_pt_orient DEFAULT 'portrait',
    template_html NVARCHAR(MAX)  NOT NULL,
    is_default    BIT            NOT NULL CONSTRAINT DF_pt_def DEFAULT 0,
    created_at    DATETIME2(3)   NOT NULL CONSTRAINT DF_pt_created DEFAULT SYSUTCDATETIME(),
    updated_at    DATETIME2(3)   NULL
);
GO

/* ---------- 提醒规则（沿用流程引擎的过程跟踪/提醒） ---------- */
IF OBJECT_ID(N'ext.alert_rules', N'U') IS NULL
CREATE TABLE ext.alert_rules (
    id              CHAR(26)       NOT NULL CONSTRAINT PK_ar PRIMARY KEY,
    company_id      CHAR(26)       NOT NULL,
    entity          VARCHAR(64)    NOT NULL,
    name            NVARCHAR(100)  NOT NULL,
    trigger_expr    NVARCHAR(500)  NOT NULL,  -- 例如 status='running' AND etd < DATEADD(day,-3,GETDATE())
    offset_minutes  INT            NOT NULL CONSTRAINT DF_ar_off DEFAULT 0,
    channel         VARCHAR(20)    NOT NULL CONSTRAINT DF_ar_ch DEFAULT 'inbox',
    recipients_json NVARCHAR(MAX)  NULL,
    is_active       BIT            NOT NULL CONSTRAINT DF_ar_act DEFAULT 1,
    last_fired_at   DATETIME2(3)   NULL,
    created_at      DATETIME2(3)   NOT NULL CONSTRAINT DF_ar_created DEFAULT SYSUTCDATETIME()
);
GO

/* ---------- 内置字典种子（幂等） ---------- */
IF NOT EXISTS (SELECT 1 FROM ext.dictionaries WHERE code = 'CUSTOMER_STATUS')
    INSERT INTO ext.dictionaries (id, company_id, code, name, is_builtin)
    VALUES ('01EXTDICT0000000000000001', '01COMPANY00000000000000001', 'CUSTOMER_STATUS', N'客户状态', 1);
GO
IF NOT EXISTS (SELECT 1 FROM ext.dictionary_items WHERE dict_id = '01EXTDICT0000000000000001')
    INSERT INTO ext.dictionary_items (id, dict_id, company_id, code, label, sort_no)
    VALUES ('01EXTITEM0000000000000001','01EXTDICT0000000000000001','01COMPANY00000000000000001','potential',N'潜在',10),
           ('01EXTITEM0000000000000002','01EXTDICT0000000000000001','01COMPANY00000000000000001','active',N'合作中',20),
           ('01EXTITEM0000000000000003','01EXTDICT0000000000000001','01COMPANY00000000000000001','suspended',N'暂停',30),
           ('01EXTITEM0000000000000004','01EXTDICT0000000000000001','01COMPANY00000000000000001','closed',N'已关闭',40);
GO

IF NOT EXISTS (SELECT 1 FROM ext.schema_migrations WHERE version = '1.0.0')
    INSERT INTO ext.schema_migrations (version, checksum, note) VALUES ('1.0.0', 'ext_initial', N'自定义能力与本地扩展初始结构');
GO

SELECT COUNT(*) AS ext_tables FROM sys.tables WHERE SCHEMA_NAME(schema_id) = 'ext';
GO
PRINT N'=== 10_ext.sql done ===';
GO
