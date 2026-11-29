// @vitest-environment jsdom
import { flushPromises, mount } from '@vue/test-utils'
import { cloneVNode, h } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { listKnowledgeDocuments } from '../../api/ai'
import { api } from '../../api/http'
import type { KnowledgeDocument } from '../../types/ai'
import KnowledgeView from './KnowledgeView.vue'

vi.mock('../../api/ai', () => ({
  approveKnowledge: vi.fn(),
  archiveKnowledge: vi.fn(),
  listKnowledgeDocuments: vi.fn(),
  uploadKnowledge: vi.fn()
}))
vi.mock('../../api/http', () => ({ api: vi.fn() }))

const document = {
  id: 3,
  title: '合成知识资料',
  sourceName: 'synthetic.md',
  content: '# 合成内容',
  version: 1,
  status: 'DRAFT' as const,
  departmentId: 7,
  uploadedBy: 'synthetic-admin',
  createdAt: '2026-01-01T00:00:00Z',
  approvedAt: null
}

function mountView() {
  return mount(KnowledgeView, {
    global: {
      directives: { loading: () => undefined },
      stubs: {
        ElAlert: { props: ['title'], template: '<div role="alert">{{ title }}<slot /></div>' },
        ElButton: { template: '<button><slot /></button>' },
        ElCard: { template: '<section><slot name="header" /><slot /></section>' },
        ElEmpty: { template: '<div><slot /></div>' },
        ElForm: { template: '<form><slot /></form>' },
        ElFormItem: { template: '<div><slot /></div>' },
        ElInput: { template: '<input />' },
        ElOption: { template: '<span><slot /></span>' },
        ElSelect: { template: '<select><slot /></select>' },
        ElTag: { template: '<span><slot /></span>' },
        ElUpload: { template: '<div><slot /></div>' },
        ElTable: {
          props: ['data'],
          setup(props: { data?: KnowledgeDocument[] }, { slots }) {
            return () => h('div', (props.data ?? []).map((row) => h('div', { key: row.id }, [
              h('strong', row.title),
              ...(slots.default?.() ?? []).map((vnode) => cloneVNode(vnode, { row }))
            ])))
          }
        },
        ElTableColumn: {
          props: ['type', 'row'],
          template: '<div v-if="type !== \'expand\'"><slot :row="row" /></div>'
        }
      }
    }
  })
}

describe('KnowledgeView loading', () => {
  beforeEach(() => {
    vi.mocked(listKnowledgeDocuments).mockResolvedValue([document])
    vi.mocked(api).mockResolvedValue([])
  })

  it('retains documents when departments fail and offers general uploads', async () => {
    vi.mocked(api).mockRejectedValue(new Error('departments unavailable'))
    const wrapper = mountView()

    await flushPromises()
    await flushPromises()

    expect(wrapper.text()).toContain('合成知识资料')
    expect(wrapper.text()).toContain('科室 #7')
    expect(wrapper.text()).toContain('科室信息暂时不可用')
    expect(wrapper.text()).toContain('通用资料')
    expect(wrapper.text()).not.toContain('departments unavailable')
  })

  it('renders documents without waiting for departments', async () => {
    vi.mocked(api).mockReturnValue(new Promise(() => undefined))
    const wrapper = mountView()

    await flushPromises()
    await flushPromises()

    expect(wrapper.text()).toContain('合成知识资料')
  })
})
