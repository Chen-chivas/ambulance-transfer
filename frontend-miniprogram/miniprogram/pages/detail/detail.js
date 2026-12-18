const { request, session, confirmAction } = require('../../lib/api')
const { base, displayOrder, steps, localTime, labels } = require('../../lib/orders')
const { locate, toMap } = require('../../lib/geo')
const { mapData } = require('../../lib/track')

Page({
  data: {
    order: null, map: null, timeline: [], error: '', reason: '', busy: false,
    sharing: false, locationHint: '', step: null, reportedKm: '', rating: null,
    score: 0, comment: '', stars: [1, 2, 3, 4, 5], ratingReady: false
  },
  onLoad({ id }) {
    const current = session()
    if (!current) return
    if (!/^[1-9]\d*$/.test(id)) return wx.reLaunch({ url: '/pages/orders/orders' })
    this.id = id
    this.setData({ driver: current.user.role === 'DRIVER' })
    this.path = base(this.data.driver) + '/' + id
  },
  onShow() {
    this.visible = true
    return this.refresh()
  },
  onHide() { this.pause() },
  onUnload() { this.pause() },
  pause() {
    this.visible = false
    this.read = null
    clearTimeout(this.poll)
    this.stopSharing()
  },
  onPullDownRefresh() {
    return this.refresh().finally(() => wx.stopPullDownRefresh())
  },
  async refresh() {
    if (!this.visible || !this.path || this.data.busy) return
    clearTimeout(this.poll)
    const task = request('/tracking/orders/' + this.id)
    this.read = task
    try {
      let track, detail, warning = ''
      try {
        track = await task
      } catch (error) {
        if (task !== this.read || error.status === 401) return
        detail = await request(this.path)
        track = { order: detail.order }
        warning = '车辆定位暂不可用，下拉刷新重试'
      }
      if (task !== this.read) return
      const order = displayOrder(track.order)
      const step = steps[order.status] || null
      const changed = !this.data.order || this.data.order.updatedAt !== order.updatedAt ||
        this.data.order.status !== order.status
      if (!step) this.stopSharing()
      this.setData({
        order, step, map: mapData(track), error: warning,
        canCancel: !this.data.driver && ['WAITING_DISPATCH', 'CONFIRMED'].includes(order.status)
      })
      if (detail || changed || !this.data.timeline.length || order.finished) {
        if (!detail) detail = await request(this.path)
        if (task !== this.read) return
        const timeline = detail.timeline.map(log => ({
          id: log.id, title: log.remark || labels[log.toStatus], time: localTime(log.createdAt)
        }))
        this.setData({ timeline, rating: detail.rating || null, ratingReady: true })
      }
    } catch (error) {
      if (task === this.read) this.setData({ map: null, error: error.message + '，下拉刷新以核对最新进度' })
    } finally {
      const order = this.data.order
      const waitingFee = order && order.status === 'COMPLETED' && order.actualAmount == null
      if (task === this.read && (!order || !order.finished || waitingFee)) {
        this.poll = setTimeout(() => this.refresh(), waitingFee ? 15000 : 5000)
      }
    }
  },
  changeReason(event) { this.setData({ reason: event.detail.value }) },
  setKm(event) { this.setData({ reportedKm: event.detail.value.trim() }) },
  callContact() {
    if (this.data.driver && this.data.step) wx.makePhoneCall({ phoneNumber: this.data.order.userPhone })
  },
  navigate() {
    const { order, driver, step } = this.data
    if (!driver || !step) return
    const target = order.status === 'ON_BOARD' ? 'dest' : 'origin'
    const latitude = order[target + 'Lat']
    const longitude = order[target + 'Lng']
    if (latitude == null || longitude == null) return wx.showToast({ title: '请按详细地址导航', icon: 'none' })
    wx.openLocation({ ...toMap({ latitude, longitude }), name: order[target + 'Address'], scale: 17 })
  },
  pickScore(event) { this.setData({ score: Number(event.currentTarget.dataset.score) }) },
  changeComment(event) { this.setData({ comment: event.detail.value }) },
  async rate() {
    const { busy, driver, order, score, comment, rating } = this.data
    if (busy || driver || rating || order.status !== 'COMPLETED') return
    if (!score) return wx.showToast({ title: '请先点选星级', icon: 'none' })
    this.read = null
    clearTimeout(this.poll)
    this.setData({ busy: true })
    try {
      const saved = await request(this.path + '/rating', { score, comment: comment.trim() })
      this.setData({ rating: saved })
      wx.showToast({ title: '评价已提交' })
    } catch (error) {
      wx.showModal({ title: '评价未确认', content: error.message, showCancel: false })
    } finally {
      this.setData({ busy: false })
      await this.refresh()
    }
  },
  async act() {
    const { driver, step, busy, canCancel, reason } = this.data
    if (busy || (driver ? !step : !canCancel)) return
    if (!driver && !reason.trim()) return wx.showToast({ title: '请填写取消原因', icon: 'none' })
    const km = driver && step.action === 'complete' ? this.data.reportedKm : ''
    if (km && (!/^\d+(\.\d{1,2})?$/.test(km) || Number(km) <= 0 || Number(km) > 99999)) {
      return wx.showToast({ title: '请核对实际载客里程', icon: 'none' })
    }
    clearTimeout(this.poll)
    this.read = null
    this.setData({ busy: true })
    try {
      const accepted = await confirmAction(driver ? step.label : '确认取消订单？',
        driver ? (km ? '载客 ' + km + ' 公里。' : '') + '请确认实际转运进度，提交后无法撤回。' : reason.trim())
      if (!accepted || !this.visible) return
      const action = driver ? step.action : 'cancel'
      const result = await request(this.path + '/' + action + (km ? '?reportedKm=' + km : ''), driver ? {} : { reason: reason.trim() })
      if (!steps[result.status]) this.stopSharing()
      this.setData({ order: displayOrder(result), step: steps[result.status] || null, canCancel: false, map: null, timeline: [] })
    } catch (error) {
      wx.showModal({ title: '请核对最新进度', content: error.message, showCancel: false })
    } finally {
      this.setData({ busy: false })
      await this.refresh()
    }
  },
  stopSharing() {
    clearTimeout(this.locationTimer)
    this.locationRun = null
    if (this.data.sharing) this.setData({ sharing: false, locationHint: '' })
  },
  toggleSharing() {
    if (this.data.sharing) return this.stopSharing()
    if (!this.data.driver || !this.data.step || !this.visible) return
    this.locationRun = {}
    this.setData({ sharing: true, locationHint: '正在获取手机位置…' })
    return this.report(this.locationRun)
  },
  async report(run) {
    try {
      const { latitude, longitude, accuracy } = await locate()
      if (this.locationRun !== run) return
      const recordedAt = new Date().toISOString()
      await request(this.path + '/location', {
        latitude, longitude, recordedAt,
        accuracy: Number.isFinite(accuracy) && accuracy >= 0 && accuracy <= 10000 ? accuracy : null
      })
      if (this.locationRun === run) this.setData({ locationHint: '位置已共享 · ' + localTime(recordedAt) })
    } catch (error) {
      if (this.locationRun !== run) return
      if (error.status && error.status < 500 && error.status !== 429) {
        this.stopSharing()
        this.setData({ locationHint: error.message })
        return
      }
      this.setData({ locationHint: error.message + '，稍后自动重试' })
    }
    if (this.locationRun === run) this.locationTimer = setTimeout(() => this.report(run), 5000)
  }
})
