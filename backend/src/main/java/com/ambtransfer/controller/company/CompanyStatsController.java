package com.ambtransfer.controller.company;

import com.ambtransfer.dao.db.company.CompanyMapper;
import com.ambtransfer.dao.db.order.RatingMapper;
import com.ambtransfer.dao.db.system.CompanyStatsMapper;
import com.ambtransfer.exception.ApiException;
import com.ambtransfer.security.UserPrincipal;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 车行经营看板。
 *
 * <p>数据全部按当前登录账号的 {@code companyId} 过滤，调度员看不到其他车行的经营数据。
 * 这比在管理端看全平台统计更贴近车行实际关心的问题：中标率、履约量、收入、用户口碑。
 */
@RestController
@RequestMapping("/api/company/stats")
public class CompanyStatsController {
    private final CompanyStatsMapper stats;
    private final RatingMapper ratings;
    private final CompanyMapper companies;

    public CompanyStatsController(CompanyStatsMapper stats, RatingMapper ratings, CompanyMapper companies) {
        this.stats = stats;
        this.ratings = ratings;
        this.companies = companies;
    }

    private LocalDate today() { return LocalDate.now(ZoneId.of("Asia/Shanghai")); }

    @GetMapping
    public Map<String, Object> stats(@AuthenticationPrincipal UserPrincipal user) {
        Long companyId = user.companyId();
        if (companyId == null) throw ApiException.notFound();

        var company = companies.find(companyId);
        if (company == null) throw ApiException.notFound();

        Map<String, Object> orders = stats.orderSummary(companyId);
        Map<String, Object> quotes = stats.quoteSummary(companyId);

        // 中标率 = 中标报价数 / 总报价数，分母为 0 时给 0 而不是 null
        long bidCount = asLong(quotes.get("bidCount"));
        long wonQuotes = asLong(quotes.get("wonQuotes"));
        double winRate = bidCount == 0 ? 0 : BigDecimal.valueOf(wonQuotes)
            .divide(BigDecimal.valueOf(bidCount), 4, RoundingMode.HALF_UP)
            .multiply(BigDecimal.valueOf(100))
            .setScale(1, RoundingMode.HALF_UP)
            .doubleValue();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("company", Map.of(
            "id", company.id,
            "name", company.name,
            "auditStatus", company.auditStatus,
            "licenseExpireAt", company.licenseExpireAt == null ? "" : company.licenseExpireAt.toString()
        ));
        result.put("orders", orders);
        result.put("quotes", quotes);
        result.put("winRate", winRate);
        result.put("rating", ratings.companySummary(companyId));
        result.put("recentRatings", ratings.companyRecentRatings(companyId));
        result.put("dailyTrend", stats.dailyTrend(companyId, today()));
        return result;
    }

    private long asLong(Object value) {
        return value == null ? 0L : ((Number) value).longValue();
    }
}
