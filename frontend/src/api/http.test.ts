// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { api } from './http'

describe('api error handling', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('does not set a JSON content type for multipart uploads', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(new Response(JSON.stringify({ token: 'server-issued-token' }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' }
      }))
      .mockResolvedValueOnce(new Response('{}', { status: 201 }))
    const body = new FormData()
    body.append('file', new File(['content'], 'rules.md'))

    await api('/admin/knowledge', { method: 'POST', body })

    const uploadCall = fetchMock.mock.calls.find(([url]) => url === '/api/admin/knowledge')
    const headers = new Headers(uploadCall?.[1]?.headers)
    expect(headers.has('Content-Type')).toBe(false)
  })

  it('translates a backend ApiError while retaining its code and trace', async () => {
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

    await expect(api('/admin/departments')).rejects.toMatchObject({
      message: '科室名称已存在（追踪号 duplicate-department-trace）',
      status: 409, code: 'DUPLICATE_RESOURCE', traceId: 'duplicate-department-trace'
    })
  })

  it('uses the server-issued CSRF token instead of the raw cookie for unsafe requests', async () => {
    document.cookie = 'XSRF-TOKEN=raw-cookie-token'
    const fetchMock = vi.spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(new Response(JSON.stringify({ token: 'server-issued-token' }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' }
      }))
      .mockResolvedValueOnce(new Response('{}', { status: 200 }))

    await api('/auth/login', { method: 'POST', body: '{}' })

    expect(fetchMock).toHaveBeenCalledTimes(2)
    const loginCall = fetchMock.mock.calls.find(([url]) => url === '/api/auth/login')
    expect(loginCall).toBeDefined()
    const headers = new Headers(loginCall?.[1]?.headers)
    expect(headers.get('X-XSRF-TOKEN')).toBe('server-issued-token')
  })
})
