export async function api<T>(path: string, init?: RequestInit): Promise<T> {
  const xsrf = (globalThis.document?.cookie ?? '')
    .split('; ')
    .find((item) => item.startsWith('XSRF-TOKEN='))
    ?.split('=')[1]

  const response = await fetch(`/api${path}`, {
    credentials: 'same-origin',
    ...init,
    headers: {
      'Content-Type': 'application/json',
      ...(xsrf ? { 'X-XSRF-TOKEN': decodeURIComponent(xsrf) } : {}),
      ...init?.headers
    }
  })

  if (!response.ok) {
    throw new Error(`Request failed: ${response.status}`)
  }
  const body = await response.text()
  return (body ? JSON.parse(body) : undefined) as T
}
