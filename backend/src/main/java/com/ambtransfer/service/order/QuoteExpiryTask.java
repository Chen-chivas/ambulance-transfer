package com.ambtransfer.service.order;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 报价超时扫描任务。
 *
 * <p>每隔 {@code app.quote.sweep-interval-ms}（默认 60 秒）检查一次，
 * 把超过 {@code app.quote.ttl-hours} 仍无人中标的订单自动关闭。
 *
 * <p>为什么不把扫描放进接口：报价超时与用户操作无关，靠前端轮询或人工点按钮
 * 都无法保证"到期即失效"，必须有服务端定时驱动。
 *
 * <p>容错：数据库不可用等异常只记录警告，不向上抛出 —— 定时任务抛异常会
 * 污染日志且不会重试，而下一轮扫描自然会重试。
 */
@Component
public class QuoteExpiryTask {
    private static final Logger LOG = LoggerFactory.getLogger(QuoteExpiryTask.class);

    private final OrderService orders;
    private final int ttlHours;

    public QuoteExpiryTask(OrderService orders, @Value("${app.quote.ttl-hours:24}") int ttlHours) {
        this.orders = orders;
        this.ttlHours = ttlHours;
    }

    @Scheduled(fixedDelayString = "${app.quote.sweep-interval-ms:60000}",
               initialDelayString = "${app.quote.sweep-initial-delay-ms:30000}")
    public void sweepExpiredQuotes() {
        if (ttlHours <= 0) return;
        try {
            int closed = orders.closeExpiredQuotes();
            if (closed > 0) {
                LOG.info("quote expiry sweep: closed {} expired order(s) (ttl={}h)", closed, ttlHours);
            }
        } catch (RuntimeException e) {
            LOG.warn("quote expiry sweep failed: {}", e.getClass().getSimpleName());
        }
    }
}
