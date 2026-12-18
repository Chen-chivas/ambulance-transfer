<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { request, messageOf } from '../api/http'
import { finished as isFinished, orderLabels, type OrderStatus, type TransferOrder } from '../api/orders'
import type { MapPoint, OrderTrack, Position } from '../api/tracking'
import { usePolling } from '../composables/usePolling'
import LiveMap from './LiveMap.vue'

const props = defineProps<{ order: TransferOrder; customer?: boolean }>()
const emit = defineEmits<{ statusChanged: [] }>()
const track = ref<OrderTrack>()
const history = ref<Position[]>()
const loadingHistory = ref(false)
const historyError = ref('')
const error = ref('')
const updated = ref('')
const order = computed(() => track.value?.order ?? props.order)
const steps: OrderStatus[] = ['WAITING_DISPATCH', 'DISPATCHED', 'EN_ROUTE', 'ARRIVED', 'ON_BOARD', 'COMPLETED']
const progress = computed(() => steps.indexOf(order.value.status))
const finished = computed(() => isFinished(order.value.status))
const position = computed(() => track.value?.vehicle?.position)
const online = computed(() => !!track.value?.vehicle?.online && !error.value)
let busy = false
let disposed = false
const points = computed<MapPoint[]>(() => {
  const { originLat, originLng, destLat, destLng, assignedPlateNo } = order.value
  const ps: MapPoint[] = []
  if (originLat != null && originLng != null) ps.push({ latitude: originLat, longitude: originLng, label: '上车点', kind: 'origin' })
  if (destLat != null && destLng != null) ps.push({ latitude: destLat, longitude: destLng, label: '目的地', kind: 'destination' })
  if (position.value && !finished.value) ps.push({ ...position.value, label: `${assignedPlateNo} · ${online.value ? '在线' : '最后已知位置'}`, kind: online.value ? 'vehicle' : 'offline' })
  return ps
})
const trail = computed(() => history.value?.slice().reverse().map(p => ({ ...p, label: '' })))

async function loadHistory() {
  if (loadingHistory.value) return
  loadingHistory.value = true
  historyError.value = ''
  try {
    const result = await request<Position[]>(`/tracking/orders/${props.order.id}/trail`)
    if (!disposed) history.value = result
  } catch (e) { if (!disposed) historyError.value = messageOf(e) }
  finally { loadingHistory.value = false }
}

const orderRevision = (order: TransferOrder) => [order.status, order.destAddress, order.destLat, order.destLng, order.dispatchWaitReason].join('|')
async function load() {
  if (busy || disposed) return
  busy = true
  try {
    const result = await request<OrderTrack>(`/tracking/orders/${props.order.id}?includeTrail=false`)
    if (disposed) return
    if (orderRevision(result.order) !== orderRevision(props.order)) emit('statusChanged')
    if (history.value && !isFinished(order.value.status) && isFinished(result.order.status)) void loadHistory()
    track.value = result
    updated.value = new Date().toLocaleTimeString()
    error.value = ''
  }
  catch (e) { if (!disposed) error.value = messageOf(e) }
  finally { busy = false }
}
onMounted(load)
usePolling(() => { if (!finished.value || !track.value || error.value) void load() }, 3000)
watch(() => orderRevision(props.order), revision => {
  if (!track.value || orderRevision(track.value.order) !== revision) void load()
})
onUnmounted(() => { disposed = true })
</script>
<template>
  <section class="order-tracking">
    <h3>实时车辆位置</h3>
    <ol v-if="customer && progress >= 0" class="trip-progress" aria-label="转运进度">
      <li v-for="(step, index) in steps" :key="step" :class="{ reached: index <= progress }" :aria-current="step === order.status ? 'step' : undefined">{{ orderLabels[step] }}</li>
    </ol>
    <p v-if="customer && order.assignedPlateNo" class="crew">{{ order.assignedPlateNo }} · {{ order.assignedDriverName }} <span v-if="order.assignedCompanyName">· {{ order.assignedCompanyName }}</span></p>
    <el-alert v-if="error" :title="error" type="error" show-icon :closable="false" />
    <p v-if="order.status === 'WAITING_DISPATCH'">{{ order.dispatchWaitReason || '已收到订单，正在匹配可用车辆。匹配前可取消订单。' }}</p>
    <p v-else-if="finished">本次转运已结束，可选择在地图显示本单已记录的轨迹。</p>
    <p v-else-if="position">{{ online ? '定位在线' : '最后已知位置' }} · {{ position.source === 'PHONE' ? '司机手机' : '车载 GPS' }} · {{ new Date(position.recordedAt).toLocaleString() }}</p>
    <p v-else-if="track">正在等待车辆上报位置。</p>
    <p v-else>正在获取车辆位置。</p>
    <LiveMap :points="points" :trail="trail" :follow-vehicle="!finished" />
    <el-button v-if="order.assignedVehicleId" size="small" :loading="loadingHistory" @click="loadHistory">
      {{ history ? '刷新本单轨迹' : '加载本单轨迹' }}
    </el-button>
    <p v-if="history && history.length === 0">暂无轨迹记录。</p>
    <el-alert v-if="historyError" :title="historyError" type="error" show-icon :closable="false" />
    <p v-if="updated && !finished">每 3 秒刷新 · 最近同步 {{ updated }}</p>
  </section>
</template>

<style scoped>
.trip-progress { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px 8px; padding: 0; margin: 14px 0; list-style: none; }
.trip-progress li { border-top: 3px solid #dce6ea; padding-top: 6px; color: #5c6d75; font-size: 13px; }
.trip-progress li.reached { border-color: #2b9a87; }
.trip-progress li[aria-current='step'] { color: #0f6454; font-weight: 700; }
.crew { font-weight: 700; }
@media (min-width: 560px) { .trip-progress { grid-template-columns: repeat(6, minmax(0, 1fr)); } }
</style>
