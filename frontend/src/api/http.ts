export class ApiFailure extends Error {
  constructor(readonly status: number, message: string, readonly code?: string,
    readonly traceId?: string, readonly fieldErrors?: Record<string, string>) {
    super(traceId ? message + '（追踪号 ' + traceId + '）' : message)
  }
}

const translations = new Map([
  ['Department name already exists', '科室名称已存在'],
  ['Doctor name already exists in this department', '本科室已有同名医生'],
  ['Department is not active', '科室已停用，请重新选择'],
  ['Department not found', '科室不存在，请刷新后重试'],
  ['Doctor not found', '医生不存在，请刷新后重试'],
  ['Conversation not found', '找不到这条对话，请刷新列表'],
  ['Knowledge indexing is temporarily unavailable', '资料索引暂时不可用，请稍后重试'],
  ['Username already exists', '该账号已存在'],
  ['User is disabled', '账号已停用'],
  ['User not found', '找不到该账号'],
  ['Upload is too large', '上传文件过大'],
  ['Request validation failed', '请检查填写的内容'],
  ['Message content is required', '请先输入消息']
])

function displayError(status: number, message?: string) {
  const text = typeof message === 'string' ? message.trim() : ''
  if (translations.has(text)) return translations.get(text)!
  if (/[\u4e00-\u9fff]/.test(text)) return text
  switch (status) {
    case 400: case 422: return '请检查填写的信息后重试'
    case 401: return '身份验证未通过，请重新登录'
    case 403: return '没有权限执行此操作'
    case 404: return '记录不存在，请刷新后重试'
    case 409: return '记录已发生变化，请刷新后重试'
    case 429: return '操作过于频繁，请稍后再试'
    default: return '服务暂时不可用，请稍后重试'
  }
}

export async function api<T>(path: string, init?: RequestInit): Promise<T> {
  const method = (init?.method ?? 'GET').toUpperCase()
  const userAction = path !== '/auth/csrf' && globalThis.navigator?.userActivation?.isActive
  let xsrf: string | undefined
  if (!['GET', 'HEAD', 'OPTIONS'].includes(method)) {
    const csrf = await api<{ token?: unknown }>('/auth/csrf')
    if (typeof csrf?.token !== 'string' || !csrf.token.trim()) {
      throw new ApiFailure(0, '无法完成请求验证，请刷新页面后重试')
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
  }).catch(() => { throw new ApiFailure(0, '网络连接中断，请检查网络后重试') })

  const body = await response.text()
  if (!response.ok) {
    if (response.status === 401 && path !== '/auth/login' && path !== '/me') {
      window.dispatchEvent(new Event('healbo:unauthorized'))
    }
    let details: { message?: string, code?: string, traceId?: string, fieldErrors?: Record<string,string> } = {}
    try { details = JSON.parse(body) ?? {} } catch { /* Proxy returned HTML. */ }
    const message = displayError(response.status, details.message)
    throw new ApiFailure(response.status, message, details.code, details.traceId, details.fieldErrors)
  }
  try {
    return (body ? JSON.parse(body) : undefined) as T
  } catch {
    throw new ApiFailure(response.status, '暂时无法读取服务响应，请稍后重试')
  }
}
