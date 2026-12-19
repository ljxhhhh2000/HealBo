import { expect } from '@playwright/test'
import { test } from './fixtures'
import type { Appointment } from '../../src/types/booking'

test('patient can book and cancel an appointment through the desktop UI', async ({
  page,
  bookingFixture
}) => {
  const { schedule, patientApi } = bookingFixture

  await page.goto('/login')
  await page.getByLabel('邮箱').fill(bookingFixture.patientEmail)
  await page.getByLabel('密码').fill('Patient!123')
  const loginResponse = page.waitForResponse((response) =>
    response.url().endsWith('/api/auth/login') && response.request().method() === 'POST'
  )
  await page.getByRole('button', { name: '登录', exact: true }).click()
  expect((await loginResponse).status()).toBe(200)
  await expect(page.getByRole('heading', { name: '登录 Healbo' })).toHaveCount(0)

  await expect(page.getByRole('textbox', { name: '消息内容' })).toBeVisible()
  await page.getByRole('button', { name: '新建对话', exact: true }).click()
  const composer = page.getByRole('textbox', { name: '消息内容' })
  await expect(composer).toBeEnabled()
  await composer.fill('关节疼痛三天，想预约风湿免疫科')
  const chatResponse = page.waitForResponse((response) =>
    /\/api\/chat\/sessions\/[^/]+\/messages$/.test(response.url()) && response.request().method() === 'POST'
  )
  await page.getByRole('button', { name: '发送', exact: true }).click()
  const reply = await chatResponse
  expect(reply.status()).toBe(200)
  expect((await reply.json()).triage?.result?.departmentIds).toEqual(expect.arrayContaining([expect.any(Number)]))
  const closedPanel = page.getByRole('button', { name: '分诊与预约', exact: true })
  if (await closedPanel.isVisible()) await closedPanel.click()
  await expect(page.getByText('分诊等级', { exact: true })).toBeVisible()
  await expect(page.getByRole('heading', { name: '选择号源' })).toBeVisible()

  await page.getByLabel('预约科室').selectOption({ label: '风湿免疫科' })
  await page.getByLabel('就诊日期').fill(schedule.workDate)
  const scheduleResponse = page.waitForResponse((response) =>
    response.url().includes('/api/schedules/by-department') && response.request().method() === 'GET'
  )
  await page.getByRole('button', { name: '查询号源', exact: true }).click()
  const schedulePayload = await (await scheduleResponse).json()
  expect(schedulePayload).toEqual(expect.arrayContaining([expect.objectContaining({ id: schedule.id })]))

  const scheduleList = page.getByRole('list', { name: '可预约号源' })
  const providers = await (await patientApi.get('/api/doctors')).json() as {id: number, name: string}[]
  const provider = providers.find(item => item.id === schedule.doctorId)
  expect(provider).toBeDefined()
  await expect(scheduleList.getByText(provider!.name).first()).toBeVisible()
  const previewResponse = page.waitForResponse((response) =>
    response.url().includes('/api/appointments/preview') && response.request().method() === 'POST'
  )
  await page.getByRole('button', { name: `选择 ${schedule.startTime} 号源`, exact: true }).click()
  expect((await previewResponse).status()).toBe(200)
  await expect(page.getByRole('heading', { name: '预约草案' })).toBeVisible()
  await expect(page.getByText('尚未提交', { exact: true })).toBeVisible()

  const beforeConfirmation = await patientApi.get('/api/me/appointments')
  expect(beforeConfirmation.status()).toBe(200)
  const appointmentsBeforeConfirmation = await beforeConfirmation.json() as Appointment[]
  expect(appointmentsBeforeConfirmation.filter((item) => item.scheduleId === schedule.id)).toHaveLength(0)

  const createResponse = page.waitForResponse((response) =>
    response.url().endsWith('/api/me/appointments') && response.request().method() === 'POST'
  )
  await page.getByRole('button', { name: '确认并提交预约', exact: true }).click()
  const createdResponse = await createResponse
  expect(createdResponse.status()).toBe(200)
  const appointment = await createdResponse.json() as Appointment
  expect(appointment.status).toBe('CONFIRMED')
  expect(appointment.scheduleId).toBe(schedule.id)
  expect(appointment.appointmentNo).toMatch(/^HB\d{8}/)
  await expect(page.getByText(appointment.appointmentNo, { exact: true }).first()).toBeVisible()

  await page.getByRole('menuitem', { name: '我的预约' }).click()
  await expect(page.getByRole('heading', { name: '我的预约' })).toBeVisible()
  const appointmentCard = page.locator('.appointment-card').filter({ hasText: appointment.appointmentNo })
  await expect(appointmentCard).toBeVisible()
  await expect(appointmentCard.getByText('已确认', { exact: true })).toBeVisible()

  await appointmentCard.getByRole('button', { name: '取消预约', exact: true }).click()
  const cancellationDialog = page.getByRole('dialog', { name: '确认取消预约' })
  await expect(cancellationDialog).toBeVisible()
  const cancelResponse = page.waitForResponse((response) =>
    response.url().endsWith(`/api/me/appointments/${appointment.id}/cancel`)
    && response.request().method() === 'POST'
  )
  await cancellationDialog.getByRole('button', { name: '确认取消预约', exact: true }).click()
  const cancelledResponse = await cancelResponse
  expect(cancelledResponse.status()).toBe(200)
  const cancelledAppointment = await cancelledResponse.json() as Appointment
  expect(cancelledAppointment.status).toBe('CANCELLED')
  expect(cancelledAppointment.appointmentNo).toBe(appointment.appointmentNo)
  await expect(appointmentCard.getByText('已取消', { exact: true })).toBeVisible()

  const detailResponse = await patientApi.get(`/api/me/appointments/${appointment.id}`)
  expect(detailResponse.status()).toBe(200)
  expect((await detailResponse.json() as Appointment).status).toBe('CANCELLED')
})
