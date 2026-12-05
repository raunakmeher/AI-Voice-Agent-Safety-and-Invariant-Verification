import axios from 'axios'

import { normalizeError } from '../utils/errors.js'

export const api = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080',
  timeout: 10000,
  headers: {
    Accept: 'application/json',
  },
})

api.interceptors.response.use(
  (response) => response,
  (error) => Promise.reject(normalizeError(error)),
)
