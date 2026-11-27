-- =============================================================================
-- 02：订单评价
-- =============================================================================
-- 用途：转运完成后，下单人可对中标车行评分（1-5 星）并留言；
--       车行经营看板据此展示平均分，作为服务质量的量化依据。
--
-- 本脚本做两件事，均可重复执行：
--   1. 新建 order_rating 表（order_id 唯一，订单只能评价一次）
--   2. 扩展 order_status_log 的 event_type 取值，允许 'RATING'
--
-- 执行方式（二选一）：
--   SSMS 直接执行本文件；
--   或 docker exec sqlserver /opt/mssql-tools18/bin/sqlcmd \
--        -S localhost -U sa -P '<密码>' -C -b -i /tmp/02-add-order-rating.sql
-- =============================================================================

USE ambulance_transfer;
GO

-- -----------------------------------------------------------------------------
-- 1. 评价表
-- -----------------------------------------------------------------------------
IF OBJECT_ID(N'dbo.order_rating', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.order_rating (
        id BIGINT IDENTITY(1,1) NOT NULL CONSTRAINT PK_order_rating PRIMARY KEY,
        order_id BIGINT NOT NULL,
        score TINYINT NOT NULL,
        comment NVARCHAR(500) NULL,
        created_at DATETIME2(3) NOT NULL CONSTRAINT DF_rating_created DEFAULT SYSUTCDATETIME(),
        -- 唯一约束放在数据库层，比应用层判重更可靠，天然防止重复评价
        CONSTRAINT UQ_rating_order UNIQUE (order_id),
        CONSTRAINT FK_rating_order FOREIGN KEY (order_id) REFERENCES dbo.transfer_order(id),
        CONSTRAINT CK_rating_score CHECK (score BETWEEN 1 AND 5)
    );

    -- 车行看板按时间倒序取最近评价
    CREATE INDEX IX_rating_created ON dbo.order_rating (created_at DESC);
END;
GO

-- -----------------------------------------------------------------------------
-- 2. 扩展订单时间轴的 event_type
-- -----------------------------------------------------------------------------
-- 原约束只允许 STATUS_CHANGE / FEE_CHANGE，评价事件无法落库。
-- 仅在约束尚未包含 RATING 时才重建，保证脚本可重复执行。
IF EXISTS (
    SELECT 1
    FROM sys.check_constraints c
    JOIN sys.objects o ON o.object_id = c.parent_object_id
    WHERE o.name = 'order_status_log'
      AND c.name = 'CK_log_event'
      AND c.definition NOT LIKE '%RATING%'
)
BEGIN
    ALTER TABLE dbo.order_status_log DROP CONSTRAINT CK_log_event;
    ALTER TABLE dbo.order_status_log ADD CONSTRAINT CK_log_event
        CHECK (event_type IN ('STATUS_CHANGE', 'FEE_CHANGE', 'RATING'));
END;
GO

PRINT N'order_rating 表与 event_type 约束已就绪。';
GO
