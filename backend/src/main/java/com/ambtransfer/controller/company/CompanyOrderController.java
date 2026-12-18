package com.ambtransfer.controller.company;

import com.ambtransfer.controller.CsvResponses;
import com.ambtransfer.dto.request.*;
import com.ambtransfer.dto.response.PageResult;
import com.ambtransfer.entity.*;
import com.ambtransfer.exception.BusinessException;
import com.ambtransfer.security.UserPrincipal;
import com.ambtransfer.service.order.OrderService;
import com.ambtransfer.service.order.DispatchService;
import jakarta.validation.Valid;
import java.time.LocalDate;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/company/orders")
public class CompanyOrderController {
    private final OrderService orders;
    private final DispatchService dispatch;
    public CompanyOrderController(OrderService orders, DispatchService dispatch) { this.orders = orders; this.dispatch = dispatch; }

    @GetMapping("/assigned")
    public PageResult<TransferOrder> assigned(@Valid @ModelAttribute OrderQuery query, @AuthenticationPrincipal UserPrincipal user) { return orders.list(query, "ASSIGNED", user); }

    /**
     * 导出本车行相关订单为 CSV。
     *
     * @param tab pool=可报价订单，mine=我的报价，assigned=派车调度（默认）
     */
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@Valid @ModelAttribute OrderQuery query,
                                         @RequestParam(defaultValue = "assigned") String tab,
                                         @AuthenticationPrincipal UserPrincipal user) {
        String view = switch (tab) {
            case "pool" -> "POOL";
            case "mine" -> "MINE";
            case "assigned" -> "ASSIGNED";
            default -> throw new BusinessException("不支持的导出范围：" + tab);
        };
        String csv = orders.exportCsv(query, view, user);
        return CsvResponses.download(csv, "company-orders-" + LocalDate.now() + ".csv");
    }

    @GetMapping("/{id}/resources")
    public DispatchService.Resources resources(@PathVariable long id, @AuthenticationPrincipal UserPrincipal user) { return dispatch.resources(id, user); }

    @PostMapping("/{id}/dispatch")
    public TransferOrder dispatch(@PathVariable long id, @Valid @RequestBody DispatchRequest request, @AuthenticationPrincipal UserPrincipal user) { return dispatch.dispatch(id, request, user); }

    @GetMapping("/pool")
    public PageResult<TransferOrder> pool(@Valid @ModelAttribute OrderQuery query, @AuthenticationPrincipal UserPrincipal user) { return orders.list(query, "POOL", user); }

    @GetMapping("/mine")
    public PageResult<TransferOrder> mine(@Valid @ModelAttribute OrderQuery query, @AuthenticationPrincipal UserPrincipal user) { return orders.list(query, "MINE", user); }

    @GetMapping("/{id}")
    public OrderService.Detail detail(@PathVariable long id, @AuthenticationPrincipal UserPrincipal user) { return orders.detail(id, "COMPANY", user); }

    @PostMapping("/{id}/quotes")
    public Quote bid(@PathVariable long id, @Valid @RequestBody OrderRequests.Bid request, @AuthenticationPrincipal UserPrincipal user) { return orders.bid(id, request, user); }

    /** 中标车行的调度员对已送达订单做费用结算。 */
    @PostMapping("/{id}/settle")
    public TransferOrder settle(@PathVariable long id, @Valid @RequestBody OrderRequests.Settle request, @AuthenticationPrincipal UserPrincipal user) { return orders.settle(id, request, user); }
    @PostMapping("/{id}/reroute")
    public TransferOrder reroute(@PathVariable long id, @Valid @RequestBody OrderRequests.Reroute request,
                                 @AuthenticationPrincipal UserPrincipal user) {
        return orders.reroute(id, request, user);
    }

    @PostMapping("/{id}/terminate")
    public TransferOrder terminate(@PathVariable long id, @Valid @RequestBody OrderRequests.Terminate request,
                                   @AuthenticationPrincipal UserPrincipal user) {
        return orders.terminate(id, request, user);
    }
}
