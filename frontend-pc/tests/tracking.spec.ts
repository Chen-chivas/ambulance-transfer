import { test, expect, type Page } from '@playwright/test'

test.beforeEach(async ({ page }) => { page.on('pageerror', error => { throw error }) })

async function setup(page: Page, role: 'CUSTOMER' | 'ADMIN' | 'DRIVER' = 'CUSTOMER') {
  const order = { id: 901, orderNo: 'TR-AUTO-901', userName: '张先生', userPhone: '13800000000', originAddress: '上车医院', destAddress: '目的医院', originLat: 31.23, originLng: 121.47, destLat: 31.25, destLng: 121.50, serviceLevel: 'BASIC', status: 'DISPATCHED', dispatchMode: 'AUTO', assignedCompanyId: 10, assignedCompanyName: '安心车行', assignedVehicleId: 20, assignedDriverId: 30, assignedPlateNo: '沪A12345', assignedDriverName: '王师傅', finalAmount: null, actualAmount: null, createdAt: new Date().toISOString() }
  const vehicle = { id: 20, companyId: 10, plateNo: '沪A12345', status: 'TASK', serviceLevel: 'BASIC', online: true, revision: 'initial', position: { latitude: 31.2301, longitude: 121.4701, source: 'GPS', accuracy: 8, speed: 0, heading: null, recordedAt: new Date().toISOString() } }
  const state = { order, vehicle, created: [] as object[], bookingKeys: [] as string[], bookingFailures: 0, phone: [] as object[], phoneFailures: 0, devices: [] as { id: number; name: string; enabled: boolean }[], revoked: false }
  await page.addInitScript(() => sessionStorage.setItem('ambulance.access-token', 'test-token'))
  // Keep browser tests independent of the external tile service.
  await page.route('https://tile.openstreetmap.org/**', route => route.fulfill({ contentType: 'image/png', body: Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=', 'base64') }))
  await page.route('**/api/**', async route => {
    const p = new URL(route.request().url()).pathname
    if (!p.startsWith('/api/')) return route.continue()
    const method = route.request().method()
    const send = (json: unknown, status = 200) => route.fulfill({ json, status })
    if (p === '/api/auth/me') return send({ id: role === 'DRIVER' ? 30 : 1, name: '张先生', username: 'test', role, companyId: role === 'CUSTOMER' ? null : 10 })
    if (p.startsWith('/api/health')) return send({ status: 'ok' })
    if (p === '/api/tracking/vehicles') return send([vehicle])
    if (p === '/api/tracking/vehicles/changes') return send({ changed: [vehicle], removed: [] })
    if (p === '/api/tracking/orders/901/trail') return send([vehicle.position])
    if (p === '/api/tracking/orders/901') return send({ order, vehicle: ['WAITING_DISPATCH', 'COMPLETED'].includes(order.status) ? null : vehicle, trail: [vehicle.position] })
    if (p === '/api/customer/orders/estimate') return send({ estimatedAmount: 100, fareBase: 100, includedKm: 5, perKm: 7, estimateKm: 3 })
    if (p === '/api/customer/orders' && method === 'POST') {
      const key = route.request().headers()['idempotency-key'] || ''
      if (!state.bookingKeys.includes(key)) state.created.push(route.request().postDataJSON())
      state.bookingKeys.push(key)
      if (state.bookingFailures > 0) { state.bookingFailures--; return route.abort('connectionreset') }
      return send(order, 201)
    }
    if (p === '/api/customer/orders' || p === '/api/driver/tasks') return send({ items: state.created.length || role === 'DRIVER' ? [order] : [], total: state.created.length || (role === 'DRIVER' ? 1 : 0), page: 1, size: 10 })
    if (p === '/api/customer/orders/901' || p === '/api/driver/tasks/901') return send({ order, quotes: [], timeline: [], rating: null })
    if (p === '/api/driver/tasks/901/location') {
      state.phone.push(route.request().postDataJSON())
      if (state.phoneFailures > 0) { state.phoneFailures--; return send({ message: '暂时不可用' }, 503) }
      return route.fulfill({ status: 204 })
    }
    if (p === '/api/tracking/vehicles/20/devices') {
      if (method === 'POST') { state.devices.push({ id: 1, name: route.request().postDataJSON().name, enabled: true }); return send({ token: 'test-device-secret-only-once' }, 201) }
      return send(state.devices)
    }
    if (p === '/api/tracking/vehicles/20/devices/1' && method === 'DELETE') { state.revoked = true; state.devices[0]!.enabled = false; return route.fulfill({ status: 204 }) }
    return send({ message: '未知接口' }, 404)
  })
  return state
}

test('customer uses phone location and retries the same booking after a dropped response', async ({ page, context }) => {
  const state = await setup(page)
  state.bookingFailures = 1
  await page.setViewportSize({ width: 390, height: 844 })
  await context.grantPermissions(['geolocation'])
  await context.setGeolocation({ latitude: 31.23, longitude: 121.47, accuracy: 10 })
  await page.goto('/customer/orders')
  await expect(page.getByRole('link', { name: /实时定位地图/ })).toHaveCount(0)
  await page.getByRole('button', { name: '立即叫车', exact: true }).click()
  await page.getByLabel('联系人姓名', { exact: true }).fill('张先生')
  await page.getByLabel('联系电话', { exact: true }).fill('13800000000')
  await page.getByLabel('详细上车地址', { exact: true }).fill('上车医院')
  await page.getByLabel('目的地地址', { exact: true }).fill('目的医院')
  const map = page.getByRole('region', { name: '实时定位地图' })
  await page.getByRole('button', { name: '用我的位置作上车点' }).click()
  await expect(page.getByRole('radio', { name: '选择目的地' })).toBeChecked()
  await map.click({ position: { x: 180, y: 200 } })
  await page.getByRole('button', { name: '提交并自动叫车' }).click()
  await expect(page.getByText('演示预估 ¥100.00')).toBeVisible()
  await page.getByRole('button', { name: '确认叫车', exact: true }).click()
  await expect(page.getByText('连接暂时中断。请重试以查看本次叫车结果。')).toBeVisible()
  await expect(page.getByLabel('详细上车地址', { exact: true })).toBeDisabled()
  await page.getByRole('button', { name: '重试本次叫车' }).click()
  await expect(page.getByText('已自动接单并分配车辆与司机', { exact: true })).toBeVisible()
  await expect(page.getByText(/沪A12345 · 王师傅/)).toBeVisible()
  await expect(page.getByRole('heading', { name: '实时车辆位置' })).toBeVisible()
  await expect(page.getByText('收到的报价', { exact: true })).toHaveCount(0)
  expect(state.created).toHaveLength(1)
  expect(state.bookingKeys[0]).toMatch(/^[0-9a-f-]{36}$/)
  expect(state.bookingKeys).toEqual([state.bookingKeys[0], state.bookingKeys[0]])
  expect(state.created[0]).toMatchObject({ originLat: 31.23, originLng: 121.47, destLng: expect.any(Number) })
})

test('waiting order updates through assignment, stale location and completion', async ({ page }) => {
  const state = await setup(page)
  state.created.push({})
  state.order.status = 'WAITING_DISPATCH'
  state.order.assignedPlateNo = ''
  await page.goto('/customer/orders')
  await page.getByRole('button', { name: '查看详情' }).click()
  const progress = page.getByRole('list', { name: '转运进度' })
  await expect(progress.locator('[aria-current="step"]')).toHaveText('正在自动匹配')
  await expect(page.getByRole('button', { name: '取消订单' })).toBeVisible()

  Object.assign(state.order, { status: 'EN_ROUTE', assignedPlateNo: '沪A12345' })
  await expect(progress.locator('[aria-current="step"]')).toHaveText('前往上车点')
  await expect(page.getByRole('button', { name: '取消订单' })).toHaveCount(0)
  await expect(page.getByText(/定位在线 · 车载 GPS/)).toBeVisible()
  await page.getByRole('button', { name: '跟随车辆' }).click()
  await expect(page.getByRole('button', { name: '停止跟随' })).toHaveAttribute('aria-pressed', 'true')
  await page.getByRole('button', { name: '查看全部位置' }).click()
  await expect(page.getByRole('button', { name: '跟随车辆' })).toHaveAttribute('aria-pressed', 'false')

  state.vehicle.online = false
  await expect(page.getByText(/最后已知位置 · 车载 GPS/)).toBeVisible()
  state.order.status = 'COMPLETED'
  await expect(progress.locator('[aria-current="step"]')).toHaveText('已完成')
  await expect(page.getByText(/地图显示本单已记录的轨迹/)).toBeVisible()
  await page.getByRole('button', { name: '加载本单轨迹' }).click()
  await expect(page.getByRole('button', { name: '刷新本单轨迹' })).toBeVisible()
  await expect(page.getByText(/最后已知位置 · 车载 GPS/)).toHaveCount(0)
})

test('admin can create and revoke hardware keys on the live map', async ({ page }) => {
  const state = await setup(page, 'ADMIN')
  await page.goto('/tracking')
  await expect(page.getByRole('region', { name: '实时定位地图' })).toBeVisible()
  await expect(page.getByText('沪A12345', { exact: true }).first()).toBeVisible()
  await page.getByRole('combobox', { name: '选择接入车辆' }).press('ArrowDown')
  await page.getByRole('option', { name: '沪A12345' }).click()
  await page.getByRole('button', { name: '创建设备密钥' }).click()
  await expect(page.getByText('test-device-secret-only-once', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '停用密钥' }).click()
  await expect(page.getByText('已停用', { exact: true })).toBeVisible()
  expect(state.revoked).toBe(true)
})

test('driver automatically retries a failed phone report and can stop sharing', async ({ page, context }) => {
  const state = await setup(page, 'DRIVER')
  state.phoneFailures = 1
  await context.grantPermissions(['geolocation'])
  await context.setGeolocation({ latitude: 31.23, longitude: 121.47, accuracy: 10 })
  await page.goto('/driver/tasks')
  await page.getByRole('button', { name: '查看详情', exact: true }).click()
  await page.getByRole('button', { name: '开启手机位置共享' }).click()
  await expect.poll(() => state.phone.length).toBe(1)
  expect(state.phone[0]).toMatchObject({ latitude: 31.23, longitude: 121.47 })
  await expect(page.getByText('位置暂未同步，正在自动重试。')).toBeVisible()
  await expect(page.getByText(/最近上报/)).toBeVisible({ timeout: 8000 })
  await page.getByRole('button', { name: '停止位置共享' }).click()
  await expect(page.getByRole('button', { name: '开启手机位置共享' })).toBeVisible()
})

test('vehicle-bound phone reports move the marker on the fleet map', async ({ page, context }) => {
  const state = await setup(page, 'ADMIN')
  await page.goto('/tracking')
  await expect(page.getByRole('link', { name: '打开手机上报页' })).toHaveAttribute('href', '/report.html')
  const marker = page.getByRole('region', { name: '实时定位地图' }).locator('path.leaflet-interactive')
  await expect(marker).toBeVisible()
  const originalMarker = await marker.getAttribute('d')

  const phone = await context.newPage()
  const deviceToken = 'a'.repeat(43)
  await context.grantPermissions(['geolocation'])
  await context.setGeolocation({ latitude: 31.2321, longitude: 121.4721, accuracy: 8 })
  await phone.route('**/api/gps/report', async route => {
    expect(route.request().method()).toBe('POST')
    expect(route.request().headers()['x-device-token']).toBe(deviceToken)
    const position = route.request().postDataJSON()
    expect(position).toEqual({
      latitude: expect.any(Number), longitude: expect.any(Number),
      accuracy: 8, recordedAt: expect.any(String),
    })
    expect(Date.parse(position.recordedAt)).toBeGreaterThan(Date.now() - 20_000)
    Object.assign(state.vehicle.position, position)
    state.vehicle.revision = position.recordedAt
    await route.fulfill({ status: 204 })
  })
  await phone.goto('/report.html')
  await phone.getByLabel('设备密钥').fill(deviceToken)
  await phone.getByRole('button', { name: '开始上报' }).click()
  await expect(phone.getByRole('status')).toContainText('已上报')
  await expect(page.getByText('31.232100, 121.472100')).toBeVisible()
  await expect(marker).not.toHaveAttribute('d', originalMarker!)

  await context.setGeolocation({ latitude: 31.2331, longitude: 121.4731, accuracy: 8 })
  await expect(page.getByText('31.233100, 121.473100')).toBeVisible({ timeout: 12_000 })
  await phone.getByRole('button', { name: '停止上报' }).click()
  await expect(phone.getByRole('status')).toHaveText('已停止上报')
})

