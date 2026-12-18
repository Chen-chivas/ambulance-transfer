<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { ApiError, request, messageOf } from '../api/http'
import type { TransferOrder } from '../api/orders'
import type { MapPoint } from '../api/tracking'
import { currentUser } from '../api/session'
import OrderBoard from '../components/OrderBoard.vue'
import LiveMap from '../components/LiveMap.vue'

const formRef = ref<FormInstance>()
const board = ref<InstanceType<typeof OrderBoard>>()
const creating = ref(false)
const saving = ref(false)
const pendingKey = ref('')
const submissionError = ref('')
const target = ref<'origin' | 'destination'>('origin')
const form = reactive({ userName: '', userPhone: '', originAddress: '', destAddress: '', serviceLevel: 'BASIC', patientNote: '', originLat: undefined as number | undefined, originLng: undefined as number | undefined, destLat: undefined as number | undefined, destLng: undefined as number | undefined })
const points = computed<MapPoint[]>(() => {
  const ps: MapPoint[] = []
  if (form.originLat != null && form.originLng != null) ps.push({ latitude: form.originLat, longitude: form.originLng, label: '上车点', kind: 'origin' })
  if (form.destLat != null && form.destLng != null) ps.push({ latitude: form.destLat, longitude: form.destLng, label: '目的地', kind: 'destination' })
  return ps
})
const rules: FormRules = {
  userName: [{ required: true, whitespace: true, message: '请输入联系人姓名', trigger: 'blur' }],
  userPhone: [{ required: true, pattern: /^[0-9+() -]{5,30}$/, message: '请输入有效联系电话', trigger: 'blur' }],
  originAddress: [{ required: true, whitespace: true, message: '请输入详细上车地址', trigger: 'blur' }],
  destAddress: [{ required: true, whitespace: true, message: '请输入目的地地址', trigger: 'blur' }],
}
function select(p: { latitude: number; longitude: number }) {
  if (target.value === 'origin') setOrigin(p)
  else { form.destLat = p.latitude; form.destLng = p.longitude }
}
function setOrigin(point: { latitude: number; longitude: number }) {
  form.originLat = point.latitude
  form.originLng = point.longitude
  if (form.destLat == null || form.destLng == null) target.value = 'destination'
}
function open() { form.userName ||= currentUser.value?.name || ''; creating.value = true }
async function create() {
  if (saving.value) return
  saving.value = true
  submissionError.value = ''
  try {
    if (!pendingKey.value) {
      if (!(await formRef.value?.validate().catch(() => false))) return
      if ([form.originLat, form.originLng, form.destLat, form.destLng].some(value => value == null)) {
        ElMessage.warning('请在地图上选择上车点和目的地，或填写经纬度。')
        return
      }
      const { serviceLevel, originLat, originLng, destLat, destLng } = form
      const fare = await request<{ fareBase: number; includedKm: number; perKm: number; estimatedAmount: number; estimateKm: number }>(
        '/customer/orders/estimate', 'POST', { serviceLevel, originLat, originLng, destLat, destLng })
      if (!creating.value) return
      const terms = `起步 ¥${fare.fareBase} 含 ${fare.includedKm} 公里，超出 ¥${fare.perKm}/公里。按核实的实际载客里程结算。`
      try {
        await ElMessageBox.confirm(`${form.originAddress} → ${form.destAddress}。直线距离约 ${fare.estimateKm} 公里。${terms}`,
          `演示预估 ¥${fare.estimatedAmount.toFixed(2)}`, { confirmButtonText: '确认叫车', cancelButtonText: '返回修改' })
      } catch { return }
      pendingKey.value = crypto.randomUUID()
    }
    const o = await request<TransferOrder>('/customer/orders', 'POST', form, { 'Idempotency-Key': pendingKey.value })
    if (!o?.id) throw new ApiError('未收到订单结果', 0)
    pendingKey.value = ''
    creating.value = false
    Object.assign(form, { originAddress: '', destAddress: '', serviceLevel: 'BASIC', patientNote: '', originLat: undefined, originLng: undefined, destLat: undefined, destLng: undefined })
    target.value = 'origin'
    ElMessage.success(o.assignedVehicleId ? '已自动接单并分配车辆与司机' : '订单已受理，正在自动匹配车辆')
    await board.value?.created(o)
  } catch (error) {
    if (pendingKey.value && error instanceof ApiError && ([0, 408, 429].includes(error.status) || error.status >= 500)) {
      submissionError.value = '连接暂时中断。请重试以查看本次叫车结果。'
    } else {
      pendingKey.value = ''
      submissionError.value = messageOf(error)
    }
  }
  finally { saving.value = false }
}
</script>
<template>
  <section class="page-heading"><div><h1>一键叫车</h1><p>提交后自动匹配车辆与司机，接单后可查看车辆实时位置。</p></div><el-button type="primary" @click="open">立即叫车</el-button></section>
  <OrderBoard ref="board" mode="CUSTOMER" />
  <el-dialog v-model="creating" title="立即叫车" width="850px" class="booking-dialog" destroy-on-close :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving">
    <el-alert v-if="submissionError" :title="submissionError" type="warning" :closable="false" class="form-alert" />
    <el-form ref="formRef" :model="form" :rules="rules" label-position="top" :disabled="saving || !!pendingKey" @submit.prevent="create">
      <div class="form-columns"><el-form-item label="联系人姓名" prop="userName"><el-input v-model="form.userName" maxlength="50" autocomplete="name" /></el-form-item><el-form-item label="联系电话" prop="userPhone"><el-input v-model="form.userPhone" type="tel" autocomplete="tel" maxlength="30" /></el-form-item></div>
      <el-form-item label="详细上车地址" prop="originAddress"><el-input v-model="form.originAddress" maxlength="255" placeholder="医院、院区、楼栋或门牌" /></el-form-item>
      <el-form-item label="目的地地址" prop="destAddress"><el-input v-model="form.destAddress" maxlength="255" /></el-form-item>
      <el-form-item label="在地图上选择"><el-radio-group v-model="target"><el-radio-button value="origin">选择上车点</el-radio-button><el-radio-button value="destination">选择目的地</el-radio-button></el-radio-group></el-form-item>
      <LiveMap :points="points" selectable :selection-disabled="saving || !!pendingKey" locate-label="用我的位置作上车点" @select="select" @locate="setOrigin" />
      <el-collapse><el-collapse-item title="查看或手动填写经纬度（WGS84）" name="coordinates"><div class="form-columns"><el-form-item label="上车点纬度"><el-input-number v-model="form.originLat" :min="-90" :max="90" :precision="7" /></el-form-item><el-form-item label="上车点经度"><el-input-number v-model="form.originLng" :min="-180" :max="180" :precision="7" /></el-form-item><el-form-item label="目的地纬度"><el-input-number v-model="form.destLat" :min="-90" :max="90" :precision="7" /></el-form-item><el-form-item label="目的地经度"><el-input-number v-model="form.destLng" :min="-180" :max="180" :precision="7" /></el-form-item></div></el-collapse-item></el-collapse>
      <el-form-item label="服务等级"><el-radio-group v-model="form.serviceLevel"><el-radio value="BASIC">基础型</el-radio><el-radio value="MONITORING">监护型（配备护士）</el-radio></el-radio-group></el-form-item>
      <el-form-item label="转运备注"><el-input v-model="form.patientNote" type="textarea" maxlength="1000" placeholder="行动能力、陪同人员和转运注意事项" /></el-form-item>
      <el-alert title="下单后自动派车，无需等待报价或再次确认接单。费用在转运完成后结算。" type="info" show-icon :closable="false" />
    </el-form>
    <template #footer><el-button :disabled="saving" @click="creating = false">关闭</el-button><el-button type="primary" :loading="saving" @click="create">{{ pendingKey && submissionError ? '重试本次叫车' : '提交并自动叫车' }}</el-button></template>
  </el-dialog>
</template>
