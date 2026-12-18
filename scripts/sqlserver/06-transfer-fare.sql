USE ambulance_transfer;
GO
SET XACT_ABORT ON;
IF COL_LENGTH('dbo.transfer_order','fare_base') IS NULL
    ALTER TABLE dbo.transfer_order ADD
        fare_base DECIMAL(10,2) NULL,
        included_km DECIMAL(7,2) NULL,
        per_km DECIMAL(8,2) NULL,
        estimate_km DECIMAL(7,2) NULL,
        reported_km DECIMAL(7,2) NULL,
        billed_km DECIMAL(7,2) NULL;
GO
