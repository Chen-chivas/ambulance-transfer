const { test, beforeEach } = require('node:test')
const assert = require('node:assert/strict')
const { toMap, fromMap } = require('../miniprogram/lib/geo')
const { mapData } = require('../miniprogram/lib/track')
const { apiBase } = require('../miniprogram/config')
const { request } = require('../miniprogram/lib/api')

let app, calls, route, reply
const order = {
  id: 7, originAddress: '东门', destAddress: '南院', originLat: 31.23,
  originLng: 121.47, destLat: 31.25, destLng: 121.48, status: 'WAITING_DISPATCH'
}

beforeEach(() => {
  calls = []
  route = ''
  reply = () => ({})
  app = { globalData: { session: { user: { role: 'CUSTOMER', name: '张' }, phone: '13800000000', token: 'test' } } }
  global.getApp = () => app
  global.wx = {
    request(options) {
      const path = options.url.slice(apiBase.length)
      if (path === '/customer/orders/estimate') {
        assert.equal(options.data.userPhone, undefined)
        return options.success({ statusCode: 200, data: { estimatedAmount: 100, estimateKm: 3, includedKm: 5, fareBase: 100, perKm: 7 } })
      }
      calls.push({ ...options, path })
      const result = reply(path, options)
      if (result !== undefined) options.success({ statusCode: 200, data: result })
    },
    showModal({ success }) { if (success) success({ confirm: true }) },
    showToast() {},
    reLaunch({ url }) { route = url },
    redirectTo({ url }) { route = url }
  }
})

function page(name) {
  const path = require.resolve('../miniprogram/pages/' + name + '/' + name)
  delete require.cache[path]
  let instance
  global.Page = definition => { instance = definition }
  require(path)
  instance.setData = function (fields) {
    for (const [key, value] of Object.entries(fields)) {
      if (key.startsWith('form.')) this.data.form[key.slice(5)] = value
      else this.data[key] = value
    }
  }
  return instance
}

test('顾客注册后登录，管理角色无法进入移动端', async () => {
  app.globalData.session = null
  const login = page('login')
  login.toggle()
  const event = { detail: { value: { name: '张', username: 'customer', password: 'sample-test', phone: '13800000000' } } }
  reply = () => ({ user: { role: 'CUSTOMER' }, token: 'new' })
  await login.submit(event)
  assert.deepEqual(calls.map(call => call.path), ['/auth/register', '/auth/login'])
  assert.equal(route, '/pages/orders/orders')
  assert.equal(app.globalData.session.token, 'new')
  app.globalData.session = null
  reply = () => ({ user: { role: 'ADMIN' } })
  await login.submit(event)
  assert.match(login.data.error, /电脑端/)
  assert.equal(app.globalData.session, null)
})

test('会话过期时清空凭据和重试内容', async () => {
  app.globalData.pendingOrder = { key: 'pending' }
  reply = (path, options) => options.success({ statusCode: 401 })
  await assert.rejects(request('/customer/orders'))
  assert.equal(calls[0].header.Authorization, 'Bearer test')
  assert.equal(app.globalData.session, null)
  assert.equal(app.globalData.pendingOrder, null)
  assert.equal(route, '/pages/login/login')
})

test('列表按角色调用分页接口，离开后停止刷新', async () => {
  for (const driver of [false, true]) {
    app.globalData.session.user.role = driver ? 'DRIVER' : 'CUSTOMER'
    reply = path => path.endsWith('/availability') ? { shift: '08:00–16:00', availability: '可接单' } : { items: [order], total: 12 }
    const list = page('orders')
    await list.onShow()
    list.onHide()
    assert.equal(calls.at(driver ? -2 : -1).path, (driver ? '/driver/tasks' : '/customer/orders') + '?page=1&size=10')
    assert.equal(list.data.availability, driver ? '可接单' : '')
    assert.equal(list.data.pages, 2)
    assert.equal(list.data.items[0].label, '正在匹配车辆')
    assert.equal(list.activeRequest, null)
  }
})

test('坐标缺失阻止提交，断网返回后复用原始下单内容和 UUID', async () => {
  const book = page('book')
  book.onLoad()
  Object.assign(book.data.form, { originAddress: '东门', destAddress: '南院' })
  await book.submit()
  assert.equal(calls.length, 0)
  Object.assign(book.data.form, { originLat: '31', originLng: '121', destLat: '32', destLng: '122' })
  reply = (path, options) => options.fail()
  await Promise.all([book.submit(), book.submit()])
  assert.equal(book.data.pending, true)
  book.onUnload()
  const retry = page('book')
  retry.onLoad()
  reply = () => order
  await retry.submit()
  assert.equal(calls.length, 2)
  assert.equal(calls[0].method, 'POST')
  assert.equal(calls[0].path, '/customer/orders')
  assert.match(calls[0].header['Idempotency-Key'], /^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/)
  assert.deepEqual(calls[0].header, calls[1].header)
  assert.deepEqual(calls[0].data, calls[1].data)
  assert.equal(calls[0].data.originLat, 31)
  assert.equal(route, '/pages/detail/detail?id=7')
  assert.equal(app.globalData.pendingOrder, null)
})

test('微信地图与 GPS 坐标换算，过期车辆保留最后位置', () => {
  const point = { latitude: 39.908823, longitude: 116.39747 }
  const gcj = toMap(point)
  assert.ok(Math.abs(gcj.latitude - 39.910226) < 0.00001)
  assert.ok(Math.abs(gcj.longitude - 116.403714) < 0.00001)
  const gps = fromMap(gcj)
  assert.ok(Math.abs(point.latitude - gps.latitude) < 1e-7)
  assert.ok(Math.abs(point.longitude - gps.longitude) < 1e-7)
  const map = mapData({ order, vehicle: { position: point, online: false }, trail: [point, point] })
  assert.equal(map.markers.length, 3)
  assert.match(map.positionText, /过期/)
  assert.equal(map.lines[0].points.length, 2)
})

async function detailPage(initial) {
  let status = initial
  const changes = { depart: 'EN_ROUTE', arrive: 'ARRIVED', pickup: 'ON_BOARD', complete: 'COMPLETED', cancel: 'CANCELLED' }
  reply = path => {
    const action = path.split('/').at(-1)
    if (changes[action]) {
      status = changes[action]
      return { ...order, status }
    }
    return { order: { ...order, status }, timeline: [{ id: 1, toStatus: status }], trail: [] }
  }
  const detail = page('detail')
  detail.onLoad({ id: '7' })
  await detail.onShow()
  return detail
}

test('顾客只可取消未派车订单，必须填写原因', async () => {
  const detail = await detailPage('WAITING_DISPATCH')
  await detail.act()
  assert.equal(calls.length, 2)
  detail.changeReason({ detail: { value: '行程变化' } })
  await detail.act()
  detail.onUnload()
  assert.equal(calls[2].path, '/customer/orders/7/cancel')
  assert.equal(calls[2].data.reason, '行程变化')
  assert.equal(detail.data.canCancel, false)
  assert.equal(detail.data.order.status, 'CANCELLED')
  const assigned = await detailPage('DISPATCHED')
  assigned.onUnload()
  assert.equal(assigned.data.canCancel, false)
})

test('司机主动共享 WGS84 位置，按顺序推进任务，送达即停止', async () => {
  app.globalData.session.user.role = 'DRIVER'
  const detail = await detailPage('DISPATCHED')
  wx.getLocation = options => {
    assert.equal(options.type, 'wgs84')
    options.success({ latitude: 31.2, longitude: 121.5, accuracy: 7 })
  }
  await detail.toggleSharing()
  assert.equal(calls[2].path, '/driver/tasks/7/location')
  assert.equal(calls[2].data.latitude, 31.2)
  assert.ok(Date.parse(calls[2].data.recordedAt))
  for (const step of ['depart', 'arrive', 'pickup', 'complete']) {
    assert.equal(detail.data.step.action, step)
    await detail.act()
  }
  assert.equal(detail.data.order.finished, true)
  assert.equal(detail.data.sharing, false)
  assert.equal(detail.data.step, null)
  detail.onUnload()
})

test('司机离开详情后丢弃迟到的定位回调', async () => {
  app.globalData.session.user.role = 'DRIVER'
  const detail = await detailPage('DISPATCHED')
  let callback
  wx.getLocation = options => { callback = options.success }
  const pending = detail.toggleSharing()
  detail.onHide()
  callback({ latitude: 31, longitude: 121 })
  await pending
  assert.equal(detail.data.sharing, false)
  assert.ok(!calls.some(call => call.path.endsWith('/location')))
})

test('司机确认送达时上报载客公里数，等待核价', async () => {
  app.globalData.session.user.role = 'DRIVER'
  const detail = await detailPage('ON_BOARD')
  detail.setKm({ detail: { value: '12.50' } })
  reply = () => ({ status: 'COMPLETED', order: { ...order, status: 'COMPLETED', reportedKm: 12.5 }, timeline: [] })
  await detail.act()
  detail.onUnload()
  assert.equal(calls[2].path, '/driver/tasks/7/complete?reportedKm=12.50')
  assert.equal(detail.data.order.reportedKm, 12.5)
})

test('顾客可为已完成订单评价一次', async () => {
  const detail = await detailPage('COMPLETED')
  const rating = { score: 5, comment: '准时' }
  reply = path => path.endsWith('rating') ? rating : { order: { ...order, status: 'COMPLETED' }, timeline: [], rating }
  detail.pickScore({ currentTarget: { dataset: { score: 5 } } })
  detail.changeComment({ detail: { value: '准时' } })
  await detail.rate()
  await detail.rate()
  detail.onUnload()
  assert.equal(calls.filter(call => call.path === '/customer/orders/7/rating').length, 1)
  assert.deepEqual(calls[2].data, rating)
})

test('定位服务暂时不可用时仍能查看司机任务和下一步', async () => {
  app.globalData.session.user.role = 'DRIVER'
  reply = (path, options) => {
    if (path.startsWith('/tracking/')) return options.fail()
    return { order: { ...order, status: 'ARRIVED' }, timeline: [] }
  }
  const detail = page('detail')
  detail.onLoad({ id: '7' })
  await detail.onShow()
  detail.onUnload()
  assert.equal(detail.data.step.action, 'pickup')
  assert.match(detail.data.error, /定位暂不可用/)
})

test('提交中离开再进入叫车页，直接等待同一笔结果', async () => {
  const book = page('book')
  book.onLoad()
  Object.assign(book.data.form, {
    originAddress: '东门', destAddress: '南院', originLat: '31', originLng: '121', destLat: '32', destLng: '122'
  })
  reply = () => undefined
  const first = book.submit()
  await Promise.resolve()
  await Promise.resolve()
  book.onUnload()
  const retry = page('book')
  retry.onLoad()
  const second = retry.submit()
  calls[0].success({ statusCode: 201, data: order })
  await Promise.all([first, second])
  assert.equal(calls.length, 1)
  assert.equal(route, '/pages/detail/detail?id=7')
})
