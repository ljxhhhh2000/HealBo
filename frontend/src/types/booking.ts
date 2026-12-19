export type AppointmentStatus = 'CONFIRMED' | 'CANCELLED'
export type ScheduleStatus = 'OPEN' | 'FULL' | 'CLOSED'

export interface BookingSchedule {
  id: number
  doctorId: number
  doctorName?: string
  departmentName?: string
  doctorTitle?: string
  workDate: string
  startTime: string
  endTime: string
  capacity: number
  bookedCount: number
  status: ScheduleStatus
}

export interface AppointmentPreview {
  scheduleId: number
  schedule: BookingSchedule
  patientId: string
  previewToken: string
  expiresAt: string
}

export interface Appointment {
  id: number
  appointmentNo: string
  patientId: string
  scheduleId: number
  schedule: BookingSchedule
  startsAt: string
  status: AppointmentStatus
  createdAt: string
  cancelledAt: string | null
}

export interface AuditLogEntry {
  id: number
  traceId: string
  actorId: string
  action: string
  targetType: string
  targetId: string
  result: 'SUCCESS' | 'FAILURE'
  createdAt: string
}

export interface AuditLogFilters {
  action?: string
  from?: string
  to?: string
}
