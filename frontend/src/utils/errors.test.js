import { describe, expect, it } from 'vitest'

import { normalizeError } from './errors.js'

describe('normalizeError', () => {
  it('maps backend statuses without keeping the response body', () => {
    const error = normalizeError({
      response: {
        status: 404,
        data: { message: 'Resource not found', path: '/api/v1/verifications/calls/x', secret: 'do-not-keep' },
      },
    })
    expect(error).toEqual({
      isVigilantError: true,
      status: 404,
      message: 'Resource not found',
      fieldErrors: [],
    })
    expect(error.secret).toBeUndefined()
  })

  it('uses a generic message when the backend is unreachable', () => {
    expect(normalizeError({ code: 'ERR_NETWORK' }).message).toBe('The backend is unavailable.')
    expect(normalizeError({ code: 'ECONNABORTED' }).message).toBe('The request timed out.')
    expect(normalizeError({ response: { status: 500, data: {} } }).message).toBe('The service could not complete the request.')
    expect(normalizeError({ response: { status: 409, data: {} } }).message).toBe('The request conflicts with an existing record.')
    expect(normalizeError({ response: { status: 403, data: {} } }).message).toBe('The action was denied.')
  })
})
