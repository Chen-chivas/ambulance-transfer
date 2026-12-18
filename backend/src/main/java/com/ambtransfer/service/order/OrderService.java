package com.ambtransfer.service.order;

import com.ambtransfer.dao.db.company.CompanyMapper;
import com.ambtransfer.dao.db.order.*;
import com.ambtransfer.dto.request.*;
import com.ambtransfer.dto.response.PageResult;
import com.ambtransfer.entity.*;
import com.ambtransfer.exception.*;
import com.ambtransfer.security.UserPrincipal;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderService {
    private final OrderMapper orders;
    private final QuoteMapper quotes;
    private final OrderLogMapper logs;
    private final CompanyMapper companies;
    private final RatingMapper ratings;
    private final JdbcTemplate jdbc;
    /** 报价有效期（小时），<= 0 表示不限制 */
    private final int quoteTtlHours;
    private final int sweepBatchSize;

    public OrderService(OrderMapper orders, QuoteMapper quotes, OrderLogMapper logs, CompanyMapper companies,
                        RatingMapper ratings, JdbcTemplate jdbc,
                        @Value("${app.quote.ttl-hours:24}") int quoteTtlHours,
                        @Value("${app.quote.sweep-batch-size:200}") int sweepBatchSize) {
        this.orders = orders; this.quotes = quotes; this.logs = logs; this.companies = companies;
        this.ratings = ratings; this.jdbc = jdbc;
        this.quoteTtlHours = quoteTtlHours; this.sweepBatchSize = sweepBatchSize;
    }

    private LocalDate today() { return LocalDate.now(ZoneId.of("Asia/Shanghai")); }
    public record Detail(TransferOrder order, List<Quote> quotes, List<OrderStatusLog> timeline, OrderRating rating) {}

    /**
     * 填充报价截止与超时标记（计算字段，不入库）。
     *
     * <p>只有仍处于 {@code PENDING_QUOTE} / {@code QUOTING} 的订单才有"报价截止"语义，
     * 其它状态不返回这两个字段，避免前端误显示倒计时。
     */
    private void applyQuoteDeadline(TransferOrder order) {
        if (order == null || order.createdAt == null) return;
        boolean quoting = "PENDING_QUOTE".equals(order.status) || "QUOTING".equals(order.status);
        if (!quoting || quoteTtlHours <= 0) {
            order.quoteDeadline = null;
            order.quoteExpired = Boolean.FALSE;
            return;
        }
        order.quoteDeadline = order.createdAt.plus(Duration.ofHours(quoteTtlHours));
        order.quoteExpired = LocalDateTime.now(ZoneId.of("Asia/Shanghai")).isAfter(order.quoteDeadline);
    }

    public PageResult<TransferOrder> list(OrderQuery query, String view, UserPrincipal user) {
        Long companyId = user.companyId();
        query.keyword = query.keyword.trim();
        LocalDate day = today();
        var items = orders.list(query, view, user.id(), companyId, day).stream().map(TransferOrder::new).toList();
        for (var item : items) {
            if (List.of("POOL", "MINE", "ASSIGNED").contains(view) && item.assignedCompanyId != null && !companyId.equals(item.assignedCompanyId)) hideAssignment(item);
            if ("DRIVER".equals(view)) { item.myQuoteId = null; item.myAmount = null; item.myQuoteStatus = null; }
            applyQuoteDeadline(item);
        }
        return new PageResult<>(items, orders.count(query, view, user.id(), companyId, day), query.page, query.size);
    }

    private TransferOrder accessible(long id, String view, UserPrincipal user) {
        TransferOrder order = orders.find(id);
        if (order == null) throw ApiException.notFound();
        if ("MOCK".equals(view) && orders.owns(id, user.id()) == 0) throw ApiException.notFound();
        if ("DRIVER".equals(view) && (!user.id().equals(order.assignedDriverId) || !user.companyId().equals(order.assignedCompanyId))) throw ApiException.notFound();
        if ("COMPANY".equals(view) && !user.companyId().equals(order.assignedCompanyId)
            && quotes.own(id, user.companyId()) == null && orders.visibleInPool(id, user.companyId(), today()) == 0) throw ApiException.notFound();
        return order;
    }

    @Transactional(readOnly = true)
    public Detail detail(long id, String view, UserPrincipal user) {
        // Serialize the short detail read with writers so status, quotes and logs form one snapshot.
        if (orders.lock(id) == null) throw ApiException.notFound();
        var order = new TransferOrder(accessible(id, view, user));
        boolean company = "COMPANY".equals(view);
        if (company && order.assignedCompanyId != null && !user.companyId().equals(order.assignedCompanyId)) {
            hideAssignment(order);
        }
        boolean driver = "DRIVER".equals(view);
        boolean includeExceptions = driver || (company && user.companyId().equals(order.assignedCompanyId));
        applyQuoteDeadline(order);
        return new Detail(order, driver ? List.of() : quotes.list(id, company ? user.companyId() : null, today()),
            logs.list(id, company || driver, includeExceptions), ratings.findByOrder(id));
    }

    private void hideAssignment(TransferOrder order) {
        order.assignedVehicleId = null; order.assignedDriverId = null; order.assignedNurseId = null;
        order.assignedPlateNo = null; order.assignedDriverName = null; order.assignedNurseName = null;
    }

    @Transactional
    public TransferOrder create(OrderRequests.Create request, UserPrincipal user) {
        if (request.originAddress().trim().equals(request.destAddress().trim())) throw new BusinessException("起点与终点不能相同");
        var order = new TransferOrder();
        order.orderNo = "TR" + UUID.randomUUID().toString().replace("-", "").toUpperCase(java.util.Locale.ROOT);
        order.userName = request.userName().trim(); order.userPhone = request.userPhone().trim();
        order.originAddress = request.originAddress().trim(); order.destAddress = request.destAddress().trim();
        order.serviceLevel = request.serviceLevel(); order.patientNote = request.patientNote() == null ? null : request.patientNote().trim();
        orders.insert(order);
        log(order.id, null, "PENDING_QUOTE", "MOCK_USER", user.id(), "STATUS_CHANGE", "创建模拟转运订单");
        return orders.find(order.id);
    }

    // Order -> company -> matching vehicle is the shared lock order for quoting and selecting.
    private void ensureEligible(long companyId, String serviceLevel) {
        var company = companies.lock(companyId);
        if (company == null || !"APPROVED".equals(company.auditStatus) || company.licenseExpireAt == null || company.licenseExpireAt.isBefore(today())) {
            throw new BusinessException("车行资质未通过或已过期，暂不能报价或中标");
        }
        List<Long> available = jdbc.queryForList("SELECT TOP (1) id FROM dbo.vehicle WITH (UPDLOCK, HOLDLOCK) WHERE company_id = ? AND service_level = ? AND status = 'IDLE' ORDER BY id", Long.class, companyId, serviceLevel);
        if (available.isEmpty()) throw new BusinessException("车行暂无匹配服务等级的空闲车辆");
    }

    @Transactional
    public Quote bid(long id, OrderRequests.Bid request, UserPrincipal user) {
        var order = orders.lock(id);
        if (order == null) throw ApiException.notFound();
        if (!List.of("PENDING_QUOTE", "QUOTING").contains(order.status)) throw new BusinessException("订单已结束报价，请刷新");
        if (quoteExpired(order)) throw new BusinessException("该订单报价已超过有效期（" + quoteTtlHours + " 小时），不再接受新的报价");
        ensureEligible(user.companyId(), order.serviceLevel);
        var quote = quotes.own(id, user.companyId());
        boolean updating = quote != null;
        if (quote == null) { quote = new Quote(); quote.orderId = id; quote.companyId = user.companyId(); }
        else if (!"PENDING".equals(quote.status)) throw new BusinessException("报价已处理，不能修改");
        quote.amount = request.amount(); quote.remark = request.remark() == null ? null : request.remark().trim();
        if (updating) {
            if (quotes.update(quote) != 1) throw new BusinessException("报价已变化，请刷新");
        } else quotes.insert(quote);
        if ("PENDING_QUOTE".equals(order.status)) {
            OrderStateMachine.validate(com.ambtransfer.enums.OrderStatus.PENDING_QUOTE, com.ambtransfer.enums.OrderStatus.QUOTING);
            if (orders.startQuoting(id) != 1) throw new BusinessException("订单状态已变化，请刷新");
            log(id, "PENDING_QUOTE", "QUOTING", "DISPATCHER", user.id(), "STATUS_CHANGE", "收到首次有效报价");
        }
        log(id, "QUOTING", "QUOTING", "DISPATCHER", user.id(), "FEE_CHANGE", (updating ? "更新" : "提交") + "车行报价：" + user.companyId() + "，金额 " + quote.amount.toPlainString());
        return quotes.list(id, user.companyId(), today()).getFirst();
    }

    @Transactional
    public TransferOrder select(long id, OrderRequests.Select request, UserPrincipal user) {
        var order = orders.lock(id);
        if (order == null || orders.owns(id, user.id()) == 0) throw ApiException.notFound();
        if (quoteExpired(order)) throw new BusinessException("该订单报价已超过有效期（" + quoteTtlHours + " 小时），无法选定车行");
        OrderStateMachine.validate(com.ambtransfer.enums.OrderStatus.valueOf(order.status), com.ambtransfer.enums.OrderStatus.CONFIRMED);
        var winner = quotes.find(id, request.quoteId());
        if (winner == null) throw ApiException.notFound();
        if (!"PENDING".equals(winner.status)) throw new BusinessException("报价已处理，请刷新");
        if (winner.amount.compareTo(request.amount()) != 0) throw new BusinessException("报价金额已更新，请刷新后重新确认");
        ensureEligible(winner.companyId, order.serviceLevel);
        if (orders.confirm(id, winner.companyId, winner.amount) != 1) throw new BusinessException("订单已被处理，请刷新");
        quotes.settle(id, winner.id);
        log(id, "QUOTING", "CONFIRMED", "MOCK_USER", user.id(), "STATUS_CHANGE", "选定车行 " + winner.companyId + "，确认金额 " + winner.amount.toPlainString());
        return orders.find(id);
    }

    private void log(long orderId, String from, String to, String type, Long operatorId, String event, String remark) {
        var log = new OrderStatusLog();
        log.orderId = orderId; log.fromStatus = from; log.toStatus = to; log.operatorType = type; log.operatorId = operatorId; log.eventType = event; log.remark = remark;
        logs.insert(log);
    }

    /**
     * 取消订单。
     *
     * <p>补上阶段 4 的核心缺口：在本次改动之前 {@link OrderStateMachine} 虽然允许
     * 各状态迁移到 {@code CANCELLED}，但没有任何入口能触发取消，导致订单一旦派车就
     * 永远停在途中状态，车辆也一直被占用。
     *
     * <p>权限规则（默认拒绝，与 SecurityConfig 的风格一致）：
     * <ul>
     *   <li><b>管理员</b>：可取消任何未完成订单（{@code PENDING_QUOTE} ~ {@code ARRIVED}），
     *       用于处理异常终止；</li>
     *   <li><b>模拟下单创建者</b>：只能取消<b>未派车</b>的订单
     *       （{@code PENDING_QUOTE} / {@code QUOTING} / {@code CONFIRMED}），
     *       与架构文档"患者上车后不允许普通取消"的约定一致；</li>
     *   <li>其他角色：一律 404，避免暴露订单是否存在。</li>
     * </ul>
     *
     * <p>{@code ON_BOARD} 之后状态机不允许迁移到 {@code CANCELLED}，因此已上车订单
     * 通过途中改送或异常终止处理。
     */
    @Transactional
    public TransferOrder cancel(long id, OrderRequests.Cancel request, UserPrincipal user) {
        var order = orders.lock(id);
        if (order == null) throw ApiException.notFound();

        if (List.of("COMPLETED", "CANCELLED", "TERMINATED").contains(order.status)) {
            throw new BusinessException("订单已结束（" + order.status + "），无法取消");
        }

        boolean admin = "ADMIN".equals(user.role());
        boolean owner = orders.owns(id, user.id()) > 0;
        if (!admin) {
            if (!owner) throw ApiException.notFound();
            if (!List.of("WAITING_DISPATCH", "PENDING_QUOTE", "QUOTING", "CONFIRMED").contains(order.status)) {
                throw new BusinessException("车辆已派出，请联系管理员处理取消");
            }
        }

        OrderStateMachine.validate(com.ambtransfer.enums.OrderStatus.valueOf(order.status),
            com.ambtransfer.enums.OrderStatus.CANCELLED);

        String reason = request.reason().trim();
        if (order.assignedVehicleId != null && order.assignedCompanyId != null) releaseVehicle(order, "IDLE");
        if (orders.cancel(id, order.status, reason) != 1) {
            throw new BusinessException("订单状态已变化，请刷新后重试");
        }

        log(id, order.status, "CANCELLED", admin ? "ADMIN" : "MOCK_USER", user.id(),
            "STATUS_CHANGE", "取消订单：" + reason);
        return orders.find(id);
    }

    private TransferOrder onboardOrder(long id, UserPrincipal user) {
        var order = orders.lock(id);
        if (order == null || !("ADMIN".equals(user.role()) || ("DISPATCHER".equals(user.role())
                && user.companyId() != null && user.companyId().equals(order.assignedCompanyId)))) {
            throw ApiException.notFound();
        }
        if (!"ON_BOARD".equals(order.status)) throw new BusinessException("仅患者已上车的订单可登记途中处置");
        return order;
    }

    @Transactional
    public TransferOrder reroute(long id, OrderRequests.Reroute request, UserPrincipal user) {
        var order = onboardOrder(id, user);
        String destination = request.destination().trim();
        if (destination.equals(order.destAddress)) throw new BusinessException("请填写新的目的地");
        if ((request.latitude() == null) != (request.longitude() == null)) {
            throw new BusinessException("请同时填写目的地经纬度");
        }
        if (orders.reroute(id, destination, request.latitude(), request.longitude()) != 1) {
            throw new BusinessException("订单已变化，请刷新后重试");
        }
        log(id, order.status, order.status, user.role(), user.id(), "TRIP_EXCEPTION",
            "途中改送：" + order.destAddress + " → " + destination + "；原因：" + request.reason().trim());
        return orders.find(id);
    }

    @Transactional
    public TransferOrder terminate(long id, OrderRequests.Terminate request, UserPrincipal user) {
        var order = onboardOrder(id, user);
        OrderStateMachine.validate(com.ambtransfer.enums.OrderStatus.ON_BOARD, com.ambtransfer.enums.OrderStatus.TERMINATED);
        boolean ready = Boolean.TRUE.equals(request.vehicleReady());
        releaseVehicle(order, ready ? "IDLE" : "MAINTENANCE");
        if (orders.terminate(id) != 1) throw new BusinessException("订单已变化，请刷新后重试");
        log(id, order.status, "TERMINATED", user.role(), user.id(), "TRIP_EXCEPTION",
            "异常终止：" + request.reason().trim() + "；交接结果：" + request.handover().trim()
                + "；车辆：" + (ready ? "可重新派车" : "进入维护，检查后恢复"));
        return orders.find(id);
    }

    private void releaseVehicle(TransferOrder order, String status) {
        if (order.assignedCompanyId == null || order.assignedVehicleId == null
                || companies.lock(order.assignedCompanyId) == null
                || jdbc.update("UPDATE dbo.vehicle SET status=?, updated_at=SYSUTCDATETIME() WHERE id=? AND company_id=? AND status='TASK'",
                    status, order.assignedVehicleId, order.assignedCompanyId) != 1) {
            throw new BusinessException("释放任务车辆失败，请检查车辆状态");
        }
    }

    /**
     * 费用结算：确认实收金额、空驶费与费用备注。
     *
     * <p>补上阶段 5 的缺口：{@code actual_amount} / {@code fee_remark} /
     * {@code may_charge_empty_run} 三列建表时就有，但此前没有任何代码写入，
     * 因此系统只知道"报价多少"，不知道"实际收了多少"。
     *
     * <p>权限：管理员，或中标车行的调度员。
     */
    @Transactional
    public TransferOrder settle(long id, OrderRequests.Settle request, UserPrincipal user) {
        var order = orders.lock(id);
        if (order == null) throw ApiException.notFound();

        boolean admin = "ADMIN".equals(user.role());
        boolean ownCompany = order.assignedCompanyId != null && order.assignedCompanyId.equals(user.companyId());
        if (!admin && (!ownCompany || !"DISPATCHER".equals(user.role()))) throw ApiException.notFound();

        if (!"COMPLETED".equals(order.status)) {
            throw new BusinessException("仅已送达的订单可以结算，当前状态：" + order.status);
        }
        if (orders.settled(id) > 0) {
            throw new BusinessException("该订单已结算，不能重复修改金额");
        }

        BigDecimal actual = request.actualAmount().setScale(2);
        boolean metered = order.fareBase != null;
        if (metered && request.billedKm() == null) throw new BusinessException("请核实并填写实际载客公里数");
        if (!metered && request.billedKm() != null) throw new BusinessException("此订单没有里程费率");
        BigDecimal quoted = metered ? order.fareFor(request.billedKm()) : order.finalAmount;
        boolean changedKm = metered && order.reportedKm != null && order.reportedKm.compareTo(request.billedKm()) != 0;
        // 实收与报价不一致时必须写明原因，否则账目无法追溯。
        if ((changedKm || (metered && request.emptyRunFee()) || (quoted != null && actual.compareTo(quoted) != 0))
            && (request.feeRemark() == null || request.feeRemark().isBlank())) {
            throw new BusinessException("调整里程、金额或收取空驶费时请填写费用备注");
        }

        String remark = request.feeRemark() == null ? null : request.feeRemark().trim();
        if (orders.settle(id, actual, Boolean.TRUE.equals(request.emptyRunFee()), remark, request.billedKm()) != 1) {
            throw new BusinessException("订单状态已变化，请刷新后重试");
        }

        log(id, "COMPLETED", "COMPLETED", admin ? "ADMIN" : "DISPATCHER", user.id(), "FEE_CHANGE",
            (metered ? "费用结算：核实载客 " + request.billedKm() + " 公里，应收 " : "费用结算：报价 ")
                + (quoted == null ? "未定" : quoted.toPlainString())
                + "，实收 " + actual.toPlainString()
                + (Boolean.TRUE.equals(request.emptyRunFee()) ? "，含空驶费" : "")
                + (remark == null ? "" : "，备注：" + remark));
        return orders.find(id);
    }

    /**
     * 订单评价：转运完成后由下单人对中标车行评分。
     *
     * <p>只有下单人本人可以评价，且仅限已完成订单；一个订单只能评价一次
     * （数据库 {@code UQ_rating_order} 唯一约束兜底，这里给出更友好的提示）。
     * 评价同时写入订单时间轴，便于管理员核对服务质量争议。
     */
    @Transactional
    public OrderRating rate(long id, OrderRequests.Rate request, UserPrincipal user) {
        var order = orders.lock(id);
        if (order == null || orders.owns(id, user.id()) == 0) throw ApiException.notFound();

        if (!"COMPLETED".equals(order.status)) {
            throw new BusinessException("仅已完成的订单可以评价，当前状态：" + order.status);
        }
        if (ratings.exists(id) > 0) {
            throw new BusinessException("该订单已评价，不能重复提交");
        }

        String comment = request.comment() == null ? null : request.comment().trim();
        var rating = new OrderRating();
        rating.orderId = id;
        rating.score = request.score();
        rating.comment = comment;
        ratings.insert(rating);

        log(id, "COMPLETED", "COMPLETED", "MOCK_USER", user.id(), "RATING",
            "用户评价：" + request.score() + " 星" + (comment == null || comment.isEmpty() ? "" : "，留言：" + comment));
        return ratings.findByOrder(id);
    }

    /** 订单是否已超过报价有效期。{@code ttlHours <= 0} 表示不限制。 */
    private boolean quoteExpired(TransferOrder order) {
        if (quoteTtlHours <= 0 || order == null || order.createdAt == null) return false;
        return LocalDateTime.now(ZoneId.of("Asia/Shanghai"))
            .isAfter(order.createdAt.plus(Duration.ofHours(quoteTtlHours)));
    }

    /**
     * 关闭已超时的报价订单（由定时任务调用）。
     *
     * <p>补上"报价永久有效"的缺口：原先 {@code PENDING_QUOTE} / {@code QUOTING} 订单
     * 会无限期挂在订单池里，车行反复看到同一批死单，用户也等不到结果。
     *
     * <p>实现要点：
     * <ul>
     *   <li>不引入 {@code quote_deadline} 列，按 {@code created_at + ttl} 实时判定，
     *       调整 TTL 后对所有存量订单立即生效；</li>
     *   <li>逐条用条件更新 {@code WHERE status = 原状态}，并发下只有一方成功；</li>
     *   <li>日志的 {@code operator_type} 记为 {@code SYSTEM}，与人工取消区分；</li>
     *   <li>此类订单尚未派车，无需释放车辆。</li>
     * </ul>
     *
     * @return 本次实际关闭的订单数
     */
    @Transactional
    public int closeExpiredQuotes() {
        if (quoteTtlHours <= 0) return 0;
        var expired = orders.findExpiredQuoting(quoteTtlHours, sweepBatchSize);
        int closed = 0;
        String reason = "报价超时自动关闭（超过 " + quoteTtlHours + " 小时无人中标）";
        for (var order : expired) {
            if (orders.cancel(order.id, order.status, reason) == 1) {
                log(order.id, order.status, "CANCELLED", "SYSTEM", null, "STATUS_CHANGE", reason);
                closed++;
            }
        }
        return closed;
    }

    /**
     * 导出订单为 CSV 文本。
     *
     * <p>筛选条件与列表接口完全一致（复用同一条查询），保证"看到什么就导出什么"。
     * 导出上限 {@value #EXPORT_LIMIT} 行，避免误把全表拉进内存。
     *
     * @param view 视图（ADMIN / POOL / MINE / ASSIGNED），决定数据范围与字段裁剪
     */
    @Transactional(readOnly = true)
    public String exportCsv(OrderQuery query, String view, UserPrincipal user) {
        Long companyId = user.companyId();
        query.keyword = query.keyword.trim();
        query.page = 1;
        query.size = EXPORT_LIMIT;
        LocalDate day = today();
        var items = orders.list(query, view, user.id(), companyId, day).stream().map(TransferOrder::new).toList();

        StringBuilder sb = new StringBuilder(1024);
        sb.append("订单号,创建时间,联系人,联系电话,转运起点,转运终点,服务等级,订单状态,")
          .append("中标车行,已分配车辆,司机,护士,确认金额,实收金额,空驶费,费用备注,取消原因\n");
        for (var o : items) {
            if (List.of("POOL", "MINE", "ASSIGNED").contains(view) && o.assignedCompanyId != null && !companyId.equals(o.assignedCompanyId)) {
                hideAssignment(o);
            }
            sb.append(csv(o.orderNo)).append(',')
              .append(csv(o.createdAt == null ? "" : o.createdAt.toString())).append(',')
              .append(csv(o.userName)).append(',')
              .append(csv(maskPhone(o.userPhone))).append(',')
              .append(csv(o.originAddress)).append(',')
              .append(csv(o.destAddress)).append(',')
              .append(csv("BASIC".equals(o.serviceLevel) ? "基础型" : "监护型")).append(',')
              .append(csv(statusLabel(o.status))).append(',')
              .append(csv(o.assignedCompanyName == null ? "" : o.assignedCompanyName)).append(',')
              .append(csv(o.assignedPlateNo == null ? "" : o.assignedPlateNo)).append(',')
              .append(csv(o.assignedDriverName == null ? "" : o.assignedDriverName)).append(',')
              .append(csv(o.assignedNurseName == null ? "" : o.assignedNurseName)).append(',')
              .append(csv(o.finalAmount == null ? "" : o.finalAmount.toPlainString())).append(',')
              .append(csv(o.actualAmount == null ? "" : o.actualAmount.toPlainString())).append(',')
              .append(csv(Boolean.TRUE.equals(o.mayChargeEmptyRun) ? "是" : "否")).append(',')
              .append(csv(o.feeRemark == null ? "" : o.feeRemark)).append(',')
              .append(csv(o.cancelReason == null ? "" : o.cancelReason)).append('\n');
        }
        return sb.toString();
    }

    /** 导出上限：CSV 是同步下载，太大既慢又占内存。 */
    private static final int EXPORT_LIMIT = 5000;

    /** CSV 字段转义：含逗号、引号或换行时用双引号包裹，内部引号翻倍。 */
    private static String csv(String value) {
        if (value == null) return "";
        boolean needQuote = value.indexOf(',') >= 0 || value.indexOf('"') >= 0
            || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0;
        String escaped = value.replace("\"", "\"\"");
        return needQuote ? "\"" + escaped + "\"" : escaped;
    }

    /** 导出文件里对手机号做脱敏，避免对账表格外泄患者联系方式。 */
    private static String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) return phone == null ? "" : phone;
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    private static String statusLabel(String status) {
        return switch (status == null ? "" : status) {
            case "WAITING_DISPATCH" -> "正在自动匹配";
            case "PENDING_QUOTE" -> "等待报价";
            case "QUOTING" -> "报价中";
            case "CONFIRMED" -> "已确认";
            case "DISPATCHED" -> "已派车";
            case "EN_ROUTE" -> "前往上车点";
            case "ARRIVED" -> "已到上车点";
            case "ON_BOARD" -> "患者已上车";
            case "COMPLETED" -> "已完成";
            case "CANCELLED" -> "已取消";
            case "TERMINATED" -> "异常终止";
            default -> status == null ? "" : status;
        };
    }
}
