<script setup lang="ts">
import { onUnmounted, ref } from 'vue'
import { ApiError, request, messageOf } from '../api/http'
import { usePolling } from '../composables/usePolling'

const props = defineProps<{ id: number }>()
const sharing = ref(false)
const status = ref('')
const error = ref('')
let locate: (() => void) | undefined
let locating = false
let busy = false
let generation = 0
function stop() {
  generation++
  locate = undefined
  sharing.value = false
}
function start() {
  if (sharing.value) return
  if (!window.isSecureContext || !navigator.geolocation) { error.value = '手机共享定位需要 HTTPS 和浏览器位置权限；本地电脑可用 localhost。'; return }
  error.value = ''; status.value = '正在获取手机位置…'; sharing.value = true
  const seq = ++generation
  async function report(p: GeolocationPosition) {
    if (seq !== generation || busy) return
    busy = true
    try {
      await request(`/driver/tasks/${props.id}/location`, 'POST', {
        latitude: p.coords.latitude, longitude: p.coords.longitude, accuracy: p.coords.accuracy,
        speed: p.coords.speed != null && p.coords.speed >= 0 ? p.coords.speed : null,
        heading: p.coords.heading != null && Number.isFinite(p.coords.heading) ? p.coords.heading : null,
        recordedAt: new Date(p.timestamp).toISOString(),
      })
      if (seq === generation) { error.value = ''; status.value = `最近上报 ${new Date().toLocaleTimeString()} · 精度约 ${Math.round(p.coords.accuracy)} 米` }
    } catch (e) {
      if (seq !== generation) return
      const retryable = e instanceof ApiError && ([0, 408, 429].includes(e.status) || e.status >= 500)
      error.value = retryable ? '位置暂未同步，正在自动重试。' : messageOf(e)
      if (!retryable) stop()
    }
    finally { busy = false }
  }
  locate = () => {
    if (seq !== generation || document.hidden || locating || busy) return
    locating = true
    navigator.geolocation.getCurrentPosition(p => { locating = false; if (!document.hidden) void report(p) }, e => {
      locating = false
      if (seq !== generation) return
      error.value = e.code === 1 ? '请允许浏览器访问位置后重新开启共享。' : '暂时无法取得位置，正在自动重试。'
      if (e.code === 1) stop()
    }, { enableHighAccuracy: true, maximumAge: 0, timeout: 15000 })
  }
  locate()
}
usePolling(() => locate?.(), 5000)
onUnmounted(stop)
</script>
<template>
  <div class="confirmation-panel">
    <strong>手机实时定位</strong><p>开启后，请保持此页面在前台。锁屏或切换应用可能暂停上报。</p>
    <el-button v-if="!sharing" type="primary" @click="start">开启手机位置共享</el-button><el-button v-else @click="stop">停止位置共享</el-button>
    <p v-if="status && sharing">{{ status }}</p><el-alert v-if="error" :title="error" type="warning" :closable="false" />
  </div>
</template>
