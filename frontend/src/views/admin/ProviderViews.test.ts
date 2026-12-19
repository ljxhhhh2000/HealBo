// @vitest-environment jsdom
import { cloneVNode, h, type Slots } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '../../api/http'
import DepartmentsView from './DepartmentsView.vue'
import DoctorsView from './DoctorsView.vue'

vi.mock('../../api/http', () => ({ api: vi.fn() }))

const department = { id: 3, name: '内科', description: '内科门诊', active: true }
const doctor = {
  id: 7,
  departmentId: 3,
  name: '合成医生',
  title: '主治医师',
  specialty: '内科',
  active: true
}

function stubs() {
  return {
    ElAlert: { props: ['title'], template: '<div role="alert">{{ title }}<slot /></div>' },
    ElButton: { props: ['disabled', 'loading'], template: '<button :disabled="disabled"><slot /></button>' },
    ElCard: { template: '<section><slot name="header" /><slot /></section>' },
    ElForm: { template: '<form><slot /></form>' },
    ElFormItem: { template: '<div><slot /></div>' },
    ElInput: { template: '<input />' },
    ElOption: { template: '<span><slot /></span>' },
    ElSelect: { template: '<select />' },
    ElTable: {
      props: ['data'],
      setup(props: { data?: unknown[] }, { slots }: { slots: Slots }) {
        return () => h('div', (props.data ?? []).map((row) => h('div', { key: (row as { id: number }).id }, [
          ...(slots.default?.() ?? []).map((vnode) => cloneVNode(vnode, { row }))
        ])))
      }
    },
    ElTableColumn: { props: ['row'], template: '<div><slot :row="row" /></div>' },
    ElTag: { template: '<span><slot /></span>' }
  }
}

function mountView(component: typeof DepartmentsView | typeof DoctorsView) {
  return mount(component, {
    global: {
      directives: { loading: () => undefined },
      stubs: stubs()
    }
  })
}

describe('provider admin lifecycle views', () => {
  beforeEach(() => {
    vi.spyOn(window, 'confirm').mockReturnValue(true)
    vi.mocked(api).mockReset()
    vi.mocked(api).mockImplementation(async (path) => {
      if (path === '/admin/departments') return [department]
      if (path === '/admin/doctors') return [doctor]
      if (path === '/admin/departments/3/deactivate') return { ...department, active: false }
      if (path === '/admin/doctors/7/deactivate') return { ...doctor, active: false }
      return undefined
    })
  })

  it('loads all departments and deactivates without deleting historical data', async () => {
    const wrapper = mountView(DepartmentsView)
    await flushPromises()

    expect(api).toHaveBeenCalledWith('/admin/departments')
    expect(wrapper.text()).toContain('已有确认预约仍保留')
    await wrapper.findAll('button').find((button) => button.text().includes('停用'))!.trigger('click')
    await flushPromises()

    expect(api).toHaveBeenCalledWith('/admin/departments/3/deactivate', { method: 'POST' })
    expect(wrapper.text()).toContain('停用')
  })

  it('loads all doctors and deactivates a doctor', async () => {
    const wrapper = mountView(DoctorsView)
    await flushPromises()

    expect(api).toHaveBeenCalledWith('/admin/doctors')
    await wrapper.findAll('button').find((button) => button.text().includes('停用'))!.trigger('click')
    await flushPromises()

    expect(api).toHaveBeenCalledWith('/admin/doctors/7/deactivate', { method: 'POST' })
    expect(wrapper.text()).toContain('停用')
  })
})
