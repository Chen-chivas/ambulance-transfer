USE ambulance_transfer;
GO
SET XACT_ABORT ON;
BEGIN TRANSACTION;
-- Additive migration; existing orders and quotation history are retained.
IF COL_LENGTH('dbo.transfer_order', 'dispatch_mode') IS NULL
    ALTER TABLE dbo.transfer_order ADD dispatch_mode VARCHAR(10) NOT NULL CONSTRAINT DF_order_dispatch_mode DEFAULT 'QUOTE';
-- A later migration owns the status constraints once the retry queue has been installed.
IF COL_LENGTH('dbo.transfer_order', 'next_dispatch_at') IS NULL
BEGIN
ALTER TABLE dbo.transfer_order DROP CONSTRAINT CK_order_status;
ALTER TABLE dbo.transfer_order ADD CONSTRAINT CK_order_status CHECK (status IN ('WAITING_DISPATCH','PENDING_QUOTE','QUOTING','CONFIRMED','DISPATCHED','EN_ROUTE','ARRIVED','ON_BOARD','COMPLETED','CANCELLED'));
ALTER TABLE dbo.order_status_log DROP CONSTRAINT CK_log_from;
ALTER TABLE dbo.order_status_log DROP CONSTRAINT CK_log_to;
ALTER TABLE dbo.order_status_log ADD CONSTRAINT CK_log_from CHECK (from_status IN ('WAITING_DISPATCH','PENDING_QUOTE','QUOTING','CONFIRMED','DISPATCHED','EN_ROUTE','ARRIVED','ON_BOARD','COMPLETED','CANCELLED'));
ALTER TABLE dbo.order_status_log ADD CONSTRAINT CK_log_to CHECK (to_status IN ('WAITING_DISPATCH','PENDING_QUOTE','QUOTING','CONFIRMED','DISPATCHED','EN_ROUTE','ARRIVED','ON_BOARD','COMPLETED','CANCELLED'));
END;
ALTER TABLE dbo.staff DROP CONSTRAINT CK_staff_role;
ALTER TABLE dbo.staff DROP CONSTRAINT CK_staff_company;
ALTER TABLE dbo.staff ADD CONSTRAINT CK_staff_role CHECK (role IN ('ADMIN','CUSTOMER','DISPATCHER','DRIVER','NURSE'));
ALTER TABLE dbo.staff ADD CONSTRAINT CK_staff_company CHECK ((role IN ('ADMIN','CUSTOMER') AND company_id IS NULL) OR (role IN ('DISPATCHER','DRIVER','NURSE') AND company_id IS NOT NULL));

IF OBJECT_ID('dbo.gps_device', 'U') IS NULL
BEGIN
    CREATE TABLE dbo.gps_device (
        id BIGINT IDENTITY PRIMARY KEY,
        vehicle_id BIGINT NOT NULL REFERENCES dbo.vehicle(id),
        name NVARCHAR(80) NOT NULL,
        token_hash CHAR(64) NOT NULL UNIQUE,
        enabled BIT NOT NULL DEFAULT 1,
        created_at DATETIME2(3) NOT NULL DEFAULT SYSUTCDATETIME()
    );
    CREATE INDEX IX_gps_device_vehicle ON dbo.gps_device(vehicle_id);
END;
IF OBJECT_ID('dbo.gps_location', 'U') IS NULL
BEGIN
    CREATE TABLE dbo.gps_location (
        id BIGINT IDENTITY PRIMARY KEY,
        vehicle_id BIGINT NOT NULL REFERENCES dbo.vehicle(id),
        order_id BIGINT NULL REFERENCES dbo.transfer_order(id),
        device_id BIGINT NULL REFERENCES dbo.gps_device(id),
        latitude FLOAT NOT NULL CHECK (latitude BETWEEN -90 AND 90),
        longitude FLOAT NOT NULL CHECK (longitude BETWEEN -180 AND 180),
        accuracy FLOAT NULL CHECK (accuracy >= 0),
        speed FLOAT NULL CHECK (speed >= 0),
        heading FLOAT NULL CHECK (heading >= 0 AND heading < 360),
        source VARCHAR(10) NOT NULL CHECK (source IN ('GPS','PHONE')),
        recorded_at DATETIME2(3) NOT NULL,
        received_at DATETIME2(3) NOT NULL DEFAULT SYSUTCDATETIME()
    );
    CREATE INDEX IX_gps_vehicle_latest ON dbo.gps_location(vehicle_id, recorded_at DESC, id DESC);
    CREATE INDEX IX_gps_order_track ON dbo.gps_location(order_id, recorded_at DESC, id DESC);
END;
COMMIT;
GO
