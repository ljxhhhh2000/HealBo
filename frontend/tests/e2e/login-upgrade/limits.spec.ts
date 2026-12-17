import { setTimeout as wait } from 'node:timers/promises'
import { anonymous, current, email, expect, phone, rejected, samples, signedIn, test } from './fixtures'
import { AdminPage, LoginPage, WorkspacePage, type Method } from './pages'

async function badAttempts(login: LoginPage, method: Method, username: string, count: number) {
  await login.open()
  if (method === 'phone') await login.switchTo('phone')
  await login.fill(method, username, samples.wrong)
  for (let attempt = 0; attempt < count; attempt++) {
    expect((await login.submit()).status()).toBe(401)
    await expect(login.error).toBeVisible()
  }
}

test('TC-LIMIT-001 错误密码显示统一提示且无会话', async ({ page, data }) => {
  const user = await data.patient()
  await test.step('用错误密码提交并核对失败提示和会话', async () => {
    await rejected(page, 'email', user.username, samples.wrong)
  })
})

test('TC-LIMIT-002 不存在的邮箱显示统一提示且无会话', async ({ page }) => {
  await test.step('用未创建标识提交并核对失败提示和会话', async () => {
    await rejected(page, 'email', email())
  })
})

test('TC-LIMIT-003 已禁用患者用正确手机号凭据也收到统一提示', async ({ page, data, freshPage }) => {
  const patient = await data.patient('phone')
  const admin = await data.admin()
  const control = await freshPage()
  await signedIn(control, admin.username, admin)
  await test.step('由管理员禁用患者', async () => {
    await new AdminPage(control).setEnabled(patient.username, false)
  })
  await test.step('从独立匿名页面使用正确手机号和密码', async () => {
    await rejected(page, 'phone', patient.username.slice(3))
  })
})

for (const scenario of [
  { id: 'TC-LIMIT-004', resetCheck: false },
  { id: 'TC-LIMIT-009', resetCheck: true }
]) {
  test(scenario.id + (scenario.resetCheck ? ' 登录成功重置连续失败次数' : ' 第五次提交正确密码可登录'), async ({ page, data, freshPage }) => {
    const owner = await data.patient()
    const login = new LoginPage(page)
    await test.step('为已启用账号连续提交四次错误密码', async () => {
      await badAttempts(login, 'email', owner.username, 4)
    })
    await test.step('第五次使用正确密码成功', async () => {
      await login.password.fill(samples.original)
      expect((await login.submit()).status()).toBe(200)
      await expect(new WorkspacePage(page).patient).toBeVisible()
      await current(page, { id: owner.id, role: 'PATIENT' })
    })
    if (scenario.resetCheck) {
      await test.step('在新浏览器错一次后，另一浏览器仍可登录', async () => {
        await rejected(await freshPage(), 'email', owner.username, samples.wrong)
        await signedIn(await freshPage(), owner.username, owner)
      })
    }
  })
}

for (const scenario of [
  { id: 'TC-LIMIT-005', method: 'email' },
  { id: 'TC-LIMIT-013', method: 'phone' }
] as const) {
  test(scenario.id + ' 五次失败后一秒内的正确凭据仍被拒绝', async ({ page, data, freshPage }) => {
    const number = phone()
    const owner = await data.patient('email', email(), number)
    const login = new LoginPage(page)
    const username = scenario.method === 'email' ? owner.username : number
    await test.step('先提交四次错误密码', async () => {
      await badAttempts(login, scenario.method, username, 4)
    })
    await test.step('第五次失败后按一秒窗口提交正确密码', async () => {
      const fifthStarted = Date.now()
      const fifth = await login.submit()
      const fifthReceived = Date.now()
      expect(fifth.status()).toBe(401)
      await expect(login.error).toBeVisible()
      await login.password.fill(samples.original)
      const waitMs = fifthReceived + 1_020 - Date.now()
      if (waitMs > 0) await wait(waitMs)
      const correctStarted = Date.now()
      const correct = await login.submit()
      const correctReceived = Date.now()
      const interval = [correctStarted - fifthReceived, correctReceived - fifthStarted]
      await test.info().attach('请求间隔的上下界', {
        body: JSON.stringify({ interval, fifth: fifth.status(), correct: correct.status() }),
        contentType: 'application/json'
      })
      expect(interval[0]).toBeGreaterThanOrEqual(1_000)
      expect(interval[1]).toBeLessThan(2_000)
      expect(correct.status()).toBe(401)
      await anonymous(page)
    })
    if (scenario.method === 'phone') {
      await test.step('同账号邮箱在手机暂停时仍可登录', async () => {
        await signedIn(await freshPage(), owner.username, owner)
      })
    }
  })
}

test('TC-LIMIT-010 邮箱锁定期间同一账号手机号仍可登录', async ({ page, data, freshPage }) => {
  const number = phone()
  const account = await data.patient('email', email(), number)
  await test.step('连续输错五次使邮箱暂停', async () => {
    await badAttempts(new LoginPage(page), 'email', account.username, 5)
  })
  await test.step('从独立窗口用原手机号认证为相同患者', async () => {
    await signedIn(await freshPage(), number, account, 'phone')
  })
})

test('TC-LIMIT-011 不同浏览器共享同一标识的暂停状态，另一患者可登录', async ({ page, data, freshPage }) => {
  const locked = await data.patient()
  const other = await data.patient()
  await test.step('令患者 A 的邮箱暂停', async () => {
    await badAttempts(new LoginPage(page), 'email', locked.username, 5)
  })
  await test.step('B 可登录，A 在新上下文仍被拒绝', async () => {
    await signedIn(await freshPage(), other.username, other)
    await rejected(await freshPage(), 'email', locked.username)
  })
})

test('TC-LIMIT-012 大小写不同的邮箱各自限流', async ({ page, data, freshPage }) => {
  const lower = email()
  const patient = await data.patient('email', 'R' + lower.slice(1))
  const admin = await data.admin(lower)
  await test.step('使大写标识暂停', async () => {
    await badAttempts(new LoginPage(page), 'email', patient.username, 5)
  })
  await test.step('小写管理员邮箱可建立自己的会话', async () => {
    await signedIn(await freshPage(), lower, admin)
  })
})
