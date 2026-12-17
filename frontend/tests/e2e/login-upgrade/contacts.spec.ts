import type { Page } from '@playwright/test'
import { book, email, expect, identifier, phone, rejected, samples, signedIn, test, type Data } from './fixtures'
import { SettingsPage, type Method } from './pages'

async function both(page: Page, data: Data) {
  const contacts = { email: email(), phone: phone() }
  const owner = await data.patient('email', contacts.email, contacts.phone)
  await signedIn(page, contacts.email, owner)
  const settings = new SettingsPage(page)
  await settings.open()
  return { contacts, owner, settings }
}

test('TC-CONTACT-001 绑定手机后两种登录方式显示同一预约', async ({ page, data, freshPage }) => {
  const user = await data.patient()
  await signedIn(page, user.username, user)
  const appointment = await book(page, data)
  const number = phone()
  const settings = new SettingsPage(page)
  await test.step('在预约账号上绑定未占用手机', async () => {
    await settings.open()
    await settings.saveContact('phone', number, samples.original)
    await expect(settings.displayed('phone', identifier('phone', number))).toBeVisible()
  })
  await test.step('独立浏览器分别用邮箱和手机登录并核对预约与身份', async () => {
    for (const kind of ['email', 'phone'] as const) {
      const browser = await freshPage()
      await signedIn(browser, kind === 'email' ? user.username : number, user, kind)
      await browser.goto('/appointments')
      await expect(browser.getByText(appointment, { exact: true })).toBeVisible()
    }
  })
})

test('TC-CONTACT-002 仅手机号的患者绑定邮箱后可用邮箱登录', async ({ page, data, freshPage }) => {
  const number = phone()
  const user = await data.patient('phone', number)
  const address = email()
  const settings = new SettingsPage(page)
  await signedIn(page, number, user, 'phone')
  await test.step('打开设置并绑定新邮箱', async () => {
    await settings.open()
    await settings.saveContact('email', address, samples.original)
    await expect(settings.displayed('email', address)).toBeVisible()
  })
  await test.step('新邮箱认证到原患者', async () => {
    await signedIn(await freshPage(), address, user)
  })
})

for (const { id, method, retained } of [
  { id: 'TC-CONTACT-003', method: 'email', retained: 'phone' },
  { id: 'TC-CONTACT-004', method: 'phone', retained: 'email' }
] as const) {
  test(id + ' 修改联系方式使旧标识失效并保留另一种登录', async ({ page, data, freshPage }) => {
    const { contacts, owner, settings } = await both(page, data)
    const replacement = method === 'email' ? email() : phone()
    await test.step('用当前密码保存新的联系方式', async () => {
      await settings.saveContact(method, replacement, samples.original)
      await expect(settings.displayed(method, identifier(method, replacement))).toBeVisible()
    })
    await test.step('新标识和另一种方式认证同一账号，旧标识被拒绝', async () => {
      await signedIn(await freshPage(), replacement, owner, method)
      await rejected(await freshPage(), method, contacts[method])
      await signedIn(await freshPage(), contacts[retained], owner, retained)
    })
  })
}

for (const { id, method, retained } of [
  { id: 'TC-CONTACT-005', method: 'email', retained: 'phone' },
  { id: 'TC-CONTACT-006', method: 'phone', retained: 'email' }
] as const) {
  test(id + ' 解绑后原标识不能登录', async ({ page, data, freshPage }) => {
    const { contacts, owner, settings } = await both(page, data)
    await test.step('选择要解绑的方式，输入密码并确认', async () => {
      await settings.select(method, samples.original)
      expect((await settings.confirmUnlink()).status()).toBe(200)
      await expect(settings.displayed(method)).toBeVisible()
    })
    await test.step('已解绑标识失败，剩余标识仍认证为原患者', async () => {
      await rejected(await freshPage(), method, contacts[method])
      await signedIn(await freshPage(), contacts[retained], owner, retained)
    })
  })
}

for (const { id, method } of [
  { id: 'TC-CONTACT-007', method: 'email' },
  { id: 'TC-CONTACT-008', method: 'phone' }
] as const) {
  test(id + ' 阻止解绑唯一登录方式', async ({ page, data, freshPage }) => {
    const value = method === 'email' ? email() : phone()
    const user = await data.patient(method, value)
    await signedIn(page, value, user, method)
    const settings = new SettingsPage(page)
    await test.step('在唯一登录方式的解绑入口输入正确密码', async () => {
      await settings.open()
      await settings.select(method, samples.original)
      await expect(settings.unlink).toBeDisabled()
    })
    await test.step('唯一标识仍可用于登录', async () => {
      await signedIn(await freshPage(), value, user, method)
    })
  })
}

test('TC-CONTACT-009 患者不能绑定管理员已占用的邮箱', async ({ page, data, freshPage }) => {
  const admin = await data.admin()
  const number = phone()
  const patient = await data.patient('phone', number)
  await signedIn(page, number, patient, 'phone')
  const settings = new SettingsPage(page)
  await test.step('尝试绑定已占用邮箱', async () => {
    await settings.open()
    await settings.saveContact('email', admin.username, samples.original)
    await expect(settings.status).toHaveText('该联系方式已被使用')
  })
  await test.step('邮箱归管理员，患者仍只有原手机', async () => {
    await expect(settings.displayed('email')).toBeVisible()
    await expect(settings.displayed('phone', patient.username)).toBeVisible()
    await signedIn(await freshPage(), admin.username, admin)
  })
})

test('TC-CONTACT-010 不能换绑为其他患者的手机号', async ({ page, data, freshPage }) => {
  const { contacts, settings } = await both(page, data)
  const otherNumber = phone()
  const other = await data.patient('phone', otherNumber)
  await test.step('尝试换绑成已有归属的手机号', async () => {
    await settings.saveContact('phone', otherNumber, samples.original)
    await expect(settings.status).toHaveText('该联系方式已被使用')
  })
  await test.step('两边的绑定归属均保留', async () => {
    await expect(settings.displayed('phone', identifier('phone', contacts.phone))).toBeVisible()
    await signedIn(await freshPage(), otherNumber, other, 'phone')
  })
})

test('TC-CONTACT-011 大小写不同的邮箱仍可独立绑定', async ({ page, data, freshPage }) => {
  const lower = email()
  const admin = await data.admin('R' + lower.slice(1))
  const number = phone()
  const patient = await data.patient('phone', number)
  await signedIn(page, number, patient, 'phone')
  const settings = new SettingsPage(page)
  await test.step('绑定与管理员标识不同大小写的邮箱', async () => {
    await settings.open()
    await settings.saveContact('email', lower, samples.original)
    await expect(settings.displayed('email', lower)).toBeVisible()
  })
  await test.step('两个标识分别认证到患者和管理员', async () => {
    await signedIn(await freshPage(), lower, patient)
    await signedIn(await freshPage(), admin.username, admin)
  })
})

test('TC-CONTACT-012 错误的当前密码不能绑定手机', async ({ page, data }) => {
  const user = await data.patient()
  await signedIn(page, user.username, user)
  const settings = new SettingsPage(page)
  await test.step('使用错误当前密码尝试绑定', async () => {
    await settings.open()
    await settings.saveContact('phone', phone(), samples.wrong)
    await expect(settings.status).toHaveText('当前密码错误')
  })
  await test.step('仅保留原邮箱', async () => {
    await expect(settings.displayed('email', user.username)).toBeVisible()
    await expect(settings.displayed('phone')).toBeVisible()
  })
})

test('TC-CONTACT-013 不填当前密码不能更换邮箱', async ({ page, data, freshPage }) => {
  const { contacts, owner, settings } = await both(page, data)
  const replacement = email()
  await test.step('留空当前密码提交新的邮箱', async () => {
    await settings.saveContact('email', replacement, '')
    await expect(settings.displayed('email', contacts.email)).toBeVisible()
  })
  await test.step('原邮箱保留，新邮箱无归属', async () => {
    await signedIn(await freshPage(), contacts.email, owner)
    await rejected(await freshPage(), 'email', replacement)
  })
})

test('TC-CONTACT-014 错误密码不能解绑手机号', async ({ page, data, freshPage }) => {
  const { contacts, owner, settings } = await both(page, data)
  await test.step('用错误密码确认解绑手机号', async () => {
    await settings.select('phone', samples.wrong)
    await settings.confirmUnlink()
    await expect(settings.status).toHaveText('当前密码错误')
  })
  await test.step('原手机号绑定及登录仍可用', async () => {
    await expect(settings.displayed('phone', identifier('phone', contacts.phone))).toBeVisible()
    await signedIn(await freshPage(), contacts.phone, owner, 'phone')
  })
})

test('TC-CONTACT-015 不足十一位的手机号不能绑定', async ({ page, data }) => {
  const user = await data.patient()
  await signedIn(page, user.username, user)
  const settings = new SettingsPage(page)
  await test.step('使用正确密码提交十位手机号', async () => {
    await settings.open()
    await settings.saveContact('phone', phone().slice(0, 10), samples.original)
  })
  await test.step('患者仍只绑定原邮箱', async () => {
    await expect(settings.displayed('phone')).toBeVisible()
    await expect(settings.displayed('email', user.username)).toBeVisible()
  })
})

for (const scenario of [
  { id: 'TC-CONTACT-016', method: 'phone' },
  { id: 'TC-CONTACT-019', method: 'email' }
] as const) {
  test(scenario.id + ' 同一种联系方式只有一项绑定', async ({ page, data }) => {
    const { contacts, settings } = await both(page, data)
    await test.step('检查既有绑定的编辑操作', async () => {
      await settings.select(scenario.method, samples.original)
      await expect(settings.unlink).toBeEnabled()
      await expect(settings.contactForm.getByRole('button', { name: '保存联系方式' })).toBeVisible()
    })
    await test.step('只有一个绑定值且没有追加入口', async () => {
      await expect(settings.displayed(scenario.method, identifier(scenario.method, contacts[scenario.method]))).toHaveCount(1)
      await expect(settings.contactForm.getByRole('button', { name: /追加|新增|添加/ })).toHaveCount(0)
    })
  })
}

test('TC-CONTACT-017 并发解绑保留至少一种可用登录方式', async ({ page, data, freshPage }) => {
  const { contacts, owner, settings } = await both(page, data)
  const other = await freshPage()
  await signedIn(other, contacts.phone, owner, 'phone')
  const second = new SettingsPage(other)
  await second.open()
  const responses = await test.step('两条独立会话分别准备解绑邮箱和手机并同时提交', async () => {
    await Promise.all([settings.select('email', samples.original), second.select('phone', samples.original)])
    return Promise.all([settings.confirmUnlink(), second.confirmUnlink()])
  })
  await test.step('最多一次解绑成功，最终留存方式能够认证', async () => {
    expect(responses.filter(response => response.ok()).length).toBeLessThanOrEqual(1)
    await settings.open()
    await expect(settings.kind).toBeVisible()
    const available: Method[] = []
    if (await settings.displayed('email', contacts.email).isVisible()) available.push('email')
    if (await settings.displayed('phone', identifier('phone', contacts.phone)).isVisible()) available.push('phone')
    expect(available.length).toBeGreaterThan(0)
    for (const method of available) {
      await signedIn(await freshPage(), contacts[method], owner, method)
    }
  })
})
