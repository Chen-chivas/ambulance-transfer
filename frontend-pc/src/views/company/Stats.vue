<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { request, messageOf } from '../../api/http'
import { money, orderTime, stars } from '../../api/orders'

interface CompanyStats {
  company: { id: number; name: string; auditStatus: string; licenseExpireAt: string }
  orders: {
    wonOrders: number; completedOrders: number; cancelledOrders: number; terminatedOrders: number
    activeOrders: number; settledOrders: number
    quotedRevenue: number; actualRevenue: number
  }
  quotes: { bidCount: number; wonQuotes: number; lostQuotes: number; pendingQuotes: number }
  winRate: number
  rating: {
    ratingCount: number; avgScore: number
    score5: number; score4: number; score3: number; score2: number; score1: number
  }
  recentRatings: { id: number; score: number; comment: string | null; createdAt: string; orderNo: string; userName: string }[]
  dailyTrend: { day: string; orders: number; revenue: number }[]
}

const data = ref<CompanyStats | null>(null)
const error = ref('')
const loading = ref(false)

async function refresh() {
  if (loading.value) return
  loading.value = true; error.value = ''
  try { data.value = await request<CompanyStats>('/company/stats') }
  catch (e) { data.value = null; error.value = messageOf(e) }
  finally { loading.value = false }
}
onMounted(refresh)

const trend = computed(() => data.value?.dailyTrend ?? [])
const trendMax = computed(() => Math.max(1, ...trend.value.map((d) => Number(d.orders) || 0)))
function barHeight(value: number) { return `${Math.round((Number(value) || 0) / trendMax.value * 100)}%` }
function dayLabel(day: string) { return String(day).slice(5) }

const dist = computed(() => {
  const r = data.value?.rating
  if (!r) return []
  return [
    { star: 5, count: Number(r.score5) || 0 },
    { star: 4, count: Number(r.score4) || 0 },
    { star: 3, count: Number(r.score3) || 0 },
    { star: 2, count: Number(r.score2) || 0 },
    { star: 1, count: Number(r.score1) || 0 },
  ]
})
const ratingMax = computed(() => Math.max(1, ...dist.value.map((d) => d.count)))
</script>

<template>
  <section class="page-heading">
    <div><div class="eyebrow">OPERATIONS</div><h1>经营统计</h1><p>本车行的中标、履约、收入与用户口碑。</p></div>
    <el-button :loading="loading" @click="refresh">刷新数据</el-button>
  </section>

  <el-alert v-if="error" :title="error" type="error" show-icon :closable="false" class="form-alert" />

  <template v-if="data">
    <el-card shadow="never" class="form-alert">
      <div class="card-top">
        <span>车行资料</span>
        <el-tag :type="data.company.auditStatus === 'APPROVED' ? 'success' : data.company.auditStatus === 'PENDING' ? 'warning' : 'info'">
          {{ data.company.auditStatus === 'APPROVED' ? '资质已通过' : data.company.auditStatus === 'PENDING' ? '待审核' : data.company.auditStatus }}
        </el-tag>
      </div>
      <h3>{{ data.company.name }}</h3>
      <p>资质有效期至 {{ data.company.licenseExpireAt || '未设置' }}</p>
    </el-card>

    <div class="section-heading"><h2>核心指标</h2><span>中标率 = 中标报价 / 总报价</span></div>
    <section class="stats-grid">
      <el-card shadow="never"><p>中标订单</p><strong>{{ data.orders.wonOrders }}</strong><small>已完成 {{ data.orders.completedOrders }} 单</small></el-card>
      <el-card shadow="never"><p>执行中</p><strong>{{ data.orders.activeOrders }}</strong><small>已取消 {{ data.orders.cancelledOrders }} 单 · 异常终止 {{ data.orders.terminatedOrders }} 单</small></el-card>
      <el-card shadow="never"><p>中标率</p><strong>{{ data.winRate }}%</strong><small>共报价 {{ data.quotes.bidCount }} 次，中标 {{ data.quotes.wonQuotes }} 次</small></el-card>
      <el-card shadow="never"><p>平均评分</p><strong>{{ Number(data.rating.avgScore).toFixed(1) }}</strong><small>{{ data.rating.ratingCount }} 条评价 · {{ stars(data.rating.avgScore) }}</small></el-card>
    </section>

    <section class="stats-grid">
      <el-card shadow="never"><p>确认报价额</p><strong class="money-value">{{ money(data.orders.quotedRevenue) }}</strong><small>已完成订单的报价合计</small></el-card>
      <el-card shadow="never"><p>实收金额</p><strong class="money-value">{{ money(data.orders.actualRevenue) }}</strong><small>已结算 {{ data.orders.settledOrders }} 单</small></el-card>
      <el-card shadow="never"><p>待选报价</p><strong>{{ data.quotes.pendingQuotes }}</strong><small>已投出但订单尚未定标</small></el-card>
      <el-card shadow="never"><p>未中标</p><strong>{{ data.quotes.lostQuotes }}</strong><small>报价未获选</small></el-card>
    </section>

    <div class="section-heading"><h2>近 7 日履约</h2><span>按下单日统计</span></div>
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

    <div class="section-heading"><h2>评分分布</h2><span>共 {{ data.rating.ratingCount }} 条评价</span></div>
    <el-card shadow="never">
      <el-empty v-if="!data.rating.ratingCount" description="暂无评价" :image-size="70" />
      <div v-else>
        <div v-for="row in dist" :key="row.star" class="rank-row">
          <span class="name">{{ stars(row.star) }} · {{ row.star }} 星</span>
          <span class="count">{{ row.count }} 条</span>
        </div>
      </div>
    </el-card>

    <div class="section-heading"><h2>最近评价</h2><span>最多显示 10 条</span></div>
    <el-card shadow="never">
      <el-empty v-if="!data.recentRatings.length" description="暂无评价" :image-size="70" />
      <div v-for="row in data.recentRatings" :key="row.id" style="padding:10px 0;border-bottom:1px solid #eef3f5">
        <div class="card-top">
          <span><el-tag size="small" type="warning">{{ row.score }} 星</el-tag> {{ row.userName }}</span>
          <small>{{ orderTime(row.createdAt) }}</small>
        </div>
        <p style="margin:6px 0 0">{{ row.comment || '用户未填写评价内容' }}</p>
        <small style="color:#82939a">订单 {{ row.orderNo }}</small>
      </div>
    </el-card>
  </template>
</template>
