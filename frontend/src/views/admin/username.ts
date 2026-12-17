export function normalizeUsername(username: string): string {
  return username.trim()
}

export function usernameValidationError(username: string): string | undefined {
  const normalized = normalizeUsername(username)
  if (normalized.length > 254 || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(normalized)) {
    return '请输入有效邮箱'
  }
  return undefined
}
