package com.ambtransfer.controller.admin;

import com.ambtransfer.controller.CsvResponses;
import com.ambtransfer.dto.request.OrderQuery;
import com.ambtransfer.dto.request.OrderRequests;
import com.ambtransfer.dto.response.PageResult;
import com.ambtransfer.entity.TransferOrder;
import com.ambtransfer.security.UserPrincipal;
import com.ambtransfer.service.order.OrderService;
import com.ambtransfer.service.order.AutoDispatchService;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin")
public class AdminOrderController {
    private final OrderService orders;
    private final AutoDispatchService dispatch;
    private final boolean mockEnabled;
    public AdminOrderController(OrderService orders, AutoDispatchService dispatch,
            @Value("${app.mock-orders.enabled:false}") boolean mockEnabled) {
        this.orders = orders;
        this.dispatch = dispatch;
        this.mockEnabled = mockEnabled;
    }

    @GetMapping("/features")
    public Map<String, Boolean> features() { return Map.of("mockOrdersEnabled", mockEnabled); }

    @GetMapping("/orders")
    public PageResult<TransferOrder> list(@Valid @ModelAttribute OrderQuery query, @AuthenticationPrincipal UserPrincipal user) { return orders.list(query, "ADMIN", user); }

    /**
     * 导出订单为 CSV。
     *
     * <p>筛选条件与 {@code GET /admin/orders} 完全一致，导出上限 5000 行。
     * 响应带 UTF-8 BOM，Excel 直接双击打开不会出现中文乱码。
     */
    @GetMapping("/orders/export")
    public ResponseEntity<byte[]> export(@Valid @ModelAttribute OrderQuery query,
                                         @AuthenticationPrincipal UserPrincipal user) {
        String csv = orders.exportCsv(query, "ADMIN", user);
        return CsvResponses.download(csv, "orders-" + LocalDate.now() + ".csv");
    }

    @GetMapping("/orders/{id}")
    public OrderService.Detail detail(@PathVariable long id, @AuthenticationPrincipal UserPrincipal user) { return orders.detail(id, "ADMIN", user); }

    @PostMapping("/orders/{id}/retry-dispatch")
    public TransferOrder retryDispatch(@PathVariable long id) {
        return dispatch.retryOrder(id);
    }

    /** 管理员取消订单（异常终止，含途中订单，会释放车辆）。 */
    @PostMapping("/orders/{id}/cancel")
    public TransferOrder cancel(@PathVariable long id,
                                @Valid @RequestBody OrderRequests.Cancel request,
                                @AuthenticationPrincipal UserPrincipal user) {
        return orders.cancel(id, request, user);
    }

    /** 管理员对已送达订单做费用结算。 */
    @PostMapping("/orders/{id}/settle")
    public TransferOrder settle(@PathVariable long id,
                                @Valid @RequestBody OrderRequests.Settle request,
                                @AuthenticationPrincipal UserPrincipal user) {
        return orders.settle(id, request, user);
    }

    @PostMapping("/orders/{id}/reroute")
    public TransferOrder reroute(@PathVariable long id, @Valid @RequestBody OrderRequests.Reroute request,
                                 @AuthenticationPrincipal UserPrincipal user) {
        return orders.reroute(id, request, user);
    }

    @PostMapping("/orders/{id}/terminate")
    public TransferOrder terminate(@PathVariable long id, @Valid @RequestBody OrderRequests.Terminate request,
                                   @AuthenticationPrincipal UserPrincipal user) {
        return orders.terminate(id, request, user);
    }
}
