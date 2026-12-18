import { randomUUID } from 'node:crypto'
import { expect, test, type APIRequestContext, type Page } from '@playwright/test'

const smokeUser = process.env.SMOKE_ADMIN_USERNAME
const smokePassword = process.env.SMOKE_ADMIN_PASSWORD
test.skip(process.env.RUN_LIVE_SMOKE !== 'true', '需要运行连接独立测试库的后端')

async function post(api: APIRequestContext, path: string, data: object, token?: string) {
  const result = await api.post(`/api${path}`, { data, headers: token ? { Authorization: `Bearer ${token}` } : undefined })
  expect(result.ok(), `${path}: HTTP ${result.status()}`).toBeTruthy()
  return result.json()
}

async function stubTiles(page: Page) {
  await page.route('https://tile.openstreetmap.org/**', route => route.fulfill({
    contentType: 'image/png',
    body: Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=', 'base64'),
  }))
}

test('customer books, driver shares location and completes, and vehicle becomes available', async ({ page, browser, request }) => {
  test.setTimeout(60000)
  expect(smokeUser && smokePassword, '设置独立测试库的管理员账号与密码').toBeTruthy()
  const health = await request.get('/api/health/db')
  expect(health.ok(), '独立测试库通过结构检查').toBeTruthy()
  const id = randomUUID().slice(0, 10)
  const password = `Test-${randomUUID()}`
  const phone = '13800000000'
  const { token } = await post(request, '/auth/login', { username: smokeUser!, password: smokePassword! })
  const company = await post(request, '/admin/companies', { name: `联调车行-${id}`, licenseNo: id, licenseExpireAt: '2099-12-31', contactPhone: phone }, token)
  await post(request, `/admin/companies/${company.id}/audit`, { status: 'APPROVED' }, token)
  const vehicle = await post(request, `/admin/companies/${company.id}/vehicles`, { plateNo: `T${id}`, serviceLevel: 'BASIC', status: 'IDLE' }, token)
  const driverName = `司机-${id}`
  const driverUser = `driver-${id}`
  await post(request, `/admin/companies/${company.id}/staff`, {
    name: driverName, username: driverUser, password, phone, role: 'DRIVER', certNo: id, certExpireAt: '2099-12-31',
  }, token)
  const latitude = 22 + Number.parseInt(id.slice(0, 4), 16) / 65535
  const longitude = 113.1
  const device = await post(request, `/tracking/vehicles/${vehicle.id}/devices`, { name: '联调设备' }, token)
  const report = await request.post('/api/gps/report', {
    data: { latitude, longitude, recordedAt: new Date().toISOString() },
    headers: { 'X-Device-Token': device.token },
  })
  expect(report.status()).toBe(204)

  await stubTiles(page)
  await page.goto('/login')
  await page.getByRole('button', { name: '顾客注册 / 我要叫车' }).click()
  await page.getByLabel('姓名', { exact: true }).fill(`顾客-${id}`)
  await page.getByLabel('联系电话', { exact: true }).fill(phone)
  await page.getByLabel(/账号（/).fill(`customer-${id}`)
  await page.getByLabel(/密码（/).fill(password)
  const registration = page.waitForResponse(response => response.url().endsWith('/api/auth/register'))
  await page.getByRole('button', { name: '注册并登录' }).click()
  expect((await registration).status()).toBe(201)
  await page.getByRole('button', { name: '立即叫车', exact: true }).click()
  await page.getByLabel('联系电话', { exact: true }).fill(phone)
  await page.getByLabel('详细上车地址').fill('联调上车点')
  await page.getByLabel('目的地地址').fill('联调目的地')
  await page.getByText('查看或手动填写经纬度（WGS84）').click()
  await page.getByLabel('上车点纬度').fill(latitude.toFixed(7))
  await page.getByLabel('上车点经度').fill(longitude.toFixed(7))
  await page.getByLabel('目的地纬度').fill((latitude + 0.01).toFixed(7))
  await page.getByLabel('目的地经度').fill((longitude + 0.01).toFixed(7))
  await page.getByRole('button', { name: '提交并自动叫车' }).click()
  await page.getByRole('button', { name: '确认叫车', exact: true }).click()
  await expect(page.getByRole('list', { name: '转运进度' }).locator('[aria-current=step]')).toHaveText('已派车')
  await expect(page.getByText(`${vehicle.plateNo} · ${driverName}`, { exact: false }).first()).toBeVisible()

  const driverContext = await browser.newContext({ baseURL: new URL(page.url()).origin, geolocation: { latitude: latitude + 0.002, longitude }, permissions: ['geolocation'] })
  try {
    const driver = await driverContext.newPage()
    await stubTiles(driver)
    await driver.goto('/login')
    await driver.getByLabel('账号', { exact: true }).fill(driverUser)
    await driver.getByLabel('密码', { exact: true }).fill(password)
    await driver.getByRole('button', { name: '登录', exact: true }).click()
    await driver.getByRole('button', { name: '查看详情' }).click()
    await driver.getByRole('button', { name: '开启手机位置共享' }).click()
    await expect(driver.getByText(/最近上报/)).toBeVisible()
    for (const label of ['确认出发', '到达上车点', '确认患者上车', '确认送达']) {
      await driver.getByRole('dialog', { name: '转运订单详情' }).getByRole('button', { name: label, exact: true }).click()
      await driver.getByRole('dialog', { name: label, exact: true }).getByRole('button', { name: label, exact: true }).click()
    }
    await expect(driver.getByRole('heading', { name: '已完成' })).toBeVisible()
  } finally {
    await driverContext.close()
  }

  await expect(page.getByRole('list', { name: '转运进度' }).locator('[aria-current=step]')).toHaveText('已完成', { timeout: 12000 })
  await page.getByRole('button', { name: '加载本单轨迹' }).click()
  await expect(page.getByRole('button', { name: '刷新本单轨迹' })).toBeVisible()
  const vehicles = await request.get(`/api/admin/companies/${company.id}/vehicles`, { headers: { Authorization: `Bearer ${token}` } })
  expect(vehicles.ok()).toBeTruthy()
  expect((await vehicles.json()).items).toEqual([expect.objectContaining({ id: vehicle.id, status: 'IDLE' })])
})
