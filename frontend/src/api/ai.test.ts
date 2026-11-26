// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  approveKnowledge,
  archiveKnowledge,
  createConversation,
  evaluateTriage,
  listConversations,
  listHandoffTickets,
  listKnowledgeDocuments,
  loadConversation,
  resolveHandoffTicket,
  sendMessage,
  uploadKnowledge
} from './ai'

function response(body: unknown, status = 200) {
  return new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' }
  })
}

describe('AI API client', () => {
  const fetchMock = vi.fn()

  beforeEach(() => {
    vi.stubGlobal('fetch', fetchMock)
    fetchMock.mockReset()
  })

  afterEach(() => vi.unstubAllGlobals())

  it('uses the patient-owned session collection and JSON body', async () => {
    fetchMock
      .mockResolvedValueOnce(response({ token: 'test-csrf-token' }))
      .mockResolvedValueOnce(response({ id: 'c1', title: '测试咨询' }, 201))
    await expect(createConversation('测试咨询')).resolves.toMatchObject({ id: 'c1' })
    expect(fetchMock).toHaveBeenCalledWith('/api/chat/sessions', expect.objectContaining({
      method: 'POST',
      body: JSON.stringify({ title: '测试咨询' }),
      credentials: 'same-origin'
    }))
  })

  it('lists only the current patient sessions', async () => {
    fetchMock.mockResolvedValue(response([]))
    await expect(listConversations()).resolves.toEqual([])
    expect(fetchMock).toHaveBeenCalledWith('/api/chat/sessions', expect.objectContaining({ credentials: 'same-origin' }))
  })

  it('sends message content and unwraps the triage response result', async () => {
    const result = {
      departmentIds: [1], urgency: 'ROUTINE', reasons: [], missingInformation: [],
      confidence: 0.8, requiresEmergencyCare: false
    }
    fetchMock
      .mockResolvedValueOnce(response({ token: 'test-csrf-token' }))
      .mockResolvedValueOnce(response({ conversationId: 'c1', answer: '回复', sources: [], traceId: null }))
    await sendMessage('c1', '咳嗽')
    const sendCall = fetchMock.mock.calls.find(([path]) => path === '/api/chat/sessions/c1/messages')
    expect(sendCall?.[1].body).toBe(JSON.stringify({ content: '咳嗽' }))

    fetchMock
      .mockResolvedValueOnce(response({ token: 'test-csrf-token' }))
      .mockResolvedValueOnce(response({ result, handoffMessage: '已创建人工工单' }))
    await expect(evaluateTriage('咳嗽', 'c1')).resolves.toEqual({ result, handoffMessage: '已创建人工工单' })
    expect(fetchMock.mock.calls.find(([path]) => path === '/api/triage/evaluate')).toEqual([
      '/api/triage/evaluate', expect.objectContaining({
        method: 'POST', body: JSON.stringify({ symptoms: '咳嗽', conversationId: 'c1' })
      })
    ])
  })

  it('serializes Mongo hex conversation IDs as JSON strings for triage', async () => {
    const conversationId = '507f1f77bcf86cd799439011'
    const result = {
      departmentIds: [], urgency: 'ROUTINE', reasons: [], missingInformation: [],
      confidence: 0.8, requiresEmergencyCare: false
    }
    fetchMock
      .mockResolvedValueOnce(response({ token: 'test-csrf-token' }))
      .mockResolvedValueOnce(response({ result }))

    await evaluateTriage('咳嗽', conversationId)

    const triageCall = fetchMock.mock.calls.find(([path]) => path === '/api/triage/evaluate')
    expect(JSON.parse(triageCall?.[1].body)).toEqual({
      symptoms: '咳嗽', conversationId
    })
  })

  it('loads a conversation and its messages', async () => {
    fetchMock.mockResolvedValue(response({ conversation: { id: 'c1' }, messages: [] }))
    await expect(loadConversation('c1')).resolves.toMatchObject({ conversation: { id: 'c1' } })
    expect(fetchMock).toHaveBeenCalledWith('/api/chat/sessions/c1', expect.objectContaining({ credentials: 'same-origin' }))
  })

  it('uploads multipart knowledge without overriding the multipart content type', async () => {
    fetchMock
      .mockResolvedValueOnce(response({ token: 'test-csrf-token' }))
      .mockResolvedValueOnce(response({ id: 2, status: 'DRAFT' }, 201))
    const file = new File(['# 测试规则'], 'rules.md', { type: 'text/markdown' })
    await uploadKnowledge('测试规则', file, 7)
    const [path, init] = fetchMock.mock.calls.find(([url]) => url === '/api/admin/knowledge')!
    expect(path).toBe('/api/admin/knowledge')
    expect(init.method).toBe('POST')
    expect(init.body).toBeInstanceOf(FormData)
    expect(new Headers(init.headers).has('Content-Type')).toBe(false)
  })

  it('uses knowledge status and lifecycle endpoints', async () => {
    fetchMock.mockResolvedValueOnce(response([]))
    await listKnowledgeDocuments()
    fetchMock
      .mockResolvedValueOnce(response({ token: 'test-csrf-token' }))
      .mockResolvedValueOnce(response({ id: 2, status: 'APPROVED' }))
    await approveKnowledge(2)
    fetchMock
      .mockResolvedValueOnce(response({ token: 'test-csrf-token' }))
      .mockResolvedValueOnce(response({ id: 2, status: 'ARCHIVED' }))
    await archiveKnowledge(2)
    expect(fetchMock.mock.calls.map(([path]) => path)).toEqual([
      '/api/admin/knowledge',
      '/api/auth/csrf', '/api/admin/knowledge/2/approve',
      '/api/auth/csrf', '/api/admin/knowledge/2/archive'
    ])
  })

  it('lists and resolves handoff tickets', async () => {
    fetchMock
      .mockResolvedValueOnce(response({ token: 'test-csrf-token' }))
      .mockResolvedValueOnce(response({ id: 3, status: 'RESOLVED' }))
    await resolveHandoffTicket(3)
    fetchMock.mockResolvedValueOnce(response([]))
    await listHandoffTickets()
    expect(fetchMock.mock.calls[1][0]).toBe('/api/admin/handoff-tickets/3/resolve')
    expect(fetchMock.mock.calls[2][0]).toBe('/api/admin/handoff-tickets')
  })

  it('preserves backend error messages', async () => {
    fetchMock
      .mockResolvedValueOnce(response({ token: 'test-csrf-token' }))
      .mockResolvedValueOnce(response({ message: 'Knowledge indexing is temporarily unavailable' }, 503))
    await expect(approveKnowledge(2)).rejects.toThrow('Knowledge indexing is temporarily unavailable')
  })
})
