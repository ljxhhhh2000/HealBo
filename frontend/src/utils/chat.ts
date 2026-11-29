import type { AnswerSource, ChatMessage } from '../types/ai'

function isAnswerSource(value: unknown): value is AnswerSource {
  if (typeof value !== 'object' || value === null) return false
  const source = value as Record<string, unknown>
  return typeof source.title === 'string'
    && typeof source.version === 'number'
    && typeof source.chunkId === 'string'
}

export function latestAnswerSources(messages: ChatMessage[]): AnswerSource[] {
  for (let index = messages.length - 1; index >= 0; index -= 1) {
    const message = messages[index]
    if (message.role !== 'ASSISTANT') continue
    const sources = message.metadata?.sources
    return Array.isArray(sources) ? sources.filter(isAnswerSource) : []
  }
  return []
}
