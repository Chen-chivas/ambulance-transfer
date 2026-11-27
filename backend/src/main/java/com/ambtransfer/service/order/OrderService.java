package com.ambtransfer.service.order;

import com.ambtransfer.dao.db.company.CompanyMapper;
import com.ambtransfer.dao.db.order.*;
import com.ambtransfer.dto.request.*;
import com.ambtransfer.dto.response.PageResult;
import com.ambtransfer.entity.*;
import com.ambtransfer.exception.*;
import com.ambtransfer.security.UserPrincipal;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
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

    public OrderService(OrderMapper orders, QuoteMapper quotes, OrderLogMapper logs, CompanyMapper companies,
                        RatingMapper ratings, JdbcTemplate jdbc) {
        this.orders = orders; this.quotes = quotes; this.logs = logs; this.companies = companies;
        this.ratings = ratings; this.jdbc = jdbc;
    }

    private LocalDate today() { return LocalDate.now(ZoneId.of("Asia/Shanghai")); }
    public record Detail(TransferOrder order, List<Quote> quotes, List<OrderStatusLog> timeline, OrderRating rating) {}

    public PageResult<TransferOrder> list(OrderQuery query, String view, UserPrincipal user) {
        Long companyId = user.companyId();
        query.keyword = query.keyword.trim();
        LocalDate day = today();
        var items = orders.list(query, view, user.id(), companyId, day).stream().map(TransferOrder::new).toList();
        for (var item : items) {
            if (List.of("POOL", "MINE", "ASSIGNED").contains(view) && item.assignedCompanyId != null && !companyId.equals(item.assignedCompanyId)) hideAssignment(item);
            if ("DRIVER".equals(view)) { item.myQuoteId = null; item.myAmount = null; item.myQuoteStatus = null; }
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
        return new Detail(order, driver ? List.of() : quotes.list(id, company ? user.companyId() : null, today()),
            logs.list(id, company || driver), ratings.findByOrder(id));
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
     * 无法走普通取消，需要专门的异常流程（后续阶段再补充）。
     */
    @Transactional
    public TransferOrder cancel(long id, OrderRequests.Cancel request, UserPrincipal user) {
        var order = orders.lock(id);
        if (order == null) throw ApiException.notFound();

        if (List.of("COMPLETED", "CANCELLED").contains(order.status)) {
            throw new BusinessException("订单已结束（" + order.status + "），无法取消");
        }

        boolean admin = "ADMIN".equals(user.role());
        boolean owner = orders.owns(id, user.id()) > 0;
        if (!admin) {
            if (!owner) throw ApiException.notFound();
            if (!List.of("PENDING_QUOTE", "QUOTING", "CONFIRMED").contains(order.status)) {
                throw new BusinessException("车辆已派出，请联系管理员处理取消");
            }
        }

        OrderStateMachine.validate(com.ambtransfer.enums.OrderStatus.valueOf(order.status),
            com.ambtransfer.enums.OrderStatus.CANCELLED);

        String reason = request.reason().trim();
        if (orders.cancel(id, order.status, reason) != 1) {
            throw new BusinessException("订单状态已变化，请刷新后重试");
        }

        // 已派车（含途中）时车辆处于 TASK，取消必须把车辆放回 IDLE，否则车辆会被永久占用。
        // 人员无需显式释放：StaffMapper.activeTasks 按订单状态统计，CANCELLED 已不计入。
        if (order.assignedVehicleId != null && order.assignedCompanyId != null) {
            jdbc.update("UPDATE dbo.vehicle SET status='IDLE', updated_at=SYSUTCDATETIME() "
                    + "WHERE id=? AND company_id=? AND status='TASK'",
                order.assignedVehicleId, order.assignedCompanyId);
        }

        log(id, order.status, "CANCELLED", admin ? "ADMIN" : "MOCK_USER", user.id(),
            "STATUS_CHANGE", "取消订单：" + reason);
        return orders.find(id);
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
        if (!admin && !ownCompany) throw ApiException.notFound();

        if (!"COMPLETED".equals(order.status)) {
            throw new BusinessException("仅已送达的订单可以结算，当前状态：" + order.status);
        }
        if (orders.settled(id) > 0) {
            throw new BusinessException("该订单已结算，不能重复修改金额");
        }

        BigDecimal actual = request.actualAmount().setScale(2);
        BigDecimal quoted = order.finalAmount;
        // 实收与报价不一致时必须写明原因，否则账目无法追溯。
        if (quoted != null && actual.compareTo(quoted) != 0
            && (request.feeRemark() == null || request.feeRemark().isBlank())) {
            throw new BusinessException("实收金额与报价不一致，请填写费用备注说明原因");
        }

        String remark = request.feeRemark() == null ? null : request.feeRemark().trim();
        if (orders.settle(id, actual, Boolean.TRUE.equals(request.emptyRunFee()), remark) != 1) {
            throw new BusinessException("订单状态已变化，请刷新后重试");
        }

        log(id, "COMPLETED", "COMPLETED", admin ? "ADMIN" : "DISPATCHER", user.id(), "FEE_CHANGE",
            "费用结算：报价 " + (quoted == null ? "未定" : quoted.toPlainString())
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
}
