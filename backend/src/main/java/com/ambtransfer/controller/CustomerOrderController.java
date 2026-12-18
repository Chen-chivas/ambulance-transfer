package com.ambtransfer.controller;

import com.ambtransfer.dto.request.*;
import com.ambtransfer.dto.response.PageResult;
import com.ambtransfer.entity.TransferOrder;
import com.ambtransfer.security.UserPrincipal;
import com.ambtransfer.service.order.*;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/customer/orders")
public class CustomerOrderController {
    private final InstantOrderService instant;
    private final OrderService orders;
    private final FareService fares;
    public CustomerOrderController(InstantOrderService instant,OrderService orders,FareService fares) {
        this.instant=instant; this.orders=orders; this.fares=fares;
    }
    @PostMapping("/estimate")
    public FareService.Estimate estimate(@Valid @RequestBody FareService.Route route) {
        return fares.estimate(route);
    }
    @PostMapping("/{id}/rating")
    public com.ambtransfer.entity.OrderRating rate(@PathVariable long id, @Valid @RequestBody OrderRequests.Rate rating,
            @AuthenticationPrincipal UserPrincipal user) {
        return orders.rate(id, rating, user);
    }
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public TransferOrder create(@Valid @RequestBody InstantOrderRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) UUID requestId,
            @AuthenticationPrincipal UserPrincipal user) {
        return instant.create(request, user, requestId);
    }
    @GetMapping
    public PageResult<TransferOrder> list(@Valid @ModelAttribute OrderQuery q,@AuthenticationPrincipal UserPrincipal user) { return orders.list(q,"MOCK",user); }
    @GetMapping("/export")
    public org.springframework.http.ResponseEntity<byte[]> export(@Valid @ModelAttribute OrderQuery q,@AuthenticationPrincipal UserPrincipal user) {
        return CsvResponses.download(orders.exportCsv(q,"MOCK",user),"my-orders.csv");
    }
    @GetMapping("/{id}")
    public OrderService.Detail detail(@PathVariable long id,@AuthenticationPrincipal UserPrincipal user) { return orders.detail(id,"MOCK",user); }
    @PostMapping("/{id}/cancel")
    public TransferOrder cancel(@PathVariable long id,@Valid @RequestBody OrderRequests.Cancel r,@AuthenticationPrincipal UserPrincipal user) { return orders.cancel(id,r,user); }
}
