import { api } from './http'
import type { Appointment, AuditLogEntry, AuditLogFilters } from '../types/booking'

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
