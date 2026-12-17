import { execFile } from 'node:child_process'
import { promisify } from 'node:util'
import { fileURLToPath } from 'node:url'
import { anonymous, current, expect, samples, signedIn, test } from './fixtures'
import { AdminPage, LoginPage, WorkspacePage } from './pages'

const execute = promisify(execFile)
const repository = fileURLToPath(new URL('../../../../', import.meta.url))

test('TC-SESSION-011 后端重启使患者和管理员旧会话失效', async ({ page, data, freshPage }) => {
  test.setTimeout(180_000)
  const project = process.env.HEALBO_E2E_COMPOSE_PROJECT
  if (!project || !/^healbo-login-regression(?:-[a-z0-9]+)?$/.test(project)) {
    throw new Error('Use the isolated runner restart phase so other runs are not interrupted')
  }
  const admin = await data.admin()
  const patient = await data.patient()
  const control = await freshPage()
  await test.step('建立两个独立角色的浏览器会话并检查受保护页面', async () => {
    await signedIn(page, patient.username, patient)
    await page.goto('/appointments')
    await expect(new WorkspacePage(page).appointments).toBeVisible()
    await signedIn(control, admin.username, admin)
    await expect(new AdminPage(control).account(admin.username)).toBeVisible()
  })
  await test.step('只重启独立 Compose 项目的 API 并等待健康检查恢复', async () => {
    const compose = ['compose', '-p', project, '-f', 'infra/docker-compose.yml']
    const docker = (args: string[]) => execute('docker', args, { cwd: repository, timeout: 45_000 })
    const { stdout } = await docker([...compose, 'ps', '-q', 'healbo-api'])
    const id = stdout.trim()
    expect(id).toMatch(/^[0-9a-f]{12,64}$/)
    const inspect = await docker(['inspect', '--format', '{{index .Config.Labels "com.docker.compose.project"}}', id])
    expect(inspect.stdout.trim()).toBe(project)
    const started = () => docker(['inspect', '--format', '{{.State.StartedAt}}', id])
    const before = (await started()).stdout.trim()
    await docker([...compose, 'restart', '--timeout', '15', 'healbo-api'])
    await expect.poll(async () => {
      try {
        return (await page.request.get('/api/actuator/health', { timeout: 3_000 })).status()
      } catch {
        return 0
      }
    }, { timeout: 90_000 }).toBe(200)
    expect((await started()).stdout.trim()).not.toBe(before)
  })
  await test.step('两个旧会话均需要重新登录', async () => {
    await Promise.all([page.reload(), control.reload()])
    await anonymous(page)
    await anonymous(control)
    await expect(new WorkspacePage(page).appointments).toHaveCount(0)
    await expect(new AdminPage(control).heading).toHaveCount(0)
  })
  await test.step('重新认证后患者与管理员各自返回原页面', async () => {
    expect((await new LoginPage(page).signIn('email', patient.username, samples.original)).status()).toBe(200)
    expect((await new LoginPage(control).signIn('email', admin.username, samples.original)).status()).toBe(200)
    await expect(new WorkspacePage(page).appointments).toBeVisible()
    await expect(new AdminPage(control).account(admin.username)).toBeVisible()
    await current(page, { id: patient.id, role: 'PATIENT' })
    await current(control, { id: admin.id, role: 'ADMIN' })
  })
})
