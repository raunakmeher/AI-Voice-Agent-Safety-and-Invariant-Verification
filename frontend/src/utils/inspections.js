export function classifyLookupError(error) {
  if (error?.status === 404) {
    return 'skip'
  }
  return 'report'
}

export function filteredPageMessage(statusFilter, loadedCount, visibleCount) {
  if (statusFilter === 'ALL' || loadedCount === 0 || visibleCount > 0) {
    return ''
  }
  return `No records on this page match ${statusFilter}. Additional matching records may exist on other pages.`
}
