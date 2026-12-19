export interface AnswerSource {
  title: string
  version: number
  chunkId: string
}

export interface TriageResult {
  departmentIds: number[]
  urgency: 'EMERGENCY' | 'URGENT' | 'ROUTINE'
  reasons: string[]
  missingInformation: string[]
  confidence: number
  requiresEmergencyCare: boolean
}

export interface TriageResponse {
  result: TriageResult
  handoffMessage?: string
}

export interface Conversation {
  id: string
  title: string | null
  createdAt: string
  updatedAt: string
}

export interface ChatMessage {
  id: string
  conversationId: string
  role: 'USER' | 'ASSISTANT' | 'SYSTEM'
  content: string
  metadata: Record<string, unknown>
  createdAt: string
}

export interface ChatSession {
  conversation: Conversation
  messages: ChatMessage[]
  hasEarlier?: boolean
  lastTriage?: ChatMessage | null
}

export interface ChatResponse {
  conversationId: string
  exchange?: ChatMessage[]
  answer: string
  sources: AnswerSource[]
  traceId: string | null
  triage?: TriageResponse | null
}

export interface Department {
  id: number
  name: string
  description: string | null
  active: boolean
}

export type KnowledgeStatus = 'DRAFT' | 'APPROVED' | 'ARCHIVED'

export interface KnowledgeDocument {
  id: number
  title: string
  sourceName: string
  content?: string
  version: number
  status: KnowledgeStatus
  departmentId: number | null
  uploadedBy: string
  createdAt: string
  approvedAt: string | null
}

export interface HandoffTicket {
  id: number
  patientId: string
  conversationId: string | null
  reason: string
  status: 'OPEN' | 'RESOLVED'
  createdAt: string
  resolvedAt: string | null
  resolvedBy?: string | null
  resolution?: 'ANSWERED' | 'REFERRED' | 'FOLLOW_UP_ARRANGED' | 'DUPLICATE' | null
}
