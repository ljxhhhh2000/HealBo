// @vitest-environment jsdom
import { flushPromises, mount } from '@vue/test-utils'
import { cloneVNode, h } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '../../api/http'
import SchedulesView from './SchedulesView.vue'

vi.mock('../../api/http', () => ({ api: vi.fn() }))

const doctor = {
  id: 7,
  departmentId: 2,
  name: '合成医生',
  title: '主治医师',
  specialty: '内科',
  active: true
}

const schedules = [
  {
    id: 30,
    doctorId: 7,
    workDate: '2027-01-15',
    startTime: '09:00',
    endTime: '10:00',
    capacity: 5,
    bookedCount: 2,
    status: 'OPEN' as const
  },
  {
    id: 31,
    doctorId: 7,
    workDate: '2027-01-15',
    startTime: '10:00',
    endTime: '11:00',
    capacity: 1,
    bookedCount: 1,
    status: 'FULL' as const
  },
  {
    id: 32,
    doctorId: 7,
    workDate: '2027-01-15',
    startTime: '11:00',
    endTime: '12:00',
    capacity: 3,
    bookedCount: 0,
    status: 'CLOSED' as const
  }
]

function mountView() {
  return mount(SchedulesView, {
    global: {
      directives: { loading: () => undefined },
      stubs: {
        ElAlert: { props: ['title'], template: '<div role="alert">{{ title }}<slot /></div>' },
        ElButton: {
          props: ['disabled', 'loading'],
          template: '<button :disabled="disabled"><slot /></button>'
        },
        ElCard: { template: '<section><slot name="header" /><slot /></section>' },
        ElDatePicker: {
          name: 'ScheduleDatePicker',
          props: ['modelValue'],
          emits: ['update:modelValue'],
          template: '<input name="workDate" :value="modelValue" />'
        },
        ElForm: {
          emits: ['submit'],
          methods: {
            validate: vi.fn().mockResolvedValue(true),
            clearValidate: vi.fn()
          },
          template: '<form @submit.prevent="$emit(\'submit\')"><slot /></form>'
        },
        ElFormItem: { template: '<div><slot /></div>' },
        ElInputNumber: {
          name: 'CapacityInput',
          props: ['modelValue'],
          emits: ['update:modelValue'],
          template: '<input name="capacity" type="number" :value="modelValue" />'
        },
        ElOption: { template: '<span><slot /></span>' },
        ElSelect: {
          name: 'DoctorSelect',
          props: ['modelValue'],
          emits: ['update:modelValue'],
          template: '<select />'
        },
        ElTable: {
          props: ['data'],
          setup(props: { data?: typeof schedules }, { slots }) {
            return () => h('div', (props.data ?? []).map((row) => h('div', { key: row.id }, [
              h('strong', `排班 #${row.id}`),
              ...(slots.default?.() ?? []).map((vnode) => cloneVNode(vnode, { row }))
            ])))
          }
        },
        ElTableColumn: {
          props: ['row'],
          template: '<div><slot :row="row" /></div>'
        },
        ElTag: { template: '<span><slot /></span>' },
        ElTimePicker: {
          name: 'ScheduleTimePicker',
          props: ['modelValue'],
          emits: ['update:modelValue'],
          template: '<input />'
        }
      }
    }
  })
}

function buttonByName(wrapper: ReturnType<typeof mountView>, name: string) {
  const button = wrapper.findAll('button').find((candidate) => candidate.text().includes(name))
  if (!button) throw new Error(`Button not found: ${name}`)
  return button
}

async function selectScheduleContext(wrapper: ReturnType<typeof mountView>) {
  await flushPromises()
  wrapper.findComponent({ name: 'DoctorSelect' }).vm.$emit('update:modelValue', 7)
  wrapper.findComponent({ name: 'ScheduleDatePicker' }).vm.$emit('update:modelValue', '2027-01-15')
  await wrapper.vm.$nextTick()
}

describe('SchedulesView', () => {
  beforeEach(() => {
    vi.spyOn(window, 'confirm').mockReturnValue(true)
    vi.mocked(api).mockReset()
    vi.mocked(api).mockImplementation(async (path) => {
      if (path === '/admin/doctors') return [doctor]
      if (path === '/admin/schedules/30/close') return { ...schedules[0], status: 'CLOSED' }
      if (path.startsWith('/admin/schedules?')) return schedules
      return undefined
    })
  })

  it('loads active doctors and displays capacity, booked count, and every status', async () => {
    const wrapper = mountView()
    await selectScheduleContext(wrapper)

    await buttonByName(wrapper, '查询排班').trigger('click')
    await flushPromises()

    expect(api).toHaveBeenCalledWith('/admin/schedules?doctorId=7&date=2027-01-15')
    expect(wrapper.text()).toContain('合成医生')
    expect(wrapper.text()).toContain('排班 #30')
    expect(wrapper.text()).toContain('5')
    expect(wrapper.text()).toContain('2')
    expect(wrapper.text()).toContain('开放')
    expect(wrapper.text()).toContain('已满')
    expect(wrapper.text()).toContain('停诊')
  })

  it('creates a schedule with Element Plus date/time/capacity values and reloads the list', async () => {
    const wrapper = mountView()
    await selectScheduleContext(wrapper)
    const timePickers = wrapper.findAllComponents({ name: 'ScheduleTimePicker' })
    timePickers[0].vm.$emit('update:modelValue', '09:00')
    timePickers[1].vm.$emit('update:modelValue', '10:00')
    wrapper.findComponent({ name: 'CapacityInput' }).vm.$emit('update:modelValue', 4)
    await wrapper.vm.$nextTick()

    await buttonByName(wrapper, '创建排班').trigger('click')
    await flushPromises()

    expect(api).toHaveBeenCalledWith('/admin/schedules', {
      method: 'POST',
      body: JSON.stringify({
        doctorId: 7,
        workDate: '2027-01-15',
        startTime: '09:00',
        endTime: '10:00',
        capacity: 4
      })
    })
    expect(api).toHaveBeenCalledWith('/admin/schedules?doctorId=7&date=2027-01-15')
  })

  it('closes a schedule and documents that confirmed appointments are preserved', async () => {
    const wrapper = mountView()
    await selectScheduleContext(wrapper)
    await buttonByName(wrapper, '查询排班').trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('停诊后已有确认预约仍保留')
    const closeButtons = wrapper.findAll('button').filter((button) => button.text().includes('停诊'))
    expect(closeButtons.length).toBeGreaterThan(0)
    await closeButtons[0].trigger('click')
    await flushPromises()

    expect(api).toHaveBeenCalledWith('/admin/schedules/30/close', { method: 'POST' })
    expect(api).toHaveBeenCalledWith('/admin/schedules?doctorId=7&date=2027-01-15')
  })

  it('shows server validation errors without discarding the form', async () => {
    vi.mocked(api).mockImplementation(async (path) => {
      if (path === '/admin/doctors') return [doctor]
      if (path === '/admin/schedules') {
        throw new Error('Schedule already exists for this doctor at the selected start time')
      }
      return []
    })
    const wrapper = mountView()
    await selectScheduleContext(wrapper)
    const timePickers = wrapper.findAllComponents({ name: 'ScheduleTimePicker' })
    timePickers[0].vm.$emit('update:modelValue', '09:00')
    timePickers[1].vm.$emit('update:modelValue', '10:00')
    wrapper.findComponent({ name: 'CapacityInput' }).vm.$emit('update:modelValue', 4)
    await wrapper.vm.$nextTick()

    await buttonByName(wrapper, '创建排班').trigger('click')
    await flushPromises()

    expect(wrapper.get('[role="alert"]').text()).toContain(
      'Schedule already exists for this doctor at the selected start time'
    )
    expect(wrapper.findComponent({ name: 'CapacityInput' }).props('modelValue')).toBe(4)
  })
})
