import { api } from './http'
import type {
  Appointment,
  AppointmentPreview,
  AuditLogEntry,
  AuditLogFilters,
  BookingSchedule
} from '../types/booking'

export function listBookableSchedules(departmentId: number, date: string): Promise<BookingSchedule[]> {
  const query = new URLSearchParams({ departmentId: String(departmentId), date })
  return api(`/schedules/by-department?${query.toString()}`)
}

export function createAppointmentPreview(scheduleId: number): Promise<AppointmentPreview> {
  return api(`/appointments/preview?scheduleId=${encodeURIComponent(scheduleId)}`, { method: 'POST' })
}

export function createAppointment(previewToken: string, idempotencyKey: string, conversationId?: string): Promise<Appointment> {
  return api('/me/appointments', {
    method: 'POST',
    headers: { 'Idempotency-Key': idempotencyKey },
    body: JSON.stringify({ previewToken, conversationId })
  })
}

export function listAppointments(): Promise<Appointment[]> {
  return api('/me/appointments')
}

export function getAppointment(id: number): Promise<Appointment> {
  return api(`/me/appointments/${encodeURIComponent(id)}`)
}

export function cancelAppointment(id: number, idempotencyKey: string): Promise<Appointment> {
  return api(`/me/appointments/${encodeURIComponent(id)}/cancel`, {
    method: 'POST',
    headers: { 'Idempotency-Key': idempotencyKey }
  })
}

export function listAuditLogs(filters: AuditLogFilters = {}): Promise<AuditLogEntry[]> {
  const query = new URLSearchParams()
  if (filters.action && filters.action !== 'ALL') query.set('action', filters.action)
  if (filters.from) query.set('from', filters.from)
  if (filters.to) query.set('to', filters.to)
  const suffix = query.size > 0 ? `?${query.toString()}` : ''
  return api(`/admin/audit${suffix}`)
}
