/**
 * @param {string} startsAt Absolute appointment start instant.
 * @returns {number}
 */
export function appointmentStartTime(startsAt) {
  return Date.parse(startsAt)
}

/**
 * @param {string} startsAt Absolute appointment start instant.
 * @param {number} now Current instant in milliseconds since the Unix epoch.
 * @returns {boolean}
 */
export function isPastAppointment(startsAt, now) {
  return appointmentStartTime(startsAt) <= now
}

/**
 * @param {'CONFIRMED' | 'CANCELLED'} status
 * @param {string} startsAt Absolute appointment start instant.
 * @param {number} now Current instant in milliseconds since the Unix epoch.
 * @returns {boolean}
 */
export function canCancelAppointment(status, startsAt, now) {
  return status === 'CONFIRMED' && now < appointmentStartTime(startsAt)
}
