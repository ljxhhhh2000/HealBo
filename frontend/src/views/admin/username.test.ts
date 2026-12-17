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

  it.each([' a ', 'a@', 'a b@example.com'])('rejects invalid email %j', (value) => {
    expect(usernameValidationError(value)).toBeTruthy()
  })

  it('preserves case when trimming an email', () => {
    expect(normalizeUsername(' Tester@example.com ')).toBe('Tester@example.com')
    expect(usernameValidationError(' Tester@example.com ')).toBeUndefined()
  })
})
