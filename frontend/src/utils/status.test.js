import { describe, expect, it } from 'vitest'

import { isViolation } from './status.js'

describe('isViolation', () => {
  it('counts only failed and warning findings', () => {
    expect(isViolation({ status: 'FAIL' })).toBe(true)
    expect(isViolation({ status: 'WARN' })).toBe(true)
    expect(isViolation({ status: 'PASS' })).toBe(false)
    expect(isViolation({ status: 'INCONCLUSIVE' })).toBe(false)
    expect(isViolation({ status: 'NOT_APPLICABLE' })).toBe(false)
  })
})
