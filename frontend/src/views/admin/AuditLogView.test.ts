// @vitest-environment jsdom
import { flushPromises, mount } from '@vue/test-utils'
import { cloneVNode, h } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { listAuditLogs } from '../../api/booking'
import AuditLogView from './AuditLogView.vue'

vi.mock('../../api/booking', () => ({ listAuditLogs: vi.fn() }))

const auditRecord = {
  id: 9,
  traceId: 'trace-synthetic-1',
  actorId: 'synthetic-patient',
  action: 'APPOINTMENT_CANCEL',
  targetType: 'APPOINTMENT',
  targetId: '42',
  result: 'SUCCESS' as const,
  createdAt: '2026-11-26T02:00:00Z',
  detailJson: '{"prompt":"raw-sensitive-prompt","secret":"do-not-render"}'
}

function mountView() {
  return mount(AuditLogView, {
    global: {
      directives: { loading: () => undefined },
      stubs: {
        ElAlert: { props: ['title'], template: '<div role="alert">{{ title }}</div>' },
        ElButton: { props: ['loading'], template: '<button :disabled="loading"><slot /></button>' },
        ElCard: { template: '<section><slot name="header" /><slot /></section>' },
        ElEmpty: { template: '<div><slot /></div>' },
        ElOption: { template: '<span><slot /></span>' },
        ElSelect: {
          name: 'AuditActionSelect',
          props: ['modelValue'],
          emits: ['update:modelValue'],
          template: '<select :value="modelValue" @change="$emit(\'update:modelValue\', $event.target.value)"><slot /></select>'
        },
        ElTable: {
          props: ['data'],
          setup(props: { data?: typeof auditRecord[] }, { slots }) {
            return () => h('div', (props.data ?? []).map((row) => h('div', { key: row.id }, [
              h('strong', `审计 #${row.id}`),
              ...(slots.default?.() ?? []).map((vnode) => cloneVNode(vnode, { row }))
            ])))
          }
        },
        ElTableColumn: {
          props: ['prop', 'row'],
          template: '<div>{{ row[prop] }}<slot :row="row" /></div>'
        },
        ElTag: { template: '<span><slot /></span>' }
      }
    }
  })
}

async function rendered() {
  await flushPromises()
  await flushPromises()
}

describe('AuditLogView', () => {
  beforeEach(() => {
    vi.mocked(listAuditLogs).mockReset()
    vi.mocked(listAuditLogs).mockResolvedValue([auditRecord])
  })

  it('loads admin audit records and displays trace IDs without raw details', async () => {
    const wrapper = mountView()
    await rendered()

    expect(listAuditLogs).toHaveBeenCalledWith({})
    expect(wrapper.text()).toContain('trace-synthetic-1')
    expect(wrapper.text()).toContain('synthetic-patient')
    expect(wrapper.text()).toContain('APPOINTMENT')
    expect(wrapper.text()).toContain('42')
    expect(wrapper.text()).toContain('预约取消')
    expect(wrapper.text()).not.toContain('raw-sensitive-prompt')
    expect(wrapper.text()).not.toContain('do-not-render')
    expect(wrapper.text()).not.toContain('detailJson')
  })

  it('queries by action and inclusive UTC date range', async () => {
    const wrapper = mountView()
    await rendered()

    wrapper.findComponent({ name: 'AuditActionSelect' }).vm.$emit('update:modelValue', 'APPOINTMENT_CANCEL')
    await wrapper.get('input[aria-label="开始日期"]').setValue('2026-11-01')
    await wrapper.get('input[aria-label="结束日期"]').setValue('2026-11-30')
    await wrapper.findAll('button').find((button) => button.text().includes('查询审计'))?.trigger('click')
    await rendered()

    expect(listAuditLogs).toHaveBeenLastCalledWith({
      action: 'APPOINTMENT_CANCEL',
      from: '2026-11-01T00:00:00.000Z',
      to: '2026-11-30T23:59:59.999Z'
    })
    expect(wrapper.text()).toContain('trace-synthetic-1')
  })

  it('rejects reversed dates without discarding loaded records', async () => {
    const wrapper = mountView()
    await rendered()

    await wrapper.get('input[aria-label="开始日期"]').setValue('2026-11-30')
    await wrapper.get('input[aria-label="结束日期"]').setValue('2026-11-01')
    await wrapper.findAll('button').find((button) => button.text().includes('查询审计'))?.trigger('click')
    await rendered()

    expect(listAuditLogs).toHaveBeenCalledTimes(1)
    expect(wrapper.get('[role="alert"]').text()).toContain('开始日期不能晚于结束日期')
    expect(wrapper.text()).toContain('trace-synthetic-1')
  })

  it('retains audit records when a refresh fails', async () => {
    vi.mocked(listAuditLogs).mockResolvedValueOnce([auditRecord]).mockRejectedValueOnce(new Error('audit unavailable'))
    const wrapper = mountView()
    await rendered()

    await wrapper.findAll('button').find((button) => button.text().includes('查询审计'))?.trigger('click')
    await rendered()

    expect(wrapper.get('[role="alert"]').text()).toContain('audit unavailable')
    expect(wrapper.text()).toContain('trace-synthetic-1')
  })
})
