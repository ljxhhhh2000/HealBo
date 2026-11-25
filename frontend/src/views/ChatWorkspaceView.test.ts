// @vitest-environment jsdom
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { listConversations, loadConversation } from '../api/ai'
import { api } from '../api/http'
import ChatWorkspaceView from './ChatWorkspaceView.vue'

vi.mock('../api/ai', () => ({
  createConversation: vi.fn(),
  evaluateTriage: vi.fn(),
  listConversations: vi.fn(),
  loadConversation: vi.fn(),
  sendMessage: vi.fn()
}))
vi.mock('../api/http', () => ({ api: vi.fn() }))

const conversation = {
  id: '507f1f77bcf86cd799439011',
  title: '合成咨询',
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z'
}
const message = {
  id: 'message-1',
  conversationId: conversation.id,
  role: 'USER' as const,
  content: '合成症状内容',
  metadata: {},
  createdAt: '2026-01-01T00:00:00Z'
}

function mountView() {
  return mount(ChatWorkspaceView, {
    global: {
      directives: { loading: () => undefined },
      stubs: {
        ElAlert: { props: ['title'], template: '<div role="alert">{{ title }}<slot /></div>' },
        ElEmpty: { template: '<div><slot /></div>' },
        ElTag: { template: '<span><slot /></span>' },
        ElInput: { template: '<textarea />' },
        ElButton: { template: '<button><slot /></button>' }
      }
    }
  })
}

async function rendered() {
  await flushPromises()
  await flushPromises()
}

describe('ChatWorkspaceView loading', () => {
  beforeEach(() => {
    vi.mocked(listConversations).mockResolvedValue([conversation])
    vi.mocked(loadConversation).mockResolvedValue({ conversation, messages: [message] })
    vi.mocked(api).mockResolvedValue([])
  })

  it('retains conversations and messages when departments fail', async () => {
    vi.mocked(api).mockRejectedValue(new Error('departments unavailable'))
    const wrapper = mountView()

    await rendered()

    expect(wrapper.text()).toContain('合成咨询')
    expect(wrapper.text()).toContain('合成症状内容')
    expect(wrapper.text()).toContain('科室信息暂时不可用')
    expect(wrapper.text()).not.toContain('departments unavailable')
  })

  it('renders core conversation data without waiting for departments', async () => {
    vi.mocked(api).mockReturnValue(new Promise(() => undefined))
    const wrapper = mountView()

    await rendered()

    expect(wrapper.text()).toContain('合成咨询')
    expect(wrapper.text()).toContain('合成症状内容')
  })
})
