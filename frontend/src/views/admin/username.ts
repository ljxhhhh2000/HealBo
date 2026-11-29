export function normalizeUsername(username: string): string {
  return username.trim()
}

export function usernameValidationError(username: string): string | undefined {
  const normalized = normalizeUsername(username)
  if (normalized.length < 3 || normalized.length > 50) {
    return '用户名长度必须为 3–50 个字符'
  }
  return undefined
}
