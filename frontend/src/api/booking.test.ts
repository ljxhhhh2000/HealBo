import { beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from './http'
import {
  cancelAppointment,
  createAppointment,
  createAppointmentPreview,
  getAppointment,
  listAppointments,
  listAuditLogs,
  listBookableSchedules
} from './booking'

vi.mock('./http', () => ({ api: vi.fn() }))

describe('booking API', () => {
  beforeEach(() => {
    vi.mocked(api).mockReset()
    vi.mocked(api).mockResolvedValue([])
  })

  it('lists and loads only the current user appointment endpoints', async () => {
    await listAppointments()
    await getAppointment(42)

    expect(api).toHaveBeenNthCalledWith(1, '/me/appointments')
    expect(api).toHaveBeenNthCalledWith(2, '/me/appointments/42')
  })

  it('queries bookable schedules by department and ISO date', async () => {
    await listBookableSchedules(3, '2026-11-27')

    expect(api).toHaveBeenCalledWith('/schedules/by-department?departmentId=3&date=2026-11-27')
  })

  it('creates a server-issued preview without reserving a slot', async () => {
    await createAppointmentPreview(7)

    expect(api).toHaveBeenCalledWith('/appointments/preview?scheduleId=7', { method: 'POST' })
  })

  it('creates an appointment only from a preview token and caller supplied idempotency key', async () => {
    await createAppointment('server-issued-token', 'booking-key-1')

    expect(api).toHaveBeenCalledWith('/me/appointments', {
      method: 'POST',
      headers: { 'Idempotency-Key': 'booking-key-1' },
      body: JSON.stringify({ previewToken: 'server-issued-token' })
    })
  })

  it('posts cancellation with the caller supplied idempotency key', async () => {
    await cancelAppointment(42, 'cancel-key-1')

    expect(api).toHaveBeenCalledWith('/me/appointments/42/cancel', {
      method: 'POST',
      headers: { 'Idempotency-Key': 'cancel-key-1' }
    })
  })

  it('serializes admin audit action and inclusive ISO date filters', async () => {
    await listAuditLogs({
      action: 'APPOINTMENT_CANCEL',
      from: '2026-11-01T00:00:00.000Z',
      to: '2026-11-30T23:59:59.999Z'
    })

    expect(api).toHaveBeenCalledWith(
      '/admin/audit?action=APPOINTMENT_CANCEL&from=2026-11-01T00%3A00%3A00.000Z&to=2026-11-30T23%3A59%3A59.999Z'
    )
  })

  it('omits empty audit filters', async () => {
    await listAuditLogs({ action: 'ALL' })
    expect(api).toHaveBeenCalledWith('/admin/audit')
  })
})
