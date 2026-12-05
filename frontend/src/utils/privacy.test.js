import { describe, expect, it } from 'vitest'

import { redact, visibleMetadata } from './privacy.js'

describe('visibleMetadata', () => {
  it('keeps allow-listed primitives and redacts secrets', () => {
    expect(visibleMetadata({
      toolName: 'getAvailableBalance',
      speaker: 'AGENT',
      text: 'mailbox-secret-value@example.com',
      password: 'hunter2',
      nested: { account: '4111111111111111' },
    })).toEqual([
      { key: 'toolName', value: 'getAvailableBalance' },
      { key: 'speaker', value: 'AGENT' },
    ])
  })

  it('redacts emails, long digit runs, and oversized values', () => {
    expect(redact('mailbox-secret-value@example.com')).toBe('Redacted')
    expect(redact('4111111111111111')).toBe('Redacted')
    expect(redact('Bearer abcdefghijklmnop1234')).toBe('Redacted')
    expect(redact('a'.repeat(121))).toBe('Redacted')
    expect(redact('recording-and-balance')).toBe('recording-and-balance')
  })
})
