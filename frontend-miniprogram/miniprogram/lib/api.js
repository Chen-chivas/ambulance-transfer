const { apiBase } = require('../config')

function logout() {
  const state = getApp().globalData
  state.session = null
  state.pendingOrder = null
  wx.reLaunch({ url: '/pages/login/login' })
}

function session() {
  const current = getApp().globalData.session
  if (!current) logout()
  return current
}

function request(path, data, headers = {}) {
  const current = path.startsWith('/auth/') ? null : session()
  if (!current && !path.startsWith('/auth/')) return Promise.reject(new Error('请重新登录'))
  return new Promise((resolve, reject) => {
    wx.request({
      url: apiBase + path,
      method: data === undefined ? 'GET' : 'POST',
      data,
      timeout: 15000,
      header: current ? { ...headers, Authorization: 'Bearer ' + current.token } : headers,
      success(response) {
        const { statusCode, data: body } = response
        if (current && current !== getApp().globalData.session) return reject(new Error('会话已结束'))
        if (statusCode === 401 && current) {
          logout()
          wx.showToast({ title: '登录过期，请重新登录', icon: 'none' })
        }
        if (statusCode >= 200 && statusCode < 300) return resolve(body)
        const error = new Error((body && body.message) || '请求失败（' + statusCode + '）')
        error.status = statusCode
        reject(error)
      },
      fail() { reject(new Error('无法连接服务，请检查网络和接口地址')) }
    })
  })
}

function confirmAction(title, content) {
  return new Promise(resolve => wx.showModal({
    title, content, confirmColor: '#00796b',
    success: result => resolve(result.confirm),
    fail: () => resolve(false)
  }))
}

module.exports = { session, logout, request, confirmAction }
