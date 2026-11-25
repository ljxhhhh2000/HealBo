import { describe, expect, it } from 'vitest'
import { normalizeUsername, usernameValidationError } from './username'

describe('admin username normalization', () => {
  it.each([
    [' a ', 'a'],
    [' abc ', 'abc'],
    [` a${'u'.repeat(49)} `, `a${'u'.repeat(49)}`]
  ])('trims surrounding whitespace from %j', (username, expected) => {
    expect(normalizeUsername(username)).toBe(expected)
  })

  it.each([' a ', ' ab ', ` a${'u'.repeat(50)} `])(
    'rejects %j using the trimmed length',
    (username) => {
      expect(usernameValidationError(username)).toBe('用户名长度必须为 3–50 个字符')
    }
  )

  it.each(['abc', 'u'.repeat(50), ' abc ', ` a${'u'.repeat(49)} `])(
    'accepts a trimmed length within 3–50 characters for %j',
    (username) => {
      expect(usernameValidationError(username)).toBeUndefined()
    }
  )
})
