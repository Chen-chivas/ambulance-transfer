<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { request, messageOf } from '../api/http'
import { currentUser } from '../api/session'
import type { MapPoint, VehicleChanges, VehiclePosition } from '../api/tracking'
import { usePolling } from '../composables/usePolling'
import LiveMap from '../components/LiveMap.vue'

const vehicles = ref<VehiclePosition[]>([])
const error = ref('')
const updated = ref('')
const selected = ref<number>()
const deviceName = ref('车载 GPS')
const devices = ref<{ id: number; name: string; enabled: boolean }[]>([])
const deviceToken = ref('')
const reportPage = import.meta.env.BASE_URL + 'report.html'
const deviceError = ref('')
const saving = ref(false)
const managing = computed(() => currentUser.value?.role === 'ADMIN' || currentUser.value?.role === 'DISPATCHER')
const points = computed<MapPoint[]>(() => vehicles.value.filter(v => v.position).map(v => ({ ...v.position!, key: v.id, label: `${v.plateNo} · ${v.online ? '在线' : '离线'}`, kind: v.online ? 'vehicle' : 'offline' })))
let busy = false
let disposed = false
let initialized = false
async function load(full = false) {
  if (busy) return
  busy = true
  try {
    if (full || !initialized || vehicles.value.length > 1000) {
      const positions = await request<VehiclePosition[]>('/tracking/vehicles')
      if (disposed) return
      vehicles.value = positions
      initialized = true
    } else {
      const known = Object.fromEntries(vehicles.value.map(v => [v.id, v.revision]))
      const { changed, removed } = await request<VehicleChanges>('/tracking/vehicles/changes', 'POST', { known })
      if (disposed) return
      if (changed.length || removed.length) {
        const current = new Map(vehicles.value.map(v => [v.id, v]))
        removed.forEach(id => current.delete(id))
        changed.forEach(v => current.set(v.id, v))
        vehicles.value = Array.from(current.values()).sort((a, b) => a.id - b.id)
      }
    }
    if (selected.value && !vehicles.value.some(vehicle => vehicle.id === selected.value)) {
      selected.value = undefined
      void loadDevices()
    }
    error.value = ''
    updated.value = new Date().toLocaleTimeString()
  }
  catch (e) { if (!disposed) error.value = messageOf(e) }
  finally { busy = false }
}
async function loadDevices() {
  deviceToken.value = ''; devices.value = []; deviceError.value = ''
  const id = selected.value
  if (!id) return
  try { const ds = await request<typeof devices.value>(`/tracking/vehicles/${id}/devices`); if (id === selected.value) devices.value = ds }
  catch (e) { deviceError.value = messageOf(e) }
}
async function createDevice() {
  if (!selected.value || saving.value || !deviceName.value.trim()) return
  saving.value = true; deviceError.value = ''
  try {
    const key = await request<{ token: string }>(`/tracking/vehicles/${selected.value}/devices`, 'POST', { name: deviceName.value })
    await loadDevices(); deviceToken.value = key.token
  } catch (e) { deviceError.value = messageOf(e) }
  finally { saving.value = false }
}
async function revoke(id: number) {
  if (!selected.value || saving.value) return
  saving.value = true; deviceError.value = ''
  try { await request(`/tracking/vehicles/${selected.value}/devices/${id}`, 'DELETE'); await loadDevices() }
  catch (e) { deviceError.value = messageOf(e) }
  finally { saving.value = false }
}
onMounted(() => { void load() })
usePolling(() => { void load() }, 3000)
onUnmounted(() => { disposed = true })
</script>
<template>
  <section class="page-heading"><div><div class="eyebrow">LIVE LOCATION</div><h1>实时定位地图</h1><p>查看车辆位置、定位时间和在线状态。超过 2 分钟未更新的位置显示为离线。</p></div><el-button @click="load(true)">刷新位置</el-button></section>
  <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="form-alert" />
  <el-card shadow="never"><LiveMap :points="points" /><p>每 3 秒同步<span v-if="updated"> · 最近同步 {{ updated }}</span> · {{ vehicles.filter(v => v.online).length }} 辆在线 / {{ vehicles.length }} 辆可见车辆</p></el-card>
  <el-card shadow="never" class="tracking-card">
    <el-table :data="vehicles" empty-text="暂无可见车辆"><el-table-column prop="plateNo" label="车牌" /><el-table-column label="定位状态"><template #default="{ row }"><el-tag :type="row.online ? 'success' : 'info'">{{ row.online ? '在线' : row.position ? '离线' : '未上报' }}</el-tag></template></el-table-column><el-table-column label="最近位置" min-width="200"><template #default="{ row }">{{ row.position ? `${row.position.latitude.toFixed(6)}, ${row.position.longitude.toFixed(6)}` : '等待设备或手机上报' }}</template></el-table-column><el-table-column label="定位时间" min-width="180"><template #default="{ row }">{{ row.position ? new Date(row.position.recordedAt).toLocaleString() : '—' }}</template></el-table-column><el-table-column label="来源"><template #default="{ row }">{{ row.position?.source === 'PHONE' ? '司机手机' : row.position ? 'GPS 设备' : '—' }}</template></el-table-column></el-table>
  </el-card>
  <el-card v-if="managing" shadow="never" class="tracking-card">
    <h2>车辆定位接入</h2>
    <p>选择车辆后，为手机或车载 GPS 创建设备密钥。每台设备的密钥可单独停用。</p>
    <p><a :href="reportPage" target="_blank" rel="noopener noreferrer">打开手机上报页</a>，在手机浏览器用 HTTPS 打开并填写设备密钥。</p>
    <div class="device-form"><el-select v-model="selected" placeholder="选择接入车辆" aria-label="选择接入车辆" :disabled="saving" @change="loadDevices"><el-option v-for="v in vehicles" :key="v.id" :value="v.id" :label="v.plateNo" /></el-select><el-input v-model="deviceName" placeholder="设备名称" aria-label="设备名称" maxlength="80" /><el-button type="primary" :disabled="!selected || !deviceName.trim()" :loading="saving" @click="createDevice">创建设备密钥</el-button></div>
    <el-alert v-if="deviceError" :title="deviceError" type="error" :closable="false" />
    <div v-if="deviceToken" class="confirmation-panel"><strong>请保存密钥，此后无法再次查看</strong><code class="device-token">{{ deviceToken }}</code><p>把密钥填入手机上报页。车载设备可用此密钥通过 X-Device-Token 调用 POST /api/gps/report。</p></div>
    <el-table v-if="selected" :data="devices" empty-text="此车辆尚未接入 GPS 设备"><el-table-column prop="name" label="设备名称" /><el-table-column label="状态"><template #default="{ row }">{{ row.enabled ? '已启用' : '已停用' }}</template></el-table-column><el-table-column label="操作"><template #default="{ row }"><el-button v-if="row.enabled" type="danger" text :disabled="saving" @click="revoke(row.id)">停用密钥</el-button></template></el-table-column></el-table>
  </el-card>
</template>
<style scoped>
.tracking-card { margin-top: 20px; }
.device-form { display: flex; flex-wrap: wrap; gap: 10px; margin: 18px 0; }
.device-form .el-select, .device-form .el-input { width: 220px; }
.device-token { display: block; overflow-wrap: anywhere; margin: 10px 0; }
</style>
