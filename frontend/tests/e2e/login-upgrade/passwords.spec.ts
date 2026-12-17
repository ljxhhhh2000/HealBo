import type { Page } from '@playwright/test'
import { chromium } from '@playwright/test'
import { rm } from 'node:fs/promises'
import { anonymous, current, email, expect, phone, rejected, samples, signedIn, test } from './fixtures'
import { AdminPage, ChromePasswordManager, LoginPage, SettingsPage, WorkspacePage } from './pages'

async function openSettings(page: Page) {
  const settings = new SettingsPage(page)
  await settings.open()
  return settings
}

test('TC-PWD-001 改密后两种登录方式都使用相同新密码', async ({ page, data, freshPage }) => {
  const address = email()
  const number = phone()
  const user = await data.patient('email', address, number)
  await signedIn(page, address, user)
  await test.step('在账号设置用原密码确认修改', async () => {
    const settings = await openSettings(page)
    await settings.changePassword(samples.original, samples.next)
    await expect(settings.status).toHaveText('已保存')
  })
  await test.step('两种登录方式的新密码都指向同一患者，旧密码均失败', async () => {
    await signedIn(await freshPage(), address, user, 'email', samples.next)
    await signedIn(await freshPage(), number, user, 'phone', samples.next)
    await rejected(await freshPage(), 'email', address, samples.original)
    await rejected(await freshPage(), 'phone', number, samples.original)
  })
})

for (const scenario of [
  { id: 'TC-PWD-002', next: samples.next, label: '管理员改密后新密码可登录且旧密码失效' },
  { id: 'TC-PWD-009', next: samples.longest, label: '管理员接受十三字符密码' }
]) {
  test(scenario.id + ' ' + scenario.label, async ({ page, data, freshPage }) => {
    const owner = await data.admin()
    await signedIn(page, owner.username, owner)
    await test.step('修改管理员的当前密码', async () => {
      const settings = await openSettings(page)
      await settings.changePassword(samples.original, scenario.next)
      await expect(settings.status).toHaveText('已保存')
    })
    await test.step('新密码进入管理工作台，原密码失败', async () => {
      await signedIn(await freshPage(), owner.username, owner, 'email', scenario.next)
      await rejected(await freshPage(), 'email', owner.username, samples.original)
    })
  })
}

test('TC-PWD-003 患者改密只保留发起改密的会话', async ({ page, data, freshPage }) => {
  const number = phone()
  const user = await data.patient('email', email(), number)
  const [emailBrowser, phoneBrowser] = await Promise.all([freshPage(), freshPage()])
  await test.step('建立三条独立会话，覆盖邮箱和手机号', async () => {
    await signedIn(page, user.username, user)
    await signedIn(emailBrowser, user.username, user)
    await signedIn(phoneBrowser, number, user, 'phone')
  })
  await test.step('首条会话修改密码', async () => {
    const settings = await openSettings(page)
    await settings.changePassword(samples.original, samples.next)
    await expect(settings.status).toHaveText('已保存')
  })
  await test.step('另两条会话都失效，发起会话仍能访问数据', async () => {
    for (const browser of [emailBrowser, phoneBrowser]) {
      await browser.goto('/appointments')
      await anonymous(browser)
      await expect(new WorkspacePage(browser).appointments).toHaveCount(0)
    }
    await page.goto('/appointments')
    await expect(new WorkspacePage(page).appointments).toBeVisible()
    await current(page, { id: user.id, role: 'PATIENT' })
  })
})

test('TC-PWD-004 管理员改密撤销另一条管理员会话', async ({ page, data, freshPage }) => {
  const admin = await data.admin()
  const other = await freshPage()
  await signedIn(page, admin.username, admin)
  await signedIn(other, admin.username, admin)
  await test.step('在首个浏览器改密', async () => {
    const settings = await openSettings(page)
    await settings.changePassword(samples.original, samples.next)
    await expect(settings.status).toHaveText('已保存')
  })
  await test.step('另一个浏览器被引回登录页且无管理内容', async () => {
    const managementRequests: string[] = []
    other.on('request', request => {
      if (new URL(request.url()).pathname.startsWith('/api/admin/')) managementRequests.push(request.url())
    })
    await other.reload()
    await anonymous(other)
    await expect(new AdminPage(other).heading).toHaveCount(0)
    expect(managementRequests).toEqual([])
  })
})

test('TC-PWD-005 当前密码错误不影响原密码和其他会话', async ({ page, data, freshPage }) => {
  const user = await data.patient()
  const other = await freshPage()
  await signedIn(page, user.username, user)
  await signedIn(other, user.username, user)
  await test.step('用错误当前密码提交有效新密码', async () => {
    const settings = await openSettings(page)
    await settings.changePassword(samples.wrong, samples.next)
    await expect(settings.status).toHaveText('当前密码错误')
  })
  await test.step('原密码可登录，另一条会话仍可访问受保护页', async () => {
    await signedIn(await freshPage(), user.username, user)
    await other.goto('/appointments')
    await expect(new WorkspacePage(other).appointments).toBeVisible()
    await current(other, { id: user.id, role: 'PATIENT' })
  })
})

test('TC-PWD-006 管理员留空当前密码无法改密', async ({ page, data, freshPage }) => {
  const admin = await data.admin()
  await signedIn(page, admin.username, admin)
  await test.step('只填写新密码并尝试提交', async () => {
    const settings = await openSettings(page)
    await settings.changePassword('', samples.next)
    await expect(settings.currentPassword).toHaveValue('')
  })
  await test.step('在匿名浏览器中使用原密码进入管理工作台', async () => {
    await signedIn(await freshPage(), admin.username, admin)
  })
})

for (const scenario of [
  { id: 'TC-PWD-008', password: samples.original, accepted: true, label: '注册接受八字符密码' },
  { id: 'TC-PWD-010', password: 'Abcd12!', accepted: false, label: '注册拒绝七字符密码' },
  { id: 'TC-PWD-012', password: '1234567!', accepted: false, label: '注册拒绝无英文字母的密码' },
  { id: 'TC-PWD-015', password: 'Abc12.?#', accepted: true, label: '注册接受英文句点及附加字符' },
  { id: 'TC-PWD-016', password: 'Abcdef1！', accepted: false, label: '全角叹号不能满足英文标点规则' }
]) {
  test(scenario.id + ' ' + scenario.label, async ({ page, freshPage }) => {
    const username = email()
    const login = new LoginPage(page)
    await login.open()
    await login.registerMode('email')
    await test.step('填写指定规则和长度的密码并提交', async () => {
      await login.fill('email', username, scenario.password)
      if (scenario.accepted) expect((await login.submit(true)).status()).toBe(200)
      else await login.clickSubmit(true)
    })
    await test.step('核对账号是否创建及登录结果', async () => {
      if (scenario.accepted) {
        await expect(new WorkspacePage(page).patient).toBeVisible()
        const me = await page.request.get('/api/me')
        expect(me.status()).toBe(200)
        expect(await me.json()).toMatchObject({ username, roles: ['PATIENT'] })
      } else {
        await anonymous(page)
        await rejected(await freshPage(), 'email', username, scenario.password)
      }
    })
  })
}

for (const scenario of [
  { id: 'TC-PWD-011', password: 'Abcdefghijk12!', role: 'PATIENT', label: '拒绝十四字符新密码' },
  { id: 'TC-PWD-013', password: 'Abcdefg!', role: 'PATIENT', label: '拒绝不含数字的新密码' },
  { id: 'TC-PWD-014', password: 'Abcdef1?', role: 'ADMIN', label: '拒绝只有问号作为标点的新密码' }
] as const) {
  test(scenario.id + ' ' + scenario.label, async ({ page, data, freshPage }) => {
    const owner = scenario.role === 'ADMIN' ? await data.admin() : await data.patient()
    await signedIn(page, owner.username, owner)
    await test.step('提供正确当前密码和不符合规则的新密码', async () => {
      const settings = await openSettings(page)
      await settings.changePassword(samples.original, scenario.password)
      await expect(settings.status).toContainText('密码须为')
    })
    await test.step('原密码依然有效', async () => {
      await signedIn(await freshPage(), owner.username, owner)
    })
  })
}

test('TC-PWD-017 新密码可通过真实剪贴板粘贴', async ({ page, data, freshPage, baseURL }) => {
  const owner = await data.patient()
  await signedIn(page, owner.username, owner)
  const settings = await openSettings(page)
  await test.step('在独立浏览器填充剪贴板并按快捷键粘贴', async () => {
    await page.context().grantPermissions(['clipboard-read', 'clipboard-write'], { origin: baseURL })
    await page.bringToFront()
    await page.evaluate(value => navigator.clipboard.writeText(value), samples.next)
    try {
      await settings.currentPassword.fill(samples.original)
      await settings.newPassword.press('ControlOrMeta+V')
      await expect(settings.newPassword).toHaveValue(samples.next)
      await settings.savePassword.click()
      await expect(settings.status).toHaveText('已保存')
    } finally {
      await page.evaluate(() => navigator.clipboard.writeText(''))
    }
  })
  await test.step('粘贴的新密码能用于登录', async () => {
    await signedIn(await freshPage(), owner.username, owner, 'email', samples.next)
  })
})

test('TC-PWD-018 Chrome 密码管理器填充后可登录', async ({ data, baseURL }, testInfo) => {
  const owner = await data.patient()
  if (!baseURL) throw new Error('The isolated test URL is required by Chrome Password Manager')
  const profile = testInfo.outputPath('temporary-chrome-profile')
  const context = await chromium.launchPersistentContext(profile, { channel: 'chrome', baseURL, locale: 'zh-CN' })
  try {
    const page = await context.newPage()
    await test.step('在全新 Chrome 配置中添加本轮模拟患者凭据', async () => {
      await new ChromePasswordManager(page).add(baseURL, owner.username, samples.original)
    })
    await test.step('由密码管理器自动填充并通过真实登录页提交', async () => {
      const login = new LoginPage(page)
      await login.open()
      await expect(login.account('email')).toHaveValue(owner.username)
      await expect(login.password).toHaveValue(samples.original)
      expect((await login.submit()).status()).toBe(200)
      await expect(new WorkspacePage(page).patient).toBeVisible()
      await current(page, { id: owner.id, role: 'PATIENT' })
    })
  } finally {
    await context.close()
    await rm(profile, { recursive: true, force: true })
  }
})
