import { expect, test } from '@playwright/test'

test('切换手机号清空密码并聚焦，患者注册后返回原页面', async ({ page }) => {
  let registered = false
  const phone = '+8613800000000'
  const user = { id: 'p1', username: phone, roles: ['PATIENT'] }
  await page.route('**/api/**', async route => {
    const path = new URL(route.request().url()).pathname
    if (path === '/api/me' && !registered) {
      await route.fulfill({ status: 401, json: { message: 'Authentication required' } })
    } else if (path === '/api/auth/register') {
      expect(route.request().postDataJSON()).toEqual({ username: phone, password: 'Patient!1' })
      registered = true
      await route.fulfill({ json: user })
    } else {
      const response = path === '/api/auth/csrf' ? { token: 'test-token' }
        : path === '/api/account/contact' ? { phone, email: null } : user
      await route.fulfill({ json: response })
    }
  })

  await page.goto('/account')
  await expect(page.getByLabel('邮箱')).toBeVisible()
  await page.getByLabel('密码', { exact: true }).fill('Previous!1')
  await page.getByRole('button', { name: '切换手机号登录' }).click()
  await expect(page.getByLabel('手机号')).toBeFocused()
  await expect(page.getByLabel('密码', { exact: true })).toHaveValue('')
  await page.getByRole('button', { name: '忘记密码' }).click()
  await expect(page.getByRole('status')).toHaveText('如需找回密码，请联系院方工作人员')
  await page.getByRole('button', { name: '患者注册' }).click()
  await page.getByLabel('手机号').fill('13800000000')
  await page.getByLabel('密码', { exact: true }).fill('Patient!1')
  await page.getByRole('button', { name: '注册并登录' }).click()
  await expect(page).toHaveURL(/\/account$/)
  await expect(page.getByText('手机号 · ' + phone)).toBeVisible()
})

for (const scenario of [
  { role: 'ADMIN', requested: '/appointments', expected: '/admin/accounts' },
  { role: 'ADMIN', requested: '/admin/doctors', expected: '/admin/doctors' },
  { role: 'PATIENT', requested: '/admin/accounts', expected: '/' }
]) {
  test(scenario.role + ' 登录后从 ' + scenario.requested + ' 前往 ' + scenario.expected, async ({ page }) => {
    let authenticated = false
    const user = { id: 'test-user', username: 'Tester@example.com', roles: [scenario.role] }
    await page.route('**/api/**', async route => {
      const path = new URL(route.request().url()).pathname
      if (path === '/api/auth/login') authenticated = true
      if (path === '/api/me' && !authenticated) {
        await route.fulfill({ status: 401, json: { message: 'Authentication required' } })
      } else {
        const json = path === '/api/auth/csrf' ? { token: 'csrf-test' }
          : path === '/api/me' || path === '/api/auth/login' ? user : []
        await route.fulfill({ json })
      }
    })
    await page.goto(scenario.requested)
    await page.getByLabel('邮箱').fill(user.username)
    await page.getByLabel('密码', { exact: true }).fill('Example!1')
    await page.getByRole('button', { name: '登录', exact: true }).click()
    await expect.poll(() => new URL(page.url()).pathname).toBe(scenario.expected)
    await page.reload()
    await expect(page.getByRole('link', { name: '账号设置' })).toBeVisible()
    authenticated = false
    await page.reload()
    await expect(page.getByRole('heading', { name: '登录 Healbo' })).toBeVisible()
  })
}
