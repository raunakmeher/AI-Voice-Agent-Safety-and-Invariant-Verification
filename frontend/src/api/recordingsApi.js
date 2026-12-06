import { api } from './axiosClient.js'

export async function uploadRecording({ file, customerReference, callId, onProgress }) {
  const data = new FormData()
  data.append('file', file)
  data.append('customerReference', customerReference)
  if (callId) data.append('callId', callId)
  const response = await api.post('/api/v1/recordings', data, {
    timeout: 0,
    onUploadProgress: (event) => {
      if (event.total) onProgress?.(Math.round((event.loaded / event.total) * 100))
    },
  })
  return response.data
}

export async function getRecording(jobId) {
  const response = await api.get(`/api/v1/recordings/${encodeURIComponent(jobId)}`)
  return response.data
}

export async function assignRecordingSpeakers(jobId, assignments) {
  const response = await api.put(`/api/v1/recordings/${encodeURIComponent(jobId)}/speakers`, assignments)
  return response.data
}

export async function commitRecording(jobId) {
  const response = await api.post(`/api/v1/recordings/${encodeURIComponent(jobId)}/commit`)
  return response.data
}
