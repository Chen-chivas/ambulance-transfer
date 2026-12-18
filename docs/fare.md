# 非急救转运计费与履约

当前提供可配置的演示费率。公开搜索摘要中，[乐清市公示](https://www.yueqing.gov.cn/col/col1229887933/art/2026/art_b94cee2d0ab24f18b297e0bbffa75707.html)提到 100 元含 5 公里、超出 7 元/公里，[温州市卫健委公示](https://wjw.wenzhou.gov.cn/art/2025/3/21/art_1229535695_58918817.html)提到 240 元含 5 公里、超出 16 元/公里。未能核验两份全文的适用条件。将两组数字分别用于基础型和监护型是本项目的演示设定，不代表成都核定价格。正式使用前须按本地适用规则与运营方核实。

| 服务 | 起步费 | 超程单价 | 载客 12.5 公里示例 |
| --- | ---: | ---: | ---: |
| 基础型 | 100 元 | 7 元/公里 | 152.50 元 |
| 监护型 | 240 元 | 16 元/公里 | 360.00 元 |

应收 = 起步费 + max(载客公里数 − 5, 0) × 超程单价。里程最多两位小数，金额四舍五入至分。默认不另加接驾、空驶、夜间、楼层、耗材和等待费用。若线下发生经确认的费用或减免，由结算人填写实收总额并注明原因。系统记录收款结果，未接入在线支付。

## 操作步骤

1. 顾客选点，确认按两点直线距离计算的预估金额。新自动订单保存下单时的里程和费率。改送后仍保留原预估，按实际载客里程核价。报价订单和升级前的订单沿用原来的人工结算。
2. 系统自动派车，司机在任务详情确认出发、到达、上车、送达。小程序可以打电话给联系人、打开相应地点导航。离开详情页后位置共享会停止，返回时需重新开启。送达时可以上报从患者上车至交接的里程。
3. 管理员在 PC「订单监管」或所属车行调度员在「派车调度」筛选已完成订单，查看详情并选择「费用结算」。核对载客里程，确认实际收款后填写实收。调整上报里程、偏离应收金额或加收空驶费需填写备注。结算只能提交一次。
4. 顾客可在已完成订单查看费用并提交一次 1 至 5 星评价。未结算时显示待核价，司机送达不代表已收款。

## 参数和接口

在 Spring Boot 的 `app.fare` 下可配置 `included-km`、`basic-base`、`basic-rate`、`monitor-base`、`monitor-rate`。重启后对新单生效。数据库升级使用 `scripts/sqlserver/06-transfer-fare.sql`。

- `POST /api/customer/orders/estimate` 接收 `serviceLevel, originLat, originLng, destLat, destLng`，只返回预估，不生成订单。
- `POST /api/driver/tasks/{id}/complete?reportedKm=12.50` 可选上报里程。没有读数时，交由调度核查。
- `POST /api/admin/orders/{id}/settle` 或 `POST /api/company/orders/{id}/settle` 对新计费订单示例为 `{"billedKm":12.50,"actualAmount":152.50,"emptyRunFee":false,"feeRemark":""}`。
- `POST /api/customer/orders/{id}/rating` 仅限下单顾客本人，示例为 `{"score":5,"comment":"准时"}`。
