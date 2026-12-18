package com.ambtransfer.service.order;

import com.ambtransfer.dao.db.order.*;
import com.ambtransfer.dto.request.InstantOrderRequest;
import com.ambtransfer.entity.*;
import com.ambtransfer.exception.ApiException;
import com.ambtransfer.exception.BusinessException;
import com.ambtransfer.security.UserPrincipal;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class InstantOrderService {
    private static final Logger LOG = LoggerFactory.getLogger(InstantOrderService.class);
    private final OrderMapper orders;
    private final OrderLogMapper logs;
    private final AutoDispatchService dispatch;
    private final TransactionTemplate transaction;
    private final FareService fares;

    public InstantOrderService(OrderMapper orders, OrderLogMapper logs, AutoDispatchService dispatch,
                               PlatformTransactionManager manager, FareService fares) {
        this.fares = fares;
        this.orders=orders; this.logs=logs; this.dispatch=dispatch;
        this.transaction = new TransactionTemplate(manager);
    }

    public TransferOrder create(InstantOrderRequest r, UserPrincipal user) {
        return create(r, user, null);
    }

    public TransferOrder create(InstantOrderRequest r, UserPrincipal user, UUID requestId) {
        if (r.originAddress().trim().equals(r.destAddress().trim())) throw new BusinessException("起点与终点不能相同");
        var o=new TransferOrder();
        UUID number = requestId == null ? UUID.randomUUID()
            : UUID.nameUUIDFromBytes(("instant-order:" + user.id() + ":" + requestId).getBytes(StandardCharsets.UTF_8));
        o.orderNo = "TR" + number.toString().replace("-", "").toUpperCase(Locale.ROOT);
        o.userName=r.userName().trim(); o.userPhone=r.userPhone().trim(); o.originAddress=r.originAddress().trim(); o.destAddress=r.destAddress().trim();
        o.originLat=r.originLat(); o.originLng=r.originLng(); o.destLat=r.destLat(); o.destLng=r.destLng(); o.serviceLevel=r.serviceLevel(); o.patientNote=r.patientNote();
        if (requestId != null) {
            var existing = replay(o.orderNo, user);
            if (existing != null) return existing;
        }
        fares.apply(o);
        try {
            transaction.executeWithoutResult(status -> {
                orders.insertInstant(o);
                var log = new OrderStatusLog();
                log.orderId = o.id;
                log.toStatus = "WAITING_DISPATCH";
                log.operatorType = "MOCK_USER";
                log.operatorId = user.id();
                log.eventType = "STATUS_CHANGE";
                log.remark = "已受理，正在匹配车辆。按直线距离 " + o.estimateKm + " 公里预估 " + o.getEstimatedAmount() + " 元，按核实的载客里程结算";
                logs.insert(log);
            });
        } catch (DuplicateKeyException ex) {
            if (requestId != null) {
                var existing = replay(o.orderNo, user);
                if (existing != null) return existing;
            }
            throw ex;
        }
        // The order and its first log are committed before the best-effort immediate match.
        try { dispatch.match(o.id); }
        catch (TransientDataAccessException ex) {
            LOG.warn("New order {} is queued for automatic dispatch: {}", o.id, ex.getClass().getSimpleName());
        }
        return orders.find(o.id);
    }

    private TransferOrder replay(String orderNo, UserPrincipal user) {
        Long id = orders.findIdByNumber(orderNo);
        if (id == null) return null;
        if (orders.owns(id, user.id()) == 0) throw new ApiException(409, "ORDER_KEY_CONFLICT", "下单编号冲突，请重新提交");
        return orders.find(id);
    }
}
