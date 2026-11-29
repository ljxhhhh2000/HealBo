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

export function listConversations(): Promise<Conversation[]> {
  return api('/chat/sessions')
}

export function createConversation(title?: string): Promise<Conversation> {
  return api('/chat/sessions', {
    method: 'POST',
    headers: jsonHeaders,
    body: JSON.stringify(title === undefined ? {} : { title })
  })
}

export function sendMessage(conversationId: string, content: string): Promise<ChatResponse> {
  return api(`/chat/sessions/${encodeURIComponent(conversationId)}/messages`, {
    method: 'POST',
    headers: jsonHeaders,
    body: JSON.stringify({ content })
  })
}

export function loadConversation(conversationId: string): Promise<ChatSession> {
  return api(`/chat/sessions/${encodeURIComponent(conversationId)}`)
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

export function listKnowledgeDocuments(): Promise<KnowledgeDocument[]> {
  return api('/admin/knowledge')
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

export function resolveHandoffTicket(id: number): Promise<HandoffTicket> {
  return api(`/admin/handoff-tickets/${id}/resolve`, { method: 'POST' })
}
