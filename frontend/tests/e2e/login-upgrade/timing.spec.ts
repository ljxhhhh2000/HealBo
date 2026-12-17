import { execFile } from 'node:child_process'
import { setTimeout as wait } from 'node:timers/promises'
import { fileURLToPath } from 'node:url'
import { promisify } from 'node:util'
import type { Page, Response } from '@playwright/test'
import { anonymous, current, email, expect, samples, signedIn, test } from './fixtures'
import { AdminPage, LoginPage, responseFor, WorkspacePage } from './pages'

test.describe.configure({ mode: 'parallel', timeout: 33 * 60_000 })

type Sample = { started: number; received: number; status: number }

async function sample(perform: () => Promise<Response>): Promise<Sample> {
  const started = Date.now()
  const response = await perform()
  return { started, received: Date.now(), status: response.status() }
}

async function readLockDeadline(username: string) {
  const project = process.env.HEALBO_E2E_COMPOSE_PROJECT
  if (!project || !/^healbo-login-regression(?:-[a-z0-9]+)?$/.test(project)) {
    throw new Error('The timing phase requires the isolated Compose project to read its server deadline')
  }
  const repository = fileURLToPath(new URL('../../../../', import.meta.url))
  const query = 'print(db.login_failures.findOne({_id:' + JSON.stringify(username) + '}).blockedUntil.getTime())'
  const { stdout } = await promisify(execFile)('docker', [
    'compose', '-p', project, '-f', 'infra/docker-compose.yml', 'exec', '-T',
    'healbo-mongo', 'mongosh', 'healbo', '--quiet', '--eval', query
  ], { cwd: repository, timeout: 15_000 })
  const deadline = Number(stdout.trim())
  expect(Number.isSafeInteger(deadline) && deadline > 0, 'MongoDB 的服务端到期时间无效').toBe(true)
  return deadline
}

async function waitUntil(at: number) {
  const remaining = at - Date.now()
  if (remaining > 0) await wait(remaining)
}

async function checkWindow(anchor: Sample, checked: Sample, minimum: number, maximum: number) {
  const lower = checked.started - anchor.received
  const upper = checked.received - anchor.started
  await test.info().attach('请求观测时间区间', {
    body: JSON.stringify({ anchor, checked, lower, upper, expectedIntervalMs: [minimum, maximum] }),
    contentType: 'application/json'
  })
  expect(lower, '请求可能早于用例规定的秒级窗口').toBeGreaterThanOrEqual(minimum)
  expect(upper, '请求可能晚于用例规定的秒级窗口').toBeLessThan(maximum)
}

async function networkSample(response: Response): Promise<Sample> {
  await response.finished()
  const timing = response.request().timing()
  expect(timing.responseStart, '浏览器必须提供响应首字节时间').toBeGreaterThanOrEqual(0)
  return { started: timing.startTime, received: timing.startTime + timing.responseStart, status: response.status() }
}

async function visitWithNetworkTiming(page: Page, route: string) {
  const protectedResponse = responseFor(page, '/api/me')
  await page.goto(route, { waitUntil: 'commit' })
  return networkSample(await protectedResponse)
}

async function visit(page: Page, route: string) {
  return sample(async () => {
    const protectedResponse = responseFor(page, '/api/me')
    await page.goto(route, { waitUntil: 'commit' })
    return protectedResponse
  })
}

for (const scenario of [
  { id: 'TC-SESSION-002', label: '患者会话在空闲 29 分 59 秒时仍可访问', menu: '我的预约', path: '/appointments', role: 'PATIENT', at: 1_799_000, status: 200 },
  { id: 'TC-SESSION-004', label: '管理员会话在空闲 30 分 01 秒时失效', menu: '测试账号', path: '/admin/accounts', role: 'ADMIN', at: 1_801_000, status: 401 }
] as const) {
  test(scenario.id + ' ' + scenario.label, async ({ page, data }) => {
    const owner = scenario.role === 'PATIENT' ? await data.patient() : await data.admin()
    const workspace = new WorkspacePage(page)
    const anchor = await test.step('登录并以账号设置页确定最后一次主动请求', async () => {
      await signedIn(page, owner.username, owner)
      const reference = await visitWithNetworkTiming(page, '/account')
      expect(reference.status).toBe(200)
      await expect(workspace.menuItem(scenario.menu)).toBeVisible()
      return reference
    })
    const checked = await test.step('到达秒级窗口时在同一个工作台菜单访问目标页面', async () => {
      await waitUntil(anchor.received + scenario.at + 100)
      return networkSample(await workspace.openFromMenu(scenario.menu))
    })
    await test.step('核对请求窗口、页面及身份', async () => {
      await checkWindow(anchor, checked, scenario.at, scenario.at + 1_000)
      expect(checked.status).toBe(scenario.status)
      if (scenario.status === 200) {
        await expect(page).toHaveURL(url => url.pathname === scenario.path)
        await expect(workspace.appointments).toBeVisible()
        await current(page, { id: owner.id, role: 'PATIENT' })
      } else {
        await anonymous(page)
        expect(new URL(page.url()).searchParams.get('redirect')).toBe(scenario.path)
        await expect(new AdminPage(page).heading).toHaveCount(0)
      }
    })
  })
}

test('TC-SESSION-005 第 29 分钟主动访问为会话续期', async ({ page, data }) => {
  const user = await data.patient()
  const anchor = await test.step('登录并记录原始活跃时间', async () => {
    await signedIn(page, user.username, user)
    return visit(page, '/appointments')
  })
  await test.step('第 29 分钟主动访问', async () => {
    await waitUntil(anchor.received + 29 * 60_000)
    expect((await visit(page, '/appointments')).status).toBe(200)
    await expect(new WorkspacePage(page).appointments).toBeVisible()
  })
  await test.step('第 31 分钟仍可访问本人的预约', async () => {
    await waitUntil(anchor.received + 31 * 60_000)
    expect((await visit(page, '/appointments')).status).toBe(200)
    await expect(new WorkspacePage(page).appointments).toBeVisible()
    await current(page, { id: user.id, role: 'PATIENT' })
  })
})

test('TC-SESSION-008 会话到期后刷新并重新登录返回原页面', async ({ page, data }) => {
  const user = await data.patient()
  const anchor = await test.step('登录且打开受保护的预约页', async () => {
    await signedIn(page, user.username, user)
    return visit(page, '/appointments')
  })
  await test.step('空闲超过 30 分钟后刷新页面', async () => {
    await waitUntil(anchor.received + 1_802_000)
    const protectedResponse = responseFor(page, '/api/me')
    await page.reload({ waitUntil: 'commit' })
    expect((await protectedResponse).status()).toBe(401)
    await anonymous(page)
  })
  await test.step('重新登录返回原预约页', async () => {
    expect((await new LoginPage(page).signIn('email', user.username, samples.original)).status()).toBe(200)
    await expect(page).toHaveURL(/\/appointments$/)
    await expect(new WorkspacePage(page).appointments).toBeVisible()
    await current(page, { id: user.id, role: 'PATIENT' })
  })
})

for (const scenario of [
  { id: 'TC-LIMIT-006', label: '9 分 59 秒仍暂停', at: 599_000, status: 401 },
  { id: 'TC-LIMIT-008', label: '10 分 01 秒可重新登录', at: 601_000, status: 200 }
]) {
  test(scenario.id + ' ' + scenario.label, async ({ page, data }) => {
    const username = email()
    const user = await data.patient('email', username)
    const login = new LoginPage(page)
    const deadline = await test.step('为独立标识提交五次错误密码并只读核对服务端到期时间', async () => {
      await login.open()
      await login.fill('email', username, samples.wrong)
      for (let attempt = 0; attempt < 5; attempt++) expect((await login.submit()).status()).toBe(401)
      await expect(login.error).toBeVisible()
      return readLockDeadline(username)
    })
    const anchor = deadline - 600_000
    const checked = await test.step('暂停期间不发登录探测，按服务端时点从表单提交正确密码', async () => {
      await login.password.fill(samples.original)
      await waitUntil(anchor + scenario.at + 120)
      return networkSample(await login.submitWithEnter())
    })
    await test.step('核对时点和会话状态', async () => {
      await checkWindow({ started: anchor, received: anchor, status: 401 }, checked, scenario.at, scenario.at + 1_000)
      expect(checked.status).toBe(scenario.status)
      if (scenario.status === 401) {
        await anonymous(page)
      } else {
        await expect(new WorkspacePage(page).patient).toBeVisible()
        await current(page, { id: user.id, role: 'PATIENT' })
      }
    })
  })
}
