/* ==========================================================================
 * 00_migrations.sql —— 迁移版本表（必须最先执行）
 * ========================================================================== */
SET NOCOUNT ON;
GO
IF SCHEMA_ID(N'ext') IS NULL EXEC(N'CREATE SCHEMA ext AUTHORIZATION dbo;');
GO
IF OBJECT_ID(N'ext.schema_migrations', N'U') IS NULL
CREATE TABLE ext.schema_migrations (
    version      VARCHAR(20)   NOT NULL CONSTRAINT PK_ext_mig PRIMARY KEY,
    checksum     VARCHAR(64)   NOT NULL,
    applied_at   DATETIME2(3)  NOT NULL CONSTRAINT DF_ext_mig_at DEFAULT SYSUTCDATETIME(),
    note         NVARCHAR(200) NULL
);
GO
PRINT N'=== 00_migrations.sql done ===';
GO
