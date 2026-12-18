package com.ambtransfer.dao.db.system;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface DatabaseHealthMapper {
    @Select("SELECT DB_NAME()")
    String databaseName();

    @Select("""
        SELECT CASE WHEN OBJECT_ID('dbo.car_company','U') IS NOT NULL
          AND OBJECT_ID('dbo.staff','U') IS NOT NULL
          AND COL_LENGTH('dbo.staff','shift_start') IS NOT NULL
          AND COL_LENGTH('dbo.staff','accept_orders_from') IS NOT NULL
          AND COL_LENGTH('dbo.transfer_order','fare_base') IS NOT NULL
          AND COL_LENGTH('dbo.transfer_order','billed_km') IS NOT NULL
          AND OBJECT_ID('dbo.vehicle','U') IS NOT NULL
          AND OBJECT_ID('dbo.quote','U') IS NOT NULL
          AND OBJECT_ID('dbo.order_status_log','U') IS NOT NULL
          AND OBJECT_ID('dbo.order_rating','U') IS NOT NULL
          AND OBJECT_ID('dbo.gps_device','U') IS NOT NULL
          AND OBJECT_ID('dbo.gps_location','U') IS NOT NULL
          AND COL_LENGTH('dbo.transfer_order','dispatch_mode') IS NOT NULL
          AND COL_LENGTH('dbo.transfer_order','next_dispatch_at') IS NOT NULL
          AND COL_LENGTH('dbo.transfer_order','dispatch_wait_reason') IS NOT NULL
          AND OBJECT_DEFINITION(OBJECT_ID('dbo.CK_order_status','C')) LIKE '%TERMINATED%'
          AND OBJECT_DEFINITION(OBJECT_ID('dbo.CK_log_event','C')) LIKE '%TRIP_EXCEPTION%'
        THEN 1 ELSE 0 END
        """)
    boolean schemaReady();
}
