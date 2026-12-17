import { randomInt, randomUUID } from 'node:crypto'
import { expect, request, test as base, type APIRequestContext, type APIResponse, type Page } from '@playwright/test'
import { AdminPage, LoginPage, WorkspacePage, type Method } from './pages'

export type Account = { id: string; username: string; roles: ('ADMIN' | 'PATIENT')[] }
export const samples = {
  original: 'Psabc12!',
  next: 'Next1234.',
  wrong: 'Wrong123!',
  other: 'Other123!',
  longest: 'Abcdefghij12!'
} as const

export function email() { return 'regression-' + randomUUID() + '@example.invalid' }
export function phone() { return '199' + String(randomInt(100_000_000)).padStart(8, '0') }
export function identifier(method: Method, value: string) { return method === 'phone' ? '+86' + value : value }

export function rootAdmin() {
  const { HEALBO_BOOTSTRAP_ADMIN_EMAIL: username, HEALBO_BOOTSTRAP_ADMIN_PASSWORD: password } = process.env
  if (!username || !password) throw new Error('Set bootstrap credentials for the isolated login regression environment')
  return { username, password }
}

async function json<T>(response: APIResponse, status: number): Promise<T> {
  expect(response.status(), new URL(response.url()).pathname).toBe(status)
  return response.json() as Promise<T>
}

async function post<T>(api: APIRequestContext, path: string, data: object, status = 200): Promise<T> {
  const { token } = await json<{ token: string }>(await api.get('/api/auth/csrf'), 200)
  return json<T>(await api.post(path, { headers: { 'X-XSRF-TOKEN': token }, data }), status)
}

export type Data = {
  patient(method?: Method, value?: string, second?: string): Promise<Account>
  admin(username?: string): Promise<Account>
  schedule(): Promise<{ departmentId: number; workDate: string; startTime: string }>
}
type NewPage = () => Promise<Page>

export const test = base.extend<{ freshPage: NewPage; data: Data; isolated: void }>({
  isolated: [async ({ baseURL }, use) => {
    if (!baseURL || new URL(baseURL).hostname !== '127.0.0.1'
        || process.env.HEALBO_E2E_ISOLATED !== '1') {
      throw new Error('Run the login regression on its isolated loopback Compose stack')
    }
    await use()
  }, { auto: true }],

  freshPage: async ({ browser, baseURL }, use) => {
    const pages: Page[] = []
    await use(async () => {
      const page = await browser.newPage({ baseURL, timezoneId: 'Asia/Shanghai' })
      pages.push(page)
      return page
    })
    await Promise.all(pages.map(page => page.close()))
  },

  data: async ({ baseURL }, use, testInfo) => {
    const apiContexts: APIRequestContext[] = []
    const makeApi = async () => {
      const api = await request.newContext({ baseURL })
      apiContexts.push(api)
      return api
    }
    let privileged: Promise<APIRequestContext> | undefined
    function adminApi() {
      privileged ??= (async () => {
        const api = await makeApi()
        await post<Account>(api, '/api/auth/login', rootAdmin())
        return api
      })()
      return privileged
    }

    await use({
      async patient(method = 'email', value = method === 'email' ? email() : phone(), second) {
        const api = await makeApi()
        const username = identifier(method, value)
        testInfo.annotations.push({ type: '合成患者', description: username })
        const account = await post<Account>(api, '/api/auth/register', { username, password: samples.original })
        const kind = method === 'email' ? 'phone' : 'email'
        const prepared = second === undefined ? account : await post<Account>(api, '/api/account/contact', {
          kind, value: identifier(kind, second), currentPassword: samples.original
        })
        const { token } = await json<{ token: string }>(await api.get('/api/auth/csrf'), 200)
        const logout = await api.post('/api/auth/logout', { headers: { 'X-XSRF-TOKEN': token } })
        expect(logout.status()).toBe(204)
        return prepared
      },
      async admin(username = email()) {
        testInfo.annotations.push({ type: '合成管理员', description: username })
        return post<Account>(await adminApi(), '/api/admin/accounts',
          { username, password: samples.original, role: 'ADMIN' }, 201)
      },
      async schedule() {
        const api = await adminApi()
        const list = await json<{ id: number; name: string; active: boolean }[]>(await api.get('/api/departments'), 200)
        const department = list.find(item => item.name === '风湿免疫科' && item.active)
        if (!department) throw new Error('缺少风湿免疫科模拟科室')
        const doctors = await json<{ id: number; departmentId: number; active: boolean }[]>(await api.get('/api/doctors'), 200)
        const doctor = doctors.find(item => item.departmentId === department.id && item.active)
        if (!doctor) throw new Error('缺少风湿免疫科模拟医生')
        const workDate = new Date(Date.now() + randomInt(10, 340) * 86_400_000).toISOString().slice(0, 10)
        const hour = String(randomInt(8, 16)).padStart(2, '0')
        const minute = String(randomInt(60)).padStart(2, '0')
        const startTime = hour + ':' + minute
        await post(api, '/api/admin/schedules', {
          doctorId: doctor.id,
          workDate,
          startTime,
          endTime: String(Number(hour) + 1).padStart(2, '0') + ':' + minute,
          capacity: 2
        }, 201)
        return { departmentId: department.id, workDate, startTime }
      }
    })
    await Promise.all(apiContexts.map(api => api.dispose()))
  }
})

export async function current(page: Page, expected: { id: string; role: 'PATIENT' | 'ADMIN' }) {
  const response = await page.request.get('/api/me')
  expect(response.status()).toBe(200)
  const account = await response.json() as Account
  expect(account.id).toBe(expected.id)
  expect(account.roles).toEqual([expected.role])
}

export async function anonymous(page: Page) {
  await expect(new LoginPage(page).heading.or(page.getByRole('heading', { name: '患者注册', exact: true }))).toBeVisible()
  expect((await page.request.get('/api/me')).status()).toBe(401)
}

export async function enter(page: Page, method: Method, username: string, password: string = samples.original) {
  const login = new LoginPage(page)
  await login.open()
  return login.signIn(method, username, password)
}

export async function signedIn(page: Page, username: string, account: Account,
  method: Method = 'email', password: string = samples.original) {
  expect((await enter(page, method, username, password)).status()).toBe(200)
  if (account.roles[0] === 'ADMIN') {
    await expect(new AdminPage(page).heading).toBeVisible()
  } else {
    await expect(new WorkspacePage(page).patient).toBeVisible()
  }
  await current(page, { id: account.id, role: account.roles[0] })
}

export async function rejected(page: Page, method: Method, username: string, password: string = samples.original) {
  await enter(page, method, username, password)
  await expect(new LoginPage(page).error).toBeVisible()
  await anonymous(page)
}

export async function book(page: Page, data: Data) {
  const slot = await data.schedule()
  const response = await new WorkspacePage(page).book(slot.departmentId, slot.workDate, slot.startTime)
  expect(response.status()).toBe(200)
  const appointment = await response.json() as { appointmentNo: string }
  expect(appointment.appointmentNo).toMatch(/^HB\d{8}/)
  await page.goto('/appointments')
  await expect(page.getByText(appointment.appointmentNo, { exact: true })).toBeVisible()
  return appointment.appointmentNo
}

export { expect }
