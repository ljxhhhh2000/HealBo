// @vitest-environment jsdom
import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import AppointmentDraft from './AppointmentDraft.vue'

const preview = {
  scheduleId: 7,
  schedule: {
    id: 7,
    doctorId: 11,
    workDate: '2026-11-27',
    startTime: '09:00',
    endTime: '09:30',
    capacity: 4,
    bookedCount: 1,
    status: 'OPEN' as const
  },
  patientId: 'synthetic-patient',
  previewToken: 'server-issued-preview-token',
  expiresAt: '2026-11-26T10:10:00Z'
}
const appointment = {
  id: 42,
  appointmentNo: 'HB20261126SYNTHETIC0001',
  patientId: 'synthetic-patient',
  scheduleId: 7,
  schedule: preview.schedule,
  startsAt: '2026-11-27T01:00:00Z',
  status: 'CONFIRMED' as const,
  createdAt: '2026-11-26T02:00:00Z',
  cancelledAt: null
}

function mountDraft(overrides: Record<string, unknown> = {}) {
  return mount(AppointmentDraft, {
    props: {
      preview,
      appointment: null,
      loading: false,
      error: '',
      ...overrides
    }
  })
}

async function rendered() {
  await flushPromises()
  await flushPromises()
}

describe('AppointmentDraft', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-11-26T09:00:00Z'))
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('shows the complete human-readable preview without exposing the token or writing', async () => {
    const wrapper = mountDraft()
    await rendered()

    expect(wrapper.text()).toContain('预约草案')
    expect(wrapper.text()).toContain('2026-11-27')
    expect(wrapper.text()).toContain('09:00 - 09:30')
    expect(wrapper.text()).toContain('医生 #11')
    expect(wrapper.text()).not.toContain('排班 #7')
    expect(wrapper.text()).toContain('1 / 4')
    expect(wrapper.text()).not.toContain('synthetic-patient')
    expect(wrapper.text()).toContain('18:10:00')
    expect(wrapper.text()).not.toContain(preview.previewToken)
    expect(wrapper.emitted('confirm')).toBeUndefined()
  })

  it('emits the server token and a stable UUID only after explicit confirmation', async () => {
    const wrapper = mountDraft()
    await rendered()
    const button = wrapper.get('button')

    expect(button.attributes('disabled')).toBeUndefined()
    expect(wrapper.emitted('confirm')).toBeUndefined()
    await button.trigger('click')

    expect(wrapper.emitted('confirm')).toHaveLength(1)
    const [token, key] = wrapper.emitted('confirm')![0] as [string, string]
    expect(token).toBe('server-issued-preview-token')
    expect(key).toMatch(/^[0-9a-f-]{36}$/)
  })

  it('keeps the preview and disables confirmation after expiry', async () => {
    vi.setSystemTime(new Date('2026-11-26T10:10:00Z'))
    const wrapper = mountDraft()
    await rendered()

    expect(wrapper.get('button').attributes('disabled')).toBeDefined()
    expect(wrapper.text()).toContain('预览已过期')
    await wrapper.get('button').trigger('click')
    expect(wrapper.emitted('confirm')).toBeUndefined()
  })

  it('disables confirmation when the clock reaches expiresAt after mount', async () => {
    const wrapper = mountDraft({
      preview: { ...preview, expiresAt: '2026-11-26T09:00:01Z' }
    })
    await rendered()
    expect(wrapper.get('button').attributes('disabled')).toBeUndefined()

    vi.advanceTimersByTime(1_000)
    await rendered()

    expect(wrapper.get('button').attributes('disabled')).toBeDefined()
    expect(wrapper.text()).toContain('预览已过期')
    await wrapper.get('button').trigger('click')
    expect(wrapper.emitted('confirm')).toBeUndefined()
    await wrapper.findAll('button')[1].trigger('click')
    expect(wrapper.emitted('renew')).toEqual([[preview.schedule]])
    expect(wrapper.emitted('confirm')).toBeUndefined()
  })

  it('cleans up the draft expiry timer on unmount', async () => {
    expect(vi.getTimerCount()).toBe(0)
    const wrapper = mountDraft()
    await rendered()
    expect(vi.getTimerCount()).toBe(1)

    wrapper.unmount()

    expect(vi.getTimerCount()).toBe(0)
  })

  it('shows submission errors while retaining the draft for an explicit retry', async () => {
    const wrapper = mountDraft({ error: '号源已满或排班不可预约' })
    await rendered()

    expect(wrapper.get('[role="alert"]').text()).toContain('号源已满或排班不可预约')
    expect(wrapper.text()).toContain('预约草案')
    expect(wrapper.get('button').attributes('disabled')).toBeUndefined()
  })

  it('prevents duplicate submission while the request is loading', async () => {
    const wrapper = mountDraft({ loading: true })
    await rendered()

    expect(wrapper.get('button').attributes('disabled')).toBeDefined()
    await wrapper.get('button').trigger('click')
    expect(wrapper.emitted('confirm')).toBeUndefined()
  })

  it('renders the confirmed appointment number and authoritative start instant', async () => {
    const wrapper = mountDraft({ appointment })
    await rendered()

    expect(wrapper.text()).toContain('预约已确认')
    expect(wrapper.text()).toContain('HB20261126SYNTHETIC0001')
    expect(wrapper.text()).toContain('2026-11-27 09:00 - 09:30')
    expect(wrapper.find('button').exists()).toBe(false)
  })
})
