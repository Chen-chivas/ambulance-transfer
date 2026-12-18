<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useSystemStore } from '../../stores/system'
import { request, messageOf } from '../../api/http'
import type { Overview } from '../../api/business'
import { money, orderLabels, stars, type OrderStatus } from '../../api/orders'

const system = useSystemStore()
const stats = ref<Overview | null>(null)
const statsError = ref('')
const loading = ref(false)

interface OrderSummary {
  totalOrders: number; completedOrders: number; cancelledOrders: number; terminatedOrders: number
  activeOrders: number; settledOrders: number
  quotedRevenue: number; actualRevenue: number
}
interface StatusSlice { status: OrderStatus; total: number }
interface TrendPoint { day: string; orders: number; completed: number; cancelled: number }
interface RankRow { companyId: number; companyName: string; wonOrders: number; quotedRevenue: number; actualRevenue: number; avgScore: number; ratingCount: number }
interface OrderOverview {
  summary: OrderSummary
  statusDistribution: StatusSlice[]
  dailyTrend: TrendPoint[]
  companyRanking: RankRow[]
}

const orders = ref<OrderOverview | null>(null)
const ordersError = ref('')

async function refresh() {
  if (loading.value) return
  loading.value = true; statsError.value = ''; ordersError.value = ''
  await Promise.allSettled([
    system.refresh(),
    (async () => {
      try { stats.value = await request<Overview>('/admin/overview') }
      catch (e) { stats.value = null; statsError.value = messageOf(e) }
    })(),
    (async () => {
      try { orders.value = await request<OrderOverview>('/admin/overview/orders') }
      catch (e) { orders.value = null; ordersError.value = messageOf(e) }
    })(),
  ])
  loading.value = false
}
onMounted(refresh)

const summary = computed(() => orders.value?.summary)
const trend = computed(() => orders.value?.dailyTrend ?? [])
const trendMax = computed(() => Math.max(1, ...trend.value.map((d) => Number(d.orders) || 0)))
const ranking = computed(() => orders.value?.companyRanking ?? [])
const distribution = computed(() =>
  (orders.value?.statusDistribution ?? [])
    .map((s) => ({ status: s.status, total: Number(s.total) || 0 }))
    .filter((s) => s.total > 0))

function barHeight(value: number) { return `${Math.round((Number(value) || 0) / trendMax.value * 100)}%` }
function dayLabel(day: string) { return String(day).slice(5) }

const stages = [
  { title: '环境与骨架', content: '前后端工程、页面导航、连接检查及数据库结构。', current: true },
  { title: '基础资料与权限', content: '登录与角色隔离、车行审核、车辆维护与调度账号。', current: true },
  { title: '下单与报价', content: '模拟下单、资质过滤、订单池、车行报价与用户选标。', current: true },
  { title: '调度与履约', content: '派车、司机节点、订单时间轴与取消流程。', current: true },
  { title: '费用与统计', content: '实收结算、空驶费、订单趋势与车行排行。', current: true },
]
</script>

<template>
  <section class="page-heading">
    <div><div class="eyebrow">DISPATCH WORKSPACE</div><h1>系统概览</h1><p>从一次转运需求，到每一个服务节点。</p></div>
    <el-button :loading="loading" @click="refresh">刷新数据</el-button>
  </section>
  <section class="intro-panel">
    <div><el-tag effect="dark">调度与履约已接入</el-tag><h2>每一程，从可靠的准备开始</h2><p>录入车行、审核资质、维护车辆，为转运调度做好准备。</p><RouterLink to="/admin/companies"><el-button type="primary" class="intro-action">进入车行管理</el-button></RouterLink></div>
    <div class="intro-symbol" aria-hidden="true">+</div>
  </section>
  <el-alert v-if="statsError" :title="statsError" type="error" :closable="false" show-icon class="form-alert" />

  <section class="stats-grid" aria-label="资源统计">
    <el-card shadow="never"><p>入驻车行</p><strong>{{ stats?.companies ?? '—' }}</strong><small>已通过 {{ stats?.approved ?? '—' }} 家</small></el-card>
    <el-card shadow="never"><p>待审核车行</p><strong>{{ stats?.pending ?? '—' }}</strong><RouterLink to="/admin/companies?status=PENDING">前往审核 →</RouterLink></el-card>
    <el-card shadow="never"><p>登记车辆</p><strong>{{ stats?.vehicles ?? '—' }}</strong><small>全部车行车辆总数</small></el-card>
    <el-card shadow="never"><p>空闲车辆</p><strong>{{ stats?.idleVehicles ?? '—' }}</strong><small>车辆状态为空闲</small></el-card>
  </section>

  <div class="section-heading"><h2>订单与费用</h2><span v-if="summary">已结算 {{ summary.settledOrders }} 单</span></div>
  <el-alert v-if="ordersError" :title="ordersError" type="error" :closable="false" show-icon class="form-alert" />
  <section class="stats-grid" aria-label="订单统计">
    <el-card shadow="never"><p>订单总数</p><strong>{{ summary?.totalOrders ?? '—' }}</strong><small>进行中 {{ summary?.activeOrders ?? '—' }} 单</small></el-card>
    <el-card shadow="never"><p>已完成</p><strong>{{ summary?.completedOrders ?? '—' }}</strong><small>已取消 {{ summary?.cancelledOrders ?? '—' }} 单 · 异常终止 {{ summary?.terminatedOrders ?? '—' }} 单</small></el-card>
    <el-card shadow="never"><p>确认报价额</p><strong class="money-value">{{ money(summary?.quotedRevenue ?? null) }}</strong><small>已送达订单的报价合计</small></el-card>
    <el-card shadow="never"><p>实收金额</p><strong class="money-value">{{ money(summary?.actualRevenue ?? null) }}</strong><small>已结算订单的实收合计</small></el-card>
  </section>

  <div class="section-heading"><h2>近 7 日下单趋势</h2><span>按创建时间统计</span></div>
  <el-card shadow="never">
    <el-empty v-if="!trend.length" description="暂无数据" :image-size="70" />
    <div v-else class="trend-bars">
      <div v-for="point in trend" :key="point.day" class="trend-bar">
        <small>{{ Number(point.orders) || 0 }}</small>
        <div class="bar" :class="{ empty: !Number(point.orders) }" :style="{ height: barHeight(point.orders) }" />
        <small>{{ dayLabel(point.day) }}</small>
      </div>
    </div>
  </el-card>

  <div class="section-heading"><h2>订单状态分布</h2><span>按当前状态汇总</span></div>
  <el-card shadow="never">
    <el-empty v-if="!distribution.length" description="暂无订单" :image-size="70" />
    <div v-else style="display:flex;flex-wrap:wrap;gap:10px">
      <el-tag v-for="slice in distribution" :key="slice.status" size="large" effect="plain">
        {{ orderLabels[slice.status] || slice.status }} · {{ slice.total }}
      </el-tag>
    </div>
  </el-card>

  <div class="section-heading"><h2>车行中标排行</h2><span>按中标订单数取前 5</span></div>
  <el-card shadow="never">
    <el-empty v-if="!ranking.length" description="暂无中标记录" :image-size="70" />
    <div v-for="row in ranking" :key="row.companyId" class="rank-row">
      <span class="name">{{ row.companyName }}<small v-if="row.ratingCount" style="margin-left:8px;color:#b8860b">{{ stars(row.avgScore) }}</small></span>
      <span class="count">{{ row.wonOrders }} 单 · 实收 {{ money(row.actualRevenue ?? null) }}</span>
    </div>
  </el-card>

  <section class="connection-grid" aria-label="连接状态">
    <el-card shadow="never">
      <div class="card-top"><span>后端服务</span><el-tag :type="system.backend === 'ok' ? 'success' : 'info'">{{ system.backend === 'ok' ? '已连接' : system.backend === 'error' ? '未连接' : '待检查' }}</el-tag></div>
      <h3>Spring Boot</h3><p>{{ system.backendMessage }}</p>
    </el-card>
    <el-card shadow="never">
      <div class="card-top"><span>业务数据库</span><el-tag :type="system.database === 'ok' ? 'success' : 'info'">{{ system.database === 'ok' ? '已连接' : system.database === 'error' ? '未连接' : '待检查' }}</el-tag></div>
      <h3>SQL Server</h3><p>{{ system.databaseMessage }}</p>
    </el-card>
  </section>
  <div class="section-heading"><h2>建设路线</h2><span v-if="system.checkedAt">最近检查 {{ system.checkedAt }}</span></div>
  <section class="roadmap">
    <article v-for="(stage, index) in stages" :key="stage.title" :class="{ current: stage.current }">
      <div class="stage-number">{{ String(index + 1).padStart(2, '0') }}</div>
      <div><h3>{{ stage.title }}</h3><p>{{ stage.content }}</p></div>
      <el-tag :type="stage.current ? 'success' : 'info'" effect="plain">{{ stage.current ? '已完成' : '待开发' }}</el-tag>
    </article>
  </section>
  <el-alert title="已支持下单、报价、选标、派车、司机履约、订单取消与费用结算。" type="success" :closable="false" show-icon />
</template>
