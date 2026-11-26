import { spawnSync } from 'node:child_process'
import { describe, expect, it } from 'vitest'

const helperUrl = new URL('./appointmentTime.mjs', import.meta.url).href
const timezones = ['UTC', 'America/Los_Angeles', 'Asia/Tokyo']
const expectedClassifications = {
  beforeStart: { past: false, canCancel: true },
  exactStart: { past: true, canCancel: false },
  afterStart: { past: true, canCancel: false },
  cancelledBeforeStart: { past: false, canCancel: false }
}

function classifyInChild(timezone) {
  const script = `
    import {
      canCancelAppointment,
      isPastAppointment
    } from ${JSON.stringify(helperUrl)};

    const startsAt = '2026-11-26T23:00:00Z';
    const now = Date.parse(startsAt);
    console.log(JSON.stringify({
      requestedTimezone: process.env.TZ,
      effectiveTimezone: Intl.DateTimeFormat().resolvedOptions().timeZone,
      beforeStart: {
        past: isPastAppointment(startsAt, now - 1),
        canCancel: canCancelAppointment('CONFIRMED', startsAt, now - 1)
      },
      exactStart: {
        past: isPastAppointment(startsAt, now),
        canCancel: canCancelAppointment('CONFIRMED', startsAt, now)
      },
      afterStart: {
        past: isPastAppointment(startsAt, now + 1),
        canCancel: canCancelAppointment('CONFIRMED', startsAt, now + 1)
      },
      cancelledBeforeStart: {
        past: isPastAppointment(startsAt, now - 1),
        canCancel: canCancelAppointment('CANCELLED', startsAt, now - 1)
      }
    }));
  `

  return spawnSync(process.execPath, ['--input-type=module', '--eval', script], {
    env: { ...process.env, TZ: timezone },
    encoding: 'utf8',
    timeout: 10_000
  })
}

describe('appointment time classification', () => {
  it.each(timezones)(
    'classifies identical absolute instants in a child process started with TZ=%s',
    (timezone) => {
      const child = classifyInChild(timezone)
      expect(child.status, child.stderr).toBe(0)

      const result = JSON.parse(child.stdout)
      expect(result.requestedTimezone).toBe(timezone)
      expect(result.effectiveTimezone).toBe(timezone)

      const { requestedTimezone, effectiveTimezone, ...classifications } = result
      expect(classifications).toEqual(expectedClassifications)
    }
  )
})
