import { api } from './axiosClient.js'

export function getLatestVerification(callId) {
  return api.get(`/api/v1/verifications/calls/${callId}`).then((response) => response.data)
}

export function getVerificationHistory(callId, page = 0, size = 20) {
  return api
    .get(`/api/v1/verifications/calls/${callId}/history`, { params: { page, size } })
    .then((response) => response.data)
}

export function getVerificationRun(runId) {
  return api.get(`/api/v1/verifications/runs/${runId}`).then((response) => response.data)
}
