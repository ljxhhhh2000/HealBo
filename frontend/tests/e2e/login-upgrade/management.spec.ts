import { anonymous, book, email, expect, phone, rootAdmin, samples, signedIn, test, type Account } from './fixtures'
import { AdminPage, LoginPage, WorkspacePage } from './pages'

async function assertAudit(admin: AdminPage, actor: string, target: string, action: string, result: '成功' | '失败') {
  await admin.openAudit()
  const row = admin.audit(actor, target, action, result)
  await expect(row).toBeVisible()
  await expect(row.getByRole('cell').filter({ hasText: /\d{4}\/\d{1,2}\/\d{1,2}/ })).toBeVisible()
}

test('TC-ADMIN-001 首次部署初始化管理员能登录账号管理', async ({ page, data }) => {
  const bootstrap = rootAdmin()
  const login = new LoginPage(page)
  await test.step('从共用页面登录部署初始化账号', async () => {
    await login.open()
    expect((await login.signIn('email', bootstrap.username, bootstrap.password)).status()).toBe(200)
  })
  await test.step('管理工作台可用且初始化账号包含管理员角色', async () => {
    const admin = new AdminPage(page)
    await expect(admin.heading).toBeVisible()
    const me = await page.request.get('/api/me')
    expect(me.status()).toBe(200)
    const actor = await me.json() as Account
    expect(actor).toMatchObject({ username: bootstrap.username, roles: ['ADMIN'] })
    await expect(admin.account(bootstrap.username)).toBeVisible()
  })
})

test('TC-ADMIN-002 已有管理员开通新管理员并留下审计', async ({ page, data, freshPage }) => {
  const owner = await data.admin()
  await signedIn(page, owner.username, owner)
  const admin = new AdminPage(page)
  const target = email()
  const result = await test.step('在管理表单填入新管理员邮箱和初始密码', async () => {
    const response = await admin.createAdmin(target, samples.original)
    expect(response.status()).toBe(201)
    return await response.json() as Account
  })
  await test.step('新管理员拥有单一角色，并核对开通审计', async () => {
    expect(result.roles).toEqual(['ADMIN'])
    await signedIn(await freshPage(), target, result)
    await assertAudit(admin, owner.id, result.id, 'ACCOUNT_CREATE', '成功')
  })
})

test('TC-ADMIN-004 已占用患者邮箱不可开通管理员', async ({ page, data, freshPage }) => {
  const patient = await data.patient()
  const owner = await data.admin()
  await signedIn(page, owner.username, owner)
  const admin = new AdminPage(page)
  await test.step('提交与患者完全相同的邮箱', async () => {
    expect((await admin.createAdmin(patient.username, samples.other)).status()).toBe(409)
  })
  await test.step('仅原患者持有标识并可继续认证', async () => {
    const row = admin.account(patient.username)
    await expect(row).toHaveCount(1)
    await expect(row.getByRole('cell', { name: 'PATIENT', exact: true })).toBeVisible()
    await signedIn(await freshPage(), patient.username, patient)
  })
})

test('TC-ADMIN-005 可开通与患者标识仅大小写不同的管理员', async ({ page, data, freshPage }) => {
  const target = email()
  const patient = await data.patient('email', 'R' + target.slice(1))
  const owner = await data.admin()
  await signedIn(page, owner.username, owner)
  const account = await test.step('使用小写邮箱创建管理员', async () => {
    const response = await new AdminPage(page).createAdmin(target, samples.original)
    expect(response.status()).toBe(201)
    return await response.json() as Account
  })
  await test.step('两个拼写分别登录患者和管理工作台', async () => {
    expect(account.roles).toEqual(['ADMIN'])
    await signedIn(await freshPage(), patient.username, patient)
    await signedIn(await freshPage(), target, account)
  })
})

test('TC-ADMIN-006 禁用患者使三条旧会话失效并写入审计', async ({ page, data, freshPage }) => {
  const owner = await data.admin()
  const number = phone()
  const patient = await data.patient('email', email(), number)
  const sessions = await Promise.all([freshPage(), freshPage(), freshPage()])
  await signedIn(page, owner.username, owner)
  await test.step('建立包含邮箱和手机号的三个独立会话', async () => {
    await signedIn(sessions[0], patient.username, patient)
    await signedIn(sessions[1], number, patient, 'phone')
    await signedIn(sessions[2], patient.username, patient)
  })
  const admin = new AdminPage(page)
  await test.step('禁用目标患者', async () => {
    await admin.setEnabled(patient.username, false)
  })
  await test.step('三条旧会话首次访问受保护页面均需要登录', async () => {
    for (const session of sessions) {
      await session.goto('/appointments')
      await anonymous(session)
    }
    await assertAudit(admin, owner.id, patient.id, 'ACCOUNT_DISABLE', '成功')
  })
})

test('TC-ADMIN-007 恢复患者后旧会话仍无效且原预约保留', async ({ page, data, freshPage }) => {
  const owner = await data.admin()
  const patient = await data.patient()
  const patientPage = await freshPage()
  await signedIn(page, owner.username, owner)
  await signedIn(patientPage, patient.username, patient)
  const appointment = await book(patientPage, data)
  const admin = new AdminPage(page)
  await test.step('禁用时保留旧浏览器，再重新启用', async () => {
    await admin.setEnabled(patient.username, false)
    await admin.setEnabled(patient.username, true)
  })
  await test.step('旧会话无效，重新登录后可查看原预约', async () => {
    await patientPage.reload()
    await anonymous(patientPage)
    const login = new LoginPage(patientPage)
    expect((await login.signIn('email', patient.username, samples.original)).status()).toBe(200)
    await expect(new WorkspacePage(patientPage).appointments).toBeVisible()
    await expect(patientPage.getByText(appointment, { exact: true })).toBeVisible()
    await assertAudit(admin, owner.id, patient.id, 'ACCOUNT_ENABLE', '成功')
  })
})

test('TC-ADMIN-008 禁用一条患者会话不影响另一位患者', async ({ page, data, freshPage }) => {
  const admin = await data.admin()
  const [target, other] = await Promise.all([data.patient(), data.patient()])
  const [targetPage, otherPage] = await Promise.all([freshPage(), freshPage()])
  await signedIn(page, admin.username, admin)
  await signedIn(targetPage, target.username, target)
  await signedIn(otherPage, other.username, other)
  await test.step('管理员只禁用目标患者', async () => {
    await new AdminPage(page).setEnabled(target.username, false)
  })
  await test.step('目标会话失效，另一患者仍可读取自己的预约', async () => {
    await targetPage.goto('/appointments')
    await anonymous(targetPage)
    await otherPage.goto('/appointments')
    await expect(new WorkspacePage(otherPage).appointments).toBeVisible()
  })
})

test('TC-ADMIN-012 启用患者不会恢复其唯一的旧会话', async ({ page, data, freshPage }) => {
  const owner = await data.admin()
  const patient = await data.patient()
  const old = await freshPage()
  await signedIn(page, owner.username, owner)
  await signedIn(old, patient.username, patient)
  const admin = new AdminPage(page)
  await test.step('保留旧会话，禁用并重新启用目标账号', async () => {
    await admin.setEnabled(patient.username, false)
    await admin.setEnabled(patient.username, true)
  })
  await test.step('列表显示已启用且旧浏览器仍需登录', async () => {
    await expect(admin.account(patient.username).getByRole('cell', { name: '启用', exact: true })).toBeVisible()
    await old.goto('/appointments')
    await anonymous(old)
  })
})

for (const scenario of [
  { id: 'TC-ROLE-002', path: '/admin/accounts', role: 'ADMIN', label: '管理员登录后返回账号管理' },
  { id: 'TC-ROLE-003', path: '/admin/accounts', role: 'PATIENT', label: '患者登录后不进入管理页' },
  { id: 'TC-ROLE-004', path: '/chat', role: 'ADMIN', label: '管理员不能从患者预约工作区返回' }
] as const) {
  test(scenario.id + ' ' + scenario.label, async ({ page, data }) => {
    const user = scenario.role === 'ADMIN' ? await data.admin() : await data.patient()
    const login = new LoginPage(page)
    await test.step('从指定受保护页面进入共用登录并提交凭据', async () => {
      await login.open(scenario.path)
      await expect(login.heading).toBeVisible()
      expect(new URL(page.url()).searchParams.get('redirect')).toBe(scenario.path)
      expect((await login.signIn('email', user.username, samples.original)).status()).toBe(200)
    })
    await test.step('核对对应工作台和未授权界面不可见', async () => {
      const admin = new AdminPage(page)
      const workspace = new WorkspacePage(page)
      if (scenario.role === 'ADMIN') {
        await expect(page).toHaveURL(/\/admin\/accounts$/)
        await expect(admin.heading).toBeVisible()
        await expect(admin.account(user.username)).toBeVisible()
        await expect(workspace.bookingPane).toHaveCount(0)
      } else {
        await expect(page).toHaveURL(/\/chat$/)
        await expect(workspace.patient).toBeVisible()
        await expect(admin.heading).toHaveCount(0)
      }
    })
  })
}
