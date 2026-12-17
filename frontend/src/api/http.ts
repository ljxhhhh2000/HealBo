export async function api<T>(path: string, init?: RequestInit): Promise<T> {
  const method = (init?.method ?? 'GET').toUpperCase()
  const userAction = path !== '/auth/csrf' && globalThis.navigator?.userActivation?.isActive
  let xsrf: string | undefined
  if (!['GET', 'HEAD', 'OPTIONS'].includes(method)) {
    const csrf = await api<{ token?: unknown }>('/auth/csrf')
    if (typeof csrf?.token !== 'string' || !csrf.token.trim()) {
      throw new Error('CSRF token missing from server response')
    }
    xsrf = csrf.token
  }

  const response = await fetch(`/api${path}`, {
    credentials: 'same-origin',
    ...init,
    headers: {
      ...(init?.body instanceof FormData ? {} : { 'Content-Type': 'application/json' }),
      ...(userAction ? { 'X-User-Action': '1' } : {}),
      ...(xsrf ? { 'X-XSRF-TOKEN': xsrf } : {}),
      ...init?.headers
    }
  })

  const body = await response.text()
  if (!response.ok) {
    if (response.status === 401 && path !== '/auth/login' && path !== '/me') {
      window.dispatchEvent(new Event('healbo:unauthorized'))
    }
    let message = `Request failed: ${response.status}`
    try {
      const error = JSON.parse(body) as { message?: unknown }
      if (typeof error.message === 'string' && error.message.trim()) {
        message = error.message
      }
    } catch {
      // Keep the status-based fallback for non-JSON error responses.
    }
    throw new Error(message)
  }
  return (body ? JSON.parse(body) : undefined) as T
}
