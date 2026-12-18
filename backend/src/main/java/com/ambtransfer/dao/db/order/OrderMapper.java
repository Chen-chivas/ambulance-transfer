package com.ambtransfer.dao.db.order;

import com.ambtransfer.dto.request.OrderQuery;
import com.ambtransfer.entity.TransferOrder;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface OrderMapper {
    String ASSIGNMENT_COLUMNS = "v.plate_no AS assigned_plate_no, ds.name AS assigned_driver_name, ns.name AS assigned_nurse_name";
    String ASSIGNMENT_JOINS = " LEFT JOIN dbo.vehicle v ON v.id=o.assigned_vehicle_id LEFT JOIN dbo.staff ds ON ds.id=o.assigned_driver_id LEFT JOIN dbo.staff ns ON ns.id=o.assigned_nurse_id ";
    String ELIGIBLE = "EXISTS (SELECT 1 FROM dbo.car_company ec WHERE ec.id = #{companyId} AND ec.audit_status = 'APPROVED' AND ec.license_expire_at >= #{today} AND EXISTS (SELECT 1 FROM dbo.vehicle ev WHERE ev.company_id = ec.id AND ev.service_level = o.service_level AND ev.status = 'IDLE'))";
    String FILTER = """
        WHERE (#{q.keyword} = '' OR CHARINDEX(#{q.keyword}, o.order_no) > 0 OR CHARINDEX(#{q.keyword}, o.origin_address) > 0 OR CHARINDEX(#{q.keyword}, o.dest_address) > 0)
          AND (#{q.serviceLevel} = '' OR o.service_level = #{q.serviceLevel})
          AND (#{q.status} = '' OR o.status = #{q.status})
          AND (#{q.dateFrom} = '' OR CAST(o.created_at AS DATE) >= TRY_CAST(#{q.dateFrom} AS DATE))
          <!-- 注意：MyBatis 的 <script> 是 XML，比较运算符里的 "<" 必须写成 &lt;，否则会解析失败 -->
          AND (#{q.dateTo} = '' OR CAST(o.created_at AS DATE) &lt;= TRY_CAST(#{q.dateTo} AS DATE))
        <choose>
          <when test="view == 'ASSIGNED'">AND o.assigned_company_id = #{companyId}</when>
          <when test="view == 'DRIVER'">AND o.assigned_driver_id = #{ownerId} AND o.assigned_company_id = #{companyId}</when>
          <when test="view == 'MOCK'">AND EXISTS (SELECT 1 FROM dbo.order_status_log l WHERE l.order_id = o.id AND l.from_status IS NULL AND l.operator_type = 'MOCK_USER' AND l.operator_id = #{ownerId})</when>
          <when test="view == 'MINE'">AND EXISTS (SELECT 1 FROM dbo.quote q WHERE q.order_id = o.id AND q.company_id = #{companyId})</when>
          <when test="view == 'POOL'">AND o.status IN ('PENDING_QUOTE', 'QUOTING') AND
        """ + ELIGIBLE + "</when></choose>";

    @Select("<script>SELECT o.*, " + ASSIGNMENT_COLUMNS + ", c.name AS assigned_company_name, mq.id AS my_quote_id, mq.amount AS my_amount, mq.status AS my_quote_status FROM dbo.transfer_order o LEFT JOIN dbo.car_company c ON c.id = o.assigned_company_id LEFT JOIN dbo.quote mq ON mq.order_id = o.id AND mq.company_id = #{companyId} " + ASSIGNMENT_JOINS + FILTER + " ORDER BY o.id DESC OFFSET #{q.offset} ROWS FETCH NEXT #{q.size} ROWS ONLY</script>")
    List<TransferOrder> list(@Param("q") OrderQuery query, @Param("view") String view, @Param("ownerId") Long ownerId, @Param("companyId") Long companyId, @Param("today") LocalDate today);

    @Select("<script>SELECT COUNT_BIG(*) FROM dbo.transfer_order o " + FILTER + "</script>")
    long count(@Param("q") OrderQuery query, @Param("view") String view, @Param("ownerId") Long ownerId, @Param("companyId") Long companyId, @Param("today") LocalDate today);

    @Select("SELECT o.*, " + ASSIGNMENT_COLUMNS + ", c.name AS assigned_company_name FROM dbo.transfer_order o LEFT JOIN dbo.car_company c ON c.id = o.assigned_company_id " + ASSIGNMENT_JOINS + " WHERE o.id = #{id}")
    TransferOrder find(long id);

    @Select("SELECT id FROM dbo.transfer_order WHERE order_no = #{orderNo}")
    Long findIdByNumber(String orderNo);

    @Select("SELECT * FROM dbo.transfer_order WITH (UPDLOCK, HOLDLOCK) WHERE id = #{id}")
    TransferOrder lock(long id);

    @Select("SELECT COUNT(*) FROM dbo.order_status_log WHERE order_id = #{id} AND from_status IS NULL AND operator_type = 'MOCK_USER' AND operator_id = #{ownerId}")
    int owns(@Param("id") long id, @Param("ownerId") long ownerId);

    @Select("SELECT COUNT(*) FROM dbo.transfer_order o WHERE o.id = #{id} AND o.status IN ('PENDING_QUOTE', 'QUOTING') AND " + ELIGIBLE)
    int visibleInPool(@Param("id") long id, @Param("companyId") long companyId, @Param("today") LocalDate today);

    @Insert("INSERT INTO dbo.transfer_order(order_no, user_name, user_phone, origin_address, dest_address, service_level, patient_note) VALUES(#{orderNo}, #{userName}, #{userPhone}, #{originAddress}, #{destAddress}, #{serviceLevel}, #{patientNote})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(TransferOrder order);

    @Insert("""
        INSERT INTO dbo.transfer_order(order_no,user_name,user_phone,origin_address,dest_address,service_level,
            patient_note,origin_lat,origin_lng,dest_lat,dest_lng,status,dispatch_mode,next_dispatch_at,
            fare_base,included_km,per_km,estimate_km)
        VALUES(#{orderNo},#{userName},#{userPhone},#{originAddress},#{destAddress},#{serviceLevel},#{patientNote},
            #{originLat},#{originLng},#{destLat},#{destLng},'WAITING_DISPATCH','AUTO',SYSUTCDATETIME(),
            #{fareBase},#{includedKm},#{perKm},#{estimateKm})
        """)
    @Options(useGeneratedKeys=true,keyProperty="id")
    int insertInstant(TransferOrder order);

    @Update("UPDATE dbo.transfer_order SET status='DISPATCHED',assigned_company_id=#{companyId},assigned_vehicle_id=#{vehicleId},assigned_driver_id=#{driverId},assigned_nurse_id=#{nurseId,jdbcType=BIGINT},next_dispatch_at=NULL,dispatch_wait_reason=NULL,updated_at=SYSUTCDATETIME() WHERE id=#{id} AND status='WAITING_DISPATCH' AND dispatch_mode='AUTO'")
    int autoDispatch(@Param("id") long id,@Param("companyId") long companyId,@Param("vehicleId") long vehicleId,@Param("driverId") long driverId,@Param("nurseId") Long nurseId);

    @Update("UPDATE dbo.transfer_order SET dispatch_wait_reason=#{reason} WHERE id=#{id} AND status='WAITING_DISPATCH' AND dispatch_mode='AUTO' AND (dispatch_wait_reason IS NULL OR dispatch_wait_reason<>#{reason})")
    void dispatchWaiting(@Param("id") long id, @Param("reason") String reason);

    @Update("UPDATE dbo.transfer_order SET status = 'QUOTING', updated_at = SYSUTCDATETIME() WHERE id = #{id} AND status = 'PENDING_QUOTE'")
    int startQuoting(long id);

    @Update("UPDATE dbo.transfer_order SET status = 'CONFIRMED', assigned_company_id = #{companyId}, final_amount = #{amount}, updated_at = SYSUTCDATETIME() WHERE id = #{id} AND status = 'QUOTING'")
    int confirm(@Param("id") long id, @Param("companyId") long companyId, @Param("amount") BigDecimal amount);

    @Update("UPDATE dbo.transfer_order SET status='DISPATCHED', assigned_vehicle_id=#{vehicleId}, assigned_driver_id=#{driverId}, assigned_nurse_id=#{nurseId,jdbcType=BIGINT}, updated_at=SYSUTCDATETIME() WHERE id=#{id} AND assigned_company_id=#{companyId} AND status='CONFIRMED'")
    int dispatch(@Param("id") long id, @Param("companyId") long companyId, @Param("vehicleId") long vehicleId, @Param("driverId") long driverId, @Param("nurseId") Long nurseId);

    @Update("UPDATE dbo.transfer_order SET status=#{to}, updated_at=SYSUTCDATETIME() WHERE id=#{id} AND assigned_driver_id=#{driverId} AND assigned_company_id=#{companyId} AND status=#{from}")
    int advance(@Param("id") long id, @Param("companyId") long companyId, @Param("driverId") long driverId, @Param("from") String from, @Param("to") String to);

    /**
     * 取消订单。
     *
     * <p>条件更新带上 {@code status = #{from}}，与项目其它状态迁移（{@code confirm}、
     * {@code dispatch}、{@code advance}）保持一致：并发下只有一个请求能改成功，
     * 其余请求受影响行数为 0，由调用方翻译成"状态已变化，请刷新"。
     *
     * <p>{@code cancel_reason} 列在 01-schema.sql 中已预留，此前没有任何代码写入。
     */
    @Update("UPDATE dbo.transfer_order SET status='CANCELLED', cancel_reason=#{reason}, next_dispatch_at=NULL, dispatch_wait_reason=NULL, updated_at=SYSUTCDATETIME() "
            + "WHERE id=#{id} AND status=#{from}")
    int cancel(@Param("id") long id, @Param("from") String from, @Param("reason") String reason);

    @Update("UPDATE dbo.transfer_order SET dest_address=#{destination}, dest_lat=#{latitude,jdbcType=DECIMAL}, dest_lng=#{longitude,jdbcType=DECIMAL}, updated_at=SYSUTCDATETIME() WHERE id=#{id} AND status='ON_BOARD'")
    int reroute(@Param("id") long id, @Param("destination") String destination,
                @Param("latitude") Double latitude, @Param("longitude") Double longitude);

    @Update("UPDATE dbo.transfer_order SET status='TERMINATED', updated_at=SYSUTCDATETIME() WHERE id=#{id} AND status='ON_BOARD'")
    int terminate(long id);

    /**
     * 费用结算：写入实收金额、空驶费标记与费用备注。
     *
     * <p>条件 {@code status='COMPLETED' AND actual_amount IS NULL} 保证：
     * <ul>
     *   <li>只有已送达的订单可结算；</li>
     *   <li>只能结算一次，重复提交返回 0 行，避免金额被覆盖。</li>
     * </ul>
     */
    @Update("UPDATE dbo.transfer_order SET actual_amount=#{actualAmount}, may_charge_empty_run=#{emptyRunFee}, "
            + "fee_remark=#{feeRemark}, billed_km=#{billedKm,jdbcType=DECIMAL}, updated_at=SYSUTCDATETIME() "
            + "WHERE id=#{id} AND status='COMPLETED' AND actual_amount IS NULL")
    int settle(@Param("id") long id,
               @Param("actualAmount") BigDecimal actualAmount,
               @Param("emptyRunFee") boolean emptyRunFee,
               @Param("feeRemark") String feeRemark, @Param("billedKm") BigDecimal billedKm);

    /** 判断订单是否已结算，用于给出比"状态已变化"更准确的错误提示。 */
    @Select("SELECT COUNT(*) FROM dbo.transfer_order WHERE id = #{id} AND actual_amount IS NOT NULL")
    int settled(long id);

    /**
     * 查询报价已超时、仍停留在待报价/报价中的订单。
     *
     * <p>超时判定不落库、按 {@code created_at + ttl} 实时计算，避免为"截止时间"再引入一列
     * （引入列后一旦调整 TTL，存量订单的截止时间会与配置脱节）。
     *
     * <p>注意：本条 {@code @Select} <b>没有</b> {@code <script>} 包裹，MyBatis 不会按 XML 解析，
     * 因此这里必须写普通的 {@code <}，而不是 {@code &lt;} ——
     * 与 {@code FILTER} 那种会被塞进 {@code <script>} 的片段规则相反。
     *
     * <p>走 {@code IX_order_pool(status, service_level, created_at)} 的前缀，代价可控。
     */
    @Select("""
        SELECT TOP (#{batchSize}) id, status, created_at
        FROM dbo.transfer_order
        WHERE status IN ('PENDING_QUOTE', 'QUOTING')
          AND created_at < DATEADD(HOUR, -#{ttlHours}, SYSUTCDATETIME())
        ORDER BY id
        """)
    List<TransferOrder> findExpiredQuoting(@Param("ttlHours") int ttlHours, @Param("batchSize") int batchSize);
}
