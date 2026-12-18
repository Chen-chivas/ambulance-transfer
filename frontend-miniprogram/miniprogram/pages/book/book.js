const { session, request, confirmAction } = require('../../lib/api')
const { locate, fromMap } = require('../../lib/geo')

function newKey() {
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, kind => {
    const digit = Math.floor(Math.random() * 16)
    return (kind === 'x' ? digit : (digit & 3) | 8).toString(16)
  })
}

function validate(fields) {
  const body = { ...fields }
  for (const key of ['userName', 'userPhone', 'originAddress', 'destAddress']) {
    body[key] = body[key].trim()
    if (!body[key]) throw new Error('请补全联系人、电话和详细地址')
  }
  if (!/^[0-9+() -]{5,30}$/.test(body.userPhone)) throw new Error('请检查联系电话')
  if (body.originAddress === body.destAddress) throw new Error('上车地址与目的地不能相同')
  for (const key of ['originLat', 'originLng', 'destLat', 'destLng']) {
    const value = String(body[key]).trim()
    if (!/^-?\d+(\.\d+)?$/.test(value) || Math.abs(Number(value)) > (key.endsWith('Lat') ? 90 : 180)) {
      throw new Error('请在地图上选择两个地点，或手动填写有效的经纬度')
    }
    body[key] = Number(value)
  }
  return body
}

Page({
  data: {
    stops: [{ key: 'origin', label: '上车点' }, { key: 'dest', label: '目的地' }],
    form: {
      userName: '', userPhone: '', originAddress: '', destAddress: '', serviceLevel: 'BASIC',
      originLat: '', originLng: '', destLat: '', destLng: '', patientNote: ''
    },
    error: '', locating: false, busy: false, pending: false
  },
  onLoad() {
    const current = session()
    if (!current) return
    if (current.user.role !== 'CUSTOMER') return wx.reLaunch({ url: '/pages/orders/orders' })
    const pending = getApp().globalData.pendingOrder
    if (pending) this.setData({ form: pending.body, pending: true })
    else this.setData({ 'form.userName': current.user.name, 'form.userPhone': current.phone })
  },
  onUnload() { this.closed = true },
  change(event) {
    if (this.data.pending || this.data.busy) return
    this.setData({ ['form.' + event.currentTarget.dataset.field]: event.detail.value })
  },
  async pick(event) {
    if (this.data.pending || this.data.busy || this.data.locating) return
    const { stop, gps } = event.currentTarget.dataset
    this.setData({ locating: true, error: '' })
    try {
      const result = gps ? await locate() : await new Promise((resolve, reject) => {
        wx.chooseLocation({ success: resolve, fail: reject })
      })
      const point = gps ? result : fromMap(result)
      this.setData({
        ['form.' + stop + 'Lat']: point.latitude.toFixed(7),
        ['form.' + stop + 'Lng']: point.longitude.toFixed(7),
        ['form.' + stop + 'Address']: gps ? '' : [result.address, result.name].filter(Boolean).join(' ').slice(0, 255)
      })
    } catch (error) {
      if (!/cancel/.test(error.errMsg || '')) this.setData({ error: '定位或地图不可用，可手动填写详细地址和 WGS84 经纬度。' })
    } finally {
      this.setData({ locating: false })
    }
  },
  async submit() {
    if (this.data.locating || this.data.busy || this.closed) return
    const state = getApp().globalData
    if (this.data.pending && !state.pendingOrder) {
      wx.showToast({ title: '请在订单列表核对结果', icon: 'none' })
      return wx.navigateBack()
    }
    this.setData({ busy: true, error: '' })
    try {
      if (!state.pendingOrder) {
        const body = validate(this.data.form)
        const level = body.serviceLevel === 'MONITORING' ? '监护型' : '基础型'
        const { serviceLevel, originLat, originLng, destLat, destLng } = body
        const fare = await request('/customer/orders/estimate', { serviceLevel, originLat, originLng, destLat, destLng })
        if (this.closed) return
        const price = '直线约 ' + fare.estimateKm + ' 公里，演示价 ¥' + fare.fareBase +
          ' 含 ' + fare.includedKm + ' 公里，超出 ¥' + fare.perKm + '/公里。按实际载客里程核价。'
        if (!await confirmAction(level + '预估 ¥' + fare.estimatedAmount,
          body.originAddress + ' → ' + body.destAddress + '\n' + price + '派车后需联系管理员取消，确认叫车？')) return
        if (this.closed) return
        state.pendingOrder = { key: newKey(), body }
      }
      const pending = state.pendingOrder
      if (!pending.task) {
        pending.task = request('/customer/orders', pending.body, { 'Idempotency-Key': pending.key })
          .finally(() => { pending.task = null })
      }
      const order = await pending.task
      if (!order || !order.id) throw new Error('尚未收到订单结果')
      state.pendingOrder = null
      if (!this.closed) {
        this.closed = true
        wx.redirectTo({ url: '/pages/detail/detail?id=' + order.id, fail: () => wx.navigateBack() })
      }
    } catch (error) {
      if ([400, 403, 409, 422].includes(error.status)) state.pendingOrder = null
      if (!this.closed) this.setData({ pending: !!state.pendingOrder, error: error.message })
    } finally {
      if (!this.closed) this.setData({ busy: false })
    }
  }
})
