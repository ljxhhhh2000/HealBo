import {
  expect,
  request as createRequest,
  test as base,
  type APIRequestContext,
  type APIResponse
} from '@playwright/test'
import type { Department } from '../../src/types/ai'
import type { Appointment, BookingSchedule } from '../../src/types/booking'

interface Doctor {
  id: number
  departmentId: number
  name: string
  active: boolean
}

export interface BookingFixture {
  schedule: BookingSchedule
  patientEmail: string
  patientApi: APIRequestContext
}

const baseURL = process.env.PLAYWRIGHT_BASE_URL ?? 'http://localhost:5173'
const adminCredentials = {
  username: process.env.HEALBO_BOOTSTRAP_ADMIN_EMAIL ?? '',
  password: process.env.HEALBO_BOOTSTRAP_ADMIN_PASSWORD ?? ''
}

async function jsonResponse<T>(response: APIResponse, expectedStatus: number): Promise<T> {
  const body = await response.text()
  expect(response.status(), body).toBe(expectedStatus)
  return JSON.parse(body) as T
}

async function login(api: APIRequestContext, username: string, password: string) {
  const csrf = await jsonResponse<{ token: string }>(await api.get('/api/auth/csrf'), 200)
  await jsonResponse(
    await api.post('/api/auth/login', {
      headers: { 'X-XSRF-TOKEN': csrf.token },
      data: { username, password }
    }),
    200
  )
  return csrf.token
}

function randomInt(maxExclusive: number) {
  return Math.floor(Math.random() * maxExclusive)
}

function timeValue(hour: number, minute: number) {
  return `${String(hour).padStart(2, '0')}:${String(minute).padStart(2, '0')}`
}

export const test = base.extend<{ bookingFixture: BookingFixture }>({
  bookingFixture: [async ({}, use) => {
    const adminApi = await createRequest.newContext({ baseURL })
    const patientApi = await createRequest.newContext({ baseURL })
    const patientCredentials = { username: crypto.randomUUID() + '@example.invalid', password: 'Patient!123' }
    let schedule: BookingSchedule | undefined

    try {
      await expect.poll(async () => (await adminApi.get('/api/actuator/health')).status(), {
        timeout: 30_000
      }).toBe(200)

      const adminCsrf = await login(adminApi, adminCredentials.username, adminCredentials.password)
      const csrf = await jsonResponse<{ token: string }>(await patientApi.get('/api/auth/csrf'), 200)
      await jsonResponse(await patientApi.post('/api/auth/register', {
        headers: { 'X-XSRF-TOKEN': csrf.token }, data: patientCredentials
      }), 200)

      const departments = await jsonResponse<Department[]>(await adminApi.get('/api/departments'), 200)
      const department = departments.find((item) => item.name === '风湿免疫科' && item.active)
      expect(department, 'seeded rheumatology department').toBeDefined()
      if (!department) throw new Error('Seeded rheumatology department is unavailable')

      const doctors = await jsonResponse<Doctor[]>(await adminApi.get('/api/doctors'), 200)
      const doctor = doctors.find((item) => item.departmentId === department.id && item.active)
      expect(doctor, 'seeded rheumatology doctor').toBeDefined()
      if (!doctor) throw new Error('Seeded rheumatology doctor is unavailable')

      for (let attempt = 0; attempt < 5; attempt += 1) {
        const dayOffset = 30 + randomInt(300) + attempt
        const workDate = new Date(Date.now() + dayOffset * 86_400_000).toISOString().slice(0, 10)
        const startHour = 8 + randomInt(8)
        const startMinute = randomInt(60)
        const response = await adminApi.post('/api/admin/schedules', {
          headers: { 'X-XSRF-TOKEN': adminCsrf },
          data: {
            doctorId: doctor.id,
            workDate,
            startTime: timeValue(startHour, startMinute),
            endTime: timeValue(startHour + 1, startMinute),
            capacity: 2
          }
        })
        if (response.status() === 201) {
          schedule = await jsonResponse<BookingSchedule>(response, 201)
          break
        }
        if (response.status() !== 409) {
          await jsonResponse<BookingSchedule>(response, 201)
        }
      }

      expect(schedule, 'synthetic future schedule').toBeDefined()
      if (!schedule) throw new Error('Could not create a unique synthetic schedule')

      await use({ schedule, patientApi, patientEmail: patientCredentials.username })
    } finally {
      try {
        if (schedule) {
          const appointments = await jsonResponse<Appointment[]>(
            await patientApi.get('/api/me/appointments'),
            200
          )
          const csrf = await login(patientApi, patientCredentials.username, patientCredentials.password)
          for (const appointment of appointments) {
            if (appointment.scheduleId !== schedule.id || appointment.status !== 'CONFIRMED') continue
            await jsonResponse(
              await patientApi.post(`/api/me/appointments/${appointment.id}/cancel`, {
                headers: {
                  'X-XSRF-TOKEN': csrf,
                  'Idempotency-Key': crypto.randomUUID()
                }
              }),
              200
            )
          }
        }
      } finally {
        await Promise.all([adminApi.dispose(), patientApi.dispose()])
      }
    }
  }, { auto: true }]
})
