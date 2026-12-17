import { expect, type Page, type Response } from '@playwright/test'

export type Method = 'email' | 'phone'
const names = { email: '邮箱', phone: '手机号' } as const

export function responseFor(page: Page, path: string, method = 'GET') {
  return page.waitForResponse(response =>
    new URL(response.url()).pathname === path && response.request().method() === method)
}

export class LoginPage {
  constructor(readonly page: Page) {}

  get heading() { return this.page.getByRole('heading', { name: '登录 Healbo' }) }
  get password() { return this.page.getByLabel('密码', { exact: true }) }
  get prefix() { return this.page.getByText('+86', { exact: true }) }
  get error() {
    // Repeated failures can leave multiple equivalent toasts visible.
    return this.page.getByText('登录失败，请检查账号和密码', { exact: true }).filter({ visible: true }).last()
  }
  get notice() { return this.page.getByRole('status') }
  account(method: Method) { return this.page.getByLabel(names[method], { exact: true }) }

  async open(path = '/login') { await this.page.goto(path) }

  async registerMode(method: Method) {
    await this.page.getByRole('button', { name: '患者注册', exact: true }).click()
    if (method === 'phone') await this.switchTo('phone', true)
  }

  async switchTo(method: Method, registering = false) {
    await this.page.getByRole('button', {
      name: '切换' + names[method] + (registering ? '注册' : '登录'),
      exact: true
    }).click()
  }

  async fill(method: Method, account: string, password: string) {
    await this.account(method).fill(account)
    await this.password.fill(password)
  }

  async clickSubmit(registering = false) {
    await this.page.getByRole('button', { name: registering ? '注册并登录' : '登录', exact: true }).click()
  }

  async submit(registering = false): Promise<Response> {
    const pending = responseFor(this.page, '/api/auth/' + (registering ? 'register' : 'login'), 'POST')
    await this.clickSubmit(registering)
    return pending
  }

  async submitWithEnter() {
    const pending = responseFor(this.page, '/api/auth/login', 'POST')
    await this.password.press('Enter')
    return pending
  }

  async signIn(method: Method, account: string, password: string) {
    await expect(this.heading).toBeVisible()
    if (method === 'phone') await this.switchTo('phone')
    await this.fill(method, account, password)
    return this.submit()
  }

  async recover() {
    await this.page.getByRole('button', { name: '忘记密码', exact: true }).click()
  }
}

export class ChromePasswordManager {
  constructor(readonly page: Page) {}

  async add(baseURL: string, account: string, password: string) {
    await this.page.goto('chrome://password-manager/passwords')
    await this.page.getByRole('button', { name: '添加', exact: true }).click()
    const form = this.page.getByRole('dialog', { name: '添加新密码', exact: true })
    await expect(form).toBeVisible()
    // Chrome renders the fields as slotted Web Components outside the dialog's locator subtree.
    await this.page.getByRole('textbox', { name: '网站', exact: true }).fill(baseURL)
    await this.page.getByRole('textbox', { name: '用户名', exact: true }).fill(account)
    await this.page.locator('input[type=password]').fill(password)
    await this.page.getByRole('button', { name: '保存', exact: true }).click()
    await expect(form).toBeHidden()
  }
}

export class WorkspacePage {
  constructor(readonly page: Page) {}

  get patient() { return this.page.getByRole('heading', { name: '智能咨询', exact: true }) }
  get appointments() { return this.page.getByRole('heading', { name: '我的预约', exact: true }) }
  get bookingPane() { return this.page.getByRole('heading', { name: '分诊与预约', exact: true }) }
  get logoutButton() { return this.page.getByRole('button', { name: '退出登录', exact: true }) }

  menuItem(name: string) {
    return this.page.getByRole('menuitem', { name, exact: true })
  }

  async openFromMenu(name: string) {
    const result = responseFor(this.page, '/api/me')
    await this.menuItem(name).click()
    return result
  }

  async logout() {
    const logout = responseFor(this.page, '/api/auth/logout', 'POST')
    await this.logoutButton.click()
    return logout
  }

  async book(departmentId: number, date: string, start: string) {
    await this.page.goto('/chat')
    await this.page.getByRole('button', { name: '新建对话', exact: true }).click()
    await this.page.getByRole('textbox', { name: '消息内容' }).fill('关节疼痛三天，想预约风湿免疫科')
    await this.page.getByRole('button', { name: '发送', exact: true }).click()
    await this.page.getByLabel('预约科室').selectOption(String(departmentId))
    await this.page.getByLabel('就诊日期').fill(date)
    await this.page.getByRole('button', { name: '查询号源', exact: true }).click()
    await this.page.getByRole('button', { name: '选择 ' + start + ' 号源', exact: true }).click()
    const saved = responseFor(this.page, '/api/me/appointments', 'POST')
    await this.page.getByRole('button', { name: '确认并提交预约', exact: true }).click()
    return saved
  }
}

export class SettingsPage {
  constructor(readonly page: Page) {}

  get heading() { return this.page.getByRole('heading', { name: '账号设置' }) }
  get status() { return this.page.getByRole('status') }
  get contactForm() { return this.form('登录方式') }
  get passwordForm() { return this.form('修改密码') }
  get kind() { return this.contactForm.getByRole('combobox', { name: '联系方式' }) }
  get unlink() { return this.contactForm.getByRole('button', { name: '解绑所选方式' }) }
  get newPassword() { return this.passwordForm.getByLabel('新密码', { exact: true }) }
  get currentPassword() { return this.passwordForm.getByLabel('当前密码', { exact: true }) }
  get savePassword() { return this.passwordForm.getByRole('button', { name: '保存新密码' }) }

  private form(name: string) {
    return this.page.locator('form').filter({ has: this.page.getByRole('heading', { name, exact: true }) })
  }

  async open() {
    await this.page.goto('/account')
    await expect(this.heading).toBeVisible()
  }

  displayed(method: Method, value = '未绑定') {
    return this.contactForm.getByText(names[method] + ' · ' + value, { exact: true })
  }

  async select(method: Method, password: string) {
    await this.kind.selectOption(method)
    await this.contactForm.getByLabel('当前密码', { exact: true }).fill(password)
  }

  async saveContact(method: Method, account: string, password: string) {
    await this.select(method, password)
    await this.contactForm.getByLabel(method === 'email' ? '新邮箱' : '新手机号（+86）').fill(account)
    await this.contactForm.getByRole('button', { name: '保存联系方式' }).click()
  }

  async confirmUnlink() {
    this.page.once('dialog', dialog => dialog.accept())
    const pending = responseFor(this.page, '/api/account/contact', 'POST')
    await this.unlink.click()
    return pending
  }

  async changePassword(current: string, replacement: string) {
    await this.currentPassword.fill(current)
    await this.newPassword.fill(replacement)
    await this.savePassword.click()
  }
}

export class AdminPage {
  constructor(readonly page: Page) {}

  get heading() { return this.page.getByRole('heading', { name: '测试账号管理' }) }
  get auditHeading() { return this.page.getByRole('heading', { name: '审计日志' }) }

  account(username: string) {
    return this.page.getByRole('row').filter({
      has: this.page.getByRole('cell', { name: username, exact: true })
    })
  }

  async open() {
    await this.page.goto('/admin/accounts')
    await expect(this.heading).toBeVisible()
  }

  async createAdmin(email: string, password: string) {
    await this.page.getByLabel(/邮箱/).fill(email)
    await this.page.getByLabel(/初始密码/).fill(password)
    const pending = responseFor(this.page, '/api/admin/accounts', 'POST')
    await this.page.getByRole('button', { name: '创建测试账号', exact: true }).click()
    return pending
  }

  async setEnabled(username: string, enabled: boolean) {
    const action = enabled ? '启用' : '禁用'
    await this.account(username).getByRole('button', { name: action, exact: true }).click()
    const dialog = this.page.getByRole('dialog', { name: action + '确认' })
    await dialog.getByRole('button', { name: action, exact: true }).click()
    await expect(this.account(username).getByRole('cell', {
      name: enabled ? '启用' : '已禁用', exact: true
    })).toBeVisible()
  }

  async openAudit() {
    await this.page.goto('/admin/audit')
    await expect(this.auditHeading).toBeVisible()
  }

  audit(actor: string, target: string, action: string, result: '成功' | '失败') {
    const cell = (name: string) => this.page.getByRole('cell', { name, exact: true })
    return this.page.getByRole('row')
      .filter({ has: cell(actor) })
      .filter({ has: cell(target) })
      .filter({ has: cell(action) })
      .filter({ has: cell(result) })
  }
}
