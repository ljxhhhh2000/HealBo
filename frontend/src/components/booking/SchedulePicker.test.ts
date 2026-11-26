// @vitest-environment jsdom
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { listBookableSchedules } from '../../api/booking'
import type { BookingSchedule } from '../../types/booking'
import SchedulePicker from './SchedulePicker.vue'

vi.mock('../../api/booking', () => ({ listBookableSchedules: vi.fn() }))

const departments = [
  { id: 3, name: '合成内科', description: null, active: true },
  { id: 8, name: '合成外科', description: null, active: true }
]
const schedule = {
  id: 7,
  doctorId: 11,
  workDate: '2026-11-27',
  startTime: '09:00',
  endTime: '09:30',
  capacity: 4,
  bookedCount: 1,
  status: 'OPEN' as const
}

function mountPicker(departmentId: number | null = 3) {
  return mount(SchedulePicker, {
    props: { departments, departmentId, disabled: false }
  })
}

async function rendered() {
  await flushPromises()
  await flushPromises()
}

async function query(wrapper: ReturnType<typeof mountPicker>) {
  await wrapper.get('input[type="date"]').setValue('2026-11-27')
  await wrapper.get('button').trigger('click')
  await rendered()
}

describe('SchedulePicker', () => {
  beforeEach(() => {
    vi.mocked(listBookableSchedules).mockReset()
    vi.mocked(listBookableSchedules).mockResolvedValue([schedule])
  })

  it('loads only after an explicit query and emits the selected complete schedule', async () => {
    const wrapper = mountPicker()
    await rendered()
    expect(listBookableSchedules).not.toHaveBeenCalled()

    await query(wrapper)

    expect(listBookableSchedules).toHaveBeenCalledWith(3, '2026-11-27')
    expect(wrapper.text()).toContain('09:00 - 09:30')
    expect(wrapper.text()).toContain('医生 #11')
    expect(wrapper.text()).toContain('剩余 3 个号源')
    expect(wrapper.emitted('select')?.flat().some((value) => value !== null)).toBe(false)

    await wrapper.findAll('button')[1].trigger('click')
    expect(wrapper.emitted('select')?.at(-1)).toEqual([schedule])
  })

  it('does not query schedules while disabled', async () => {
    const wrapper = mount(SchedulePicker, {
      props: { departments, departmentId: 3, disabled: true }
    })

    await wrapper.get('button').trigger('click')

    expect(listBookableSchedules).not.toHaveBeenCalled()
    expect(wrapper.get('select').attributes('disabled')).toBeDefined()
    expect(wrapper.get('input[type="date"]').attributes('disabled')).toBeDefined()
  })

  it('requires a department before querying', async () => {
    const wrapper = mountPicker(null)
    await query(wrapper)

    expect(wrapper.get('[role="alert"]').text()).toContain('请先选择科室')
    expect(listBookableSchedules).not.toHaveBeenCalled()
  })

  it('shows query failures without fabricating schedules', async () => {
    vi.mocked(listBookableSchedules).mockRejectedValue(new Error('号源服务暂不可用'))
    const wrapper = mountPicker()
    await query(wrapper)

    expect(wrapper.get('[role="alert"]').text()).toContain('号源服务暂不可用')
    expect(wrapper.text()).not.toContain('剩余 3 个号源')
  })

  it('ignores a stale response after the department changes', async () => {
    let resolveFirst!: (value: typeof schedule[]) => void
    vi.mocked(listBookableSchedules)
      .mockImplementationOnce(() => new Promise((resolve) => { resolveFirst = resolve }))
      .mockResolvedValueOnce([{ ...schedule, id: 8, doctorId: 12 }])
    const wrapper = mountPicker()
    await wrapper.get('input[type="date"]').setValue('2026-11-27')
    await wrapper.get('button').trigger('click')

    await wrapper.get('select').setValue('8')
    expect(wrapper.emitted('select')?.at(-1)).toEqual([null])
    await wrapper.get('button').trigger('click')
    await rendered()
    resolveFirst([schedule])
    await rendered()

    expect(wrapper.text()).toContain('医生 #12')
    expect(wrapper.text()).not.toContain('医生 #11')
  })

  it('clears a prior selection when the department changes', async () => {
    const wrapper = mountPicker()
    await query(wrapper)
    await wrapper.findAll('button')[1].trigger('click')

    await wrapper.get('select').setValue('8')

    const selections = wrapper.emitted('select') as Array<[BookingSchedule | null]> | undefined
    expect(selections?.some(([value]) => value?.id === schedule.id)).toBe(true)
    expect(selections?.at(-1)).toEqual([null])
    expect(wrapper.text()).not.toContain('剩余 3 个号源')
  })
})
