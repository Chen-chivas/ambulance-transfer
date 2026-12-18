const { session, logout, request, confirmAction } = require('../../lib/api')
const { base, displayOrder } = require('../../lib/orders')

Page({
  data: { items: [], page: 1, pages: 1, loading: false, error: '' },
  onShow() {
    const current = session()
    if (!current) return
    const driver = current.user.role === 'DRIVER'
    this.setData({ driver, name: current.user.name, pending: !!getApp().globalData.pendingOrder })
    return this.load(this.data.page)
  },
  onHide() { this.stop() },
  onUnload() { this.stop() },
  stop() {
    this.activeRequest = null
    clearTimeout(this.timer)
  },
  onPullDownRefresh() {
    return this.load(1).finally(() => wx.stopPullDownRefresh())
  },
  changePage(event) {
    if (!this.data.loading) this.load(Number(event.currentTarget.dataset.page))
  },
  async load(page) {
    this.stop()
    const task = Promise.all([
      request(base(this.data.driver) + '?page=' + page + '&size=10'),
      this.data.driver ? request('/driver/tasks/availability').catch(() => null) : null
    ])
    this.activeRequest = task
    this.setData({ loading: true })
    try {
      const [result, status] = await task
      if (this.activeRequest !== task) return
      this.setData({ availability: status && status.availability || '', shift: status && status.shift || '' })
      if (page !== this.data.page) wx.pageScrollTo({ scrollTop: 0 })
      this.setData({ items: result.items.map(displayOrder), page, pages: Math.max(1, Math.ceil(result.total / 10)), error: '' })
    } catch (error) {
      if (this.activeRequest === task) this.setData({ error: error.message })
    } finally {
      if (this.activeRequest === task) {
        this.setData({ loading: false })
        if (this.data.page === 1) this.timer = setTimeout(() => this.load(1), 10000)
      }
    }
  },
  book() {
    this.setData({ page: 1 })
    wx.navigateTo({ url: '/pages/book/book' })
  },
  async signOut() {
    if (await confirmAction('退出登录', '退出后将清除当前会话，请先核对未确认的叫车结果。')) logout()
  }
})
