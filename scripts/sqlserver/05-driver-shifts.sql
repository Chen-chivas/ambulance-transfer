USE ambulance_transfer;
GO
SET XACT_ABORT ON;
IF COL_LENGTH('dbo.staff', 'shift_start') IS NULL
    ALTER TABLE dbo.staff ADD shift_start TINYINT NULL,
        CONSTRAINT CK_staff_shift CHECK (shift_start IS NULL OR (role='DRIVER' AND shift_start BETWEEN 0 AND 23));
IF COL_LENGTH('dbo.staff', 'accept_orders_from') IS NULL
    ALTER TABLE dbo.staff ADD accept_orders_from DATETIME2(3) NULL;
GO
