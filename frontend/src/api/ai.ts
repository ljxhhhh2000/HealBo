import { api } from './http'
import type {
  ChatResponse,
  ChatSession,
  Conversation,
  HandoffTicket,
  KnowledgeDocument,
  TriageResponse
} from '../types/ai'

const jsonHeaders = { 'Content-Type': 'application/json' }

function historyQuery(page?: { before?: string }) {
  if (!page) return ''
  return page.before ? '?recent=true&before=' + encodeURIComponent(page.before) : '?recent=true'
}

export function listConversations(page?: { before?: string }): Promise<Conversation[]> {
  return api('/chat/sessions' + historyQuery(page))
}

export function createConversation(title?: string): Promise<Conversation> {
  return api('/chat/sessions', {
    method: 'POST',
    headers: jsonHeaders,
    body: JSON.stringify(title === undefined ? {} : { title })
  })
}

export function renameConversation(id: string, title: string) {
  return api<Conversation>('/chat/sessions/' + encodeURIComponent(id), {
    method: 'PATCH', body: JSON.stringify({ title })
  })
}

export function removeConversation(id: string) {
  return api<void>('/chat/sessions/' + encodeURIComponent(id), { method: 'DELETE' })
}

export function restoreConversation(id: string) {
  return api<void>('/chat/sessions/' + encodeURIComponent(id) + '/restore', { method: 'POST' })
}

export function sendMessage(conversationId: string, content: string): Promise<ChatResponse> {
  return api(`/chat/sessions/${encodeURIComponent(conversationId)}/messages`, {
    method: 'POST',
    headers: jsonHeaders,
    body: JSON.stringify({ content })
  })
}

export function loadConversation(conversationId: string, page?: { before?: string }): Promise<ChatSession> {
  return api(`/chat/sessions/${encodeURIComponent(conversationId)}` + historyQuery(page))
}

export function evaluateTriage(symptoms: string, conversationId?: string): Promise<TriageResponse> {
  return api('/triage/evaluate', {
    method: 'POST',
    headers: jsonHeaders,
    body: JSON.stringify({
      symptoms,
      ...(conversationId === undefined ? {} : { conversationId })
    })
  })
}

export function listKnowledgeDocuments(summaries = false): Promise<KnowledgeDocument[]> {
  return api(summaries ? '/admin/knowledge/summaries' : '/admin/knowledge')
}

export function uploadKnowledge(title: string, file: File, departmentId?: number): Promise<KnowledgeDocument> {
  const body = new FormData()
  body.append('title', title)
  body.append('file', file)
  if (departmentId !== undefined) body.append('departmentId', String(departmentId))
  return api('/admin/knowledge', { method: 'POST', body })
}

export function approveKnowledge(id: number): Promise<KnowledgeDocument> {
  return api(`/admin/knowledge/${id}/approve`, { method: 'POST' })
}

export function archiveKnowledge(id: number): Promise<KnowledgeDocument> {
  return api(`/admin/knowledge/${id}/archive`, { method: 'POST' })
}

export function listHandoffTickets(): Promise<HandoffTicket[]> {
  return api('/admin/handoff-tickets')
}

export function resolveHandoffTicket(id: number, resolution?: HandoffTicket['resolution']): Promise<HandoffTicket> {
  return api(`/admin/handoff-tickets/${id}/resolve`, {
    method: 'POST', body: resolution ? JSON.stringify({resolution}) : undefined
  })
}
