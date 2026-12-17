export const passwordHint = '密码须为 8–13 个字符，包含英文字母、数字及英文 ! 或 .'

export function validPassword(value: string) {
  const length = Array.from(value).length
  return length >= 8 && length <= 13 && /[A-Za-z]/.test(value) && /[0-9]/.test(value) && /[!.]/.test(value)
}
