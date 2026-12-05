export function normalizeError(error) {
  if (error?.isVigilantError) {
    return error
  }
  const status = error?.response?.status ?? 0
  const body = error?.response?.data
  const serverMessage = typeof body?.message === 'string' ? body.message : ''
  return {
    isVigilantError: true,
    status,
    message: serverMessage || fallbackMessage(status, error),
    fieldErrors: Array.isArray(body?.fieldErrors)
      ? body.fieldErrors.filter((item) => item && typeof item.message === 'string')
      : [],
  }
}

export function fallbackMessage(status, error) {
  if (error?.code === 'ECONNABORTED') {
    return 'The request timed out.'
  }
  if (!error?.response) {
    return 'The backend is unavailable.'
  }
  if (status === 400) {
    return 'The request was rejected.'
  }
  if (status === 403) {
    return 'The action was denied.'
  }
  if (status === 404) {
    return 'No matching record was found.'
  }
  if (status === 409) {
    return 'The request conflicts with an existing record.'
  }
  if (status >= 500) {
    return 'The service could not complete the request.'
  }
  return 'The request failed.'
}
