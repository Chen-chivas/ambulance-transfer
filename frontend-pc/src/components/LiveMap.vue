<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import L from 'leaflet'
import 'leaflet/dist/leaflet.css'
import { getLocation, type MapPoint } from '../api/tracking'
import { messageOf } from '../api/http'

type Coordinates = Pick<MapPoint, 'latitude' | 'longitude'>
const props = withDefaults(defineProps<{ points?: MapPoint[]; trail?: MapPoint[]; selectable?: boolean; selectionDisabled?: boolean; locateLabel?: string; followVehicle?: boolean }>(), { points: () => [], trail: () => [], locateLabel: '定位到我' })
const emit = defineEmits<{ select: [point: Coordinates]; locate: [point: Coordinates] }>()
const container = ref<HTMLElement>()
const error = ref('')
const tileUnavailable = ref(false)
const locating = ref(false)
const following = ref(false)
const vehicle = computed(() => props.followVehicle ? props.points.find(point => point.kind === 'vehicle') : undefined)
let map: L.Map | undefined
let markers: L.LayerGroup | undefined
const rendered = new Map<string, { marker: L.CircleMarker; label: HTMLElement }>()
let path: L.Polyline | undefined
let observer: ResizeObserver | undefined
let ownPosition: L.CircleMarker | undefined
let firstFit = true
function draw() {
  if (!map || !markers) return
  const colors = { origin: '#0f766e', destination: '#d88624', vehicle: '#1677ff', offline: '#7b8794' }
  const unseen = new Set(rendered.keys())
  for (const [index, p] of props.points.entries()) {
    const key = p.key == null ? `point:${index}` : `vehicle:${p.key}`
    unseen.delete(key)
    const location: L.LatLngTuple = [p.latitude, p.longitude]
    const fillColor = colors[p.kind || 'vehicle']
    const radius = p.kind === 'vehicle' ? 10 : 8
    const existing = rendered.get(key)
    if (existing) {
      if (!existing.marker.getLatLng().equals(location, 0)) existing.marker.setLatLng(location)
      if (existing.marker.options.fillColor !== fillColor) existing.marker.setStyle({ fillColor })
      if (existing.marker.getRadius() !== radius) existing.marker.setRadius(radius)
      if (existing.label.textContent !== p.label) existing.label.textContent = p.label
    } else {
      const label = document.createElement('span')
      label.textContent = p.label
      const marker = L.circleMarker(location, { radius, color: '#fff', weight: 2, fillColor, fillOpacity: 1 }).bindTooltip(label).addTo(markers)
      rendered.set(key, { marker, label })
    }
  }
  for (const key of unseen) {
    const point = rendered.get(key)
    if (point) markers.removeLayer(point.marker)
    rendered.delete(key)
  }
  if (firstFit && props.points.length) { fit(); firstFit = false }
  if (following.value && vehicle.value) map.panTo([vehicle.value.latitude, vehicle.value.longitude], { animate: false })
}
function drawTrail() {
  if (!map) return
  const locations = props.trail.map(p => [p.latitude, p.longitude] as L.LatLngTuple)
  if (locations.length > 1) {
    if (path) path.setLatLngs(locations)
    else path = L.polyline(locations, { color: '#1677ff', weight: 4 }).addTo(map)
  } else {
    path?.remove()
    path = undefined
  }
}
function fit() {
  following.value = false
  const locations = [...props.points, ...props.trail].map(point => [point.latitude, point.longitude] as L.LatLngTuple)
  if (locations.length && map) map.fitBounds(L.latLngBounds(locations), { padding: [36, 36], maxZoom: 15 })
}
function toggleFollow() {
  if (following.value) {
    following.value = false
  } else if (map && vehicle.value) {
    following.value = true
    map.setView([vehicle.value.latitude, vehicle.value.longitude], Math.max(15, map.getZoom()))
  }
}
async function locate() {
  locating.value = true; error.value = ''
  try {
    const p = await getLocation()
    if (!map || props.selectionDisabled) return
    const { latitude, longitude } = p.coords
    firstFit = false
    following.value = false
    map.setView([latitude, longitude], 16)
    if (props.selectable) emit('locate', { latitude, longitude })
    else {
      ownPosition?.remove()
      ownPosition = L.circleMarker([latitude, longitude], { color: '#0f766e', radius: 8 }).bindTooltip('我的位置').addTo(map)
    }
  } catch (e) { error.value = messageOf(e) }
  finally { locating.value = false }
}
onMounted(() => {
  if (!container.value) return
  map = L.map(container.value).setView([35.9, 104.1], 4)
  L.tileLayer(import.meta.env.VITE_MAP_TILE_URL || 'https://tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 19, attribution: import.meta.env.VITE_MAP_ATTRIBUTION || '&copy; OpenStreetMap contributors' })
    .on('tileerror', () => { tileUnavailable.value = true })
    .on('tileloadstart', () => { tileUnavailable.value = false })
    .addTo(map)
  markers = L.layerGroup().addTo(map)
  map.on('click', e => { if (props.selectable && !props.selectionDisabled) emit('select', { latitude: e.latlng.lat, longitude: e.latlng.lng }) })
  map.on('dragstart', () => { following.value = false })
  observer = new ResizeObserver(() => map?.invalidateSize()); observer.observe(container.value)
  draw()
  drawTrail()
})
watch(() => props.points, draw)
watch(() => props.trail, drawTrail)
onUnmounted(() => { observer?.disconnect(); map?.remove(); map = undefined })
</script>

<template>
  <div class="live-map-wrap">
    <div class="map-tools"><el-button size="small" :loading="locating" :disabled="selectionDisabled" @click="locate">{{ locateLabel }}</el-button><el-button size="small" @click="fit">查看全部位置</el-button><el-button v-if="vehicle || (followVehicle && following)" size="small" :type="following ? 'primary' : 'default'" :aria-pressed="following" @click="toggleFollow">{{ following ? '停止跟随' : '跟随车辆' }}</el-button><span v-if="selectable">点击地图选择位置</span></div>
    <el-alert v-if="error" :title="error" type="warning" :closable="false" show-icon />
    <el-alert v-if="tileUnavailable" title="部分底图暂时无法加载，已上报的位置仍可查看。" type="warning" :closable="false" show-icon />
    <div ref="container" class="live-map" role="region" aria-label="实时定位地图"></div>
    <p v-if="selectable" class="map-caption">绿色为上车点 · 橙色为目的地</p>
    <p v-else class="map-caption">绿色为上车点 · 橙色为目的地 · 蓝色为车辆 · 灰色为离线车辆</p>
  </div>
</template>

<style scoped>
.live-map { height: 420px; min-height: 300px; border-radius: 10px; z-index: 0; border: 1px solid #dce6ea; }
.map-tools { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-bottom: 10px; font-size: 12px; color: #6b818c; }
.map-caption { margin: 8px 0 14px; font-size: 12px; }
@media (max-width:640px) { .live-map { height: 360px; } }
</style>
