import { describe, expect, it } from 'vitest'

import { claimRequest, releaseRequest } from './singleFlight.js'

describe('claimRequest', () => {
  it('allows one read and ignores a second claim until release', () => {
    const gate = { active: false }
    expect(claimRequest(gate)).toBe(true)
    expect(claimRequest(gate)).toBe(false)
    releaseRequest(gate)
    expect(claimRequest(gate)).toBe(true)
  })
})
