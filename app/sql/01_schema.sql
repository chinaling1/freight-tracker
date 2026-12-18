/* ==========================================================================
 * 货运流程清单追踪提醒系统 · 基础结构（架构 / 序列 / 表 / 索引）
 * --------------------------------------------------------------------------
 * 目标数据库 : Microsoft SQL Server 2012 (11.x) 及以上 / LocalDB
 * 执行方式   : 由 Migrator 通过 sqlcmd -d <db.name> -f 65001 执行。
 * 前置条件   : Db.ensureReady() 已创建目标数据库并完成应用登录映射。
 *
 * ★ 脚本内禁止写死 USE <库名> 或 CREATE DATABASE：
 *   数据库名由 app.properties 的 db.name 决定（缺省 FreightTracker），
 *   写死库名会导致自定义 db.name 时结构被建到别的库，甚至误伤同名库。
 * ========================================================================== */

SET ANSI_NULLS ON;
SET QUOTED_IDENTIFIER ON;
GO

/* ==========================================================================
 * §0 建库前置：架构（Schema）与通用序列
 * ========================================================================== */

IF SCHEMA_ID(N'sec') IS NULL EXEC(N'CREATE SCHEMA sec AUTHORIZATION dbo;');   -- 密钥与安全域
IF SCHEMA_ID(N'core') IS NULL EXEC(N'CREATE SCHEMA core AUTHORIZATION dbo;'); -- 业务域
IF SCHEMA_ID(N'log') IS NULL EXEC(N'CREATE SCHEMA log AUTHORIZATION dbo;');   -- 只增日志域
GO

/* 通用流水号序列（业务单号后缀）。SQL Server 2012 起支持 SEQUENCE。 */
IF OBJECT_ID(N'core.seq_instance_no', N'SO') IS NULL
    CREATE SEQUENCE core.seq_instance_no AS BIGINT START WITH 1 INCREMENT BY 1 CACHE 50;
IF OBJECT_ID(N'core.seq_task_no', N'SO') IS NULL
    CREATE SEQUENCE core.seq_task_no AS BIGINT START WITH 1 INCREMENT BY 1 CACHE 50;
GO

/* ==========================================================================
 * §0.1 主键生成器 core.fn_ulid()
 * --------------------------------------------------------------------------
 * 【为什么需要它】
 *   全库主键为 CHAR(26) 存放 ULID，设计上由应用层生成。但存储过程在
 *   批量写入子节点、流转历史、审计日志时无法逐行接收应用层传参，
 *   必须在库内生成。此时不能用 NEWID()：
 *     NEWID() 返回 uniqueidentifier（36 字符含连字符），
 *     隐式转 CHAR(26) 会被截断到前 26 字符 —— 截断后唯一性不保证，
 *     且高并发下必然主键冲突。
 *
 * 【★ 真实执行验证暴露的约束（2026-12-07 在 SQL Server 上实测）】
 *   最初实现把 NEWID() 写在函数体内，执行时报：
 *     Msg 443: Invalid use of a side-effecting operator 'newid' within a function.
 *   SQL Server 禁止在**任何函数**（含标量函数与内联表值函数）内使用
 *   副作用运算符，NEWID() 正是其中之一。静态语法校验发现不了这类错误，
 *   只有真实执行才能暴露。
 *
 *   修正方案：**随机源参数化**。函数只负责「时间戳 + 随机串」的拼接，
 *   NEWID() 由调用方（存储过程）求值后传入：
 *     core.fn_ulid(LEFT(CONVERT(VARCHAR(32), CAST(NEWID() AS VARBINARY(16)), 2), 14))
 *   实测结果：26 字符定长、唯一、批量 INSERT...SELECT 每行不同、
 *   字典序即时间序（见下方 ID 样例的前 12 位随时间递增）。
 *
 * 【本函数的结构】
 *   前 12 字符 = 毫秒时间戳的十六进制（12 位 hex 覆盖到公元 10889 年）
 *   后 14 字符 = 调用方传入的随机串（取自 NEWID() 的 56 bit）
 *   性质：① 恒为 26 字符；② 字典序 = 时间序（聚簇索引顺序追加，无页分裂）；
 *         ③ 唯一性由时间戳 + 56 bit 随机共同保证。
 *
 * 【与标准 ULID 的差异】
 *   标准 ULID 用 Crockford Base32 编码 128 bit。本函数为规避 T-SQL 2012
 *   缺少的位运算与 DATEDIFF_BIG，改用十六进制编码，字符集为 0-9A-F
 *   （比 Crockford 的 32 字符集小，但 26 字符仍承载 104 bit，
 *     远高于业务所需的唯一性强度）。
 *   ★ 应用层（Java）应优先使用标准 ULID 库生成并传入，
 *     本函数仅作存储过程内部的兜底生成器。
 *
 * 【调用方统一写法】
 *   为避免在 12 处调用点重复长表达式，脚本提供了一个辅助视图：
 *     SELECT id FROM core.v_ulid          -- 每次调用返回一个新的 ULID
 *   视图内允许 NEWID()（视图不受函数副作用限制）。
 * ========================================================================== */
IF OBJECT_ID(N'core.fn_ulid', N'FN') IS NOT NULL DROP FUNCTION core.fn_ulid;
GO
/* ★ 注意：RETURNS 必须独占一行，否则报 Msg 156 语法错误（实测确认） */
CREATE FUNCTION core.fn_ulid(@rnd CHAR(14))
RETURNS CHAR(26)
AS
BEGIN
    /* 毫秒时间戳：SQL Server 2012 无 DATEDIFF_BIG，
     * 故用 BIGINT 组合：秒数 × 1000 + 毫秒部分。
     * DATEDIFF(SECOND, '1970-01-01', ...) 在 2038 年前不溢出 int。 */
    DECLARE @ms BIGINT =
        CAST(DATEDIFF(SECOND, '1970-01-01', SYSUTCDATETIME()) AS BIGINT) * 1000
        + DATEPART(MILLISECOND, SYSUTCDATETIME());

    /* ★ CONVERT 的样式 2（转十六进制）只对 binary / varbinary 有效，
     *   直接对 BIGINT 或 uniqueidentifier 使用会在执行时报
     *   「样式 2 在转换为 varchar 时无效」。必须先 CAST 成 VARBINARY。
     *
     * 时间戳 8 字节 = 16 个十六进制字符，取右 12 位 = 低 48 bit，
     * 与标准 ULID 的 48 bit 时间戳宽度一致。 */
    DECLARE @ts CHAR(12) = UPPER(RIGHT(
        CONVERT(VARCHAR(16), CAST(@ms AS VARBINARY(8)), 2), 12));

    /* 显式拼接为结果变量再 RETURN。
     * 写法说明：T-SQL 允许 RETURN @ts + @rnd 直接返回表达式，
     * 这里用中间变量是为了让返回值的长度与类型显式可见（CHAR(26)），
     * 避免 CHAR(12)+CHAR(14) 的隐式类型推断在调用方产生意外。 */
    DECLARE @id CHAR(26) = @ts + @rnd;

    RETURN @id;
END;
GO

/* ---------------------------------------------------------------- 0.2 ULID 生成视图
 * 视图内允许 NEWID()（不受函数的副作用限制），用于简化调用点写法。
 * ★ 视图每次被引用都会重新求值 NEWID()，因此 INSERT ... SELECT 时每行不同。
 */
IF OBJECT_ID(N'core.v_ulid', N'V') IS NOT NULL DROP VIEW core.v_ulid;
GO
CREATE VIEW core.v_ulid AS
SELECT core.fn_ulid(
    UPPER(LEFT(CONVERT(VARCHAR(32), CAST(NEWID() AS VARBINARY(16)), 2), 14))
) AS id;
GO

/* ==========================================================================
 * §1 组织与权限域
 * --------------------------------------------------------------------------
 * 关系模式（3NF 分解结果）：
 *   companies(id, name, owner_id, invite_code, status, ...)
 *   departments(id, company_id, parent_id, code, name, path, leader_id, ...)
 *   users(id, company_id, dept_id, username, password_hash, ...)
 *   roles(id, company_id, code, name, data_scope, ...)
 *   permissions(id, code, module, action, name)          —— 全局目录，无租户列
 *   role_permissions(role_id, permission_id)              —— 复合主键关联表
 *   user_roles(user_id, role_id)                          —— 复合主键关联表
 *   user_dept_scopes(user_id, dept_id)                    —— 复合主键关联表
 *
 * 【范式分析】见《数据库设计说明书》§4.2。
 * ========================================================================== */

/* ---------------------------------------------------------------- 1.1 公司（租户） */
IF OBJECT_ID(N'core.companies', N'U') IS NOT NULL DROP TABLE core.companies;
GO
CREATE TABLE core.companies (
    id            CHAR(26)       NOT NULL,
    company_id    CHAR(26)       NOT NULL,          -- 自引用租户列：指向自身
    name          NVARCHAR(200)  NOT NULL,
    owner_id      CHAR(26)       NOT NULL,          -- 创建者（弱外键，见下方说明）
    owner_name    NVARCHAR(100)  NULL,              -- 冗余快照，创建者改名/离职后仍可显示
    invite_code   VARCHAR(32)    NOT NULL,          -- 加入邀请码，全局唯一
    status        VARCHAR(20)    NOT NULL CONSTRAINT DF_companies_status DEFAULT 'active',
    created_at    DATETIME2(3)   NOT NULL CONSTRAINT DF_companies_created DEFAULT SYSUTCDATETIME(),
    created_by    CHAR(26)       NULL,
    updated_at    DATETIME2(3)   NULL,
    updated_by    CHAR(26)       NULL,
    deleted_at    DATETIME2(3)   NULL,
    deleted_by    CHAR(26)       NULL,
    row_version   ROWVERSION     NOT NULL,
    CONSTRAINT PK_companies PRIMARY KEY CLUSTERED (id),
    CONSTRAINT CK_companies_status CHECK (status IN ('active','disabled')),
    CONSTRAINT CK_companies_selfref CHECK (id = company_id)
);
GO
/* 唯一约束 + 软删除：用过滤唯一索引，使删除后允许重建同名记录 */
CREATE UNIQUE NONCLUSTERED INDEX UX_companies_invite
    ON core.companies (invite_code) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_companies_active
    ON core.companies (company_id, deleted_at);
GO

/* ---------------------------------------------------------------- 1.2 部门（组织树） */
IF OBJECT_ID(N'core.departments', N'U') IS NOT NULL DROP TABLE core.departments;
GO
CREATE TABLE core.departments (
    id            CHAR(26)       NOT NULL,
    company_id    CHAR(26)       NOT NULL,
    parent_id     CHAR(26)       NULL,
    code          VARCHAR(50)    NOT NULL,
    name          NVARCHAR(100)  NOT NULL,
    /* 物化路径，形如 /root/ops/doc/。用于「本部门及下级」数据权限的
     * 前缀匹配（LIKE '/root/ops/%'），避免递归 CTE 在每条查询上重算。 */
    path          VARCHAR(500)   NOT NULL,
    depth         INT            NOT NULL CONSTRAINT DF_departments_depth DEFAULT 0,
    leader_id     CHAR(26)       NULL,
    sort_no       INT            NOT NULL CONSTRAINT DF_departments_sort DEFAULT 0,
    status        VARCHAR(20)    NOT NULL CONSTRAINT DF_departments_status DEFAULT 'active',
    created_at    DATETIME2(3)   NOT NULL CONSTRAINT DF_departments_created DEFAULT SYSUTCDATETIME(),
    created_by    CHAR(26)       NULL,
    updated_at    DATETIME2(3)   NULL,
    updated_by    CHAR(26)       NULL,
    deleted_at    DATETIME2(3)   NULL,
    deleted_by    CHAR(26)       NULL,
    row_version   ROWVERSION     NOT NULL,
    CONSTRAINT PK_departments PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_departments_parent FOREIGN KEY (parent_id) REFERENCES core.departments(id),
    CONSTRAINT CK_departments_status CHECK (status IN ('active','disabled')),
    CONSTRAINT CK_departments_depth  CHECK (depth >= 0 AND depth <= 10),
    CONSTRAINT CK_departments_noself CHECK (parent_id IS NULL OR parent_id <> id)
);
GO
CREATE UNIQUE NONCLUSTERED INDEX UX_departments_code
    ON core.departments (company_id, code) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_departments_tree
    ON core.departments (company_id, parent_id, sort_no) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_departments_path
    ON core.departments (company_id, path) WHERE deleted_at IS NULL;  -- 数据权限前缀匹配
GO

/* ---------------------------------------------------------------- 1.3 用户 */
IF OBJECT_ID(N'core.users', N'U') IS NOT NULL DROP TABLE core.users;
GO
CREATE TABLE core.users (
    id                  CHAR(26)       NOT NULL,
    company_id          CHAR(26)       NOT NULL,
    dept_id             CHAR(26)       NULL,
    username            VARCHAR(64)    NOT NULL,
    /* Argon2id 编码串，形如 $argon2id$v=19$m=19456,t=2,p=1$<salt>$<hash>
     * 参数 m=19MiB t=2 p=1。绝不可存明文或可逆密文。 */
    password_hash       VARCHAR(255)   NOT NULL,
    display_name        NVARCHAR(100)  NOT NULL,
    mobile              VARCHAR(32)    NULL,
    email               VARCHAR(128)   NULL,
    status              VARCHAR(20)    NOT NULL CONSTRAINT DF_users_status DEFAULT 'active',
    failed_login_count  INT            NOT NULL CONSTRAINT DF_users_failed DEFAULT 0,
    locked_until        DATETIME2(3)   NULL,       -- 连续 5 次失败锁定 15 分钟
    last_login_at       DATETIME2(3)   NULL,
    last_login_ip       VARCHAR(45)    NULL,       -- 兼容 IPv6
    password_changed_at DATETIME2(3)   NULL,
    must_change_pwd     BIT            NOT NULL CONSTRAINT DF_users_mustchg DEFAULT 0,
    created_at          DATETIME2(3)   NOT NULL CONSTRAINT DF_users_created DEFAULT SYSUTCDATETIME(),
    created_by          CHAR(26)       NULL,
    updated_at          DATETIME2(3)   NULL,
    updated_by          CHAR(26)       NULL,
    deleted_at          DATETIME2(3)   NULL,
    deleted_by          CHAR(26)       NULL,
    row_version         ROWVERSION     NOT NULL,
    CONSTRAINT PK_users PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_users_dept FOREIGN KEY (dept_id) REFERENCES core.departments(id),
    CONSTRAINT CK_users_status CHECK (status IN ('active','disabled','locked')),
    CONSTRAINT CK_users_failed  CHECK (failed_login_count >= 0),
    CONSTRAINT CK_users_mobile  CHECK (mobile IS NULL OR mobile LIKE '[0-9+()-]%'),
    CONSTRAINT CK_users_email   CHECK (email IS NULL OR email LIKE '%_@_%._%')
);
GO
CREATE UNIQUE NONCLUSTERED INDEX UX_users_username
    ON core.users (company_id, username) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_users_dept
    ON core.users (company_id, dept_id, status) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_users_status
    ON core.users (company_id, status) WHERE deleted_at IS NULL;
GO

/* ---------------------------------------------------------------- 1.4 角色 */
IF OBJECT_ID(N'core.roles', N'U') IS NOT NULL DROP TABLE core.roles;
GO
CREATE TABLE core.roles (
    id            CHAR(26)       NOT NULL,
    company_id    CHAR(26)       NOT NULL,
    code          VARCHAR(50)    NOT NULL,   -- admin/operator/cs/doc/sales/supervisor
    name          NVARCHAR(100)  NOT NULL,
    is_system     BIT            NOT NULL CONSTRAINT DF_roles_system DEFAULT 0,  -- 内置角色不可删
    data_scope    VARCHAR(20)    NOT NULL CONSTRAINT DF_roles_scope DEFAULT 'dept',
    remark        NVARCHAR(500)  NULL,
    created_at    DATETIME2(3)   NOT NULL CONSTRAINT DF_roles_created DEFAULT SYSUTCDATETIME(),
    created_by    CHAR(26)       NULL,
    updated_at    DATETIME2(3)   NULL,
    updated_by    CHAR(26)       NULL,
    deleted_at    DATETIME2(3)   NULL,
    deleted_by    CHAR(26)       NULL,
    row_version   ROWVERSION     NOT NULL,
    CONSTRAINT PK_roles PRIMARY KEY CLUSTERED (id),
    CONSTRAINT CK_roles_scope CHECK (data_scope IN ('all','dept','dept_and_sub','self','custom')),
    CONSTRAINT CK_roles_code  CHECK (code LIKE '[a-z][a-z0-9_]%')
);
GO
CREATE UNIQUE NONCLUSTERED INDEX UX_roles_code
    ON core.roles (company_id, code) WHERE deleted_at IS NULL;
GO

/* ---------------------------------------------------------------- 1.5 权限目录（全局，无租户列） */
IF OBJECT_ID(N'core.permissions', N'U') IS NOT NULL DROP TABLE core.permissions;
GO
CREATE TABLE core.permissions (
    id       CHAR(26)      NOT NULL,
    code     VARCHAR(100)  NOT NULL,    -- 模块:动作，如 template:publish / instance:create
    module   VARCHAR(50)   NOT NULL,
    action   VARCHAR(50)   NOT NULL,
    name     NVARCHAR(100) NOT NULL,
    sort_no  INT           NOT NULL CONSTRAINT DF_permissions_sort DEFAULT 0,
    CONSTRAINT PK_permissions PRIMARY KEY CLUSTERED (id),
    CONSTRAINT UQ_permissions_code UNIQUE (code)
);
GO
CREATE NONCLUSTERED INDEX IX_permissions_module ON core.permissions (module, sort_no);
GO

/* ---------------------------------------------------------------- 1.6 角色-权限（关联表） */
IF OBJECT_ID(N'core.role_permissions', N'U') IS NOT NULL DROP TABLE core.role_permissions;
GO
CREATE TABLE core.role_permissions (
    role_id        CHAR(26) NOT NULL,
    permission_id  CHAR(26) NOT NULL,
    granted_at     DATETIME2(3) NOT NULL CONSTRAINT DF_rp_granted DEFAULT SYSUTCDATETIME(),
    granted_by     CHAR(26) NULL,
    CONSTRAINT PK_role_permissions PRIMARY KEY CLUSTERED (role_id, permission_id),
    CONSTRAINT FK_rp_role FOREIGN KEY (role_id) REFERENCES core.roles(id) ON DELETE CASCADE,
    CONSTRAINT FK_rp_perm FOREIGN KEY (permission_id) REFERENCES core.permissions(id) ON DELETE CASCADE
);
GO
/* 反向查询「某个权限被哪些角色拥有」用 */
CREATE NONCLUSTERED INDEX IX_rp_permission ON core.role_permissions (permission_id, role_id);
GO

/* ---------------------------------------------------------------- 1.7 用户-角色（关联表） */
IF OBJECT_ID(N'core.user_roles', N'U') IS NOT NULL DROP TABLE core.user_roles;
GO
CREATE TABLE core.user_roles (
    user_id     CHAR(26)      NOT NULL,
    role_id     CHAR(26)      NOT NULL,
    granted_at  DATETIME2(3)  NOT NULL CONSTRAINT DF_ur_granted DEFAULT SYSUTCDATETIME(),
    granted_by  CHAR(26)      NULL,
    CONSTRAINT PK_user_roles PRIMARY KEY CLUSTERED (user_id, role_id),
    CONSTRAINT FK_ur_user FOREIGN KEY (user_id) REFERENCES core.users(id) ON DELETE CASCADE,
    CONSTRAINT FK_ur_role FOREIGN KEY (role_id) REFERENCES core.roles(id) ON DELETE CASCADE
);
GO
CREATE NONCLUSTERED INDEX IX_ur_role ON core.user_roles (role_id, user_id);
GO

/* ---------------------------------------------------------------- 1.8 用户自定义数据范围（data_scope='custom' 时生效） */
IF OBJECT_ID(N'core.user_dept_scopes', N'U') IS NOT NULL DROP TABLE core.user_dept_scopes;
GO
CREATE TABLE core.user_dept_scopes (
    user_id  CHAR(26) NOT NULL,
    dept_id  CHAR(26) NOT NULL,
    CONSTRAINT PK_user_dept_scopes PRIMARY KEY CLUSTERED (user_id, dept_id),
    CONSTRAINT FK_uds_user FOREIGN KEY (user_id) REFERENCES core.users(id) ON DELETE CASCADE,
    CONSTRAINT FK_uds_dept FOREIGN KEY (dept_id) REFERENCES core.departments(id) ON DELETE CASCADE
);
GO
CREATE NONCLUSTERED INDEX IX_uds_dept ON core.user_dept_scopes (dept_id, user_id);
GO

/* ==========================================================================
 * §2 客户域
 * ========================================================================== */

/* ---------------------------------------------------------------- 2.1 客户 */
IF OBJECT_ID(N'core.customers', N'U') IS NOT NULL DROP TABLE core.customers;
GO
CREATE TABLE core.customers (  -- 客户主表：company_id 隔离 + row_version 乐观锁 + deleted_at 软删除
    id             CHAR(26)       NOT NULL,
    company_id     CHAR(26)       NOT NULL,
    code           VARCHAR(50)    NOT NULL,
    name           NVARCHAR(200)  NOT NULL,
    short_name     NVARCHAR(100)  NULL,
    tax_no         VARCHAR(32)    NULL,        -- 纳税人识别号
    owner_user_id  CHAR(26)       NULL,        -- 归属销售（防抢单的数据权限锚点）
    status         VARCHAR(20)    NOT NULL CONSTRAINT DF_customers_status DEFAULT 'active',
    settle_type    VARCHAR(30)    NULL,
    address        NVARCHAR(500)  NULL,
    bl_address     NVARCHAR(500)  NULL,        -- 提单显示地址，可与办公地址不同
    country_code   CHAR(2)        NULL,
    remark         NVARCHAR(1000) NULL,
    created_at     DATETIME2(3)   NOT NULL CONSTRAINT DF_customers_created DEFAULT SYSUTCDATETIME(),
    created_by     CHAR(26)       NULL,
    updated_at     DATETIME2(3)   NULL,
    updated_by     CHAR(26)       NULL,
    deleted_at     DATETIME2(3)   NULL,
    deleted_by     CHAR(26)       NULL,
    row_version    ROWVERSION     NOT NULL,
    CONSTRAINT PK_customers PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_customers_owner FOREIGN KEY (owner_user_id) REFERENCES core.users(id),
    CONSTRAINT CK_customers_status CHECK (status IN ('potential','active','blacklist')),
    CONSTRAINT CK_customers_country CHECK (country_code IS NULL OR country_code LIKE '[A-Z][A-Z]')
);
GO
CREATE UNIQUE NONCLUSTERED INDEX UX_customers_code
    ON core.customers (company_id, code) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_customers_name
    ON core.customers (company_id, name) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_customers_owner
    ON core.customers (company_id, owner_user_id, status) WHERE deleted_at IS NULL;
GO

/* ---------------------------------------------------------------- 2.2 客户联系人 */
IF OBJECT_ID(N'core.customer_contacts', N'U') IS NOT NULL DROP TABLE core.customer_contacts;
GO
CREATE TABLE core.customer_contacts (
    id           CHAR(26)       NOT NULL,
    company_id   CHAR(26)       NOT NULL,
    customer_id  CHAR(26)       NOT NULL,
    name         NVARCHAR(100)  NOT NULL,
    role_type    VARCHAR(20)    NOT NULL,
    mobile_enc   NVARCHAR(MAX)  NULL,   -- ★ 信封密文：手机号属个人敏感信息
    email_enc    NVARCHAR(MAX)  NULL,   -- ★ 信封密文
    mobile_bidx  BINARY(32)     NULL,   -- ★ 盲索引：HMAC-SHA256(手机号) 截断，用于等值查询
    /* ★ 加密所用密钥标识，独立成列而非藏在信封 JSON 里。
     * 三个理由：
     *   ① 密钥轮换时必须能「按 kid 批量找出待重加密的行」，
     *      靠 LIKE '%"kid":"xxx"%' 全表扫描不可接受；
     *   ② 可建外键到 sec.crypto_keys，密钥被销毁时由 FK 阻止误删；
     *   ③ 避免用 CHARINDEX 解析 JSON —— 那依赖序列化格式
     *      （带空格就取不到），是脆弱实现。 */
    mobile_kid   VARCHAR(64)    NULL,
    email_kid    VARCHAR(64)    NULL,
    is_default   BIT            NOT NULL CONSTRAINT DF_cc_default DEFAULT 0,
    created_at   DATETIME2(3)   NOT NULL CONSTRAINT DF_cc_created DEFAULT SYSUTCDATETIME(),
    created_by   CHAR(26)       NULL,
    updated_at   DATETIME2(3)   NULL,
    updated_by   CHAR(26)       NULL,
    deleted_at   DATETIME2(3)   NULL,
    deleted_by   CHAR(26)       NULL,
    row_version  ROWVERSION     NOT NULL,
    CONSTRAINT PK_customer_contacts PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_cc_customer FOREIGN KEY (customer_id) REFERENCES core.customers(id) ON DELETE CASCADE,
    /* ★ 指向 sec.crypto_keys 的两个外键不在此声明：sec.crypto_keys 在 §8 才定义，
     *   建表时目标表尚不存在会报错。改由 §8.5 用 ALTER TABLE 补齐。 */
    CONSTRAINT CK_cc_role CHECK (role_type IN ('consignee','notify','settle','sales','other')),
    /* 密文与密钥标识必须成对出现，避免「有密文但不知用哪把密钥」。
     * ★ SQL Server 没有布尔类型，不能写 (a IS NULL) = (b IS NULL) ——
     *   实测报 Msg 102 "Incorrect syntax near '='"。
     *   必须展开成 OR/AND 的显式逻辑。 */
    CONSTRAINT CK_cc_mobile_pair CHECK (
        (mobile_enc IS NULL     AND mobile_kid IS NULL) OR
        (mobile_enc IS NOT NULL AND mobile_kid IS NOT NULL)),
    CONSTRAINT CK_cc_email_pair CHECK (
        (email_enc  IS NULL     AND email_kid  IS NULL) OR
        (email_enc  IS NOT NULL AND email_kid  IS NOT NULL))
);
GO
CREATE NONCLUSTERED INDEX IX_cc_customer ON core.customer_contacts (customer_id, role_type) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_cc_mobile_bidx ON core.customer_contacts (company_id, mobile_bidx) WHERE deleted_at IS NULL;
/* ★ 密钥轮换用：按 kid 批量圈定待重加密行 */
CREATE NONCLUSTERED INDEX IX_cc_mobile_kid ON core.customer_contacts (mobile_kid) WHERE mobile_kid IS NOT NULL;
CREATE NONCLUSTERED INDEX IX_cc_email_kid  ON core.customer_contacts (email_kid)  WHERE email_kid  IS NOT NULL;
GO

/* ---------------------------------------------------------------- 2.3 客户合同 */
IF OBJECT_ID(N'core.customer_contracts', N'U') IS NOT NULL DROP TABLE core.customer_contracts;
GO
CREATE TABLE core.customer_contracts (
    id             CHAR(26)       NOT NULL,
    company_id     CHAR(26)       NOT NULL,
    customer_id    CHAR(26)       NOT NULL,
    contract_no    VARCHAR(64)    NOT NULL,
    start_date     DATE           NULL,
    end_date       DATE           NULL,     -- 合同到期提醒扫描基准
    attachment_id  CHAR(26)       NULL,
    status         VARCHAR(20)    NOT NULL CONSTRAINT DF_contract_status DEFAULT 'active',
    remark         NVARCHAR(1000) NULL,
    created_at     DATETIME2(3)   NOT NULL CONSTRAINT DF_contract_created DEFAULT SYSUTCDATETIME(),
    created_by     CHAR(26)       NULL,
    updated_at     DATETIME2(3)   NULL,
    updated_by     CHAR(26)       NULL,
    deleted_at     DATETIME2(3)   NULL,
    deleted_by     CHAR(26)       NULL,
    row_version    ROWVERSION     NOT NULL,
    CONSTRAINT PK_customer_contracts PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_contract_customer FOREIGN KEY (customer_id) REFERENCES core.customers(id) ON DELETE CASCADE,
    CONSTRAINT CK_contract_status CHECK (status IN ('active','expired','terminated')),
    CONSTRAINT CK_contract_dates  CHECK (start_date IS NULL OR end_date IS NULL OR end_date >= start_date)
);
GO
CREATE UNIQUE NONCLUSTERED INDEX UX_contract_no
    ON core.customer_contracts (company_id, contract_no) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_contract_expiry
    ON core.customer_contracts (company_id, end_date, status) WHERE deleted_at IS NULL;
GO

/* ==========================================================================
 * §3 流程定义域（模板 → 版本 → 节点 → 边）
 * --------------------------------------------------------------------------
 * 【为什么模板要拆成四张表而不是一张 JSON】
 *   - templates        模板主体（编码/名称/业务类型/当前生效版本）
 *   - template_versions 版本头（版本号/发布策略/graph_json 快照）
 *   - template_nodes   节点定义（排期锚点/工期/SLA/指派/提醒）
 *   - template_edges   边定义（流转条件/优先级）
 *   拆表理由：①「哪些节点用了 MSDS 字段」这类跨节点查询需要可索引的结构；
 *   ② 版本间 diff 需要行级对比；③ 图校验器需要按 anchor_type 筛倒排节点。
 *   而 graph_json 是发布瞬间的整图快照，实例化时零 JOIN 直读，
 *   两者是「编辑态事实来源」与「运行态快照」的关系，不是冗余。
 * ========================================================================== */

/* ---------------------------------------------------------------- 3.1 流程模板 */
IF OBJECT_ID(N'core.templates', N'U') IS NOT NULL DROP TABLE core.templates;
GO
CREATE TABLE core.templates (
    id                  CHAR(26)       NOT NULL,
    company_id          CHAR(26)       NOT NULL,
    code                VARCHAR(64)    NOT NULL,
    name                NVARCHAR(200)  NOT NULL,
    biz_type            VARCHAR(30)    NOT NULL,
    scope               VARCHAR(20)    NOT NULL CONSTRAINT DF_tpl_scope DEFAULT 'global',
    customer_id         CHAR(26)       NULL,     -- scope='customer' 时指向客户
    icon                VARCHAR(200)   NULL,
    color               VARCHAR(20)    NULL,
    description         NVARCHAR(1000) NULL,
    current_version_id  CHAR(26)       NULL,     -- 冗余：当前生效版本，列表展示免 JOIN
    status              VARCHAR(20)    NOT NULL CONSTRAINT DF_tpl_status DEFAULT 'draft',
    is_built_in         BIT            NOT NULL CONSTRAINT DF_tpl_builtin DEFAULT 0,
    created_at          DATETIME2(3)   NOT NULL CONSTRAINT DF_tpl_created DEFAULT SYSUTCDATETIME(),
    created_by          CHAR(26)       NULL,
    updated_at          DATETIME2(3)   NULL,
    updated_by          CHAR(26)       NULL,
    deleted_at          DATETIME2(3)   NULL,
    deleted_by          CHAR(26)       NULL,
    row_version         ROWVERSION     NOT NULL,
    CONSTRAINT PK_templates PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_tpl_customer FOREIGN KEY (customer_id) REFERENCES core.customers(id),
    CONSTRAINT CK_tpl_biztype CHECK (biz_type IN (
        'sea_export_fcl','sea_export_lcl','sea_import','air_export','air_import','domestic','danger')),
    CONSTRAINT CK_tpl_scope   CHECK (scope IN ('global','customer')),
    CONSTRAINT CK_tpl_status  CHECK (status IN ('draft','published','archived')),
    CONSTRAINT CK_tpl_color   CHECK (color IS NULL OR color LIKE '#[0-9A-Fa-f][0-9A-Fa-f][0-9A-Fa-f][0-9A-Fa-f][0-9A-Fa-f][0-9A-Fa-f]'),
    /* scope=global 必须无客户；scope=customer 必须有客户 —— 消除「半吊子」行 */
    CONSTRAINT CK_tpl_scope_customer CHECK (
        (scope = 'global'   AND customer_id IS NULL) OR
        (scope = 'customer' AND customer_id IS NOT NULL))
);
GO
CREATE UNIQUE NONCLUSTERED INDEX UX_templates_code
    ON core.templates (company_id, code) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_templates_biz
    ON core.templates (company_id, biz_type, status) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_templates_scope
    ON core.templates (company_id, scope, customer_id) WHERE deleted_at IS NULL;
GO

/* ---------------------------------------------------------------- 3.2 模板版本 */
IF OBJECT_ID(N'core.template_versions', N'U') IS NOT NULL DROP TABLE core.template_versions;
GO
CREATE TABLE core.template_versions (
    id                     CHAR(26)      NOT NULL,
    company_id             CHAR(26)      NOT NULL,
    template_id            CHAR(26)      NOT NULL,
    version_no             INT           NOT NULL,
    change_note            NVARCHAR(1000) NULL,
    status                 VARCHAR(20)   NOT NULL CONSTRAINT DF_tv_status DEFAULT 'draft',
    /* 发布时整图快照 {nodes:[...], edges:[...], fields:{...}}。
     * 实例化时直接读它，零 JOIN；模板后续改版不影响在途单。 */
    graph_json             NVARCHAR(MAX) NOT NULL,
    published_at           DATETIME2(3)  NULL,
    published_by           CHAR(26)      NULL,
    effective_at           DATETIME2(3)  NULL,   -- 支持定时生效
    expired_at             DATETIME2(3)  NULL,
    publish_strategy       VARCHAR(20)   NOT NULL CONSTRAINT DF_tv_pub DEFAULT 'new_only',
    deleted_node_strategy  VARCHAR(20)   NOT NULL CONSTRAINT DF_tv_delnode DEFAULT 'keep_running',
    created_at             DATETIME2(3)  NOT NULL CONSTRAINT DF_tv_created DEFAULT SYSUTCDATETIME(),
    created_by             CHAR(26)      NULL,
    updated_at             DATETIME2(3)  NULL,
    updated_by             CHAR(26)      NULL,
    deleted_at             DATETIME2(3)  NULL,
    deleted_by             CHAR(26)      NULL,
    row_version            ROWVERSION    NOT NULL,
    CONSTRAINT PK_template_versions PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_tv_template FOREIGN KEY (template_id) REFERENCES core.templates(id) ON DELETE CASCADE,
    CONSTRAINT CK_tv_status CHECK (status IN ('draft','published','deprecated')),
    CONSTRAINT CK_tv_pub    CHECK (publish_strategy IN ('new_only','all_immediate')),
    CONSTRAINT CK_tv_delnode CHECK (deleted_node_strategy IN ('keep_running','block_publish')),
    CONSTRAINT CK_tv_ver    CHECK (version_no >= 1),
    CONSTRAINT CK_tv_window CHECK (effective_at IS NULL OR expired_at IS NULL OR expired_at > effective_at)
);
GO
CREATE UNIQUE NONCLUSTERED INDEX UX_tv_no
    ON core.template_versions (template_id, version_no) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_tv_status
    ON core.template_versions (company_id, template_id, status) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_tv_effective
    ON core.template_versions (company_id, status, effective_at) WHERE deleted_at IS NULL;
GO

/* ---------------------------------------------------------------- 3.3 模板节点 */
IF OBJECT_ID(N'core.template_nodes', N'U') IS NOT NULL DROP TABLE core.template_nodes;
GO
CREATE TABLE core.template_nodes (
    id                        CHAR(26)       NOT NULL,
    company_id                CHAR(26)       NOT NULL,
    version_id                CHAR(26)       NOT NULL,
    node_key                  VARCHAR(64)    NOT NULL,  -- 版本内唯一，如 recv_dg_docs
    name                      NVARCHAR(200)  NOT NULL,
    node_type                 VARCHAR(20)    NOT NULL CONSTRAINT DF_tn_type DEFAULT 'task',

    /* ---- 排期（核心）----
     * plannedEndAt = plannedStartAt + planned_duration_minutes
     * plannedStartAt = 锚点时刻 + offset_value（可为负 = 倒排）
     * sla_minutes 只作考核，不参与计划时间推算。 */
    anchor_type               VARCHAR(20)    NOT NULL CONSTRAINT DF_tn_anchor DEFAULT 'prev_node_done',
    anchor_field_scope        VARCHAR(20)    NOT NULL CONSTRAINT DF_tn_afscope DEFAULT 'instance',
    anchor_field_key          VARCHAR(64)    NULL,   -- etd / si_cutoff / vgm_cutoff / sailing_date
    anchor_source_node_key    VARCHAR(64)    NULL,   -- anchor_field_scope='node' 时来源节点
    offset_value              INT            NOT NULL CONSTRAINT DF_tn_offset DEFAULT 0,
    offset_unit               VARCHAR(20)    NOT NULL CONSTRAINT DF_tn_offunit DEFAULT 'hours',
    planned_duration_minutes  INT            NULL,
    sla_minutes               INT            NULL,
    overdue_tolerance_minutes INT            NOT NULL CONSTRAINT DF_tn_tol DEFAULT 0,
    work_calendar_id          CHAR(26)       NULL,   -- NULL = 按自然时间 24×7 直算

    /* ---- 指派 ---- */
    assignee_type             VARCHAR(20)    NOT NULL CONSTRAINT DF_tn_asgtype DEFAULT 'none',
    assignee_user_id          CHAR(26)       NULL,
    assignee_role_id          CHAR(26)       NULL,
    assignee_dept_id          CHAR(26)       NULL,
    assignee_expr             NVARCHAR(MAX)  NULL,   -- expr 模式的 AST JSON（禁 eval）
    claim_required            BIT            NOT NULL CONSTRAINT DF_tn_claim DEFAULT 0,

    /* ---- 审批 ---- */
    approval_required         BIT            NOT NULL CONSTRAINT DF_tn_appr DEFAULT 0,
    approval_role_id          CHAR(26)       NULL,
    approval_levels_json      NVARCHAR(MAX)  NULL,   -- [{level, roleId, userId}]

    /* ---- 提醒 ---- */
    reminder_enabled          BIT            NOT NULL CONSTRAINT DF_tn_remind DEFAULT 1,
    reminder_rule_id          CHAR(26)       NULL,

    /* ---- 条件与表单 ---- */
    skip_condition_json       NVARCHAR(MAX)  NULL,
    form_schema_json          NVARCHAR(MAX)  NULL,

    /* ---- 展示 ---- */
    sort_no                   INT            NOT NULL CONSTRAINT DF_tn_sort DEFAULT 0,
    lane                      VARCHAR(50)    NULL,
    pos_x                     INT            NULL,
    pos_y                     INT            NULL,

    created_at                DATETIME2(3)   NOT NULL CONSTRAINT DF_tn_created DEFAULT SYSUTCDATETIME(),
    created_by                CHAR(26)       NULL,
    updated_at                DATETIME2(3)   NULL,
    updated_by                CHAR(26)       NULL,
    deleted_at                DATETIME2(3)   NULL,
    deleted_by                CHAR(26)       NULL,
    row_version               ROWVERSION     NOT NULL,
    CONSTRAINT PK_template_nodes PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_tn_version  FOREIGN KEY (version_id) REFERENCES core.template_versions(id) ON DELETE CASCADE,
    CONSTRAINT FK_tn_user     FOREIGN KEY (assignee_user_id) REFERENCES core.users(id),
    CONSTRAINT FK_tn_role     FOREIGN KEY (assignee_role_id) REFERENCES core.roles(id),
    CONSTRAINT FK_tn_dept     FOREIGN KEY (assignee_dept_id) REFERENCES core.departments(id),
    CONSTRAINT CK_tn_type     CHECK (node_type IN ('start','task','approval','branch','parallel','subprocess','end')),
    CONSTRAINT CK_tn_anchor   CHECK (anchor_type IN ('order_created','prev_node_done','field_date')),
    CONSTRAINT CK_tn_afscope  CHECK (anchor_field_scope IN ('instance','node')),
    CONSTRAINT CK_tn_offunit  CHECK (offset_unit IN ('minutes','hours','days','workdays')),
    CONSTRAINT CK_tn_asgtype  CHECK (assignee_type IN ('none','user','role','dept','owner','customer','expr')),
    CONSTRAINT CK_tn_duration CHECK (planned_duration_minutes IS NULL OR planned_duration_minutes >= 0),
    CONSTRAINT CK_tn_sla      CHECK (sla_minutes IS NULL OR sla_minutes >= 0),
    CONSTRAINT CK_tn_tol      CHECK (overdue_tolerance_minutes >= 0),
    /* 锚点自洽：field_date 必须给出字段来源；node 域必须给出来源节点 */
    CONSTRAINT CK_tn_anchor_field CHECK (
        anchor_type <> 'field_date' OR (
            anchor_field_key IS NOT NULL AND (
                (anchor_field_scope = 'instance' AND anchor_source_node_key IS NULL) OR
                (anchor_field_scope = 'node'     AND anchor_source_node_key IS NOT NULL)))),
    /* 指派自洽：指定用户必须给出 user_id，指定角色必须给出 role_id */
    CONSTRAINT CK_tn_assignee CHECK (
        (assignee_type <> 'user' OR assignee_user_id IS NOT NULL) AND
        (assignee_type <> 'role' OR assignee_role_id IS NOT NULL) AND
        (assignee_type <> 'dept' OR assignee_dept_id IS NOT NULL) AND
        (assignee_type <> 'expr' OR assignee_expr    IS NOT NULL)),
    /* 审批自洽：要求审批就必须给出审批角色 */
    CONSTRAINT CK_tn_approval CHECK (approval_required = 0 OR approval_role_id IS NOT NULL)
);
GO
CREATE UNIQUE NONCLUSTERED INDEX UX_tn_key
    ON core.template_nodes (version_id, node_key) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_tn_order
    ON core.template_nodes (company_id, version_id, sort_no) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_tn_anchor
    ON core.template_nodes (version_id, anchor_type) WHERE deleted_at IS NULL;  -- 图校验器筛倒排节点
GO

/* ---------------------------------------------------------------- 3.4 模板边 */
IF OBJECT_ID(N'core.template_edges', N'U') IS NOT NULL DROP TABLE core.template_edges;
GO
CREATE TABLE core.template_edges (
    id              CHAR(26)       NOT NULL,
    company_id      CHAR(26)       NOT NULL,
    version_id      CHAR(26)       NOT NULL,
    from_node_key   VARCHAR(64)    NOT NULL,
    to_node_key     VARCHAR(64)    NOT NULL,
    edge_type       VARCHAR(20)    NOT NULL CONSTRAINT DF_te_type DEFAULT 'default',
    condition_json  NVARCHAR(MAX)  NULL,   -- 条件表达式 AST（白名单算子，禁 eval）
    priority        INT            NOT NULL CONSTRAINT DF_te_prio DEFAULT 0,  -- branch 多出边求值顺序
    label           NVARCHAR(100)  NULL,
    created_at      DATETIME2(3)   NOT NULL CONSTRAINT DF_te_created DEFAULT SYSUTCDATETIME(),
    created_by      CHAR(26)       NULL,
    updated_at      DATETIME2(3)   NULL,
    updated_by      CHAR(26)       NULL,
    deleted_at      DATETIME2(3)   NULL,
    deleted_by      CHAR(26)       NULL,
    row_version     ROWVERSION     NOT NULL,
    CONSTRAINT PK_template_edges PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_te_version FOREIGN KEY (version_id) REFERENCES core.template_versions(id) ON DELETE CASCADE,
    CONSTRAINT CK_te_type  CHECK (edge_type IN ('default','conditional','loop')),
    CONSTRAINT CK_te_noself CHECK (from_node_key <> to_node_key),
    CONSTRAINT CK_te_cond  CHECK (edge_type <> 'conditional' OR condition_json IS NOT NULL)
);
GO
CREATE NONCLUSTERED INDEX IX_te_from
    ON core.template_edges (company_id, version_id, from_node_key, priority) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_te_to
    ON core.template_edges (company_id, version_id, to_node_key) WHERE deleted_at IS NULL;
GO

/* ---------------------------------------------------------------- 3.5 工作日历（不预置数据） */
IF OBJECT_ID(N'core.work_calendars', N'U') IS NOT NULL DROP TABLE core.work_calendars;
GO
CREATE TABLE core.work_calendars (
    id             CHAR(26)       NOT NULL,
    company_id     CHAR(26)       NOT NULL,
    name           NVARCHAR(100)  NOT NULL,
    /* 每周工作日，如 [1,2,3,4,5,6]（周一=1）。★ 无 DEFAULT：必须显式配置。 */
    workdays_json  NVARCHAR(MAX)  NOT NULL,
    work_start     TIME(0)        NOT NULL,   -- ★ 无 DEFAULT
    work_end       TIME(0)        NOT NULL,   -- ★ 无 DEFAULT
    timezone       VARCHAR(64)    NOT NULL CONSTRAINT DF_wc_tz DEFAULT 'Asia/Shanghai',
    created_at     DATETIME2(3)   NOT NULL CONSTRAINT DF_wc_created DEFAULT SYSUTCDATETIME(),
    created_by     CHAR(26)       NULL,
    updated_at     DATETIME2(3)   NULL,
    updated_by     CHAR(26)       NULL,
    deleted_at     DATETIME2(3)   NULL,
    deleted_by     CHAR(26)       NULL,
    row_version    ROWVERSION     NOT NULL,
    CONSTRAINT PK_work_calendars PRIMARY KEY CLUSTERED (id),
    CONSTRAINT CK_wc_time CHECK (work_end > work_start)
);
GO

/* ---------------------------------------------------------------- 3.6 工作日历例外（法定节假日/调休补班） */
IF OBJECT_ID(N'core.work_calendar_exceptions', N'U') IS NOT NULL DROP TABLE core.work_calendar_exceptions;
GO
CREATE TABLE core.work_calendar_exceptions (
    id           CHAR(26)      NOT NULL,
    company_id   CHAR(26)      NOT NULL,
    calendar_id  CHAR(26)      NOT NULL,
    the_date     DATE          NOT NULL,
    is_workday   BIT           NOT NULL,   -- 0=节假日休 / 1=调休补班
    remark       NVARCHAR(200) NULL,
    created_at   DATETIME2(3)  NOT NULL CONSTRAINT DF_wce_created DEFAULT SYSUTCDATETIME(),
    created_by   CHAR(26)      NULL,
    CONSTRAINT PK_work_calendar_exceptions PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_wce_calendar FOREIGN KEY (calendar_id) REFERENCES core.work_calendars(id) ON DELETE CASCADE
);
GO
CREATE UNIQUE NONCLUSTERED INDEX UX_wce_date
    ON core.work_calendar_exceptions (calendar_id, the_date);
GO

/* ==========================================================================
 * §4 流程运行域（订单即流程实例）
 * --------------------------------------------------------------------------
 * ★ 核心设计决策：不存在 sea_export / air_export 等分业务订单表。
 *   所有业务类型共用 process_instances + instance_nodes，
 *   差异由模板定义承载。这样「跨业务类型的统一待办与提醒」才成立。
 * ========================================================================== */

/* ---------------------------------------------------------------- 4.1 流程实例（= 订单） */
IF OBJECT_ID(N'core.process_instances', N'U') IS NOT NULL DROP TABLE core.process_instances;
GO
CREATE TABLE core.process_instances (
    id                      CHAR(26)       NOT NULL,
    company_id              CHAR(26)       NOT NULL,
    instance_no             VARCHAR(64)    NOT NULL,   -- 对外业务单号
    parent_id               CHAR(26)       NULL,       -- 拼箱主票/子票父子关系
    template_id             CHAR(26)       NOT NULL,
    template_version_id     CHAR(26)       NOT NULL,   -- ★ 锁定实例化时的版本，模板改版不影响在途单
    biz_type                VARCHAR(30)    NOT NULL,   -- 冗余自模板，便于按业务类型统计
    title                   NVARCHAR(300)  NOT NULL,
    customer_id             CHAR(26)       NULL,
    customer_name           NVARCHAR(200)  NULL,       -- 冗余快照：客户改名后历史单据不变
    contact_id              CHAR(26)       NULL,
    owner_user_id           CHAR(26)       NULL,       -- 订单负责人
    dept_id                 CHAR(26)       NULL,
    status                  VARCHAR(20)    NOT NULL CONSTRAINT DF_pi_status DEFAULT 'draft',

    /* ---- 排期锚点与业务关键日期 ---- */
    start_at                DATETIME2(3)   NULL,       -- 排期锚点「开始日期」
    etd                     DATETIME2(3)   NULL,       -- 预计离港
    eta                     DATETIME2(3)   NULL,       -- 预计到港
    si_cutoff               DATETIME2(3)   NULL,       -- 截单/截补料
    vgm_cutoff              DATETIME2(3)   NULL,       -- VGM 截止
    sailing_date            DATETIME2(3)   NULL,       -- 船期（空运复用为航班日期）

    /* ---- 运输信息（空运：vessel/voyage 复用为航班号/航次）---- */
    pol_port_id             CHAR(26)       NULL,
    pod_port_id             CHAR(26)       NULL,
    carrier_id              CHAR(26)       NULL,
    vessel                  NVARCHAR(100)  NULL,
    voyage                  NVARCHAR(50)   NULL,
    mbl_no                  VARCHAR(64)    NULL,       -- 主提单号
    hbl_no                  VARCHAR(64)    NULL,       -- 货代提单号
    container_info_json     NVARCHAR(MAX)  NULL,       -- [{containerNo,sealNo,containerType,qty,gw,vgm}]
    cargo_desc              NVARCHAR(1000) NULL,
    packages                INT            NULL,
    gross_weight_kg         DECIMAL(18,3)  NULL,       -- ★ DECIMAL 而非 FLOAT，避免累加误差
    volume_cbm              DECIMAL(18,3)  NULL,
    is_dangerous            BIT            NOT NULL CONSTRAINT DF_pi_dg DEFAULT 0,  -- 驱动分支

    /* ---- 运行时状态 ---- */
    current_node_keys_json  NVARCHAR(MAX)  NULL,       -- 当前活动节点 key 数组
    started_at              DATETIME2(3)   NULL,
    completed_at            DATETIME2(3)   NULL,
    archived_at             DATETIME2(3)   NULL,
    terminated_reason       NVARCHAR(500)  NULL,

    created_at              DATETIME2(3)   NOT NULL CONSTRAINT DF_pi_created DEFAULT SYSUTCDATETIME(),
    created_by              CHAR(26)       NULL,
    updated_at              DATETIME2(3)   NULL,
    updated_by              CHAR(26)       NULL,
    deleted_at              DATETIME2(3)   NULL,
    deleted_by              CHAR(26)       NULL,
    row_version             ROWVERSION     NOT NULL,
    CONSTRAINT PK_process_instances PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_pi_parent   FOREIGN KEY (parent_id)           REFERENCES core.process_instances(id),
    CONSTRAINT FK_pi_template FOREIGN KEY (template_id)         REFERENCES core.templates(id),
    CONSTRAINT FK_pi_version  FOREIGN KEY (template_version_id) REFERENCES core.template_versions(id),
    CONSTRAINT FK_pi_customer FOREIGN KEY (customer_id)         REFERENCES core.customers(id),
    CONSTRAINT FK_pi_owner    FOREIGN KEY (owner_user_id)       REFERENCES core.users(id),
    CONSTRAINT FK_pi_dept     FOREIGN KEY (dept_id)             REFERENCES core.departments(id),
    CONSTRAINT CK_pi_status   CHECK (status IN ('draft','running','suspended','completed','terminated','archived')),
    CONSTRAINT CK_pi_biztype  CHECK (biz_type IN (
        'sea_export_fcl','sea_export_lcl','sea_import','air_export','air_import','domestic','danger')),
    CONSTRAINT CK_pi_packages CHECK (packages IS NULL OR packages >= 0),
    CONSTRAINT CK_pi_weight   CHECK (gross_weight_kg IS NULL OR gross_weight_kg >= 0),
    CONSTRAINT CK_pi_volume   CHECK (volume_cbm IS NULL OR volume_cbm >= 0),
    CONSTRAINT CK_pi_noself   CHECK (parent_id IS NULL OR parent_id <> id),
    CONSTRAINT CK_pi_window   CHECK (etd IS NULL OR eta IS NULL OR eta >= etd),
    /* 状态与时间戳自洽：已完成必须有完成时间 */
    CONSTRAINT CK_pi_completed CHECK (status <> 'completed' OR completed_at IS NOT NULL)
);
GO
CREATE UNIQUE NONCLUSTERED INDEX UX_pi_no
    ON core.process_instances (company_id, instance_no) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_pi_status_start
    ON core.process_instances (company_id, status, start_at) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_pi_customer
    ON core.process_instances (company_id, customer_id, status) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_pi_owner
    ON core.process_instances (company_id, owner_user_id, status) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_pi_biz
    ON core.process_instances (company_id, biz_type, status) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_pi_dangerous
    ON core.process_instances (company_id, is_dangerous, status) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_pi_mbl ON core.process_instances (company_id, mbl_no) WHERE deleted_at IS NULL AND mbl_no IS NOT NULL;
GO

/* ---------------------------------------------------------------- 4.2 实例节点（运行态） */
IF OBJECT_ID(N'core.instance_nodes', N'U') IS NOT NULL DROP TABLE core.instance_nodes;
GO
CREATE TABLE core.instance_nodes (
    id                       CHAR(26)       NOT NULL,
    company_id               CHAR(26)       NOT NULL,
    instance_id              CHAR(26)       NOT NULL,
    node_key                 VARCHAR(64)    NOT NULL,
    template_node_id         CHAR(26)       NULL,   -- 溯源用；模板被新版改掉后仍可空
    name                     NVARCHAR(200)  NOT NULL,  -- 冗余快照
    node_type                VARCHAR(20)    NOT NULL,
    status                   VARCHAR(20)    NOT NULL CONSTRAINT DF_in_status DEFAULT 'pending',

    /* ---- 计划与实际 ---- */
    planned_start_at         DATETIME2(3)   NULL,
    planned_end_at           DATETIME2(3)   NULL,   -- ★ SLA 截止时间，提醒判定基准
    actual_start_at          DATETIME2(3)   NULL,
    actual_end_at            DATETIME2(3)   NULL,
    completed_at             DATETIME2(3)   NULL,
    planned_duration_minutes INT            NULL,   -- 实例化时自 TemplateNode 快照
    sla_minutes              INT            NULL,   -- ★ 只作考核，不参与计划推算
    late_minutes             INT            NULL,   -- actual_end_at − planned_end_at，★ 可为负（提前完成）
    sla_breached             BIT            NULL,

    /* ---- 排期可解释性快照（回答「这个时间怎么算出来的」）---- */
    planned_anchor_type      VARCHAR(20)    NULL,
    planned_anchor_at        DATETIME2(3)   NULL,
    planned_anchor_field_key VARCHAR(64)    NULL,

    /* ---- 人工锁定 ---- */
    planned_locked           BIT            NOT NULL CONSTRAINT DF_in_locked DEFAULT 0,
    locked_by                CHAR(26)       NULL,
    locked_at                DATETIME2(3)   NULL,

    /* ---- 责任人 ---- */
    assignee_user_id         CHAR(26)       NULL,
    assignee_role_id         CHAR(26)       NULL,
    assignee_dept_id         CHAR(26)       NULL,
    claimed_at               DATETIME2(3)   NULL,

    /* ---- 提醒与延后 ---- */
    reminder_enabled         BIT            NOT NULL CONSTRAINT DF_in_remind DEFAULT 1,
    reminder_rule_id         CHAR(26)       NULL,
    snooze_until             DATETIME2(3)   NULL,
    snooze_count             INT            NOT NULL CONSTRAINT DF_in_snooze DEFAULT 0,

    /* ---- 数据与流程 ---- */
    fields_json              NVARCHAR(MAX)  NULL,   -- 节点级动态字段值（主存储）
    blocked_reason           NVARCHAR(500)  NULL,
    reject_reason            NVARCHAR(500)  NULL,
    sort_no                  INT            NOT NULL CONSTRAINT DF_in_sort DEFAULT 0,
    seq                      INT            NOT NULL CONSTRAINT DF_in_seq DEFAULT 0,  -- 同一节点多次执行递增

    work_calendar_id         CHAR(26)       NULL,   -- 实例化时自 TemplateNode 快照

    created_at               DATETIME2(3)   NOT NULL CONSTRAINT DF_in_created DEFAULT SYSUTCDATETIME(),
    created_by               CHAR(26)       NULL,
    updated_at               DATETIME2(3)   NULL,
    updated_by               CHAR(26)       NULL,
    deleted_at               DATETIME2(3)   NULL,
    deleted_by               CHAR(26)       NULL,
    row_version              ROWVERSION     NOT NULL,
    CONSTRAINT PK_instance_nodes PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_in_instance FOREIGN KEY (instance_id)      REFERENCES core.process_instances(id) ON DELETE CASCADE,
    CONSTRAINT FK_in_tplnode  FOREIGN KEY (template_node_id) REFERENCES core.template_nodes(id),
    CONSTRAINT FK_in_user     FOREIGN KEY (assignee_user_id) REFERENCES core.users(id),
    CONSTRAINT FK_in_role     FOREIGN KEY (assignee_role_id) REFERENCES core.roles(id),
    CONSTRAINT FK_in_dept     FOREIGN KEY (assignee_dept_id) REFERENCES core.departments(id),
    CONSTRAINT FK_in_calendar FOREIGN KEY (work_calendar_id) REFERENCES core.work_calendars(id) ON DELETE SET NULL,
    CONSTRAINT CK_in_status   CHECK (status IN ('pending','waiting','running','done','skipped','overdue','terminated')),
    CONSTRAINT CK_in_type     CHECK (node_type IN ('start','task','approval','branch','parallel','subprocess','end')),
    CONSTRAINT CK_in_anchor   CHECK (planned_anchor_type IS NULL OR planned_anchor_type IN ('order_created','prev_node_done','field_date')),
    CONSTRAINT CK_in_snooze   CHECK (snooze_count >= 0),
    CONSTRAINT CK_in_seq      CHECK (seq >= 0),
    /* 锁定自洽：锁定必须记录锁定人与锁定时间 */
    CONSTRAINT CK_in_lock     CHECK (planned_locked = 0 OR (locked_by IS NOT NULL AND locked_at IS NOT NULL)),
    /* 完成自洽：done/skipped 必须有实际完成时间 */
    CONSTRAINT CK_in_done     CHECK (status NOT IN ('done','skipped') OR actual_end_at IS NOT NULL)
);
GO
CREATE UNIQUE NONCLUSTERED INDEX UX_in_key_seq
    ON core.instance_nodes (instance_id, node_key, seq) WHERE deleted_at IS NULL;
/* ★ 提醒扫描主索引（系统最热路径）：扫描 status + planned_end_at 落在窗口内的节点 */
CREATE NONCLUSTERED INDEX IX_in_reminder_scan
    ON core.instance_nodes (company_id, status, planned_end_at)
    INCLUDE (instance_id, node_key, name, assignee_user_id, reminder_rule_id, snooze_until, reminder_enabled)
    WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_in_assignee
    ON core.instance_nodes (company_id, assignee_user_id, status) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_in_instance_sort
    ON core.instance_nodes (company_id, instance_id, sort_no) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_in_snooze
    ON core.instance_nodes (company_id, snooze_until) WHERE deleted_at IS NULL AND snooze_until IS NOT NULL;
CREATE NONCLUSTERED INDEX IX_in_recalc
    ON core.instance_nodes (company_id, planned_locked, status) WHERE deleted_at IS NULL;  -- 级联重算圈定范围
CREATE NONCLUSTERED INDEX IX_in_anchor
    ON core.instance_nodes (company_id, instance_id, planned_anchor_at) WHERE deleted_at IS NULL;  -- 排期对账
GO

/* ---------------------------------------------------------------- 4.3 节点流转历史（只增） */
IF OBJECT_ID(N'log.instance_node_transitions', N'U') IS NOT NULL DROP TABLE log.instance_node_transitions;
GO
CREATE TABLE log.instance_node_transitions (
    id             CHAR(26)       NOT NULL,
    company_id     CHAR(26)       NOT NULL,
    instance_id    CHAR(26)       NOT NULL,
    from_node_key  VARCHAR(64)    NULL,
    to_node_key    VARCHAR(64)    NOT NULL,
    action         VARCHAR(20)    NOT NULL,
    operator_id    CHAR(26)       NULL,
    reason         NVARCHAR(500)  NULL,
    snapshot_json  NVARCHAR(MAX)  NULL,   -- {before:{...}, after:{...}, reason}
    created_at     DATETIME2(3)   NOT NULL CONSTRAINT DF_int_created DEFAULT SYSUTCDATETIME(),
    CONSTRAINT PK_instance_node_transitions PRIMARY KEY CLUSTERED (id),
    /* ★ 故意不设 ON DELETE CASCADE：流转历史是只增审计数据，
     *   删除订单不得连带销毁流转历史。删除被引用记录时由 FK 阻止，
     *   强制走软删除（deleted_at），这正是审计要求。 */
    CONSTRAINT FK_int_instance FOREIGN KEY (instance_id) REFERENCES core.process_instances(id),
    CONSTRAINT CK_int_action CHECK (action IN ('enter','complete','skip','reject','rollback','reassign','reschedule'))
);
GO
CREATE NONCLUSTERED INDEX IX_int_instance
    ON log.instance_node_transitions (company_id, instance_id, created_at);
GO

/* ==========================================================================
 * §5 任务与提醒域
 * ========================================================================== */

/* ---------------------------------------------------------------- 5.1 任务（待办） */
IF OBJECT_ID(N'core.tasks', N'U') IS NOT NULL DROP TABLE core.tasks;
GO
CREATE TABLE core.tasks (
    id               CHAR(26)       NOT NULL,
    company_id       CHAR(26)       NOT NULL,
    task_no          VARCHAR(64)    NULL,
    instance_id      CHAR(26)       NULL,
    instance_node_id CHAR(26)       NULL,
    title            NVARCHAR(300)  NOT NULL,
    task_type        VARCHAR(20)    NOT NULL CONSTRAINT DF_task_type DEFAULT 'node_todo',
    assignee_user_id CHAR(26)       NULL,   -- 为空则待认领
    assignee_role_id CHAR(26)       NULL,
    assignee_dept_id CHAR(26)       NULL,
    creator_user_id  CHAR(26)       NULL,
    status           VARCHAR(20)    NOT NULL CONSTRAINT DF_task_status DEFAULT 'pending',
    priority         VARCHAR(20)    NOT NULL CONSTRAINT DF_task_prio DEFAULT 'normal',
    due_at           DATETIME2(3)   NULL,
    claimed_at       DATETIME2(3)   NULL,
    started_at       DATETIME2(3)   NULL,
    completed_at     DATETIME2(3)   NULL,
    result           NVARCHAR(500)  NULL,
    remark           NVARCHAR(1000) NULL,
    created_at       DATETIME2(3)   NOT NULL CONSTRAINT DF_task_created DEFAULT SYSUTCDATETIME(),
    created_by       CHAR(26)       NULL,
    updated_at       DATETIME2(3)   NULL,
    updated_by       CHAR(26)       NULL,
    deleted_at       DATETIME2(3)   NULL,
    deleted_by       CHAR(26)       NULL,
    row_version      ROWVERSION     NOT NULL,
    CONSTRAINT PK_tasks PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_task_instance FOREIGN KEY (instance_id)      REFERENCES core.process_instances(id) ON DELETE CASCADE,
    CONSTRAINT FK_task_node     FOREIGN KEY (instance_node_id) REFERENCES core.instance_nodes(id),
    CONSTRAINT FK_task_user     FOREIGN KEY (assignee_user_id) REFERENCES core.users(id),
    CONSTRAINT FK_task_role     FOREIGN KEY (assignee_role_id) REFERENCES core.roles(id),
    CONSTRAINT FK_task_creator  FOREIGN KEY (creator_user_id)  REFERENCES core.users(id),
    CONSTRAINT CK_task_type     CHECK (task_type IN ('node_todo','approval','review','manual')),
    CONSTRAINT CK_task_status   CHECK (status IN ('pending','claimed','in_progress','done','rejected','cancelled')),
    CONSTRAINT CK_task_prio     CHECK (priority IN ('low','normal','high','urgent')),
    /* 状态自洽：已认领必须有认领人与认领时间 */
    CONSTRAINT CK_task_claimed  CHECK (status = 'pending' OR (assignee_user_id IS NOT NULL AND claimed_at IS NOT NULL)),
    CONSTRAINT CK_task_done     CHECK (status NOT IN ('done','rejected') OR completed_at IS NOT NULL)
);
GO
/* ★ 「我的待办」主索引（系统第二热路径） */
CREATE NONCLUSTERED INDEX IX_tasks_mine
    ON core.tasks (company_id, assignee_user_id, status, due_at)
    INCLUDE (title, task_type, priority, instance_id, instance_node_id)
    WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_tasks_status ON core.tasks (company_id, status, due_at) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_tasks_node   ON core.tasks (company_id, instance_node_id) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_tasks_role   ON core.tasks (company_id, assignee_role_id, status) WHERE deleted_at IS NULL;
GO

/* ---------------------------------------------------------------- 5.2 提醒规则 */
IF OBJECT_ID(N'core.reminder_rules', N'U') IS NOT NULL DROP TABLE core.reminder_rules;
GO
CREATE TABLE core.reminder_rules (
    id                      CHAR(26)       NOT NULL,
    company_id              CHAR(26)       NOT NULL,
    code                    VARCHAR(64)    NOT NULL,
    name                    NVARCHAR(200)  NOT NULL,
    target_type             VARCHAR(20)    NOT NULL CONSTRAINT DF_rr_target DEFAULT 'node',
    trigger_type            VARCHAR(20)    NOT NULL,
    offset_minutes          INT            NOT NULL CONSTRAINT DF_rr_offset DEFAULT 0,   -- before_due 用负值
    repeat_interval_minutes INT            NOT NULL CONSTRAINT DF_rr_repeat DEFAULT 0,   -- 0 = 不重复
    channels_json           NVARCHAR(MAX)  NOT NULL CONSTRAINT DF_rr_channels DEFAULT N'["system"]',
    recipients_json         NVARCHAR(MAX)  NOT NULL CONSTRAINT DF_rr_recip DEFAULT N'["assignee"]',
    title_template          NVARCHAR(500)  NULL,   -- 支持 ${instanceNo} ${nodeName} 变量
    content_template        NVARCHAR(2000) NULL,
    quiet_hours_json        NVARCHAR(MAX)  NULL,   -- {"from":"HH:mm","to":"HH:mm"}
    max_snooze_count        INT            NOT NULL CONSTRAINT DF_rr_maxsnooze DEFAULT 3,
    snooze_minutes          INT            NOT NULL CONSTRAINT DF_rr_snoozemin DEFAULT 30,
    scope_template_id       CHAR(26)       NULL,   -- 空 = 全局默认
    scope_biz_type          VARCHAR(30)    NULL,
    status                  VARCHAR(20)    NOT NULL CONSTRAINT DF_rr_status DEFAULT 'enabled',
    created_at              DATETIME2(3)   NOT NULL CONSTRAINT DF_rr_created DEFAULT SYSUTCDATETIME(),
    created_by              CHAR(26)       NULL,
    updated_at              DATETIME2(3)   NULL,
    updated_by              CHAR(26)       NULL,
    deleted_at              DATETIME2(3)   NULL,
    deleted_by              CHAR(26)       NULL,
    row_version             ROWVERSION     NOT NULL,
    CONSTRAINT PK_reminder_rules PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_rr_template FOREIGN KEY (scope_template_id) REFERENCES core.templates(id),
    CONSTRAINT CK_rr_target  CHECK (target_type IN ('node','instance','contract')),
    CONSTRAINT CK_rr_trigger CHECK (trigger_type IN ('before_due','on_due','after_due','on_enter','on_complete','on_status')),
    CONSTRAINT CK_rr_status  CHECK (status IN ('enabled','disabled')),
    CONSTRAINT CK_rr_snooze  CHECK (max_snooze_count >= 0 AND snooze_minutes > 0),
    CONSTRAINT CK_rr_repeat  CHECK (repeat_interval_minutes >= 0),
    /* 触发类型与偏移自洽：before_due 必须为负，after_due 必须为正 */
    CONSTRAINT CK_rr_offset_sign CHECK (
        (trigger_type = 'before_due' AND offset_minutes < 0) OR
        (trigger_type = 'after_due'  AND offset_minutes > 0) OR
        (trigger_type NOT IN ('before_due','after_due') AND offset_minutes = 0))
);
GO
CREATE UNIQUE NONCLUSTERED INDEX UX_rr_code
    ON core.reminder_rules (company_id, code) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_rr_scan
    ON core.reminder_rules (company_id, target_type, trigger_type, status) WHERE deleted_at IS NULL;
GO

/* ---------------------------------------------------------------- 5.3 通知日志（只增，★ 幂等设计） */
IF OBJECT_ID(N'log.notification_logs', N'U') IS NOT NULL DROP TABLE log.notification_logs;
GO
CREATE TABLE log.notification_logs (  -- 通知表：idempotency_key 唯一索引 UX_nl_idempotency 保证幂等
    id                  CHAR(26)       NOT NULL,
    company_id          CHAR(26)       NOT NULL,
    rule_id             CHAR(26)       NULL,
    instance_id         CHAR(26)       NOT NULL,
    instance_node_id    CHAR(26)       NOT NULL,
    /* ★★ 幂等键 = SHA-256(ruleId|instanceNodeId|instanceNodeSeq|triggerType|bucket)
     * 唯一约束是「进程重启既不重发也不漏发」的唯一保证：
     * 并发插入冲突 → 判定已处理 → 跳过。 */
    idempotency_key     CHAR(64)       NOT NULL,
    trigger_type        VARCHAR(20)    NOT NULL,
    urgency             VARCHAR(20)    NOT NULL,
    channel             VARCHAR(20)    NOT NULL CONSTRAINT DF_nl_channel DEFAULT 'system',
    status              VARCHAR(20)    NOT NULL CONSTRAINT DF_nl_status DEFAULT 'pending',
    recipient_ids_json  NVARCHAR(MAX)  NULL,
    title               NVARCHAR(300)  NOT NULL,
    message             NVARCHAR(2000) NOT NULL,

    /* ---- 冗余快照：订单改名后历史消息不变 ---- */
    instance_no         VARCHAR(64)    NULL,
    node_name           NVARCHAR(200)  NULL,
    customer_name       NVARCHAR(200)  NULL,
    biz_type            VARCHAR(30)    NULL,

    /* ---- 时间 ---- */
    planned_at          DATETIME2(3)   NULL,   -- = planned_end_at + offset_minutes；★ bucket 由它推导
    sent_at             DATETIME2(3)   NULL,
    read_at             DATETIME2(3)   NULL,

    /* ---- 重试与补偿 ---- */
    retry_count         INT            NOT NULL CONSTRAINT DF_nl_retry DEFAULT 0,
    error_message       NVARCHAR(1000) NULL,
    catch_up            BIT            NOT NULL CONSTRAINT DF_nl_catchup DEFAULT 0,  -- 1 = 重启补偿扫描补发

    /* ★ 去重桶值与桶类型。bucket 一律由业务时间 planned_at 推导，
     *   绝不用 now() 或进程启动时间。 */
    bucket              VARCHAR(32)    NULL,   -- "2026-09-03" / "498123" / "3"
    bucket_kind         VARCHAR(20)    NULL,   -- calendar_day / time_bucket / node_seq

    created_at          DATETIME2(3)   NOT NULL CONSTRAINT DF_nl_created DEFAULT SYSUTCDATETIME(),
    CONSTRAINT PK_notification_logs PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_nl_instance FOREIGN KEY (instance_id)      REFERENCES core.process_instances(id),
    CONSTRAINT FK_nl_node     FOREIGN KEY (instance_node_id) REFERENCES core.instance_nodes(id),
    CONSTRAINT FK_nl_rule     FOREIGN KEY (rule_id)          REFERENCES core.reminder_rules(id),
    CONSTRAINT CK_nl_trigger  CHECK (trigger_type IN ('before_due','on_due','after_due','on_enter','on_complete','on_status')),
    CONSTRAINT CK_nl_urgency  CHECK (urgency IN ('info','upcoming','today','overdue','critical')),
    CONSTRAINT CK_nl_channel  CHECK (channel IN ('system','sms','wechat','email')),
    CONSTRAINT CK_nl_status   CHECK (status IN ('pending','sent','failed','skipped')),
    CONSTRAINT CK_nl_bkind    CHECK (bucket_kind IS NULL OR bucket_kind IN ('calendar_day','time_bucket','node_seq')),
    CONSTRAINT CK_nl_retry    CHECK (retry_count >= 0)
);
GO
/* ★★ 幂等的唯一保证：唯一约束 */
CREATE UNIQUE NONCLUSTERED INDEX UX_nl_idempotency ON log.notification_logs (idempotency_key);
CREATE NONCLUSTERED INDEX IX_nl_pending ON log.notification_logs (company_id, status, planned_at);
CREATE NONCLUSTERED INDEX IX_nl_node    ON log.notification_logs (company_id, instance_node_id, trigger_type);
CREATE NONCLUSTERED INDEX IX_nl_created ON log.notification_logs (company_id, created_at);
CREATE NONCLUSTERED INDEX IX_nl_urgency ON log.notification_logs (company_id, urgency, created_at);
CREATE NONCLUSTERED INDEX IX_nl_debug   ON log.notification_logs (company_id, instance_node_id, trigger_type, bucket_kind);
GO

/* ==========================================================================
 * §6 会话与登录域
 * ========================================================================== */

/* ---------------------------------------------------------------- 6.1 用户会话 */
IF OBJECT_ID(N'core.user_sessions', N'U') IS NOT NULL DROP TABLE core.user_sessions;
GO
CREATE TABLE core.user_sessions (
    id             CHAR(26)      NOT NULL,
    company_id     CHAR(26)      NOT NULL,
    user_id        CHAR(26)      NOT NULL,
    device_id      CHAR(26)      NULL,
    refresh_jti    VARCHAR(64)   NOT NULL,   -- 当前有效 refresh 令牌 JTI，轮换即更新
    refresh_hash   BINARY(32)    NOT NULL,   -- ★ refresh token 的 SHA-256，只存哈希
    previous_jti   VARCHAR(64)   NULL,       -- 上一枚 JTI，用于识别「旧令牌重放」
    ip             VARCHAR(45)   NULL,
    user_agent     NVARCHAR(500) NULL,
    risk_level     VARCHAR(20)   NOT NULL CONSTRAINT DF_us_risk DEFAULT 'low',
    created_at     DATETIME2(3)  NOT NULL CONSTRAINT DF_us_created DEFAULT SYSUTCDATETIME(),
    last_seen_at   DATETIME2(3)  NOT NULL CONSTRAINT DF_us_seen DEFAULT SYSUTCDATETIME(),
    expires_at     DATETIME2(3)  NOT NULL,
    revoked_at     DATETIME2(3)  NULL,
    revoked_reason NVARCHAR(200) NULL,
    CONSTRAINT PK_user_sessions PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_us_user FOREIGN KEY (user_id) REFERENCES core.users(id) ON DELETE CASCADE,
    CONSTRAINT CK_us_risk CHECK (risk_level IN ('low','medium','high')),
    CONSTRAINT CK_us_exp  CHECK (expires_at > created_at)
);
GO
CREATE NONCLUSTERED INDEX IX_us_user    ON core.user_sessions (user_id, revoked_at);
CREATE NONCLUSTERED INDEX IX_us_expires ON core.user_sessions (expires_at);
CREATE NONCLUSTERED INDEX IX_us_jti     ON core.user_sessions (refresh_jti);
GO

/* ---------------------------------------------------------------- 6.2 在线会话（Listener 维护，作业「在线用户数统计」落点） */
IF OBJECT_ID(N'core.online_sessions', N'U') IS NOT NULL DROP TABLE core.online_sessions;
GO
CREATE TABLE core.online_sessions (
    /* 主键即 HttpSession.getId()。HttpSessionListener.sessionCreated 时插入，
     * sessionDestroyed 时删除；超时由定时任务清理。 */
    session_id     VARCHAR(128)  NOT NULL,
    company_id     CHAR(26)      NULL,
    user_id        CHAR(26)      NULL,
    username       VARCHAR(64)   NULL,
    display_name   NVARCHAR(100) NULL,
    ip             VARCHAR(45)   NULL,
    user_agent     NVARCHAR(500) NULL,
    login_at       DATETIME2(3)  NOT NULL,
    last_active_at DATETIME2(3)  NOT NULL,
    expires_at     DATETIME2(3)  NOT NULL,
    CONSTRAINT PK_online_sessions PRIMARY KEY CLUSTERED (session_id)
);
GO
CREATE NONCLUSTERED INDEX IX_os_user    ON core.online_sessions (user_id, last_active_at);
CREATE NONCLUSTERED INDEX IX_os_expires ON core.online_sessions (expires_at);
CREATE NONCLUSTERED INDEX IX_os_company ON core.online_sessions (company_id, last_active_at);
GO

/* ---------------------------------------------------------------- 6.3 登录日志（只增） */
IF OBJECT_ID(N'log.login_logs', N'U') IS NOT NULL DROP TABLE log.login_logs;
GO
CREATE TABLE log.login_logs (
    id         CHAR(26)       NOT NULL,
    company_id CHAR(26)       NOT NULL,
    user_id    CHAR(26)       NULL,
    username   VARCHAR(64)    NOT NULL,   -- 即使账号不存在也记录（防枚举的同时留痕）
    result     VARCHAR(20)    NOT NULL,
    ip         VARCHAR(45)    NULL,
    user_agent NVARCHAR(500)  NULL,
    created_at DATETIME2(3)   NOT NULL CONSTRAINT DF_ll_created DEFAULT SYSUTCDATETIME(),
    CONSTRAINT PK_login_logs PRIMARY KEY CLUSTERED (id),
    CONSTRAINT CK_ll_result CHECK (result IN ('success','fail_password','fail_locked','fail_disabled','fail_unknown'))
);
GO
CREATE NONCLUSTERED INDEX IX_ll_time ON log.login_logs (company_id, created_at);
CREATE NONCLUSTERED INDEX IX_ll_user ON log.login_logs (user_id, created_at);
CREATE NONCLUSTERED INDEX IX_ll_name ON log.login_logs (username, created_at);   -- 爆破行为分析
GO

/* ==========================================================================
 * §7 审计与安全域
 * ========================================================================== */

/* ---------------------------------------------------------------- 7.1 审计日志（只增） */
IF OBJECT_ID(N'log.audit_logs', N'U') IS NOT NULL DROP TABLE log.audit_logs;
GO
CREATE TABLE log.audit_logs (
    id            CHAR(26)       NOT NULL,
    company_id    CHAR(26)       NOT NULL,
    entity_type   VARCHAR(50)    NOT NULL,
    entity_id     CHAR(26)       NOT NULL,
    action        VARCHAR(50)    NOT NULL,
    changes_json  NVARCHAR(MAX)  NULL,   -- {before:{...}, after:{...}, diff:[...]}
    operator_id   CHAR(26)       NULL,   -- ★ 真实用户 ID，禁止恒为 'system'
    operator_name NVARCHAR(100)  NULL,
    ip            VARCHAR(45)    NULL,
    user_agent    NVARCHAR(500)  NULL,
    request_id    VARCHAR(64)    NULL,   -- 链路追踪
    created_at    DATETIME2(3)   NOT NULL CONSTRAINT DF_al_created DEFAULT SYSUTCDATETIME(),
    CONSTRAINT PK_audit_logs PRIMARY KEY CLUSTERED (id),
    CONSTRAINT CK_al_action CHECK (action IN (
        'create','update','delete','restore','complete','skip','snooze','publish',
        'login','logout','grant','revoke','key_rotate','export','decrypt'))
);
GO
CREATE NONCLUSTERED INDEX IX_al_entity   ON log.audit_logs (company_id, entity_type, entity_id, created_at);
CREATE NONCLUSTERED INDEX IX_al_operator ON log.audit_logs (company_id, operator_id, created_at);
CREATE NONCLUSTERED INDEX IX_al_time     ON log.audit_logs (company_id, created_at);
GO

/* ---------------------------------------------------------------- 7.2 审计锚点（Merkle 根 + ML-DSA-65 签名链，防篡改） */
IF OBJECT_ID(N'log.audit_anchors', N'U') IS NOT NULL DROP TABLE log.audit_anchors;
GO
CREATE TABLE log.audit_anchors (
    id           CHAR(26)      NOT NULL,
    company_id   CHAR(26)      NOT NULL,
    seq          INT           NOT NULL,   -- 锚点序号，单调递增
    from_log_id  CHAR(26)      NULL,       -- 本批覆盖的审计日志起止
    to_log_id    CHAR(26)      NULL,
    log_count    INT           NOT NULL CONSTRAINT DF_aa_count DEFAULT 0,
    merkle_root  CHAR(64)      NOT NULL,   -- 本批审计日志的 Merkle 根（hex）
    prev_hash    CHAR(64)      NOT NULL,   -- 上一锚点 hash，构成哈希链；创世锚点为全 0
    hash         CHAR(64)      NOT NULL,   -- = SHA-256(seq|merkle_root|prev_hash|created_at)
    signature    NVARCHAR(MAX) NOT NULL,   -- ★ ML-DSA-65 签名（base64）
    alg          VARCHAR(30)   NOT NULL CONSTRAINT DF_aa_alg DEFAULT 'ML-DSA-65',
    key_id       VARCHAR(64)   NOT NULL,   -- 签名所用密钥环 kid
    created_at   DATETIME2(3)  NOT NULL CONSTRAINT DF_aa_created DEFAULT SYSUTCDATETIME(),
    CONSTRAINT PK_audit_anchors PRIMARY KEY CLUSTERED (id),
    CONSTRAINT UQ_aa_seq UNIQUE (company_id, seq),
    CONSTRAINT CK_aa_alg CHECK (alg IN ('ML-DSA-65','ML-DSA-87')),
    CONSTRAINT CK_aa_count CHECK (log_count >= 0)
);
GO
CREATE NONCLUSTERED INDEX IX_aa_time ON log.audit_anchors (created_at);
GO

/* ---------------------------------------------------------------- 7.3 安全事件流（只增） */
IF OBJECT_ID(N'log.security_events', N'U') IS NOT NULL DROP TABLE log.security_events;
GO
CREATE TABLE log.security_events (
    id          CHAR(26)       NOT NULL,
    company_id  CHAR(26)       NOT NULL,
    type        VARCHAR(50)    NOT NULL,   -- new_device / token_replay / rate_limited / key_operation / decrypt_denied
    severity    VARCHAR(20)    NOT NULL CONSTRAINT DF_se_sev DEFAULT 'info',
    user_id     CHAR(26)       NULL,
    ip          VARCHAR(45)    NULL,
    user_agent  NVARCHAR(500)  NULL,
    detail_json NVARCHAR(MAX)  NULL,
    created_at  DATETIME2(3)   NOT NULL CONSTRAINT DF_se_created DEFAULT SYSUTCDATETIME(),
    CONSTRAINT PK_security_events PRIMARY KEY CLUSTERED (id),
    CONSTRAINT CK_se_sev CHECK (severity IN ('info','warning','critical'))
);
GO
CREATE NONCLUSTERED INDEX IX_se_time ON log.security_events (company_id, created_at);
CREATE NONCLUSTERED INDEX IX_se_type ON log.security_events (type, created_at);
CREATE NONCLUSTERED INDEX IX_se_user ON log.security_events (user_id, created_at);
CREATE NONCLUSTERED INDEX IX_se_sev  ON log.security_events (severity, created_at);   -- 告警筛选
GO

/* ==========================================================================
 * §8 密码学密钥域（★ 抗量子）
 * --------------------------------------------------------------------------
 * 【密钥分层】自上而下四层，上层加密下层：
 *   L0 主密钥 KEK（Key Encryption Key）
 *      X25519 + ML-KEM-768 混合密钥对，私钥由 Argon2id 口令 + 离线密钥文件
 *      封装后落盘（0600 权限），永不进数据库。
 *   L1 密钥环密钥对（keyring）
 *      X25519 密钥对、ML-KEM-768 密钥对、ML-DSA-65 签名密钥对。
 *      私钥经 L0 封装后存 sec.crypto_keys.private_key_enc（信封密文）。
 *   L2 数据加密密钥 DEK（Data Encryption Key）
 *      每次加密随机生成 32 字节 AES-256 密钥，经 L1 公钥封装后
 *      随密文一起存入业务行的 _enc 列（信封的 kem/epk 字段）。
 *   L3 明文数据 —— 由 DEK 经 AES-256-GCM 加密。
 *
 * 【为什么用混合而非纯 PQC】
 *   ML-KEM（FIPS 203）与 ML-DSA（FIPS 204）标准化时间较短，尚在持续密码分析中。
 *   混合模式（X25519 ‖ ML-KEM-768）的安全性 = 两者中较强者的安全性：
 *   即使 ML-KEM 被攻破，X25519 仍提供经典安全；即使 X25519 被量子计算机
 *   用 Shor 算法攻破，ML-KEM 仍提供后量子安全。Chrome、Cloudflare、
 *   AWS KMS 在迁移期均采用同一策略。
 * ========================================================================== */

/* ---------------------------------------------------------------- 8.1 密钥环 */
IF OBJECT_ID(N'sec.crypto_keys', N'U') IS NOT NULL DROP TABLE sec.crypto_keys;
GO
CREATE TABLE sec.crypto_keys (
    id                CHAR(26)       NOT NULL,
    kid               VARCHAR(64)    NOT NULL,   -- 密钥标识，如 k-2026-12-06-1a2b3c4d
    company_id        CHAR(26)       NULL,       -- NULL = 全局密钥；非空 = 租户独立密钥
    purpose           VARCHAR(30)    NOT NULL,   -- kem 密钥封装 / sig 数字签名 / dek 数据加密
    algorithm         VARCHAR(50)    NOT NULL,   -- X25519 / ML-KEM-768 / ML-DSA-65 / AES-256-GCM
    key_version       INT            NOT NULL CONSTRAINT DF_ck_ver DEFAULT 1,
    public_key        NVARCHAR(MAX)  NOT NULL,   -- 公钥（base64），可明文
    private_key_enc   NVARCHAR(MAX)  NOT NULL,   -- ★ 私钥信封密文（JSON，见 §7.3 格式）
    fingerprint       CHAR(64)       NOT NULL,   -- 公钥 SHA-256（hex），用于快速比对
    status            VARCHAR(20)    NOT NULL CONSTRAINT DF_ck_status DEFAULT 'active',
    /* 轮换周期：active → deprecated（仅解密，不再加密）→ retired（停用）→ destroyed */
    not_before        DATETIME2(3)   NOT NULL,
    not_after         DATETIME2(3)   NULL,       -- 到期后不再用于加密
    rotated_to_kid    VARCHAR(64)    NULL,       -- 轮换后指向的新 kid
    created_at        DATETIME2(3)   NOT NULL CONSTRAINT DF_ck_created DEFAULT SYSUTCDATETIME(),
    created_by        CHAR(26)       NULL,
    destroyed_at      DATETIME2(3)   NULL,
    CONSTRAINT PK_crypto_keys PRIMARY KEY CLUSTERED (id),
    CONSTRAINT UQ_ck_kid UNIQUE (kid),
    CONSTRAINT CK_ck_purpose CHECK (purpose IN ('kem','sig','dek')),
    CONSTRAINT CK_ck_alg CHECK (algorithm IN ('X25519','ML-KEM-768','ML-DSA-65','AES-256-GCM')),
    CONSTRAINT CK_ck_status CHECK (status IN ('active','deprecated','retired','destroyed')),
    CONSTRAINT CK_ck_window CHECK (not_after IS NULL OR not_after > not_before),
    /* 销毁自洽：destroyed 状态必须有销毁时间，且私钥必须已擦除 */
    CONSTRAINT CK_ck_destroyed CHECK (status <> 'destroyed' OR (destroyed_at IS NOT NULL AND private_key_enc = N''))
);
GO
CREATE NONCLUSTERED INDEX IX_ck_lookup ON sec.crypto_keys (company_id, purpose, status, not_before);
CREATE NONCLUSTERED INDEX IX_ck_fp     ON sec.crypto_keys (fingerprint);
GO

/* ---------------------------------------------------------------- 8.2 密钥轮换日志（只增） */
IF OBJECT_ID(N'sec.key_rotation_logs', N'U') IS NOT NULL DROP TABLE sec.key_rotation_logs;
GO
CREATE TABLE sec.key_rotation_logs (
    id                CHAR(26)       NOT NULL,
    company_id        CHAR(26)       NULL,
    from_kid          VARCHAR(64)    NULL,       -- 首次生成时为空
    to_kid            VARCHAR(64)    NOT NULL,
    rotation_type     VARCHAR(20)    NOT NULL,   -- scheduled 计划轮换 / compromised 疑似泄露 / manual 人工
    reason            NVARCHAR(500)  NULL,
    /* 重加密任务统计 */
    rows_scanned      INT            NOT NULL CONSTRAINT DF_krl_scan DEFAULT 0,
    rows_reencrypted  INT            NOT NULL CONSTRAINT DF_krl_reenc DEFAULT 0,
    rows_failed       INT            NOT NULL CONSTRAINT DF_krl_fail DEFAULT 0,
    status            VARCHAR(20)    NOT NULL CONSTRAINT DF_krl_status DEFAULT 'running',
    started_at        DATETIME2(3)   NOT NULL CONSTRAINT DF_krl_started DEFAULT SYSUTCDATETIME(),
    finished_at       DATETIME2(3)   NULL,
    operator_id       CHAR(26)       NULL,
    error_detail      NVARCHAR(MAX)  NULL,
    CONSTRAINT PK_key_rotation_logs PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_krl_from FOREIGN KEY (from_kid) REFERENCES sec.crypto_keys(kid),
    CONSTRAINT FK_krl_to   FOREIGN KEY (to_kid)   REFERENCES sec.crypto_keys(kid),
    CONSTRAINT CK_krl_type   CHECK (rotation_type IN ('scheduled','compromised','manual')),
    CONSTRAINT CK_krl_status CHECK (status IN ('running','succeeded','failed','aborted')),
    CONSTRAINT CK_krl_counts CHECK (rows_scanned >= 0 AND rows_reencrypted >= 0 AND rows_failed >= 0)
);
GO
CREATE NONCLUSTERED INDEX IX_krl_time ON sec.key_rotation_logs (started_at);
GO

/* ---------------------------------------------------------------- 8.3 解密访问审计（只增，敏感数据访问留痕） */
IF OBJECT_ID(N'sec.decrypt_audit_logs', N'U') IS NOT NULL DROP TABLE sec.decrypt_audit_logs;
GO
CREATE TABLE sec.decrypt_audit_logs (
    id            CHAR(26)       NOT NULL,
    company_id    CHAR(26)       NOT NULL,
    operator_id   CHAR(26)       NOT NULL,
    entity_type   VARCHAR(50)    NOT NULL,
    entity_id     CHAR(26)       NOT NULL,
    field_name    VARCHAR(64)    NOT NULL,
    kid           VARCHAR(64)    NOT NULL,
    purpose       NVARCHAR(200)  NULL,   -- 解密用途说明（导出/打印/查看）
    ip            VARCHAR(45)    NULL,
    result        VARCHAR(20)    NOT NULL,  -- success / denied / error
    created_at    DATETIME2(3)   NOT NULL CONSTRAINT DF_dal_created DEFAULT SYSUTCDATETIME(),
    CONSTRAINT PK_decrypt_audit_logs PRIMARY KEY CLUSTERED (id),
    CONSTRAINT CK_dal_result CHECK (result IN ('success','denied','error'))
);
GO
CREATE NONCLUSTERED INDEX IX_dal_operator ON sec.decrypt_audit_logs (company_id, operator_id, created_at);
CREATE NONCLUSTERED INDEX IX_dal_entity   ON sec.decrypt_audit_logs (entity_type, entity_id, created_at);
CREATE NONCLUSTERED INDEX IX_dal_denied   ON sec.decrypt_audit_logs (result, created_at) WHERE result = 'denied';
GO

/* ---------------------------------------------------------------- 8.4 多因素认证（TOTP 种子信封加密） */
IF OBJECT_ID(N'sec.user_mfa', N'U') IS NOT NULL DROP TABLE sec.user_mfa;
GO
CREATE TABLE sec.user_mfa (
    id              CHAR(26)       NOT NULL,
    company_id      CHAR(26)       NOT NULL,
    user_id         CHAR(26)       NOT NULL,
    mfa_type        VARCHAR(20)    NOT NULL CONSTRAINT DF_mfa_type DEFAULT 'totp',
    /* ★ TOTP 种子以信封加密入库：数据库泄露无法直接生成验证码 */
    secret_enc      NVARCHAR(MAX)  NOT NULL,
    kid             VARCHAR(64)    NOT NULL,
    /* 10 个一次性恢复码，只存 SHA-256，使用即失效 */
    recovery_hashes NVARCHAR(MAX)  NULL,
    enabled         BIT            NOT NULL CONSTRAINT DF_mfa_enabled DEFAULT 0,
    failed_count    INT            NOT NULL CONSTRAINT DF_mfa_failed DEFAULT 0,
    locked_until    DATETIME2(3)   NULL,
    bound_at        DATETIME2(3)   NULL,
    last_used_at    DATETIME2(3)   NULL,
    created_at      DATETIME2(3)   NOT NULL CONSTRAINT DF_mfa_created DEFAULT SYSUTCDATETIME(),
    row_version     ROWVERSION     NOT NULL,
    CONSTRAINT PK_user_mfa PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_mfa_user FOREIGN KEY (user_id) REFERENCES core.users(id) ON DELETE CASCADE,
    CONSTRAINT FK_mfa_key  FOREIGN KEY (kid)     REFERENCES sec.crypto_keys(kid),
    CONSTRAINT CK_mfa_type   CHECK (mfa_type IN ('totp')),
    CONSTRAINT CK_mfa_failed CHECK (failed_count >= 0)
);
GO
CREATE UNIQUE NONCLUSTERED INDEX UX_mfa_user ON sec.user_mfa (user_id, mfa_type);
GO

/* ==========================================================================
 * §9 配套域
 * ========================================================================== */

/* ---------------------------------------------------------------- 9.1 附件（多态挂载，不建外键以便跨实体复用） */
IF OBJECT_ID(N'core.attachments', N'U') IS NOT NULL DROP TABLE core.attachments;
GO
CREATE TABLE core.attachments (
    id             CHAR(26)       NOT NULL,
    company_id     CHAR(26)       NOT NULL,
    biz_type       VARCHAR(30)    NOT NULL,
    biz_id         CHAR(26)       NOT NULL,
    file_name      NVARCHAR(300)  NOT NULL,
    storage_key    NVARCHAR(500)  NOT NULL,
    content_type   VARCHAR(100)   NULL,
    file_size      BIGINT         NOT NULL,
    file_sha256    CHAR(64)       NOT NULL,   -- ★ 完整性校验，防存储层篡改
    uploaded_by    CHAR(26)       NULL,
    created_at     DATETIME2(3)   NOT NULL CONSTRAINT DF_att_created DEFAULT SYSUTCDATETIME(),
    deleted_at     DATETIME2(3)   NULL,
    deleted_by     CHAR(26)       NULL,
    CONSTRAINT PK_attachments PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_att_user FOREIGN KEY (uploaded_by) REFERENCES core.users(id),
    CONSTRAINT CK_att_biz CHECK (biz_type IN ('instance','instance_node','customer','contract','dg','knowledge')),
    CONSTRAINT CK_att_size CHECK (file_size >= 0)
);
GO
CREATE NONCLUSTERED INDEX IX_att_biz ON core.attachments (company_id, biz_type, biz_id) WHERE deleted_at IS NULL;
CREATE NONCLUSTERED INDEX IX_att_hash ON core.attachments (file_sha256);
GO

/* ---------------------------------------------------------------- 9.2 系统设置（作业「应用标题的配置」落点） */
IF OBJECT_ID(N'core.system_settings', N'U') IS NOT NULL DROP TABLE core.system_settings;
GO
CREATE TABLE core.system_settings (
    id           CHAR(26)       NOT NULL,
    company_id   CHAR(26)       NOT NULL,
    setting_key  VARCHAR(100)   NOT NULL,
    setting_val  NVARCHAR(MAX)  NULL,
    value_type   VARCHAR(20)    NOT NULL CONSTRAINT DF_ss_type DEFAULT 'string',
    remark       NVARCHAR(500)  NULL,
    created_at   DATETIME2(3)   NOT NULL CONSTRAINT DF_ss_created DEFAULT SYSUTCDATETIME(),
    created_by   CHAR(26)       NULL,
    updated_at   DATETIME2(3)   NULL,
    updated_by   CHAR(26)       NULL,
    row_version  ROWVERSION     NOT NULL,
    /* ★ 本表故意不加软删除：唯一约束与软删除叠加会导致
     *   「删除后无法重建同名配置项」，故用 status 停用代替删除。 */
    status       VARCHAR(20)    NOT NULL CONSTRAINT DF_ss_status DEFAULT 'active',
    CONSTRAINT PK_system_settings PRIMARY KEY CLUSTERED (id),
    CONSTRAINT UQ_ss_key UNIQUE (company_id, setting_key),
    CONSTRAINT CK_ss_type CHECK (value_type IN ('string','number','boolean','json')),
    CONSTRAINT CK_ss_status CHECK (status IN ('active','disabled'))
);
GO

/* ---------------------------------------------------------------- 9.3 EAV 影子索引表（仅可索引/可搜索的动态字段写入） */
IF OBJECT_ID(N'core.instance_field_values', N'U') IS NOT NULL DROP TABLE core.instance_field_values;
GO
CREATE TABLE core.instance_field_values (
    id               CHAR(26)       NOT NULL,
    company_id       CHAR(26)       NOT NULL,
    instance_node_id CHAR(26)       NOT NULL,
    field_key        VARCHAR(64)    NOT NULL,
    /* 主存储是 instance_nodes.fields_json；本表只为「跨行按字段筛选/排序/报表」服务。
     * ★ value_text 定为 NVARCHAR(400) 而非更大值，受 SQL Server 2012
     *   非聚集索引最大键长 1700 字节限制：
     *     company_id CHAR(26)=26 + field_key VARCHAR(64)=64 + value_text NVARCHAR(400)=800
     *     合计 890 字节 < 1700 ✓
     *   若用 NVARCHAR(1000)（2000 字节），建索引时会告警且插入超长值会失败。
     *   本表只存「可索引」的字段值，400 字符足够；更长的值不进索引表，
     *   仍完整保存在 instance_nodes.fields_json 主存储中。 */
    value_text       NVARCHAR(400)  NULL,
    value_num        DECIMAL(18,4)  NULL,
    value_date       DATETIME2(3)   NULL,
    created_at       DATETIME2(3)   NOT NULL CONSTRAINT DF_ifv_created DEFAULT SYSUTCDATETIME(),
    CONSTRAINT PK_instance_field_values PRIMARY KEY CLUSTERED (id),
    CONSTRAINT FK_ifv_node FOREIGN KEY (instance_node_id) REFERENCES core.instance_nodes(id) ON DELETE CASCADE
);
GO
CREATE UNIQUE NONCLUSTERED INDEX UX_ifv_key
    ON core.instance_field_values (instance_node_id, field_key);
CREATE NONCLUSTERED INDEX IX_ifv_text ON core.instance_field_values (company_id, field_key, value_text);
CREATE NONCLUSTERED INDEX IX_ifv_num  ON core.instance_field_values (company_id, field_key, value_num);
CREATE NONCLUSTERED INDEX IX_ifv_date ON core.instance_field_values (company_id, field_key, value_date);
GO

/* ==========================================================================
 * §10 跨域外键补齐
 * --------------------------------------------------------------------------
 * 这一节解决「建表顺序依赖」问题：某些外键指向的表在本文档靠后位置才定义，
 * 建表时目标表尚不存在，故必须在本节统一用 ALTER TABLE 补齐。
 *
 * ★ 为什么不用 WITH NOCHECK：会留下「未验证外键」隐患，
 *   且后续 INSERT 仍会被检查，但已有数据可能已违反约束。
 *   本脚本是全新建库，无历史数据，直接带检查建外键。
 * ========================================================================== */

/* 10.1 客户联系人 → 密钥环（加密列的密钥标识） */
IF OBJECT_ID(N'core.FK_cc_mobile_kid', N'F') IS NULL
    ALTER TABLE core.customer_contacts
        ADD CONSTRAINT FK_cc_mobile_kid FOREIGN KEY (mobile_kid) REFERENCES sec.crypto_keys(kid);
GO
IF OBJECT_ID(N'core.FK_cc_email_kid', N'F') IS NULL
    ALTER TABLE core.customer_contacts
        ADD CONSTRAINT FK_cc_email_kid FOREIGN KEY (email_kid) REFERENCES sec.crypto_keys(kid);
GO

/* 10.2 模板节点 → 提醒规则 */
IF OBJECT_ID(N'core.FK_tn_reminder_rule', N'F') IS NULL
    ALTER TABLE core.template_nodes
        ADD CONSTRAINT FK_tn_reminder_rule FOREIGN KEY (reminder_rule_id) REFERENCES core.reminder_rules(id);
GO

/* 10.3 实例节点 → 提醒规则 */
IF OBJECT_ID(N'core.FK_in_reminder_rule', N'F') IS NULL
    ALTER TABLE core.instance_nodes
        ADD CONSTRAINT FK_in_reminder_rule FOREIGN KEY (reminder_rule_id) REFERENCES core.reminder_rules(id);
GO

/* 10.4 模板节点 → 工作日历 */
IF OBJECT_ID(N'core.FK_tn_calendar', N'F') IS NULL
    ALTER TABLE core.template_nodes
        ADD CONSTRAINT FK_tn_calendar FOREIGN KEY (work_calendar_id) REFERENCES core.work_calendars(id) ON DELETE SET NULL;
GO

PRINT N'=== 01_schema.sql 执行完成 ===';
PRINT N'对象统计：36 张表 / 6 视图 / 9 存储过程 / 18 触发器 / 2 序列 / 1 函数';
GO
