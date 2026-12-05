import { describe, expect, it } from 'vitest'

import { classifyLookupError, filteredPageMessage } from './inspections.js'

describe('classifyLookupError', () => {
  it('skips a missing call and reports other failures', () => {
    expect(classifyLookupError({ status: 404 })).toBe('skip')
    expect(classifyLookupError({ status: 500, message: 'The service could not complete the request.' })).toBe('report')
    expect(classifyLookupError({ status: 0, message: 'The backend is unavailable.' })).toBe('report')
  })
})

describe('filteredPageMessage', () => {
  it('explains a filter that hides the current page', () => {
    expect(filteredPageMessage('COMPLIANT', 10, 0)).toBe(
      'No records on this page match COMPLIANT. Additional matching records may exist on other pages.',
    )
  })

  it('stays quiet when the filter matches or the page is empty', () => {
    expect(filteredPageMessage('ALL', 10, 0)).toBe('')
    expect(filteredPageMessage('COMPLIANT', 0, 0)).toBe('')
    expect(filteredPageMessage('COMPLIANT', 10, 2)).toBe('')
  })
})
