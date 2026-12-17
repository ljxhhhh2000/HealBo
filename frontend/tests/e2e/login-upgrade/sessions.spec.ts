import { anonymous, current, expect, signedIn, test } from './fixtures'
import { responseFor, WorkspacePage } from './pages'

test('TC-SESSION-001 有效会话刷新后仍能访问本人预约', async ({ page, data }) => {
  const user = await data.patient()
  await test.step('建立患者会话并打开受保护页', async () => {
    await signedIn(page, user.username, user)
    await page.goto('/appointments')
    await expect(new WorkspacePage(page).appointments).toBeVisible()
  })
  await test.step('刷新收到最新有效响应并保持原账号', async () => {
    const response = responseFor(page, '/api/me')
    await page.reload()
    expect((await response).status()).toBe(200)
    await expect(new WorkspacePage(page).appointments).toBeVisible()
    await current(page, { id: user.id, role: 'PATIENT' })
  })
})

test('TC-SESSION-009 主动退出后访问原受保护页需要登录', async ({ page, data }) => {
  const user = await data.patient()
  await signedIn(page, user.username, user)
  await page.goto('/appointments')
  const workspace = new WorkspacePage(page)
  await test.step('从预约页退出登录', async () => {
    expect((await workspace.logout()).status()).toBe(204)
  })
  await test.step('原浏览器再次访问预约页被引导登录', async () => {
    await page.goto('/appointments')
    await anonymous(page)
    await expect(workspace.appointments).toHaveCount(0)
  })
})

test('TC-SESSION-010 同一浏览器的第二个标签页同时失效', async ({ page, data }) => {
  const user = await data.patient()
  const workspace = new WorkspacePage(page)
  await signedIn(page, user.username, user)
  const sibling = await page.context().newPage()
  await test.step('两个标签使用同一会话打开受保护页', async () => {
    await page.goto('/appointments')
    await sibling.goto('/appointments')
    await expect(workspace.appointments).toBeVisible()
    await expect(new WorkspacePage(sibling).appointments).toBeVisible()
  })
  await test.step('首个标签退出，第二个标签刷新也需要重新登录', async () => {
    expect((await workspace.logout()).status()).toBe(204)
    await sibling.reload()
    await anonymous(sibling)
  })
})
