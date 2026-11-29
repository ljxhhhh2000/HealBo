import type { AppointmentStatus } from '../types/booking'

export function appointmentStartTime(startsAt: string): number
export function isPastAppointment(startsAt: string, now: number): boolean
export function canCancelAppointment(status: AppointmentStatus, startsAt: string, now: number): boolean
