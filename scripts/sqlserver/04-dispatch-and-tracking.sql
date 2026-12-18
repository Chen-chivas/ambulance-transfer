USE ambulance_transfer;
GO
SET XACT_ABORT ON;
SET ANSI_NULLS ON;
SET ANSI_PADDING ON;
SET ANSI_WARNINGS ON;
SET ARITHABORT ON;
SET CONCAT_NULL_YIELDS_NULL ON;
SET QUOTED_IDENTIFIER ON;
SET NUMERIC_ROUNDABORT OFF;
BEGIN TRANSACTION;

IF COL_LENGTH('dbo.transfer_order', 'next_dispatch_at') IS NULL
BEGIN
    ALTER TABLE dbo.transfer_order ADD next_dispatch_at DATETIME2(3) NULL, dispatch_wait_reason NVARCHAR(100) NULL;
    EXEC(N'UPDATE dbo.transfer_order SET next_dispatch_at = created_at WHERE status = ''WAITING_DISPATCH'' AND dispatch_mode = ''AUTO'';');
END;

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id = OBJECT_ID('dbo.transfer_order') AND name = 'IX_order_dispatch_queue')
    EXEC(N'CREATE INDEX IX_order_dispatch_queue ON dbo.transfer_order(next_dispatch_at, id) WHERE status = ''WAITING_DISPATCH'' AND dispatch_mode = ''AUTO'';');

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id = OBJECT_ID('dbo.transfer_order') AND name = 'IX_order_nurse')
    CREATE INDEX IX_order_nurse ON dbo.transfer_order(assigned_nurse_id, status);

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id = OBJECT_ID('dbo.transfer_order') AND name = 'IX_order_vehicle')
    CREATE INDEX IX_order_vehicle ON dbo.transfer_order(assigned_vehicle_id, status, id);

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE object_id = OBJECT_ID('dbo.gps_location') AND name = 'IX_gps_recorded_at')
    CREATE INDEX IX_gps_recorded_at ON dbo.gps_location(recorded_at, id) INCLUDE (order_id);

ALTER TABLE dbo.transfer_order DROP CONSTRAINT CK_order_status;
ALTER TABLE dbo.transfer_order ADD CONSTRAINT CK_order_status CHECK (status IN ('WAITING_DISPATCH','PENDING_QUOTE','QUOTING','CONFIRMED','DISPATCHED','EN_ROUTE','ARRIVED','ON_BOARD','COMPLETED','CANCELLED','TERMINATED'));
ALTER TABLE dbo.order_status_log DROP CONSTRAINT CK_log_from, CK_log_to, CK_log_event;
ALTER TABLE dbo.order_status_log ADD CONSTRAINT CK_log_from CHECK (from_status IN ('WAITING_DISPATCH','PENDING_QUOTE','QUOTING','CONFIRMED','DISPATCHED','EN_ROUTE','ARRIVED','ON_BOARD','COMPLETED','CANCELLED','TERMINATED'));
ALTER TABLE dbo.order_status_log ADD CONSTRAINT CK_log_to CHECK (to_status IN ('WAITING_DISPATCH','PENDING_QUOTE','QUOTING','CONFIRMED','DISPATCHED','EN_ROUTE','ARRIVED','ON_BOARD','COMPLETED','CANCELLED','TERMINATED'));
ALTER TABLE dbo.order_status_log ADD CONSTRAINT CK_log_event CHECK (event_type IN ('STATUS_CHANGE','FEE_CHANGE','RATING','TRIP_EXCEPTION'));

COMMIT;
GO
