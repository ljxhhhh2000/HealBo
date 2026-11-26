// @vitest-environment jsdom
import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '../api/http'
import { cancelAppointment, listAppointments } from '../api/booking'
import AppointmentsView from './AppointmentsView.vue'

vi.mock('../api/http', () => ({ api: vi.fn() }))
vi.mock('../api/booking', () => ({
  cancelAppointment: vi.fn(),
  getAppointment: vi.fn(),
  listAppointments: vi.fn()
}))
vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<typeof import('element-plus')>()
  return { ...actual, ElMessage: { success: vi.fn(), error: vi.fn() } }
})

const doctor = { id: 7, departmentId: 3, name: '合成医生', title: '主治医师' }
const department = { id: 3, name: '合成内科' }

function appointment(
  id: number,
  workDate: string,
  status: 'CONFIRMED' | 'CANCELLED' = 'CONFIRMED'
) {
  return {
    id,
    appointmentNo: `HB20261126SYNTHETIC${id}`,
    patientId: 'synthetic-patient',
    scheduleId: id + 100,
    schedule: {
      id: id + 100,
      doctorId: 7,
      workDate,
      startTime: '09:00',
      endTime: '09:30',
      capacity: 2,
      bookedCount: status === 'CONFIRMED' ? 1 : 0,
      status: 'OPEN' as const
    },
    startsAt: `${workDate}T01:00:00Z`,
    status,
    createdAt: '2026-11-20T00:00:00Z',
    cancelledAt: status === 'CANCELLED' ? '2026-11-21T00:00:00Z' : null
  }
}

const upcoming = appointment(1, '2026-11-27')
const historical = appointment(2, '2026-11-25')
const cancelled = appointment(3, '2026-11-28', 'CANCELLED')

function mountView() {
  return mount(AppointmentsView, {
    global: {
      directives: { loading: () => undefined },
      stubs: {
        ElAlert: { props: ['title'], template: '<div role="alert">{{ title }}</div>' },
        ElButton: {
          props: ['disabled', 'loading'],
          template: '<button :disabled="disabled || loading"><slot /></button>'
        },
        ElCard: { template: '<section><slot name="header" /><slot /></section>' },
        ElDialog: {
          props: ['modelValue'],
          template: '<div v-if="modelValue" role="dialog"><slot /><slot name="footer" /></div>'
        },
        ElEmpty: { template: '<div><slot /></div>' },
        ElTag: { template: '<span><slot /></span>' }
      }
    }
  })
}

async function rendered() {
  await flushPromises()
  await flushPromises()
  await flushPromises()
}

function buttonByName(wrapper: ReturnType<typeof mountView>, name: string) {
  const button = wrapper.findAll('button').find((candidate) => candidate.text().includes(name))
  if (!button) throw new Error(`Button not found: ${name}`)
  return button
}

describe('AppointmentsView', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.stubEnv('TZ', 'UTC')
    vi.setSystemTime(new Date('2026-11-26T02:00:00Z'))
    vi.mocked(api).mockReset()
    vi.mocked(api).mockImplementation(async (path) => {
      if (path === '/doctors') return [doctor]
      if (path === '/departments') return [department]
      return []
    })
    vi.mocked(listAppointments).mockReset()
    vi.mocked(listAppointments).mockResolvedValue([upcoming, historical, cancelled])
    vi.mocked(cancelAppointment).mockReset()
    vi.mocked(cancelAppointment).mockResolvedValue(appointment(1, '2026-11-27', 'CANCELLED'))
  })

  afterEach(() => {
    vi.clearAllTimers()
    vi.useRealTimers()
    vi.unstubAllEnvs()
  })

  it('groups upcoming, historical, and cancelled appointments with full synthetic details', async () => {
    const wrapper = mountView()
    await rendered()

    expect(wrapper.text()).toContain('即将就诊')
    expect(wrapper.text()).toContain('历史预约')
    expect(wrapper.text()).toContain('已取消预约')
    expect(wrapper.text()).toContain('合成医生')
    expect(wrapper.text()).toContain('合成内科')
    expect(wrapper.text()).toContain('2026-11-27')
    expect(wrapper.text()).toContain('09:00 - 09:30')
    expect(wrapper.text()).toContain('HB20261126SYNTHETIC1')
    expect(wrapper.text()).toContain('已确认')
    expect(wrapper.text()).toContain('已取消')
    expect(wrapper.findAll('button').filter((button) => button.text().includes('取消预约'))).toHaveLength(1)
  })

  it('requires confirmation and refreshes the list after successful cancellation', async () => {
    vi.mocked(listAppointments)
      .mockResolvedValueOnce([upcoming])
      .mockResolvedValueOnce([appointment(1, '2026-11-27', 'CANCELLED')])
    const wrapper = mountView()
    await rendered()

    await buttonByName(wrapper, '取消预约').trigger('click')
    expect(wrapper.get('[role="dialog"]').text()).toContain('确认取消')
    expect(cancelAppointment).not.toHaveBeenCalled()

    await buttonByName(wrapper, '确认取消预约').trigger('click')
    await rendered()

    expect(cancelAppointment).toHaveBeenCalledWith(1, expect.stringMatching(/^[0-9a-f-]{36}$/))
    expect(listAppointments).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('已取消预约')
    expect(wrapper.get('[aria-labelledby="upcoming-title"]').text()).not.toContain('HB20261126SYNTHETIC1')
    expect(wrapper.findAll('button').filter((button) => button.text().includes('取消预约'))).toHaveLength(0)
  })

  it('shows backend cancellation conflicts without discarding the current list', async () => {
    vi.mocked(cancelAppointment).mockRejectedValue(new Error('已到预约开始时间，不能取消'))
    const wrapper = mountView()
    await rendered()

    await buttonByName(wrapper, '取消预约').trigger('click')
    await buttonByName(wrapper, '确认取消预约').trigger('click')
    await rendered()

    expect(wrapper.get('[role="alert"]').text()).toContain('已到预约开始时间，不能取消')
    expect(wrapper.text()).toContain('HB20261126SYNTHETIC1')
    expect(wrapper.text()).toContain('即将就诊')
    expect(wrapper.find('[role="dialog"]').exists()).toBe(true)
    expect(listAppointments).toHaveBeenCalledTimes(1)
  })

  it.each(['UTC', 'America/Los_Angeles', 'Asia/Tokyo'])(
    'uses the absolute start instant for grouping and cancellation in %s',
    async (timezone) => {
      vi.stubEnv('TZ', timezone)
      vi.setSystemTime(new Date('2026-11-26T22:59:59Z'))
      vi.mocked(listAppointments).mockResolvedValue([
        { ...appointment(1, '2026-11-27'), startsAt: '2026-11-26T23:00:00Z' }
      ])
      const wrapper = mountView()
      await rendered()

      expect(wrapper.get('[aria-labelledby="upcoming-title"]').text()).toContain('HB20261126SYNTHETIC1')
      expect(wrapper.get('[aria-labelledby="historical-title"]').text()).not.toContain('HB20261126SYNTHETIC1')
      expect(wrapper.findAll('button').filter((button) => button.text().includes('取消预约'))).toHaveLength(1)
    }
  )

  it.each(['UTC', 'America/Los_Angeles', 'Asia/Tokyo'])(
    'treats the exact absolute start as historical and not cancellable in %s',
    async (timezone) => {
      vi.stubEnv('TZ', timezone)
      vi.setSystemTime(new Date('2026-11-26T23:00:00Z'))
      vi.mocked(listAppointments).mockResolvedValue([
        { ...appointment(1, '2026-11-27'), startsAt: '2026-11-26T23:00:00Z' }
      ])
      const wrapper = mountView()
      await rendered()

      expect(wrapper.get('[aria-labelledby="upcoming-title"]').text()).not.toContain('HB20261126SYNTHETIC1')
      expect(wrapper.get('[aria-labelledby="historical-title"]').text()).toContain('HB20261126SYNTHETIC1')
      expect(wrapper.findAll('button').filter((button) => button.text().includes('取消预约'))).toHaveLength(0)
    }
  )

  it('updates grouping and an open cancellation dialog when the reactive clock reaches start time', async () => {
    vi.setSystemTime(new Date('2026-11-26T22:59:30Z'))
    vi.mocked(listAppointments).mockResolvedValue([
      { ...appointment(1, '2026-11-27'), startsAt: '2026-11-26T23:00:00Z' }
    ])
    const wrapper = mountView()
    await rendered()

    expect(wrapper.get('[aria-labelledby="upcoming-title"]').text()).toContain('HB20261126SYNTHETIC1')
    expect(vi.getTimerCount()).toBe(1)
    await buttonByName(wrapper, '取消预约').trigger('click')

    vi.advanceTimersByTime(30_000)
    await nextTick()

    expect(wrapper.get('[aria-labelledby="upcoming-title"]').text()).not.toContain('HB20261126SYNTHETIC1')
    expect(wrapper.get('[aria-labelledby="historical-title"]').text()).toContain('HB20261126SYNTHETIC1')
    const confirmButton = buttonByName(wrapper, '确认取消预约')
    expect(confirmButton.attributes('disabled')).toBeDefined()
    await confirmButton.trigger('click')
    await rendered()
    expect(cancelAppointment).not.toHaveBeenCalled()
    expect(listAppointments).toHaveBeenCalledTimes(1)
  })

  it('cleans up the reactive clock timer on unmount', async () => {
    const wrapper = mountView()
    await rendered()

    expect(vi.getTimerCount()).toBe(1)
    wrapper.unmount()
    expect(vi.getTimerCount()).toBe(0)
  })

  it('keeps appointments visible when doctor and department metadata is unavailable', async () => {
    vi.mocked(api).mockRejectedValue(new Error('metadata unavailable'))
    const wrapper = mountView()
    await rendered()

    expect(wrapper.text()).toContain('HB20261126SYNTHETIC1')
    expect(wrapper.text()).toContain('医生 #7')
    expect(wrapper.text()).toContain('科室信息暂时不可用')
    expect(wrapper.text()).not.toContain('metadata unavailable')
  })
})
