package com.ambtransfer.service.order;

import com.ambtransfer.enums.OrderStatus;
import com.ambtransfer.exception.BusinessException;
import java.util.Map;
import java.util.Set;
import static com.ambtransfer.enums.OrderStatus.*;

public final class OrderStateMachine {
    private static final Map<OrderStatus, Set<OrderStatus>> TRANSITIONS = Map.ofEntries(
            Map.entry(WAITING_DISPATCH, Set.of(DISPATCHED, CANCELLED)),
            Map.entry(PENDING_QUOTE, Set.of(QUOTING, CANCELLED)),
            Map.entry(QUOTING, Set.of(CONFIRMED, CANCELLED)),
            Map.entry(CONFIRMED, Set.of(DISPATCHED, CANCELLED)),
            Map.entry(DISPATCHED, Set.of(EN_ROUTE, CANCELLED)),
            Map.entry(EN_ROUTE, Set.of(ARRIVED, CANCELLED)),
            Map.entry(ARRIVED, Set.of(ON_BOARD, CANCELLED)),
            Map.entry(ON_BOARD, Set.of(COMPLETED, TERMINATED)),
            Map.entry(COMPLETED, Set.of()),
            Map.entry(CANCELLED, Set.of()),
            Map.entry(TERMINATED, Set.of()));

    private OrderStateMachine() {
    }

    public static void validate(OrderStatus from, OrderStatus to) {
        if (from == null || to == null || !TRANSITIONS.get(from).contains(to)) {
            throw new BusinessException("不允许订单状态从 " + from + " 变更为 " + to);
        }
    }
}
