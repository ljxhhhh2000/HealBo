export async function api<T>(path: string, init?: RequestInit): Promise<T> {
  const xsrf = (globalThis.document?.cookie ?? '')
    .split('; ')
    .find((item) => item.startsWith('XSRF-TOKEN='))
    ?.split('=')[1]

  const response = await fetch(`/api${path}`, {
    credentials: 'same-origin',
    ...init,
    headers: {
      ...(init?.body instanceof FormData ? {} : { 'Content-Type': 'application/json' }),
      ...(xsrf ? { 'X-XSRF-TOKEN': decodeURIComponent(xsrf) } : {}),
      ...init?.headers
    }
  })

  const body = await response.text()
  if (!response.ok) {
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
