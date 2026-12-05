import { describe, expect, it } from 'vitest'

import { normalizeError } from './errors.js'
import { healthComponents, healthDocument } from './health.js'

describe('healthDocument', () => {
  it('keeps a DOWN body from HTTP 503', () => {
    const body = {
      status: 'DOWN',
      components: {
        db: { status: 'UP' },
        kafka: { status: 'DOWN', error: 'connection refused' },
      },
    }
    expect(healthDocument(503, body)).toEqual(body)
  })

  it('keeps an UP body from HTTP 200', () => {
    expect(healthDocument(200, { status: 'UP' })).toEqual({ status: 'UP' })
  })

  it('rejects a 503 body that is not a health document', () => {
    expect(healthDocument(503, { message: 'unavailable' })).toBeNull()
    expect(healthDocument(500, { status: 'DOWN' })).toBeNull()
    expect(healthDocument(503, null)).toBeNull()
  })
})

describe('healthComponents', () => {
  it('reads Actuator v2 indicators from details', () => {
    const body = healthDocument(200, {
      status: 'UP',
      details: {
        db: { status: 'UP', details: { database: 'PostgreSQL' } },
        kafka: { status: 'UP' },
      },
    })
    expect(healthComponents(body)).toEqual([
      { name: 'db', status: 'UP' },
      { name: 'kafka', status: 'UP' },
    ])
    expect(JSON.stringify(healthComponents(body))).not.toContain('PostgreSQL')
  })

  it('reads Actuator v3 indicators from components', () => {
    const body = healthDocument(200, {
      status: 'UP',
      components: {
        db: { status: 'UP' },
        kafka: { status: 'UP', details: { clusterId: 'hidden' } },
      },
    })
    expect(healthComponents(body)).toEqual([
      { name: 'db', status: 'UP' },
      { name: 'kafka', status: 'UP' },
    ])
    expect(JSON.stringify(healthComponents(body))).not.toContain('hidden')
  })

  it('keeps DOWN from an HTTP 503 v2 document without exception text', () => {
    const body = healthDocument(503, {
      status: 'DOWN',
      details: {
        db: { status: 'UP' },
        kafka: { status: 'DOWN', error: 'Connection to secret-broker.internal:9092 failed' },
      },
    })
    expect(body.status).toBe('DOWN')
    expect(healthComponents(body)).toEqual([
      { name: 'db', status: 'UP' },
      { name: 'kafka', status: 'DOWN' },
    ])
    expect(JSON.stringify(healthComponents(body))).not.toContain('secret-broker')
  })

  it('does not treat a missing Kafka indicator as UP', () => {
    const rows = healthComponents({
      status: 'UP',
      details: { db: { status: 'UP' } },
    })
    expect(rows).toEqual([{ name: 'db', status: 'UP' }])
    expect(rows.some((row) => row.name === 'kafka')).toBe(false)
  })

  it('does not treat a missing component status as UP', () => {
    expect(healthComponents({
      status: 'DOWN',
      components: { kafka: { error: 'timed out' } },
    })).toEqual([{ name: 'kafka', status: 'UNKNOWN' }])
  })

  it('prefers v3 components when both maps are present', () => {
    expect(healthComponents({
      status: 'UP',
      components: { db: { status: 'UP' } },
      details: { kafka: { status: 'DOWN' } },
    })).toEqual([{ name: 'db', status: 'UP' }])
  })
})

describe('unreachable backend', () => {
  it('stays an availability error instead of a DOWN health document', () => {
    const error = normalizeError({ code: 'ERR_NETWORK' })
    expect(error.message).toBe('The backend is unavailable.')
    expect(error.status).toBe(0)
    expect(healthDocument(error.status, { status: 'DOWN', details: { kafka: { status: 'DOWN' } } })).toBeNull()
  })
})

describe('other endpoints still discard HTTP 503 bodies', () => {
  it('uses the generic service message', () => {
    const error = normalizeError({
      response: { status: 503, data: { status: 'DOWN', components: { kafka: { status: 'DOWN' } } } },
    })
    expect(error.message).toBe('The service could not complete the request.')
    expect(error.components).toBeUndefined()
  })
})
