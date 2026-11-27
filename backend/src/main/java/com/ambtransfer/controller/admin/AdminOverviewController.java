package com.ambtransfer.controller.admin;

import com.ambtransfer.dao.db.system.OverviewMapper;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/overview")
public class AdminOverviewController {
    private final OverviewMapper mapper;
    public AdminOverviewController(OverviewMapper mapper) { this.mapper = mapper; }

    private LocalDate today() { return LocalDate.now(ZoneId.of("Asia/Shanghai")); }

    @GetMapping
    public Map<String, Long> overview() { return mapper.overview(today()); }

    /**
     * 订单统计看板：状态分布、核心指标、近 7 日趋势、车行中标排行。
     *
     * <p>阶段 5 统计增强新增。原有 {@code GET /api/admin/overview} 只返回车行与车辆计数，
     * 没有任何订单维度的数据，管理员看不出"订单积压在哪一环""哪些车行真的中标""收支是否对得上"。
     *
     * <p>所有查询走同一时区口径（Asia/Shanghai），与项目其余日期逻辑保持一致。
     */
    @GetMapping("/orders")
    public Map<String, Object> orderOverview() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("summary", mapper.orderSummary());
        result.put("statusDistribution", mapper.orderStatusDistribution());
        result.put("dailyTrend", mapper.dailyTrend(today()));
        result.put("companyRanking", mapper.companyRanking());
        return result;
    }

    /** 单独暴露趋势，便于前端做时间范围切换而不用拉全量看板数据。 */
    @GetMapping("/orders/trend")
    public List<Map<String, Object>> trend() {
        return mapper.dailyTrend(today());
    }
}
