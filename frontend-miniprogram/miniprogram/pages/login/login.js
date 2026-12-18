const { request } = require('../../lib/api')

Page({
  data: { register: false, busy: false, error: '' },
  toggle() {
    if (!this.data.busy) this.setData({ register: !this.data.register, error: '' })
  },
  async submit(event) {
    if (this.data.busy) return
    const fields = event.detail.value
    const username = fields.username.trim()
    const password = fields.password
    const phone = (fields.phone || '').trim()
    const name = (fields.name || '').trim()
    const register = this.data.register
    this.setData({ busy: true, error: '' })
    try {
      if (!username || !password.trim()) throw new Error('请填写账号和密码')
      if (register) {
        if (!/^[A-Za-z0-9_.-]{3,50}$/.test(username)) throw new Error('账号需为 3 至 50 位字母、数字、下划线、点或短横线')
        if (password.length < 10) throw new Error('密码至少 10 个字符')
        if (!name || !/^[0-9+() -]{5,30}$/.test(phone)) throw new Error('请填写姓名和有效联系电话')
        await request('/auth/register', { username, password, name, phone })
        this.setData({ register: false })
      }
      const result = await request('/auth/login', { username, password })
      if (!['CUSTOMER', 'DRIVER'].includes(result.user.role)) throw new Error('请使用顾客或司机账号，其他角色请登录电脑端')
      getApp().globalData.session = { token: result.token, user: result.user, phone }
      wx.reLaunch({ url: '/pages/orders/orders' })
    } catch (error) {
      this.setData({ error: error.message })
    } finally {
      this.setData({ busy: false })
    }
  }
})
