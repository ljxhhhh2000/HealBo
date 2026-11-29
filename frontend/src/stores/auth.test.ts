import { beforeEach, describe, expect, it, vi } from 'vitest'
import { setActivePinia, createPinia } from 'pinia'
import { useAuthStore } from './auth'

describe('auth store', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.restoreAllMocks()
  })

  it('marks unauthenticated by default', () => {
    const auth = useAuthStore()
    expect(auth.authenticated).toBe(false)
  })

  it('stores the current user after login', async () => {
    vi.spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(new Response(JSON.stringify({ token: 'server-issued-token' }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' }
      }))
      .mockResolvedValueOnce(new Response(null, { status: 200 }))
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ id: 'u1', username: 'patient01', roles: ['PATIENT'] }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' }
        })
      )
    const auth = useAuthStore()
    await auth.login('patient01', 'Patient@123')
    expect(auth.authenticated).toBe(true)
    expect(auth.user?.username).toBe('patient01')
  })

  it('clears the current user after logout', async () => {
    vi.spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(new Response(JSON.stringify({ token: 'server-issued-token' }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' }
      }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
    const auth = useAuthStore()
    auth.user = { id: 'u1', username: 'patient01', roles: ['PATIENT'] }
    auth.authenticated = true

    await auth.logout()

    expect(auth.authenticated).toBe(false)
    expect(auth.user).toBeNull()
  })
})
