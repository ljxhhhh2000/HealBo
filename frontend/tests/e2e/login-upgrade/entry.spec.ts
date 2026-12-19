import { anonymous, current, email, expect, identifier, phone, rejected, samples, signedIn, test } from './fixtures'
import { AdminPage, LoginPage, WorkspacePage, type Method } from './pages'

for (const { id, method } of [
  { id: 'TC-REG-001', method: 'email' },
  { id: 'TC-REG-002', method: 'phone' }
] as const) {
  test(id + ' 注册后无需验证即可访问患者页面', async ({ page }) => {
    const login = new LoginPage(page)
    const value = method === 'email' ? email() : phone()
    const account = await test.step('从匿名入口提交未占用的标识', async () => {
      await login.open()
      await login.registerMode(method)
      if (method === 'phone') await expect(login.prefix).toBeVisible()
      await login.fill(method, value, samples.original)
      const response = await login.submit(true)
      expect(response.status()).toBe(200)
      return await response.json() as { id: string; username: string }
    })
    await test.step('确认已创建账号并自动进入受保护页面', async () => {
      expect(account.username).toBe(identifier(method, value))
      await expect(new WorkspacePage(page).patient).toBeVisible()
      await page.goto('/appointments')
      await expect(new WorkspacePage(page).appointments).toBeVisible()
      await current(page, { id: account.id, role: 'PATIENT' })
    })
  })
}

test('TC-REG-003 邮箱大小写不同可注册为独立患者', async ({ page, data, freshPage }) => {
  const lower = email()
  const upper = 'R' + lower.slice(1)
  const owner = await data.patient('email', upper)
  const login = new LoginPage(page)
  const account = await test.step('注册同一拼写的小写标识', async () => {
    await login.open()
    await login.registerMode('email')
    await login.fill('email', lower, samples.original)
    const response = await login.submit(true)
    expect(response.status()).toBe(200)
    return await response.json() as { id: string; username: string }
  })
  await test.step('两个拼写分别认证为不同患者', async () => {
    expect(account.id).not.toBe(owner.id)
    expect(account.username).toBe(lower)
    await expect(new WorkspacePage(page).patient).toBeVisible()
    await current(page, { id: account.id, role: 'PATIENT' })
    await signedIn(await freshPage(), upper, owner)
  })
})

for (const scenario of [
  { id: 'TC-REG-004', role: 'PATIENT', method: 'email' },
  { id: 'TC-REG-005', role: 'ADMIN', method: 'email' },
  { id: 'TC-REG-006', role: 'PATIENT', method: 'phone' }
] as const) {
  test(scenario.id + ' 已占用的' + scenario.method + '不能用于注册', async ({ page, data, freshPage }) => {
    const value = scenario.method === 'email' ? email() : phone()
    const owner = scenario.role === 'ADMIN' ? await data.admin(value) : await data.patient(scenario.method, value)
    const login = new LoginPage(page)
    await test.step('尝试用相同标识和不同密码注册', async () => {
      await login.open()
      await login.registerMode(scenario.method)
      await login.fill(scenario.method, value, samples.other)
      expect((await login.submit(true)).status()).toBe(409)
    })
    await test.step('未建立新会话且原持有人可登录', async () => {
      await anonymous(page)
      await signedIn(await freshPage(), value, owner, scenario.method)
    })
  })
}

for (const scenario of [
  { id: 'TC-REG-007', kind: 'phone', value: '1380000103' },
  { id: 'TC-REG-009', kind: 'email', value: '' }
] as const) {
  test(scenario.id + ' 拒绝缺失或不完整的注册标识', async ({ page }) => {
    const login = new LoginPage(page)
    await test.step('输入不完整的标识并尝试注册', async () => {
      await login.open()
      await login.registerMode(scenario.kind)
      await login.fill(scenario.kind, scenario.value, samples.original)
      await login.clickSubmit(true)
    })
    await test.step('无注册会话', async () => {
      await expect.poll(() => login.account(scenario.kind).evaluate((input: HTMLInputElement) => input.validity.valid)).toBe(false)
      await anonymous(page)
    })
  })
}

test('TC-REG-008 十二位手机号不能成为登录标识', async ({ page }) => {
  const login = new LoginPage(page)
  const long = phone() + '1'
  await test.step('填写十二位号码，按页面允许的方式提交', async () => {
    await login.open()
    await login.registerMode('phone')
    await login.fill('phone', long, samples.original)
    const actual = await login.account('phone').inputValue()
    if (actual.length === 11) {
      const response = await login.submit(true)
      if (response.ok()) expect((await response.json()).username).not.toBe('+86' + long)
      else await anonymous(page)
    } else {
      await login.clickSubmit(true)
      await anonymous(page)
    }
  })
  await test.step('确认十二位原值不能成为手机号账号', async () => {
    const response = await page.request.get('/api/me')
    if (response.ok()) expect((await response.json()).username).not.toBe('+86' + long)
    else expect(response.status()).toBe(401)
  })
})

test('TC-REG-010 注册区号固定为 +86', async ({ page }) => {
  const login = new LoginPage(page)
  await test.step('尝试编辑固定区号', async () => {
    await login.open()
    await login.registerMode('phone')
    await login.prefix.click()
    await page.keyboard.press('Backspace')
    await page.keyboard.type('+1')
  })
  await test.step('区号仍为 +86 且不可编辑', async () => {
    await expect(login.prefix).toBeVisible()
    expect(await login.prefix.evaluate(element => (element as HTMLElement).isContentEditable)).toBe(false)
  })
})

test('TC-REG-011 并发注册只创建一个归属和会话', async ({ page, data, freshPage }) => {
  const username = email()
  const other = await freshPage()
  const second = new LoginPage(other)
  const first = new LoginPage(page)
  const responses = await test.step('两个匿名浏览器准备不同密码并同时提交同一邮箱', async () => {
    await Promise.all([first.open(), second.open()])
    await Promise.all([first.registerMode('email'), second.registerMode('email')])
    await Promise.all([first.fill('email', username, samples.original), second.fill('email', username, samples.other)])
    return Promise.all([first.submit(true), second.submit(true)])
  })
  await test.step('仅一个成功并与账号列表中的唯一归属相符', async () => {
    expect(responses.map(response => response.status()).sort()).toEqual([200, 409])
    const winner = responses[0].ok() ? 0 : 1
    const [authenticated, unauthenticated] = winner === 0 ? [page, other] : [other, page]
    const account = await responses[winner].json() as { id: string }
    await expect(new WorkspacePage(authenticated).patient).toBeVisible()
    await current(authenticated, { id: account.id, role: 'PATIENT' })
    await anonymous(unauthenticated)
    const admin = await data.admin()
    const administrator = await freshPage()
    await signedIn(administrator, admin.username, admin)
    const row = new AdminPage(administrator).account(username)
    await expect(row).toHaveCount(1)
    await expect(row.getByRole('cell', { name: account.id, exact: true })).toBeVisible()
  })
})

for (const scenario of [
  { id: 'TC-LOGIN-001', role: 'PATIENT', method: 'email' },
  { id: 'TC-LOGIN-002', role: 'PATIENT', method: 'phone' },
  { id: 'TC-LOGIN-003', role: 'ADMIN', method: 'email' }
] as const) {
  test(scenario.id + ' 从共用入口登录对应工作台', async ({ page, data }) => {
    const account = scenario.role === 'ADMIN' ? await data.admin() : await data.patient(scenario.method)
    const login = new LoginPage(page)
    await test.step('打开默认邮箱模式并提交账号', async () => {
      await login.open()
      await expect(login.account('email')).toBeVisible()
      const username = scenario.method === 'phone' ? account.username.slice(3) : account.username
      expect((await login.signIn(scenario.method, username, samples.original)).status()).toBe(200)
    })
    await test.step('核对工作台与账号角色', async () => {
      if (scenario.role === 'ADMIN') {
        await expect(page).toHaveURL(/\/admin\/accounts$/)
        await expect(new AdminPage(page).heading).toBeVisible()
      } else {
        await expect(page).toHaveURL(/\/chat$/)
        await expect(new WorkspacePage(page).patient).toBeVisible()
      }
      await current(page, { id: account.id, role: scenario.role })
    })
  })
}

for (const scenario of [
  { id: 'TC-LOGIN-004', from: 'email', to: 'phone' },
  { id: 'TC-LOGIN-005', from: 'phone', to: 'email' }
] as const) {
  test(scenario.id + ' 切换方式清空密码并聚焦账号', async ({ page }) => {
    const login = new LoginPage(page)
    await test.step('在原方式输入密码后切换', async () => {
      await login.open()
      if (scenario.from === 'phone') await login.switchTo('phone')
      await login.password.fill(samples.original)
      await login.switchTo(scenario.to)
    })
    await test.step('核对焦点与清空结果', async () => {
      await expect(login.account(scenario.to)).toBeFocused()
      await expect(login.password).toHaveValue('')
    })
  })
}

test('TC-LOGIN-006 切换以后不可沿用旧密码', async ({ page, data }) => {
  const number = phone()
  const account = await data.patient('email', email(), number)
  const login = new LoginPage(page)
  await test.step('填写邮箱凭据后切换至手机号，只填写手机号并提交', async () => {
    await login.open()
    await login.fill('email', account.username, samples.original)
    await login.switchTo('phone')
    await login.account('phone').fill(number)
    await login.clickSubmit()
  })
  await test.step('仍为匿名且没有沿用密码', async () => {
    await expect(login.password).toHaveValue('')
    await anonymous(page)
  })
})

test('TC-LOGIN-007 连续切换均聚焦对应输入框', async ({ page }) => {
  const login = new LoginPage(page)
  await login.open()
  await test.step('切换手机号后检查焦点', async () => {
    await login.switchTo('phone')
    await expect(login.account('phone')).toBeFocused()
    await expect(login.password).toHaveValue('')
  })
  await test.step('立即切回邮箱并检查焦点', async () => {
    await login.switchTo('email')
    await expect(login.account('email')).toBeFocused()
    await expect(login.password).toHaveValue('')
  })
})

test('TC-LOGIN-008 邮箱不同大小写不能认证到原账号', async ({ page, data }) => {
  const lower = email()
  await data.patient('email', 'R' + lower.slice(1))
  await test.step('用未注册的小写标识提交正确密码，检查统一失败且无会话', async () => {
    await rejected(page, 'email', lower)
  })
})

test('TC-LOGIN-009 邮箱大小写不同的患者和管理员各自登录', async ({ page, data, freshPage }) => {
  const lower = email()
  const patient = await data.patient('email', 'R' + lower.slice(1))
  const admin = await data.admin(lower)
  await test.step('分别在独立浏览器核对标识、会话和对应角色工作台', async () => {
    await signedIn(page, patient.username, patient)
    await signedIn(await freshPage(), admin.username, admin)
  })
})

test('TC-LOGIN-010 十位手机号不能建立会话', async ({ page, data }) => {
  const owner = await data.patient('phone')
  const login = new LoginPage(page)
  await test.step('输入绑定号码的前十位并提交', async () => {
    await login.open()
    await login.switchTo('phone')
    await login.fill('phone', owner.username.slice(3, -1), samples.original)
    await login.clickSubmit()
  })
  await test.step('表单仍处于匿名状态', async () => { await anonymous(page) })
})

for (const scenario of [
  { id: 'TC-PWD-020', mode: 'empty' },
  { id: 'TC-PWD-021', mode: 'phone' },
  { id: 'TC-PWD-022', mode: 'unknown' }
] as const) {
  test(scenario.id + ' 忘记密码仅展示院方联系说明', async ({ page, data, freshPage }) => {
    const login = new LoginPage(page)
    const patient = scenario.mode === 'phone' ? await data.patient('phone') : undefined
    await login.open()
    if (patient) {
      await login.switchTo('phone')
      await login.account('phone').fill(patient.username.slice(3))
    } else if (scenario.mode === 'unknown') {
      await login.account('email').fill(email())
    }
    const requests: string[] = []
    page.on('request', request => {
      const url = new URL(request.url())
      if (url.pathname.startsWith('/api/')) requests.push(url.pathname)
    })
    await test.step('打开忘记密码并观察页面和网络', async () => {
      await login.recover()
      await expect(login.notice).toHaveText('如需找回密码，请联系院方工作人员')
      expect(requests).toEqual([])
    })
    if (patient) {
      await test.step('确认原手机号和密码仍能认证', async () => {
        await signedIn(await freshPage(), patient.username.slice(3), patient, 'phone')
      })
    }
  })
}
