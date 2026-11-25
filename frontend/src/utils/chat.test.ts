import { describe, expect, it } from 'vitest'
import type { AnswerSource, ChatMessage } from '../types/ai'
import { latestAnswerSources } from './chat'

function assistant(sources: unknown): ChatMessage {
  return {
    id: 'm1', conversationId: 'c1', role: 'ASSISTANT', content: '回复',
    metadata: { sources }, createdAt: '2026-01-01T00:00:00Z'
  }
}

describe('latestAnswerSources', () => {
  it('returns the latest assistant answer sources', () => {
    const oldSource = { title: '旧资料', version: 1, chunkId: 'old' }
    const source = { title: '内科指南', version: 2, chunkId: 'chunk-2' }
    expect(latestAnswerSources([
      { ...assistant([oldSource]), id: 'm1' },
      { ...assistant([source]), id: 'm2' }
    ])).toEqual([source])
  })

  it('ignores malformed source metadata and user messages', () => {
    const source: AnswerSource = { title: '有效资料', version: 1, chunkId: 'chunk' }
    const messages = [
      { ...assistant([source]), role: 'USER' as const },
      assistant([{ title: '缺少字段' }, source, null])
    ]
    expect(latestAnswerSources(messages)).toEqual([source])
  })

  it('returns no sources for empty or fallback answers', () => {
    expect(latestAnswerSources([])).toEqual([])
    expect(latestAnswerSources([assistant(undefined), assistant('invalid')])).toEqual([])
  })
})
