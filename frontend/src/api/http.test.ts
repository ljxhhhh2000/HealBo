import { afterEach, describe, expect, it, vi } from 'vitest'
import { api } from './http'

describe('api error handling', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('does not set a JSON content type for multipart uploads', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response('{}', { status: 201 }))
    const body = new FormData()
    body.append('file', new File(['content'], 'rules.md'))

    await api('/admin/knowledge', { method: 'POST', body })

    const headers = new Headers(fetchMock.mock.calls[0][1]?.headers)
    expect(headers.has('Content-Type')).toBe(false)
  })

  it('surfaces the backend ApiError message', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(
        JSON.stringify({
          code: 'DUPLICATE_RESOURCE',
          message: 'Department name already exists',
          traceId: 'duplicate-department-trace',
          timestamp: '2026-11-25T08:00:00Z'
        }),
        {
          status: 409,
          headers: { 'Content-Type': 'application/json' }
        }
      )
    )

    await expect(api('/admin/departments')).rejects.toThrow('Department name already exists')
  })
})
